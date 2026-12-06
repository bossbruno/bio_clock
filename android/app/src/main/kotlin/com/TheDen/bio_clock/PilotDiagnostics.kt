package com.TheDen.bio_clock

import android.content.Context
import android.content.pm.ApplicationInfo
import android.util.Log

/** Debug-only summaries. Never log images, embeddings, staff IDs, or names. */
internal object PilotDiagnostics {
    fun event(context: Context, stage: String, details: String) {
        if (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) {
            Log.d("BioClockPilot", "$stage $details")
        }
    }
}
