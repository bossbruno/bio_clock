package com.TheDen.bio_clock

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class RecordsSyncTest {
    private lateinit var context: Context
    @Before fun before() { context=ApplicationProvider.getApplicationContext();context.deleteDatabase("bioclock.db") }
    @After fun after() { context.deleteDatabase("bioclock.db") }
    private fun enrol(db:Records) { val v=FloatArray(128);v[0]=1f;db.enrol("BC-001","Test Worker",listOf(v,v,v),"Operations","Branch office"); db.acknowledgeSync(db.pendingSync().single().first) }
    @Test fun confirmedAttendanceQueuesDurablyAndAcknowledgesOneEvent() {
        var db=Records(context);enrol(db)
        assertEquals(0L,db.pendingCount())
        db.record("BC-001",null)
        val first=db.pendingSync().single();val arrival=JSONObject(first.second)
        assertEquals(1,arrival.getInt("revision"));assertTrue(arrival.isNull("departure"))
        db.close();db=Records(context)
        assertEquals(first,db.pendingSync().single())
        val visit=db.readableDatabase.rawQuery("SELECT seq FROM visits",null).use {it.moveToFirst();it.getLong(0)}
        db.record("BC-001",visit)
        val second=JSONObject(db.pendingSync()[1].second)
        assertEquals(arrival.getString("visitId"),second.getString("visitId"))
        assertEquals(2,second.getInt("revision"));assertFalse(second.isNull("departure"))
        db.acknowledgeSync(first.first)
        assertEquals(1L,db.pendingCount());assertEquals(1,db.history().size)
        db.close()
    }
    @Test fun enrolmentProfileSurvivesReopenAndQueuesWithoutAttendance() {
        var db=Records(context); val v=FloatArray(128);v[0]=1f
        db.enrol("BC-001","Test Worker",listOf(v,v,v),"Operations","Branch office")
        db.close();db=Records(context)
        val profile=JSONObject(db.pendingSync().single().second)
        assertEquals("worker",profile.getString("type"))
        assertEquals("Operations",profile.getString("department"))
        assertEquals("Branch office",profile.getString("location"))
        assertTrue(db.history().isEmpty())
        db.readableDatabase.rawQuery("SELECT department,location FROM staff",null).use { assertTrue(it.moveToFirst());assertEquals("Operations",it.getString(0));assertEquals("Branch office",it.getString(1)) }
        db.close()
    }
    @Test fun staleConfirmationDoesNotAddAnOutboxEvent() {
        val db=Records(context);enrol(db);db.record("BC-001",null)
        try {db.record("BC-001",null);fail("Expected stale confirmation rejection")} catch (_:IllegalArgumentException) {}
        assertEquals(1L,db.pendingCount());assertEquals(1,db.history().size);db.close()
    }
    @Test fun downloadedProfileDoesNotRewriteQueuedAttendanceOrCreateEnrolments() {
        val db=Records(context);enrol(db);db.record("BC-001",null)
        val before=db.pendingSync().single()
        val profile=JSONObject().put("id","BC-001").put("name","Admin Name").put("department","Finance").put("location","HQ").put("profile_revision",3)
        db.applyWorkerProfiles(org.json.JSONArray().put(profile))
        assertEquals(before,db.pendingSync().single())
        assertEquals("Admin Name",db.workers().single()["name"])
        assertEquals(true,db.workers().single()["clockedIn"])
        profile.put("id","NOT-ENROLLED")
        db.applyWorkerProfiles(org.json.JSONArray().put(profile))
        assertEquals(1,db.workers().size);db.close()
    }
    @Test fun versionThreeUpgradePreservesProfileDetails() {
        val file=context.getDatabasePath("bioclock.db");file.parentFile!!.mkdirs()
        SQLiteDatabase.openOrCreateDatabase(file,null).use { old ->
            old.execSQL("CREATE TABLE staff(id TEXT PRIMARY KEY COLLATE NOCASE,name TEXT NOT NULL,department TEXT NOT NULL DEFAULT '',location TEXT NOT NULL DEFAULT '')")
            old.execSQL("INSERT INTO staff VALUES('BC-001','Test Worker','Finance','HQ')")
            old.execSQL("CREATE TABLE visits(seq INTEGER PRIMARY KEY, staff TEXT, arrival INTEGER, departure INTEGER, remote_id TEXT)")
            old.version=3
        }
        val db=Records(context)
        db.readableDatabase.rawQuery("SELECT department,location,profile_revision FROM staff",null).use {assertTrue(it.moveToFirst());assertEquals("Finance",it.getString(0));assertEquals("HQ",it.getString(1));assertEquals(-1,it.getInt(2))}
        db.close()
    }
    @Test fun versionTwoUpgradeKeepsPendingUploadsAndAddsEmptyProfileFields() {
        val file=context.getDatabasePath("bioclock.db");file.parentFile!!.mkdirs()
        SQLiteDatabase.openOrCreateDatabase(file,null).use { old ->
            old.execSQL("CREATE TABLE staff(id TEXT PRIMARY KEY COLLATE NOCASE,name TEXT NOT NULL)")
            old.execSQL("CREATE TABLE sync_outbox(id TEXT PRIMARY KEY,payload TEXT NOT NULL)")
            old.execSQL("INSERT INTO staff VALUES('BC-001','Test Worker')")
            old.execSQL("INSERT INTO sync_outbox VALUES('pending-id','original-payload')")
            old.execSQL("CREATE TABLE visits(seq INTEGER PRIMARY KEY, staff TEXT, arrival INTEGER, departure INTEGER, remote_id TEXT)")
            old.version=2
        }
        val db=Records(context)
        assertEquals("pending-id" to "original-payload",db.pendingSync().single())
        db.readableDatabase.rawQuery("SELECT name,department,location FROM staff",null).use {
            assertTrue(it.moveToFirst());assertEquals("Test Worker",it.getString(0));assertEquals("",it.getString(1));assertEquals("",it.getString(2))
        }
        db.close()
    }
    @Test fun versionOneUpgradePreservesStaffTemplatesAndHistory() {
        val file=context.getDatabasePath("bioclock.db");file.parentFile!!.mkdirs()
        SQLiteDatabase.openOrCreateDatabase(file,null).use { old ->
            old.execSQL("CREATE TABLE staff(id TEXT PRIMARY KEY COLLATE NOCASE,name TEXT NOT NULL)")
            old.execSQL("CREATE TABLE samples(staff TEXT NOT NULL REFERENCES staff(id),vector BLOB NOT NULL)")
            old.execSQL("CREATE TABLE visits(seq INTEGER PRIMARY KEY,staff TEXT NOT NULL REFERENCES staff(id),arrival INTEGER NOT NULL,departure INTEGER)")
            old.execSQL("CREATE UNIQUE INDEX open_staff ON visits(staff) WHERE departure IS NULL")
            old.execSQL("INSERT INTO staff VALUES('BC-001','Test Worker')")
            old.execSQL("INSERT INTO samples VALUES('BC-001',zeroblob(512))")
            old.execSQL("INSERT INTO visits VALUES(1,'BC-001',1700000000000,NULL)")
            old.version=1
        }
        val db=Records(context)
        assertEquals(1700000000000L,db.history().single()["arrival"])
        assertEquals(0L,db.pendingCount())
        db.readableDatabase.rawQuery("SELECT vector FROM samples",null).use{assertTrue(it.moveToFirst());assertEquals(512,it.getBlob(0).size)}
        val profile=JSONObject().put("id","BC-001").put("name","Updated Name").put("department","Finance").put("location","HQ").put("profile_revision",1)
        db.applyWorkerProfiles(org.json.JSONArray().put(profile))
        db.readableDatabase.rawQuery("SELECT COUNT(*) FROM samples",null).use {it.moveToFirst();assertEquals(1,it.getInt(0))}
        assertEquals(1,db.history().size)
        assertEquals("Updated Name",db.workers().single()["name"])
        profile.put("name","Stale Name").put("profile_revision",0)
        db.applyWorkerProfiles(org.json.JSONArray().put(profile))
        assertEquals("Updated Name",db.workers().single()["name"])
        assertEquals(0L,db.pendingCount())
        try { db.record("BC-001",1L); fail("Old visit should auto-close before confirmation") } catch (_: IllegalArgumentException) {}
        assertEquals(2,JSONObject(db.pendingSync().single().second).getInt("revision"));db.close()
    }

    @Test fun cacheTracksCommittedFacesAndRejectsAmbiguousProbesAfterRestart() {
        val db = Records(context)
        val cache = db.warmCache()
        assertEquals(0, cache.size)
        enrol(db)
        val other = FloatArray(128).apply { this[1] = 1f }
        db.enrol("B","Second",listOf(other,other,other),"IT","HQ")
        assertSame(cache, db.warmCache())
        assertEquals("B", db.recognise(other)["id"])
        try {
            db.enrol("C","Duplicate",listOf(other,other,other),"IT","HQ")
            fail("Duplicate accepted")
        } catch (_: IllegalArgumentException) {}
        assertEquals(6, db.diagnostics()["templates"])
        assertEquals(3072L, db.diagnostics()["templateBytes"])
        db.close()
        val reopened = Records(context)
        try {
            assertEquals("B", reopened.recognise(other)["id"])
            other[0] = 0.7071f
            other[1] = 0.7071f
            try {
                reopened.recognise(other)
                fail("Ambiguous match accepted")
            } catch (_: IllegalArgumentException) {}
            assertEquals(0L, reopened.diagnostics()["visits"])
        } finally { reopened.close() }
    }

    @Test fun idleChecksSkipNetworkAndPendingUploadsDoNotFetchProfiles() {
        val db = Records(context)
        enrol(db)
        val prefs = context.getSharedPreferences("test-pass", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val pass = SyncPass(db,prefs)
        val calls = mutableListOf<String>()
        val post: (String,String) -> JSONObject = { path, body ->
            calls.add(path.substringAfterLast('/'))
            when (calls.last()) {
                "policy" -> JSONObject().put("autoClockOutMinute", 900).put("profileVersion","1-0")
                "profiles" -> {
                    val known = JSONObject(body).getJSONArray("revisions").getInt(0)
                    val rows = org.json.JSONArray()
                    if (known < 0) rows.put(JSONObject("""{"id":"BC-001","name":"Test Worker","location":"HQ","department":"IT","profile_revision":0}"""))
                    JSONObject().put("workers",rows)
                }
                else -> JSONObject().put("accepted",JSONObject(body).getString("id"))
            }
        }
        pass.run(false,1000,post)
        assertEquals(listOf("policy","profiles"),calls)
        calls.clear()
        repeat(15) { pass.run(false,1000L+it*60000L,post) }
        assertTrue(calls.isEmpty())
        db.record("BC-001",null)
        try { pass.run(false,890000) { _,_ -> throw java.io.IOException() }; fail("Expected offline") }
        catch (_: java.io.IOException) {}
        assertEquals(1L,db.pendingCount())
        pass.run(false,890001,post)
        assertEquals(listOf("events"),calls)
        assertEquals(0L,db.pendingCount())
        calls.clear()
        pass.run(false,901000,post)
        assertEquals(listOf("policy"),calls)
        calls.clear()
        pass.run(true,901001,post)
        assertEquals(listOf("policy","profiles"),calls)
        db.close()
    }
}
