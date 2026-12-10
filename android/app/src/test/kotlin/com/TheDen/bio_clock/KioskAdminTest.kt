package com.TheDen.bio_clock

import android.content.Context
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24])
class KioskAdminTest {
    private lateinit var context: Context
    private val password = "sample-admin-password"
    @Before fun reset() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("kiosk_admin", Context.MODE_PRIVATE).edit().clear().commit()
        KioskAdmin.lock()
    }
    private fun denied(action: () -> Unit) {
        try { action(); fail("Expected access to be rejected") } catch (_: IllegalStateException) { }
    }
    @Test fun credentialsSurviveRecreationButSessionLocksAndExpires() {
        val admin = KioskAdmin(context)
        assertFalse(admin.configured())
        denied { KioskAdmin.requireAccess() }
        admin.setup("manager", password)
        KioskAdmin.requireAccess()
        val prefs = context.getSharedPreferences("kiosk_admin", Context.MODE_PRIVATE)
        assertFalse(prefs.all.values.contains(password))
        denied { admin.setup("another", password) }
        KioskAdmin.lock()
        denied { KioskAdmin.requireAccess() }
        val reopened = KioskAdmin(context)
        assertTrue(reopened.configured())
        reopened.login("manager", password)
        KioskAdmin.requireAccess()
        SystemClock.sleep(300001)
        denied { KioskAdmin.requireAccess() }
    }
    @Test fun wrongCredentialsLockSessionAndRepeatedFailuresPersistDelay() {
        val admin = KioskAdmin(context)
        admin.setup("manager", password)
        repeat(5) { denied { admin.login("manager", "wrong-password") } }
        denied { KioskAdmin.requireAccess() }
        denied { KioskAdmin(context).login("manager", password) }
        assertTrue(context.getSharedPreferences("kiosk_admin", Context.MODE_PRIVATE).getLong("retryAt",0)>System.currentTimeMillis())
    }
}
