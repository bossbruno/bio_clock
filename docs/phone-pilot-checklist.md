# Physical Android pilot verification

Status: pending physical-device testing. Flutter widget tests mock the native
channel; they do not verify CameraX, SQLite persistence, or biometric accuracy.

## Android Studio setup

1. Open the repository root (the folder with `pubspec.yaml`) in Android Studio.
2. Select the Flutter SDK, run `flutter pub get`, and select your USB-debugging
   enabled Android phone or tablet (Android 7 / API 24 or newer).
3. Run `lib/main.dart` in debug mode. The first build downloads the two face models.
4. Open Logcat, select this app, and filter with `tag:BioClockPilot`.
   Debug logs contain stage names, counts and scores, never photos, face vectors,
   staff IDs or names. Release builds do not emit these diagnostics.
5. Keep the app installed and do not clear its storage during the persistence test.
   Use a new test staff ID and note the current History entries as your baseline.

## Test sequence

| Step | Action | Expected result |
| --- | --- | --- |
| 1 | Enrol with a test ID/name and capture front, slight left, slight right views in ordinary indoor lighting. | Front-facing preview on every capture. Success only after all three samples; Logcat shows `storage enrolment_committed samples=3`. |
| 2 | Fully stop the app (Settings → Apps → BioClock → Force stop), then reopen from its icon. Do not reinstall or clear data. | Enrolment survives process restart. |
| 3 | Scan the same person. | Logcat shows `camera bound lens=front`, one detected face, extracted features, three saved samples per enrolled person, then `matching accepted`. Correct name and ID appear in the confirmation. |
| 4 | Cancel the match, then open History. | No added visit and no changed departure time compared with baseline. |
| 5 | Scan again and confirm Clock in; note the phone time. | History shows one new open visit with the correct arrival time. |
| 6 | Scan again and confirm Clock out; note the phone time. | The same visit now has both times; no second visit is added. |
| 7 | Fully stop/reopen again and inspect History. | Both timestamps remain. |
| 8 | Have an unenrolled person scan, alone in frame, several times. | No identity confirmation; no new or changed attendance. If falsely matched, cancel and record this as a failure. |
| 9 | Repeat the enrolled person's scan 10 times under normal indoor lighting, varying distance and slight head angle. Cancel each match. | Correct identity repeatedly; History unchanged. Record successful and failed attempts separately. |

Also cancel during capture: no recognition or attendance should follow.
The front-camera binding log verifies the requested lens; physically verify the
preview shows the person facing the screen, including after reopening.

## Isolate a failed attempt before changing thresholds

Record the phone model, Android version, app commit, lighting, attempt number,
on-screen message and corresponding `BioClockPilot` lines. Do not share face
photos or the database for this initial diagnosis.

- **Camera/image:** no front binding, capture error, or `image failed` means the
  failure happened before detection.
- **Detection:** zero/multiple faces, a face width below 80 pixels, or
  `detection failed` means no usable single face reached feature extraction.
- **Features/model:** `model failed` or `features failed` needs investigation of
  model loading or feature extraction, not the matching cutoff.
- **Storage:** after successful enrolment and reopening, `loaded_samples=0`
  indicates missing enrolment. `invalid_sample_bytes` indicates an invalid saved
  template. A fresh one-person enrolment should load three samples.
- **Matching:** if detection and feature extraction succeeded and saved samples
  loaded, use `best`, `runner_up`, `cutoff`, and `margin` to diagnose rejection.
  Acceptance currently requires best cosine score >= 0.42 and, when another
  identity exists, a gap >= 0.06. These values have not been tuned by this change.

Report false matches separately from missed matches. Do not lower a threshold
based only on a missed match. This pilot has no liveness check; a successful test
does not establish spoof resistance. External fingerprint support is out of scope.

## Scan animation

- Before capture, verify the white oval guide appears above the front-camera preview.
- Tap Capture face: the guide turns teal, a line sweeps through it, and the button
  reads Checking face and stays disabled while the captured image is processed.
  Fast captures may finish before a full sweep; no artificial delay is added.
- On a failed capture (for example, no face), the animation stops and Capture face
  becomes available again. On success, the capture screen closes as before.
- Background and reopen the capture screen; verify the preview and guide resume
  without a crash. Check portrait and landscape on your phone/tablet.
- With Android's Animator duration scale set to Animation off, verify the processing
  guide is static and the Checking face text still communicates the state.

The oval is a positioning aid, not live face tracking or a liveness indicator.

## Android 16 KB compatibility

OpenCV 4.12.0 replaces the 4.10.0 native binaries. Its official Maven AAR's
arm64-v8a and x86_64 OpenCV and C++ runtime LOAD segments were inspected and
all have 16384-byte alignment. No recognition thresholds or models changed.

After building, run:

```sh
python3 tool/check_android_16kb.py build/app/outputs/flutter-apk/app-debug.apk
```

CI runs this on the final debug APK, including Flutter and CameraX libraries,
checking ELF LOAD alignment and ZIP alignment for uncompressed libraries. Run
the same command against a release APK before distribution. Passing static
checks does not replace runtime testing on a 16 KB device.

Install the updated build over the existing app to preserve enrolments. Verify
the compatibility warning no longer appears, then test enrolment, recognition,
clock-in/out and cancellation. If the warning persists, capture its library list
and confirm the APK came from this branch. Do not use Don't Show Again or a
release build as a substitute for fixing alignment.
