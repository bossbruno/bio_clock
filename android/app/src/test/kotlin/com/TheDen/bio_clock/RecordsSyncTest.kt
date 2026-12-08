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
    @Test fun versionTwoUpgradeKeepsPendingUploadsAndAddsEmptyProfileFields() {
        val file=context.getDatabasePath("bioclock.db");file.parentFile!!.mkdirs()
        SQLiteDatabase.openOrCreateDatabase(file,null).use { old ->
            old.execSQL("CREATE TABLE staff(id TEXT PRIMARY KEY COLLATE NOCASE,name TEXT NOT NULL)")
            old.execSQL("CREATE TABLE sync_outbox(id TEXT PRIMARY KEY,payload TEXT NOT NULL)")
            old.execSQL("INSERT INTO staff VALUES('BC-001','Test Worker')")
            old.execSQL("INSERT INTO sync_outbox VALUES('pending-id','original-payload')")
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
        db.completeWorkerDetails("BC-001","Test Worker","Finance","HQ")
        val profile=db.pendingSync().single();assertEquals("worker",JSONObject(profile.second).getString("type"))
        db.acknowledgeSync(profile.first)
        db.readableDatabase.rawQuery("SELECT COUNT(*) FROM samples",null).use {it.moveToFirst();assertEquals(1,it.getInt(0))}
        assertEquals(1,db.history().size)
        try {db.completeWorkerDetails("BC-001","Other Person","Finance","HQ");fail("Expected name rejection")} catch (_:IllegalArgumentException) {}
        assertEquals(0L,db.pendingCount())
        db.record("BC-001",1L)
        assertEquals(2,JSONObject(db.pendingSync().single().second).getInt("revision"));db.close()
    }
}
