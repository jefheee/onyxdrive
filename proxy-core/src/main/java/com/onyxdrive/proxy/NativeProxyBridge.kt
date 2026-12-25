package com.onyxdrive.proxy

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Snapshot of the negotiated head-unit display geometry reported by the native Rust proxy.
 */
data class ProxyGeometry(
    val width: Int,
    val height: Int,
    val viewWidth: Int,
    val viewHeight: Int,
    val dpi: Int
)

/**
 * JNI bridge to `libonyx_proxy.so` (Rust Android Auto MITM proxy core).
 *
 * Gracefully degrades when the native library is absent (e.g. JVM unit tests) so
 * [isNativeLoaded] returns `false` without throwing [UnsatisfiedLinkError].
 */
object NativeProxyBridge {
    private const val LIB_NAME = "onyx_proxy"

    @Volatile
    private var nativeLoaded: Boolean = loadNativeLibrary()

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var geometryListener: ((ProxyGeometry) -> Unit)? = null

    private val _lastGeometry = MutableStateFlow<ProxyGeometry?>(null)
    val lastGeometryFlow: StateFlow<ProxyGeometry?> = _lastGeometry.asStateFlow()

    private fun loadNativeLibrary(): Boolean = try {
        System.loadLibrary(LIB_NAME)
        true
    } catch (_: UnsatisfiedLinkError) {
        false
    } catch (_: SecurityException) {
        false
    }

    fun isNativeLoaded(): Boolean = nativeLoaded

    external fun nativeStartProxy(
        listenPort: Int,
        targetHost: String,
        targetPort: Int,
        passengerMode: Boolean,
        prefWidth: Int,
        prefHeight: Int,
        prefFps: Int,
        dpiOverride: Int
    ): Long

    external fun nativeStartProxyWithTls(
        listenPort: Int,
        targetHost: String,
        targetPort: Int,
        certsDir: String,
        passengerMode: Boolean,
        prefWidth: Int,
        prefHeight: Int,
        prefFps: Int,
        dpiOverride: Int,
        solarNightMode: Boolean,
        lat: Double,
        lon: Double
    ): Long

    external fun nativeRunSessionFd(
        carFd: Int,
        phoneFd: Int,
        certsDir: String,
        passengerMode: Boolean,
        prefWidth: Int,
        prefHeight: Int,
        prefFps: Int,
        dpiOverride: Int,
        solarNightMode: Boolean,
        lat: Double,
        lon: Double
    ): Int

    external fun nativeStopProxy(handle: Long)

    external fun nativeUpdateConfig(handle: Long, passengerMode: Boolean, dpiOverride: Int)

    external fun nativeVersion(): String

    /**
     * JNI callback invoked by `libonyx_proxy.so` whenever the head unit negotiates
     * or updates video display dimensions and DPI.
     */
    @JvmStatic
    fun onGeometryChanged(
        width: Int,
        height: Int,
        viewWidth: Int,
        viewHeight: Int,
        dpi: Int
    ) {
        val safeWidth = width.coerceAtLeast(0)
        val safeHeight = height.coerceAtLeast(0)
        val safeViewWidth = if (viewWidth > 0) viewWidth else safeWidth
        val safeViewHeight = if (viewHeight > 0) viewHeight else safeHeight
        val safeDpi = dpi.coerceAtLeast(0)

        val geometry = ProxyGeometry(
            width = safeWidth,
            height = safeHeight,
            viewWidth = safeViewWidth,
            viewHeight = safeViewHeight,
            dpi = safeDpi
        )
        _lastGeometry.value = geometry
        if (safeWidth > 0 && safeHeight > 0) {
            ProxyServiceController.updateStatus(
                ProxyStatus.Running(width = safeWidth, height = safeHeight, dpi = safeDpi)
            )
        }
        geometryListener?.invoke(geometry)
        appContext?.let { ctx ->
            runCatching {
                ProxyBroadcasts.sendStarted(
                    ctx,
                    safeWidth,
                    safeHeight,
                    safeViewWidth,
                    safeViewHeight,
                    safeDpi
                )
            }
        }
    }

    internal fun attachContext(context: Context?) {
        appContext = context?.applicationContext
    }

    internal fun setGeometryListener(listener: ((ProxyGeometry) -> Unit)?) {
        geometryListener = listener
    }

    internal fun clearGeometry() {
        _lastGeometry.value = null
    }

    /** Safe Kotlin wrapper around [nativeStartProxy]; returns `0L` if native library is unavailable. */
    fun startProxySafe(
        listenPort: Int,
        targetHost: String,
        targetPort: Int,
        passengerMode: Boolean,
        prefWidth: Int,
        prefHeight: Int,
        prefFps: Int,
        dpiOverride: Int
    ): Long {
        if (!isNativeLoaded()) return 0L
        return try {
            nativeStartProxy(
                listenPort,
                targetHost,
                targetPort,
                passengerMode,
                prefWidth,
                prefHeight,
                prefFps,
                dpiOverride
            )
        } catch (_: UnsatisfiedLinkError) {
            nativeLoaded = false
            0L
        }
    }

    /**
     * Safe Kotlin wrapper around [nativeStartProxyWithTls]; returns `0L` if the native library
     * is unavailable or does not export the TLS-enabled entrypoint.
     */
    fun startProxyWithTlsSafe(
        listenPort: Int,
        targetHost: String,
        targetPort: Int,
        certsDir: String,
        passengerMode: Boolean,
        prefWidth: Int,
        prefHeight: Int,
        prefFps: Int,
        dpiOverride: Int,
        solarNightMode: Boolean = false,
        lat: Double = 0.0,
        lon: Double = 0.0
    ): Long {
        if (!isNativeLoaded()) return 0L
        return try {
            nativeStartProxyWithTls(
                listenPort,
                targetHost,
                targetPort,
                certsDir,
                passengerMode,
                prefWidth,
                prefHeight,
                prefFps,
                dpiOverride,
                solarNightMode,
                lat,
                lon
            )
        } catch (_: UnsatisfiedLinkError) {
            0L
        }
    }

    /**
     * Safe Kotlin wrapper around [nativeRunSessionFd]; runs a blocking MITM session over
     * already-connected car & phone socket FDs and returns `-1` if native library is unavailable.
     */
    fun runSessionFdSafe(
        carFd: Int,
        phoneFd: Int,
        certsDir: String,
        passengerMode: Boolean,
        prefWidth: Int,
        prefHeight: Int,
        prefFps: Int,
        dpiOverride: Int,
        solarNightMode: Boolean = false,
        lat: Double = 0.0,
        lon: Double = 0.0
    ): Int {
        if (!isNativeLoaded() || carFd < 0 || phoneFd < 0) return -1
        return try {
            nativeRunSessionFd(
                carFd,
                phoneFd,
                certsDir,
                passengerMode,
                prefWidth,
                prefHeight,
                prefFps,
                dpiOverride,
                solarNightMode,
                lat,
                lon
            )
        } catch (_: UnsatisfiedLinkError) {
            -1
        }
    }

    /** Safe Kotlin wrapper around [nativeStopProxy]. */
    fun stopProxySafe(handle: Long) {
        if (!nativeLoaded || handle == 0L) return
        try {
            nativeStopProxy(handle)
        } catch (_: UnsatisfiedLinkError) {
            nativeLoaded = false
        }
    }

    /** Safe Kotlin wrapper around [nativeUpdateConfig]. */
    fun updateConfigSafe(handle: Long, passengerMode: Boolean, dpiOverride: Int) {
        if (!nativeLoaded || handle == 0L) return
        try {
            nativeUpdateConfig(handle, passengerMode, dpiOverride)
        } catch (_: UnsatisfiedLinkError) {
            nativeLoaded = false
        }
    }

    /** Safe Kotlin wrapper around [nativeVersion]. */
    fun versionSafe(): String {
        if (!nativeLoaded) return "unavailable"
        return try {
            nativeVersion()
        } catch (_: UnsatisfiedLinkError) {
            nativeLoaded = false
            "unavailable"
        }
    }
}
