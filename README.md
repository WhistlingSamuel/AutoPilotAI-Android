# AutoPilot AI — Android screen-question reader

A small Android app for reading and understanding visible questions in apps/forms the user owns or is authorised to test. It runs OCR and its text model on the phone; no paid AI API key is required.

## Setup

1. Download the **direct APK** from the latest successful prerelease on the [GitHub Releases page](https://github.com/WhistlingSamuel/AutoPilotAI-Android/releases).
2. Open the file named **AutoPilotAI.apk** and install it. It is an APK file, not a ZIP that needs extracting.
3. Open **AutoPilot AI**.
4. Tap **DOWNLOAD FREE OFFLINE AI**. The app downloads the Qwen3 0.6B LiteRT-LM model (about 586 MB) once. Use Wi-Fi and make sure the phone has enough free storage.
5. Wait for **OFFLINE AI READY**.
6. Tap **ENABLE FLOATING AGENT** and enable the Android Accessibility service when Android asks.
7. Open an app/form you own or are authorised to test, then open the floating panel and press **START**.
8. Press **STOP** to pause scanning. **FORCE STOP** removes the floating interface and disables the Accessibility service; re-enable it in Android settings before using the agent again.

## What the current build actually does

- Captures the selected app screen in memory and runs on-device ML Kit OCR.
- Reads text and controls exposed through Android Accessibility.
- Immediately generates suggested answers from the fictional profile and deterministic question rules as soon as OCR finishes; it does not wait for the model to respond.
- Then asks the local Qwen3 0.6B model to identify additional questions, visible choices, and refine suggestions. If model output fails or is malformed, the immediate suggestions remain visible.
- Runs a fictional BitLife-style test character. It uses the supplied starter profile and invents plausible, consistent answers for missing character details instead of returning UNKNOWN. Newly generated reusable details are saved locally between scans.
- Does **not** currently type into fields, select choices, click Next, submit forms, or automatically scroll. The field match is a model-generated suggestion, not a verified control mapping.
- Has a scan watchdog to detect stalled capture/OCR, prevent overlapping scans, invalidate late results, and retry a fresh scan.
- Has a separate 60-second AI watchdog. It requests cancellation and rebuilds the conversation after a stalled generation. A watchdog can recover known stalled stages; it cannot repair every possible Android/device/library failure.

## Local memory and privacy

- The fictional starter profile and generated character details are stored in app-private SharedPreferences on the phone.
- Generated details are only added when a matching profile field has no saved value, helping the character remain consistent across screens and restarts.
- The postcode is the fictional placeholder `ZZ99 9ZZ`; it is not a deliverable personal address.
- Memory survives normal app updates and restarts. Uninstalling the app or clearing its app storage removes it.
- The app does not upload captured screen text to a cloud AI service in this workflow. Screenshots are processed in memory and are not saved as image files.
- Use fictional answers only in apps/forms you own or are authorised to test. Do not use synthetic or guessed profile details to misrepresent yourself in real surveys.

## Technical details

- Android min SDK: 26; target SDK: 35.
- OCR: ML Kit Text Recognition 16.0.1 (Latin script).
- Local model runtime: Google LiteRT-LM Android 0.18.0.
- Model: Qwen3 0.6B LiteRT-LM, CPU backend.
- The model is downloaded separately and is not bundled inside the APK.
- The APK is a debug build. Android may show the normal install warning for apps installed outside the Play Store.

## Build status

The GitHub Actions workflow builds the debug APK, retains a backup build artifact, and publishes a direct `.apk` asset to a prerelease. Download **AutoPilotAI.apk** from [Releases](https://github.com/WhistlingSamuel/AutoPilotAI-Android/releases). The Actions artifact itself is packaged by GitHub as a ZIP; use the Release asset instead to avoid extracting anything.

## Official references

- [LiteRT-LM Android guide](https://developers.google.com/edge/litert-lm/android)
- [Qwen3 0.6B LiteRT model card](https://huggingface.co/litert-community/Qwen3-0.6B)
