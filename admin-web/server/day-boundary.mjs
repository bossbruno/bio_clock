// Ghana attendance policy (Africa/Accra, UTC without DST).
export const cutoffAfter = (arrival, minute = 0) => {
 const today = Math.floor(arrival / 86400000) * 86400000 + minute * 60000;
 return today > arrival ? today : today + 86400000;
};
export const midnightAfter = arrival => cutoffAfter(arrival);
export async function readPolicy(DB) {
 const row = await DB.prepare('SELECT auto_clock_out_minute FROM attendance_policy WHERE id=1').first();
 return {autoClockOutMinute: row?.auto_clock_out_minute ?? 0};
}
// Snapshot each visit's policy: later settings changes cannot rewrite past cutoffs.
// A genuine offline departure before the cutoff supersedes an inferred close.
export async function closeOverdueVisits(DB, now = Date.now()) {
 const cutoff = '(CAST(arrival / 86400000 AS INTEGER)*86400000 + auto_clock_out_minute*60000 + CASE WHEN (arrival % 86400000)>=auto_clock_out_minute*60000 THEN 86400000 ELSE 0 END)';
 await DB.prepare(`UPDATE visits SET auto_departure=${cutoff} WHERE departure IS NULL AND auto_departure IS NULL AND ${cutoff}<=?`).bind(now).run();
}
export function attendanceView(visit) {
 const automatic = visit.clock_out_reason === 'auto' || (visit.auto_departure != null && (visit.departure == null || visit.departure > visit.auto_departure));
 return {...visit, departure: automatic ? (visit.auto_departure ?? cutoffAfter(visit.arrival, visit.auto_clock_out_minute ?? 0)) : visit.departure, clock_out_reason: automatic ? 'auto' : visit.departure == null ? null : 'manual'};
}
