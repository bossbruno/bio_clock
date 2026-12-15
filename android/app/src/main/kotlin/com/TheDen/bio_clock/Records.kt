package com.TheDen.bio_clock

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.nio.ByteBuffer
import java.util.UUID
import org.json.JSONObject

internal class Records(ctx: Context, private val clock: () -> Long = System::currentTimeMillis) : SQLiteOpenHelper(ctx, "bioclock.db", null, 6) {
    private val context = ctx.applicationContext
    override fun onConfigure(db: SQLiteDatabase) = db.setForeignKeyConstraintsEnabled(true)
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE staff(id TEXT PRIMARY KEY COLLATE NOCASE, name TEXT NOT NULL, department TEXT NOT NULL DEFAULT '', location TEXT NOT NULL DEFAULT '', profile_revision INTEGER NOT NULL DEFAULT -1)")
        db.execSQL("CREATE TABLE samples(staff TEXT NOT NULL REFERENCES staff(id), vector BLOB NOT NULL)")
        db.execSQL("CREATE TABLE visits(seq INTEGER PRIMARY KEY, staff TEXT NOT NULL REFERENCES staff(id), arrival INTEGER NOT NULL, departure INTEGER, clock_out_reason TEXT, auto_clock_out_minute INTEGER NOT NULL DEFAULT 0, remote_id TEXT NOT NULL UNIQUE)")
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
        if (old < 6) db.execSQL("ALTER TABLE visits ADD COLUMN auto_clock_out_minute INTEGER NOT NULL DEFAULT 0")
        if (old < 5) db.execSQL("ALTER TABLE visits ADD COLUMN clock_out_reason TEXT")
        if (old < 4) db.execSQL("ALTER TABLE staff ADD COLUMN profile_revision INTEGER NOT NULL DEFAULT -1")
    }
    // Cache the administrator's policy for new visits, including offline clock-ins.
    private val policyPrefs = context.getSharedPreferences("attendance_policy", Context.MODE_PRIVATE)
    fun autoClockOutMinute(): Int = policyPrefs.getInt("minute", 0)
    fun setAutoClockOutMinute(minute: Int) {
        require(minute in 0..1439) { "Invalid auto clock-out time." }
        check(policyPrefs.edit().putInt("minute", minute).commit())
    }
    internal fun midnightAfter(arrival: Long): Long = cutoffAfter(arrival, 0)
    internal fun cutoffAfter(arrival: Long, minute: Int): Long {
        val today = arrival / 86400000L * 86400000L + minute * 60000L
        return if (today > arrival) today else today + 86400000L
    }
    fun autoClockOut(now: Long = clock()): Int {
        val db = writableDatabase
        db.beginTransaction()
        var count = 0
        try {
            db.rawQuery("SELECT seq,arrival,auto_clock_out_minute FROM visits WHERE departure IS NULL", null).use { c ->
                while (c.moveToNext()) {
                    val departure = cutoffAfter(c.getLong(1), c.getInt(2))
                    if (departure > now) continue
                    val seq = c.getLong(0)
                    db.update("visits", ContentValues().apply { put("departure", departure); put("clock_out_reason", "auto") }, "seq=? AND departure IS NULL", arrayOf(seq.toString()))
                    queueVisit(db, seq, 2)
                    count++
                }
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        return count
    }
    private val cutoff = 0.42 // Pilot cosine threshold; validate on the target kiosk.
    private var cached: FaceIndex? = null
    private var matchMs: Double? = null
    private var loadMs: Double? = null

    @Synchronized fun warmCache(): FaceIndex {
        cached?.let { return it }
        val start = System.nanoTime()
        val index = FaceIndex()
        readableDatabase.rawQuery("SELECT staff,vector FROM samples ORDER BY rowid", null).use { c ->
            while (c.moveToNext()) {
                val blob = c.getBlob(1)
                require(blob.size == 512) { "Stored face sample is invalid." }
                val buffer = ByteBuffer.wrap(blob)
                index.add(c.getString(0), FloatArray(128) { buffer.float })
            }
        }
        loadMs = (System.nanoTime() - start) / 1e6
        cached = index
        return index
    }

    @Synchronized override fun close() {
        cached = null
        super.close()
    }

    @Synchronized fun diagnostics(): Map<String, Any?> {
        val index = warmCache()
        val visits = readableDatabase.compileStatement("SELECT COUNT(*) FROM visits").use { it.simpleQueryForLong() }
        return mapOf("employees" to index.size, "templates" to index.count,
            "templateBytes" to index.count * 512L, "visits" to visits,
            "loadMs" to loadMs, "matchMs" to matchMs) + FaceModel.timings
    }

    @Synchronized fun enrol(id: String, name: String, vectors: List<FloatArray>, department: String, location: String) {
        require(id.isNotBlank() && name.isNotBlank() && vectors.size == 3) { "Complete staff details and all three captures." }
        require(id.trim().length in 1..100 && name.trim().length in 1..160 && department.trim().length in 1..100 && location.trim().length in 1..100) { "Enter staff ID, name, department and assigned location within the field limits." }
        val index = warmCache()
        require(vectors.all { v -> v.size == 128 && v.all { it.isFinite() } })
        val db = writableDatabase
        db.beginTransaction()
        try {
            require(!db.rawQuery("SELECT id FROM staff WHERE id=?", arrayOf(id)).use { it.moveToFirst() }) { "Staff ID already enrolled." }
            for ((i, vector) in vectors.withIndex()) {
                require(vectors.take(i).all { FaceIndex.score(vector, it) >= cutoff }) { "Samples did not match. Capture the same person three times." }
                require((index.topTwo(vector).firstOrNull()?.value ?: -1.0) < cutoff) { "This face resembles an existing enrolment." }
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
        vectors.forEach { index.add(id, it) }
        PilotDiagnostics.event(context, "storage", "enrolment_committed samples=${vectors.size}")
    }
    private fun queueWorker(db: SQLiteDatabase, id: String, name: String, department: String, location: String) {
        val eventId = UUID.randomUUID().toString()
        val payload = JSONObject().put("id", eventId).put("type", "worker")
            .put("workerId", id).put("workerName", name)
            .put("department", department).put("location", location)
        db.insertOrThrow("sync_outbox", null, ContentValues().apply { put("id", eventId); put("payload", payload.toString()) })
    }
    fun workers(): List<Map<String, Any?>> = readableDatabase.rawQuery(
        "SELECT s.id,s.name,s.department,s.location,EXISTS(SELECT 1 FROM visits v WHERE v.staff=s.id AND v.departure IS NULL) FROM staff s ORDER BY s.name COLLATE NOCASE",null
    ).use { c -> buildList { while(c.moveToNext()) add(mapOf("id" to c.getString(0),"name" to c.getString(1),"department" to c.getString(2),"location" to c.getString(3),"clockedIn" to (c.getInt(4)==1))) } }
    fun profileVersions(): List<Pair<String, Long>> = readableDatabase.rawQuery(
        "SELECT id,profile_revision FROM staff",null
    ).use { c -> buildList { while(c.moveToNext()) add(c.getString(0) to c.getLong(1)) } }

    fun applyWorkerProfiles(profiles: org.json.JSONArray) {
        val db=writableDatabase
        db.beginTransaction()
        try {
            for(i in 0 until profiles.length()) {
                val p=profiles.getJSONObject(i)
                val id=p.getString("id"); val name=p.getString("name"); val department=p.getString("department"); val location=p.getString("location"); val revision=p.getLong("profile_revision")
                require(id.length in 1..100 && name.length in 1..160 && department.length<=100 && location.length<=100 && revision>=0) { "Invalid downloaded worker profile." }
                db.update("staff",ContentValues().apply {put("name",name);put("department",department);put("location",location);put("profile_revision",revision)},"id=? AND profile_revision<?",arrayOf(id,revision.toString()))
            }
            db.setTransactionSuccessful()
        } finally {db.endTransaction()}
    }
    @Synchronized fun recognise(probe: FloatArray): Map<String, Any?> {
        autoClockOut()
        val index = warmCache()
        val start = System.nanoTime()
        val ranks = index.topTwo(probe)
        matchMs = (System.nanoTime() - start) / 1e6
        require(ranks.isNotEmpty()) { "No workers are enrolled on this kiosk. Ask an administrator to enrol you here." }
        val first = ranks.first()
        PilotDiagnostics.event(context, "matching",
            "candidates=${index.size} best=${first.value} runner_up=${ranks.getOrNull(1)?.value} cutoff=$cutoff margin=0.06")
        require(first.value >= cutoff && (ranks.size == 1 || first.value - ranks[1].value >= 0.06)) { "Face not recognised. Face the light and scan again. If this keeps happening, ask an administrator to check your enrolment." }
        val name = readableDatabase.rawQuery("SELECT name FROM staff WHERE id=?", arrayOf(first.key)).use { it.moveToFirst(); it.getString(0) }
        PilotDiagnostics.event(context, "matching", "accepted")
        return mapOf("id" to first.key, "name" to name, "visit" to openVisit(first.key))
    }
    private fun openVisit(id: String) = readableDatabase.rawQuery("SELECT seq FROM visits WHERE staff=? AND departure IS NULL", arrayOf(id)).use {
        if (it.moveToFirst()) it.getLong(0) else null
    }
    fun record(id: String, visit: Long?) {
        val now = clock()
        autoClockOut(now)
        val db = writableDatabase
        db.beginTransaction()
        try {
            require(openVisit(id) == visit) { "Attendance changed. Scan again." }
            val seq = if (visit == null) {
                db.insertOrThrow("visits", null, ContentValues().apply { put("staff", id); put("arrival", now); put("auto_clock_out_minute", autoClockOutMinute()); put("remote_id", UUID.randomUUID().toString()) })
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
        db.rawQuery("SELECT v.remote_id,s.id,s.name,v.arrival,v.departure,v.clock_out_reason,v.auto_clock_out_minute FROM visits v JOIN staff s ON s.id=v.staff WHERE v.seq=?", arrayOf(seq.toString())).use { c ->
            check(c.moveToFirst())
            val eventId = UUID.randomUUID().toString()
            val payload = JSONObject().put("id", eventId).put("visitId", c.getString(0))
                .put("workerId", c.getString(1)).put("workerName", c.getString(2))
                .put("arrival", c.getLong(3)).put("departure", if (c.isNull(4)) JSONObject.NULL else c.getLong(4))
                .put("revision", revision)
            if (c.getInt(6) != 0) payload.put("autoClockOutMinute", c.getInt(6))
            if (!c.isNull(5)) payload.put("clockOutReason", c.getString(5))
            db.insertOrThrow("sync_outbox", null, ContentValues().apply { put("id", eventId); put("payload", payload.toString()) })
        }
    }
    fun pendingSync(): List<Pair<String, String>> = readableDatabase.rawQuery("SELECT id,payload FROM sync_outbox ORDER BY rowid LIMIT 50", null).use { c ->
        buildList { while(c.moveToNext()) add(c.getString(0) to c.getString(1)) }
    }
    fun acknowledgeSync(id: String) { writableDatabase.delete("sync_outbox", "id=?", arrayOf(id)) }
    fun pendingCount(): Long = readableDatabase.rawQuery("SELECT COUNT(*) FROM sync_outbox", null).use { it.moveToFirst(); it.getLong(0) }
    fun history(): List<Map<String, Any?>> = readableDatabase.rawQuery(
        "SELECT s.name,s.id,v.arrival,v.departure,v.clock_out_reason FROM visits v JOIN staff s ON s.id=v.staff ORDER BY v.seq DESC", null
    ).use { c -> buildList {
        while(c.moveToNext()) add(mapOf("name" to c.getString(0), "id" to c.getString(1), "arrival" to c.getLong(2),
            "departure" to (if(c.isNull(3)) null else c.getLong(3)), "clockOutReason" to (if(c.isNull(4)) null else c.getString(4))))
    } }
}
