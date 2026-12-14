package com.TheDen.bio_clock

import android.content.Intent
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.MethodChannel
import java.util.concurrent.Executors

class MainActivity : FlutterActivity() {
    private var pending: MethodChannel.Result? = null
    private val admin by lazy { KioskAdmin(applicationContext) }
    private val db by lazy { Records(applicationContext) }
    private val sync by lazy { AttendanceSync(applicationContext, db) }
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private val retrySync = object : Runnable {
        override fun run() { sync.kick(); handler.postDelayed(this, 60000) }
    }
    private val network by lazy { getSystemService(android.net.ConnectivityManager::class.java)!! }
    private val connectivity = object : android.net.ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(n: android.net.Network, caps: android.net.NetworkCapabilities) {
            val validated = caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            handler.post {
                if (watching && network.activeNetwork == n) {
                    if (offline && validated) sync.kick()
                    offline = !validated
                }
            }
        }
        override fun onLost(n: android.net.Network) { handler.post { offline = true } }
    }
    private var watching = false
    private var offline = true
    override fun onResume() {
        super.onResume()
        offline = network.getNetworkCapabilities(network.activeNetwork)?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED) != true
        watching = runCatching { network.registerDefaultNetworkCallback(connectivity) }.isSuccess
        handler.post(retrySync)
    }
    override fun onPause() {
        handler.removeCallbacks(retrySync)
        if (watching) network.unregisterNetworkCallback(connectivity)
        watching = false
        super.onPause()
    }
    private val worker = Executors.newSingleThreadExecutor()

    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)
        worker.execute { runCatching { db.warmCache() }.onFailure {
            PilotDiagnostics.event(applicationContext, "storage", "cache_load_failed")
        } }
        MethodChannel(flutterEngine.dartExecutor.binaryMessenger, "bioclock/attendance").setMethodCallHandler { call, result ->
            if (call.method == "capture") {
                if (pending != null) result.error("busy", "Capture already open.", null)
                else {
                    pending = result
                    startActivityForResult(Intent(this, FaceCapture::class.java).putExtra("prompt", call.argument<String>("prompt")), 41)
                }
                return@setMethodCallHandler
            }
            worker.execute {
                try {
                    if(call.method in setOf("enrol","workers","history","syncStatus","configureSync","syncNow")) KioskAdmin.requireAccess()
                    val value: Any? = when(call.method) {
                        "adminStatus" -> mapOf("configured" to admin.configured())
                        "adminSetup" -> {admin.setup(call.argument<String>("username") ?: "",call.argument<String>("password") ?: "");null}
                        "adminLogin" -> {admin.login(call.argument<String>("username") ?: "",call.argument<String>("password") ?: "");null}
                        "adminLock" -> {KioskAdmin.lock();null}
                        "syncStatus" -> sync.status() + db.diagnostics()
                        "configureSync" -> { sync.configure(call.argument<String>("bundle") ?: ""); sync.kick(force = true); null }
                        "syncNow" -> { sync.kick(force = true); null }
                        "workers" -> db.workers()
                        "history" -> db.history()
                        "recognise" -> db.recognise(vector(call.argument<Any>("sample")))
                        "enrol" -> {
                            db.enrol(call.argument<String>("id")!!.trim(), call.argument<String>("name")!!.trim(),
                                call.argument<List<Any>>("samples")!!.map(::vector),
                                call.argument<String>("department") ?: "", call.argument<String>("location") ?: "")
                            sync.kick()
                            null
                        }
                        "record" -> { db.record(call.argument<String>("id")!!, call.argument<Number>("visit")?.toLong()); sync.kick(); null }
                        else -> { runOnUiThread { result.notImplemented() }; return@execute }
                    }
                    runOnUiThread { result.success(value) }
                } catch (e: Exception) { runOnUiThread { result.error("attendance", e.message, null) } }
            }
        }
    }
    private fun vector(value: Any?): FloatArray {
        val v = value as? FloatArray ?: error("Invalid face sample.")
        require(v.size == 128 && v.all { it.isFinite() })
        return v
    }
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 41) {
            pending?.success(if (resultCode == RESULT_OK) data?.getFloatArrayExtra("vector") else null)
            pending = null
        }
    }
    override fun onStop() { if(pending==null) KioskAdmin.lock();super.onStop() }
    override fun onDestroy() { KioskAdmin.lock(); handler.removeCallbacks(retrySync); worker.execute { sync.close() }; worker.shutdown(); super.onDestroy() }
}
