package com.onyxdrive.carhub.mirror

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.DisplayMetrics
import android.util.Log
import android.view.Display
import android.view.Surface
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.onyxdrive.carhub.CarHubActivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Live telemetry/state of [ScreenMirrorForegroundService].
 */
data class MirrorServiceState(
    val isRunning: Boolean = false,
    val isProjectionActive: Boolean = false,
    val hasSurfaceAttached: Boolean = false,
    val sourceWidth: Int = TouchCoordinateMapper.DEFAULT_CAPTURE_WIDTH,
    val sourceHeight: Int = TouchCoordinateMapper.DEFAULT_CAPTURE_HEIGHT,
    val captureWidth: Int = TouchCoordinateMapper.DEFAULT_CAPTURE_WIDTH,
    val captureHeight: Int = TouchCoordinateMapper.DEFAULT_CAPTURE_HEIGHT,
    val densityDpi: Int = DisplayMetrics.DENSITY_DEFAULT,
    val lastError: String? = null,
)

/**
 * Zero-copy hardware-accelerated `MediaProjection` foreground service (`mediaProjection`).
 *
 * Binds `MediaProjection` + `VirtualDisplay` (`VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR`) directly to
 * the hardware [Surface] owned by `MirrorScreen`'s `SurfaceView` — ZERO `ImageReader`, ZERO
 * `Bitmap`, and ZERO CPU pixel copies so mirroring stays locked at 60 fps.
 *
 * Follows Android 14+ single-`VirtualDisplay` rules and `refs/Vela`'s `CarLiveMap` surface
 * handoff pattern: the single [VirtualDisplay] is created once per [MediaProjection] and
 * updated across surface recreations/rotations via [VirtualDisplay.resize] +
 * [VirtualDisplay.setSurface].
 */
class ScreenMirrorForegroundService : Service() {

    private val mainHandler = Handler(Looper.getMainLooper())

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var attachedSurface: Surface? = null
    private var displayListenerRegistered: Boolean = false

    private var sourceWidth: Int = TouchCoordinateMapper.DEFAULT_CAPTURE_WIDTH
    private var sourceHeight: Int = TouchCoordinateMapper.DEFAULT_CAPTURE_HEIGHT
    private var containerMaxWidth: Int = TouchCoordinateMapper.DEFAULT_CAPTURE_WIDTH
    private var containerMaxHeight: Int = TouchCoordinateMapper.DEFAULT_CAPTURE_HEIGHT
    private var captureWidth: Int = TouchCoordinateMapper.DEFAULT_CAPTURE_WIDTH
    private var captureHeight: Int = TouchCoordinateMapper.DEFAULT_CAPTURE_HEIGHT
    private var captureDpi: Int = DisplayMetrics.DENSITY_HIGH

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            Log.i(TAG, "MediaProjection stopped by system or user")
            releaseProjection(stoppedBySystem = true)
            stopSelf()
        }

        override fun onCapturedContentResize(width: Int, height: Int) {
            if (width <= 0 || height <= 0) return
            Log.d(TAG, "Captured content resized to ${width}x$height")
            sourceWidth = width
            sourceHeight = height
            applyResizeAndSurface()
        }
    }

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = Unit
        override fun onDisplayRemoved(displayId: Int) = Unit

        override fun onDisplayChanged(displayId: Int) {
            if (displayId != Display.DEFAULT_DISPLAY) return
            val (w, h, dpi) = readDefaultDisplayMetrics()
            if (w != sourceWidth || h != sourceHeight || dpi != captureDpi) {
                sourceWidth = w
                sourceHeight = h
                captureDpi = dpi
                applyResizeAndSurface()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        activeInstance = this
        val (w, h, dpi) = readDefaultDisplayMetrics()
        sourceWidth = w
        sourceHeight = h
        captureDpi = dpi
        recomputeCaptureDimensions()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP_MIRROR) {
            releaseProjection(stoppedBySystem = false)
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
            Log.w(TAG, "Missing MediaProjection grant (resultCode=$resultCode)")
            _stateFlow.update {
                it.copy(
                    isRunning = false,
                    isProjectionActive = false,
                    lastError = "Permissão de captura de tela não concedida.",
                )
            }
            stopSelf()
            return START_NOT_STICKY
        }

        // Android 14+ requires startForeground(FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        // BEFORE calling MediaProjectionManager.getMediaProjection().
        startForegroundMediaProjection(buildNotification())

        if (mediaProjection == null) {
            startProjection(resultCode, resultData)
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        releaseProjection(stoppedBySystem = false)
        if (activeInstance === this) {
            activeInstance = null
        }
        super.onDestroy()
    }

    private fun startProjection(resultCode: Int, resultData: Intent) {
        val projectionManager = getSystemService(MediaProjectionManager::class.java)
        val projection = runCatching {
            projectionManager?.getMediaProjection(resultCode, resultData)
        }.onFailure { err ->
            Log.e(TAG, "getMediaProjection failed", err)
            _stateFlow.update {
                it.copy(
                    isRunning = false,
                    isProjectionActive = false,
                    lastError = "Falha ao iniciar captura: ${err.localizedMessage ?: err.javaClass.simpleName}",
                )
            }
        }.getOrNull()

        if (projection == null) {
            stopSelf()
            return
        }

        mediaProjection = projection
        // Mandatory before createVirtualDisplay() on API 34+
        projection.registerCallback(projectionCallback, mainHandler)

        val (w, h, dpi) = readDefaultDisplayMetrics()
        sourceWidth = w
        sourceHeight = h
        captureDpi = dpi
        recomputeCaptureDimensions()

        registerDisplayListener()

        _stateFlow.update {
            it.copy(
                isRunning = true,
                isProjectionActive = true,
                sourceWidth = sourceWidth,
                sourceHeight = sourceHeight,
                captureWidth = captureWidth,
                captureHeight = captureHeight,
                densityDpi = captureDpi,
                lastError = null,
            )
        }

        // If MirrorScreen already handed us a hardware Surface before consent returned, bind it now.
        val surfaceToBind = pendingSurface ?: attachedSurface
        if (surfaceToBind != null && surfaceToBind.isValid) {
            bindHardwareSurfaceInternal(
                surface = surfaceToBind,
                maxWidth = pendingMaxWidth,
                maxHeight = pendingMaxHeight,
                densityDpi = pendingDensityDpi,
            )
        }
    }

    internal fun bindHardwareSurfaceInternal(
        surface: Surface,
        maxWidth: Int,
        maxHeight: Int,
        densityDpi: Int,
    ) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { bindHardwareSurfaceInternal(surface, maxWidth, maxHeight, densityDpi) }
            return
        }
        if (!surface.isValid) return

        attachedSurface = surface
        if (maxWidth > 0 && maxHeight > 0) {
            containerMaxWidth = maxWidth.coerceIn(320, MAX_CAPTURE_WIDTH)
            containerMaxHeight = maxHeight.coerceIn(240, MAX_CAPTURE_HEIGHT)
        }
        if (densityDpi > 0) {
            captureDpi = densityDpi
        }

        request60FpsOnSurface(surface)
        recomputeCaptureDimensions()

        val projection = mediaProjection ?: run {
            publishState()
            return
        }

        val existingVd = virtualDisplay
        if (existingVd == null) {
            createSingleVirtualDisplay(projection, surface)
        } else {
            // Vela / Android 14+ zero-copy pattern: resize + setSurface without recreating VirtualDisplay.
            runCatching {
                existingVd.resize(captureWidth, captureHeight, captureDpi)
                existingVd.surface = surface
            }.onFailure { err ->
                Log.e(TAG, "Failed to update VirtualDisplay surface/size", err)
                _stateFlow.update { it.copy(lastError = "Erro ao atualizar superfície de espelhamento.") }
            }
        }
        publishState()
    }

    internal fun detachHardwareSurfaceInternal(surface: Surface?) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { detachHardwareSurfaceInternal(surface) }
            return
        }
        if (surface != null && attachedSurface !== surface) return
        attachedSurface = null
        runCatching { virtualDisplay?.surface = null }
        publishState()
    }

    private fun createSingleVirtualDisplay(projection: MediaProjection, surface: Surface) {
        runCatching {
            virtualDisplay = projection.createVirtualDisplay(
                VIRTUAL_DISPLAY_NAME,
                captureWidth,
                captureHeight,
                captureDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                surface,
                null,
                mainHandler,
            )
            Log.i(
                TAG,
                "VirtualDisplay created (${captureWidth}x$captureHeight @ ${captureDpi}dpi, " +
                    "source=${sourceWidth}x$sourceHeight, 60fps direct Surface)"
            )
        }.onFailure { err ->
            Log.e(TAG, "createVirtualDisplay failed", err)
            _stateFlow.update {
                it.copy(lastError = "Falha ao criar VirtualDisplay: ${err.localizedMessage ?: "erro interno"}")
            }
            releaseProjection(stoppedBySystem = false)
            stopSelf()
        }
    }

    private fun applyResizeAndSurface() {
        recomputeCaptureDimensions()
        val vd = virtualDisplay
        val surface = attachedSurface
        if (vd != null) {
            runCatching {
                vd.resize(captureWidth, captureHeight, captureDpi)
                if (surface != null && surface.isValid) {
                    request60FpsOnSurface(surface)
                    vd.surface = surface
                }
            }.onFailure { err ->
                Log.w(TAG, "VirtualDisplay resize failed", err)
            }
        }
        publishState()
    }

    private fun recomputeCaptureDimensions() {
        val (capW, capH) = TouchCoordinateMapper.computeCaptureSize(
            sourceWidth = sourceWidth,
            sourceHeight = sourceHeight,
            maxWidth = containerMaxWidth.coerceAtLeast(TouchCoordinateMapper.DEFAULT_CAPTURE_WIDTH),
            maxHeight = containerMaxHeight.coerceAtLeast(TouchCoordinateMapper.DEFAULT_CAPTURE_HEIGHT),
        )
        captureWidth = capW
        captureHeight = capH
    }

    private fun request60FpsOnSurface(surface: Surface) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                surface.setFrameRate(TARGET_FPS, Surface.FRAME_RATE_COMPATIBILITY_DEFAULT)
            }
        }
    }

    private fun releaseProjection(stoppedBySystem: Boolean) {
        unregisterDisplayListener()

        val vd = virtualDisplay
        virtualDisplay = null
        if (vd != null) {
            runCatching { vd.surface = null }
            runCatching { vd.release() }
        }

        val projection = mediaProjection
        mediaProjection = null
        if (projection != null) {
            runCatching { projection.unregisterCallback(projectionCallback) }
            if (!stoppedBySystem) {
                runCatching { projection.stop() }
            }
        }

        attachedSurface = null
        _stateFlow.update {
            it.copy(
                isRunning = false,
                isProjectionActive = false,
                hasSurfaceAttached = false,
            )
        }
    }

    private fun registerDisplayListener() {
        if (displayListenerRegistered) return
        runCatching {
            getSystemService(DisplayManager::class.java)
                ?.registerDisplayListener(displayListener, mainHandler)
            displayListenerRegistered = true
        }
    }

    private fun unregisterDisplayListener() {
        if (!displayListenerRegistered) return
        runCatching {
            getSystemService(DisplayManager::class.java)
                ?.unregisterDisplayListener(displayListener)
        }
        displayListenerRegistered = false
    }

    private fun readDefaultDisplayMetrics(): Triple<Int, Int, Int> {
        val metrics = resources.displayMetrics
        val dpi = metrics.densityDpi.coerceAtLeast(DisplayMetrics.DENSITY_LOW)
        val (w, h) = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val wm = getSystemService(WindowManager::class.java)
            val bounds = wm?.maximumWindowMetrics?.bounds
            if (bounds != null && bounds.width() > 0 && bounds.height() > 0) {
                bounds.width() to bounds.height()
            } else {
                metrics.widthPixels to metrics.heightPixels
            }
        } else {
            val dm = getSystemService(DisplayManager::class.java)
            val realMetrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            dm?.getDisplay(Display.DEFAULT_DISPLAY)?.getRealMetrics(realMetrics)
            if (realMetrics.widthPixels > 0 && realMetrics.heightPixels > 0) {
                realMetrics.widthPixels to realMetrics.heightPixels
            } else {
                metrics.widthPixels to metrics.heightPixels
            }
        }
        return Triple(
            w.coerceAtLeast(320),
            h.coerceAtLeast(240),
            dpi,
        )
    }

    private fun publishState() {
        _stateFlow.update {
            it.copy(
                isRunning = mediaProjection != null,
                isProjectionActive = mediaProjection != null,
                hasSurfaceAttached = attachedSurface?.isValid == true,
                sourceWidth = sourceWidth,
                sourceHeight = sourceHeight,
                captureWidth = captureWidth,
                captureHeight = captureHeight,
                densityDpi = captureDpi,
            )
        }
    }

    private fun startForegroundMediaProjection(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun buildNotification(): Notification {
        ensureNotificationChannel()
        val openIntent = Intent(this, CarHubActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val openPending = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val stopIntent = Intent(this, ScreenMirrorForegroundService::class.java).apply {
            action = ACTION_STOP_MIRROR
        }
        val stopPending = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentTitle("OnyxDrive Espelhamento 60 FPS")
            .setContentText("Espelhando tela do celular por hardware no Car Hub")
            .setOngoing(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openPending)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Parar", stopPending)
            .build()
    }

    private fun ensureNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "OnyxDrive Espelhamento de Tela",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "Mantém a projeção de tela por hardware ativa enquanto você usa o Car Hub."
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    companion object {
        private const val TAG = "OnyxScreenMirrorSvc"
        private const val VIRTUAL_DISPLAY_NAME = "onyxdrive-mirror-60fps"
        private const val CHANNEL_ID = "onyxdrive_screen_mirror"
        private const val NOTIFICATION_ID = 4108
        private const val TARGET_FPS = 60f
        private const val MAX_CAPTURE_WIDTH = 1920
        private const val MAX_CAPTURE_HEIGHT = 1080

        private const val ACTION_START_MIRROR = "com.onyxdrive.carhub.mirror.ACTION_START"
        private const val ACTION_STOP_MIRROR = "com.onyxdrive.carhub.mirror.ACTION_STOP"
        private const val EXTRA_RESULT_CODE = "extra_result_code"
        private const val EXTRA_RESULT_DATA = "extra_result_data"

        @Volatile
        private var activeInstance: ScreenMirrorForegroundService? = null

        @Volatile
        private var pendingSurface: Surface? = null

        @Volatile
        private var pendingMaxWidth: Int = TouchCoordinateMapper.DEFAULT_CAPTURE_WIDTH

        @Volatile
        private var pendingMaxHeight: Int = TouchCoordinateMapper.DEFAULT_CAPTURE_HEIGHT

        @Volatile
        private var pendingDensityDpi: Int = DisplayMetrics.DENSITY_HIGH

        private val _stateFlow = MutableStateFlow(MirrorServiceState())
        val stateFlow: StateFlow<MirrorServiceState> = _stateFlow.asStateFlow()

        fun start(context: Context, resultCode: Int, resultData: Intent) {
            val intent = Intent(context.applicationContext, ScreenMirrorForegroundService::class.java).apply {
                action = ACTION_START_MIRROR
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_RESULT_DATA, resultData)
            }
            ContextCompat.startForegroundService(context.applicationContext, intent)
        }

        fun stop(context: Context) {
            pendingSurface = null
            val instance = activeInstance
            if (instance != null) {
                val stopIntent = Intent(context.applicationContext, ScreenMirrorForegroundService::class.java).apply {
                    action = ACTION_STOP_MIRROR
                }
                runCatching { context.applicationContext.startService(stopIntent) }
                    .onFailure { context.applicationContext.stopService(stopIntent) }
            } else {
                _stateFlow.update {
                    it.copy(
                        isRunning = false,
                        isProjectionActive = false,
                        hasSurfaceAttached = false,
                    )
                }
            }
        }

        fun attachSurface(surface: Surface, containerWidth: Int, containerHeight: Int, densityDpi: Int) {
            pendingSurface = surface
            pendingMaxWidth = containerWidth.coerceAtLeast(TouchCoordinateMapper.DEFAULT_CAPTURE_WIDTH)
            pendingMaxHeight = containerHeight.coerceAtLeast(TouchCoordinateMapper.DEFAULT_CAPTURE_HEIGHT)
            pendingDensityDpi = densityDpi.coerceAtLeast(DisplayMetrics.DENSITY_LOW)
            activeInstance?.bindHardwareSurfaceInternal(
                surface = surface,
                maxWidth = pendingMaxWidth,
                maxHeight = pendingMaxHeight,
                densityDpi = pendingDensityDpi,
            )
        }

        fun detachSurface(surface: Surface) {
            if (pendingSurface === surface) {
                pendingSurface = null
            }
            activeInstance?.detachHardwareSurfaceInternal(surface)
        }
    }
}
