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
- Live admin supports audited worker profile editing and device registration/revocation; attendance editing and worker deletion are not included. The demo-only edit controls are hidden in live mode. The dashboard queries the selected Ghana calendar dates using corrected clock-in times where applicable, retrieves matching visits in pages of 500 and updates reports after the complete refresh succeeds.
- Site stays owner-private. Admin APIs also require the configured owner email and trusted Sites identity headers. Kiosks receive a platform transport credential plus a separate random device credential; only its hash is stored on the server. Both are encrypted with Android Keystore on-device. Revocation denies uploads server-side; it does not erase already-received history.
- Runtime secrets `ADMIN_EMAIL` and `KIOSK_GATEWAY_TOKEN` are configured through Sites, never committed. The latter must be updated if Sites service access rotates; existing kiosk pairing codes would then need a controlled credential refresh workflow.

## Worker enrolment details

New enrolments require staff ID, full name, department and assigned location. SQLite schema version 3 preserves existing staff, face samples, pending uploads and visits. Enrolment queues a worker-profile event in the same transaction; the website can show that worker before their first clock-in. Profiles retry with the same durable queue and never contain face templates.

Assigned location belongs to the worker; attendance location comes from the kiosk registration. Both are included in attendance CSV exports. Existing profiles without details display "Not supplied". This update does not overwrite existing profiles or require re-enrolment. Use Edit on the website Workers page to complete or correct these fields. The phone directory is read-only; no face recapture is needed. Use identical profile details when enrolling the same worker ID on another kiosk; conflicting names, departments or assigned locations are rejected for review. Older app versions can still upload attendance without clearing new profile fields.

## Administrator editing and kiosk directory

The current app exposes Clock and admin-protected Enrol. Worker management and history are on the website. The former completeWorkerDetails channel is removed. New enrolment checks duplicate IDs before opening the camera. Website-only profile editing changes name, department and assigned location, requires a reason, records an audit entry, and checks the expected profile revision to reject concurrent edits. IDs, face samples, attendance timestamps and enrolments are never changed by this operation.

SQLite version 4 adds a local profile revision. After uploading its queue, a paired kiosk downloads profiles for its locally enrolled IDs in batches of 100. Downloads only update existing staff and only advance revisions; they cannot create biometric enrolments. The server is authoritative once an admin edits a profile: old enrolment/attendance uploads cannot overwrite edited fields or fail merely because an admin corrected a name. Device credentials cannot call admin edit APIs. A registered kiosk is trusted to request worker profiles within this single-owner workspace; profile download is not a per-worker authorization boundary.

Changes reach kiosks at the next successful foreground sync (resume, confirmation, every minute, or Sync now); older app builds must be updated to download them. Enrolment and connection settings require the tablet’s offline admin credentials. No liveness or cross-device clock-out reconciliation is added here.

## Automatic midnight closures

`server/day-boundary.mjs` defines the shared Africa/Accra day boundary. On authenticated admin state reads, overdue open visits receive a persistent `auto_departure`. Uploaded `departure` and revision are retained separately: delayed offline manual departures before the cutoff supersede automatic closure without conflicting with sync event hashes. New automatic events send `clockOutReason: "auto"` and must end exactly at the first midnight after arrival; absent metadata retains the legacy event digest shape. Existing completed historical records are not rewritten.

The visible dashboard refreshes each minute and renders the effective departure and reason. Automatic rows are amber, filterable and identified in CSV; their hours are excluded from recorded-hour totals and worker summaries count them separately. No hosted cron or exact Android alarm is required: processing occurs on reads/resume/scan/sync with the original midnight as the effective time. All locations currently follow Africa/Accra, including overnight shifts.

### Configurable daily cutoff
The signed-in administrator can set a Ghana-time cutoff under Locations & devices. `POST /api/admin/policy` validates minute-of-day and writes an audit entry. Authenticated kiosks fetch `/api/kiosk/policy` on sync. Each new visit includes its cached `autoClockOutMinute` (omitted for legacy/default midnight), so offline arrivals and delayed events retain the policy used on-device. Existing visits are not rewritten by later setting changes. Migration 0004 adds the policy table and per-visit snapshot; legacy event digests remain stable. Updated Android apps are required for custom cutoffs.

Attendance tables, recorded-time totals and department reports display durations as hours and minutes (for example, `8 h 25 min` or `45 min`), rounded to the nearest minute. Aggregates sum original elapsed times before rounding. CSV exports include both readable duration and a numeric total-minutes column; automatic and open visits remain excluded from confirmed time.
