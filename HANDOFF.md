# Handoff - Backend through Phase 5 (no GUI)

الفرع: `backend-phase5-no-gui`

هذا هو الباك اند كامل لحد Phase 5، بدون واجهة رسومية. الهدف أن التيم يكمل
على نفس الأساس من غير GUI.

## المراحل

### تمت

| Phase | اللي اتعمل |
| --- | --- |
| 1 - Foundation | بروتوكول الطلب/الرد، JSON صارم، UTF-8 صارم، Framing بطول 4 بايت، إعدادات، مخطط SQLite |
| 2 - Registration | تسجيل عام مع مرافقين ورفع إثبات الدفع ومعالجته وتخزينه، منع التكرار، سعة المقاعد، Rate limiting |
| 3 - Admin | دخول الأدمن بـ PBKDF2، Sessions، قائمة التسجيلات والبحث، عرض إثبات الدفع، قبول/رفض بملاحظة |
| 4 - QR & Email | توليد QR وصورة تذكرة، إرسال التذاكر بالبريد عند القبول، إعادة الإرسال، تحميل صورة التذكرة |
| 5 - Volunteers & Check-in | إضافة المتطوعين وتفعيلهم، دخول المتطوع، Check-in بالـ QR أو يدوي، منع التذكرة مرتين، البحث عن الحضور |

### لم تتم

- Announcements / Multicast (Phase 7 في الخريطة الأصلية).
- إعدادات الأدمن (تغيير اسم الحدث، السعر، بيانات الدفع من داخل النظام).
- تصدير CSV ونسخة احتياطية لقاعدة البيانات.
- ترحيل بيانات مشروع Python القديم.
- واجهة GUI (Swing أو غيرها).
- دعم العربية RTL.
- مراجعة أمان/ضغط نهائية وتجهيز نسخة التسليم.

## الملفات

كل الملفات تحت `src/main/java/com/qrevent/`:

| الملف | وظيفته مختصراً |
| --- | --- |
| `App.java` | نقطة التشغيل: يقرأ الأوامر والإعدادات، يشغّل السيرفر، وفيه `--init-db` و`--hash-password` |
| `Config.java` | كل الإعدادات من `server.properties` مع التحقق منها |
| `Auth.java` | PBKDF2 لتشفير كلمة سر الأدمن + إدارة Sessions للأدمن والمتطوع |
| `RateLimiter.java` | حد المحاولات لكل عنوان IP بنافذة زمنية |
| `ServiceException.java` | خطأ أعمال آمن يتحول لرد خطأ في البروتوكول |
| `protocol/Command.java` | أسماء الأوامر المدعومة |
| `protocol/ResponseCode.java` | رموز الرد (OK, VALIDATION_ERROR, CONFLICT...) |
| `protocol/Message.java` | شكل الطلب والرد + قراءة والتحقق من الطلب |
| `protocol/Codec.java` | JSON صارم + UTF-8 صارم + قراءة/كتابة الـ Frames |
| `protocol/Payload.java` | قراءة الحقول من JSON مع أخطاء تحقق واضحة |
| `protocol/ProtocolException.java` | خطأ بروتوكول/إطار غير صالح |
| `db/Database.java` | فتح قاعدة موجودة، إنشاء جديدة، والتحقق منها |
| `db/Repositories.java` | كل SQL: تسجيلات، حضور، متطوعون، إعدادات |
| `db/Transactions.java` | معاملات `BEGIN IMMEDIATE` + تحويل أخطاء SQLite |
| `server/TlsServer.java` | استقبال اتصالات TLS، Thread Pool، قراءة الطلبات، إرسال الردود |
| `server/Router.java` | توجيه كل أمر للخدمة المناسبة + التحقق من الجلسة والدور |
| `registration/RegistrationValidator.java` | التحقق من البيانات + الهاتف + البريد + إثبات الدفع |
| `registration/RegistrationService.java` | تنفيذ التسجيل وحفظه داخل معاملة |
| `registration/ImageStore.java` | فك Base64، فحص الصورة وتحويلها JPEG وتخزينها/قراءتها/حذفها |
| `admin/AdminService.java` | دخول الأدمن، القوائم، إثبات الدفع، القرار، التذاكر، إدارة المتطوعين |
| `tickets/QrTickets.java` | محتوى QR + توليد صورة QR وصورة التذكرة |
| `tickets/EmailSender.java` | إرسال التذكرة بالبريد (SMTP) أو No-op لو البريد متوقف |
| `volunteer/VolunteerService.java` | دخول المتطوع، Check-in، منع التكرار، البحث |

### الاختبارات

تحت `src/test/java/com/qrevent/`:

| الملف | يغطي |
| --- | --- |
| `TestSupport.java` | إعدادات مؤقتة + قاعدة بيانات + تجميع الخدمات + بيانات جاهزة |
| `AuthTest.java` | الهاش والجلسات والانتهاء والأدوار |
| `protocol/CodecTest.java` | JSON/UTF-8/Frames/التحقق من الطلب |
| `registration/RegistrationValidatorTest.java` | التحقق من البيانات والهاتف والبريد والمرافقين |
| `registration/ImageStoreTest.java` | تخزين الصور والرفض والحماية من المسارات الخارجية |
| `registration/RegistrationServiceTest.java` | تسجيل، تكرار، سعة، Rate limit، حذف الصورة عند الفشل |
| `admin/AdminServiceTest.java` | الدخول، القائمة، إثبات الدفع، القرار، إرسال التذكرة، المتطوعون |
| `tickets/QrTicketsTest.java` | QR يُقرأ مرة أخرى + صورة التذكرة |
| `volunteer/VolunteerServiceTest.java` | Check-in مرة واحدة، يدوي، تسجيل غير مقبول، جلسة خاطئة |
| `server/ServerIntegrationTest.java` | سيناريو كامل عبر TLS: تسجيل -> أدمن -> قبول -> متطوع -> Check-in -> رفض التكرار |

## التشغيل

Linux / macOS:

```bash
mvn clean verify
java -jar target/qr-event-system-2.0.0.jar --config config/server.properties
```

Windows PowerShell:

```powershell
mvn clean verify
java -jar target\qr-event-system-2.0.0.jar --config config\server.properties
```

الكود نفسه لا يعتمد على نظام التشغيل؛ الفرق فقط في فواصل المسارات وأوامر
الطرفية. تفاصيل الإعدادات والأوامر في `README.md`.
