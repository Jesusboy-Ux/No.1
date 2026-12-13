const express = require("express");
const helmet = require("helmet");
const multer = require("multer");
const {
  isConfiguredSecret,
  detectImageFormat,
  sanitizeProject,
  sanitizeLang,
  normalizeOrgans,
  createSlidingWindowRateLimiter
} = require("./validation");

const MAX_IMAGES = 5;
const MAX_FILE_SIZE_BYTES = 6 * 1024 * 1024; // 6 MB per image
const MAX_TOTAL_SIZE_BYTES = 20 * 1024 * 1024; // 20 MB total request payload

const BOTANICAL_VISION_PROMPT = [
  "You are a senior botanical taxonomist and pharmacognosist assisting a research scanner.",
  "Examine the provided specimen photograph(s) carefully.",
  "Identify the most plausible botanical species strictly from observable plant morphology.",
  "Be rigorous and honest about uncertainty: if lighting, focus, or missing reproductive parts limit identification, set isUncertain to true and explain why.",
  "Return ONLY valid JSON matching this schema:",
  "{",
  '  "scientificName": "Binomial species name (or Unknown Specimen if unrecognizable)",',
  '  "authorship": "Botanical authority if known, or null",',
  '  "genus": "Botanical genus",',
  '  "family": "Botanical family",',
  '  "commonNames": ["Common name 1"],',
  '  "morphologicalObservations": "Objective visible traits (leaf venation, margins, phyllotaxy, floral parts, bark, indumentum)",',
  '  "isUncertain": true,',
  '  "uncertaintyReason": "Why image/traits remain inconclusive, or empty string",',
  '  "plausibleAlternatives": [',
  "    {",
  '      "scientificName": "Lookalike species",',
  '      "family": "Family",',
  '      "commonNames": ["Common name"],',
  '      "reasoning": "Morphological basis for this alternative"',
  "    }",
  "  ]",
  "}",
  "CRITICAL: Do NOT infer or claim medicinal properties, therapeutic uses, edibility, toxicity clearance, or dosage."
].join("\n");

function parsePositiveInt(raw, fallback) {
  const parsed = Number.parseInt(String(raw ?? ""), 10);
  return Number.isFinite(parsed) && parsed > 0 ? parsed : fallback;
}

function createApp(options = {}) {
  const fetchImpl = options.fetchImpl || globalThis.fetch;
  if (typeof fetchImpl !== "function") {
    throw new Error("Global fetch or options.fetchImpl is required.");
  }

  const getPlantNetKey = () =>
    options.plantnetApiKey !== undefined ? options.plantnetApiKey : process.env.PLANTNET_API_KEY;
  const getGeminiKey = () =>
    options.geminiApiKey !== undefined ? options.geminiApiKey : process.env.GEMINI_API_KEY;
  const getGeminiModel = () =>
    (options.geminiModel || process.env.GEMINI_MODEL || "gemini-2.5-flash").trim();
  const defaultProject = (options.defaultProject || process.env.PLANTNET_DEFAULT_PROJECT || "all").trim();
  const upstreamTimeoutMs = parsePositiveInt(
    options.upstreamTimeoutMs ?? process.env.UPSTREAM_TIMEOUT_MS,
    30_000
  );

  const checkRateLimit = createSlidingWindowRateLimiter({
    windowMs: parsePositiveInt(options.rateLimitWindowMs ?? process.env.RATE_LIMIT_WINDOW_MS, 60_000),
    maxRequests: parsePositiveInt(options.rateLimitMaxRequests ?? process.env.RATE_LIMIT_MAX_REQUESTS, 30)
  });

  const app = express();
  app.disable("x-powered-by");
  app.set("trust proxy", 1);
  app.use(helmet());

  const upload = multer({
    storage: multer.memoryStorage(),
    limits: {
      files: MAX_IMAGES,
      fileSize: MAX_FILE_SIZE_BYTES,
      fields: 20,
      fieldSize: 4096
    }
  });

  function rateLimitMiddleware(req, res, next) {
    const clientIp = req.ip || req.socket?.remoteAddress || "unknown";
    const verdict = checkRateLimit(clientIp);
    if (!verdict.allowed) {
      res.set("Retry-After", String(verdict.retryAfterSeconds));
      return res.status(429).json({
        ok: false,
        errorCode: "RATE_LIMITED",
        message: "Too many identification requests from this device. Please wait briefly and try again.",
        retryable: true
      });
    }
    return next();
  }

  function handleMultipartUpload(req, res, next) {
    upload.array("images", MAX_IMAGES)(req, res, (err) => {
      if (!err) return next();
      if (err instanceof multer.MulterError) {
        if (err.code === "LIMIT_FILE_SIZE") {
          return res.status(413).json({
            ok: false,
            errorCode: "PAYLOAD_TOO_LARGE",
            message: "Each plant photograph must be 6 MB or smaller.",
            retryable: false
          });
        }
        if (err.code === "LIMIT_FILE_COUNT" || err.code === "LIMIT_UNEXPECTED_FILE") {
          return res.status(400).json({
            ok: false,
            errorCode: "TOO_MANY_IMAGES",
            message: `Submit between 1 and ${MAX_IMAGES} images using the 'images' field.`,
            retryable: false
          });
        }
        return res.status(400).json({
          ok: false,
          errorCode: "INVALID_MULTIPART",
          message: "Malformed multipart image upload request.",
          retryable: false
        });
      }
      return res.status(400).json({
        ok: false,
        errorCode: "UPLOAD_ERROR",
        message: "Unable to read uploaded image files.",
        retryable: false
      });
    });
  }

  function validateUploadedPhotos(req, res) {
    const files = Array.isArray(req.files) ? req.files : [];
    if (files.length === 0) {
      res.status(400).json({
        ok: false,
        errorCode: "MISSING_IMAGES",
        message: "At least one plant photograph (JPEG or PNG) is required.",
        retryable: false
      });
      return null;
    }

    const totalBytes = files.reduce((sum, file) => sum + (file.size || file.buffer?.length || 0), 0);
    if (totalBytes > MAX_TOTAL_SIZE_BYTES) {
      res.status(413).json({
        ok: false,
        errorCode: "PAYLOAD_TOO_LARGE",
        message: "Combined upload size exceeds the 20 MB request limit.",
        retryable: false
      });
      return null;
    }

    const validatedFiles = [];
    for (let i = 0; i < files.length; i += 1) {
      const file = files[i];
      const detected = detectImageFormat(file.buffer);
      if (!detected) {
        res.status(415).json({
          ok: false,
          errorCode: "UNSUPPORTED_MEDIA_TYPE",
          message: `Image #${i + 1} is not a valid JPEG or PNG file.`,
          retryable: false
        });
        return null;
      }
      validatedFiles.push({
        buffer: file.buffer,
        mimeType: detected.mimeType,
        ext: detected.ext
      });
    }

    const organCheck = normalizeOrgans(req.body?.organs, validatedFiles.length);
    if (!organCheck.valid) {
      res.status(400).json({
        ok: false,
        errorCode: "INVALID_ORGAN",
        message: `Unsupported plant organ '${organCheck.invalidValue}'. Allowed values: leaf, flower, fruit, bark, habit, auto.`,
        retryable: false
      });
      return null;
    }

    return {
      files: validatedFiles,
      organs: organCheck.organs
    };
  }

  app.get("/health", (_req, res) => {
    const plantnetConfigured = isConfiguredSecret(getPlantNetKey());
    const geminiVisionConfigured = isConfiguredSecret(getGeminiKey());
    res.json({
      status: "ok",
      service: "green-ai-botanical-proxy",
      providers: {
        plantnetConfigured,
        geminiVisionConfigured
      },
      limits: {
        maxImages: MAX_IMAGES,
        maxFileSizeBytes: MAX_FILE_SIZE_BYTES,
        maxTotalSizeBytes: MAX_TOTAL_SIZE_BYTES
      }
    });
  });

  app.post("/api/v1/plantnet/identify", rateLimitMiddleware, handleMultipartUpload, async (req, res) => {
    const apiKey = getPlantNetKey();
    if (!isConfiguredSecret(apiKey)) {
      return res.status(503).json({
        ok: false,
        provider: "plantnet",
        errorCode: "PLANTNET_NOT_CONFIGURED",
        message: "Pl@ntNet identification is not configured on the backend server (PLANTNET_API_KEY is missing).",
        retryable: false
      });
    }

    const validated = validateUploadedPhotos(req, res);
    if (!validated) return;

    const project = sanitizeProject(req.query?.project || req.body?.project, defaultProject);
    if (!project) {
      return res.status(400).json({
        ok: false,
        provider: "plantnet",
        errorCode: "INVALID_PROJECT",
        message: "Invalid Pl@ntNet flora project identifier.",
        retryable: false
      });
    }

    const lang = sanitizeLang(req.query?.lang || req.body?.lang, "en");
    const nbResults = Math.min(10, parsePositiveInt(req.query?.nbResults || req.body?.nbResults, 5));

    const upstreamForm = new FormData();
    validated.files.forEach((file, index) => {
      const blob = new Blob([file.buffer], { type: file.mimeType });
      upstreamForm.append("images", blob, `specimen_${index + 1}.${file.ext}`);
      upstreamForm.append("organs", validated.organs[index]);
    });

    // Official Pl@ntNet API v2 endpoint:
    // POST https://my-api.plantnet.org/v2/identify/{project}?api-key=...
    const upstreamUrl =
      `https://my-api.plantnet.org/v2/identify/${encodeURIComponent(project)}` +
      `?api-key=${encodeURIComponent(apiKey.trim())}` +
      `&lang=${encodeURIComponent(lang)}` +
      `&nb-results=${encodeURIComponent(String(nbResults))}` +
      `&include-related-images=false`;

    let upstreamResponse;
    try {
      upstreamResponse = await fetchImpl(upstreamUrl, {
        method: "POST",
        headers: {
          Accept: "application/json"
        },
        body: upstreamForm,
        signal: AbortSignal.timeout(upstreamTimeoutMs)
      });
    } catch (err) {
      const isTimeout = err && (err.name === "TimeoutError" || err.name === "AbortError");
      return res.status(isTimeout ? 504 : 502).json({
        ok: false,
        provider: "plantnet",
        errorCode: isTimeout ? "UPSTREAM_TIMEOUT" : "UPSTREAM_NETWORK_ERROR",
        message: isTimeout
          ? "The Pl@ntNet identification service timed out. Try again or use fewer/smaller photos."
          : "Could not reach the Pl@ntNet identification service from the backend.",
        retryable: true
      });
    }

    let rawText = "";
    try {
      rawText = await upstreamResponse.text();
    } catch {
      rawText = "";
    }

    let parsedBody = null;
    try {
      parsedBody = rawText ? JSON.parse(rawText) : null;
    } catch {
      parsedBody = null;
    }

    if (!upstreamResponse.ok) {
      const status = upstreamResponse.status;
      const upstreamMsg = String(parsedBody?.message || "");

      if (status === 404 && /species not found/i.test(upstreamMsg)) {
        return res.status(200).json({
          ok: true,
          provider: "plantnet",
          matched: false,
          bestMatch: null,
          results: [],
          predictedOrgans: [],
          message: "Pl@ntNet could not identify a matching species in the submitted photograph(s)."
        });
      }

      if (status === 401) {
        return res.status(502).json({
          ok: false,
          provider: "plantnet",
          errorCode: "UPSTREAM_AUTH_ERROR",
          message: "Backend Pl@ntNet credentials were rejected. Verify PLANTNET_API_KEY in server configuration.",
          retryable: false
        });
      }

      if (status === 403) {
        return res.status(429).json({
          ok: false,
          provider: "plantnet",
          errorCode: "UPSTREAM_QUOTA_OR_FORBIDDEN",
          message: "Pl@ntNet rejected the request due to API quota or account permission limits.",
          retryable: false
        });
      }

      if (status === 429) {
        return res.status(429).json({
          ok: false,
          provider: "plantnet",
          errorCode: "RATE_LIMITED",
          message: "Pl@ntNet rate limit reached. Please wait before submitting another identification request.",
          retryable: true
        });
      }

      if (status === 413) {
        return res.status(413).json({
          ok: false,
          provider: "plantnet",
          errorCode: "PAYLOAD_TOO_LARGE",
          message: "Uploaded image payload was too large for Pl@ntNet.",
          retryable: false
        });
      }

      if (status === 415 || status === 400) {
        return res.status(status).json({
          ok: false,
          provider: "plantnet",
          errorCode: status === 415 ? "UNSUPPORTED_MEDIA_TYPE" : "INVALID_REQUEST",
          message: "Pl@ntNet could not process the uploaded image format or plant organ parameters.",
          retryable: false
        });
      }

      return res.status(502).json({
        ok: false,
        provider: "plantnet",
        errorCode: "UPSTREAM_UNAVAILABLE",
        message: "The Pl@ntNet identification service is temporarily unavailable.",
        retryable: true
      });
    }

    if (!parsedBody || !Array.isArray(parsedBody.results)) {
      return res.status(502).json({
        ok: false,
        provider: "plantnet",
        errorCode: "INVALID_UPSTREAM_RESPONSE",
        message: "Received an unexpected response format from Pl@ntNet.",
        retryable: true
      });
    }

    const normalizedResults = parsedBody.results.slice(0, nbResults).map((entry) => {
      const species = entry?.species || {};
      const genusObj = species.genus || {};
      const familyObj = species.family || {};
      return {
        score: typeof entry?.score === "number" ? entry.score : 0,
        species: {
          scientificNameWithoutAuthor:
            species.scientificNameWithoutAuthor || species.scientificName || "",
          scientificName: species.scientificName || species.scientificNameWithoutAuthor || "",
          scientificNameAuthorship: species.scientificNameAuthorship || "",
          genus: genusObj.scientificNameWithoutAuthor || genusObj.scientificName || "",
          family: familyObj.scientificNameWithoutAuthor || familyObj.scientificName || "",
          commonNames: Array.isArray(species.commonNames)
            ? species.commonNames.filter((n) => typeof n === "string" && n.trim().length > 0).slice(0, 8)
            : []
        },
        gbifId: entry?.gbif?.id ? String(entry.gbif.id) : null,
        powoId: entry?.powo?.id ? String(entry.powo.id) : null
      };
    });

    return res.json({
      ok: true,
      provider: "plantnet",
      matched: normalizedResults.length > 0,
      bestMatch: typeof parsedBody.bestMatch === "string" ? parsedBody.bestMatch : null,
      version: typeof parsedBody.version === "string" ? parsedBody.version : null,
      remainingIdentificationRequests:
        typeof parsedBody.remainingIdentificationRequests === "number"
          ? parsedBody.remainingIdentificationRequests
          : null,
      predictedOrgans: Array.isArray(parsedBody.predictedOrgans)
        ? parsedBody.predictedOrgans.map((o) => ({
            index: o?.index ?? 0,
            organ: o?.organ || "unknown",
            score: typeof o?.score === "number" ? o.score : null
          }))
        : [],
      results: normalizedResults
    });
  });

  app.post("/api/v1/gemini/identify", rateLimitMiddleware, handleMultipartUpload, async (req, res) => {
    const geminiKey = getGeminiKey();
    if (!isConfiguredSecret(geminiKey)) {
      return res.status(503).json({
        ok: false,
        provider: "gemini_vision",
        errorCode: "GEMINI_NOT_CONFIGURED",
        message: "Gemini Vision fallback is not configured on the backend server (GEMINI_API_KEY is missing).",
        retryable: false
      });
    }

    const validated = validateUploadedPhotos(req, res);
    if (!validated) return;

    const organsLabel = validated.organs.join(", ");
    const parts = [
      {
        text: `Analyze these specimen photograph(s) (tagged organs: ${organsLabel}) and return ONLY botanical JSON.`
      },
      ...validated.files.map((file) => ({
        inlineData: {
          mimeType: file.mimeType,
          data: file.buffer.toString("base64")
        }
      }))
    ];

    const modelName = getGeminiModel();
    const geminiUrl = `https://generativelanguage.googleapis.com/v1beta/models/${encodeURIComponent(modelName)}:generateContent`;

    let upstreamResponse;
    try {
      upstreamResponse = await fetchImpl(geminiUrl, {
        method: "POST",
        headers: {
          "Content-Type": "application/json",
          "x-goog-api-key": geminiKey.trim()
        },
        body: JSON.stringify({
          contents: [{ parts }],
          systemInstruction: { parts: [{ text: BOTANICAL_VISION_PROMPT }] },
          generationConfig: {
            temperature: 0.1,
            responseMimeType: "application/json"
          }
        }),
        signal: AbortSignal.timeout(upstreamTimeoutMs)
      });
    } catch (err) {
      const isTimeout = err && (err.name === "TimeoutError" || err.name === "AbortError");
      return res.status(isTimeout ? 504 : 502).json({
        ok: false,
        provider: "gemini_vision",
        errorCode: isTimeout ? "UPSTREAM_TIMEOUT" : "UPSTREAM_NETWORK_ERROR",
        message: isTimeout
          ? "Gemini Vision analysis timed out. Please try again later."
          : "Could not reach Gemini Vision service from the backend.",
        retryable: true
      });
    }

    const rawText = await upstreamResponse.text().catch(() => "");
    if (!upstreamResponse.ok) {
      const status = upstreamResponse.status;
      if (status === 401 || status === 403) {
        return res.status(502).json({
          ok: false,
          provider: "gemini_vision",
          errorCode: "UPSTREAM_AUTH_ERROR",
          message: "Backend Gemini Vision credentials were rejected. Verify GEMINI_API_KEY in server configuration.",
          retryable: false
        });
      }
      if (status === 429) {
        return res.status(429).json({
          ok: false,
          provider: "gemini_vision",
          errorCode: "RATE_LIMITED",
          message: "Gemini Vision rate limit reached. Try again shortly.",
          retryable: true
        });
      }
      return res.status(502).json({
        ok: false,
        provider: "gemini_vision",
        errorCode: "UPSTREAM_UNAVAILABLE",
        message: "Gemini Vision service is temporarily unavailable.",
        retryable: true
      });
    }

    let parsedEnvelope;
    try {
      parsedEnvelope = JSON.parse(rawText);
    } catch {
      return res.status(502).json({
        ok: false,
        provider: "gemini_vision",
        errorCode: "INVALID_UPSTREAM_RESPONSE",
        message: "Received malformed output from Gemini Vision.",
        retryable: true
      });
    }

    const candidateText = parsedEnvelope?.candidates?.[0]?.content?.parts?.[0]?.text || "";
    const cleanedJsonText = candidateText
      .trim()
      .replace(/^```json\s*/i, "")
      .replace(/^```\s*/i, "")
      .replace(/```$/i, "")
      .trim();

    let botanicalJson;
    try {
      botanicalJson = JSON.parse(cleanedJsonText);
    } catch {
      return res.status(502).json({
        ok: false,
        provider: "gemini_vision",
        errorCode: "INVALID_UPSTREAM_RESPONSE",
        message: "Gemini Vision did not return structured botanical morphology JSON.",
        retryable: true
      });
    }

    const alternatives = Array.isArray(botanicalJson.plausibleAlternatives)
      ? botanicalJson.plausibleAlternatives.slice(0, 4).map((alt) => ({
          scientificName: String(alt?.scientificName || "").trim(),
          family: String(alt?.family || "").trim(),
          commonNames: Array.isArray(alt?.commonNames)
            ? alt.commonNames.filter((n) => typeof n === "string" && n.trim().length > 0).slice(0, 5)
            : [],
          reasoning: String(alt?.reasoning || "").trim()
        }))
      : [];

    return res.json({
      ok: true,
      provider: "gemini_vision",
      model: modelName,
      candidate: {
        scientificName: String(botanicalJson.scientificName || "Unknown Specimen").trim(),
        authorship: botanicalJson.authorship ? String(botanicalJson.authorship).trim() : null,
        genus: String(botanicalJson.genus || "").trim(),
        family: String(botanicalJson.family || "").trim(),
        commonNames: Array.isArray(botanicalJson.commonNames)
          ? botanicalJson.commonNames.filter((n) => typeof n === "string" && n.trim().length > 0).slice(0, 8)
          : [],
        morphologicalObservations: String(
          botanicalJson.morphologicalObservations || "Visible specimen morphology analyzed."
        ).trim(),
        isUncertain: Boolean(botanicalJson.isUncertain),
        uncertaintyReason: String(botanicalJson.uncertaintyReason || "").trim(),
        plausibleAlternatives: alternatives
      }
    });
  });

  app.use((_req, res) => {
    res.status(404).json({
      ok: false,
      errorCode: "NOT_FOUND",
      message: "Endpoint not found."
    });
  });

  app.use((_err, _req, res, _next) => {
    res.status(500).json({
      ok: false,
      errorCode: "INTERNAL_ERROR",
      message: "Unexpected proxy server error."
    });
  });

  return app;
}

module.exports = {
  createApp,
  MAX_IMAGES,
  MAX_FILE_SIZE_BYTES,
  MAX_TOTAL_SIZE_BYTES
};
