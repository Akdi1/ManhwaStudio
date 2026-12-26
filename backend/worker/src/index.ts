export interface Env {
  APP_ACCESS_TOKEN: string;
  GEMINI_API_KEY?: string;
  OPENAI_API_KEY?: string;
  ANTHROPIC_API_KEY?: string;
  GEMINI_MODEL?: string;
  OPENAI_MODEL?: string;
  ANTHROPIC_MODEL?: string;
  AI_REQUESTS_ENABLED?: string;
}

type ImageInput = { mimeType: string; data: string };
type AudioInput = { mimeType: string; data: string; fileName?: string };
type JsonBody = {
  audio?: AudioInput;
  images?: ImageInput[];
  transcript?: string;
  durationMs?: number;
  prompt?: string;
};

const JSON_HEADERS = { "content-type": "application/json; charset=utf-8" };
const MAX_BODY_BYTES = 18 * 1024 * 1024;
const MAX_IMAGES = 80;
const ALLOWED_IMAGE_TYPES = new Set(["image/jpeg", "image/png", "image/webp"]);
const ALLOWED_AUDIO_TYPES = new Set([
  "audio/mpeg", "audio/mp3", "audio/mp4", "audio/m4a", "audio/wav",
  "audio/x-wav", "audio/aac", "audio/ogg", "audio/webm", "audio/flac"
]);

function reply(status: number, value: unknown): Response {
  return new Response(JSON.stringify(value), { status, headers: JSON_HEADERS });
}

function safeEqual(a: string, b: string): boolean {
  if (a.length !== b.length) return false;
  let diff = 0;
  for (let i = 0; i < a.length; i++) diff |= a.charCodeAt(i) ^ b.charCodeAt(i);
  return diff === 0;
}

function decodeBase64(value: string): Uint8Array {
  const binary = atob(value);
  const bytes = new Uint8Array(binary.length);
  for (let i = 0; i < binary.length; i++) bytes[i] = binary.charCodeAt(i);
  return bytes;
}

function validateImage(image: ImageInput): void {
  if (!ALLOWED_IMAGE_TYPES.has(image.mimeType)) throw new Error("نوع صورة غير مدعوم");
  if (!image.data || image.data.length > 8 * 1024 * 1024) throw new Error("حجم الصورة غير صالح");
}

function validateBody(body: JsonBody): void {
  if (body.images && body.images.length > MAX_IMAGES) throw new Error("عدد الصور يتجاوز الحد المسموح");
  for (const image of body.images ?? []) validateImage(image);
  if (body.audio) {
    if (!ALLOWED_AUDIO_TYPES.has(body.audio.mimeType)) throw new Error("نوع التسجيل الصوتي غير مدعوم");
    if (!body.audio.data || body.audio.data.length > 16 * 1024 * 1024) {
      throw new Error("حجم التسجيل أكبر من حد هذه النسخة؛ قسّمه إلى أجزاء أصغر أولاً");
    }
  }
  if (body.transcript && body.transcript.length > 500_000) throw new Error("النص المفرغ طويل جداً");
}

const TIMELINE_INSTRUCTIONS = `
أنت محلل دلالي لمزامنة صور مانغا مرتبة مسبقاً مع تسجيل صوتي.
لا تغيّر ترتيب الصور ولا تحذف صورة ولا تضف صوراً. الصور مرقمة حسب ترتيب المستخدم.
أنشئ JSON فقط بالشكل:
{"transcript":"النص المسموع أو ملخصه","cues":[{"imageIndex":0,"startMs":0,"endMs":1000,"reason":"سبب ظهور الصورة"}]}
يجب أن يحتوي cues على عنصر واحد بالضبط لكل صورة وبالترتيب نفسه.
يجب أن تبدأ أول صورة عند 0، وأن تكون الفترات متصلة بلا فجوات أو تداخلات،
وأن تنتهي الصورة الأخيرة عند مدة الصوت التي يذكرها المستخدم في الطلب.
إذا لم تتوفر مدة الصوت أو تعذر فهم التوقيت، اذكر ذلك في حقل error ولا تخترع توقيتات.
`;

function makePrompt(body: JsonBody): string {
  const duration = Number.isFinite(body.durationMs) && (body.durationMs ?? 0) > 0
    ? `\\nمدة التسجيل الكاملة بالميلي ثانية: ${body.durationMs}. يجب أن ينتهي آخر cue عند هذه القيمة.`
    : "\\nمدة التسجيل غير محددة؛ لا تخترع توقيت النهاية.";
  return ((body.prompt ?? TIMELINE_INSTRUCTIONS) + duration).slice(0, 30_000);
}

async function gemini(body: JsonBody, env: Env): Promise<Response> {
  if (!env.GEMINI_API_KEY) return reply(503, { error: "GEMINI_NOT_CONFIGURED" });
  if (!body.audio || !body.images?.length) return reply(400, { error: "AUDIO_AND_IMAGES_REQUIRED" });
  const parts: unknown[] = [
    { text: makePrompt(body) },
    { inline_data: { mime_type: body.audio.mimeType, data: body.audio.data } },
    ...body.images.map((image, index) => ({
      text: `الصورة رقم ${index + 1} (index=${index})`,
      inline_data: { mime_type: image.mimeType, data: image.data }
    }))
  ];
  const model = env.GEMINI_MODEL ?? "gemini-2.5-flash";
  const upstream = await fetch(`https://generativelanguage.googleapis.com/v1beta/models/${encodeURIComponent(model)}:generateContent?key=${encodeURIComponent(env.GEMINI_API_KEY)}`, {
    method: "POST",
    headers: { "content-type": "application/json" },
    body: JSON.stringify({
      contents: [{ role: "user", parts }],
      generationConfig: { responseMimeType: "application/json", temperature: 0.1 }
    })
  });
  const data: any = await upstream.json().catch(() => ({}));
  if (!upstream.ok) return reply(upstream.status, { error: "GEMINI_UPSTREAM_ERROR", details: data });
  const text = data?.candidates?.[0]?.content?.parts?.map((p: any) => p.text ?? "").join("") ?? "";
  return reply(200, { provider: "GEMINI", model, output: text });
}

async function openAiTranscribe(body: JsonBody, env: Env): Promise<Response> {
  if (!env.OPENAI_API_KEY) return reply(503, { error: "OPENAI_NOT_CONFIGURED" });
  if (!body.audio) return reply(400, { error: "AUDIO_REQUIRED" });
  const bytes = decodeBase64(body.audio.data);
  const form = new FormData();
  const ext = body.audio.fileName?.split(".").pop()?.replace(/[^a-z0-9]/gi, "") || "mp3";
  form.append("file", new Blob([bytes], { type: body.audio.mimeType }), `recording.${ext}`);
  form.append("model", "whisper-1");
  form.append("response_format", "verbose_json");
  const upstream = await fetch("https://api.openai.com/v1/audio/transcriptions", {
    method: "POST",
    headers: { authorization: `Bearer ${env.OPENAI_API_KEY}` },
    body: form
  });
  const data = await upstream.json().catch(() => ({}));
  if (!upstream.ok) return reply(upstream.status, { error: "OPENAI_TRANSCRIPTION_ERROR", details: data });
  return reply(200, { provider: "OPENAI", transcript: data.text ?? "", segments: data.segments ?? [] });
}

async function openAiAnalyze(body: JsonBody, env: Env): Promise<Response> {
  if (!env.OPENAI_API_KEY) return reply(503, { error: "OPENAI_NOT_CONFIGURED" });
  if (!body.transcript || !body.images?.length) return reply(400, { error: "TRANSCRIPT_AND_IMAGES_REQUIRED" });
  const content: unknown[] = [{ type: "text", text: makePrompt(body) + "\nالنص المفرغ:\n" + body.transcript }];
  for (const image of body.images) {
    content.push({ type: "image_url", image_url: { url: `data:${image.mimeType};base64,${image.data}` } });
  }
  const upstream = await fetch("https://api.openai.com/v1/chat/completions", {
    method: "POST",
    headers: { authorization: `Bearer ${env.OPENAI_API_KEY}`, "content-type": "application/json" },
    body: JSON.stringify({
      model: env.OPENAI_MODEL ?? "gpt-4.1-mini",
      messages: [{ role: "user", content }],
      response_format: { type: "json_object" },
      temperature: 0.1
    })
  });
  const data: any = await upstream.json().catch(() => ({}));
  if (!upstream.ok) return reply(upstream.status, { error: "OPENAI_ANALYSIS_ERROR", details: data });
  return reply(200, { provider: "OPENAI", model: data.model, output: data.choices?.[0]?.message?.content ?? "" });
}

async function claudeAnalyze(body: JsonBody, env: Env): Promise<Response> {
  if (!env.ANTHROPIC_API_KEY) return reply(503, { error: "ANTHROPIC_NOT_CONFIGURED" });
  if (!body.transcript || !body.images?.length) return reply(400, { error: "TRANSCRIPT_AND_IMAGES_REQUIRED" });
  const content: unknown[] = [{ type: "text", text: makePrompt(body) + "\nالنص المفرغ:\n" + body.transcript }];
  for (const image of body.images) {
    content.push({
      type: "image",
      source: { type: "base64", media_type: image.mimeType, data: image.data }
    });
  }
  const upstream = await fetch("https://api.anthropic.com/v1/messages", {
    method: "POST",
    headers: {
      "x-api-key": env.ANTHROPIC_API_KEY,
      "anthropic-version": "2023-06-01",
      "content-type": "application/json"
    },
    body: JSON.stringify({
      model: env.ANTHROPIC_MODEL ?? "claude-sonnet-4-20250514",
      max_tokens: 8000,
      temperature: 0.1,
      messages: [{ role: "user", content }]
    })
  });
  const data: any = await upstream.json().catch(() => ({}));
  if (!upstream.ok) return reply(upstream.status, { error: "ANTHROPIC_ANALYSIS_ERROR", details: data });
  const output = data.content?.filter((p: any) => p.type === "text").map((p: any) => p.text).join("\n") ?? "";
  return reply(200, { provider: "ANTHROPIC", model: data.model, output });
}

export default {
  async fetch(request: Request, env: Env): Promise<Response> {
    if (request.method === "OPTIONS") {
      return new Response(null, { status: 204, headers: {
        "access-control-allow-methods": "POST, OPTIONS",
        "access-control-allow-headers": "authorization, content-type",
        "access-control-max-age": "86400"
      }});
    }
    const url = new URL(request.url);
    if (request.method === "GET" && url.pathname === "/health") {
      return reply(200, { ok: true, service: "manhwa-studio-ai-gateway" });
    }
    if (request.method !== "POST") return reply(405, { error: "METHOD_NOT_ALLOWED" });
    if (!env.APP_ACCESS_TOKEN) return reply(503, { error: "GATEWAY_AUTH_NOT_CONFIGURED" });
    if (env.AI_REQUESTS_ENABLED !== "true") return reply(403, { error: "AI_REQUESTS_DISABLED", message: "تم إيقاف طلبات المزودين حتى يفعّلها مالك الخدمة صراحة." });
    const auth = request.headers.get("authorization") ?? "";
    if (!auth.startsWith("Bearer ") || !safeEqual(auth.slice(7), env.APP_ACCESS_TOKEN)) {
      return reply(401, { error: "UNAUTHORIZED" });
    }
    const declaredLength = Number(request.headers.get("content-length") ?? "0");
    if (declaredLength > MAX_BODY_BYTES) return reply(413, { error: "REQUEST_TOO_LARGE" });
    let body: JsonBody;
    try {
      const raw = await request.text();
      if (new TextEncoder().encode(raw).byteLength > MAX_BODY_BYTES) return reply(413, { error: "REQUEST_TOO_LARGE" });
      body = JSON.parse(raw);
      validateBody(body);
    } catch (error) {
      return reply(400, { error: "INVALID_REQUEST", message: error instanceof Error ? error.message : "Invalid JSON" });
    }
    try {
      if (url.pathname === "/v1/analyze/gemini") return await gemini(body, env);
      if (url.pathname === "/v1/transcribe/openai") return await openAiTranscribe(body, env);
      if (url.pathname === "/v1/analyze/openai") return await openAiAnalyze(body, env);
      if (url.pathname === "/v1/analyze/claude") return await claudeAnalyze(body, env);
      return reply(404, { error: "NOT_FOUND" });
    } catch {
      return reply(502, { error: "UPSTREAM_REQUEST_FAILED" });
    }
  }
};
