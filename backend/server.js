require("dotenv").config();

const { createApp } = require("./src/app");

const port = Number.parseInt(process.env.PORT || "8080", 10) || 8080;
const app = createApp();

app.listen(port, "0.0.0.0", () => {
  const hasPlantNet = Boolean(process.env.PLANTNET_API_KEY && process.env.PLANTNET_API_KEY.trim());
  const hasGemini = Boolean(process.env.GEMINI_API_KEY && process.env.GEMINI_API_KEY.trim());
  // Never log key values or prefixes
  console.log(
    `[green-ai-proxy] Listening on port ${port} (plantnetConfigured=${hasPlantNet}, geminiConfigured=${hasGemini})`
  );
});
