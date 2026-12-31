package com.marco.tracker

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.TotalCaptureResult
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.util.Size
import android.view.Surface
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.max

object PhotoCapturer {

    private const val TAG = "PhotoCapturer"
    private const val MAX_EDGE_PX = 640
    private const val JPEG_QUALITY = 50
    private const val DARK_LIT_LUMA = 30
    private const val DARK_LIT_RATIO_THRESHOLD = 0.015f
    private const val LUMA_SAMPLE_STEP = 4
    private const val AE_WARMUP_MS = 600L
    private const val CAPTURE_TIMEOUT_MS = 12_000L

    fun captureLowQuality(context: Context, cameraSide: String): PhotoRow? {
        if (context.checkSelfPermission(Manifest.permission.CAMERA) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            Log.w(TAG, "Sin permiso CAMERA")
            return null
        }
        val normalizedCamera = if (cameraSide == SyncSettingsStore.CAMERA_FRONT) {
            SyncSettingsStore.CAMERA_FRONT
        } else {
            SyncSettingsStore.CAMERA_BACK
        }
        val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val targetFacing = if (normalizedCamera == SyncSettingsStore.CAMERA_FRONT) {
            CameraCharacteristics.LENS_FACING_FRONT
        } else {
            CameraCharacteristics.LENS_FACING_BACK
        }
        val cameraId = findCameraId(cameraManager, targetFacing)
            ?: findCameraId(cameraManager, null)
            ?: run {
                Log.w(TAG, "No se encontro camara disponible")
                return null
            }

        val characteristics = cameraManager.getCameraCharacteristics(cameraId)
        val facing = characteristics.get(CameraCharacteristics.LENS_FACING) ?: targetFacing
        val sensorOrientation = characteristics.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 0
        val jpegSize = pickSmallestGoodSize(characteristics)
        val thread = HandlerThread("photo-capture").apply { start() }
        val handler = Handler(thread.looper)

        val finished = AtomicBoolean(false)
        val latch = CountDownLatch(1)
        val rawBytesRef = AtomicReference<ByteArray?>(null)
        val errorRef = AtomicReference<String?>(null)

        var cameraDevice: CameraDevice? = null
        var captureSession: CameraCaptureSession? = null
        var imageReader: ImageReader? = null
        var previewTexture: SurfaceTexture? = null
        var previewSurface: Surface? = null

        fun finishWithError(message: String) {
            if (finished.compareAndSet(false, true)) {
                errorRef.set(message)
                latch.countDown()
            }
        }

        val timeoutRunnable = Runnable { finishWithError("timeout") }
        handler.postDelayed(timeoutRunnable, CAPTURE_TIMEOUT_MS)

        try {
            imageReader = ImageReader.newInstance(
                jpegSize.width,
                jpegSize.height,
                ImageFormat.JPEG,
                2
            )
            imageReader.setOnImageAvailableListener({ reader ->
                val image = reader.acquireLatestImage() ?: return@setOnImageAvailableListener
                try {
                    val buffer = image.planes[0].buffer
                    val bytes = ByteArray(buffer.remaining())
                    buffer.get(bytes)
                    if (finished.compareAndSet(false, true)) {
                        rawBytesRef.set(bytes)
                        latch.countDown()
                    }
                } catch (t: Throwable) {
                    finishWithError("read_image: ${t.message}")
                } finally {
                    image.close()
                }
            }, handler)

            previewTexture = SurfaceTexture(0).apply {
                setDefaultBufferSize(jpegSize.width, jpegSize.height)
            }
            previewSurface = Surface(previewTexture)
            val readerSurface = imageReader.surface

            cameraManager.openCamera(cameraId, object : CameraDevice.StateCallback() {
                override fun onOpened(device: CameraDevice) {
                    cameraDevice = device
                    if (finished.get()) {
                        device.close()
                        return
                    }
                    try {
                        @Suppress("DEPRECATION")
                        device.createCaptureSession(
                            listOf(previewSurface!!, readerSurface),
                            object : CameraCaptureSession.StateCallback() {
                                override fun onConfigured(session: CameraCaptureSession) {
                                    captureSession = session
                                    if (finished.get()) return
                                    try {
                                        val previewRequest =
                                            device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                                                addTarget(previewSurface!!)
                                                set(
                                                    CaptureRequest.CONTROL_AF_MODE,
                                                    CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE
                                                )
                                                set(
                                                    CaptureRequest.CONTROL_AE_MODE,
                                                    CaptureRequest.CONTROL_AE_MODE_ON
                                                )
                                            }.build()
                                        session.setRepeatingRequest(previewRequest, null, handler)
                                        handler.postDelayed({
                                            if (finished.get()) return@postDelayed
                                            try {
                                                val still = device.createCaptureRequest(
                                                    CameraDevice.TEMPLATE_STILL_CAPTURE
                                                ).apply {
                                                    addTarget(readerSurface)
                                                    set(
                                                        CaptureRequest.CONTROL_AF_MODE,
                                                        CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE
                                                    )
                                                    set(
                                                        CaptureRequest.CONTROL_AE_MODE,
                                                        CaptureRequest.CONTROL_AE_MODE_ON
                                                    )
                                                    set(
                                                        CaptureRequest.JPEG_QUALITY,
                                                        JPEG_QUALITY.toByte()
                                                    )
                                                    set(
                                                        CaptureRequest.JPEG_ORIENTATION,
                                                        sensorOrientation
                                                    )
                                                }.build()
                                                session.stopRepeating()
                                                session.capture(
                                                    still,
                                                    object : CameraCaptureSession.CaptureCallback() {
                                                        override fun onCaptureCompleted(
                                                            session: CameraCaptureSession,
                                                            request: CaptureRequest,
                                                            result: TotalCaptureResult
                                                        ) {
                                                            // Frame arrives via ImageReader callback
                                                        }
                                                    },
                                                    handler
                                                )
                                            } catch (t: Throwable) {
                                                finishWithError("still_capture: ${t.message}")
                                            }
                                        }, AE_WARMUP_MS)
                                    } catch (t: Throwable) {
                                        finishWithError("preview_start: ${t.message}")
                                    }
                                }

                                override fun onConfigureFailed(session: CameraCaptureSession) {
                                    finishWithError("session_configure_failed")
                                }
                            },
                            handler
                        )
                    } catch (t: Throwable) {
                        finishWithError("create_session: ${t.message}")
                    }
                }

                override fun onDisconnected(device: CameraDevice) {
                    device.close()
                    finishWithError("camera_disconnected")
                }

                override fun onError(device: CameraDevice, error: Int) {
                    device.close()
                    finishWithError("camera_error_$error")
                }
            }, handler)

            latch.await(CAPTURE_TIMEOUT_MS + 2_000L, TimeUnit.MILLISECONDS)
        } catch (t: Throwable) {
            finishWithError("open_camera: ${t.javaClass.simpleName}: ${t.message}")
        } finally {
            handler.removeCallbacks(timeoutRunnable)
            try {
                captureSession?.close()
            } catch (_: Throwable) {
            }
            try {
                cameraDevice?.close()
            } catch (_: Throwable) {
            }
            try {
                imageReader?.close()
            } catch (_: Throwable) {
            }
            try {
                previewSurface?.release()
            } catch (_: Throwable) {
            }
            try {
                previewTexture?.release()
            } catch (_: Throwable) {
            }
            thread.quitSafely()
        }

        val rawBytes = rawBytesRef.get()
        if (rawBytes == null || rawBytes.isEmpty()) {
            Log.w(TAG, "Captura fallida: ${errorRef.get() ?: "sin bytes"}")
            return null
        }

        val compressed = downscaleLowQuality(rawBytes, facing, sensorOrientation) ?: return null
        val ts = System.currentTimeMillis()
        val dir = File(context.filesDir, "photos").apply { mkdirs() }
        val file = File(dir, "$ts.jpg")
        file.writeBytes(compressed.bytes)
        val storedCamera = if (facing == CameraCharacteristics.LENS_FACING_FRONT) {
            SyncSettingsStore.CAMERA_FRONT
        } else {
            SyncSettingsStore.CAMERA_BACK
        }
        val id = DbHelper.get(context).insertPhoto(
            ts = ts,
            camera = storedCamera,
            filePath = file.absolutePath,
            width = compressed.width,
            height = compressed.height,
            sizeBytes = compressed.bytes.size,
            isDark = compressed.isDark,
            luma = compressed.luma
        )
        if (id <= 0L) {
            file.delete()
            return null
        }
        Log.i(
            TAG,
            "Foto guardada id=$id cam=$storedCamera ${compressed.width}x${compressed.height} ${compressed.bytes.size / 1024}KB luma=${"%.1f".format(compressed.luma)} lit=${"%.1f".format(compressed.litRatio * 100)}% dark=${compressed.isDark}"
        )
        return PhotoRow(
            id = id,
            ts = ts,
            camera = storedCamera,
            filePath = file.absolutePath,
            width = compressed.width,
            height = compressed.height,
            sizeBytes = compressed.bytes.size,
            isDark = compressed.isDark,
            luma = compressed.luma
        )
    }

    private data class CompressedPhoto(
        val bytes: ByteArray,
        val width: Int,
        val height: Int,
        val isDark: Boolean,
        val luma: Float,
        val litRatio: Float
    )

    private data class LumaStats(
        val mean: Float,
        val litRatio: Float
    )

    private fun downscaleLowQuality(
        rawBytes: ByteArray,
        facing: Int,
        sensorOrientation: Int
    ): CompressedPhoto? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, bounds)
        val longest = max(bounds.outWidth, bounds.outHeight)
        var sample = 1
        while (longest / (sample * 2) >= MAX_EDGE_PX) {
            sample *= 2
        }
        val decoded = BitmapFactory.decodeByteArray(
            rawBytes,
            0,
            rawBytes.size,
            BitmapFactory.Options().apply { inSampleSize = sample }
        ) ?: return null
        val scale = if (max(decoded.width, decoded.height) > MAX_EDGE_PX) {
            MAX_EDGE_PX.toFloat() / max(decoded.width, decoded.height).toFloat()
        } else {
            1f
        }
        val scaled = if (scale < 1f) {
            Bitmap.createScaledBitmap(
                decoded,
                (decoded.width * scale).toInt().coerceAtLeast(1),
                (decoded.height * scale).toInt().coerceAtLeast(1),
                true
            ).also {
                if (it !== decoded) decoded.recycle()
            }
        } else {
            decoded
        }
        val finalBitmap = if (facing == CameraCharacteristics.LENS_FACING_FRONT && sensorOrientation != 0) {
            val matrix = Matrix().apply { postScale(-1f, 1f) }
            Bitmap.createBitmap(scaled, 0, 0, scaled.width, scaled.height, matrix, true).also {
                if (it !== scaled) scaled.recycle()
            }
        } else {
            scaled
        }
        val stats = luminanceStats(finalBitmap)
        val isDark = stats.litRatio < DARK_LIT_RATIO_THRESHOLD
        val out = ByteArrayOutputStream()
        finalBitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
        val width = finalBitmap.width
        val height = finalBitmap.height
        finalBitmap.recycle()
        return CompressedPhoto(
            out.toByteArray(),
            width,
            height,
            isDark,
            stats.mean,
            stats.litRatio
        )
    }

    private fun luminanceStats(bitmap: Bitmap): LumaStats {
        val w = bitmap.width
        val h = bitmap.height
        if (w <= 0 || h <= 0) return LumaStats(0f, 0f)
        var sum = 0.0
        var lit = 0
        var count = 0
        var y = 0
        while (y < h) {
            var x = 0
            while (x < w) {
                val px = bitmap.getPixel(x, y)
                val r = (px shr 16) and 0xFF
                val g = (px shr 8) and 0xFF
                val b = px and 0xFF
                val luma = 0.299 * r + 0.587 * g + 0.114 * b
                sum += luma
                if (luma >= DARK_LIT_LUMA) lit++
                count++
                x += LUMA_SAMPLE_STEP
            }
            y += LUMA_SAMPLE_STEP
        }
        if (count <= 0) return LumaStats(0f, 0f)
        return LumaStats((sum / count).toFloat(), lit.toFloat() / count)
    }

    private fun findCameraId(manager: CameraManager, desiredFacing: Int?): String? {
        return try {
            manager.cameraIdList.firstOrNull { id ->
                val chars = manager.getCameraCharacteristics(id)
                val facing = chars.get(CameraCharacteristics.LENS_FACING)
                desiredFacing == null || facing == desiredFacing
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Error listando camaras: ${t.message}")
            null
        }
    }

    private fun pickSmallestGoodSize(characteristics: CameraCharacteristics): Size {
        val map = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        val sizes = map?.getOutputSizes(ImageFormat.JPEG)?.toList().orEmpty()
        if (sizes.isEmpty()) return Size(640, 480)
        return sizes
            .filter { max(it.width, it.height) >= 480 }
            .minByOrNull { it.width.toLong() * it.height.toLong() }
            ?: sizes.minByOrNull { it.width.toLong() * it.height.toLong() }
            ?: Size(640, 480)
    }
}
