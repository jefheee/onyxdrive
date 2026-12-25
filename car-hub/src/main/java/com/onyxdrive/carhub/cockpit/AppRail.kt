package com.onyxdrive.carhub.cockpit

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ExitToApp
import androidx.compose.material.icons.automirrored.rounded.ScreenShare
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.BatteryStd
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.LiveTv
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.SignalCellularAlt
import androidx.compose.material.icons.rounded.SignalWifiOff
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.onyxdrive.carhub.design.LocalCarGeometry
import com.onyxdrive.carhub.design.LocalOnyxPalette
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class CarDestination(
    val label: String,
    val contentDescription: String,
    val icon: ImageVector,
) {
    HOME("Cockpit", "Início e Cockpit", Icons.Rounded.Dashboard),
    YOUTUBE("YouTube", "Abrir YouTube", Icons.Rounded.PlayCircle),
    IPTV("TV Aberta", "Abrir TV Aberta IPTV", Icons.Rounded.LiveTv),
    BROWSER("Web", "Abrir Navegador e Streamings", Icons.Rounded.Language),
    MIRROR("Espelhar", "Espelhar Tela do Celular", Icons.AutoMirrored.Rounded.ScreenShare),
    SETTINGS("Ajustes", "Ajustes Rápidos", Icons.Rounded.Tune),
}

private enum class SignalType { WIFI, CELLULAR, OFFLINE }

/**
 * Left vertical automotive navigation rail (Coolwalk + CarPlay inspired) with live clock,
 * battery & signal status, primary hub destinations, and 1-tap return to Android Auto.
 */
@Composable
fun AppRail(
    selectedDestination: CarDestination,
    onSelectDestination: (CarDestination) -> Unit,
    onReturnToAndroidAuto: () -> Unit,
    isAudioOnlyActive: Boolean,
    modifier: Modifier = Modifier,
) {
    val palette = LocalOnyxPalette.current
    val geometry = LocalCarGeometry.current
    val context = LocalContext.current

    var clockText by remember { mutableStateOf(formatClockNow()) }
    var batteryPercent by remember { mutableIntStateOf(100) }
    var isCharging by remember { mutableStateOf(false) }
    var signalType by remember { mutableStateOf(readSignalType(context)) }

    LaunchedEffect(Unit) {
        while (true) {
            clockText = formatClockNow()
            signalType = readSignalType(context)
            val nowMs = System.currentTimeMillis()
            val delayToNextMinute = (60_000L - (nowMs % 60_000L)).coerceAtLeast(1_000L)
            delay(delayToNextMinute)
        }
    }

    DisposableEffect(context) {
        val filter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                if (intent == null) return
                val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
                if (level >= 0) {
                    batteryPercent = ((level * 100f) / scale).toInt().coerceIn(0, 100)
                }
                val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
                isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                    status == BatteryManager.BATTERY_STATUS_FULL
            }
        }
        val sticky = runCatching { context.registerReceiver(receiver, filter) }.getOrNull()
        sticky?.let { receiver.onReceive(context, it) }
        onDispose {
            runCatching { context.unregisterReceiver(receiver) }
        }
    }

    val railPadding = if (geometry.isCompact) 8.dp else 12.dp
    val navSpacing = if (geometry.isCompact) 6.dp else 10.dp

    Column(
        modifier = modifier
            .fillMaxHeight()
            .width(geometry.railWidth)
            .background(palette.railSurface)
            .drawBehind {
                drawLine(
                    color = palette.glassBorder,
                    start = Offset(size.width - 1f, 0f),
                    end = Offset(size.width - 1f, size.height),
                    strokeWidth = 1.dp.toPx(),
                )
            }
            .padding(horizontal = railPadding, vertical = if (geometry.isCompact) 10.dp else 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Status cluster: Clock + Battery + Signal
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = clockText,
                color = palette.textPrimary,
                style = TextStyle(
                    fontSize = if (geometry.isCompact) 16.sp else 19.sp,
                    fontWeight = FontWeight.ExtraBold,
                    fontFeatureSettings = "tnum",
                ),
                maxLines = 1,
            )
            Spacer(modifier = Modifier.height(4.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(
                    imageVector = when (signalType) {
                        SignalType.WIFI -> Icons.Rounded.Wifi
                        SignalType.CELLULAR -> Icons.Rounded.SignalCellularAlt
                        SignalType.OFFLINE -> Icons.Rounded.SignalWifiOff
                    },
                    contentDescription = "Sinal de rede",
                    tint = if (signalType == SignalType.OFFLINE) palette.warning else palette.textSecondary,
                    modifier = Modifier.size(13.dp),
                )
                Icon(
                    imageVector = if (isCharging) Icons.Rounded.BatteryChargingFull else Icons.Rounded.BatteryStd,
                    contentDescription = "Bateria",
                    tint = when {
                        isCharging -> palette.good
                        batteryPercent <= 18 -> palette.danger
                        else -> palette.textSecondary
                    },
                    modifier = Modifier.size(14.dp),
                )
                Text(
                    text = "$batteryPercent%",
                    color = palette.textSecondary,
                    style = TextStyle(
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontFeatureSettings = "tnum",
                    ),
                    maxLines = 1,
                )
            }
        }

        Spacer(modifier = Modifier.height(if (geometry.isCompact) 8.dp else 14.dp))

        // Primary Hub Navigation Rail Buttons
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(navSpacing, Alignment.CenterVertically),
        ) {
            CarDestination.entries.forEach { destination ->
                val selected = selectedDestination == destination
                RailNavButton(
                    icon = destination.icon,
                    label = destination.label,
                    contentDescription = destination.contentDescription,
                    selected = selected,
                    showBadgeDot = destination == CarDestination.SETTINGS && isAudioOnlyActive,
                    onClick = { onSelectDestination(destination) },
                )
            }
        }

        Spacer(modifier = Modifier.height(navSpacing))

        // Return to Android Auto button
        RailNavButton(
            icon = Icons.AutoMirrored.Rounded.ExitToApp,
            label = "Voltar AA",
            contentDescription = "Voltar ao Android Auto",
            selected = false,
            accentColor = palette.warning,
            onClick = onReturnToAndroidAuto,
        )
    }
}

@Composable
private fun RailNavButton(
    icon: ImageVector,
    label: String,
    contentDescription: String,
    selected: Boolean,
    onClick: () -> Unit,
    accentColor: Color? = null,
    showBadgeDot: Boolean = false,
) {
    val palette = LocalOnyxPalette.current
    val geometry = LocalCarGeometry.current
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()

    val shape = RoundedCornerShape(18.dp)
    val bgColor = when {
        selected -> palette.accent
        isFocused -> palette.surfaceElevated
        else -> Color.Transparent
    }
    val tintColor = when {
        selected -> palette.onAccent
        accentColor != null -> accentColor
        else -> palette.textSecondary
    }
    val borderColor = when {
        isFocused -> palette.accent
        selected -> Color.Transparent
        else -> Color.Transparent
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minWidth = geometry.minTouchTarget, minHeight = geometry.minTouchTarget)
            .clip(shape)
            .background(bgColor, shape)
            .border(width = if (isFocused) 2.dp else 0.dp, color = borderColor, shape = shape)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Tab,
                onClick = onClick,
            )
            .semantics { this.contentDescription = contentDescription }
            .padding(vertical = if (geometry.isCompact) 4.dp else 6.dp, horizontal = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tintColor,
                modifier = Modifier.size(if (geometry.isCompact) 24.dp else 26.dp),
            )
            if (!geometry.isCompact) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = label,
                    color = tintColor,
                    fontSize = 10.sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (showBadgeDot) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .size(8.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(palette.good)
            )
        }
    }
}

private fun formatClockNow(): String =
    SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())

private fun readSignalType(context: Context): SignalType = runCatching {
    val cm = context.getSystemService(ConnectivityManager::class.java) ?: return SignalType.OFFLINE
    val active = cm.activeNetwork ?: return SignalType.OFFLINE
    val caps = cm.getNetworkCapabilities(active) ?: return SignalType.OFFLINE
    when {
        caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> SignalType.WIFI
        caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> SignalType.CELLULAR
        else -> SignalType.OFFLINE
    }
}.getOrDefault(SignalType.OFFLINE)
