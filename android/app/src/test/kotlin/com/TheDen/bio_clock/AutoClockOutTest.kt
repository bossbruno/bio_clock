package com.TheDen.bio_clock

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class AutoClockOutTest {
    private lateinit var context: Context
    private val midnight = 1797206400000L // 2026-12-14 00:00 UTC / Africa/Accra
    private var now = midnight - 3600000
    private lateinit var db: Records
    @Before fun setup() {
        context = ApplicationProvider.getApplicationContext()
        context.deleteDatabase("bioclock.db")
        db = Records(context) { now }
        db.setAutoClockOutMinute(0)
        val face = FloatArray(128); face[0] = 1f
        db.enrol("BC-001", "Test Worker", listOf(face,face,face), "Operations", "HQ")
        db.acknowledgeSync(db.pendingSync().single().first)
    }
    @After fun cleanup() { db.close(); context.deleteDatabase("bioclock.db") }
    @Test fun midnightClosesExactlyOnceAndAllowsNextMorningClockIn() {
        db.record("BC-001", null)
        assertEquals(0, db.autoClockOut(midnight-1))
        now = midnight
        assertEquals(1, db.autoClockOut())
        assertEquals(midnight, db.history().single()["departure"])
        assertEquals("auto", db.history().single()["clockOutReason"])
        assertEquals(0, db.autoClockOut())
        assertEquals(2L, db.pendingCount())
        val event = JSONObject(db.pendingSync().last().second)
        assertEquals(midnight, event.getLong("departure"))
        assertEquals("auto", event.getString("clockOutReason"))
        assertEquals(2, event.getInt("revision"))
        now += 8*3600000
        val face=FloatArray(128);face[0]=1f
        assertNull(db.recognise(face)["visit"])
        db.record("BC-001",null)
        assertEquals(2,db.history().size)
    }
    @Test fun reopeningSeveralDaysLaterUsesOriginalMidnightAndDurableQueue() {
        db.record("BC-001",null);db.close()
        now = midnight + 3*86400000L
        db = Records(context) { now }
        val face=FloatArray(128);face[0]=1f
        assertNull(db.recognise(face)["visit"])
        assertEquals(midnight,db.history().single()["departure"])
        val queued=db.pendingSync()
        db.close();db=Records(context) { now }
        assertEquals(queued,db.pendingSync())
        assertEquals(0,db.autoClockOut())
    }
    @Test fun manualDepartureIsPreservedAndMidnightArrivalBelongsToNewDay() {
        db.record("BC-001",null)
        now = midnight-1
        val face=FloatArray(128);face[0]=1f
        db.record("BC-001",db.recognise(face)["visit"] as Long)
        now = midnight
        assertEquals(0,db.autoClockOut())
        assertNull(db.history().single()["clockOutReason"])
        db.record("BC-001",null)
        assertEquals(0,db.autoClockOut())
        assertNull(db.history().first()["departure"])
    }
    @Test fun confirmationAcrossMidnightCannotClockOutOrClockInSilently() {
        db.record("BC-001",null)
        val face=FloatArray(128);face[0]=1f
        val visit=db.recognise(face)["visit"] as Long
        now=midnight
        try { db.record("BC-001",visit);fail("Rescan required") } catch (_:IllegalArgumentException) {}
        assertEquals(1,db.history().size)
        assertEquals("auto",db.history().single()["clockOutReason"])
        assertEquals(2L,db.pendingCount())
    }
    @Test fun customCutoffSurvivesRestartAndLaterPolicyChanges() {
        now = midnight + 8*3600000L
        db.setAutoClockOutMinute(18*60)
        db.record("BC-001",null)
        db.setAutoClockOutMinute(20*60)
        db.close();db=Records(context) { now }
        assertEquals(20*60,db.autoClockOutMinute())
        assertEquals(0,db.autoClockOut(midnight+18*3600000L-1))
        now=midnight+18*3600000L
        assertEquals(1,db.autoClockOut())
        assertEquals(now,db.history().single()["departure"])
        val event=JSONObject(db.pendingSync().last().second)
        assertEquals(18*60,event.getInt("autoClockOutMinute"))
        db.record("BC-001",null)
        assertEquals(0,db.autoClockOut())
        now=midnight+20*3600000L
        assertEquals(1,db.autoClockOut())
        assertEquals(now,db.history().first()["departure"])
    }
    @Test fun arrivalAtCutoffUsesFollowingDayAndInvalidPolicyIsRejected() {
        assertEquals(midnight+86400000L+18*3600000L,db.cutoffAfter(midnight+18*3600000L,1080))
        assertEquals(midnight+86400000L+18*3600000L,db.cutoffAfter(midnight+19*3600000L,1080))
        for (minute in listOf(-1,1440)) {
            try { db.setAutoClockOutMinute(minute);fail("Invalid policy accepted") } catch (_:IllegalArgumentException) {}
        }
    }
}
