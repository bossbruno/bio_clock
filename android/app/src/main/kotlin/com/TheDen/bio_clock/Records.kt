package com.TheDen.bio_clock

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.nio.ByteBuffer

internal class Records(ctx: Context) : SQLiteOpenHelper(ctx, "bioclock.db", null, 1) {
    private val context = ctx.applicationContext
    override fun onConfigure(db: SQLiteDatabase) = db.setForeignKeyConstraintsEnabled(true)
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE staff(id TEXT PRIMARY KEY COLLATE NOCASE, name TEXT NOT NULL)")
        db.execSQL("CREATE TABLE samples(staff TEXT NOT NULL REFERENCES staff(id), vector BLOB NOT NULL)")
        db.execSQL("CREATE TABLE visits(seq INTEGER PRIMARY KEY, staff TEXT NOT NULL REFERENCES staff(id), arrival INTEGER NOT NULL, departure INTEGER)")
        db.execSQL("CREATE UNIQUE INDEX open_staff ON visits(staff) WHERE departure IS NULL")
    }
    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) = error("Unsupported database version")
    private val cutoff = 0.42 // Pilot cosine threshold; validate on the target kiosk.
    private fun score(a: FloatArray, b: FloatArray) = a.indices.sumOf { a[it].toDouble() * b[it] }
    private fun ranked(probe: FloatArray): List<Map.Entry<String, Double>> {
        val best = mutableMapOf<String, Double>()
        readableDatabase.rawQuery("SELECT staff,vector FROM samples", null).use { c ->
            PilotDiagnostics.event(context, "storage", "loaded_samples=${c.count}")
            while (c.moveToNext()) {
                val id = c.getString(0)
                val blob = c.getBlob(1)
                if (blob.size != 512) {
                    PilotDiagnostics.event(context, "storage", "invalid_sample_bytes=${blob.size}")
                    error("Stored face sample is invalid.")
                }
                val buffer = ByteBuffer.wrap(blob)
                val value = score(probe, FloatArray(128) { buffer.float })
                best[id] = maxOf(best[id] ?: -1.0, value)
            }
        }
        return best.entries.sortedByDescending { it.value }
    }
    fun enrol(id: String, name: String, vectors: List<FloatArray>) {
        require(id.isNotBlank() && name.isNotBlank() && vectors.size == 3) { "Complete staff details and all three captures." }
        val db = writableDatabase
        db.beginTransaction()
        try {
            require(!db.rawQuery("SELECT id FROM staff WHERE id=?", arrayOf(id)).use { it.moveToFirst() }) { "Staff ID already enrolled." }
            for ((i, vector) in vectors.withIndex()) {
                require(vectors.take(i).all { score(vector, it) >= cutoff }) { "Samples did not match. Capture the same person three times." }
                require((ranked(vector).firstOrNull()?.value ?: -1.0) < cutoff) { "This face resembles an existing enrolment." }
            }
            db.insertOrThrow("staff", null, ContentValues().apply { put("id", id); put("name", name) })
            for (v in vectors) {
                val buffer = ByteBuffer.allocate(512)
                v.forEach { buffer.putFloat(it) }
                db.insertOrThrow("samples", null, ContentValues().apply { put("staff", id); put("vector", buffer.array()) })
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        PilotDiagnostics.event(context, "storage", "enrolment_committed samples=${vectors.size}")
    }
    fun recognise(probe: FloatArray): Map<String, Any?> {
        val ranks = ranked(probe)
        require(ranks.isNotEmpty()) { "Enrol a staff member first." }
        val first = ranks.first()
        PilotDiagnostics.event(context, "matching",
            "candidates=${ranks.size} best=${first.value} runner_up=${ranks.getOrNull(1)?.value} cutoff=$cutoff margin=0.06")
        require(first.value >= cutoff && (ranks.size == 1 || first.value - ranks[1].value >= 0.06)) { "Face match uncertain. Try again." }
        val name = readableDatabase.rawQuery("SELECT name FROM staff WHERE id=?", arrayOf(first.key)).use { it.moveToFirst(); it.getString(0) }
        PilotDiagnostics.event(context, "matching", "accepted")
        return mapOf("id" to first.key, "name" to name, "visit" to openVisit(first.key))
    }
    private fun openVisit(id: String) = readableDatabase.rawQuery("SELECT seq FROM visits WHERE staff=? AND departure IS NULL", arrayOf(id)).use {
        if (it.moveToFirst()) it.getLong(0) else null
    }
    fun record(id: String, visit: Long?) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            require(openVisit(id) == visit) { "Attendance changed. Scan again." }
            val now = System.currentTimeMillis()
            if (visit == null) {
                db.insertOrThrow("visits", null, ContentValues().apply { put("staff", id); put("arrival", now) })
            } else {
                require(db.update("visits", ContentValues().apply { put("departure", now) },
                    "seq=? AND arrival<=?", arrayOf(visit.toString(), now.toString())) == 1) { "Check the device time." }
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }
    fun history(): List<Map<String, Any?>> = readableDatabase.rawQuery(
        "SELECT s.name,s.id,v.arrival,v.departure FROM visits v JOIN staff s ON s.id=v.staff ORDER BY v.seq DESC", null
    ).use { c -> buildList {
        while(c.moveToNext()) add(mapOf("name" to c.getString(0), "id" to c.getString(1), "arrival" to c.getLong(2),
            "departure" to if(c.isNull(3)) null else c.getLong(3)))
    } }
}
