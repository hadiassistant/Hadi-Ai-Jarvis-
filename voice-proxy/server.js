import http from "node:http";
import crypto from "node:crypto";
import { Readable } from "node:stream";

/**
 * JARVIS Private Personal Edition — Free-First Strict Two-Voice-Only HTTPS Backend Proxy
 *
 * Supported Backend Modes (VOICE_BACKEND_MODE):
 * - "local_open_source" (default, free-first): Forwards to a 100% free self-hosted open-source voice cloning server
 *   (e.g., XTTS-v2, Chatterbox, or F5-TTS) configured via LOCAL_TTS_SERVER_URL.
 * - "elevenlabs": Uses ElevenLabs API (optional; free tier has monthly credit limits).
 *
 * Security & Voice Integrity Guarantees:
 * - No API keys or private credentials live in the Android APK.
 * - Strict outbound host enforcement: upstream origin comes strictly from server env config
 *   (hardcoded https://api.elevenlabs.io or validated LOCAL_TTS_SERVER_URL) — prevents SSRF.
 * - Strict two-voice allowlist: ONLY ALLOWED_MALE_VOICE_ID and ALLOWED_FEMALE_VOICE_ID are allowed.
 *   Any default, placeholder, or third-party voiceId is rejected with HTTP 403.
 * - Optional Bearer token auth (PROXY_CLIENT_TOKEN) verified with crypto.timingSafeEqual.
 * - Supports real-time streaming (POST /tts/stream), standard synthesis (POST /tts),
 *   and consent-gated voice enrollment (POST /enroll).
 */

const PORT = Number.parseInt(process.env.PORT || "8080", 10);
const RAW_BACKEND_MODE = (process.env.VOICE_BACKEND_MODE || "local_open_source").trim().toLowerCase();
const VOICE_BACKEND_MODE = RAW_BACKEND_MODE === "elevenlabs" ? "elevenlabs" : "local_open_source";

const ELEVENLABS_BASE = "https://api.elevenlabs.io";
const ELEVENLABS_API_KEY = (process.env.ELEVENLABS_API_KEY || "").trim();
const LOCAL_TTS_SERVER_URL = parseSafeBaseUrl(process.env.LOCAL_TTS_SERVER_URL || "");
const ALLOWED_MALE_VOICE_ID = (process.env.ALLOWED_MALE_VOICE_ID || "").trim();
const ALLOWED_FEMALE_VOICE_ID = (process.env.ALLOWED_FEMALE_VOICE_ID || "").trim();
const PROXY_CLIENT_TOKEN = (process.env.PROXY_CLIENT_TOKEN || "").trim();
const DEFAULT_MODEL_ID = (process.env.DEFAULT_MODEL_ID || "eleven_multilingual_v2").trim();
const MAX_TEXT_LEN = 2500;
const MAX_JSON_BODY_BYTES = 1024 * 64; // 64 KB for TTS requests
const MAX_ENROLL_BODY_BYTES = 1024 * 1024 * 12; // 12 MB for base64 enrollment clip

function parseSafeBaseUrl(raw) {
  const trimmed = raw.trim().replace(/\/+$/, "");
  if (!trimmed) return "";
  try {
    const u = new URL(trimmed);
    if (u.protocol !== "http:" && u.protocol !== "https:") return "";
    if (!u.hostname) return "";
    return `${u.origin}${u.pathname === "/" ? "" : u.pathname.replace(/\/+$/, "")}`;
  } catch {
    return "";
  }
}

function allowedVoiceIds() {
  return new Set([ALLOWED_MALE_VOICE_ID, ALLOWED_FEMALE_VOICE_ID].filter((v) => v.length >= 8));
}

function sendJson(res, statusCode, obj) {
  const body = JSON.stringify(obj);
  res.writeHead(statusCode, {
    "Content-Type": "application/json; charset=utf-8",
    "Cache-Control": "no-store",
    "X-Content-Type-Options": "nosniff",
  });
  res.end(body);
}

function isAuthorized(req) {
  if (!PROXY_CLIENT_TOKEN) return true; // Optional when fronted by Cloud Run IAM / Tunnel auth
  const auth = req.headers["authorization"] || "";
  if (!auth.startsWith("Bearer ")) return false;
  const presented = auth.slice(7).trim();
  const a = Buffer.from(presented, "utf8");
  const b = Buffer.from(PROXY_CLIENT_TOKEN, "utf8");
  if (a.length !== b.length) return false;
  return crypto.timingSafeEqual(a, b);
}

function readJsonBody(req, maxBytes) {
  return new Promise((resolve, reject) => {
    let total = 0;
    const chunks = [];
    req.on("data", (chunk) => {
      total += chunk.length;
      if (total > maxBytes) {
        reject(Object.assign(new Error("Payload too large"), { statusCode: 413 }));
        req.destroy();
        return;
      }
      chunks.push(chunk);
    });
    req.on("end", () => {
      try {
        const raw = Buffer.concat(chunks).toString("utf8");
        resolve(raw ? JSON.parse(raw) : {});
      } catch {
        reject(Object.assign(new Error("Invalid JSON body"), { statusCode: 400 }));
      }
    });
    req.on("error", reject);
  });
}

function clamp(num, min, max, fallback) {
  const n = Number(num);
  if (!Number.isFinite(n)) return fallback;
  return Math.min(max, Math.max(min, n));
}

function validateTtsRequest(body) {
  const voiceId = String(body.voiceId || "").trim();
  const text = String(body.text || "").trim();
  const modelId = String(body.modelId || DEFAULT_MODEL_ID).trim();
  const languageTag = String(body.languageTag || body.language || "bn").trim();

  if (!text || text.length > MAX_TEXT_LEN) {
    return { error: `Text must be between 1 and ${MAX_TEXT_LEN} characters.`, status: 400 };
  }
  const allowlist = allowedVoiceIds();
  if (allowlist.size === 0) {
    return {
      error: "No authorized voice IDs are configured on the server (ALLOWED_MALE_VOICE_ID / ALLOWED_FEMALE_VOICE_ID).",
      status: 503,
    };
  }
  if (!allowlist.has(voiceId)) {
    return {
      error: "Rejected: voiceId is not one of the two owner-authorized voice IDs. Fallback voices are forbidden.",
      status: 403,
    };
  }
  if (!/^[a-zA-Z0-9_-]{3,64}$/.test(modelId)) {
    return { error: "Invalid modelId format.", status: 400 };
  }
  if (!/^[a-zA-Z0-9_-]{2,16}$/.test(languageTag)) {
    return { error: "Invalid languageTag format.", status: 400 };
  }

  return {
    voiceId,
    text,
    modelId,
    languageTag,
    emotion: String(body.emotion || "neutral").trim().slice(0, 32),
    voiceSettings: {
      stability: clamp(body.stability, 0.0, 1.0, 0.5),
      similarity_boost: clamp(body.similarityBoost, 0.0, 1.0, 0.88),
      style: clamp(body.style, 0.0, 1.0, 0.35),
      use_speaker_boost: true,
      speed: clamp(body.speed, 0.7, 1.2, 1.0),
    },
  };
}

async function handleLocalOpenSourceTts(res, parsed, streamMode) {
  if (!LOCAL_TTS_SERVER_URL) {
    return sendJson(res, 503, {
      error: "LOCAL_TTS_SERVER_URL is not configured for local_open_source mode. Start your XTTS-v2/Chatterbox/F5-TTS server and set LOCAL_TTS_SERVER_URL.",
    });
  }

  const upstreamPath = streamMode ? "/tts/stream" : "/tts";
  const upstreamRes = await fetch(`${LOCAL_TTS_SERVER_URL}${upstreamPath}`, {
    method: "POST",
    headers: {
      "Content-Type": "application/json",
      Accept: "audio/mpeg, audio/wav",
    },
    body: JSON.stringify({
      voiceId: parsed.voiceId,
      text: parsed.text,
      language: parsed.languageTag,
      speed: parsed.voiceSettings.speed,
      emotion: parsed.emotion,
    }),
  });

  if (!upstreamRes.ok) {
    const errText = await upstreamRes.text().catch(() => "");
    console.error(`Local open-source TTS failed (${upstreamRes.status}): ${errText.slice(0, 240)}`);
    if (streamMode && upstreamRes.status === 404) {
      // Allow Android client to fall back to standard /tts on the exact same proxy & voiceId
      return sendJson(res, 404, {
        error: "Streaming endpoint /tts/stream is not exposed by local TTS backend; retry /tts.",
      });
    }
    return sendJson(res, upstreamRes.status === 429 ? 429 : 502, {
      error: `Local open-source TTS backend returned HTTP ${upstreamRes.status}. No fallback voice was used.`,
    });
  }

  const contentType = upstreamRes.headers.get("content-type") || "audio/wav";
  res.writeHead(200, {
    "Content-Type": contentType.startsWith("audio/") ? contentType : "audio/wav",
    "Cache-Control": "no-store",
    "X-Jarvis-Voice-Strict": "true",
    "X-Jarvis-Backend-Mode": "local_open_source",
    "X-Content-Type-Options": "nosniff",
  });

  if (streamMode && upstreamRes.body) {
    Readable.fromWeb(upstreamRes.body).pipe(res);
  } else {
    const buf = Buffer.from(await upstreamRes.arrayBuffer());
    res.end(buf);
  }
}

async function handleElevenLabsTts(res, parsed, streamMode) {
  if (!ELEVENLABS_API_KEY) {
    return sendJson(res, 503, { error: "ELEVENLABS_API_KEY is not configured on the server." });
  }

  const upstreamPath = streamMode
    ? `/v1/text-to-speech/${encodeURIComponent(parsed.voiceId)}/stream`
    : `/v1/text-to-speech/${encodeURIComponent(parsed.voiceId)}`;

  const upstreamRes = await fetch(`${ELEVENLABS_BASE}${upstreamPath}`, {
    method: "POST",
    headers: {
      "xi-api-key": ELEVENLABS_API_KEY,
      "Content-Type": "application/json",
      Accept: "audio/mpeg",
    },
    body: JSON.stringify({
      text: parsed.text,
      model_id: parsed.modelId,
      voice_settings: parsed.voiceSettings,
    }),
  });

  if (!upstreamRes.ok) {
    const errText = await upstreamRes.text().catch(() => "");
    console.error(`Upstream TTS failed (${upstreamRes.status}): ${errText.slice(0, 240)}`);
    return sendJson(res, upstreamRes.status === 429 ? 429 : 502, {
      error: `Authorized voice provider returned HTTP ${upstreamRes.status}. No fallback voice was used.`,
    });
  }

  res.writeHead(200, {
    "Content-Type": "audio/mpeg",
    "Cache-Control": "no-store",
    "X-Jarvis-Voice-Strict": "true",
    "X-Jarvis-Backend-Mode": "elevenlabs",
    "X-Content-Type-Options": "nosniff",
  });

  if (streamMode && upstreamRes.body) {
    Readable.fromWeb(upstreamRes.body).pipe(res);
  } else {
    const buf = Buffer.from(await upstreamRes.arrayBuffer());
    res.end(buf);
  }
}

async function handleTts(req, res, streamMode) {
  const body = await readJsonBody(req, MAX_JSON_BODY_BYTES);
  const parsed = validateTtsRequest(body);
  if (parsed.error) {
    return sendJson(res, parsed.status, { error: parsed.error });
  }

  if (VOICE_BACKEND_MODE === "local_open_source") {
    return handleLocalOpenSourceTts(res, parsed, streamMode);
  }
  return handleElevenLabsTts(res, parsed, streamMode);
}

async function handleEnroll(req, res) {
  if (VOICE_BACKEND_MODE === "local_open_source") {
    return sendJson(res, 501, {
      error: "In local_open_source mode, enroll your two clean, consent-verified reference WAV files directly inside your XTTS-v2/Chatterbox/F5-TTS server directory and map their IDs to ALLOWED_MALE_VOICE_ID and ALLOWED_FEMALE_VOICE_ID.",
    });
  }
  if (!ELEVENLABS_API_KEY) {
    return sendJson(res, 503, { error: "ELEVENLABS_API_KEY is not configured on the server." });
  }
  const body = await readJsonBody(req, MAX_ENROLL_BODY_BYTES);
  const name = String(body.name || "").trim();
  const gender = String(body.gender || "").toUpperCase();
  const consentConfirmed = body.consentConfirmed === true;
  const note = String(body.speakerAuthorizationNote || "").trim();
  const audioBase64 = String(body.audioBase64 || "").trim();
  const mimeType = String(body.mimeType || "audio/wav").trim();

  if (!consentConfirmed || note.length < 10) {
    return sendJson(res, 400, {
      error: "Explicit speaker consent verification (consentConfirmed=true and speakerAuthorizationNote >= 10 chars) is required before voice enrollment.",
    });
  }
  if (!name || (gender !== "MALE" && gender !== "FEMALE")) {
    return sendJson(res, 400, { error: "Provide a valid name and gender ('MALE' or 'FEMALE')." });
  }
  if (!audioBase64) {
    return sendJson(res, 400, { error: "audioBase64 of clean solo speaker recording is required." });
  }

  const audioBuffer = Buffer.from(audioBase64, "base64");
  if (audioBuffer.length < 40_000) {
    return sendJson(res, 400, { error: "Audio sample is too small for reliable voice enrollment." });
  }

  const form = new FormData();
  form.append("name", name);
  form.append("description", `JARVIS ${gender} authorized voice — ${note}`);
  form.append(
    "files",
    new Blob([audioBuffer], { type: mimeType }),
    `jarvis_${gender.toLowerCase()}_clean.wav`,
  );

  const upstreamRes = await fetch(`${ELEVENLABS_BASE}/v1/voices/add`, {
    method: "POST",
    headers: { "xi-api-key": ELEVENLABS_API_KEY },
    body: form,
  });

  const respJson = await upstreamRes.json().catch(() => ({}));
  if (!upstreamRes.ok) {
    console.error(`Voice enrollment failed (${upstreamRes.status})`);
    return sendJson(res, upstreamRes.status, {
      error: respJson.detail?.message || `Voice enrollment failed (HTTP ${upstreamRes.status}).`,
    });
  }

  return sendJson(res, 200, {
    ok: true,
    voiceId: respJson.voice_id || "",
    gender,
    nextStep: `Save voiceId as ALLOWED_${gender}_VOICE_ID on the server and lock it inside the JARVIS Android app.`,
  });
}

const server = http.createServer(async (req, res) => {
  try {
    const reqUrl = new URL(req.url || "/", "http://localhost");
    const path = reqUrl.pathname;

    if (req.method === "GET" && path === "/health") {
      return sendJson(res, 200, {
        ok: true,
        backendMode: VOICE_BACKEND_MODE,
        strictTwoVoiceOnly: true,
        fallbackVoicesAllowed: false,
        providerKeyConfigured: ELEVENLABS_API_KEY.length > 0,
        localTtsConfigured: LOCAL_TTS_SERVER_URL.length > 0,
        maleVoiceConfigured: ALLOWED_MALE_VOICE_ID.length >= 8,
        femaleVoiceConfigured: ALLOWED_FEMALE_VOICE_ID.length >= 8,
        authRequired: PROXY_CLIENT_TOKEN.length > 0,
        streamingSupported: true,
        modelId: DEFAULT_MODEL_ID,
      });
    }

    if (!isAuthorized(req)) {
      return sendJson(res, 401, { error: "Unauthorized proxy request." });
    }

    if (req.method === "POST" && path === "/tts/stream") {
      return await handleTts(req, res, true);
    }
    if (req.method === "POST" && path === "/tts") {
      return await handleTts(req, res, false);
    }
    if (req.method === "POST" && path === "/enroll") {
      return await handleEnroll(req, res);
    }

    return sendJson(res, 404, { error: "Endpoint not found." });
  } catch (err) {
    const status = err?.statusCode || 500;
    console.error("Proxy error:", err?.message || err);
    return sendJson(res, status, { error: err?.message || "Internal proxy error." });
  }
});

server.listen(PORT, () => {
  console.log(`JARVIS strict voice proxy listening on port ${PORT} (mode=${VOICE_BACKEND_MODE})`);
});
