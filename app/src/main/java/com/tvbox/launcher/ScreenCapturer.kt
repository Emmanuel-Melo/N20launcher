package com.tvbox.launcher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import android.view.Display
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Captura o Display.DEFAULT_DISPLAY via MediaProjection + VirtualDisplay (AUTO_MIRROR)
 * e entrega frames JPEG comprimidos. Com o launcher em paisagem / Modo TV, a captura
 * sai em 16:9 (ex.: 1920x1080 reduzido para 1280x720).
 */
class ScreenCapturer(
    context: Context,
    private val projection: MediaProjection,
    private val hasClients: () -> Boolean,
    private val onFrame: (ByteArray) -> Unit
) {

    companion object {
        private const val TAG = "ScreenCapturer"
        private const val IDLE_INTERVAL_MS = 2000L
    }

    private val appContext = context.applicationContext

    @Volatile var jpegQuality: Int = 60
    @Volatile var maxFps: Int = 15
    @Volatile var maxLongSide: Int = 1280

    @Volatile var lastJpeg: ByteArray? = null
        private set
    @Volatile var captureWidth: Int = 0
        private set
    @Volatile var captureHeight: Int = 0
        private set

    private val thread = HandlerThread("TvBoxCapture").also { it.start() }
    private val handler = Handler(thread.looper)
    private val encoder: ExecutorService = Executors.newSingleThreadExecutor()
    private val encoding = AtomicBoolean(false)
    private val displayManager = appContext.getSystemService(DisplayManager::class.java)

    private var imageReader: ImageReader? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var bitmap: Bitmap? = null
    private var fallbackBuffer: ByteBuffer? = null
    private var lastFrameAt = 0L
    private var retryScheduled = false
    private val jpegStream = ByteArrayOutputStream(256 * 1024)

    @Volatile private var released = false

    private data class Target(val w: Int, val h: Int, val dpi: Int)

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) {}
        override fun onDisplayRemoved(displayId: Int) {}
        override fun onDisplayChanged(displayId: Int) {
            if (displayId == Display.DEFAULT_DISPLAY) reconfigure()
        }
    }

    fun start() {
        handler.post { createVirtualDisplay() }
        displayManager.registerDisplayListener(displayListener, handler)
    }

    /** Reaplica tamanho (após mudar maxLongSide ou rotação). */
    fun requestReconfigure() {
        handler.post { reconfigure() }
    }

    fun release() {
        if (released) return
        released = true
        try {
            displayManager.unregisterDisplayListener(displayListener)
        } catch (_: Exception) {
        }
        handler.post {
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
            bitmap = null
            thread.quitSafely()
        }
        encoder.shutdown()
    }

    private fun computeTarget(): Target {
        val real = ScreenInfo.real(appContext)
        val longSide = max(real.width, real.height).coerceAtLeast(1)
        val scale = min(1f, maxLongSide.toFloat() / longSide)
        val w = ((real.width * scale).roundToInt() / 2 * 2).coerceAtLeast(2)
        val h = ((real.height * scale).roundToInt() / 2 * 2).coerceAtLeast(2)
        val dpi = (real.densityDpi * scale).roundToInt().coerceAtLeast(72)
        return Target(w, h, dpi)
    }

    private fun createReader(t: Target): ImageReader {
        val reader = ImageReader.newInstance(t.w, t.h, PixelFormat.RGBA_8888, 3)
        reader.setOnImageAvailableListener({ r -> onImageAvailable(r) }, handler)
        imageReader = reader
        captureWidth = t.w
        captureHeight = t.h
        return reader
    }

    private fun createVirtualDisplay() {
        if (released) return
        val t = computeTarget()
        val reader = createReader(t)
        virtualDisplay = projection.createVirtualDisplay(
            "TvBoxMirror",
            t.w, t.h, t.dpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader.surface,
            null,
            handler
        )
        Log.i(TAG, "VirtualDisplay ${t.w}x${t.h} @${t.dpi}dpi")
    }

    private fun reconfigure() {
        if (released) return
        val vd = virtualDisplay ?: return
        val t = computeTarget()
        if (t.w == captureWidth && t.h == captureHeight) return
        val old = imageReader
        val reader = createReader(t)
        vd.resize(t.w, t.h, t.dpi)
        vd.surface = reader.surface
        old?.setOnImageAvailableListener(null, null)
        try {
            old?.close()
        } catch (_: Exception) {
        }
        Log.i(TAG, "VirtualDisplay redimensionado para ${t.w}x${t.h}")
    }

    private fun scheduleRetry(delayMs: Long) {
        if (retryScheduled || released) return
        retryScheduled = true
        handler.postDelayed({
            retryScheduled = false
            imageReader?.let { onImageAvailable(it) }
        }, delayMs.coerceAtLeast(10L))
    }

    private fun onImageAvailable(reader: ImageReader) {
        if (released) return
        val now = SystemClock.elapsedRealtime()
        val minInterval = if (hasClients()) 1000L / maxFps.coerceIn(1, 60) else IDLE_INTERVAL_MS
        val elapsed = now - lastFrameAt
        if (encoding.get() || elapsed < minInterval) {
            // Não consome o frame: tenta de novo depois para nunca perder a última imagem.
            scheduleRetry(if (encoding.get()) 15L else minInterval - elapsed)
            return
        }

        val image = try {
            reader.acquireLatestImage()
        } catch (_: IllegalStateException) {
            null
        } ?: return

        try {
            lastFrameAt = now
            val plane = image.planes[0]
            val pixelStride = plane.pixelStride
            val rowStride = plane.rowStride
            val width = image.width
            val height = image.height
            val bmpWidth = rowStride / pixelStride

            var bmp = bitmap
            if (bmp == null || bmp.width != bmpWidth || bmp.height != height) {
                bmp = Bitmap.createBitmap(bmpWidth, height, Bitmap.Config.ARGB_8888)
                bitmap = bmp
            }

            val src = plane.buffer
            src.rewind()
            val needed = bmp.byteCount
            if (src.remaining() >= needed) {
                bmp.copyPixelsFromBuffer(src)
            } else {
                // Alguns aparelhos não preenchem o padding da última linha.
                var fb = fallbackBuffer
                if (fb == null || fb.capacity() < needed) {
                    fb = ByteBuffer.allocateDirect(needed)
                    fallbackBuffer = fb
                }
                fb!!.clear()
                fb.put(src)
                fb.rewind()
                bmp.copyPixelsFromBuffer(fb)
            }

            val frame = bmp
            val quality = jpegQuality
            encoding.set(true)
            try {
                encoder.execute { encode(frame, width, height, quality) }
            } catch (_: RejectedExecutionException) {
                encoding.set(false)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Falha ao ler frame", t)
        } finally {
            image.close()
        }
    }

    private fun encode(bmp: Bitmap, width: Int, height: Int, quality: Int) {
        try {
            val source = if (bmp.width != width || bmp.height != height) {
                Bitmap.createBitmap(bmp, 0, 0, width, height)
            } else {
                bmp
            }
            jpegStream.reset()
            source.compress(Bitmap.CompressFormat.JPEG, quality.coerceIn(10, 95), jpegStream)
            if (source !== bmp) source.recycle()
            val bytes = jpegStream.toByteArray()
            lastJpeg = bytes
            if (hasClients()) onFrame(bytes)
        } catch (t: Throwable) {
            Log.w(TAG, "Falha ao codificar JPEG", t)
        } finally {
            encoding.set(false)
        }
    }
}
