package com.onyxdrive.proxy

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Live operational state of the OnyxDrive MITM proxy.
 */
sealed class ProxyStatus {
    data object Idle : ProxyStatus()
    data class Connecting(val target: String) : ProxyStatus()
    data class Running(val width: Int, val height: Int, val dpi: Int) : ProxyStatus()
    data class DhuConnected(val endpoint: String) : ProxyStatus()
    data class Error(val message: String) : ProxyStatus()
}

/**
 * Public entry point used by `:phone-companion`, `:car-hub`, and `:app` to control
 * and observe the OnyxDrive proxy foreground service.
 */
object ProxyServiceController {
    private val _statusFlow = MutableStateFlow<ProxyStatus>(ProxyStatus.Idle)
    val statusFlow: StateFlow<ProxyStatus> = _statusFlow.asStateFlow()

    fun startWirelessProxy(context: Context) {
        val appCtx = context.applicationContext
        val intent = Intent(appCtx, ProxyService::class.java).apply {
            action = ProxyService.ACTION_START_WIRELESS
        }
        ContextCompat.startForegroundService(appCtx, intent)
    }

    fun startDhuTestSession(context: Context, host: String = "127.0.0.1", port: Int = 5000) {
        val appCtx = context.applicationContext
        val intent = Intent(appCtx, ProxyService::class.java).apply {
            action = ProxyService.ACTION_START_DHU_TEST
            putExtra(ProxyService.EXTRA_DHU_HOST, host)
            putExtra(ProxyService.EXTRA_DHU_PORT, port)
        }
        ContextCompat.startForegroundService(appCtx, intent)
    }

    fun stopProxy(context: Context) {
        val appCtx = context.applicationContext
        appCtx.stopService(Intent(appCtx, ProxyService::class.java))
        updateStatus(ProxyStatus.Idle)
    }

    internal fun updateStatus(status: ProxyStatus) {
        _statusFlow.value = status
    }
}

/**
 * Broadcast contract emitted by `:proxy-core` when head-unit video geometry is negotiated
 * or when the proxy session terminates.
 */
object ProxyBroadcasts {
    const val ACTION_PROXY_STARTED = "com.onyxdrive.proxy.STARTED"
    const val ACTION_PROXY_STOPPED = "com.onyxdrive.proxy.STOPPED"
    const val EXTRA_WIDTH = "width"
    const val EXTRA_HEIGHT = "height"
    const val EXTRA_VIEW_WIDTH = "view_width"
    const val EXTRA_VIEW_HEIGHT = "view_height"
    const val EXTRA_DPI = "dpi"

    fun buildStartedIntent(
        width: Int,
        height: Int,
        viewWidth: Int,
        viewHeight: Int,
        dpi: Int,
        packageName: String? = null
    ): Intent = Intent(ACTION_PROXY_STARTED).apply {
        putExtra(EXTRA_WIDTH, width)
        putExtra(EXTRA_HEIGHT, height)
        putExtra(EXTRA_VIEW_WIDTH, viewWidth)
        putExtra(EXTRA_VIEW_HEIGHT, viewHeight)
        putExtra(EXTRA_DPI, dpi)
        if (!packageName.isNullOrBlank()) {
            setPackage(packageName)
        }
    }

    fun buildStoppedIntent(packageName: String? = null): Intent =
        Intent(ACTION_PROXY_STOPPED).apply {
            if (!packageName.isNullOrBlank()) {
                setPackage(packageName)
            }
        }

    internal fun sendStarted(
        context: Context,
        width: Int,
        height: Int,
        viewWidth: Int,
        viewHeight: Int,
        dpi: Int
    ) {
        val appCtx = context.applicationContext
        appCtx.sendBroadcast(
            buildStartedIntent(width, height, viewWidth, viewHeight, dpi, appCtx.packageName)
        )
    }

    internal fun sendStopped(context: Context) {
        val appCtx = context.applicationContext
        appCtx.sendBroadcast(buildStoppedIntent(appCtx.packageName))
    }
}
