# TankSense — تطبيق أندرويد

## بناء الـ APK
**الطريقة 1 — Android Studio:** File > Open على هذا المجلد، انتظر مزامنة Gradle، ثم
Build > Build Bundle(s)/APK(s) > Build APK(s). الملف: `app/build/outputs/apk/debug/app-debug.apk`

**الطريقة 2 — بدون Android Studio (GitHub):** ارفع محتوى هذا المجلد كما هو إلى مستودع GitHub جديد،
ثم تبويب Actions > Build APK > Run workflow، ونزّل الملف من Artifacts (TankSense-apk).

ثبّت الـ APK على الهاتف (اسمح بالتثبيت من مصدر غير معروف).

## الفيرموير
`firmware/TankSense/TankSense.ino` — Board: ESP32C3 Dev Module، Core 3.x،
**Partition Scheme: Huge APP (3MB No OTA/1MB SPIFFS)**، USB CDC On Boot: Enabled.

## الاستخدام
1. شغّل الحساس: في أول تشغيل يدخل وضع الاقتران تلقائيًا (LED يومض بسرعة).
   بعد ذلك: اضغط زر BOOT (GPIO9) 3 ثوانٍ للدخول في وضع الاقتران، و10 ثوانٍ لمسح الشبكة والاقتران.
2. في التطبيق: «إضافة حساس» ← يجده عبر البلوتوث ← اختر شبكة الواي فاي واكتب كلمتها ← تم.
3. الإشعارات: خدمة في الخلفية تستعلم من الحساس كل 15 ثانية عبر الواي فاي (يلزم أن يكون الهاتف على نفس الشبكة).
