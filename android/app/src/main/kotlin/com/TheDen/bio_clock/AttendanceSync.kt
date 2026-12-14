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
internal class AttendanceSync(private val context: Context, private val db: Records) {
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
        return mapOf("connected" to (value!=null), "device" to value?.optString("name"), "location" to value?.optString("location"),
            "autoClockOutMinute" to db.autoClockOutMinute(), "lastSuccess" to prefs.getLong("lastSuccess",0), "pending" to db.pendingCount(), "running" to running.get(), "message" to prefs.getString("message", "Not connected to the admin website."))
    }
    private var again = false
    private var forceNext = false
    private var closed = false

    @Synchronized fun kick(force: Boolean = false) {
        if (closed) return
        if (!running.compareAndSet(false,true)) {
            again = true
            forceNext = forceNext || force
            return
        }
        executor.execute {
            try {
                db.autoClockOut()
                if (!prefs.contains("encrypted")) return@execute
                val network = context.getSystemService(android.net.ConnectivityManager::class.java)
                if (!force && network?.activeNetwork == null) {
                    prefs.edit().putString("message", "Offline. Saved updates will retry when connected.").apply()
                    return@execute
                }
                val credentials by lazy { checkNotNull(config()) }
                SyncPass(db, prefs).run(force) { path, body -> request(credentials, path, body) }
            } catch (e: Exception) {
                val safe = if(e is IllegalStateException) e.message else "Could not connect. Attendance is saved and will retry while the app is open."
                prefs.edit().putString("message",safe).apply()
            } finally {
                synchronized(this) {
                    running.set(false)
                    if (again) {
                        val full = forceNext
                        again = false
                        forceNext = false
                        kick(full)
                    }
                }
            }
        }
    }
    private fun request(value: JSONObject, path: String, payload: String): JSONObject {
        val connection=URL("$ORIGIN$path").openConnection() as HttpsURLConnection
        try {
            connection.requestMethod="POST";connection.instanceFollowRedirects=false
            connection.connectTimeout=10000;connection.readTimeout=10000;connection.doOutput=true
            connection.setRequestProperty("Content-Type","application/json")
            connection.setRequestProperty("Authorization","Bearer ${value.getString("token")}")
            connection.setRequestProperty("OAI-Sites-Authorization","Bearer ${value.getString("gateway")}")
            connection.outputStream.use {it.write(payload.toByteArray(Charsets.UTF_8))}
            if(connection.responseCode !in 200..299) error(when(connection.responseCode) {
                401,403->"Connection rejected. Ask the administrator to check device access."
                409->"Worker conflict. Ask the administrator to review this staff ID on the website."
                400->"Update rejected. Check the phone date/time and worker details."
                else->"Sync unavailable. Saved updates will retry while the app is open."
            })
            return JSONObject(connection.inputStream.bufferedReader().use {it.readText()})
        } finally {connection.disconnect()}
    }
    @Synchronized fun close(){closed = true; executor.execute { db.close() };executor.shutdown()}
}
