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
  imageOffset?: number;
  totalImages?: number;
  prompt?: string;
};

const JSON_HEADERS = { "content-type": "application/json; charset=utf-8" };
const MAX_BODY_BYTES = 40 * 1024 * 1024;
const MAX_AUDIO_BASE64_CHARS = 34 * 1024 * 1024;
const MAX_IMAGES = 80;
const ALLOWED_IMAGE_TYPES = new Set(["image/jpeg", "image/png", "image/webp"]);
const ALLOWED_AUDIO_TYPES = new Set([
  "audio/mpeg", "audio/mp3", "audio/mp4", "audio/m4a", "audio/wav",
  "audio/x-wav", "audio/aac", "audio/ogg", "audio/webm", "audio/flac",
  "audio/3gpp", "audio/amr"
]);

const TIMELINE_INSTRUCTIONS = `
أنت محلل دلالي لمزامنة صور مانغا مرتبة مسبقاً مع تسجيل صوتي مفرغ إلى نص.
المستخدم رتب الصور بنفسه. ممنوع تغيير ترتيبها أو حذفها أو إضافة صور أو إعادة ترتيبها.
سترى مجموعة فرعية من الصور، وقد تكون أرقامها العالمية غير متتابعة داخل هذه المجموعة.
أعد JSON فقط بالشكل:
{"cues":[{"imageIndex":0,"startMs":0,"reason":"سبب اختيار لحظة ظهور الصورة"}]}
يجب إرجاع توقيت بداية واحد لكل صورة مرسلة، باستخدام رقمها العالمي الظاهر بجانبها، لا رقمها داخل المجموعة.
startMs هو توقيت مطلق من بداية التسجيل بالميلي ثانية، ويجب أن يكون متزايداً حسب ترتيب الصور.
الصورة الأولى في المشروع تبدأ عند 0. لا تضع endMs؛ التطبيق يحسب نهاية كل صورة من بداية الصورة التالية.
استعمل النص الكامل لفهم سياق القصة، وطابق كل صورة مع لحظة ظهور الحدث أو الشخصية التي تمثلها.
اعتمد على بدايات المقاطع ذات التوقيت الواردة بين الأقواس كمرتكزات زمنية؛ اجعل بداية الصورة عند بداية المقطع الأقرب الذي يطابق محتواها، ولا تخترع توقيتاً داخل الكلام بلا دليل.
لا تخترع أحداثاً أو أزمنة دقيقة غير مدعومة؛ إذا تعذر تحديد توقيت صورة، أعد JSON يحوي error وسبباً واضحاً.
`;

function reply(status: number, value: unknown): Response {
  return new Response(JSON.stringify(value), { status, headers: JSON_HEADERS });
}

class RequestTooLargeError extends Error {
  constructor() {
    super("REQUEST_TOO_LARGE");
    this.name = "RequestTooLargeError";
  }
}

async function readRequestTextWithinLimit(request: Request, maxBytes: number): Promise<string> {
  if (!request.body) return "";
  const reader = request.body.getReader();
  const decoder = new TextDecoder();
  let totalBytes = 0;
  let text = "";
  try {
    while (true) {
      const chunk = await reader.read();
      if (chunk.done) break;
      totalBytes += chunk.value.byteLength;
      if (totalBytes > maxBytes) {
        await reader.cancel("Request body exceeds configured limit");
        throw new RequestTooLargeError();
      }
      text += decoder.decode(chunk.value, { stream: true });
    }
    return text + decoder.decode();
  } finally {
    reader.releaseLock();
  }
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
    if (!body.audio.data || body.audio.data.length > MAX_AUDIO_BASE64_CHARS) {
      throw new Error("حجم التسجيل أكبر من حد هذه النسخة؛ قلّل حجمه أو قسّمه إلى أجزاء أصغر");
    }
  }
  if (body.transcript && body.transcript.length > 500_000) throw new Error("النص المفرغ طويل جداً");
  if (body.durationMs !== undefined && (!Number.isFinite(body.durationMs) || body.durationMs <= 0)) {
    throw new Error("مدة التسجيل غير صالحة");
  }
}

function makePrompt(body: JsonBody): string {
  const duration = Number.isFinite(body.durationMs) && (body.durationMs ?? 0) > 0
    ? `\nمدة التسجيل الكاملة بالميلي ثانية: ${body.durationMs}.`
    : "\nمدة التسجيل غير محددة؛ لا تخترع توقيت النهاية.";
  const offset = body.imageOffset ?? 0;
  const total = body.totalImages ?? (body.images?.length ?? 0);
  return ((body.prompt ?? TIMELINE_INSTRUCTIONS) + duration +
    `\nعدد الصور في المشروع كله: ${total}. هذه المجموعة تبدأ من رقم الصورة العالمي ${offset} (ترقيم يبدأ من صفر).`).slice(0, 30_000);
}

async function geminiAlign(body: JsonBody, env: Env): Promise<Response> {
  if (!env.GEMINI_API_KEY) return reply(503, { error: "GEMINI_NOT_CONFIGURED" });
  if (!body.audio || !body.transcript?.trim()) return reply(400, { error: "AUDIO_AND_USER_TRANSCRIPT_REQUIRED" });
  const prompt = [
    "هذا نص مكتوب مسبقاً ومطابق للتسجيل الصوتي. لا تعِد تفريغ الصوت ولا تعِد صياغة النص.",
    "مهمتك محاذاة النص المعطى مع الصوت: قسّم النص إلى مقاطع متتابعة قصيرة، وأعط لكل مقطع توقيت البداية والنهاية الفعليين بالميلي ثانية كما يُنطق في التسجيل.",
    "لا توزع التوقيتات بالتساوي على طول النص. استمع إلى سرعة النطق والوقفات والصمت، وراعِ الكلمات السريعة والبطيئة.",
    "حافظ على كلمات النص كما هي وبنفس الترتيب. إذا كان جزء من النص غير مسموع أو لا يطابق التسجيل، أعد خطأ واضحاً بدلاً من اختراع توقيت.",
    "أعد JSON فقط بالشكل: {\"transcript\":\"النص كما هو\",\"segments\":[{\"startMs\":0,\"endMs\":2400,\"text\":\"مقطع مطابق حرفياً للنص\"}]}",
    "يجب أن تكون المقاطع غير متداخلة، مع ترك فترات الصمت بين المقاطع عند وجودها.",
    "مدة التسجيل: " + (body.durationMs ?? 0) + " ميلي ثانية.",
    "النص المقدم من المستخدم:\\n" + body.transcript
  ].join("\\n");
  const model = env.GEMINI_MODEL ?? "gemini-2.5-flash";
  const upstream = await fetch("https://generativelanguage.googleapis.com/v1beta/models/" + encodeURIComponent(model) + ":generateContent?key=" + encodeURIComponent(env.GEMINI_API_KEY), {
    method: "POST",
    headers: { "content-type": "application/json" },
    body: JSON.stringify({
      contents: [{ role: "user", parts: [
        { text: prompt },
        { inline_data: { mime_type: body.audio.mimeType, data: body.audio.data } }
      ] }],
      generationConfig: { responseMimeType: "application/json", temperature: 0, maxOutputTokens: 16384 }
    })
  });
  const data: any = await upstream.json().catch(() => ({}));
  if (!upstream.ok) return reply(upstream.status, { error: "GEMINI_UPSTREAM_ERROR", details: data });
  const output = data?.candidates?.[0]?.content?.parts?.map((p: any) => p.text ?? "").join("") ?? "";
  try {
    const parsed = JSON.parse(output);
    const segments = Array.isArray(parsed.segments) ? parsed.segments : [];
    let previousEnd = 0;
    const valid = segments.every((s: any) => {
      const ok = Number.isFinite(s.startMs) && Number.isFinite(s.endMs) &&
        s.startMs >= previousEnd && s.endMs > s.startMs &&
        s.endMs <= (body.durationMs ?? Number.MAX_SAFE_INTEGER) &&
        typeof s.text === "string" && s.text.trim().length > 0;
      if (ok) previousEnd = s.endMs;
      return ok;
    });
    const normalizeForCoverage = (value: string) =>
      value.normalize("NFC").replace(/[\s\p{P}\p{M}\u0640]/gu, "");
    const alignedText = segments.map((s: any) => s.text).join("");
    const coversTranscript =
      normalizeForCoverage(alignedText) === normalizeForCoverage(body.transcript);
    if (!valid || segments.length === 0 || !coversTranscript) {
      return reply(502, {
        error: coversTranscript ? "ALIGNMENT_INVALID" : "ALIGNMENT_INCOMPLETE",
        message: coversTranscript
          ? "تعذر الحصول على مقاطع متتابعة ذات توقيتات صالحة."
          : "لم تغطِّ المقاطع النص الكامل الذي أدخلته؛ أعد المحاولة أو قسّم التسجيل والنص إلى أجزاء."
      });
    }
    return reply(200, { provider: "GEMINI", model, transcript: body.transcript, segments });
  } catch {
    return reply(502, { error: "ALIGNMENT_PARSE_FAILED", message: "تعذر تحليل نتيجة محاذاة النص مع الصوت." });
  }
}

async function geminiTranscribe(body: JsonBody, env: Env): Promise<Response> {
  if (!env.GEMINI_API_KEY) return reply(503, { error: "GEMINI_NOT_CONFIGURED" });
  if (!body.audio) return reply(400, { error: "AUDIO_REQUIRED" });
  const prompt = `فرّغ التسجيل الصوتي كاملاً باللغة الأصلية دون تلخيص. أعد JSON فقط بالشكل:
{"transcript":"النص الكامل","segments":[{"startMs":0,"endMs":2500,"text":"الكلمات المنطوقة"}]}
حاول إعطاء أزمنة بداية ونهاية تقريبية لكل مقطع اعتماداً على التسجيل. مدة التسجيل بالميلي ثانية: ${body.durationMs ?? 0}.`;
  const model = env.GEMINI_MODEL ?? "gemini-2.5-flash";
  const upstream = await fetch(`https://generativelanguage.googleapis.com/v1beta/models/${encodeURIComponent(model)}:generateContent?key=${encodeURIComponent(env.GEMINI_API_KEY)}`, {
    method: "POST",
    headers: { "content-type": "application/json" },
    body: JSON.stringify({
      contents: [{ role: "user", parts: [
        { text: prompt },
        { inline_data: { mime_type: body.audio.mimeType, data: body.audio.data } }
      ] }],
      generationConfig: { responseMimeType: "application/json", temperature: 0.1, maxOutputTokens: 8192 }
    })
  });
  const data: any = await upstream.json().catch(() => ({}));
  if (!upstream.ok) return reply(upstream.status, { error: "GEMINI_UPSTREAM_ERROR", details: data });
  const output = data?.candidates?.[0]?.content?.parts?.map((p: any) => p.text ?? "").join("") ?? "";
  try {
    const parsed = JSON.parse(output);
    const transcript = typeof parsed.transcript === "string" ? parsed.transcript.trim() : "";
    const segments = Array.isArray(parsed.segments) ? parsed.segments : [];
    const normalizeForCoverage = (value: string) =>
      value.normalize("NFC").replace(/[\s\p{P}\p{M}\u0640]/gu, "");
    let previousEnd = 0;
    const validSegments = segments.length > 0 && segments.every((segment: any) => {
      const valid = Number.isFinite(segment.startMs) && Number.isFinite(segment.endMs) &&
        segment.startMs >= previousEnd && segment.endMs > segment.startMs &&
        segment.endMs <= (body.durationMs ?? Number.MAX_SAFE_INTEGER) &&
        typeof segment.text === "string" && segment.text.trim().length > 0;
      if (valid) previousEnd = segment.endMs;
      return valid;
    });
    const coveredText = segments.map((segment: any) =>
      typeof segment.text === "string" ? segment.text : ""
    ).join("");
    const coversTranscript = transcript.length > 0 &&
      normalizeForCoverage(coveredText) === normalizeForCoverage(transcript);
    if (!validSegments || !coversTranscript) {
      return reply(502, {
        error: coversTranscript ? "TRANSCRIPTION_TIMING_INVALID" : "TRANSCRIPTION_INCOMPLETE",
        message: coversTranscript
          ? "أعاد محرك التفريغ مقاطع ذات توقيتات ناقصة أو غير مرتبة أو خارج مدة التسجيل."
          : "لم تغطِّ المقاطع الموقّتة النص المفرغ كاملاً؛ أعد المحاولة أو استخدم تسجيلاً أوضح."
      });
    }
    return reply(200, { provider: "GEMINI", model, transcript, segments });
  } catch {
    return reply(502, {
      error: "TRANSCRIPTION_PARSE_FAILED",
      message: "تعذر تحليل نتيجة تفريغ الصوت إلى نص ومقاطع موقّتة صالحة."
    });
  }
}

async function openAiTranscribe(body: JsonBody, env: Env): Promise<Response> {
  if (!env.OPENAI_API_KEY) return reply(503, { error: "OPENAI_NOT_CONFIGURED" });
  if (!body.audio) return reply(400, { error: "AUDIO_REQUIRED" });
  const bytes = decodeBase64(body.audio.data);
  if (bytes.byteLength > 25 * 1024 * 1024) return reply(413, { error: "OPENAI_AUDIO_LIMIT", message: "التسجيل أكبر من حد OpenAI لهذه الواجهة." });
  const form = new FormData();
  const ext = body.audio.fileName?.split(".").pop()?.replace(/[^a-z0-9]/gi, "") || "mp3";
  const audioBuffer = new ArrayBuffer(bytes.byteLength);
  new Uint8Array(audioBuffer).set(bytes);
  form.append("file", new Blob([audioBuffer], { type: body.audio.mimeType }), `recording.${ext}`);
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

function imageLabel(offset: number, index: number): string {
  return `الصورة ذات الرقم العالمي ${offset + index}`;
}

async function geminiAnalyze(body: JsonBody, env: Env): Promise<Response> {
  if (!env.GEMINI_API_KEY) return reply(503, { error: "GEMINI_NOT_CONFIGURED" });
  if (!body.transcript || !body.images?.length) return reply(400, { error: "TRANSCRIPT_AND_IMAGES_REQUIRED" });
  const offset = body.imageOffset ?? 0;
  const parts: unknown[] = [
    { text: makePrompt(body) + "\nالنص المفرغ كاملاً:\n" + body.transcript }
  ];
  body.images.forEach((image, index) => {
    parts.push({ text: imageLabel(offset, index) });
    parts.push({ inline_data: { mime_type: image.mimeType, data: image.data } });
  });
  const model = env.GEMINI_MODEL ?? "gemini-2.5-flash";
  const upstream = await fetch(`https://generativelanguage.googleapis.com/v1beta/models/${encodeURIComponent(model)}:generateContent?key=${encodeURIComponent(env.GEMINI_API_KEY)}`, {
    method: "POST",
    headers: { "content-type": "application/json" },
    body: JSON.stringify({
      contents: [{ role: "user", parts }],
      generationConfig: { responseMimeType: "application/json", temperature: 0.1, maxOutputTokens: 8192 }
    })
  });
  const data: any = await upstream.json().catch(() => ({}));
  if (!upstream.ok) return reply(upstream.status, { error: "GEMINI_UPSTREAM_ERROR", details: data });
  const output = data?.candidates?.[0]?.content?.parts?.map((p: any) => p.text ?? "").join("") ?? "";
  return reply(200, { provider: "GEMINI", model, output });
}

async function openAiAnalyze(body: JsonBody, env: Env): Promise<Response> {
  if (!env.OPENAI_API_KEY) return reply(503, { error: "OPENAI_NOT_CONFIGURED" });
  if (!body.transcript || !body.images?.length) return reply(400, { error: "TRANSCRIPT_AND_IMAGES_REQUIRED" });
  const offset = body.imageOffset ?? 0;
  const content: unknown[] = [{ type: "text", text: makePrompt(body) + "\nالنص المفرغ كاملاً:\n" + body.transcript }];
  body.images.forEach((image, index) => {
    content.push({ type: "text", text: imageLabel(offset, index) });
    content.push({ type: "image_url", image_url: { url: `data:${image.mimeType};base64,${image.data}` } });
  });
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
  const offset = body.imageOffset ?? 0;
  const content: unknown[] = [{ type: "text", text: makePrompt(body) + "\nالنص المفرغ كاملاً:\n" + body.transcript }];
  body.images.forEach((image, index) => {
    content.push({ type: "text", text: imageLabel(offset, index) });
    content.push({
      type: "image",
      source: { type: "base64", media_type: image.mimeType, data: image.data }
    });
  });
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
      if (!env.APP_ACCESS_TOKEN) return reply(503, { error: "GATEWAY_AUTH_NOT_CONFIGURED" });
      const healthAuth = request.headers.get("authorization") ?? "";
      if (!healthAuth.startsWith("Bearer ") || !safeEqual(healthAuth.slice(7), env.APP_ACCESS_TOKEN)) {
        return reply(401, { error: "UNAUTHORIZED" });
      }
      return reply(200, {
        ok: true,
        service: "manhwa-studio-ai-gateway",
        aiRequestsEnabled: env.AI_REQUESTS_ENABLED === "true",
        providers: {
          gemini: Boolean(env.GEMINI_API_KEY),
          openai: false,
          claude: false
        },
        budgetMode: "ZERO_DIRHAM_GEMINI_ONLY"
      });
    }
    if (request.method !== "POST") return reply(405, { error: "METHOD_NOT_ALLOWED" });
    if (!env.APP_ACCESS_TOKEN) return reply(503, { error: "GATEWAY_AUTH_NOT_CONFIGURED" });
    if (env.AI_REQUESTS_ENABLED !== "true") {
      return reply(403, { error: "AI_REQUESTS_DISABLED", message: "طلبات الذكاء الاصطناعي متوقفة حتى تفعيلها صراحة من إعدادات Worker." });
    }
    const auth = request.headers.get("authorization") ?? "";
    if (!auth.startsWith("Bearer ") || !safeEqual(auth.slice(7), env.APP_ACCESS_TOKEN)) {
      return reply(401, { error: "UNAUTHORIZED" });
    }
    const declaredLength = Number(request.headers.get("content-length") ?? "0");
    if (declaredLength > MAX_BODY_BYTES) return reply(413, { error: "REQUEST_TOO_LARGE" });
    let body: JsonBody;
    try {
      const raw = await readRequestTextWithinLimit(request, MAX_BODY_BYTES);
      body = JSON.parse(raw);
      validateBody(body);
    } catch (error) {
      if (error instanceof RequestTooLargeError) return reply(413, { error: "REQUEST_TOO_LARGE" });
      return reply(400, { error: "INVALID_REQUEST", message: error instanceof Error ? error.message : "Invalid JSON" });
    }
    try {
      // Hard server-side guard: paid providers stay blocked even if AI_REQUESTS_ENABLED is changed.
      if (url.pathname === "/v1/transcribe/openai" ||
          url.pathname === "/v1/analyze/openai" ||
          url.pathname === "/v1/analyze/claude") {
        return reply(403, {
          error: "PAID_PROVIDER_DISABLED",
          message: "تم تعطيل OpenAI وClaude API في وضع 0 درهم."
        });
      }
      if (url.pathname === "/v1/align/gemini") return await geminiAlign(body, env);
      if (url.pathname === "/v1/transcribe/gemini") return await geminiTranscribe(body, env);
      if (url.pathname === "/v1/analyze/gemini") return await geminiAnalyze(body, env);
      return reply(404, { error: "NOT_FOUND" });
    } catch {
      return reply(502, { error: "UPSTREAM_REQUEST_FAILED" });
    }
  }
};
