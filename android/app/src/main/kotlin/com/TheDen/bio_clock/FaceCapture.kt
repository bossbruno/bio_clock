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
        status = TextView(this).apply {
            text = intent.getStringExtra("prompt")
            accessibilityLiveRegion = android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE
            setPadding(24, 24, 24, 24)
        }
        button = Button(this).apply {
            text = "Capture face"
            isEnabled = false
            setOnClickListener { capture() }
        }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
            addView(status)
            addView(FrameLayout(this@FaceCapture).apply {
                addView(preview, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
                addView(scanOverlay, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            }, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            addView(button)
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
                provider.bindToLifecycle(this, CameraSelector.DEFAULT_FRONT_CAMERA, feed, shot)
                PilotDiagnostics.event(this, "camera", "bound lens=front")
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
            status.text = message
            button.text = "Capture face"
            button.isEnabled = true
        }
    }

    override fun onDestroy() { worker.shutdown(); super.onDestroy() }
}
