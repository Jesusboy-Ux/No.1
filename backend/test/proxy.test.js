const test = require("node:test");
const assert = require("node:assert/strict");
const { createApp } = require("../src/app");

// Minimal valid JPEG & PNG headers for magic-byte tests
const VALID_JPEG = Buffer.from([0xff, 0xd8, 0xff, 0xe0, 0x00, 0x10, 0x4a, 0x46, 0x49, 0x46, 0x00, 0x01, 0x01]);
const VALID_PNG = Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 0x00, 0x00, 0x00, 0x0d, 0x49]);
const FAKE_TEXT = Buffer.from("not-an-image-payload");

async function startTestServer(options = {}) {
  const app = createApp({
    fetchImpl: options.fetchImpl || (async () => new Response("{}", { status: 500 })),
    ...options
  });
  return new Promise((resolve) => {
    const server = app.listen(0, "127.0.0.1", () => {
      const addr = server.address();
      resolve({
        server,
        baseUrl: `http://127.0.0.1:${addr.port}`,
        close: () => new Promise((done) => server.close(done))
      });
    });
  });
}

function buildPhotoForm(files = [{ buffer: VALID_JPEG, name: "leaf.jpg", type: "image/jpeg", organ: "leaf" }]) {
  const form = new FormData();
  for (const item of files) {
    form.append("images", new Blob([item.buffer], { type: item.type }), item.name);
    if (item.organ !== undefined) {
      form.append("organs", item.organ);
    }
  }
  return form;
}

test("GET /health reports readiness booleans without leaking secrets", async () => {
  const secretValue = "SUPER_SECRET_PLANTNET_12345";
  const srv = await startTestServer({
    plantnetApiKey: secretValue,
    geminiApiKey: ""
  });
  try {
    const res = await fetch(`${srv.baseUrl}/health`);
    assert.equal(res.status, 200);
    const bodyText = await res.text();
    assert.equal(bodyText.includes(secretValue), false);
    const json = JSON.parse(bodyText);
    assert.equal(json.status, "ok");
    assert.equal(json.providers.plantnetConfigured, true);
    assert.equal(json.providers.geminiVisionConfigured, false);
  } finally {
    await srv.close();
  }
});

test("POST /api/v1/plantnet/identify returns 503 when PLANTNET_API_KEY is missing", async () => {
  const srv = await startTestServer({ plantnetApiKey: "" });
  try {
    const res = await fetch(`${srv.baseUrl}/api/v1/plantnet/identify`, {
      method: "POST",
      body: buildPhotoForm()
    });
    assert.equal(res.status, 503);
    const json = await res.json();
    assert.equal(json.errorCode, "PLANTNET_NOT_CONFIGURED");
  } finally {
    await srv.close();
  }
});

test("POST /api/v1/plantnet/identify rejects spoofed non-image payload via magic bytes", async () => {
  const srv = await startTestServer({ plantnetApiKey: "valid_plantnet_key_123" });
  try {
    const res = await fetch(`${srv.baseUrl}/api/v1/plantnet/identify`, {
      method: "POST",
      body: buildPhotoForm([{ buffer: FAKE_TEXT, name: "spoof.jpg", type: "image/jpeg", organ: "leaf" }])
    });
    assert.equal(res.status, 415);
    const json = await res.json();
    assert.equal(json.errorCode, "UNSUPPORTED_MEDIA_TYPE");
  } finally {
    await srv.close();
  }
});

test("POST /api/v1/plantnet/identify forwards valid JPEG/PNG to Pl@ntNet v2 and returns normalized JSON", async () => {
  let capturedUrl = "";
  const secretKey = "pn_live_secret_987654";

  const srv = await startTestServer({
    plantnetApiKey: secretKey,
    fetchImpl: async (url) => {
      capturedUrl = String(url);
      return new Response(
        JSON.stringify({
          bestMatch: "Vernonia amygdalina Delile",
          version: "2026-03-20",
          remainingIdentificationRequests: 499,
          results: [
            {
              score: 0.78,
              species: {
                scientificNameWithoutAuthor: "Vernonia amygdalina",
                scientificName: "Vernonia amygdalina Delile",
                scientificNameAuthorship: "Delile",
                genus: { scientificNameWithoutAuthor: "Vernonia" },
                family: { scientificNameWithoutAuthor: "Asteraceae" },
                commonNames: ["Bitter leaf"]
              },
              gbif: { id: "3129211" },
              powo: { id: "258118-1" }
            }
          ]
        }),
        { status: 200, headers: { "Content-Type": "application/json" } }
      );
    }
  });

  try {
    const res = await fetch(`${srv.baseUrl}/api/v1/plantnet/identify?lang=en`, {
      method: "POST",
      body: buildPhotoForm([
        { buffer: VALID_JPEG, name: "leaf.jpg", type: "image/jpeg", organ: "leaf" },
        { buffer: VALID_PNG, name: "flower.png", type: "image/png", organ: "flower" }
      ])
    });

    assert.equal(res.status, 200);
    assert.ok(capturedUrl.startsWith("https://my-api.plantnet.org/v2/identify/all?"));
    assert.ok(capturedUrl.includes(`api-key=${secretKey}`));

    const raw = await res.text();
    assert.equal(raw.includes(secretKey), false);
    const json = JSON.parse(raw);
    assert.equal(json.ok, true);
    assert.equal(json.matched, true);
    assert.equal(json.results[0].species.scientificNameWithoutAuthor, "Vernonia amygdalina");
    assert.equal(json.results[0].species.family, "Asteraceae");
    assert.equal(json.results[0].score, 0.78);
  } finally {
    await srv.close();
  }
});

test("Upstream Pl@ntNet 401/429/404 never leak secret key in error payloads", async () => {
  const secretKey = "pn_secret_should_never_leak";
  const srv = await startTestServer({
    plantnetApiKey: secretKey,
    fetchImpl: async () => new Response(JSON.stringify({ message: "Unauthorized" }), { status: 401 })
  });

  try {
    const res = await fetch(`${srv.baseUrl}/api/v1/plantnet/identify`, {
      method: "POST",
      body: buildPhotoForm()
    });
    assert.equal(res.status, 502);
    const raw = await res.text();
    assert.equal(raw.includes(secretKey), false);
    const json = JSON.parse(raw);
    assert.equal(json.errorCode, "UPSTREAM_AUTH_ERROR");
  } finally {
    await srv.close();
  }
});

test("Pl@ntNet 404 Species not found normalizes into matched=false empty list", async () => {
  const srv = await startTestServer({
    plantnetApiKey: "pn_secret_123456",
    fetchImpl: async () => new Response(JSON.stringify({ message: "Species not found" }), { status: 404 })
  });

  try {
    const res = await fetch(`${srv.baseUrl}/api/v1/plantnet/identify`, {
      method: "POST",
      body: buildPhotoForm()
    });
    assert.equal(res.status, 200);
    const json = await res.json();
    assert.equal(json.ok, true);
    assert.equal(json.matched, false);
    assert.deepEqual(json.results, []);
  } finally {
    await srv.close();
  }
});

test("POST /api/v1/gemini/identify returns 503 if GEMINI_API_KEY missing and succeeds cleanly when configured", async () => {
  const srvMissing = await startTestServer({ geminiApiKey: "" });
  try {
    const resMissing = await fetch(`${srvMissing.baseUrl}/api/v1/gemini/identify`, {
      method: "POST",
      body: buildPhotoForm()
    });
    assert.equal(resMissing.status, 503);
    assert.equal((await resMissing.json()).errorCode, "GEMINI_NOT_CONFIGURED");
  } finally {
    await srvMissing.close();
  }

  const geminiSecret = "AIza_fake_server_side_key_123";
  let capturedHeaders = null;
  const srvOk = await startTestServer({
    geminiApiKey: geminiSecret,
    fetchImpl: async (_url, init) => {
      capturedHeaders = init.headers;
      return new Response(
        JSON.stringify({
          candidates: [
            {
              content: {
                parts: [
                  {
                    text: JSON.stringify({
                      scientificName: "Artemisia afra",
                      authorship: "Jacq. ex Willd.",
                      genus: "Artemisia",
                      family: "Asteraceae",
                      commonNames: ["African wormwood"],
                      morphologicalObservations: "Finely dissected silvery-green foliage.",
                      isUncertain: true,
                      uncertaintyReason: "No capitula flowers visible.",
                      plausibleAlternatives: []
                    })
                  }
                ]
              }
            }
          ]
        }),
        { status: 200, headers: { "Content-Type": "application/json" } }
      );
    }
  });

  try {
    const resOk = await fetch(`${srvOk.baseUrl}/api/v1/gemini/identify`, {
      method: "POST",
      body: buildPhotoForm()
    });
    assert.equal(resOk.status, 200);
    assert.equal(capturedHeaders["x-goog-api-key"], geminiSecret);
    const raw = await resOk.text();
    assert.equal(raw.includes(geminiSecret), false);
    const json = JSON.parse(raw);
    assert.equal(json.ok, true);
    assert.equal(json.provider, "gemini_vision");
    assert.equal(json.candidate.scientificName, "Artemisia afra");
    assert.equal(json.candidate.isUncertain, true);
  } finally {
    await srvOk.close();
  }
});

test("Rate limiter returns 429 after exceeding maxRequests in window", async () => {
  const srv = await startTestServer({
    plantnetApiKey: "pn_secret_123456",
    rateLimitWindowMs: 60_000,
    rateLimitMaxRequests: 2,
    fetchImpl: async () => new Response(JSON.stringify({ results: [] }), { status: 200 })
  });

  try {
    const r1 = await fetch(`${srv.baseUrl}/api/v1/plantnet/identify`, { method: "POST", body: buildPhotoForm() });
    const r2 = await fetch(`${srv.baseUrl}/api/v1/plantnet/identify`, { method: "POST", body: buildPhotoForm() });
    const r3 = await fetch(`${srv.baseUrl}/api/v1/plantnet/identify`, { method: "POST", body: buildPhotoForm() });
    assert.equal(r1.status, 200);
    assert.equal(r2.status, 200);
    assert.equal(r3.status, 429);
    assert.equal((await r3.json()).errorCode, "RATE_LIMITED");
  } finally {
    await srv.close();
  }
});
