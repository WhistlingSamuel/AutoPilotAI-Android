# Survey Test Agent (Android)

A small Android app for **automated testing of survey-style forms in a test app you own or are authorised to test**.

It uses a local AI model. No API key or cloud AI account is needed.

## Simple setup

1. Download and install the APK from the latest successful [GitHub Actions build](https://github.com/WhistlingSamuel/AutoPilotAI-Android/actions).
2. Open **Survey Test Agent**.
3. Tap **DOWNLOAD FREE OFFLINE AI**. The app downloads the Qwen3 0.6B LiteRT-LM model from Hugging Face (about 586 MB). Do this once while connected to Wi-Fi. The model stays in the app's private storage and is used offline afterwards.
4. Wait for **OFFLINE AI READY**.
5. Tap **ENABLE FLOATING AGENT**. Android Accessibility settings open. Find **Survey Test Agent** and switch it on. Android shows its own confirmation.
6. Return to the app. A small **ST** floating button appears.
7. Open the small panel and tap **ARM / START**.
8. Switch to the test app you want to test. The agent automatically locks onto the first app you open after arming; you do not need to enter a package name.
9. The floating panel can be dragged by its header. Tap **PAUSE** whenever you want to stop it.

## What it does

- Reads visible text and accessible form controls.
- Uses Qwen3 0.6B locally to interpret questions.
- Fills supported text fields, selects supported choices, and advances using visible Next/Continue controls.
- Uses a local synthetic test profile (the starter age value of 22 is fictional test data).
- Learns reusable synthetic profile details when the model returns a confident memory update.
- Keeps memory on the phone. Edit or correct it in **LOCAL TEST MEMORY**.
- Shows a persistent Android notification and a floating pause control while Accessibility is enabled.

## Important limits

- Use only with test forms in an app you own or are authorised to test. Do not use fictional profile data to misrepresent yourself in real surveys.
- Unknown or low-confidence personal questions are left unanswered.
- Final Submit/Finish is deliberately not automated. The agent can fill and advance through test questions, but does not send the final form.
- It can only read controls exposed through Android Accessibility. Image-only questions and some custom WebViews may not expose their content.
- The local model is about 586 MB and uses additional RAM while running. Performance depends on the phone.
- The first model download needs internet. After it is stored locally, model inference works offline.
- Android can stop background components. Force-stopping the app or disabling its Accessibility service stops the agent.

## Downloading the APK

1. Open [Actions](https://github.com/WhistlingSamuel/AutoPilotAI-Android/actions).
2. Choose the newest run for the `survey-test-agent` branch.
3. Wait for a green **Success** result.
4. Scroll to **Artifacts** and download `SurveyTestAgent-debug-apk`.
5. Extract the ZIP and install `app-debug.apk`.

If the run failed or there is no Artifacts section, no APK was produced. Open the failed run and expand **Build debug APK** to see the first real compiler error. Warnings are not necessarily fatal.

## Technical notes

- Runtime: Google LiteRT-LM Android 0.18.0, CPU backend.
- Model: `litert-community/Qwen3-0.6B`, file `Qwen3-0.6B.litertlm`.
- Model card lists the file at about 586 MB and supports CPU/GPU use. The app uses CPU for broader device compatibility.
- The APK does not bundle the model. The app downloads it on first launch and checks the downloaded file size before loading.
- The launcher icon is a simple custom survey/checkmark vector asset.

Official references:
- [LiteRT-LM Android guide](https://developers.google.com/edge/litert-lm/android)
- [Qwen3 0.6B LiteRT model card](https://huggingface.co/litert-community/Qwen3-0.6B)
