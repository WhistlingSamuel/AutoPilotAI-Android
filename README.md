# AutoPilot AI — Native Android

A native Kotlin Android screen agent for Android 8.0+.

## What it does
- One natural-language task prompt. No game or mode selector.
- Repeated screenshot → visual reasoning → tap/swipe → screenshot verification loop.
- OpenRouter API using NVIDIA Nemotron 3.5 Super VL free endpoint by default.
- JSON Schema-constrained actions to reduce malformed model responses.
- Draggable floating controls with PAUSE, RESUME, STOP, and live output.
- Floating overlay starts non-focusable so the underlying app keeps its input focus; it becomes focusable only while editing the task, then releases focus again.
- Android Accessibility gestures.
- OpenRouter API key encrypted locally with Android Keystore.

## Build an APK
1. Open the repository's Actions tab.
2. Open the latest Build AutoPilot AI APK workflow run.
3. Download the AutoPilotAI-debug-apk artifact.
4. Extract the ZIP and install app-debug.apk.

The artifact is a debug build, not a Play Store release. Workflow artifacts expire after 7 days.

## First launch
1. Paste your OpenRouter key (starts with sk-or-v1-) and press SAVE ENCRYPTED KEY.
2. Type a normal-language goal, such as "Scroll through the feed and stop when you reach cooking videos" or "Solve the visible Wordle puzzle."
3. Enable AutoPilot AI under Android Accessibility settings.
4. Allow display over other apps.
5. Press START and approve Android's screen-capture prompt.
6. Open the app you want it to use. Use floating PAUSE, RESUME, and STOP controls.

## Limits and privacy
- Free model access is rate-limited and may sometimes be unavailable. It is not unlimited.
- The agent makes one visual decision per request. Fast real-time games such as Subway Surfers may be too quick for a cloud screenshot loop and are not guaranteed to be played well.
- It can tap and swipe but does not type directly into arbitrary text fields.
- The model can misread screens or make incorrect decisions. Keep STOP available.
- Screenshots are sent to OpenRouter for analysis. Do not use it on private messages, credentials, payment screens, or sensitive content.
- Use only in apps and games where automation is permitted. It does not bypass anti-cheat or app protections.
- This is an unsigned debug APK and has not been physically tested on every Android device. Android may restrict overlays, accessibility gestures, or background operation.
