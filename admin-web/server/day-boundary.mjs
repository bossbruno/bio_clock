// Attendance currently uses Africa/Accra (UTC, no DST), not the browser/device timezone.
export const midnightAfter = arrival => (Math.floor(arrival / 86400000) + 1) * 86400000;

// Keep the automatic cutoff separate from kiosk-reported times. A genuine offline
// clock-out before midnight can arrive later and must supersede the automatic close.
export async function closeOverdueVisits(DB, now = Date.now()) {
 const midnight = Math.floor(now / 86400000) * 86400000;
 await DB.prepare('UPDATE visits SET auto_departure=(CAST(arrival / 86400000 AS INTEGER)+1)*86400000 WHERE departure IS NULL AND auto_departure IS NULL AND arrival<?').bind(midnight).run();
}
export function attendanceView(visit) {
 const automatic = visit.clock_out_reason === 'auto' || (visit.auto_departure != null && (visit.departure == null || visit.departure > visit.auto_departure));
 return {...visit, departure: automatic ? (visit.auto_departure ?? midnightAfter(visit.arrival)) : visit.departure, clock_out_reason: automatic ? 'auto' : visit.departure == null ? null : 'manual'};
}
