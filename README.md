# BioClock

Android-first Flutter attendance pilot for a shared phone or tablet (Android 7.0 / API 24 or newer). Use **Enrol** to enter a staff ID and name and capture three views with the front camera. **Clock** scans a face and asks the employee to confirm the proposed arrival or departure. **History** lists open and completed visits.

## Run on Android

Use Flutter 3.32.8 or a compatible Dart 3.8+ Flutter SDK, an Android SDK, and a physical Android device with a front camera.

```sh
flutter pub get
flutter test
flutter run
```

The first Android build needs internet access for Gradle dependencies and two OpenCV Zoo models (about 39 MB total). The build verifies both model hashes and bundles them in the APK. Capture, matching, staff templates, and visit history work offline after installation. Camera permission is requested on first capture.

Flutter handles attendance screens. CameraX selects the front lens. YuNet detects a single face and SFace extracts a normalised embedding on Android. SQLite stores the templates and visits locally. Model notices ship under Android assets/licenses.

The pilot does not check liveness. Before operational use, measure missed and incorrect matches with enrolled and unenrolled people under normal kiosk lighting and review the pretrained model terms. The enrolment screen is currently available to anyone using the pilot.

## Phone verification

Follow [the physical-device checklist](docs/phone-pilot-checklist.md) for restart persistence, clock-in/out, cancellation, unknown-person rejection, and repeat indoor scans. Debug builds expose stage diagnostics in Android Studio Logcat with `tag:BioClockPilot`. Physical recognition accuracy is still unverified.

## Tablet kiosk layout

The shared tablet is the primary attendance device. Wider windows use side navigation, a larger scan button and readable instructions; landscape tablets show scan and guidance panels side by side when space permits. Short landscape screens compact the illustration to keep Scan visible. Enrolment fields and worker cards use two columns on wide displays, while phones retain bottom navigation. Rotation preserves entered enrolment details.

The CameraX screen also adapts: landscape tablets place capture controls beside the preview; portrait and small windows keep controls beneath it. Capture and cancel use large touch targets. Front-camera selection and recognition thresholds are unchanged. The camera panel is a positioning guide, not a liveness check. Fingerprint controls are not displayed until hardware support is integrated.

After rebuilding, test portrait and landscape on the target tablet: scan button visibility, preview orientation, capture/cancel, confirmation, worker search, keyboard access and rotating a partially filled enrolment form. Do not uninstall or clear storage to update.
