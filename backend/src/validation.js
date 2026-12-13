const ALLOWED_ORGANS = new Set([
  "leaf",
  "flower",
  "fruit",
  "bark",
  "habit",
  "other",
  "auto"
]);

const PROJECT_REGEX = /^[a-z0-9-]{2,32}$/;
const LANG_REGEX = /^[a-z]{2}(-[A-Z]{2})?$/;

function isConfiguredSecret(value) {
  if (typeof value !== "string") return false;
  const trimmed = value.trim();
  if (!trimmed) return false;
  const upper = trimmed.toUpperCase();
  if (
    upper === "MY_PLANTNET_API_KEY" ||
    upper === "MY_GEMINI_API_KEY" ||
    upper.startsWith("YOUR_") ||
    upper.startsWith("REPLACE_") ||
    upper.startsWith("<")
  ) {
    return false;
  }
  return trimmed.length >= 8;
}

function detectImageFormat(buffer) {
  if (!Buffer.isBuffer(buffer) || buffer.length < 12) return null;

  // JPEG: FF D8 FF
  if (buffer[0] === 0xff && buffer[1] === 0xd8 && buffer[2] === 0xff) {
    return { mimeType: "image/jpeg", ext: "jpg" };
  }

  // PNG: 89 50 4E 47 0D 0A 1A 0A
  if (
    buffer[0] === 0x89 &&
    buffer[1] === 0x50 &&
    buffer[2] === 0x4e &&
    buffer[3] === 0x47 &&
    buffer[4] === 0x0d &&
    buffer[5] === 0x0a &&
    buffer[6] === 0x1a &&
    buffer[7] === 0x0a
  ) {
    return { mimeType: "image/png", ext: "png" };
  }

  return null;
}

function sanitizeProject(rawProject, defaultProject = "all") {
  if (!rawProject || typeof rawProject !== "string") return defaultProject;
  const cleaned = rawProject.trim().toLowerCase();
  if (!PROJECT_REGEX.test(cleaned)) return null;
  return cleaned;
}

function sanitizeLang(rawLang, defaultLang = "en") {
  if (!rawLang || typeof rawLang !== "string") return defaultLang;
  const cleaned = rawLang.trim();
  return LANG_REGEX.test(cleaned) ? cleaned : defaultLang;
}

function normalizeOrgans(rawOrgans, fileCount) {
  let list = [];
  if (Array.isArray(rawOrgans)) {
    list = rawOrgans.map((v) => String(v || "").trim().toLowerCase());
  } else if (typeof rawOrgans === "string" && rawOrgans.trim().length > 0) {
    list = [rawOrgans.trim().toLowerCase()];
  }

  const resolved = [];
  for (let i = 0; i < fileCount; i += 1) {
    const candidate = list[i] || list[0] || "auto";
    if (!ALLOWED_ORGANS.has(candidate)) {
      return { valid: false, invalidValue: candidate };
    }
    resolved.push(candidate);
  }
  return { valid: true, organs: resolved };
}

function createSlidingWindowRateLimiter({ windowMs = 60_000, maxRequests = 30 } = {}) {
  const buckets = new Map();
  let requestsSincePrune = 0;

  return function checkRateLimit(clientKey, now = Date.now()) {
    const key = clientKey || "unknown";
    const cutoff = now - windowMs;
    const timestamps = (buckets.get(key) || []).filter((ts) => ts > cutoff);

    if (timestamps.length >= maxRequests) {
      const oldest = timestamps[0];
      const retryAfterSeconds = Math.max(1, Math.ceil((oldest + windowMs - now) / 1000));
      buckets.set(key, timestamps);
      return { allowed: false, retryAfterSeconds };
    }

    timestamps.push(now);
    buckets.set(key, timestamps);

    requestsSincePrune += 1;
    if (requestsSincePrune >= 200) {
      requestsSincePrune = 0;
      for (const [entryKey, entryTs] of buckets.entries()) {
        const active = entryTs.filter((ts) => ts > cutoff);
        if (active.length === 0) {
          buckets.delete(entryKey);
        } else {
          buckets.set(entryKey, active);
        }
      }
    }

    return { allowed: true, retryAfterSeconds: 0 };
  };
}

module.exports = {
  ALLOWED_ORGANS,
  isConfiguredSecret,
  detectImageFormat,
  sanitizeProject,
  sanitizeLang,
  normalizeOrgans,
  createSlidingWindowRateLimiter
};
