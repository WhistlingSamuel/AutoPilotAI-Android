# AutoPilot AI — Native Android

A native Kotlin Android screen agent for Android 8.0+.

## What it does
- One natural-language task prompt. No game or mode selector.
- Screenshot → Groq vision analysis → one tap/swipe/wait decision → screenshot verification.
- Groq Qwen 3.8 27B vision model using the Groq API.
- JSON-schema-constrained actions to reduce malformed model responses.
- Draggable floating controls with PAUSE, RESUME, STOP, and live output.
- Task changes cancel the previous in-flight scan, invalidate its result, and prioritise a fresh screenshot with the new instruction.
- Android Accessibility gestures.
- Groq API key encrypted locally with Android Keystore.

## Build an APK
1. Open the repository's Actions tab.
2. Open the latest Build AutoPilot AI APK workflow run.
3. Download the AutoPilotAI-debug-apk artifact.
4. Extract the ZIP and install app-debug.apk.

The artifact is a debug build, not a Play Store release. Workflow artifacts expire after 7 days.

## First launch
1. Paste your Groq API key (starts with `gsk_`) and press SAVE ENCRYPTED KEY.
2. Type a normal-language goal.
3. Enable AutoPilot AI under Android Accessibility settings.
4. Allow display over other apps.
5. Press START and approve Android's screen-capture prompt.
6. Open the app you want it to use. Use floating PAUSE, RESUME, UPDATE TASK NOW, and STOP controls.

## Limits and privacy
- Groq's free tier has request and token limits; it is not unlimited. The current published Qwen 3.8 limits include 30 requests/minute, 1,000 requests/day, 8,000 tokens/minute, and 200,000 tokens/day. The app spaces scans to reduce token-rate errors; actual access and limits can vary by account. See Groq's [vision documentation](https://console.groq.com/docs/vision) and [rate-limit documentation](https://console.groq.com/docs/rate-limits).
- A cloud screenshot loop is not real-time. Fast games are not guaranteed to work well.
- It can tap and swipe but does not type directly into arbitrary text fields.
- The model can misread screens or make incorrect decisions. Keep STOP available.
- Screenshots are sent to Groq for analysis. Do not use it on private messages, credentials, payment screens, or sensitive content.
- Use only in apps and games where automation is permitted. It does not bypass anti-cheat or app protections.
- This is an unsigned debug APK and has not been physically tested on every Android device. Android may restrict overlays, accessibility gestures, or background operation.
