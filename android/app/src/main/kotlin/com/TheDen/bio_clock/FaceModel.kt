package com.TheDen.bio_clock

import android.content.Context
import org.opencv.android.OpenCVLoader
import org.opencv.core.*
import org.opencv.imgcodecs.Imgcodecs
import org.opencv.imgproc.Imgproc
import org.opencv.objdetect.FaceDetectorYN
import org.opencv.objdetect.FaceRecognizerSF
import java.io.File
import kotlin.math.sqrt

internal object FaceModel {
    @Volatile var timings: Map<String, Double> = emptyMap()
        private set
    private lateinit var detector: FaceDetectorYN
    private lateinit var recogniser: FaceRecognizerSF

    private fun model(context: Context, name: String): String {
        val target = File(context.noBackupFilesDir, name)
        if (!target.exists()) {
            val tmp = File.createTempFile("model", ".tmp", context.noBackupFilesDir)
            try {
                context.assets.open(name).use { input -> tmp.outputStream().use { input.copyTo(it) } }
                check(tmp.renameTo(target)) { "Could not prepare the face model." }
            } finally { tmp.delete() }
        }
        return target.path
    }

    @Synchronized fun extract(context: Context, file: File): FloatArray {
        var stage = "model"
        try {
            if (!::recogniser.isInitialized) {
                check(OpenCVLoader.initLocal()) { "Could not start OpenCV." }
                detector = FaceDetectorYN.create(model(context, "face_detection_yunet_2023mar.onnx"), "", Size(320.0,320.0))
                recogniser = FaceRecognizerSF.create(model(context, "face_recognition_sface_2021dec.onnx"), "")
            }
            stage = "image"
            // imread honours JPEG EXIF orientation. Keep detection and alignment in the same coordinates.
            val image = Imgcodecs.imread(file.path, Imgcodecs.IMREAD_COLOR)
            val small = Mat()
            val faces = Mat()
            val aligned = Mat()
            val feature = Mat()
            try {
                require(!image.empty()) { "Camera image could not be read." }
                val scale = minOf(1.0, 800.0 / maxOf(image.width(), image.height()))
                Imgproc.resize(image, small, Size(), scale, scale, Imgproc.INTER_AREA)
                stage = "detection"
                val start = System.nanoTime()
                detector.setInputSize(small.size())
                detector.detect(small, faces)
                PilotDiagnostics.event(context, stage, "faces=${faces.rows()} image=${small.cols()}x${small.rows()}")
                require(faces.rows() == 1) {
                    if (faces.empty()) "No face detected. Centre your face in the oval. If a bright window is behind you, turn the kiosk so the light falls on your face." else "Only one face should be visible."
                }
                PilotDiagnostics.event(context, stage, "face_width=${faces.get(0, 2)[0]}")
                require(faces.get(0, 2)[0] >= 80) { "Move closer to the camera." }
                stage = "features"
                val detected = System.nanoTime()
                recogniser.alignCrop(small, faces, aligned)
                recogniser.feature(aligned, feature)
                val values = FloatArray(feature.total().toInt())
                feature.get(0, 0, values)
                val norm = sqrt(values.sumOf { it.toDouble() * it })
                require(values.size == 128 && norm.isFinite() && norm > 0) { "Could not read face features." }
                PilotDiagnostics.event(context, stage, "extracted dimensions=${values.size}")
                timings = mapOf("detectMs" to (detected-start)/1e6, "featureMs" to (System.nanoTime()-detected)/1e6)
                return FloatArray(values.size) { (values[it] / norm).toFloat() }
            } finally { listOf(image, small, faces, aligned, feature).forEach { it.release() } }
        } catch (e: Exception) {
            PilotDiagnostics.event(context, stage, "failed type=${e.javaClass.simpleName}")
            throw e
        }
    }
}
