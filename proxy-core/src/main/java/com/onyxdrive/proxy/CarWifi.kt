package com.onyxdrive.proxy

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.MacAddress
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.net.wifi.WifiNetworkSpecifier
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.system.ErrnoException
import android.system.OsConstants
import android.util.Log
import java.io.Closeable
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Joins the car head unit's local Wi-Fi AP via [WifiNetworkSpecifier] (without internet capability)
 * and opens low-latency DSCP AF41 TCP sockets bound directly to that [Network].
 *
 * Ported & modernized from `refs/aa-proxy-wireless/CarWifi.kt`.
 */
class CarWifi(private val context: Context) : Closeable {
    private val appContext = context.applicationContext
    private val cm = appContext.getSystemService(ConnectivityManager::class.java)
    private val wm = appContext.getSystemService(WifiManager::class.java)

    @Suppress("DEPRECATION")
    private val wifiLock: WifiManager.WifiLock? = wm?.createWifiLock(
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            WifiManager.WIFI_MODE_FULL_LOW_LATENCY
        } else {
            WifiManager.WIFI_MODE_FULL_HIGH_PERF
        },
        "$TAG:wifi"
    )?.apply {
        setReferenceCounted(false)
    }

    private val lock = Any()
    private val ready = CountDownLatch(1)
    private val closed = CountDownLatch(1)

    @Volatile
    private var network: Network? = null
    private var info: CarWifiInfo? = null

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(n: Network) {
            Log.i(TAG, "Car Wi-Fi available: $n")
            network = n
            ready.countDown()
        }

        override fun onUnavailable() {
            Log.w(TAG, "Car Wi-Fi unavailable")
            ready.countDown()
        }

        override fun onLost(n: Network) {
            if (n == network) network = null
            Log.w(TAG, "Car Wi-Fi lost")
        }
    }

    fun connect(info: CarWifiInfo, timeoutMs: Int = DEFAULT_WIFI_TIMEOUT_MS): Network {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            throw IOException("Wireless car Wi-Fi specifier requires Android 10 (API 29)+")
        }
        val connectivity = cm ?: throw IOException("ConnectivityManager unavailable")
        val wifiManager = wm ?: throw IOException("WifiManager unavailable")

        this.info = info
        Log.i(TAG, "Joining car Wi-Fi: $info")

        val specifier = WifiNetworkSpecifier.Builder()
            .setSsid(info.ssid)
            .apply {
                try {
                    MacAddress.fromString(info.bssid)
                        .takeIf { it.toString() != ZERO_MAC }
                        ?.let(::setBssid)
                } catch (_: IllegalArgumentException) {
                    // Ignore malformed BSSID and connect by SSID only
                }
                when {
                    info.securityMode == 1 || info.key.isEmpty() -> Unit
                    info.securityMode in WPA_MODES -> setWpa2Passphrase(info.key)
                    else -> throw IOException("Unsupported car Wi-Fi security mode: ${info.securityMode}")
                }
            }
            .build()

        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .setNetworkSpecifier(specifier)
            .build()

        if (!wifiManager.isWifiEnabled) {
            Log.w(TAG, "Wi-Fi is disabled; prompting user via Settings panel")
            runCatching {
                appContext.startActivity(
                    Intent(Settings.Panel.ACTION_WIFI).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
            val deadline = SystemClock.elapsedRealtime() + timeoutMs
            while (!wifiManager.isWifiEnabled) {
                val left = deadline - SystemClock.elapsedRealtime()
                if (left <= 0) throw IOException("Wi-Fi is turned off")
                if (closed.await(minOf(250L, left), TimeUnit.MILLISECONDS)) {
                    throw IOException("Car Wi-Fi closed while waiting for Wi-Fi enable")
                }
            }
            Log.i(TAG, "Wi-Fi enabled")
        }

        synchronized(lock) {
            if (closed.count == 0L) throw IOException("Car Wi-Fi already closed")
            wifiLock?.acquire()
            connectivity.requestNetwork(request, callback, timeoutMs)
        }

        if (!ready.await(timeoutMs + 5_000L, TimeUnit.MILLISECONDS)) {
            throw IOException("Timed out joining car Wi-Fi AP")
        }
        if (closed.count == 0L) throw IOException("Car Wi-Fi closed")
        return network ?: throw IOException("Car Wi-Fi network unavailable")
    }

    /** Returns the active [Network] if already joined to [info]. */
    fun joined(info: CarWifiInfo): Network? = network?.takeIf { this.info == info }

    fun connectTcp(
        network: Network,
        ip: String,
        port: Int,
        timeoutMs: Long = DEFAULT_TCP_TIMEOUT_MS
    ): Socket {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (true) {
            val socket = try {
                network.socketFactory.createSocket()
            } catch (e: SocketException) {
                if ((e.cause as? ErrnoException)?.errno != OsConstants.EPERM) throw e
                throw IOException("VPN blocks car Wi-Fi: exclude OnyxDrive in VPN settings", e)
            }
            try {
                socket.tcpNoDelay = true
                // DSCP AF41 -> WMM AC_VI (Video) so car traffic beats best-effort while preserving A-MPDU
                socket.trafficClass = TOS_AF41
                socket.connect(InetSocketAddress(ip, port), minOf(5_000L, timeoutMs).toInt())
                return socket
            } catch (e: IOException) {
                runCatching { socket.close() }
                if (SystemClock.elapsedRealtime() + 500L >= deadline ||
                    closed.await(500L, TimeUnit.MILLISECONDS)
                ) {
                    throw e
                }
                Log.d(TAG, "Head unit TCP connect retry after failure: ${e.message}")
            }
        }
    }

    override fun close() {
        synchronized(lock) {
            if (closed.count == 0L) return
            closed.countDown()
            if (wifiLock?.isHeld == true) {
                runCatching { wifiLock?.release() }
            }
            runCatching { cm?.unregisterNetworkCallback(callback) }
        }
        ready.countDown()
    }

    private companion object {
        const val TAG = "OnyxCarWifi"
        const val DEFAULT_WIFI_TIMEOUT_MS = 60_000
        const val DEFAULT_TCP_TIMEOUT_MS = 30_000L
        const val TOS_AF41 = 0x88
        const val ZERO_MAC = "00:00:00:00:00:00"
        val WPA_MODES = intArrayOf(0, 4, 8, 12)
    }
}
