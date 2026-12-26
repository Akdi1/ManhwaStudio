# وسيط الذكاء الاصطناعي — ManhwaStudio (وضع 0 درهم)

هذا Cloudflare Worker هو البوابة الخادمية لتطبيق Android. الإعداد الافتراضي يعطل جميع طلبات الذكاء الاصطناعي السحابية حتى لا تُرسل بيانات أو تُستهلك حصص دون قرار واعٍ.

## سياسة الميزانية الصفرية

- OpenAI API وClaude API محظوران داخل Worker من جهة الخادم، حتى لو حاول عميل إرسال طلب مباشر إليهما.
- التطبيق يعرض Gemini وحده في وضع 0 درهم.
- Gemini API ليس مضموناً أن يكون مجانياً لكل حساب أو منطقة أو نموذج. لا تفعّل الطلبات قبل التحقق من أن حسابك على مستوى مجاني، وأن الفوترة المدفوعة غير مفعلة.
- إذا لم يتوفر مستوى مجاني، اترك الطلبات معطلة. لا يوجد حالياً بديل محلي يقوم بالتفريغ الصوتي والتحليل الدلالي كاملاً.
- لا تضف بطاقة بنكية ولا تفعّل خطة مدفوعة لهذا المشروع.
- ابقَ على خطة Cloudflare المجانية، وتوقف عند بلوغ حدودها.

## المسارات

- `GET /health` — فحص الخدمة دون إرسال بيانات.
- `POST /v1/transcribe/gemini` و`POST /v1/analyze/gemini` — متوقفان افتراضياً.
- مسارات OpenAI وClaude ترجع `403 PAID_PROVIDER_DISABLED` دائماً في هذا الإصدار.

كل مسارات POST تتطلب:
`Authorization: Bearer <APP_ACCESS_TOKEN>`

## الأسرار

أضف من Cloudflare Dashboard → Workers & Pages → Worker → Settings → Variables and Secrets كـ **Secrets**:

```text
APP_ACCESS_TOKEN
GEMINI_API_KEY
```

لا تضف مفاتيح OpenAI أو Anthropic في هذا الوضع. لا تحفظ مفاتيح مزودي الذكاء الاصطناعي في GitHub أو داخل APK. التطبيق يحتاج فقط عنوان Worker ورمز `APP_ACCESS_TOKEN`.

## الإعداد الآمن

1. اترك `AI_REQUESTS_ENABLED=false` كما هو في `wrangler.toml`.
2. أضف `APP_ACCESS_TOKEN` إلى Cloudflare Secret حتى يعمل فحص `/health`.
3. لا تحتاج إلى إضافة `GEMINI_API_KEY` ما دامت الطلبات معطلة.
4. يمكن نشر Worker وفحص اتصاله دون تشغيل خدمات الذكاء الاصطناعي.
5. أدخل عنوان Worker ورمز الوصول في التطبيق واضغط «اختبار اتصال Worker».
6. لا تغيّر `AI_REQUESTS_ENABLED` إلى `true` إلا إذا تحققت بنفسك من أن Gemini API متاح لك مجاناً دون فوترة، ووافقت على حدود الاستخدام. لا توجد ضمانة عامة بأن API مجاني.

## GitHub Actions للنشر

في GitHub → Settings → Secrets and variables → Actions أضف سرّي النشر فقط:

- `CLOUDFLARE_API_TOKEN`
- `CLOUDFLARE_ACCOUNT_ID`

أنشئ Cloudflare API Token بصلاحية تعديل Workers Scripts للحساب المطلوب فقط. مفاتيح Gemini وOpenAI وClaude لا توضع في GitHub. استخدم Actions → Deploy ManhwaStudio AI Worker للنشر اليدوي. النشر لا يفعّل طلبات الذكاء الاصطناعي؛ تظل معطلة.

## حدود النسخة

- ضغط الصور يتم محلياً على الهاتف.
- ترتيب الصور يبقى ترتيب المستخدم ولا يعاد ترتيبه.
- التفريغ الصوتي والتحليل الدلالي لا يعملان محلياً حالياً.
- التوقيتات الناتجة من Gemini تقديرية وليست محاذاة كلمة بكلمة، ويجب مراجعتها.
- ملف JSON لا يضيف التوقيتات مباشرة إلى ملف `.kine` أو timeline في KineMaster.
- لا يوجد حد إنفاق برمجي لدى Gemini؛ لذلك تعطيل الطلبات هو الإجراء الوحيد الذي يضمن عدم استهلاك API من هذا التطبيق.
