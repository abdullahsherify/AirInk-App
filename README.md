# AirInk — رسم الهوا ✍️

ارسم بصباعك في الهوا قدام الكاميرا، من غير ما تلمس الشاشة.
قرّب صباعك من الإبهام عشان تبدأ الرسم، وبعّدهم عشان توقف.
الرسمة بتثبت في مكانها في الأوضة وانت بتحرك الفون حواليها.

Draw in the air in front of your camera — no touching the screen.
Pinch your index finger to your thumb to draw, release to stop.
Strokes stay anchored in the room while you move the phone around them.

## المميزات / Features

- **رسم في الهوا بجد** — تتبع إيد حقيقي على الجهاز (MediaPipe Hand Landmarker، 21 نقطة) لطرف الصباع، وقرصة للبدء والوقف، وتنعيم One Euro عشان الخط يبقى حريري من غير اهتزاز.
- **كاميرا خلفية وأمامية** — ارسم في الأوضة قدامك، أو حوالين نفسك وانت بتصور فيديو.
- **زرار فلاش** — كشاف حقيقي مع الكاميرا الخلفية، وإضاءة شاشة قوية مع الأمامية، والحالة مكتوبة على الزرار.
- **خامات مدمجة مع الواقع** — نيون متوهج، نار بشرر، حبر، خيط ذهب، طباشير — بظل ناعم ونهايات مدببة وحجم بيتبع بعد إيدك عن الكاميرا.
- **ثبات في الفراغ** — الرسومات مربوطة باتجاه الجهاز (rotation vector) فتفضل في مكانها وانت بتلف بالفون. دي مرساة اتجاه مش SLAM كامل: المشي جانبًا مش هيعمل parallax زي ARCore.
- **تراجع، ممحاة، مسح الكل، حفظ صورة في المعرض، مشاركة.**
- **تحديث من جوّه التطبيق** — بيتحقق من GitHub Releases هنا وينزّل النسخة الجديدة ويثبتها.

- **Real air drawing** — on-device MediaPipe hand tracking (21 landmarks) of your fingertip, pinch to draw, One Euro smoothing for silky, jitter-free lines.
- **Rear + front camera** — draw in the room, or around yourself on video.
- **Flash button** — real torch on the rear camera, bright screen-flash on the front, with truthful state on the button.
- **Materials that blend with reality** — glowing neon, sparking fire, ink, gold thread, chalk — soft shadows, tapered ends, width that follows hand distance.
- **Anchored in space** — strokes are tied to device orientation (rotation vector) so they stay put as you rotate the phone. Orientation anchoring, not full SLAM: sideways walking won't parallax like ARCore.
- **Undo, eraser, clear all, save to gallery, share.**
- **In-app updates** — checks GitHub Releases of this repo, downloads and installs.

## التحميل / Download

أحدث نسخة من [Releases](../../releases/latest) — نزّل ملف `AirInk-*.apk` وثبّته.
بعد كده التحديثات هتوصلك من جوّه التطبيق نفسه.

Latest build from [Releases](../../releases/latest) — download `AirInk-*.apk` and install.
Future updates arrive inside the app.

## البناء / Build

Android Studio أو Gradle:

```bash
./gradlew :app:assembleRelease
```

- Kotlin + CameraX + MediaPipe Tasks Vision، نموذج `hand_landmarker.task` مضمّن في `assets`.
- نسخة الإصدار بتتوقّع بمفتاح دائم خارج المستودع: `~/workspace/airink-signing/signing.properties`
  (`storeFile`, `storePassword`, `keyAlias`, `keyPassword`). المفتاح نفسه عمره ما بيتحط في Git.

## الخصوصية / Privacy

كل التتبع والرسم بيحصل على جهازك. الكاميرا مش بتتبعت لأي مكان.
الإنترنت بيستخدم بس للتحقق من التحديثات على GitHub.

All tracking and drawing happen on your device. Camera frames never leave the phone.
Network is used only to check GitHub for updates.

صُنع بواسطة Abdullah Al Sherify — AirInk v1.0.0
