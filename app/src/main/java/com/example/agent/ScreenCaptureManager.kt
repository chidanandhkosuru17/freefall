package com.example.agent

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.util.DisplayMetrics
import android.util.Log
import android.view.WindowManager
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

data class FrameCaptureEvaluation(
    val excludedByPrivacy: Boolean,
    val changedSinceLast: Boolean,
    val frameTimestampMs: Long
)

class ScreenCaptureManager(private val context: Context) {

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var captureWidth = 720
    private var captureHeight = 1280
    private var lastFrameSignature: Long? = null
    private var lastFrameTimestampMs: Long = 0L

    private val _isReady = MutableStateFlow(false)
    val isReady: StateFlow<Boolean> = _isReady.asStateFlow()

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            Log.i(TAG, "MediaProjection stopped")
            stopCapture()
        }
    }

    fun startWithToken(resultCode: Int, data: Intent): Boolean {
        stopCapture()
        return try {
            val mgr = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val projection = mgr.getMediaProjection(resultCode, data) ?: return false
            mediaProjection = projection

            val (screenW, screenH, densityDpi) = readDisplayMetrics()
            val scale = (MAX_CAPTURE_WIDTH.toFloat() / screenW.toFloat()).coerceAtMost(1f)
            captureWidth = (screenW * scale).toInt().coerceAtLeast(360)
            captureHeight = (screenH * scale).toInt().coerceAtLeast(640)

            projection.registerCallback(projectionCallback, Handler(Looper.getMainLooper()))
            val reader = ImageReader.newInstance(captureWidth, captureHeight, PixelFormat.RGBA_8888, 2)
            imageReader = reader
            virtualDisplay = projection.createVirtualDisplay(
                "FreefallScreenObserver",
                captureWidth,
                captureHeight,
                densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.surface,
                null,
                null
            )
            _isReady.value = true
            true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to initialize MediaProjection", e)
            stopCapture()
            false
        }
    }

    suspend fun captureBitmap(): Bitmap? = withContext(Dispatchers.IO) {
        val reader = imageReader ?: return@withContext null
        val image = reader.acquireLatestImage() ?: return@withContext null
        try {
            val plane = image.planes[0]
            val buffer = plane.buffer
            val pixelStride = plane.pixelStride
            val rowStride = plane.rowStride
            val rowPadding = rowStride - pixelStride * captureWidth
            val rawWidth = captureWidth + rowPadding / pixelStride
            val fullBitmap = Bitmap.createBitmap(rawWidth, captureHeight, Bitmap.Config.ARGB_8888)
            fullBitmap.copyPixelsFromBuffer(buffer)
            if (rawWidth == captureWidth) {
                fullBitmap
            } else {
                val cropped = Bitmap.createBitmap(fullBitmap, 0, 0, captureWidth, captureHeight)
                fullBitmap.recycle()
                cropped
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error capturing screen frame", e)
            null
        } finally {
            image.close()
        }
    }

    fun encodeThumbnailBase64(bitmap: Bitmap, maxWidth: Int = 360, quality: Int = 65): String {
        val ratio = (maxWidth.toFloat() / bitmap.width.toFloat()).coerceAtMost(1f)
        val scaled = if (ratio < 1f) {
            Bitmap.createScaledBitmap(
                bitmap,
                (bitmap.width * ratio).toInt().coerceAtLeast(1),
                (bitmap.height * ratio).toInt().coerceAtLeast(1),
                true
            )
        } else {
            bitmap
        }
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, quality, out)
        if (scaled !== bitmap) scaled.recycle()
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    fun evaluateFramePrivacyAndDiff(
        bitmap: Bitmap?,
        foregroundPackage: String,
        excludedPackages: Set<String>
    ): FrameCaptureEvaluation {
        val now = System.currentTimeMillis()
        if (foregroundPackage.isNotBlank() && foregroundPackage in excludedPackages) {
            return FrameCaptureEvaluation(
                excludedByPrivacy = true,
                changedSinceLast = false,
                frameTimestampMs = now
            )
        }
        if (bitmap == null) {
            return FrameCaptureEvaluation(
                excludedByPrivacy = false,
                changedSinceLast = false,
                frameTimestampMs = now
            )
        }
        val sig = computePerceptualSignature(bitmap)
        val prev = lastFrameSignature
        val elapsedSinceLast = now - lastFrameTimestampMs
        val changed = prev == null || hasSignatureChanged(prev, sig) || elapsedSinceLast > 8_000L
        if (changed) {
            lastFrameSignature = sig
            lastFrameTimestampMs = now
        }
        return FrameCaptureEvaluation(
            excludedByPrivacy = false,
            changedSinceLast = changed,
            frameTimestampMs = now
        )
    }

    fun stopCapture() {
        _isReady.value = false
        lastFrameSignature = null
        lastFrameTimestampMs = 0L
        try {
            virtualDisplay?.release()
        } catch (_: Exception) {
        }
        virtualDisplay = null
        try {
            imageReader?.close()
        } catch (_: Exception) {
        }
        imageReader = null
        try {
            mediaProjection?.unregisterCallback(projectionCallback)
            mediaProjection?.stop()
        } catch (_: Exception) {
        }
        mediaProjection = null
    }

    private fun readDisplayMetrics(): Triple<Int, Int, Int> {
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = wm.currentWindowMetrics.bounds
            val dpi = context.resources.configuration.densityDpi
            Triple(bounds.width().coerceAtLeast(720), bounds.height().coerceAtLeast(1280), dpi)
        } else {
            val dm = DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealMetrics(dm)
            Triple(dm.widthPixels.coerceAtLeast(720), dm.heightPixels.coerceAtLeast(1280), dm.densityDpi)
        }
    }

    companion object {
        private const val TAG = "ScreenCaptureManager"
        private const val MAX_CAPTURE_WIDTH = 720

        fun computePerceptualSignature(bitmap: Bitmap): Long {
            val thumb = Bitmap.createScaledBitmap(bitmap, 8, 8, true)
            var sum = 0L
            val lumas = LongArray(64)
            var idx = 0
            for (y in 0 until 8) {
                for (x in 0 until 8) {
                    val px = thumb.getPixel(x, y)
                    val r = (px shr 16) and 0xFF
                    val g = (px shr 8) and 0xFF
                    val b = px and 0xFF
                    val luma = (r * 30L + g * 59L + b * 11L) / 100L
                    lumas[idx++] = luma
                    sum += luma
                }
            }
            if (thumb !== bitmap) thumb.recycle()
            val avg = sum / 64L
            var hash = 0L
            for (i in 0 until 64) {
                if (lumas[i] >= avg) {
                    hash = hash or (1L shl i)
                }
            }
            return hash
        }

        fun hasSignatureChanged(previous: Long, current: Long, minDiffBits: Int = 3): Boolean {
            return java.lang.Long.bitCount(previous xor current) >= minDiffBits
        }
    }
}
