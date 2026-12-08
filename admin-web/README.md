# BioClock admin — first live sync milestone

The private deployed Site uses a server-side D1 database. The full hosting starter and build configuration are maintained in the Site source repository. This folder mirrors the authored frontend, API, schema, migrations and tests alongside the Android app.

- `dist/`: served UI, with live data as the default. `?demo=1` opens the isolated browser-local preview.
- `server/api.mjs`: upload and admin API logic; `app/api/[...path]/route.ts` supplies the hosted environment.
- `db/schema.ts` and `drizzle/`: generated database migration, applied by Sites during publication.
- `tests/sync.test.mjs`: real SQLite-backed API tests; run `node --test admin-web/tests/sync.test.mjs` with Node 24+ from the repository root.

## Pair and test

1. Sign into the private admin website. Open Locations & devices and Register kiosk.
2. Enter a device name and location; copy the private connection code. Never share screenshots of it.
3. Build and install this Android update **over the existing app**. Do not uninstall or clear storage.
4. Tap the cloud icon in BioClock, paste the code, and connect the kiosk.
5. Enrol a test worker if needed, recognise them and confirm clock-in.
6. Wait for Admin connection to show zero queued updates, then Refresh data on the website.
7. Confirm the worker, arrival time, device and location. Scan and confirm clock-out, refresh, and verify the same visit has a departure.
8. Disconnect the phone network, record attendance, and verify it stays queued. Reconnect and keep BioClock open (or tap Sync now). Repeated retries must not add duplicate visits.
9. Cancel a match and verify it creates neither local attendance nor a server record.

## Limits of this milestone

- Existing face templates and local history are preserved by SQLite schema version 2. Only new confirmed attendance is queued; an old open visit is uploaded if clocked out after the update. Earlier completed history is not backfilled.
- Retries run on app resume, after confirmation, and every minute while the app is resumed, up to 50 queued updates per pass. There is no closed-app background job yet.
- One installation is paired to one registered device; replacing its identity is deliberately blocked to preserve attribution.
- Face templates/images never upload. Enrol separately on each device using the same staff ID and exact name. Staff IDs are normalized to uppercase by the server; name conflicts block upload for review.
- Cross-device clock-in/out reconciliation is not implemented: complete a visit on the same kiosk for now. Distinct visits from offline kiosks may overlap; reports show them separately.
- Live admin supports audited worker profile editing and device registration/revocation; attendance editing and worker deletion are not included. The demo-only edit controls are hidden in live mode. The first 10,000 most recent visits are returned; pagination and historical backfill follow this milestone.
- Site stays owner-private. Admin APIs also require the configured owner email and trusted Sites identity headers. Kiosks receive a platform transport credential plus a separate random device credential; only its hash is stored on the server. Both are encrypted with Android Keystore on-device. Revocation denies uploads server-side; it does not erase already-received history.
- Runtime secrets `ADMIN_EMAIL` and `KIOSK_GATEWAY_TOKEN` are configured through Sites, never committed. The latter must be updated if Sites service access rotates; existing kiosk pairing codes would then need a controlled credential refresh workflow.

## Worker enrolment details

New enrolments require staff ID, full name, department and assigned location. SQLite schema version 3 preserves existing staff, face samples, pending uploads and visits. Enrolment queues a worker-profile event in the same transaction; the website can show that worker before their first clock-in. Profiles retry with the same durable queue and never contain face templates.

Assigned location belongs to the worker; attendance location comes from the kiosk registration. Both are included in attendance CSV exports. Existing profiles without details display "Not supplied". This update does not overwrite existing profiles or require re-enrolment. Use Edit on the website Workers page to complete or correct these fields. The phone directory is read-only; no face recapture is needed. Use identical profile details when enrolling the same worker ID on another kiosk; conflicting names, departments or assigned locations are rejected for review. Older app versions can still upload attendance without clearing new profile fields.

## Administrator editing and kiosk directory

The app separates Clock, Workers (searchable and read-only), Enrol (new workers only), and History. The former completeWorkerDetails channel is removed. New enrolment checks duplicate IDs before opening the camera. Website-only profile editing changes name, department and assigned location, requires a reason, records an audit entry, and checks the expected profile revision to reject concurrent edits. IDs, face samples, attendance timestamps and enrolments are never changed by this operation.

SQLite version 4 adds a local profile revision. After uploading its queue, a paired kiosk downloads profiles for its locally enrolled IDs in batches of 100. Downloads only update existing staff and only advance revisions; they cannot create biometric enrolments. The server is authoritative once an admin edits a profile: old enrolment/attendance uploads cannot overwrite edited fields or fail merely because an admin corrected a name. Device credentials cannot call admin edit APIs. A registered kiosk is trusted to request worker profiles within this single-owner workspace; profile download is not a per-worker authorization boundary.

Changes reach kiosks at the next successful foreground sync (resume, confirmation, every minute, or Sync now); older app builds must be updated to download them. The Workers refresh button reloads the local directory. New enrolment itself still requires physical kiosk access, not an administrator login; locking enrolment behind admin approval is a separate security improvement. No liveness or cross-device clock-out reconciliation is added here.
