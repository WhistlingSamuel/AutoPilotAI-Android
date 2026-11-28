# AutoPilot AI — Android native starter

This is a directly authored Android/Kotlin project scaffold for a Motorola Android phone.

## Current implementation status

Implemented in this starter:
- Native Android app shell.
- Android screen-capture consent flow and foreground capture service.
- Floating overlay STOP button using the Android overlay permission.
- Accessibility service declaration and bounded tap gesture helper.
- Local preference field for the Groq key.
- GitHub Actions workflow that builds a debug APK and uploads it as an artifact.

Not yet implemented:
- Groq vision request loop and JSON action planner.
- Secure encrypted key storage (the current starter uses app-private preferences; do not treat this as encrypted).
- Automatic AI action execution, action verification, and game-specific profiles.
- Dragging the floating STOP control and richer pause/resume UI.
- Production signing and release APK.

This is deliberately labelled a starter, not a finished autonomous agent. The capture service currently captures frames locally and does not upload them. The tap helper is not called by an AI loop.

## Build without Replit Agent
1. Create a new GitHub repository named `AutoPilotAI-Android`.
2. Upload the contents of this folder to the repository root.
3. Open the repository's **Actions** tab.
4. Run **Build AutoPilot AI APK** (or push to `main`).
5. When complete, open the workflow run, download the `AutoPilotAI-debug-apk` artifact, unzip it, and install the APK on the Motorola.

## Android permissions
Android will require you to explicitly approve screen capture, display-over-other-apps, and Accessibility access. Keep the persistent notification visible and use STOP whenever needed. Do not use this to bypass game protections or automate actions prohibited by a game's rules.

## Important
The Groq API key field in this starter is only stored in app-private preferences and is not yet encrypted. Do not use a valuable API key until encrypted storage and the Groq request loop are added. Never commit an API key to GitHub.
