# BioClock Admin — first website iteration

Private Sites-hosted, responsive browser-local admin preview. This is not connected to the Android kiosks or a production attendance backend.

## Implemented

- Overview with filtered metrics, attendance chart and visit completion chart.
- Attendance filtering by date, location, worker and status; review/correction with reasons.
- Worker profile creation, editing, deactivation and deletion only when no attendance exists.
- CSV attendance and per-worker summary exports (formula injection escaped).
- Location/device configuration, with devices explicitly marked not connected.
- Browser-local change log and persistence; demo reset with confirmation.
- Responsive layouts and keyboard-accessible native dialogs.

All initial records are fictional sample data. Storage belongs to the current browser. Private Site access restricts viewing to the owner; there is no separate app login or production authorization layer yet. No face images or embeddings are stored here.

## Run

Serve `dist` with any static server, for example `python3 -m http.server 8080 --directory dist`.

## Next backend phase

Use one organization with many locations and devices, globally stable worker IDs, authenticated device enrolment, idempotent attendance event IDs, UTC timestamps plus device/location metadata, offline queues, conflict review, and server-enforced admin permissions. Worker deactivation must retain attendance history. Cross-device recognition requires an explicit biometric template distribution strategy; it is not provided by this UI.

Replace browser-local operations with a server API, keep audit events server-side, and connect the Android SQLite queue. Never treat client-side filters, private preview data, or this local log as production access control or an immutable audit trail.
