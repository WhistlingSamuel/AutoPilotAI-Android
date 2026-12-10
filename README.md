# Survey Test Agent — Android

A local-first Android agent for testing survey-style forms in an app you own or are authorised to test.

## Features
- Runs an on-device text model through LiteRT-LM; no API key and no survey content is sent to a cloud AI.
- Uses Android Accessibility to read visible question text and identify editable fields, choices, and navigation controls.
- Uses a synthetic test profile stored locally. Its starter age value is fictional test data, not the device owner's real identity.
- Reasons about unfamiliar questions using the local model. Unknown or low-confidence questions are left untouched.
- Can remember reusable synthetic profile facts and lets you edit/correct the profile.
- Scans only the exact app package name you explicitly allowlist.
- Submit/Finish clicks are disabled by default and can only be enabled for the allowlisted test app.
- Accessibility remains available after the main screen closes while Android keeps the service enabled. A visible notification indicates that the service is connected.

## First run
1. Install the debug APK.
2. Choose a compatible `.litertlm` model file from device storage. It is copied to app-private storage and is not bundled in the APK.
3. Enable Survey Test Agent under Android Accessibility settings.
4. Enter the package name of the test application you control and save it.
5. Edit the synthetic test profile if required.
6. Press START AUTO TESTING. Pause at any time.
7. Keep SUBMIT disabled unless the allowlisted app is your own test harness and you intend to test submission.

## Model
LiteRT-LM 0.16.1 runs with the CPU backend. Model files are large and must be obtained separately in LiteRT-LM format. Device RAM and CPU speed determine whether a model runs comfortably.

## Limitations
- Use only in your own test app or an app where you have explicit permission.
- The starter profile is fictional test data; don't use it to misrepresent personal information in real surveys.
- The model can misunderstand questions or controls. Keep the pause control available and review results.
- Image-only questions, custom canvas controls, and inaccessible WebViews may not be readable.
- Android may pause or disable accessibility/background operation. Force-stopping the app or disabling the service stops automation.
- This debug build has not been physically tested on every Android device.
