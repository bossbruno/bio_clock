# BioClock

Android-first Flutter attendance pilot for a shared phone or tablet (Android 7.0 / API 24 or newer). Use **Enrol** to enter a staff ID and name and capture three views with the front camera. **Clock** scans a face and asks the employee to confirm the proposed arrival or departure. Worker management, attendance history and reports are available on the admin website.

## Run on Android

Use Flutter 3.32.8 or a compatible Dart 3.8+ Flutter SDK, an Android SDK, and a physical Android device with a front camera.

```sh
flutter pub get
flutter test
flutter run
```

The first Android build needs internet access for Gradle dependencies and two OpenCV Zoo models (about 39 MB total). The build verifies both model hashes and bundles them in the APK. Capture, matching, staff templates, and visit history work offline after installation. Camera permission is requested on first capture.

Flutter handles attendance screens. CameraX selects the front lens. YuNet detects a single face and SFace extracts a normalised embedding on Android. SQLite stores the templates and visits locally. Model notices ship under Android assets/licenses.

The pilot does not check liveness. Before operational use, measure missed and incorrect matches with enrolled and unenrolled people under normal kiosk lighting and review the pretrained model terms. Enrolment and connection settings require this tablet’s local admin login.

## Phone verification

Follow [the physical-device checklist](docs/phone-pilot-checklist.md) for restart persistence, clock-in/out, cancellation, unknown-person rejection, and repeat indoor scans. Debug builds expose stage diagnostics in Android Studio Logcat with `tag:BioClockPilot`. Physical recognition accuracy is still unverified.

## Tablet kiosk layout

The shared tablet is the primary attendance device. All screen sizes keep Clock and Enrol in bottom navigation. Wider windows use a larger scan button and readable instructions; landscape tablets show scan and guidance panels side by side when space permits. Short landscape screens compact the illustration to keep Scan visible. Enrolment fields use two columns on wide displays. Rotation preserves entered enrolment details.

The CameraX screen also adapts: landscape tablets place capture controls beside the preview; portrait and small windows keep controls beneath it. Capture and cancel use large touch targets. Front-camera selection and recognition thresholds are unchanged. The camera panel is a positioning guide, not a liveness check. Fingerprint controls are not displayed until hardware support is integrated.

After rebuilding, test portrait and landscape on the target tablet: scan button visibility, preview orientation, capture/cancel, confirmation, admin login, keyboard access and rotating a partially filled enrolment form. Do not uninstall or clear storage to update.

## Offline kiosk administrator

Before handing a tablet to staff, tap **Enrol** and create its local admin name (3–80 characters) and password (12–128 characters). Confirm the password and keep it securely. Each tablet has its own credentials, separate from the website account; setup and subsequent sign-in work without internet. The first person to complete setup owns that kiosk account, so commission each tablet before deployment.

Clock-in/out remains public. Enrol and the cloud connection button require authentication. Admin access expires after five minutes, when switching to Clock, after successful enrolment, after closing connection settings, or when leaving the app. Opening the built-in camera preserves the session; leaving the camera for another app locks it. Three face samples and the worker profile are saved locally and queued for the existing sync process. No worker edits, directory or history are exposed on the staff kiosk.

Android stores a random-salted PBKDF2 password verifier in app-private storage (600,000 iterations), never the plaintext password. Native enrolment, worker/history reads and sync settings enforce the session independently of Flutter navigation. Five failed logins start a persistent retry delay, increasing to fifteen minutes. There is no default password or password recovery in this version. Do not clear app storage to recover access: doing so would erase unsynced attendance and face templates.

### Verify on your device

1. Install over the existing app. Set up the kiosk admin using Enrol.
2. Enable airplane mode, close/reopen BioClock, and sign in with those credentials.
3. Check that a wrong password cannot open enrolment or cloud settings.
4. Enrol a worker, then confirm the app returns to Clock and Enrol requests login again.
5. Clock in/out without admin credentials. Reconnect and verify the worker and attendance on the website.
6. Check Clock, Done/lock, app backgrounding and five-minute expiry lock admin access. Verify ordinary capture/cancel and tablet rotation still work.

## Daily auto clock-out

The administrator sets the daily cutoff in **Locations & devices → Auto clock-out settings** on the website (Ghana/Africa/Accra time, default 00:00). It applies across all locations. Updated tablets download it on each sync and cache it offline. Each new clock-in snapshots that setting: existing visits and queued events keep their original cutoff. Clock-ins at or after the selected time close at its next occurrence on the following day. Rebuild/install the updated Android app on every kiosk to use custom times; older versions continue midnight. The tablet checks on foreground sync (including unpaired/offline kiosks) and before recognition or recording, so reopening after several days still uses the original cutoff and offers a fresh clock-in. A confirmation left open across the cutoff is rejected with “Attendance changed. Scan again.” rather than silently changing its action. SQLite v6 preserves existing data and queues each automatic closure once.

The website also applies the same cutoff to uploaded open visits on refresh, even while a kiosk is offline. It stores the cutoff separately from uploaded times so a delayed, genuine pre-cutoff clock-out supersedes it. The dashboard refreshes every minute while visible. There is no exact-alarm/background service: if closed or powered off, processing catches up on next use; the effective departure remains the scheduled cutoff. Visits never uploaded cannot appear on the website until sync.

Automatic rows show **Auto clock-out — missed clock-out**, include the cutoff date, and have an Auto clock-out filter. CSV exports retain the reason; summary exports count automatic closures. Open and automatic visits are excluded from confirmed recorded-hour totals pending review. The current policy is the same for every location and closes overnight shifts too; per-location timezones and shift exceptions are not configured.

Test with a test worker: clock in before midnight Ghana time, leave the visit open, and scan the following morning. Expect Clock in, one previous visit ending at 00:00 with the automatic label, and a new visit only after confirmation. Also test with the app closed/offline overnight, then reopen and sync; a normal pre-cutoff clock-out must remain Completed. Avoid changing the date on a production kiosk to simulate this.

Automatic sync retries every 60 seconds while the main kiosk screen is resumed, on app resume, and after enrolment/confirmed attendance. The minute timer runs local auto clock-out and retries pending uploads. Android also triggers a check on reconnect. With an empty queue, a paired kiosk checks policy and profile versions every 15 minutes while open. Only changed worker profiles are returned. Sync now and pairing bypass the interval. No background upload is promised while the app is closed. The admin connection screen shows the cached daily cutoff. Test reconnection by saving attendance offline, restoring connectivity with the app open, and waiting up to a minute (plus request time) for the queue to clear.

To test a custom cutoff without waiting overnight: save a Ghana time a few minutes ahead on the website, sync the updated tablet and check the displayed time, then clock in a test worker. Leave it open across that time; rescan and expect Clock in, then sync and verify the automatic label. A setting changed after clock-in must not alter that existing visit. Restore the normal cutoff afterwards.

### Recognition performance

Open Admin connection after signing in on the kiosk. Performance & storage reports raw template bytes (excluding SQLite overhead), visit count and separate stage timings. Capture timings include enrolment. Match timings exclude camera startup, JPEG decoding, cache loading and attendance queries. Each worker retains all three samples. A committed enrolment updates the in-memory index immediately. Future template edits or deletions must also refresh this index.

To benchmark without using real faces, run from the repository root with a Kotlin compiler and JDK installed:

    kotlinc android/app/src/main/kotlin/com/TheDen/bio_clock/FaceIndex.kt tool/FaceBenchmark.kt -include-runtime -d /tmp/bioclock-benchmark.jar
    java -jar /tmp/bioclock-benchmark.jar

The synthetic benchmark checks both distinct worker scores against full sorting, then reports warm search times. It does not measure biometric accuracy or Android camera latency.
