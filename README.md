# Survey Test Agent — Android

A local-first Android assistant for **testing survey-style forms in an app you own or are authorised to test**.

It reads accessible question text, asks an on-device language model to choose an action, and can fill supported fields or select supported options. It is an experimental test tool, not a general-purpose form-filler.

## Current build status

The latest checked GitHub Actions run failed during Kotlin compilation in `SurveyBrain.kt`. The cause was a type mismatch: LiteRT-LM's `Conversation.sendMessage()` returns a `Message`, while the app callback expects text. The source has been corrected to convert the returned message to text.

A new build must finish successfully before an APK artifact exists. **If the Actions run says Failed, there is no APK to download.**

## Download the APK

1. Open the [Survey Test Agent branch](https://github.com/WhistlingSamuel/AutoPilotAI-Android/tree/survey-test-agent).
2. Open the repository's **Actions** tab.
3. Select **Build Survey Test Agent APK**.
4. Open the newest run for the `survey-test-agent` branch.
5. Wait until the run shows a green check and **Success**.
6. Scroll to **Artifacts** at the bottom of that run.
7. Download **SurveyTestAgent-debug-apk**.
8. Open the ZIP on your Android phone, extract it, then tap `app-debug.apk` to install.
9. If Android asks, allow installation from the browser or file manager you used.

If there is no Artifacts section, the build did not upload an APK. Check the run's failed step and log instead. Artifacts expire after 7 days.

## First-time setup

1. Install and open the debug APK.
2. Download a model that is explicitly provided in **LiteRT-LM `.litertlm` format** from the [LiteRT-LM model resources](https://github.com/google-ai-edge/LiteRT-LM/blob/main/docs/api/kotlin/getting_started.md). The model is a separate, potentially large download; it is not bundled in the APK.
3. In the app, tap **CHOOSE LOCAL AI MODEL (.litertlm)** and select the downloaded file. The app copies it into its private storage and loads it with the CPU backend. First load may take a while.
4. Tap **OPEN ACCESSIBILITY SETTINGS** and enable **Survey Test Agent**.
5. Enter the package name of the test app you control, then tap **SAVE ALLOWED TEST APP**.
6. Review or edit the synthetic test profile, then tap **SAVE / CORRECT TEST MEMORY**.
7. Tap **START AUTO TESTING** and open the allowlisted test app.
8. Use **PAUSE AUTO TESTING** whenever you want to stop it.

The starter profile contains a fictional age value of 22 for controlled test scenarios. It is synthetic data, not the device owner's real identity. Do not use it to misrepresent yourself in real surveys.

## What it can do

- Runs LiteRT-LM on-device; no API key is needed and survey text is not sent to a cloud AI by this app.
- Uses Android Accessibility to inspect visible, accessible text and controls in the exact package name you allowlist.
- Can fill accessible text fields, select accessible choices, and activate recognised Next/Continue controls.
- Can remember synthetic profile values returned by the model and lets you manually edit or correct memory.
- Leaves low-confidence or unknown questions untouched and reports them in the live output.
- Keeps working after the main activity closes while Android keeps the Accessibility service enabled.

## Submission safety

The **Allow SUBMIT / FINISH** option is off by default. Only enable it when the allowlisted app is your own test harness and you specifically intend to test the submission flow. Keep the app paused if you are unsure what a control will do.

## Limitations and troubleshooting

- **No model loaded:** choose a compatible `.litertlm` file. A GGUF file or an ordinary model download is not interchangeable with a LiteRT-LM model file.
- **Model load fails:** the model may be incompatible, incomplete, too large for available memory, or unsupported by the device. Try a smaller compatible model.
- **No questions detected:** the form may use inaccessible custom controls, image-only text, or a WebView that does not expose its content to Accessibility.
- **No action taken:** the model may have returned an unknown/low-confidence answer, the screen may have changed while it was thinking, or the target control may not support Accessibility actions.
- **Runs slowly:** this build uses CPU inference; model size and phone memory/processor speed affect performance.
- **Stops after leaving the app:** confirm the Accessibility service is still enabled. Android can stop background services; force-stopping the app or disabling the service stops automation.
- **Build fails:** open the Actions run, expand **Build debug APK**, and read the first Kotlin/Gradle error. Warnings are not always build failures.

Use only in apps you own or are explicitly authorised to test. The model can misunderstand a question or select the wrong control, so monitor the live output and keep pause available. This is an unsigned debug build and has not been physically tested on every Android device.
