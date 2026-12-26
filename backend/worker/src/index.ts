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
    if (!body.audio.data || body.audio.data.length > 34 * 1024 * 1024) {
      throw new Error("حجم التسجيل أكبر من حد هذه النسخة؛ قسّمه إلى أجزاء أصغر أولاً");
    }
  }
  if (body.transcript && body.transcript.length > 500_000) throw new Error("النص المفرغ طويل جداً");
}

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
لا تخترع أحداثاً أو أزمنة دقيقة غير مدعومة؛ إذا تعذر تحديد توقيت صورة، أعد JSON يحوي error وسبباً واضحاً.
`;function makePrompt(body: JsonBody): string {
  const duration = Number.isFinite(body.durationMs) && (body.durationMs ?? 0) > 0
    ? `\nمدة التسجيل الكاملة بالميلي ثانية: ${body.durationMs}.`
    : "\nمدة التسجيل غير محددة؛ لا تخترع توقيت النهاية.";
  const offset = body.imageOffset ?? 0;
  const total = body.totalImages ?? (body.images?.length ?? 0);
  return ((body.prompt ?? TIMELINE_INSTRUCTIONS) +
    duration +
    `\nعدد الصور في المشروع كله: ${total}. هذه المجموعة تبدأ من رقم الصورة العالمي ${offset} (ترقيم يبدأ من صفر).`).slice(0, 30_000);
}async function geminiTranscribe(body: JsonBody, env: Env): Promise<Response> {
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
    return reply(200, { provider: "GEMINI", model, transcript: parsed.transcript ?? "", segments: parsed.segments ?? [] });
  } catch {
    return reply(200, { provider: "GEMINI", model, transcript: output, segments: [] });
  }
}

async function gemini(body: JsonBody, env: Env): Promise<Response> {
  if (!env.GEMINI_API_KEY) return reply(503, { error: "GEMINI_NOT_CONFIGURED" });
  if (!body.transcript || !body.images?.length) return reply(400, { error: "TRANSCRIPT_AND_IMAGES_REQUIRED" });
  const offset = body.imageOffset ?? 0;
  const parts: unknown[] = [
    { text: makePrompt(body) + "\\nالنص المفرغ كاملاً:\\n" + body.transcript },
    ...body.images.map((image, index) => ({
      text: `الصورة ذات الرقم العالمي ${offset + index}`,
      inline_data: { mime_type: image.mimeType, data: image.data }
    }))
  ];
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
  const text = data?.candidates?.[0]?.content?.parts?.map((p: any) => p.text ?? "").join("") ?? "";
  return reply(200, { provider: "GEMINI", model, output: text });
}
