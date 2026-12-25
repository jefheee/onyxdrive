package com.onyxdrive.proxy

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.LocationManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import java.io.Closeable
import java.io.IOException
import java.net.ConnectException
import java.net.InetAddress
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/**
 * Foreground service (`connectedDevice`) orchestrating the OnyxDrive Android Auto MITM proxy:
 * - **Wireless Car mode**: RFCOMM bootstrap (`CarBootstrap`), car AP Wi-Fi (`CarWifi`), Head Unit
 *   Server auto-start (`AaStarterAccessibilityService`), native Rust TLS MITM session over detached
 *   socket FDs (`NativeProxyBridge.runSessionFdSafe`), Bluetooth audio profile recovery
 *   (`CarBluetoothReconnect`), and screen dimming (`ScreenDimmer`).
 * - **DHU Test mode**: Direct loopback connection to `127.0.0.1:5000` (via `adb reverse` +
 *   `tools/dhu_relay.py`), using `NativeProxyBridge.startProxyWithTlsSafe`.
 *
 * Ported & modernized from `refs/aa-proxy-wireless/ProxyService.kt`.
 */
class ProxyService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var preferencesRepository: ProxyPreferencesRepository

    private var sessionThread: Thread? = null
    private var settingsWatchJob: Job? = null
    private var bluetoothReconnect: CarBluetoothReconnect? = null

    private var bootstrap: CarBootstrap? = null
    private var carWifi: CarWifi? = null

    @Volatile
    private var nativeHandle: Long = 0L

    @Volatile
    private var dhuTarget: Pair<String, Int>? = null

    @Volatile
    private var linkUpElapsedMs: Long = 0L

    @Volatile
    private var carAbsentAtMs: Long = 0L

    @Volatile
    private var sessionActive: Boolean = false

    private val wakeLockLock = Any()
    private var sessionWakeLock: PowerManager.WakeLock? = null

    private val stopLatch = CountDownLatch(1)
    private val isStopped: Boolean
        get() = stopLatch.count == 0L

    private val openResources = ArrayList<Closeable>()
    private val notificationManager by lazy { getSystemService(NotificationManager::class.java) }
    private val mainHandler = Handler(Looper.getMainLooper())

    private val stopAfterGrace = Runnable {
        if (!sessionActive) {
            Log.i(TAG, "Car absent grace period elapsed; releasing WakeLock and stopping ProxyService")
            releaseSessionWakeLock()
            stopSelf()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        preferencesRepository = ProxyPreferencesRepository(this)
        NativeProxyBridge.attachContext(this)
        bluetoothReconnect = CarBluetoothReconnect(this, preferencesRepository).apply { start() }
        serviceScope.launch {
            runCatching { CertAssets.ensureExtracted(this@ProxyService) }
                .onFailure { Log.w(TAG, "Failed to pre-extract TLS cert assets", it) }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureNotificationChannel()
        val initialNotification = buildNotification(getString(R.string.onyx_proxy_status_starting))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                initialNotification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            )
        } else {
            startForeground(NOTIFICATION_ID, initialNotification)
        }

        when (intent?.action) {
            ACTION_CAR_ABSENT -> {
                linkUpElapsedMs = 0L
                carAbsentAtMs = SystemClock.elapsedRealtime()
                if (dhuTarget == null) {
                    mainHandler.removeCallbacks(stopAfterGrace)
                    mainHandler.postDelayed(stopAfterGrace, ABSENT_GRACE_MS)
                }
                return START_NOT_STICKY
            }

            ACTION_STOP -> {
                releaseSessionWakeLock()
                stopSelf()
                return START_NOT_STICKY
            }
        }

        linkUpElapsedMs = SystemClock.elapsedRealtime()
        carAbsentAtMs = 0L
        mainHandler.removeCallbacks(stopAfterGrace)

        val requestedDhu = if (intent?.action == ACTION_START_DHU_TEST) {
            val host = intent.getStringExtra(EXTRA_DHU_HOST)?.ifBlank { DEFAULT_DHU_HOST } ?: DEFAULT_DHU_HOST
            val port = intent.getIntExtra(EXTRA_DHU_PORT, DEFAULT_DHU_PORT)
            host to port
        } else {
            null
        }

        if (sessionThread?.isAlive != true) {
            dhuTarget = requestedDhu
            synchronized(ProxyService) {
                val previous = activeSessionThread
                sessionThread = Thread({
                    runCatching { previous?.join(3_000L) }
                    runSessionLoop()
                }, "onyx-proxy-session").also { thread ->
                    activeSessionThread = thread
                    thread.start()
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(stopAfterGrace)
        settingsWatchJob?.cancel()
        settingsWatchJob = null
        synchronized(openResources) {
            stopLatch.countDown()
        }
        stopNativeProxyIfRunning()
        closeAllTracked()
        releaseSessionWakeLock()
        runCatching { ScreenDimmer.restore(this) }
        runCatching { CarConnectionWatcher.stop(this) }
        bluetoothReconnect?.close()
        bluetoothReconnect = null
        NativeProxyBridge.attachContext(null)
        NativeProxyBridge.clearGeometry()
        ProxyBroadcasts.sendStopped(this)
        ProxyServiceController.updateStatus(ProxyStatus.Idle)
        notificationManager?.cancel(HUS_ALERT_NOTIFICATION_ID)
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun runSessionLoop() {
        try {
            val certsDir = runCatching { CertAssets.ensureExtracted(this).absolutePath }
                .onFailure { Log.w(TAG, "Unable to extract TLS certificates; falling back", it) }
                .getOrDefault("")
            val settings = runBlocking { preferencesRepository.settingsFlow.first() }
            RotationLock.setLockLandscapePreference(this, settings.lockLandscapeOnMirror)
            if (settings.dimPhoneScreen) {
                CarConnectionWatcher.start(this)
                if (ScreenDimmer.isAllowed(this)) {
                    ScreenDimmer.dim(this)
                }
            }
            val target = dhuTarget
            if (target != null) {
                runDhuTestSession(target.first, target.second, settings, certsDir)
            } else {
                runWirelessCarSession(settings, certsDir)
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Proxy session failed", t)
            publishStatus(ProxyStatus.Error(t.message ?: "Erro desconhecido no proxy"))
        } finally {
            stopNativeProxyIfRunning()
            closeAllTracked()
            releaseSessionWakeLock()
            if (isStopped) {
                ProxyServiceController.updateStatus(ProxyStatus.Idle)
            } else {
                stopSelf()
            }
            synchronized(ProxyService) {
                if (activeSessionThread === Thread.currentThread()) {
                    activeSessionThread = null
                }
            }
        }
    }

    @SuppressLint("WakelockTimeout")
    private fun runDhuTestSession(
        host: String,
        port: Int,
        initialSettings: ProxySettings,
        certsDir: String
    ) {
        val endpoint = "$host:$port"
        publishStatus(ProxyStatus.Connecting(endpoint))

        if (!NativeProxyBridge.isNativeLoaded()) {
            publishStatus(
                ProxyStatus.Error("Biblioteca nativa libonyx_proxy.so não carregada neste dispositivo")
            )
            return
        }

        acquireSessionWakeLock()
        try {
            Process.setThreadPriority(Process.THREAD_PRIORITY_DISPLAY)
            val effectiveDpi = AaUiDensity.effective(
                initialSettings.dpiPreset,
                initialSettings.resolutionPreset
            )
            val (lat, lon) = resolveLastKnownLocation()
            val handle = NativeProxyBridge.startProxyWithTlsSafe(
                listenPort = DEFAULT_HUS_PORT,
                targetHost = host,
                targetPort = port,
                certsDir = certsDir,
                passengerMode = initialSettings.passengerModeEnabled,
                prefWidth = initialSettings.resolutionPreset.width,
                prefHeight = initialSettings.resolutionPreset.height,
                prefFps = initialSettings.resolutionPreset.fps,
                dpiOverride = effectiveDpi,
                solarNightMode = initialSettings.solarNightModeFallback,
                lat = lat,
                lon = lon
            ).let { tlsHandle ->
                if (tlsHandle != 0L || certsDir.isNotEmpty()) {
                    tlsHandle
                } else {
                    NativeProxyBridge.startProxySafe(
                        listenPort = DEFAULT_HUS_PORT,
                        targetHost = host,
                        targetPort = port,
                        passengerMode = initialSettings.passengerModeEnabled,
                        prefWidth = initialSettings.resolutionPreset.width,
                        prefHeight = initialSettings.resolutionPreset.height,
                        prefFps = initialSettings.resolutionPreset.fps,
                        dpiOverride = effectiveDpi
                    )
                }
            }
            if (handle == 0L) {
                publishStatus(ProxyStatus.Error("Falha ao iniciar proxy nativo para DHU ($endpoint)"))
                return
            }

            nativeHandle = handle
            sessionActive = true
            publishStatus(ProxyStatus.DhuConnected(endpoint))
            startLiveSettingsWatcher(handle)

            stopLatch.await()
        } finally {
            sessionActive = false
            stopNativeProxyIfRunning()
            releaseSessionWakeLock()
        }
    }

    @SuppressLint("WakelockTimeout", "MissingPermission")
    private fun runWirelessCarSession(initialSettings: ProxySettings, certsDir: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
        ) {
            publishStatus(ProxyStatus.Error("Permissão BLUETOOTH_CONNECT não concedida"))
            return
        }

        val carDevice = resolveTargetCarDevice(initialSettings)
        if (carDevice == null) {
            publishStatus(
                ProxyStatus.Error(
                    "Dispositivo Bluetooth '${initialSettings.targetBluetoothName}' não pareado"
                )
            )
            return
        }

        if (!NativeProxyBridge.isNativeLoaded()) {
            publishStatus(
                ProxyStatus.Error("Biblioteca nativa libonyx_proxy.so não carregada neste dispositivo")
            )
            return
        }

        try {
            var attempt = 1
            while (!isStopped) {
                if (isCarAbsentGraceElapsed()) {
                    Log.i(TAG, "Car absent grace period elapsed before attempt $attempt; auto-sleeping")
                    releaseSessionWakeLock()
                    return
                }
                acquireSessionWakeLock()
                try {
                    publishStatus(ProxyStatus.Connecting(initialSettings.targetBluetoothName))
                    ensureHeadUnitServerStarted(initialSettings)

                    val boot = bootstrap ?: track(
                        CarBootstrap(carDevice) {
                            linkUpElapsedMs != 0L &&
                                SystemClock.elapsedRealtime() - linkUpElapsedMs >= BT_SETTLE_MS
                        }
                    ).also { bootstrap = it }

                    val endpoint = if (boot.restartRequested) boot.endpoint() else boot.start()
                    Log.i(TAG, "Wireless car bootstrap resolved ${endpoint.ip}:${endpoint.port}")

                    val existingWifi = carWifi
                    val reusedNetwork = existingWifi?.joined(endpoint.wifi)
                    val activeWifi: CarWifi
                    val joinedNetwork = if (reusedNetwork != null) {
                        activeWifi = existingWifi
                        reusedNetwork
                    } else {
                        closeAllTracked(keep = boot)
                        val wifi = track(CarWifi(this)).also { carWifi = it }
                        activeWifi = wifi
                        publishStatus(ProxyStatus.Connecting("Wi-Fi ${endpoint.wifi.ssid}"))
                        wifi.connect(endpoint.wifi)
                    }
                    boot.sendConnectStatus()

                    publishStatus(ProxyStatus.Connecting("${endpoint.ip}:${endpoint.port}"))
                    val carSocket = track(activeWifi.connectTcp(joinedNetwork, endpoint.ip, endpoint.port))
                    val latestSettings = runBlocking { preferencesRepository.settingsFlow.first() }
                    val phoneSocket = track(connectHeadUnitServer(latestSettings))

                    val effectiveDpi = AaUiDensity.effective(
                        latestSettings.dpiPreset,
                        latestSettings.resolutionPreset
                    )
                    val (lat, lon) = resolveLastKnownLocation()

                    Process.setThreadPriority(Process.THREAD_PRIORITY_DISPLAY)
                    val carFd = ParcelFileDescriptor.fromSocket(carSocket).detachFd()
                    val phoneFd = try {
                        ParcelFileDescriptor.fromSocket(phoneSocket).detachFd()
                    } catch (t: Throwable) {
                        runCatching { ParcelFileDescriptor.adoptFd(carFd).close() }
                        throw t
                    }

                    sessionActive = true
                    mainHandler.removeCallbacks(stopAfterGrace)
                    publishStatus(
                        ProxyStatus.Running(
                            width = latestSettings.resolutionPreset.width,
                            height = latestSettings.resolutionPreset.height,
                            dpi = effectiveDpi
                        )
                    )
                    ProxyBroadcasts.sendStarted(
                        context = this,
                        width = latestSettings.resolutionPreset.width,
                        height = latestSettings.resolutionPreset.height,
                        viewWidth = latestSettings.resolutionPreset.width,
                        viewHeight = latestSettings.resolutionPreset.height,
                        dpi = effectiveDpi
                    )

                    val resultCode = try {
                        NativeProxyBridge.runSessionFdSafe(
                            carFd = carFd,
                            phoneFd = phoneFd,
                            certsDir = certsDir,
                            passengerMode = latestSettings.passengerModeEnabled,
                            prefWidth = latestSettings.resolutionPreset.width,
                            prefHeight = latestSettings.resolutionPreset.height,
                            prefFps = latestSettings.resolutionPreset.fps,
                            dpiOverride = effectiveDpi,
                            solarNightMode = latestSettings.solarNightModeFallback,
                            lat = lat,
                            lon = lon
                        )
                    } finally {
                        sessionActive = false
                        closeAllTracked(keep = boot, keepSecondary = carWifi)
                    }

                    if (isStopped) return
                    if (isCarAbsentGraceElapsed()) {
                        Log.i(TAG, "Car absent grace elapsed after session end; auto-sleeping ProxyService")
                        releaseSessionWakeLock()
                        return
                    }
                    if (carAbsentAtMs != 0L) {
                        val remainingMs = (ABSENT_GRACE_MS - (SystemClock.elapsedRealtime() - carAbsentAtMs))
                            .coerceAtLeast(0L)
                        mainHandler.removeCallbacks(stopAfterGrace)
                        mainHandler.postDelayed(stopAfterGrace, remainingMs)
                    }
                    if (resultCode != 0) {
                        throw IOException(
                            "Sessão TLS nativa encerrada com código $resultCode (${endpoint.ip}:${endpoint.port})"
                        )
                    }
                    return
                } catch (e: IOException) {
                    bootstrap = null
                    carWifi = null
                    closeAllTracked()
                    releaseSessionWakeLock()
                    if (isStopped || isCarAbsentGraceElapsed()) return
                    Log.w(TAG, "Wireless proxy attempt $attempt/$MAX_ATTEMPTS failed: ${e.message}")
                    publishStatus(ProxyStatus.Error(e.message ?: "Falha na conexão sem fio"))
                    if (attempt++ >= MAX_ATTEMPTS || stopLatch.await(RETRY_DELAY_SECONDS, TimeUnit.SECONDS)) {
                        return
                    }
                }
            }
        } finally {
            sessionActive = false
            stopNativeProxyIfRunning()
            closeAllTracked()
            releaseSessionWakeLock()
        }
    }

    private fun connectHeadUnitServer(settings: ProxySettings): Socket {
        var refused = 0
        while (!isStopped) {
            try {
                val socket = Socket(InetAddress.getLoopbackAddress(), DEFAULT_HUS_PORT).apply {
                    tcpNoDelay = true
                }
                notificationManager?.cancel(HUS_ALERT_NOTIFICATION_ID)
                return socket
            } catch (_: ConnectException) {
                if (++refused == HUS_CONNECT_RETRIES) {
                    ensureHeadUnitServerStarted(settings)
                }
                if (refused >= HUS_CONNECT_MAX_ATTEMPTS) {
                    throw IOException("Servidor da unidade principal Android Auto indisponível na porta $DEFAULT_HUS_PORT")
                }
                if (stopLatch.await(1L, TimeUnit.SECONDS)) {
                    throw IOException("ProxyService stopped")
                }
            }
        }
        throw IOException("ProxyService stopped")
    }

    @SuppressLint("MissingPermission")
    private fun resolveLastKnownLocation(): Pair<Double, Double> {
        val hasFine = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        val hasCoarse = checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        if (!hasFine && !hasCoarse) return 0.0 to 0.0

        val lm = getSystemService(LocationManager::class.java) ?: return 0.0 to 0.0
        val providers = listOf(
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER,
            LocationManager.PASSIVE_PROVIDER
        )
        for (provider in providers) {
            val loc = runCatching { lm.getLastKnownLocation(provider) }.getOrNull()
            if (loc != null && loc.latitude.isFinite() && loc.longitude.isFinite()) {
                return loc.latitude to loc.longitude
            }
        }
        return 0.0 to 0.0
    }

    @SuppressLint("MissingPermission")
    private fun resolveTargetCarDevice(settings: ProxySettings): BluetoothDevice? {
        val adapter = getSystemService(BluetoothManager::class.java)?.adapter ?: return null
        val savedMac = runBlocking { preferencesRepository.getLastCarAddress() }
        val bonded = runCatching { adapter.bondedDevices }.getOrNull().orEmpty()
        return bonded.firstOrNull { device ->
            CarBluetoothMatcher.matches(
                deviceName = runCatching { device.name }.getOrNull(),
                deviceAddress = runCatching { device.address }.getOrNull(),
                targetBluetoothName = settings.targetBluetoothName,
                savedMacAddress = savedMac
            )
        }
    }

    private fun ensureHeadUnitServerStarted(settings: ProxySettings) {
        if (AaStarterAccessibilityService.isHeadUnitServerRunning(DEFAULT_HUS_PORT)) {
            notificationManager?.cancel(HUS_ALERT_NOTIFICATION_ID)
            return
        }
        if (settings.autoStartHeadUnitServer && AaStarterAccessibilityService.isAccessibilityEnabled(this)) {
            Log.i(TAG, "Head Unit Server not running; triggering AaStarterAccessibilityService")
            AaStarterAccessibilityService.requestAutoStart(this, DEFAULT_HUS_PORT)
            return
        }
        showHeadUnitServerAlert()
    }

    private fun showHeadUnitServerAlert() {
        val manager = notificationManager ?: return
        manager.createNotificationChannel(
            NotificationChannel(
                HUS_ALERT_CHANNEL_ID,
                getString(R.string.onyx_hus_channel_name),
                NotificationManager.IMPORTANCE_HIGH
            )
        )
        val openAaSettings = PendingIntent.getActivity(
            this,
            1,
            AaStarterAccessibilityService.aaSettingsIntent(),
            PendingIntent.FLAG_IMMUTABLE
        )
        val alert = NotificationCompat.Builder(this, HUS_ALERT_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_onyx_proxy_notification)
            .setContentTitle(getString(R.string.onyx_hus_down_title))
            .setContentText(getString(R.string.onyx_hus_down_text))
            .setAutoCancel(true)
            .setContentIntent(openAaSettings)
            .build()
        manager.notify(HUS_ALERT_NOTIFICATION_ID, alert)
    }

    private fun startLiveSettingsWatcher(handle: Long) {
        settingsWatchJob?.cancel()
        settingsWatchJob = serviceScope.launch {
            var lastPassenger: Boolean? = null
            var lastDpi: Int? = null
            var lastDimScreen: Boolean? = null
            preferencesRepository.settingsFlow.collect { settings ->
                RotationLock.setLockLandscapePreference(
                    this@ProxyService,
                    settings.lockLandscapeOnMirror
                )
                if (lastDimScreen != null && lastDimScreen != settings.dimPhoneScreen) {
                    if (settings.dimPhoneScreen && ScreenDimmer.isAllowed(this@ProxyService)) {
                        ScreenDimmer.dim(this@ProxyService)
                    } else if (!settings.dimPhoneScreen) {
                        ScreenDimmer.restore(this@ProxyService)
                    }
                }
                lastDimScreen = settings.dimPhoneScreen
                val dpi = AaUiDensity.effective(settings.dpiPreset, settings.resolutionPreset)
                if (lastPassenger != null && (lastPassenger != settings.passengerModeEnabled || lastDpi != dpi)) {
                    NativeProxyBridge.updateConfigSafe(handle, settings.passengerModeEnabled, dpi)
                }
                lastPassenger = settings.passengerModeEnabled
                lastDpi = dpi
            }
        }
    }

    private fun stopNativeProxyIfRunning() {
        val handle = nativeHandle
        if (handle != 0L) {
            nativeHandle = 0L
            NativeProxyBridge.stopProxySafe(handle)
        }
    }

    private fun <T : Closeable> track(resource: T): T {
        synchronized(openResources) {
            if (!isStopped) {
                openResources.add(resource)
                return resource
            }
        }
        releaseResource(resource)
        throw IOException("ProxyService stopped")
    }

    private fun closeAllTracked(keep: Closeable? = null, keepSecondary: Closeable? = null) {
        val toClose = synchronized(openResources) {
            openResources
                .filter { it !== keep && it !== keepSecondary }
                .also { openResources.removeAll(it.toSet()) }
        }
        toClose.forEach(::releaseResource)
    }

    private fun releaseResource(resource: Closeable) {
        if (resource is Socket) {
            runCatching { resource.shutdownInput() }
            runCatching { resource.shutdownOutput() }
        }
        runCatching { resource.close() }
    }

    private fun isCarAbsentGraceElapsed(): Boolean {
        val absentAt = carAbsentAtMs
        return absentAt != 0L && SystemClock.elapsedRealtime() - absentAt >= ABSENT_GRACE_MS
    }

    @SuppressLint("WakelockTimeout")
    private fun acquireSessionWakeLock(): PowerManager.WakeLock? = synchronized(wakeLockLock) {
        val existing = sessionWakeLock
        if (existing?.isHeld == true) {
            return existing
        }
        runCatching {
            getSystemService(PowerManager::class.java)
                ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "$TAG:session")
                ?.apply {
                    setReferenceCounted(false)
                    acquire()
                }
        }.getOrNull().also { sessionWakeLock = it }
    }

    private fun releaseSessionWakeLock() {
        val wakeLock = synchronized(wakeLockLock) {
            sessionWakeLock.also { sessionWakeLock = null }
        }
        if (wakeLock?.isHeld == true) {
            runCatching { wakeLock.release() }
        }
    }

    private fun publishStatus(status: ProxyStatus) {
        ProxyServiceController.updateStatus(status)
        val text = when (status) {
            ProxyStatus.Idle -> getString(R.string.onyx_proxy_status_idle)
            is ProxyStatus.Connecting -> getString(R.string.onyx_proxy_status_connecting, status.target)
            is ProxyStatus.Running -> getString(
                R.string.onyx_proxy_status_running,
                status.width,
                status.height,
                status.dpi
            )
            is ProxyStatus.DhuConnected -> getString(R.string.onyx_proxy_status_dhu, status.endpoint)
            is ProxyStatus.Error -> status.message
        }
        synchronized(openResources) {
            if (!isStopped) {
                notificationManager?.notify(NOTIFICATION_ID, buildNotification(text))
            }
        }
    }

    private fun ensureNotificationChannel() {
        notificationManager?.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                getString(R.string.onyx_proxy_channel_name),
                NotificationManager.IMPORTANCE_LOW
            )
        )
    }

    private fun buildNotification(contentText: String): Notification {
        val launchIntent = packageManager.getLaunchIntentForPackage(packageName)
        val contentIntent = launchIntent?.let {
            PendingIntent.getActivity(
                this,
                0,
                it,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_onyx_proxy_notification)
            .setContentTitle(getString(R.string.onyx_proxy_notification_title))
            .setContentText(contentText)
            .setOngoing(true)
            .setContentIntent(contentIntent)
            .build()
    }

    companion object {
        private const val TAG = "OnyxProxyService"
        private const val CHANNEL_ID = "onyx_proxy"
        private const val HUS_ALERT_CHANNEL_ID = "onyx_hus_alert"
        private const val NOTIFICATION_ID = 4201
        private const val HUS_ALERT_NOTIFICATION_ID = 4203

        private const val MAX_ATTEMPTS = 3
        private const val RETRY_DELAY_SECONDS = 5L
        private const val ABSENT_GRACE_MS = 8_000L
        private const val BT_SETTLE_MS = 3_000L
        private const val HUS_CONNECT_RETRIES = 3
        private const val HUS_CONNECT_MAX_ATTEMPTS = 10

        const val DEFAULT_HUS_PORT = 5277
        const val DEFAULT_DHU_HOST = "127.0.0.1"
        const val DEFAULT_DHU_PORT = 5000

        internal const val ACTION_START_WIRELESS = "com.onyxdrive.proxy.action.START_WIRELESS"
        internal const val ACTION_START_DHU_TEST = "com.onyxdrive.proxy.action.START_DHU_TEST"
        internal const val ACTION_CAR_ABSENT = "com.onyxdrive.proxy.action.CAR_ABSENT"
        internal const val ACTION_STOP = "com.onyxdrive.proxy.action.STOP"

        internal const val EXTRA_DHU_HOST = "extra_dhu_host"
        internal const val EXTRA_DHU_PORT = "extra_dhu_port"

        @Volatile
        private var activeSessionThread: Thread? = null

        internal fun notifyCarAbsent(context: Context) {
            val appCtx = context.applicationContext
            val intent = Intent(appCtx, ProxyService::class.java).apply {
                action = ACTION_CAR_ABSENT
            }
            ContextCompat.startForegroundService(appCtx, intent)
        }
    }
}
