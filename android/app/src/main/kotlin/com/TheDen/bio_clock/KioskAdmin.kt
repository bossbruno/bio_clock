package com.TheDen.bio_clock

import android.content.Context
import android.os.SystemClock
import android.util.Base64
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/** Local-only password verifier. No plaintext password, default account or network dependency. */
internal class KioskAdmin(context: Context) {
    private val prefs=context.getSharedPreferences("kiosk_admin",Context.MODE_PRIVATE)
    companion object {
        private var expiresAt=0L
        private var generation=0L
        @Synchronized fun lock() {expiresAt=0L;generation++}
        @Synchronized private fun checkpoint() = generation
        @Synchronized private fun unlock(start:Long) {
            check(start==generation) {"Administrator login interrupted. Try again."}
            expiresAt=SystemClock.elapsedRealtime()+5*60*1000
        }
        @Synchronized fun requireAccess() {check(expiresAt>SystemClock.elapsedRealtime()) {"Administrator login required."}}
    }
    fun configured()=prefs.contains("verifier")
    private fun derive(password:String,salt:ByteArray):ByteArray {
        val spec=PBEKeySpec(password.toCharArray(),salt,600000,256)
        return try {SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1").generateSecret(spec).encoded} finally {spec.clearPassword()}
    }
    @Synchronized fun setup(username:String,password:String) {
        check(!configured()) {"Administrator already configured. Sign in instead."}
        require(username.trim().length in 3..80 && password.length in 12..128) {"Use an admin name of 3–80 characters and a password of 12–128 characters."}
        val start=checkpoint()
        val salt=ByteArray(32).also{SecureRandom().nextBytes(it)}
        val hash=derive(password,salt)
        check(prefs.edit().putString("username",username.trim()).putString("salt",Base64.encodeToString(salt,Base64.NO_WRAP)).putString("verifier",Base64.encodeToString(hash,Base64.NO_WRAP)).putInt("failures",0).putLong("retryAt",0).commit())
        unlock(start)
    }
    @Synchronized fun login(username:String,password:String) {
        check(configured()) {"Set up this kiosk's administrator first."}
        lock()
        val start=checkpoint()
        check(System.currentTimeMillis()>=prefs.getLong("retryAt",0)) {"Too many attempts. Wait before trying again."}
        require(password.length<=128 && username.length<=80) {"Invalid administrator name or password."}
        val hash=derive(password,Base64.decode(prefs.getString("salt",null),Base64.NO_WRAP))
        val correct=MessageDigest.isEqual(hash,Base64.decode(prefs.getString("verifier",null),Base64.NO_WRAP)) && username.trim()==prefs.getString("username",null)
        if(!correct) {
            val failures=(prefs.getInt("failures",0)+1).coerceAtMost(20)
            val delay=if(failures>=5) (60000L*(failures-4)).coerceAtMost(900000L) else 0L
            check(prefs.edit().putInt("failures",failures).putLong("retryAt",System.currentTimeMillis()+delay).commit())
            error("Invalid administrator name or password.")
        }
        check(prefs.edit().putInt("failures",0).putLong("retryAt",0).commit());unlock(start)
    }
}
