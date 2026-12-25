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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ExitToApp
import androidx.compose.material.icons.automirrored.rounded.ScreenShare
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.BatteryStd
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LiveTv
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.SignalCellularAlt
import androidx.compose.material.icons.rounded.SignalWifiOff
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.onyxdrive.carhub.design.AdaptiveGeometry
import com.onyxdrive.carhub.design.LocalCarGeometry
import com.onyxdrive.carhub.design.LocalOnyxPalette
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Fixed 4-destination primary navigation model for the Chevrolet Onix Plus LTZ CarHub rail.
 */
enum class CarDestination(
    val label: String,
    val contentDescription: String,
    val icon: ImageVector,
) {
    HOME("Início", "Início", Icons.Rounded.Home),
    YOUTUBE("YouTube", "Abrir YouTube", Icons.Rounded.PlayCircle),
    TV_WEB("TV & Web", "Abrir TV Aberta, Pluto TV e Web", Icons.Rounded.LiveTv),
    MIRROR("Espelhar", "Espelhar Tela do Celular", Icons.AutoMirrored.Rounded.ScreenShare),
}

private enum class SignalType { WIFI, CELLULAR, OFFLINE }

/**
 * Fixed, zero-scroll Chevrolet Onix Plus LTZ OEM navigation rail:
 * - Top: subtle Chevy Gold brand mark, live clock, and compact battery/network status.
 * - Center: exactly 4 proportional navigation items filling available height cleanly.
 * - Bottom: fixed 1-tap return button to Android Auto.
 */
@Composable
fun AppRail(
    selectedDestination: CarDestination,
    onSelectDestination: (CarDestination) -> Unit,
    onReturnToAndroidAuto: () -> Unit,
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

    val horizontalPad = if (geometry.isCompact) 7.dp else 9.dp
    val verticalPad = if (geometry.isCompact) 10.dp else 14.dp
    val navGap = if (geometry.isCompact) 6.dp else 8.dp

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
            .padding(horizontal = horizontalPad, vertical = verticalPad),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Subtle Chevrolet Gold LTZ micro-accent brand signature
        Box(
            modifier = Modifier
                .width(22.dp)
                .height(2.5.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(palette.chevyGold),
        )

        Spacer(modifier = Modifier.height(6.dp))

        // Top Status Cluster: Clock + Compact Network & Battery
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = clockText,
                color = palette.textPrimary,
                style = TextStyle(
                    fontSize = if (geometry.isCompact) 16.sp else 18.sp,
                    fontWeight = FontWeight.ExtraBold,
                    fontFeatureSettings = "tnum",
                ),
                maxLines = 1,
                softWrap = false,
            )
            Spacer(modifier = Modifier.height(3.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Icon(
                    imageVector = when (signalType) {
                        SignalType.WIFI -> Icons.Rounded.Wifi
                        SignalType.CELLULAR -> Icons.Rounded.SignalCellularAlt
                        SignalType.OFFLINE -> Icons.Rounded.SignalWifiOff
                    },
                    contentDescription = "Rede",
                    tint = if (signalType == SignalType.OFFLINE) palette.warning else palette.textSecondary,
                    modifier = Modifier.size(12.dp),
                )
                Icon(
                    imageVector = if (isCharging) Icons.Rounded.BatteryChargingFull else Icons.Rounded.BatteryStd,
                    contentDescription = "Bateria",
                    tint = when {
                        isCharging -> palette.good
                        batteryPercent <= 18 -> palette.danger
                        else -> palette.textSecondary
                    },
                    modifier = Modifier.size(13.dp),
                )
                Text(
                    text = "$batteryPercent%",
                    color = palette.textSecondary,
                    style = TextStyle(
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontFeatureSettings = "tnum",
                    ),
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }

        Spacer(modifier = Modifier.height(if (geometry.isCompact) 8.dp else 12.dp))

        // Fixed Non-Scrolling Proportional 4-Item Navigation Cluster
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(navGap),
        ) {
            CarDestination.entries.forEach { destination ->
                val selected = selectedDestination == destination
                RailNavItem(
                    icon = destination.icon,
                    label = destination.label,
                    contentDescription = destination.contentDescription,
                    selected = selected,
                    onClick = { onSelectDestination(destination) },
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                )
            }
        }

        Spacer(modifier = Modifier.height(navGap))

        // Fixed Footer: Compact 1-tap Android Auto Return Button
        AndroidAutoReturnButton(
            onClick = onReturnToAndroidAuto,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun RailNavItem(
    icon: ImageVector,
    label: String,
    contentDescription: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalOnyxPalette.current
    val geometry = LocalCarGeometry.current
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()

    val shape = RoundedCornerShape(AdaptiveGeometry.DefaultButtonCornerRadius)
    val bgColor = when {
        selected -> palette.accentContainer
        isFocused -> palette.surfaceElevated
        else -> Color.Transparent
    }
    val borderColor = when {
        isFocused -> palette.accentHighlight
        selected -> palette.accent.copy(alpha = 0.72f)
        else -> Color.Transparent
    }
    val iconTint = when {
        selected -> if (palette.isNight) palette.accentHighlight else palette.accent
        else -> palette.textSecondary
    }
    val textTint = when {
        selected -> palette.textPrimary
        else -> palette.textSecondary
    }

    Box(
        modifier = modifier
            .defaultMinSize(minWidth = geometry.minTouchTarget, minHeight = geometry.minTouchTarget)
            .clip(shape)
            .background(bgColor, shape)
            .border(width = if (selected || isFocused) 1.dp else 0.dp, color = borderColor, shape = shape)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Tab,
                onClick = onClick,
            )
            .semantics { this.contentDescription = contentDescription }
            .padding(horizontal = 4.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .width(3.dp)
                    .height(26.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(palette.accent),
            )
        }

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(if (geometry.isCompact) 22.dp else 24.dp),
            )
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = label,
                color = textTint,
                fontSize = if (geometry.isCompact) 10.sp else 11.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                textAlign = TextAlign.Center,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

@Composable
private fun AndroidAutoReturnButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalOnyxPalette.current
    val geometry = LocalCarGeometry.current
    val shape = RoundedCornerShape(AdaptiveGeometry.DefaultButtonCornerRadius)

    Box(
        modifier = modifier
            .defaultMinSize(minWidth = geometry.minTouchTarget, minHeight = geometry.minTouchTarget)
            .clip(shape)
            .background(palette.surfaceElevated, shape)
            .border(1.dp, palette.borderElevated, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = "Voltar ao Android Auto" }
            .padding(horizontal = 4.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.ExitToApp,
                contentDescription = null,
                tint = palette.accent,
                modifier = Modifier.size(20.dp),
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = "Auto",
                color = palette.textPrimary,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                softWrap = false,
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
