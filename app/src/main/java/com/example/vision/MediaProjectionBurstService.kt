package com.example.vision

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.util.DisplayMetrics
import android.util.Log
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Optional, user-consented High-Speed Video Burst Mode service using Android's MediaProjection API.
 *
 * Play-Policy & Resource-Efficiency Guarantees:
 * - Started ONLY after explicit user consent via MediaProjectionManager.createScreenCaptureIntent().
 * - Declares foregroundServiceType="mediaProjection" and displays a persistent, transparent
 *   notification while active with a direct Stop action.
 * - Registers the mandatory MediaProjection.Callback BEFORE creating the VirtualDisplay so
 *   system revocation or content resize tears down cleanly.
 * - Captures ONLY into a low-resolution ImageReader (short edge <= 360px) and reads a single
 *   frame strictly on demand during borderline video burst confirmation — NEVER records video,
 *   NEVER writes screenshots to disk, and NEVER uploads anything off-device.
 */
class MediaProjectionBurstService : Service() {

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var captureThread: HandlerThread? = null
    private var captureHandler: Handler? = null

    private var surfaceWidth: Int = 360
    private var surfaceHeight: Int = 640
    private var densityDpi: Int = DisplayMetrics.DENSITY_DEFAULT

    private val readerLock = Any()

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            Log.i(TAG, "MediaProjection stopped by user or system; tearing down burst capture.")
            tearDownProjection()
            stopSelf()
        }

        override fun onCapturedContentResize(width: Int, height: Int) {
            if (width <= 0 || height <= 0) return
            val (scaledW, scaledH) = scaleToLowRes(width, height)
            if (scaledW == surfaceWidth && scaledH == surfaceHeight) return
            synchronized(readerLock) {
                surfaceWidth = scaledW
                surfaceHeight = scaledH
                val oldReader = imageReader
                val newReader = ImageReader.newInstance(
                    scaledW,
                    scaledH,
                    PixelFormat.RGBA_8888,
                    2
                )
                imageReader = newReader
                virtualDisplay?.resize(scaledW, scaledH, densityDpi)
                virtualDisplay?.surface = newReader.surface
                try {
                    oldReader?.close()
                } catch (_: Throwable) {
                }
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            tearDownProjection()
            stopSelf()
            return START_NOT_STICKY
        }

        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
            ?: Activity.RESULT_CANCELED
        val resultData: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent?.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent?.getParcelableExtra(EXTRA_RESULT_DATA)
        }

        if (resultCode != Activity.RESULT_OK || resultData == null) {
            Log.w(TAG, "Missing MediaProjection grant token; stopping.")
            stopSelf()
            return START_NOT_STICKY
        }

        ensureNotificationChannel(this)
        val notification = buildNotification()
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to start foreground MediaProjection service", t)
            stopSelf()
            return START_NOT_STICKY
        }

        val projectionManager =
            getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager
        val projection = try {
            projectionManager?.getMediaProjection(resultCode, resultData)
        } catch (t: Throwable) {
            Log.e(TAG, "getMediaProjection failed", t)
            null
        }

        if (projection == null) {
            stopSelf()
            return START_NOT_STICKY
        }

        startProjectionPipeline(projection)
        return START_NOT_STICKY
    }

    private fun startProjectionPipeline(projection: MediaProjection) {
        tearDownProjection()

        val thread = HandlerThread("SmaranamBurstCapture").apply { start() }
        val handler = Handler(thread.looper)
        captureThread = thread
        captureHandler = handler

        val (rawW, rawH, dpi) = resolveDisplayGeometry()
        val (scaledW, scaledH) = scaleToLowRes(rawW, rawH)
        surfaceWidth = scaledW
        surfaceHeight = scaledH
        densityDpi = dpi

        mediaProjection = projection
        projection.registerCallback(projectionCallback, handler)

        synchronized(readerLock) {
            val reader = ImageReader.newInstance(
                scaledW,
                scaledH,
                PixelFormat.RGBA_8888,
                2
            )
            imageReader = reader
            virtualDisplay = projection.createVirtualDisplay(
                "SmaranamVisualBurst",
                scaledW,
                scaledH,
                dpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.surface,
                null,
                handler
            )
        }

        activeInstance = this
        _isActive.value = true
    }

    private var reusablePaddedBitmap: Bitmap? = null

    /**
     * Pulls the single latest frame from the low-res ImageReader strictly on demand.
     * Caller owns the returned ARGB_8888 Bitmap and MUST recycle it immediately after inference.
     */
    internal fun acquireLatestFrameBitmap(): Bitmap? {
        synchronized(readerLock) {
            val reader = imageReader ?: return null
            var image: Image? = null
            return try {
                image = reader.acquireLatestImage() ?: return null
                val plane = image.planes.firstOrNull() ?: return null
                val buffer = plane.buffer
                val pixelStride = plane.pixelStride
                val rowStride = plane.rowStride
                val width = image.width
                val height = image.height
                if (width <= 0 || height <= 0 || pixelStride <= 0) return null

                val rowPadding = rowStride - pixelStride * width
                val paddedWidth = width + rowPadding / pixelStride
                if (paddedWidth == width) {
                    val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                    out.copyPixelsFromBuffer(buffer)
                    out
                } else {
                    var scratch = reusablePaddedBitmap
                    if (scratch == null || scratch.isRecycled || scratch.width != paddedWidth || scratch.height != height) {
                        runCatching { scratch?.recycle() }
                        scratch = Bitmap.createBitmap(paddedWidth, height, Bitmap.Config.ARGB_8888)
                        reusablePaddedBitmap = scratch
                    }
                    scratch.copyPixelsFromBuffer(buffer)
                    Bitmap.createBitmap(scratch, 0, 0, width, height)
                }
            } catch (t: Throwable) {
                Log.w(TAG, "Frame acquire failed: ${t.message}")
                null
            } finally {
                try {
                    image?.close()
                } catch (_: Throwable) {
                }
            }
        }
    }

    private fun resolveDisplayGeometry(): Triple<Int, Int, Int> {
        val wm = getSystemService(Context.WINDOW_SERVICE) as? WindowManager
        val dpi = resources.displayMetrics.densityDpi.coerceAtLeast(160)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && wm != null) {
            val bounds = wm.maximumWindowMetrics.bounds
            if (bounds.width() > 0 && bounds.height() > 0) {
                return Triple(bounds.width(), bounds.height(), dpi)
            }
        }
        val dm = resources.displayMetrics
        return Triple(dm.widthPixels.coerceAtLeast(360), dm.heightPixels.coerceAtLeast(640), dpi)
    }

    private fun scaleToLowRes(width: Int, height: Int): Pair<Int, Int> {
        val shortEdge = minOf(width, height).coerceAtLeast(1)
        val scale = if (shortEdge > MAX_SHORT_EDGE_PX) {
            MAX_SHORT_EDGE_PX.toFloat() / shortEdge.toFloat()
        } else {
            1f
        }
        // Keep even dimensions for hardware surface compatibility
        val w = max(128, ((width * scale).roundToInt() and 0xFFFE))
        val h = max(128, ((height * scale).roundToInt() and 0xFFFE))
        return w to h
    }

    private fun tearDownProjection() {
        if (activeInstance === this) {
            activeInstance = null
        }
        _isActive.value = false

        synchronized(readerLock) {
            try {
                virtualDisplay?.release()
            } catch (_: Throwable) {
            }
            virtualDisplay = null

            try {
                imageReader?.close()
            } catch (_: Throwable) {
            }
            imageReader = null

            try {
                reusablePaddedBitmap?.takeIf { !it.isRecycled }?.recycle()
            } catch (_: Throwable) {
            }
            reusablePaddedBitmap = null
        }

        try {
            mediaProjection?.unregisterCallback(projectionCallback)
        } catch (_: Throwable) {
        }
        try {
            mediaProjection?.stop()
        } catch (_: Throwable) {
        }
        mediaProjection = null

        try {
            captureThread?.quitSafely()
        } catch (_: Throwable) {
        }
        captureThread = null
        captureHandler = null
    }

    override fun onDestroy() {
        tearDownProjection()
        super.onDestroy()
    }

    private fun buildNotification(): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = Intent(this, MediaProjectionBurstService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPending = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setContentTitle("High-Speed Visual Burst Mode")
            .setContentText("On-device video scene protection active (no video recorded or uploaded)")
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(openPending)
            .addAction(0, "Stop", stopPending)
            .build()
    }

    companion object {
        private const val TAG = "VisualBurstService"
        private const val CHANNEL_ID = "smaranam_visual_burst_channel"
        private const val NOTIFICATION_ID = 4109
        private const val MAX_SHORT_EDGE_PX = 360
        private const val ACTION_STOP = "com.example.vision.ACTION_STOP_BURST"
        private const val EXTRA_RESULT_CODE = "extra_result_code"
        private const val EXTRA_RESULT_DATA = "extra_result_data"

        @Volatile
        private var activeInstance: MediaProjectionBurstService? = null

        private val _isActive = MutableStateFlow(false)
        val isActive: StateFlow<Boolean> = _isActive.asStateFlow()

        fun start(context: Context, resultCode: Int, data: Intent) {
            val intent = Intent(context, MediaProjectionBurstService::class.java).apply {
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_RESULT_DATA, data)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, MediaProjectionBurstService::class.java).apply {
                action = ACTION_STOP
            }
            try {
                context.startService(intent)
            } catch (_: Throwable) {
                activeInstance?.stopSelf()
            }
        }

        fun captureLatestFrameBitmap(): Bitmap? {
            return activeInstance?.acquireLatestFrameBitmap()
        }

        private fun ensureNotificationChannel(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                ?: return
            if (nm.getNotificationChannel(CHANNEL_ID) != null) return
            val channel = NotificationChannel(
                CHANNEL_ID,
                "High-Speed Visual Burst Mode",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Active while optional MediaProjection burst confirmation is enabled."
                setShowBadge(false)
            }
            nm.createNotificationChannel(channel)
        }
    }
}
