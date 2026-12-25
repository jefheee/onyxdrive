package com.onyxdrive.carhub.cockpit

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AcUnit
import androidx.compose.material.icons.rounded.BrightnessAuto
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.DataSaverOn
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.LiveTv
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Thunderstorm
import androidx.compose.material.icons.rounded.Umbrella
import androidx.compose.material.icons.rounded.WbCloudy
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.onyxdrive.carhub.ExternalMediaState
import com.onyxdrive.carhub.design.AdaptiveGeometry
import com.onyxdrive.carhub.design.CarTouchButton
import com.onyxdrive.carhub.design.DynamicPalette
import com.onyxdrive.carhub.design.LocalCarGeometry
import com.onyxdrive.carhub.design.LocalOnyxPalette
import com.onyxdrive.carhub.design.OnyxProgressBar
import com.onyxdrive.carhub.design.ThemeMode
import com.onyxdrive.carhub.design.onyxGlassCard
import com.onyxdrive.carhub.design.rememberDynamicAlbumAccent
import com.onyxdrive.carhub.iptv.TvWebTab
import com.onyxdrive.carhub.media.CarPlaybackState
import com.onyxdrive.carhub.media.PlaybackSource
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Persisted reference to the most recently played video or TV channel for 1-tap resume.
 */
data class LastMediaEntry(
    val title: String,
    val url: String,
    val destination: CarDestination,
    val tvWebTab: TvWebTab? = null,
)

/**
 * Fixed 2x3 direct-access destination identifiers for the Cockpit home grid.
 */
enum class DirectAccessApp(
    val title: String,
    val destination: CarDestination,
    val tvWebTab: TvWebTab? = null,
    val webUrl: String? = null,
) {
    YOUTUBE("YouTube", CarDestination.YOUTUBE),
    TV_ABERTA("TV Aberta", CarDestination.TV_WEB, TvWebTab.TV_ABERTA),
    PLUTO_TV("Pluto TV", CarDestination.TV_WEB, TvWebTab.PLUTO_TV),
    GLOBOPLAY("Globoplay", CarDestination.TV_WEB, TvWebTab.WEB_STREAMINGS, "https://globoplay.globo.com"),
    NETFLIX("Netflix", CarDestination.TV_WEB, TvWebTab.WEB_STREAMINGS, "https://www.netflix.com"),
    ESPELHAR("Espelhar", CarDestination.MIRROR),
}

/**
 * Refined Chevrolet Onix Plus LTZ Now Playing card.
 * Merges internal ExoPlayer streams (IPTV / YouTube Audio) and external Android MediaSessions
 * (Spotify, YouTube Music, etc.) with crisp album/channel art, 1-line title/artist, thin OEM
 * progress bar, and big 56.dp transport controls.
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
    val statusBadge: String?
    val isLiveBadge: Boolean
    val isPlaying: Boolean
    val artwork: Bitmap?
    val isLiveStream: Boolean

    if (useInternal) {
        val isYouTubeAudio = internalPlayback.source == PlaybackSource.YOUTUBE_AUDIO || internalPlayback.isAudioOnly
        title = internalPlayback.title.ifBlank {
            if (isYouTubeAudio) "YouTube Áudio" else "TV Aberta"
        }
        subtitle = internalPlayback.subtitle.ifBlank {
            if (isYouTubeAudio) "Modo Áudio em 2º plano" else "TV Aberta"
        }
        statusBadge = if (isYouTubeAudio) "YOUTUBE ÁUDIO" else "AO VIVO"
        isLiveBadge = !isYouTubeAudio && internalPlayback.source == PlaybackSource.IPTV
        isPlaying = internalPlayback.isPlaying
        artwork = null
        isLiveStream = !isYouTubeAudio
    } else if (externalMedia != null) {
        title = externalMedia.title
        subtitle = listOf(externalMedia.artist, externalMedia.album)
            .filter { it.isNotBlank() }
            .joinToString(" · ")
            .ifBlank { externalMedia.appName }
        statusBadge = externalMedia.appName.uppercase(Locale.getDefault()).takeIf { it.isNotBlank() }
        isLiveBadge = false
        isPlaying = externalMedia.isPlaying
        artwork = externalMedia.artwork
        isLiveStream = externalMedia.durationMs <= 0L
    } else {
        title = "Pronto para reproduzir"
        subtitle = if (notificationAccessEnabled) {
            "Spotify, YouTube ou TV Aberta"
        } else {
            "Escolha um app abaixo para iniciar"
        }
        statusBadge = null
        isLiveBadge = false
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

    Column(
        modifier = modifier
            .onyxGlassCard(
                palette = palette,
                cornerRadius = geometry.cardCornerRadius,
                accentTint = if (artwork != null && isPlaying) dynamicAccent else null,
            )
            .padding(geometry.cardPadding),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        // Artwork + 1-line title / 1-line artist + optional active source badge
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (geometry.isCompact) 12.dp else 14.dp),
        ) {
            val coverSize = if (geometry.isCompact) 56.dp else 68.dp
            val coverShape = RoundedCornerShape(AdaptiveGeometry.DefaultButtonCornerRadius)
            Box(
                modifier = Modifier
                    .size(coverSize)
                    .clip(coverShape)
                    .background(palette.surfaceElevated)
                    .border(1.dp, palette.borderElevated, coverShape),
                contentAlignment = Alignment.Center,
            ) {
                if (artwork != null && !artwork.isRecycled) {
                    Image(
                        bitmap = artwork.asImageBitmap(),
                        contentDescription = "Capa da mídia",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    val icon = when {
                        useInternal && (internalPlayback.source == PlaybackSource.YOUTUBE_AUDIO || internalPlayback.isAudioOnly) -> Icons.Rounded.Headphones
                        useInternal && internalPlayback.source == PlaybackSource.IPTV -> Icons.Rounded.LiveTv
                        isPlaying -> Icons.Rounded.GraphicEq
                        else -> Icons.Rounded.MusicNote
                    }
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = dynamicAccent,
                        modifier = Modifier.size(if (geometry.isCompact) 28.dp else 32.dp),
                    )
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                if (!statusBadge.isNullOrBlank()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        if (isLiveBadge) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(palette.liveRed),
                            )
                        }
                        Text(
                            text = statusBadge,
                            color = if (isLiveBadge) palette.danger else dynamicAccent,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = 0.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Text(
                    text = title,
                    color = palette.textPrimary,
                    fontSize = if (geometry.isCompact) 16.sp else 19.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = subtitle,
                    color = palette.textSecondary,
                    fontSize = if (geometry.isCompact) 12.sp else 14.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        // Thin OEM Progress Bar
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            OnyxProgressBar(
                progress = progressFraction,
                activeColor = if (isLiveBadge && isPlaying) palette.liveRed else dynamicAccent,
                trackColor = palette.borderElevated,
                height = 4.dp,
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

        // Big Previous / Play-Pause / Next Controls (>= 56.dp targets)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CarTouchButton(
                onClick = onPrevious,
                contentDescription = "Anterior",
                containerColor = palette.surfaceElevated,
                cornerRadius = AdaptiveGeometry.DefaultButtonCornerRadius,
                minSize = geometry.minTouchTarget,
                modifier = Modifier.weight(1f),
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
                cornerRadius = AdaptiveGeometry.DefaultButtonCornerRadius,
                minSize = geometry.minTouchTarget,
                modifier = Modifier.weight(1.35f),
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
                contentDescription = "Próxima",
                containerColor = palette.surfaceElevated,
                cornerRadius = AdaptiveGeometry.DefaultButtonCornerRadius,
                minSize = geometry.minTouchTarget,
                modifier = Modifier.weight(1f),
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
 * Fixed, zero-scroll 2x3 Direct Access Grid with dedicated crisp vector icons
 * (`YouTube`, `TV Aberta`, `Pluto TV`, `Globoplay`, `Netflix`, `Espelhar`) and 100% readable labels.
 */
@Composable
fun DirectAccessGrid(
    onAppSelected: (DirectAccessApp) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalOnyxPalette.current
    val geometry = LocalCarGeometry.current
    val tileGap = if (geometry.isCompact) 8.dp else 10.dp

    val topRow = remember {
        listOf(DirectAccessApp.YOUTUBE, DirectAccessApp.TV_ABERTA, DirectAccessApp.PLUTO_TV)
    }
    val bottomRow = remember {
        listOf(DirectAccessApp.GLOBOPLAY, DirectAccessApp.NETFLIX, DirectAccessApp.ESPELHAR)
    }

    Column(
        modifier = modifier
            .onyxGlassCard(palette = palette, cornerRadius = geometry.cardCornerRadius)
            .padding(geometry.cardPadding),
        verticalArrangement = Arrangement.spacedBy(tileGap),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            horizontalArrangement = Arrangement.spacedBy(tileGap),
        ) {
            topRow.forEach { app ->
                DirectAccessTile(
                    app = app,
                    onClick = { onAppSelected(app) },
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            horizontalArrangement = Arrangement.spacedBy(tileGap),
        ) {
            bottomRow.forEach { app ->
                DirectAccessTile(
                    app = app,
                    onClick = { onAppSelected(app) },
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                )
            }
        }
    }
}

@Composable
private fun DirectAccessTile(
    app: DirectAccessApp,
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
            .semantics { contentDescription = app.title }
            .padding(horizontal = 6.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(if (geometry.isCompact) 5.dp else 7.dp, Alignment.CenterVertically),
        ) {
            DirectAccessVectorBadge(
                app = app,
                sizeDp = if (geometry.isCompact) 34 else 40,
            )
            Text(
                text = app.title,
                color = palette.textPrimary,
                fontSize = if (geometry.isCompact) 12.sp else 13.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

/**
 * Dedicated crisp vector icon badges for each Direct Access destination (NO generic letter circles).
 */
@Composable
private fun DirectAccessVectorBadge(
    app: DirectAccessApp,
    sizeDp: Int,
) {
    val shape = RoundedCornerShape(11.dp)
    Box(
        modifier = Modifier
            .size(sizeDp.dp)
            .clip(shape),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            when (app) {
                DirectAccessApp.YOUTUBE -> {
                    drawRoundRect(
                        color = Color(0xFFDC2626),
                        cornerRadius = CornerRadius(w * 0.26f, h * 0.26f),
                    )
                    // Play triangle
                    val tri = Path().apply {
                        moveTo(w * 0.40f, h * 0.30f)
                        lineTo(w * 0.72f, h * 0.50f)
                        lineTo(w * 0.40f, h * 0.70f)
                        close()
                    }
                    drawPath(tri, Color.White)
                }

                DirectAccessApp.TV_ABERTA -> {
                    drawRoundRect(
                        brush = Brush.linearGradient(listOf(Color(0xFF0D9488), Color(0xFF0F766E))),
                        cornerRadius = CornerRadius(w * 0.26f, h * 0.26f),
                    )
                    val stroke = Stroke(width = w * 0.07f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                    // Antenna lines
                    drawLine(Color.White, Offset(w * 0.36f, h * 0.22f), Offset(w * 0.50f, h * 0.35f), w * 0.065f, StrokeCap.Round)
                    drawLine(Color.White, Offset(w * 0.64f, h * 0.22f), Offset(w * 0.50f, h * 0.35f), w * 0.065f, StrokeCap.Round)
                    // TV screen frame
                    drawRoundRect(
                        color = Color.White,
                        topLeft = Offset(w * 0.22f, h * 0.36f),
                        size = Size(w * 0.56f, h * 0.40f),
                        cornerRadius = CornerRadius(w * 0.08f, h * 0.08f),
                        style = stroke,
                    )
                    // Live broadcast dot
                    drawCircle(Color(0xFFEF4444), radius = w * 0.065f, center = Offset(w * 0.65f, h * 0.49f))
                }

                DirectAccessApp.PLUTO_TV -> {
                    drawRoundRect(
                        brush = Brush.linearGradient(listOf(Color(0xFF1D1E2C), Color(0xFF2B2D42))),
                        cornerRadius = CornerRadius(w * 0.26f, h * 0.26f),
                    )
                    // Multi-color Pluto orbital rings + play core
                    drawCircle(
                        color = Color(0xFFFACC15),
                        radius = w * 0.31f,
                        center = Offset(w * 0.50f, h * 0.50f),
                        style = Stroke(width = w * 0.075f),
                    )
                    drawCircle(
                        color = Color(0xFF38BDF8),
                        radius = w * 0.19f,
                        center = Offset(w * 0.50f, h * 0.50f),
                        style = Stroke(width = w * 0.065f),
                    )
                    drawCircle(
                        color = Color(0xFFEF4444),
                        radius = w * 0.075f,
                        center = Offset(w * 0.50f, h * 0.50f),
                    )
                }

                DirectAccessApp.GLOBOPLAY -> {
                    drawRoundRect(
                        brush = Brush.linearGradient(listOf(Color(0xFFFB5607), Color(0xFFEF233C))),
                        cornerRadius = CornerRadius(w * 0.26f, h * 0.26f),
                    )
                    // Outer broadcast ring + crisp play triangle
                    drawCircle(
                        color = Color.White.copy(alpha = 0.92f),
                        radius = w * 0.31f,
                        center = Offset(w * 0.50f, h * 0.50f),
                        style = Stroke(width = w * 0.065f),
                    )
                    val play = Path().apply {
                        moveTo(w * 0.43f, h * 0.35f)
                        lineTo(w * 0.66f, h * 0.50f)
                        lineTo(w * 0.43f, h * 0.65f)
                        close()
                    }
                    drawPath(play, Color.White)
                }

                DirectAccessApp.NETFLIX -> {
                    drawRoundRect(
                        color = Color(0xFF141414),
                        cornerRadius = CornerRadius(w * 0.26f, h * 0.26f),
                    )
                    // Stylized 3-segment crimson ribbon vector
                    val leftBar = Path().apply {
                        moveTo(w * 0.29f, h * 0.22f)
                        lineTo(w * 0.41f, h * 0.22f)
                        lineTo(w * 0.41f, h * 0.78f)
                        lineTo(w * 0.29f, h * 0.78f)
                        close()
                    }
                    val rightBar = Path().apply {
                        moveTo(w * 0.59f, h * 0.22f)
                        lineTo(w * 0.71f, h * 0.22f)
                        lineTo(w * 0.71f, h * 0.78f)
                        lineTo(w * 0.59f, h * 0.78f)
                        close()
                    }
                    val diagRibbon = Path().apply {
                        moveTo(w * 0.29f, h * 0.22f)
                        lineTo(w * 0.42f, h * 0.22f)
                        lineTo(w * 0.71f, h * 0.78f)
                        lineTo(w * 0.58f, h * 0.78f)
                        close()
                    }
                    drawPath(leftBar, Color(0xFFB91C1C))
                    drawPath(rightBar, Color(0xFFB91C1C))
                    drawPath(diagRibbon, Color(0xFFE50914))
                }

                DirectAccessApp.ESPELHAR -> {
                    drawRoundRect(
                        brush = Brush.linearGradient(listOf(Color(0xFF0284C7), Color(0xFF2196F3))),
                        cornerRadius = CornerRadius(w * 0.26f, h * 0.26f),
                    )
                    val stroke = Stroke(width = w * 0.068f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                    // Display outline
                    drawRoundRect(
                        color = Color.White,
                        topLeft = Offset(w * 0.20f, h * 0.25f),
                        size = Size(w * 0.60f, h * 0.42f),
                        cornerRadius = CornerRadius(w * 0.08f, h * 0.08f),
                        style = stroke,
                    )
                    // Cast / mirror wave arcs
                    drawArc(
                        color = Color.White,
                        startAngle = 270f,
                        sweepAngle = 90f,
                        useCenter = false,
                        topLeft = Offset(w * 0.14f, h * 0.56f),
                        size = Size(w * 0.34f, h * 0.34f),
                        style = Stroke(width = w * 0.065f, cap = StrokeCap.Round),
                    )
                    drawCircle(Color.White, radius = w * 0.055f, center = Offset(w * 0.26f, h * 0.74f))
                }
            }
        }
    }
}

/**
 * Right-column top card: Large temperature, PT-BR condition, Max/Min, Rain %, City name,
 * and clean live clock/date. Zero third-party "Open-Meteo" branding.
 */
@Composable
fun WeatherClockCard(
    weatherState: WeatherUiState,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalOnyxPalette.current
    val geometry = LocalCarGeometry.current
    val snapshot = weatherState.snapshot

    var dateLabel by remember { mutableStateOf(formatDatePtBr()) }
    var clockLabel by remember { mutableStateOf(formatClockPtBr()) }

    LaunchedEffect(Unit) {
        while (true) {
            clockLabel = formatClockPtBr()
            dateLabel = formatDatePtBr()
            val nowMs = System.currentTimeMillis()
            val delayToNextMinute = (60_000L - (nowMs % 60_000L)).coerceAtLeast(1_000L)
            delay(delayToNextMinute)
        }
    }

    Column(
        modifier = modifier
            .onyxGlassCard(palette = palette, cornerRadius = geometry.cardCornerRadius)
            .clickable(role = Role.Button, onClick = onRefresh)
            .padding(geometry.cardPadding),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        // Header: City name + Live Clock / Date
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.weight(1f),
            ) {
                Icon(
                    imageVector = Icons.Rounded.LocationOn,
                    contentDescription = null,
                    tint = palette.accent,
                    modifier = Modifier.size(14.dp),
                )
                Text(
                    text = snapshot?.cityName?.takeIf { it.isNotBlank() } ?: "Clima local",
                    color = palette.textSecondary,
                    fontSize = if (geometry.isCompact) 11.sp else 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = dateLabel,
                    color = palette.textSecondary,
                    fontSize = if (geometry.isCompact) 11.sp else 12.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    softWrap = false,
                )
                Text(
                    text = clockLabel,
                    color = palette.textPrimary,
                    style = TextStyle(
                        fontSize = if (geometry.isCompact) 13.sp else 15.sp,
                        fontWeight = FontWeight.Bold,
                        fontFeatureSettings = "tnum",
                    ),
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }

        if (snapshot != null) {
            // Middle: Large Temp + Weather Icon + PT-BR Condition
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
                        tint = weatherTintForCode(snapshot.weatherCode, palette.accentHighlight, palette.warning),
                        modifier = Modifier.size(if (geometry.isCompact) 34.dp else 40.dp),
                    )
                    Text(
                        text = "${snapshot.tempC.roundToInt()}°",
                        color = palette.textPrimary,
                        style = TextStyle(
                            fontSize = if (geometry.isCompact) 34.sp else 42.sp,
                            fontWeight = FontWeight.ExtraBold,
                            fontFeatureSettings = "tnum",
                        ),
                        maxLines = 1,
                        softWrap = false,
                    )
                }

                Text(
                    text = snapshot.conditionLabelPtBr(),
                    color = palette.textPrimary,
                    fontSize = if (geometry.isCompact) 12.sp else 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.End,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(start = 8.dp),
                )
            }

            // Bottom: Max/Min + Rain %
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Máx ${snapshot.highC.roundToInt()}° · Mín ${snapshot.lowC.roundToInt()}°",
                    color = palette.textSecondary,
                    style = TextStyle(
                        fontSize = if (geometry.isCompact) 12.sp else 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontFeatureSettings = "tnum",
                    ),
                    maxLines = 1,
                    softWrap = false,
                )

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(palette.surfaceElevated)
                        .border(1.dp, palette.borderElevated, RoundedCornerShape(8.dp))
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Umbrella,
                        contentDescription = "Chance de chuva",
                        tint = palette.accent,
                        modifier = Modifier.size(13.dp),
                    )
                    Text(
                        text = "${snapshot.rainProbabilityPercent}%",
                        color = palette.textPrimary,
                        style = TextStyle(
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            fontFeatureSettings = "tnum",
                        ),
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (weatherState.isLoading) "Atualizando clima…" else "Toque para atualizar",
                        color = palette.textPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val detail = weatherState.errorMessage ?: "Previsão local em tempo real"
                    Text(
                        text = detail,
                        color = palette.textSecondary,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Icon(
                    imageVector = Icons.Rounded.Refresh,
                    contentDescription = "Atualizar clima",
                    tint = palette.accent,
                    modifier = Modifier.size(24.dp),
                )
            }
        }
    }
}

/**
 * Right-column bottom card: Quick Access & Travel Mode.
 * - 1-tap "Continuar último canal/vídeo" resume button.
 * - 3 compact pill toggles: Modo Áudio, Economia de Dados, and Tema (Android Auto synced by default).
 */
@Composable
fun QuickAccessTravelCard(
    lastMedia: LastMediaEntry?,
    isAudioOnly: Boolean,
    isDataSaverEnabled: Boolean,
    themeMode: ThemeMode,
    onContinueLastMedia: () -> Unit,
    onToggleAudioOnly: () -> Unit,
    onToggleDataSaver: () -> Unit,
    onCycleThemeMode: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalOnyxPalette.current
    val geometry = LocalCarGeometry.current

    Column(
        modifier = modifier
            .onyxGlassCard(palette = palette, cornerRadius = geometry.cardCornerRadius)
            .padding(geometry.cardPadding),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        // Subtle header with Chevy Gold LTZ micro-accent
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .width(12.dp)
                    .height(2.5.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(palette.chevyGold),
            )
            Text(
                text = "MODO VIAGEM",
                color = palette.textSecondary,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.8.sp,
                maxLines = 1,
                softWrap = false,
            )
        }

        // 1-tap Continue Last Channel / Video button
        val continueShape = RoundedCornerShape(AdaptiveGeometry.DefaultButtonCornerRadius)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = geometry.minTouchTarget)
                .clip(continueShape)
                .background(palette.accentContainer, continueShape)
                .border(1.dp, palette.accent.copy(alpha = 0.65f), continueShape)
                .clickable(role = Role.Button, onClick = onContinueLastMedia)
                .semantics { contentDescription = "Continuar último canal ou vídeo" }
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(palette.accent),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.PlayArrow,
                    contentDescription = null,
                    tint = palette.onAccent,
                    modifier = Modifier.size(22.dp),
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(1.dp),
            ) {
                Text(
                    text = "Continuar",
                    color = if (palette.isNight) palette.accentHighlight else palette.accent,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1,
                    softWrap = false,
                )
                Text(
                    text = lastMedia?.title?.takeIf { it.isNotBlank() } ?: "Último canal ou vídeo",
                    color = palette.textPrimary,
                    fontSize = if (geometry.isCompact) 13.sp else 14.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        // 3 Compact Pill Toggles: Modo Áudio, Economia de Dados, Tema
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TravelTogglePill(
                icon = Icons.Rounded.Headphones,
                label = "Modo\nÁudio",
                active = isAudioOnly,
                contentDescription = "Alternar Modo Áudio",
                onClick = onToggleAudioOnly,
                modifier = Modifier.weight(1f),
            )
            TravelTogglePill(
                icon = Icons.Rounded.DataSaverOn,
                label = "Economia\nDados",
                active = isDataSaverEnabled,
                contentDescription = "Alternar Economia de Dados",
                onClick = onToggleDataSaver,
                modifier = Modifier.weight(1f),
            )
            TravelTogglePill(
                icon = when (themeMode) {
                    ThemeMode.AUTO -> Icons.Rounded.BrightnessAuto
                    ThemeMode.DAY -> Icons.Rounded.LightMode
                    ThemeMode.NIGHT -> Icons.Rounded.DarkMode
                },
                label = "Tema\n${themeMode.label}",
                active = themeMode != ThemeMode.AUTO,
                contentDescription = "Alternar Tema (${themeMode.label})",
                onClick = onCycleThemeMode,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun TravelTogglePill(
    icon: ImageVector,
    label: String,
    active: Boolean,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalOnyxPalette.current
    val geometry = LocalCarGeometry.current
    val shape = RoundedCornerShape(AdaptiveGeometry.DefaultButtonCornerRadius)
    val bgColor = if (active) palette.accentContainer else palette.surfaceElevated
    val borderColor = if (active) palette.accent else palette.borderElevated
    val iconColor = if (active) {
        if (palette.isNight) palette.accentHighlight else palette.accent
    } else {
        palette.textSecondary
    }

    Box(
        modifier = modifier
            .defaultMinSize(minWidth = geometry.minTouchTarget, minHeight = geometry.minTouchTarget)
            .clip(shape)
            .background(bgColor, shape)
            .border(width = if (active) 1.5.dp else 1.dp, color = borderColor, shape = shape)
            .clickable(role = Role.Switch, onClick = onClick)
            .semantics { this.contentDescription = contentDescription }
            .padding(horizontal = 4.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconColor,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = label,
                color = palette.textPrimary,
                fontSize = 10.sp,
                lineHeight = 12.sp,
                fontWeight = if (active) FontWeight.Bold else FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                maxLines = 2,
            )
        }
    }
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

private fun formatClockPtBr(): String =
    SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())

private fun formatDatePtBr(): String =
    SimpleDateFormat("EEE, dd MMM", Locale("pt", "BR"))
        .format(Date())
        .replace(".", "")
