package com.TheDen.bio_clock

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.camera.core.*
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import java.io.File
import java.util.concurrent.Executors

class FaceCapture : ComponentActivity() {
    private lateinit var preview: PreviewView
    private lateinit var scanOverlay: FaceScanOverlay
    private lateinit var status: TextView
    private lateinit var button: Button
    private var camera: ImageCapture? = null
    private val worker = Executors.newSingleThreadExecutor()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        preview = PreviewView(this).apply {
            // TextureView lets the guide reliably composite above the camera feed.
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
        scanOverlay = FaceScanOverlay(this)
        val tablet = resources.configuration.smallestScreenWidthDp >= 600
        val landscapeTablet = tablet && resources.configuration.screenWidthDp >= 900 && resources.configuration.screenWidthDp > resources.configuration.screenHeightDp
        fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
        val ink = android.graphics.Color.rgb(20,62,54)
        val teal = android.graphics.Color.rgb(22,107,91)
        status = TextView(this).apply {
            text = intent.getStringExtra("prompt")
            setTypeface(null,android.graphics.Typeface.BOLD)
            textSize = if (tablet) 28f else 21f
            setTextColor(ink)
            accessibilityLiveRegion = android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE
            setPadding(0, dp(16), 0, dp(16))
        }
        button = Button(this).apply {
            text = "Capture face"
            textSize = if (tablet) 22f else 18f
            minHeight = dp(if (tablet) 76 else 56)
            backgroundTintList = android.content.res.ColorStateList.valueOf(teal)
            setTextColor(android.graphics.Color.WHITE)
            isEnabled = false
            setOnClickListener { capture() }
        }
        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24),dp(16),dp(24),dp(16))
            addView(TextView(this@FaceCapture).apply {
                text = "Face attendance"
                textSize = if (tablet) 30f else 22f
                setTextColor(ink)
                setTypeface(null,android.graphics.Typeface.BOLD)
            })
            addView(status)
            addView(button,LinearLayout.LayoutParams(MATCH_PARENT,android.view.ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(Button(this@FaceCapture).apply {
                text = "Cancel scan"
                textSize = 18f
                minHeight = dp(56)
                setOnClickListener { setResult(RESULT_CANCELED);finish() }
            },LinearLayout.LayoutParams(MATCH_PARENT,android.view.ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        val cameraPane = FrameLayout(this).apply {
            setBackgroundColor(android.graphics.Color.rgb(16,63,58))
            addView(preview, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            addView(scanOverlay, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        }
        setContentView(LinearLayout(this).apply {
            orientation = if (landscapeTablet) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            fitsSystemWindows = true
            setBackgroundColor(android.graphics.Color.rgb(244,247,246))
            if (landscapeTablet) {
                addView(cameraPane,LinearLayout.LayoutParams(0,MATCH_PARENT,1f))
                addView(ScrollView(this@FaceCapture).apply {addView(controls)},LinearLayout.LayoutParams(dp(340),MATCH_PARENT))
            } else {
                addView(cameraPane,LinearLayout.LayoutParams(MATCH_PARENT,0,1f))
                // Keep controls scrollable on short windows and with larger accessibility text.
                val controlHeight = dp(if (tablet) 320 else 280).coerceAtMost(dp(resources.configuration.screenHeightDp / 2))
                addView(ScrollView(this@FaceCapture).apply {addView(controls)},LinearLayout.LayoutParams(MATCH_PARENT,controlHeight))
            }
        })
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) startCamera()
        else requestPermissions(arrayOf(Manifest.permission.CAMERA), 8)
    }

    override fun onRequestPermissionsResult(code: Int, permissions: Array<String>, results: IntArray) {
        super.onRequestPermissionsResult(code, permissions, results)
        if (code == 8 && results.firstOrNull() == PackageManager.PERMISSION_GRANTED) startCamera()
        else status.text = "Camera access is required. Enable it in Settings, then try again."
    }

    private fun startCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            if (isDestroyed || isFinishing) return@addListener
            try {
                val provider = future.get()
                val feed = Preview.Builder().build().also { it.setSurfaceProvider(preview.surfaceProvider) }
                val shot = ImageCapture.Builder().build()
                val bound = provider.bindToLifecycle(this, CameraSelector.DEFAULT_FRONT_CAMERA, feed, shot)
                PilotDiagnostics.event(this, "camera", "bound lens=front")
                // Meter the centre of the guide so a bright background has less influence.
                preview.previewStreamState.observe(this) { stream ->
                    if (stream == PreviewView.StreamState.STREAMING && preview.width > 0 && preview.height > 0) {
                        val centre = preview.meteringPointFactory.createPoint(preview.width / 2f, preview.height / 2f, 0.28f)
                        val meter = FocusMeteringAction.Builder(centre, FocusMeteringAction.FLAG_AE)
                            .disableAutoCancel().build()
                        if (bound.cameraInfo.isFocusMeteringSupported(meter)) {
                            bound.cameraControl.startFocusAndMetering(meter)
                        }
                    }
                }
                camera = shot
                button.isEnabled = true
            } catch (e: Exception) {
                PilotDiagnostics.event(this, "camera", "bind_failed type=${e.javaClass.simpleName}")
                status.text = "Could not open the front camera."
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun capture() {
        val shot = camera ?: return
        button.isEnabled = false
        status.text = "Checking face…"
        button.text = "Checking face…"
        scanOverlay.setProcessing(true)
        val file = try {
            File.createTempFile("face-", ".jpg", cacheDir)
        } catch (e: Exception) {
            retry("Could not prepare capture. Try again.")
            return
        }
        try {
            shot.targetRotation = preview.display.rotation
            shot.takePicture(ImageCapture.OutputFileOptions.Builder(file).build(), worker,
                object : ImageCapture.OnImageSavedCallback {
                    override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                        try {
                            val vector = FaceModel.extract(applicationContext, file)
                            runOnUiThread {
                                if (!isDestroyed && !isFinishing) {
                                    scanOverlay.setProcessing(false)
                                    setResult(RESULT_OK, Intent().putExtra("vector", vector))
                                    finish()
                                }
                            }
                        } catch (e: Exception) { retry(e.message ?: "Could not process capture.") }
                        finally { file.delete() }
                    }
                    override fun onError(error: ImageCaptureException) {
                        file.delete()
                        PilotDiagnostics.event(applicationContext, "capture", "failed code=${error.imageCaptureError}")
                        retry("Capture failed. Try again.")
                    }
                })
        } catch (e: Exception) {
            file.delete()
            retry("Capture failed. Try again.")
        }
    }

    private fun retry(message: String) = runOnUiThread {
        if (!isDestroyed && !isFinishing) {
            scanOverlay.setProcessing(false)
            status.setTextColor(android.graphics.Color.rgb(132,42,14))
            status.text = message
            button.text = "Try capture again"
            button.isEnabled = true
        }
    }

    override fun onStop() { if (!isFinishing && !isChangingConfigurations) KioskAdmin.lock(); super.onStop() }
    override fun onUserLeaveHint() { KioskAdmin.lock();super.onUserLeaveHint() }
    override fun onDestroy() { worker.shutdown(); super.onDestroy() }
}
