package com.TheDen.bio_clock

import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

internal class SyncPass(private val db: Records, private val prefs: SharedPreferences) {
    fun run(force: Boolean, now: Long = System.currentTimeMillis(), post: (String, String) -> JSONObject) {
        val last = prefs.getLong("lastRefresh", 0)
        val refresh = force || last == 0L || now < last || now - last >= 900_000L
        val pending = db.pendingSync()
        if (!refresh && pending.isEmpty()) {
            if (prefs.getString("message", "")?.startsWith("Offline.") == true)
                prefs.edit().putString("message", "No pending uploads.").apply()
            return
        }

        for ((id, payload) in pending) {
            val result = post("/api/kiosk/events", payload)
            check(result.optString("accepted") == id) { "Upload was not acknowledged. Updates remain queued." }
            db.acknowledgeSync(id)
        }
        if (refresh) {
            val policy = post("/api/kiosk/policy", """{"checkProfiles":true}""")
            val minute = policy.getInt("autoClockOutMinute")
            if (db.autoClockOutMinute() != minute) db.setAutoClockOutMinute(minute)
            val token = policy.optString("profileVersion")
            val versions = db.profileVersions()
            if (force || token.isEmpty() || token != prefs.getString("profileVersion", null)
                || versions.any { it.second < 0 }) {
                for (batch in versions.chunked(100)) {
                    val body = JSONObject().put("ids", JSONArray(batch.map { it.first }))
                        .put("revisions", JSONArray(batch.map { it.second }))
                    val response = post("/api/kiosk/profiles", body.toString())
                    db.applyWorkerProfiles(response.getJSONArray("workers"))
                }
            }
            // Only advance after every page succeeded. Partial downloads retry safely.
            prefs.edit().putString("profileVersion", token).putLong("lastRefresh", now).apply()
        }
        val message = when {
            db.pendingCount() > 0 -> "More updates are queued; syncing will continue."
            refresh -> "Up to date. Worker details and clock-out settings checked."
            else -> "All pending updates uploaded."
        }
        prefs.edit().putLong("lastSuccess", now).putString("message", message).apply()
    }
}
