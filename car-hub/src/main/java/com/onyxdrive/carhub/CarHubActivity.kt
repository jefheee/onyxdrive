package com.onyxdrive.carhub

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.onyxdrive.carhub.browser.BookmarkRepository
import com.onyxdrive.carhub.cockpit.CarHubRoot
import com.onyxdrive.carhub.cockpit.TelemetryTracker
import com.onyxdrive.carhub.cockpit.WeatherRepository
import com.onyxdrive.carhub.design.AdaptiveDensity
import com.onyxdrive.carhub.design.AdaptiveGeometry
import com.onyxdrive.carhub.design.CarDisplayPreset
import com.onyxdrive.carhub.design.CarGeometry
import com.onyxdrive.carhub.iptv.IptvRepository
import com.onyxdrive.carhub.media.CarPlaybackController
import com.onyxdrive.carhub.mirror.ScreenMirrorEngine
import com.onyxdrive.proxy.ProxyBroadcasts
import com.onyxdrive.proxy.ProxyPreferencesRepository

/**
 * Full-screen immersive landscape 8" Car Hub Activity (Chevrolet MyLink 3 / Android Auto).
 * Supports both live wireless projection and Standalone 8" Landscape Preview mode.
 */
class CarHubActivity : ComponentActivity() {

    private lateinit var playbackController: CarPlaybackController
    private lateinit var bookmarkRepository: BookmarkRepository
    private lateinit var iptvRepository: IptvRepository
    private lateinit var weatherRepository: WeatherRepository
    private lateinit var telemetryTracker: TelemetryTracker
    private lateinit var screenMirrorEngine: ScreenMirrorEngine

    private val mediaProjectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (::screenMirrorEngine.isInitialized) {
            screenMirrorEngine.onCapturePermissionResult(result.resultCode, result.data)
        }
    }

    private val geometryState = mutableStateOf(AdaptiveGeometry.preset720p())
    private var isStandalonePreview: Boolean = false
    private var proxyReceiverRegistered: Boolean = false

    private val proxyGeometryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != ProxyBroadcasts.ACTION_PROXY_STARTED) return
            val w = intent.getIntExtra(ProxyBroadcasts.EXTRA_WIDTH, 0)
            val h = intent.getIntExtra(ProxyBroadcasts.EXTRA_HEIGHT, 0)
            val dpi = intent.getIntExtra(ProxyBroadcasts.EXTRA_DPI, resources.displayMetrics.densityDpi)
            if (w > 0 && h > 0) {
                geometryState.value = AdaptiveGeometry.resolve(w, h, dpi)
            }
        }
    }

    override fun attachBaseContext(newBase: Context) {
        val overrideConfig = AdaptiveDensity.override(newBase)
        val wrapped = if (overrideConfig != null) {
            newBase.createConfigurationContext(overrideConfig)
        } else {
            newBase
        }
        super.attachBaseContext(wrapped)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        isStandalonePreview = intent?.getBooleanExtra(EXTRA_STANDALONE_PREVIEW, false) ?: false

        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        window.addFlags(
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        )
        applyImmersiveLandscapeChrome()
        KeyboardStay.applyTo(this, forceApply = true)

        geometryState.value = if (isStandalonePreview) {
            AdaptiveGeometry.preset720p()
        } else {
            resolveCurrentDisplayGeometry()
        }

        playbackController = CarPlaybackController(applicationContext)
        bookmarkRepository = BookmarkRepository(applicationContext)
        iptvRepository = IptvRepository(applicationContext)
        weatherRepository = WeatherRepository(applicationContext)
        telemetryTracker = TelemetryTracker(applicationContext)
        screenMirrorEngine = ScreenMirrorEngine(
            context = applicationContext,
            preferencesRepository = ProxyPreferencesRepository(applicationContext),
        )

        registerProxyGeometryReceiver()

        setContent {
            CarHubRoot(
                geometry = geometryState.value,
                isStandalonePreview = isStandalonePreview,
                playbackController = playbackController,
                bookmarkRepository = bookmarkRepository,
                iptvRepository = iptvRepository,
                weatherRepository = weatherRepository,
                telemetryTracker = telemetryTracker,
                screenMirrorEngine = screenMirrorEngine,
                onRequestScreenCapture = {
                    runCatching {
                        mediaProjectionLauncher.launch(screenMirrorEngine.createCaptureIntent())
                    }
                },
                onSelectPreviewPreset = { preset ->
                    geometryState.value = when (preset) {
                        CarDisplayPreset.WVGA_480P -> AdaptiveGeometry.preset480p()
                        CarDisplayPreset.HD_720P, CarDisplayPreset.CUSTOM -> AdaptiveGeometry.preset720p()
                    }
                },
                onReturnToAndroidAuto = { returnToAndroidAuto() },
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        isStandalonePreview = intent.getBooleanExtra(EXTRA_STANDALONE_PREVIEW, isStandalonePreview)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            applyImmersiveLandscapeChrome()
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (!isStandalonePreview) {
            geometryState.value = resolveCurrentDisplayGeometry()
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            if (handleSteeringWheelMediaKey(event.keyCode)) {
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onDestroy() {
        if (proxyReceiverRegistered) {
            runCatching { unregisterReceiver(proxyGeometryReceiver) }
            proxyReceiverRegistered = false
        }
        if (::telemetryTracker.isInitialized) {
            telemetryTracker.stop()
        }
        if (::screenMirrorEngine.isInitialized) {
            screenMirrorEngine.release()
        }
        if (::playbackController.isInitialized) {
            playbackController.release()
        }
        super.onDestroy()
    }

    private fun handleSteeringWheelMediaKey(keyCode: Int): Boolean {
        val internalState = if (::playbackController.isInitialized) {
            playbackController.stateFlow.value
        } else {
            null
        }
        val controlInternal = internalState != null &&
            (internalState.isPlaying || internalState.currentUrl != null)

        return when (keyCode) {
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
            KeyEvent.KEYCODE_MEDIA_PLAY,
            KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                if (controlInternal) {
                    playbackController.togglePlayPause()
                    true
                } else {
                    SystemMediaListenerService.togglePlayPause()
                }
            }

            KeyEvent.KEYCODE_MEDIA_NEXT -> {
                if (controlInternal) {
                    playbackController.nextChannel()
                    true
                } else {
                    SystemMediaListenerService.skipToNext()
                }
            }

            KeyEvent.KEYCODE_MEDIA_PREVIOUS -> {
                if (controlInternal) {
                    playbackController.previousChannel()
                    true
                } else {
                    SystemMediaListenerService.skipToPrevious()
                }
            }

            else -> false
        }
    }

    private fun returnToAndroidAuto() {
        if (isStandalonePreview) {
            finish()
            return
        }
        val launched = runCatching {
            val aaIntent = packageManager.getLaunchIntentForPackage(ANDROID_AUTO_PACKAGE)
            if (aaIntent != null) {
                aaIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                startActivity(aaIntent)
                true
            } else {
                false
            }
        }.getOrDefault(false)

        if (!launched) {
            moveTaskToBack(true)
        }
    }

    private fun applyImmersiveLandscapeChrome() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.hide(WindowInsetsCompat.Type.systemBars())
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    }

    private fun resolveCurrentDisplayGeometry(): CarGeometry {
        val metrics = resources.displayMetrics
        val (w, h) = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = windowManager.currentWindowMetrics.bounds
            bounds.width() to bounds.height()
        } else {
            metrics.widthPixels to metrics.heightPixels
        }
        return AdaptiveGeometry.resolve(w, h, metrics.densityDpi)
    }

    private fun registerProxyGeometryReceiver() {
        val filter = IntentFilter(ProxyBroadcasts.ACTION_PROXY_STARTED)
        runCatching {
            ContextCompat.registerReceiver(
                this,
                proxyGeometryReceiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            proxyReceiverRegistered = true
        }
    }

    companion object {
        const val EXTRA_STANDALONE_PREVIEW = "com.onyxdrive.carhub.EXTRA_STANDALONE_PREVIEW"
        private const val ANDROID_AUTO_PACKAGE = "com.google.android.projection.gearhead"

        /**
         * Creates an Intent launching [CarHubActivity] in Standalone 8" Landscape Preview mode.
         */
        fun createPreviewIntent(context: Context): Intent =
            Intent(context, CarHubActivity::class.java).apply {
                putExtra(EXTRA_STANDALONE_PREVIEW, true)
            }
    }
}
