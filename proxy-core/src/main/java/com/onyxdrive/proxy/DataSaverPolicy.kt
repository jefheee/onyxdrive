package com.onyxdrive.proxy

import android.annotation.SuppressLint
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.annotation.VisibleForTesting

/**
 * Mobile data saver presets capping streaming video resolution and bitrate when on cellular.
 */
enum class DataSaverLevel(
    val maxWidth: Int,
    val maxHeight: Int,
    val maxBitrateBps: Int,
    val label: String
) {
    OFF(Int.MAX_VALUE, Int.MAX_VALUE, Int.MAX_VALUE, "Desligado"),
    BALANCED(1280, 720, 2_000_000, "Equilibrado (720p)"),
    MAX(854, 480, 1_200_000, "Máximo (480p)")
}

/**
 * Resolves adaptive video/audio streaming constraints based on the active network transport
 * (`TRANSPORT_CELLULAR` vs `TRANSPORT_WIFI`), user data-saver settings, and audio-only playback.
 */
object DataSaverPolicy {

    data class StreamConstraints(
        val maxVideoWidth: Int,
        val maxVideoHeight: Int,
        val maxVideoBitrateBps: Int,
        val disableVideoTrack: Boolean,
        val youtubeQualityHint: String,
        val isMeteredCellular: Boolean
    )

    internal interface NetworkInspector {
        fun isOnCellular(context: Context): Boolean
    }

    private object AndroidNetworkInspector : NetworkInspector {
        @SuppressLint("MissingPermission")
        override fun isOnCellular(context: Context): Boolean = runCatching {
            val appCtx = context.applicationContext ?: context
            val cm = appCtx.getSystemService(ConnectivityManager::class.java)
                ?: return@runCatching false
            val activeNetwork = cm.activeNetwork ?: return@runCatching false
            val capabilities = cm.getNetworkCapabilities(activeNetwork)
                ?: return@runCatching false
            classifyTransport(
                hasCellular = capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR),
                hasWifi = capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI),
                hasEthernet = capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
            )
        }.getOrDefault(false)
    }

    @VisibleForTesting
    internal var networkInspector: NetworkInspector = AndroidNetworkInspector

    @VisibleForTesting
    internal fun resetForTesting() {
        networkInspector = AndroidNetworkInspector
    }

    internal fun classifyTransport(
        hasCellular: Boolean,
        hasWifi: Boolean,
        hasEthernet: Boolean = false
    ): Boolean = hasCellular && !hasWifi && !hasEthernet

    /**
     * Resolves video resolution/bitrate caps, video track disable flag, and YouTube quality hint.
     */
    fun resolve(
        isCellular: Boolean,
        dataSaverEnabled: Boolean,
        level: DataSaverLevel,
        isAudioOnly: Boolean,
        audioOnlyDisablesVideo: Boolean = true
    ): StreamConstraints {
        val disableVideoTrack = isAudioOnly && audioOnlyDisablesVideo
        val effectiveLevel = if (isCellular && dataSaverEnabled) level else DataSaverLevel.OFF
        val youtubeQualityHint = when {
            disableVideoTrack -> "tiny"
            effectiveLevel == DataSaverLevel.MAX -> "medium"
            effectiveLevel == DataSaverLevel.BALANCED -> "hd720"
            else -> "auto"
        }
        return StreamConstraints(
            maxVideoWidth = effectiveLevel.maxWidth,
            maxVideoHeight = effectiveLevel.maxHeight,
            maxVideoBitrateBps = effectiveLevel.maxBitrateBps,
            disableVideoTrack = disableVideoTrack,
            youtubeQualityHint = youtubeQualityHint,
            isMeteredCellular = isCellular
        )
    }

    /**
     * Returns `true` when the active internet network uses cellular (`TRANSPORT_CELLULAR`)
     * rather than Wi-Fi (`TRANSPORT_WIFI`) or Ethernet.
     */
    fun isOnCellular(context: Context): Boolean = networkInspector.isOnCellular(context)
}
