# Green AI Botanical Identification Proxy

Lightweight, stateless **Node.js + Express** security proxy for the Green AI Android application.

## Why This Proxy Exists
- Keeps `PLANTNET_API_KEY` (and optional server-side `GEMINI_API_KEY` for Vision fallback) **strictly on the server**.
- Validates uploaded specimen photographs (count <= 5, <= 6 MB/image, <= 20 MB total, JPEG/PNG magic-byte inspection).
- Enforces security headers (`helmet`), per-IP rate limiting, request timeouts, and sanitized error responses without exposing upstream keys or raw stack traces.

## Endpoints
- `GET /health` — Reports server availability and whether `PLANTNET_API_KEY` / `GEMINI_API_KEY` are configured (returns booleans only, never keys).
- `POST /api/v1/plantnet/identify` — Accepts `multipart/form-data` (`images` up to 5 JPEG/PNG files, `organs`, optional `lang` and `project`), authenticates server-side against `https://my-api.plantnet.org/v2/identify/{project}`, and returns normalized botanical matches.
- `POST /api/v1/gemini/identify` — Optional secondary Vision endpoint used only when requested by the researcher or when Automatic Fallback mode is enabled on Android; authenticates server-side using `GEMINI_API_KEY`.

## Local Development & Testing
```bash
cd backend
npm install
npm test
```
To run locally with environment variables:
```bash
export PLANTNET_API_KEY="your-plantnet-key"
export GEMINI_API_KEY="your-optional-gemini-key"
npm start
```
On Android emulator, use `http://10.0.2.2:8080` in the scanner's Backend Connection dialog.

## Deploy to Google Cloud Run
```bash
cd backend
gcloud run deploy green-ai-plantnet-proxy \
  --source . \
  --region europe-west1 \
  --allow-unauthenticated \
  --set-env-vars="GEMINI_MODEL=gemini-2.5-flash" \
  --set-secrets="PLANTNET_API_KEY=PLANTNET_API_KEY:latest,GEMINI_API_KEY=GEMINI_API_KEY:latest"
```
*(Or set `PLANTNET_API_KEY` and optional `GEMINI_API_KEY` directly in the Cloud Run service **Variables & Secrets** console UI.)*

## Deploy to Render
1. Connect your repository in Render and use `backend/render.yaml` (or create a Web Service with Root Directory `backend`, Build Command `npm ci --omit=dev`, Start Command `node server.js`, Health Check Path `/health`).
2. Add `PLANTNET_API_KEY` (and optional `GEMINI_API_KEY`) in Render **Environment -> Secret Files / Environment Variables**.
3. Copy the resulting `https://...` URL, verify `GET <url>/health`, and paste the URL into Green AI's **Plant Scanner -> Service Connection** dialog (or set `PLANTNET_PROXY_BASE_URL` in your CI/build `.env`).
