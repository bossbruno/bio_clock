package com.TheDen.bio_clock

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.net.URL
import java.security.KeyStore
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.net.ssl.HttpsURLConnection

/** Credentials stay encrypted in app-private storage; payloads never include face templates. */
internal class AttendanceSync(private val context: Context) {
    companion object { const val ORIGIN = "https://bioclock-admin-bossbruno.kwakye105.chatgpt.site" }
    private val prefs = context.getSharedPreferences("attendance_sync", Context.MODE_PRIVATE)
    private val executor = Executors.newSingleThreadExecutor()
    private val running = AtomicBoolean(false)
    private val alias = "bioclock-sync-config"
    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }
    @Synchronized private fun config(): JSONObject? {
        val stored = prefs.getString("encrypted", null) ?: return null
        val bytes = Base64.decode(stored, Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes.copyOfRange(0,12)))
        return JSONObject(String(cipher.doFinal(bytes.copyOfRange(12,bytes.size)), Charsets.UTF_8))
    }
    @Synchronized fun configure(bundle: String) {
        require(!running.get()) { "Sync is running. Try again shortly." }
        require(bundle.length in 40..12000) { "Paste the connection code from the admin website." }
        val value = try { JSONObject(String(Base64.decode(bundle.trim(), Base64.DEFAULT), Charsets.UTF_8)) }
            catch (e: Exception) { error("Invalid connection code.") }
        require(value.optInt("v") == 1 && value.optString("url") == ORIGIN && value.optString("token").length in 40..200 && value.optString("gateway").length in 20..8000 && value.optString("device").isNotBlank()) { "Invalid connection code." }
        // Never reassign an installation's queued history to another device after it is paired.
        val previous = config()
        require(previous == null || previous.optString("device") == value.optString("device")) { "This app is already paired with another device. Keep its connection to preserve attendance attribution." }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val bytes = cipher.iv + cipher.doFinal(value.toString().toByteArray(Charsets.UTF_8))
        check(prefs.edit().putString("encrypted", Base64.encodeToString(bytes, Base64.NO_WRAP)).putString("message", "Connected. Attendance is queued for upload.").commit())
    }
    fun status(): Map<String, Any?> {
        val value = try { config() } catch (e: Exception) { null }
        val db=Records(context)
        return try { mapOf("connected" to (value!=null), "device" to value?.optString("name"), "location" to value?.optString("location"),
            "pending" to db.pendingCount(), "running" to running.get(), "message" to prefs.getString("message", "Not connected to the admin website.")) } finally { db.close() }
    }
    @Synchronized fun kick() {
        if (!running.compareAndSet(false,true)) return
        executor.execute {
            val db=Records(context)
            try {
                val value=config() ?: return@execute
                for ((id,payload) in db.pendingSync()) {
                    val connection=URL("$ORIGIN/api/kiosk/events").openConnection() as HttpsURLConnection
                    try {
                        connection.requestMethod="POST"; connection.instanceFollowRedirects=false
                        connection.connectTimeout=10000; connection.readTimeout=10000; connection.doOutput=true
                        connection.setRequestProperty("Content-Type","application/json")
                        connection.setRequestProperty("Authorization","Bearer ${value.getString("token")}")
                        connection.setRequestProperty("OAI-Sites-Authorization","Bearer ${value.getString("gateway")}")
                        connection.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
                        if (connection.responseCode !in 200..299) {
                            val message=when(connection.responseCode) {
                                401,403->"Connection rejected. Ask the administrator to check device access."
                                409->"Attendance conflict. Ask the administrator to check the worker ID."
                                400->"Attendance rejected. Check the phone date/time and contact the administrator."
                                else->"Upload unavailable. Saved attendance will retry while the app is open."
                            }
                            error(message)
                        }
                        val response=connection.inputStream.bufferedReader().use { it.readText() }
                        check(JSONObject(response).optString("accepted")==id) { "Upload was not acknowledged. Attendance remains queued." }
                        db.acknowledgeSync(id)
                    } finally { connection.disconnect() }
                }
                prefs.edit().putString("message", if(db.pendingCount()==0L) "All queued attendance uploaded." else "More attendance is queued; syncing will continue.").apply()
            } catch (e: Exception) {
                val safe = if(e is IllegalStateException) e.message else "Could not connect. Attendance is saved and will retry while the app is open."
                prefs.edit().putString("message",safe).apply()
            } finally { db.close();running.set(false) }
        }
    }
    fun close(){executor.shutdown()}
}
