# AutoPilot AI — Native Android

A native Kotlin Android app designed for phones running Android 8.0 or newer.

## Included
- Groq vision requests using screenshots captured with Android's MediaProjection consent.
- A repeated observe → decide → tap/swipe loop, using the Llama 4 Scout vision model.
- A draggable floating control with PAUSE, RESUME, and STOP.
- Accessibility gestures for taps and swipes.
- Groq API key encrypted with an AES-GCM key held in Android Keystore.
- GitHub Actions workflow that builds a debug APK.

## Build an APK
1. Open the repository's **Actions** tab.
2. Open the latest **Build AutoPilot AI APK** workflow run.
3. When it finishes, download the **AutoPilotAI-debug-apk** artifact.
4. Extract the ZIP and install `app-debug.apk` on the Android phone.

The artifact is a debug build, not a Play Store release. GitHub workflow artifacts are temporary and expire after 7 days.

## First launch
1. Enter your Groq API key and choose **SAVE ENCRYPTED KEY**.
2. Enter one clear goal (for example, a simple task in an app you control).
3. Enable AutoPilot AI under Android Accessibility settings.
4. Allow display over other apps.
5. Press **START AI SESSION** and approve Android's screen-capture prompt.
6. Use the floating PAUSE/RESUME and STOP controls.

## Important limits
- The app can only issue taps and swipes; it does not type text or solve every game.
- Vision decisions depend on the selected Groq model being available to your account and may be wrong. Low-confidence decisions are ignored.
- Screenshots are sent to Groq's API for analysis. Do not use it on private messages, passwords, payment screens, or sensitive content.
- Use only on apps and games where automation is allowed. It does not bypass anti-cheat or other protections.
- This is an unsigned debug APK and has not been physically tested on every Android device. Android may restrict overlays, accessibility gestures, or background operation depending on device settings.
