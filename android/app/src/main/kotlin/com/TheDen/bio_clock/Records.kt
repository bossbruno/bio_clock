package com.TheDen.bio_clock

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.nio.ByteBuffer
import java.util.UUID
import org.json.JSONObject

internal class Records(ctx: Context) : SQLiteOpenHelper(ctx, "bioclock.db", null, 3) {
    private val context = ctx.applicationContext
    override fun onConfigure(db: SQLiteDatabase) = db.setForeignKeyConstraintsEnabled(true)
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE staff(id TEXT PRIMARY KEY COLLATE NOCASE, name TEXT NOT NULL, department TEXT NOT NULL DEFAULT '', location TEXT NOT NULL DEFAULT '')")
        db.execSQL("CREATE TABLE samples(staff TEXT NOT NULL REFERENCES staff(id), vector BLOB NOT NULL)")
        db.execSQL("CREATE TABLE visits(seq INTEGER PRIMARY KEY, staff TEXT NOT NULL REFERENCES staff(id), arrival INTEGER NOT NULL, departure INTEGER, remote_id TEXT NOT NULL UNIQUE)")
        db.execSQL("CREATE UNIQUE INDEX open_staff ON visits(staff) WHERE departure IS NULL")
        createOutbox(db)
    }
    private fun createOutbox(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE sync_outbox(id TEXT PRIMARY KEY, payload TEXT NOT NULL)")
    }
    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) {
        if (old < 2) {
            db.execSQL("ALTER TABLE visits ADD COLUMN remote_id TEXT")
            db.rawQuery("SELECT seq FROM visits", null).use { c ->
                while (c.moveToNext()) db.update("visits", ContentValues().apply { put("remote_id", UUID.randomUUID().toString()) }, "seq=?", arrayOf(c.getLong(0).toString()))
            }
            db.execSQL("CREATE UNIQUE INDEX visit_remote_id ON visits(remote_id)")
            createOutbox(db)
        }
        if (old < 3) {
            db.execSQL("ALTER TABLE staff ADD COLUMN department TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE staff ADD COLUMN location TEXT NOT NULL DEFAULT ''")
        }
    }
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
    fun enrol(id: String, name: String, vectors: List<FloatArray>, department: String, location: String) {
        require(id.isNotBlank() && name.isNotBlank() && vectors.size == 3) { "Complete staff details and all three captures." }
        require(id.trim().length in 1..100 && name.trim().length in 1..160 && department.trim().length in 1..100 && location.trim().length in 1..100) { "Enter staff ID, name, department and assigned location within the field limits." }
        val db = writableDatabase
        db.beginTransaction()
        try {
            require(!db.rawQuery("SELECT id FROM staff WHERE id=?", arrayOf(id)).use { it.moveToFirst() }) { "Staff ID already enrolled." }
            for ((i, vector) in vectors.withIndex()) {
                require(vectors.take(i).all { score(vector, it) >= cutoff }) { "Samples did not match. Capture the same person three times." }
                require((ranked(vector).firstOrNull()?.value ?: -1.0) < cutoff) { "This face resembles an existing enrolment." }
            }
            db.insertOrThrow("staff", null, ContentValues().apply { put("id", id); put("name", name.trim()); put("department", department.trim()); put("location", location.trim()) })
            for (v in vectors) {
                val buffer = ByteBuffer.allocate(512)
                v.forEach { buffer.putFloat(it) }
                db.insertOrThrow("samples", null, ContentValues().apply { put("staff", id); put("vector", buffer.array()) })
            }
            queueWorker(db, id, name.trim(), department.trim(), location.trim())
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        PilotDiagnostics.event(context, "storage", "enrolment_committed samples=${vectors.size}")
    }
    private fun queueWorker(db: SQLiteDatabase, id: String, name: String, department: String, location: String) {
        val eventId = UUID.randomUUID().toString()
        val payload = JSONObject().put("id", eventId).put("type", "worker")
            .put("workerId", id).put("workerName", name)
            .put("department", department).put("location", location)
        db.insertOrThrow("sync_outbox", null, ContentValues().apply { put("id", eventId); put("payload", payload.toString()) })
    }
    fun completeWorkerDetails(id: String, name: String, department: String, location: String) {
        require(id.length in 1..100 && name.length in 1..160 && department.trim().length in 1..100 && location.trim().length in 1..100) { "Enter staff ID, name, department and assigned location." }
        val db=writableDatabase
        db.beginTransaction()
        try {
            db.rawQuery("SELECT id,name,department,location FROM staff WHERE id=?",arrayOf(id)).use { c ->
                require(c.moveToFirst()) { "Staff ID is not enrolled on this phone. Use Start enrolment for a new worker." }
                require(c.getString(1)==name) { "Enter the existing worker's full name exactly as enrolled." }
                require((c.getString(2).isEmpty() || c.getString(2)==department.trim()) && (c.getString(3).isEmpty() || c.getString(3)==location.trim())) { "This worker already has different details. Profile changes need administrator review." }
                db.update("staff",ContentValues().apply {put("department",department.trim());put("location",location.trim())},"id=?",arrayOf(c.getString(0)))
                queueWorker(db,c.getString(0),c.getString(1),department.trim(),location.trim())
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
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
            val seq = if (visit == null) {
                db.insertOrThrow("visits", null, ContentValues().apply { put("staff", id); put("arrival", now); put("remote_id", UUID.randomUUID().toString()) })
            } else {
                require(db.update("visits", ContentValues().apply { put("departure", now) },
                    "seq=? AND arrival<=?", arrayOf(visit.toString(), now.toString())) == 1) { "Check the device time." }
                visit
            }
            queueVisit(db, seq, if (visit == null) 1 else 2)
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }
    private fun queueVisit(db: SQLiteDatabase, seq: Long, revision: Int) {
        db.rawQuery("SELECT v.remote_id,s.id,s.name,v.arrival,v.departure FROM visits v JOIN staff s ON s.id=v.staff WHERE v.seq=?", arrayOf(seq.toString())).use { c ->
            check(c.moveToFirst())
            val eventId = UUID.randomUUID().toString()
            val payload = JSONObject().put("id", eventId).put("visitId", c.getString(0))
                .put("workerId", c.getString(1)).put("workerName", c.getString(2))
                .put("arrival", c.getLong(3)).put("departure", if (c.isNull(4)) JSONObject.NULL else c.getLong(4))
                .put("revision", revision)
            db.insertOrThrow("sync_outbox", null, ContentValues().apply { put("id", eventId); put("payload", payload.toString()) })
        }
    }
    fun pendingSync(): List<Pair<String, String>> = readableDatabase.rawQuery("SELECT id,payload FROM sync_outbox ORDER BY rowid LIMIT 50", null).use { c ->
        buildList { while(c.moveToNext()) add(c.getString(0) to c.getString(1)) }
    }
    fun acknowledgeSync(id: String) { writableDatabase.delete("sync_outbox", "id=?", arrayOf(id)) }
    fun pendingCount(): Long = readableDatabase.rawQuery("SELECT COUNT(*) FROM sync_outbox", null).use { it.moveToFirst(); it.getLong(0) }
    fun history(): List<Map<String, Any?>> = readableDatabase.rawQuery(
        "SELECT s.name,s.id,v.arrival,v.departure FROM visits v JOIN staff s ON s.id=v.staff ORDER BY v.seq DESC", null
    ).use { c -> buildList {
        while(c.moveToNext()) add(mapOf("name" to c.getString(0), "id" to c.getString(1), "arrival" to c.getLong(2),
            "departure" to if(c.isNull(3)) null else c.getLong(3)))
    } }
}
