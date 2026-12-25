package com.onyxdrive.carhub.cockpit

import android.graphics.Bitmap
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AcUnit
import androidx.compose.material.icons.rounded.Air
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.LiveTv
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Thunderstorm
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.Umbrella
import androidx.compose.material.icons.rounded.WbCloudy
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.onyxdrive.carhub.ExternalMediaState
import com.onyxdrive.carhub.browser.BookmarkItem
import com.onyxdrive.carhub.design.CarTouchButton
import com.onyxdrive.carhub.design.DynamicPalette
import com.onyxdrive.carhub.design.LocalCarGeometry
import com.onyxdrive.carhub.design.LocalOnyxPalette
import com.onyxdrive.carhub.design.WavyProgressBar
import com.onyxdrive.carhub.design.onyxGlassCard
import com.onyxdrive.carhub.design.rememberDynamicAlbumAccent
import com.onyxdrive.carhub.media.CarPlaybackState
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Unified Now Playing card merging OnyxDrive's internal [CarPlaybackState] (IPTV / YouTube Audio)
 * with external Android MediaSessions (Spotify, YouTube Music, etc.) via [ExternalMediaState].
 */
@Composable
fun NowPlayingCard(
    internalPlayback: CarPlaybackState,
    externalMedia: ExternalMediaState?,
    notificationAccessEnabled: Boolean,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalOnyxPalette.current
    val geometry = LocalCarGeometry.current

    val useInternal = internalPlayback.isPlaying ||
        (internalPlayback.currentUrl != null && externalMedia == null)

    val title: String
    val subtitle: String
    val sourceBadge: String
    val isPlaying: Boolean
    val artwork: Bitmap?
    val isLiveStream: Boolean

    if (useInternal) {
        title = internalPlayback.title.ifBlank { "OnyxDrive Mídia" }
        subtitle = internalPlayback.subtitle.ifBlank {
            if (internalPlayback.isAudioOnly) "Modo Áudio em 2º Plano" else "AO VIVO"
        }
        sourceBadge = if (internalPlayback.isAudioOnly) "ÁUDIO" else "AO VIVO"
        isPlaying = internalPlayback.isPlaying
        artwork = null
        isLiveStream = true
    } else if (externalMedia != null) {
        title = externalMedia.title
        subtitle = listOf(externalMedia.artist, externalMedia.album)
            .filter { it.isNotBlank() }
            .joinToString(" · ")
            .ifBlank { externalMedia.appName }
        sourceBadge = externalMedia.appName.uppercase(Locale.getDefault())
        isPlaying = externalMedia.isPlaying
        artwork = externalMedia.artwork
        isLiveStream = externalMedia.durationMs <= 0L
    } else {
        title = "Nenhuma mídia ativa"
        subtitle = if (notificationAccessEnabled) {
            "Inicie Spotify, YouTube ou TV Aberta"
        } else {
            "Ative Acesso a Notificações p/ Spotify"
        }
        sourceBadge = "MÍDIA"
        isPlaying = false
        artwork = null
        isLiveStream = false
    }

    val dynamicAccent = rememberDynamicAlbumAccent(
        artwork = artwork,
        fallback = palette.accent,
        isNightMode = palette.isNight,
    )
    val onDynamicAccent = DynamicPalette.onAccentColor(dynamicAccent)

    var positionMs by remember(externalMedia?.title, externalMedia?.positionMs) {
        mutableLongStateOf(externalMedia?.currentPositionMs() ?: 0L)
    }

    LaunchedEffect(externalMedia, isPlaying, useInternal) {
        if (useInternal || externalMedia == null) return@LaunchedEffect
        while (true) {
            positionMs = externalMedia.currentPositionMs()
            if (!isPlaying) break
            delay(500L)
        }
    }

    val progressFraction = when {
        isLiveStream && isPlaying -> 1f
        !useInternal && externalMedia != null && externalMedia.durationMs > 0L ->
            (positionMs.toFloat() / externalMedia.durationMs.toFloat()).coerceIn(0f, 1f)
        else -> 0f
    }

    val playCorner by animateDpAsState(
        targetValue = if (isPlaying) 32.dp else 18.dp,
        animationSpec = spring(dampingRatio = 0.72f),
        label = "playCornerMorph",
    )

    Column(
        modifier = modifier
            .onyxGlassCard(
                palette = palette,
                cornerRadius = geometry.cardCornerRadius,
                accentTint = if (artwork != null || isPlaying) dynamicAccent else null,
            )
            .padding(geometry.cardPadding),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        // Header: Artwork + Track Metadata + Source Pill
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (geometry.isCompact) 12.dp else 16.dp),
        ) {
            val coverSize = if (geometry.isCompact) 64.dp else 84.dp
            Box(
                modifier = Modifier
                    .size(coverSize)
                    .clip(RoundedCornerShape(18.dp))
                    .background(dynamicAccent.copy(alpha = 0.18f))
                    .border(1.dp, palette.glassBorder, RoundedCornerShape(18.dp)),
                contentAlignment = Alignment.Center,
            ) {
                if (artwork != null && !artwork.isRecycled) {
                    Image(
                        bitmap = artwork.asImageBitmap(),
                        contentDescription = "Capa do álbum",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Icon(
                        imageVector = if (isPlaying) Icons.Rounded.GraphicEq else Icons.Rounded.MusicNote,
                        contentDescription = null,
                        tint = dynamicAccent,
                        modifier = Modifier.size(if (geometry.isCompact) 32.dp else 40.dp),
                    )
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(dynamicAccent.copy(alpha = 0.2f))
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = sourceBadge,
                        color = dynamicAccent,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    text = title,
                    color = palette.textPrimary,
                    fontSize = if (geometry.isCompact) 17.sp else 21.sp,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = subtitle,
                    color = palette.textSecondary,
                    fontSize = if (geometry.isCompact) 13.sp else 14.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        // Material You Expressive Wavy Progress Bar
        Column(modifier = Modifier.fillMaxWidth()) {
            WavyProgressBar(
                progress = progressFraction,
                isPlaying = isPlaying,
                activeColor = dynamicAccent,
                trackColor = palette.textSecondary.copy(alpha = 0.25f),
            )
            if (!geometry.isCompact && !useInternal && externalMedia != null && externalMedia.durationMs > 0L) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = formatMediaTime(positionMs),
                        color = palette.textSecondary,
                        style = TextStyle(fontSize = 11.sp, fontFeatureSettings = "tnum"),
                    )
                    Text(
                        text = formatMediaTime(externalMedia.durationMs),
                        color = palette.textSecondary,
                        style = TextStyle(fontSize = 11.sp, fontFeatureSettings = "tnum"),
                    )
                }
            }
        }

        // Ergonomic 56dp-64dp Transport Controls
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CarTouchButton(
                onClick = onPrevious,
                contentDescription = "Faixa anterior",
                containerColor = palette.surfaceElevated,
                minSize = geometry.minTouchTarget,
            ) {
                Icon(
                    imageVector = Icons.Rounded.SkipPrevious,
                    contentDescription = null,
                    tint = palette.textPrimary,
                    modifier = Modifier.size(28.dp),
                )
            }

            CarTouchButton(
                onClick = onPlayPause,
                contentDescription = if (isPlaying) "Pausar" else "Reproduzir",
                containerColor = dynamicAccent,
                cornerRadius = playCorner,
                minSize = geometry.minTouchTarget,
                modifier = Modifier.width(if (geometry.isCompact) 84.dp else 104.dp),
            ) {
                Icon(
                    imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDescription = null,
                    tint = onDynamicAccent,
                    modifier = Modifier.size(32.dp),
                )
            }

            CarTouchButton(
                onClick = onNext,
                contentDescription = "Próxima faixa",
                containerColor = palette.surfaceElevated,
                minSize = geometry.minTouchTarget,
            ) {
                Icon(
                    imageVector = Icons.Rounded.SkipNext,
                    contentDescription = null,
                    tint = palette.textPrimary,
                    modifier = Modifier.size(28.dp),
                )
            }
        }
    }
}

/**
 * Minimalist GPS Speedometer + Compass + Trip Timer card inspired by LiteDash & Coolwalk.
 */
@Composable
fun SpeedometerCard(
    telemetry: TelemetryState,
    onResetTrip: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalOnyxPalette.current
    val geometry = LocalCarGeometry.current

    val speedFraction = (telemetry.speedKmh / 160f).coerceIn(0f, 1f)
    val speedColor = when {
        telemetry.speedKmh >= 115 -> palette.danger
        telemetry.speedKmh >= 85 -> palette.warning
        else -> palette.accent
    }
    val trackArcColor = palette.textSecondary.copy(alpha = 0.18f)

    Column(
        modifier = modifier
            .onyxGlassCard(palette = palette, cornerRadius = geometry.cardCornerRadius)
            .padding(geometry.cardPadding),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        // Top header: Compass + GPS indicator
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(palette.surfaceElevated)
                    .padding(horizontal = 10.dp, vertical = 5.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Explore,
                    contentDescription = "Bússola",
                    tint = palette.accent,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = "${telemetry.cardinalDirection} · ${telemetry.bearingDegrees.roundToInt()}°",
                    color = palette.textPrimary,
                    style = TextStyle(
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        fontFeatureSettings = "tnum",
                    ),
                )
            }

            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(
                        if (telemetry.hasGpsFix) palette.good.copy(alpha = 0.18f)
                        else palette.surfaceElevated
                    )
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            ) {
                Text(
                    text = if (telemetry.hasGpsFix) "GPS OK" else "GPS",
                    color = if (telemetry.hasGpsFix) palette.good else palette.textSecondary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.ExtraBold,
                )
            }
        }

        // Center Speed Gauge Arc + Tabular Speed Numerals
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .drawWithCache {
                    val strokePx = if (geometry.isCompact) 10.dp.toPx() else 13.dp.toPx()
                    val diameter = minOf(size.width * 0.78f, size.height * 1.15f)
                    val topLeft = Offset(
                        x = (size.width - diameter) / 2f,
                        y = (size.height - diameter * 0.72f) / 2f,
                    )
                    val arcSize = Size(diameter, diameter)
                    onDrawBehind {
                        drawArc(
                            color = trackArcColor,
                            startAngle = 150f,
                            sweepAngle = 240f,
                            useCenter = false,
                            topLeft = topLeft,
                            size = arcSize,
                            style = Stroke(width = strokePx, cap = StrokeCap.Round),
                        )
                        if (speedFraction > 0.005f) {
                            drawArc(
                                brush = Brush.horizontalGradient(listOf(palette.good, speedColor)),
                                startAngle = 150f,
                                sweepAngle = 240f * speedFraction,
                                useCenter = false,
                                topLeft = topLeft,
                                size = arcSize,
                                style = Stroke(width = strokePx, cap = StrokeCap.Round),
                            )
                        }
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = telemetry.speedKmh.toString(),
                    color = palette.textPrimary,
                    style = TextStyle(
                        fontSize = if (geometry.isCompact) 42.sp else 56.sp,
                        fontWeight = FontWeight.Black,
                        fontFeatureSettings = "tnum",
                    ),
                    maxLines = 1,
                )
                Text(
                    text = "km/h",
                    color = palette.textSecondary,
                    fontSize = if (geometry.isCompact) 12.sp else 14.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }

        // Bottom Trip Timer & Distance (tap to reset)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(palette.surfaceElevated)
                .clickable(role = Role.Button, onClick = onResetTrip)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Timer,
                    contentDescription = "Tempo de viagem",
                    tint = palette.accent,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = formatTripDuration(telemetry.tripDurationSeconds),
                    color = palette.textPrimary,
                    style = TextStyle(
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        fontFeatureSettings = "tnum",
                    ),
                )
            }
            Text(
                text = String.format(Locale.getDefault(), "%.1f km", telemetry.tripDistanceKm),
                color = palette.textSecondary,
                style = TextStyle(
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFeatureSettings = "tnum",
                ),
            )
        }
    }
}

/**
 * Open-Meteo real-time local weather card with offline cache fallback and rain forecast pill.
 */
@Composable
fun WeatherCard(
    weatherState: WeatherUiState,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalOnyxPalette.current
    val geometry = LocalCarGeometry.current
    val snapshot = weatherState.snapshot

    Column(
        modifier = modifier
            .onyxGlassCard(palette = palette, cornerRadius = geometry.cardCornerRadius)
            .clickable(role = Role.Button, onClick = onRefresh)
            .padding(geometry.cardPadding),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        if (snapshot != null) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        imageVector = weatherIconForCode(snapshot.weatherCode),
                        contentDescription = snapshot.conditionLabelPtBr(),
                        tint = weatherTintForCode(snapshot.weatherCode, palette.accent, palette.warning),
                        modifier = Modifier.size(if (geometry.isCompact) 32.dp else 40.dp),
                    )
                    Text(
                        text = "${snapshot.tempC.roundToInt()}°",
                        color = palette.textPrimary,
                        style = TextStyle(
                            fontSize = if (geometry.isCompact) 30.sp else 38.sp,
                            fontWeight = FontWeight.ExtraBold,
                            fontFeatureSettings = "tnum",
                        ),
                    )
                }

                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = snapshot.conditionLabelPtBr(),
                        color = palette.textPrimary,
                        fontSize = if (geometry.isCompact) 13.sp else 15.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "Máx ${snapshot.highC.roundToInt()}° · Mín ${snapshot.lowC.roundToInt()}°",
                        color = palette.textSecondary,
                        style = TextStyle(fontSize = 12.sp, fontFeatureSettings = "tnum"),
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Air,
                        contentDescription = "Vento",
                        tint = palette.textSecondary,
                        modifier = Modifier.size(15.dp),
                    )
                    Text(
                        text = "${snapshot.windKmh.roundToInt()} km/h",
                        color = palette.textSecondary,
                        style = TextStyle(fontSize = 12.sp, fontFeatureSettings = "tnum"),
                    )
                }

                val rainStart = snapshot.rainFromMs
                if (rainStart != null) {
                    val hourLabel = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(rainStart))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(palette.accent.copy(alpha = 0.16f))
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Umbrella,
                            contentDescription = "Previsão de chuva",
                            tint = palette.accent,
                            modifier = Modifier.size(13.dp),
                        )
                        Text(
                            text = "Chuva ~$hourLabel",
                            color = palette.accent,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                } else {
                    Text(
                        text = weatherState.errorMessage ?: if (snapshot.isFromCache) "Cache local" else "Open-Meteo",
                        color = palette.textSecondary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        } else {
            Row(
                modifier = Modifier.fillMaxSize(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Clima Local",
                        color = palette.textPrimary,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = weatherState.errorMessage
                            ?: if (weatherState.isLoading) "Atualizando Open-Meteo…" else "Toque para atualizar",
                        color = palette.textSecondary,
                        fontSize = 12.sp,
                        maxLines = 2,
                    )
                }
                Icon(
                    imageVector = Icons.Rounded.Refresh,
                    contentDescription = "Atualizar clima",
                    tint = palette.accent,
                    modifier = Modifier.size(26.dp),
                )
            }
        }
    }
}

data class CockpitShortcut(
    val id: String,
    val title: String,
    val badge: String,
    val accentColor: Color,
    val icon: ImageVector? = null,
    val url: String? = null,
    val destination: CarDestination = CarDestination.BROWSER,
)

/**
 * Quick Shortcuts Grid combining core automotive entertainment apps (YouTube, TV Aberta,
 * Netflix, Globoplay, Prime Video, Twitch) with user-saved [BookmarkItem] entries.
 */
@Composable
fun QuickShortcutsGrid(
    bookmarks: List<BookmarkItem>,
    onShortcutSelected: (CockpitShortcut) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalOnyxPalette.current
    val geometry = LocalCarGeometry.current

    val shortcuts = remember(bookmarks) {
        buildShortcutsList(bookmarks)
    }

    Column(
        modifier = modifier
            .onyxGlassCard(palette = palette, cornerRadius = geometry.cardCornerRadius)
            .padding(geometry.cardPadding),
        verticalArrangement = Arrangement.spacedBy(if (geometry.isCompact) 8.dp else 12.dp),
    ) {
        Text(
            text = "Atalhos Rápidos",
            color = palette.textSecondary,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.6.sp,
        )

        LazyVerticalGrid(
            columns = GridCells.Fixed(3),
            modifier = Modifier.fillMaxSize(),
            horizontalArrangement = Arrangement.spacedBy(if (geometry.isCompact) 8.dp else 12.dp),
            verticalArrangement = Arrangement.spacedBy(if (geometry.isCompact) 8.dp else 12.dp),
        ) {
            items(shortcuts, key = { it.id }) { item ->
                ShortcutTile(
                    shortcut = item,
                    onClick = { onShortcutSelected(item) },
                )
            }
        }
    }
}

@Composable
private fun ShortcutTile(
    shortcut: CockpitShortcut,
    onClick: () -> Unit,
) {
    val palette = LocalOnyxPalette.current
    val geometry = LocalCarGeometry.current
    val shape = RoundedCornerShape(18.dp)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = geometry.minTouchTarget)
            .clip(shape)
            .background(palette.surfaceElevated)
            .border(1.dp, palette.glassBorder, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = if (geometry.isCompact) 8.dp else 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (geometry.isCompact) 8.dp else 10.dp),
    ) {
        Box(
            modifier = Modifier
                .size(if (geometry.isCompact) 34.dp else 40.dp)
                .clip(CircleShape)
                .background(shortcut.accentColor),
            contentAlignment = Alignment.Center,
        ) {
            if (shortcut.icon != null) {
                Icon(
                    imageVector = shortcut.icon,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(20.dp),
                )
            } else {
                Text(
                    text = shortcut.badge.take(2).uppercase(Locale.getDefault()),
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Black,
                )
            }
        }

        Text(
            text = shortcut.title,
            color = palette.textPrimary,
            fontSize = if (geometry.isCompact) 12.sp else 14.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun buildShortcutsList(bookmarks: List<BookmarkItem>): List<CockpitShortcut> {
    val base = mutableListOf(
        CockpitShortcut(
            id = "builtin_youtube",
            title = "YouTube",
            badge = "YT",
            accentColor = Color(0xFFFF1F3D),
            icon = Icons.Rounded.PlayCircle,
            destination = CarDestination.YOUTUBE,
        ),
        CockpitShortcut(
            id = "builtin_iptv",
            title = "TV Aberta",
            badge = "TV",
            accentColor = Color(0xFF00A87E),
            icon = Icons.Rounded.LiveTv,
            destination = CarDestination.IPTV,
        ),
        CockpitShortcut(
            id = "builtin_netflix",
            title = "Netflix",
            badge = "N",
            accentColor = Color(0xFFE50914),
            url = "https://www.netflix.com",
        ),
        CockpitShortcut(
            id = "builtin_globoplay",
            title = "Globoplay",
            badge = "GP",
            accentColor = Color(0xFFFF4D29),
            url = "https://globoplay.globo.com",
        ),
        CockpitShortcut(
            id = "builtin_prime",
            title = "Prime Video",
            badge = "PV",
            accentColor = Color(0xFF00A8E1),
            url = "https://www.primevideo.com",
        ),
        CockpitShortcut(
            id = "builtin_twitch",
            title = "Twitch",
            badge = "TW",
            accentColor = Color(0xFF9146FF),
            url = "https://m.twitch.tv",
        ),
    )

    val existingTitles = base.map { it.title.lowercase(Locale.getDefault()) }.toMutableSet()
    bookmarks.forEach { bm ->
        val normalized = bm.title.trim().lowercase(Locale.getDefault())
        if (normalized.isNotBlank() && existingTitles.add(normalized)) {
            base.add(
                CockpitShortcut(
                    id = "bm_${bm.id}",
                    title = bm.title,
                    badge = bm.iconLabel.ifBlank { bm.title.take(2) },
                    accentColor = Color(bm.accentColorHex),
                    url = bm.url,
                    destination = CarDestination.BROWSER,
                )
            )
        }
    }
    return base
}

private fun weatherIconForCode(code: Int): ImageVector = when (code) {
    0, 1 -> Icons.Rounded.WbSunny
    2 -> Icons.Rounded.WbCloudy
    3, 45, 48 -> Icons.Rounded.Cloud
    51, 53, 55, 56, 57, 61, 63, 65, 66, 67, 80, 81, 82 -> Icons.Rounded.Umbrella
    71, 73, 75, 77, 85, 86 -> Icons.Rounded.AcUnit
    95, 96, 99 -> Icons.Rounded.Thunderstorm
    else -> Icons.Rounded.WbCloudy
}

private fun weatherTintForCode(code: Int, accent: Color, warning: Color): Color = when (code) {
    0, 1 -> warning
    95, 96, 99 -> warning
    else -> accent
}

private fun formatMediaTime(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val min = totalSec / 60L
    val sec = totalSec % 60L
    return String.format(Locale.US, "%d:%02d", min, sec)
}
