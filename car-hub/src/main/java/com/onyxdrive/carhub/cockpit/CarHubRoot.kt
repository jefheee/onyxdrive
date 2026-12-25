package com.onyxdrive.carhub.cockpit

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.onyxdrive.carhub.SystemMediaListenerService
import com.onyxdrive.carhub.browser.BookmarkRepository
import com.onyxdrive.carhub.browser.BrowserScreen
import com.onyxdrive.carhub.design.AdaptiveGeometry
import com.onyxdrive.carhub.design.CarDisplayPreset
import com.onyxdrive.carhub.design.CarGeometry
import com.onyxdrive.carhub.design.LocalOnyxPalette
import com.onyxdrive.carhub.design.OnyxTheme
import com.onyxdrive.carhub.design.ThemeMode
import com.onyxdrive.carhub.iptv.IptvRepository
import com.onyxdrive.carhub.iptv.IptvScreen
import com.onyxdrive.carhub.media.CarPlaybackController
import com.onyxdrive.carhub.mirror.MirrorScreen
import com.onyxdrive.carhub.mirror.ScreenMirrorEngine
import com.onyxdrive.carhub.youtube.YouTubeScreen
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Root Compose shell for [com.onyxdrive.carhub.CarHubActivity].
 * Hosts the left vertical [AppRail] and switches smoothly between Cockpit, YouTube, IPTV,
 * Browser/Streamings, and Quick Settings while keeping playback alive across tabs.
 */
@Composable
fun CarHubRoot(
    geometry: CarGeometry,
    isStandalonePreview: Boolean,
    playbackController: CarPlaybackController,
    bookmarkRepository: BookmarkRepository,
    iptvRepository: IptvRepository,
    weatherRepository: WeatherRepository,
    telemetryTracker: TelemetryTracker,
    screenMirrorEngine: ScreenMirrorEngine,
    onRequestScreenCapture: () -> Unit,
    onSelectPreviewPreset: (CarDisplayPreset) -> Unit,
    onReturnToAndroidAuto: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var themeMode by remember { mutableStateOf(ThemeMode.AUTO) }
    var destination by remember { mutableStateOf(CarDestination.HOME) }
    var browserInitialUrl by remember { mutableStateOf<String?>(null) }

    val internalPlayback by playbackController.stateFlow.collectAsStateWithLifecycle()
    val externalMedia by SystemMediaListenerService.activeMediaFlow.collectAsStateWithLifecycle()
    val bookmarks by bookmarkRepository.bookmarksFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val telemetry by telemetryTracker.state.collectAsStateWithLifecycle()
    val weatherState by weatherRepository.state.collectAsStateWithLifecycle()
    val mirrorState by screenMirrorEngine.uiState.collectAsStateWithLifecycle()
    val notificationAccessEnabled = remember(destination) {
        SystemMediaListenerService.isNotificationAccessEnabled(context)
    }

    // Lifecycle-bound GPS telemetry + 1-second trip clock
    DisposableEffect(telemetryTracker) {
        telemetryTracker.start()
        onDispose { telemetryTracker.stop() }
    }

    LaunchedEffect(telemetryTracker) {
        while (true) {
            delay(1_000L)
            telemetryTracker.tickTripSecond()
        }
    }

    // Open-Meteo periodic weather refresh using last known GPS coordinates
    LaunchedEffect(weatherRepository) {
        SystemMediaListenerService.refreshSessions(context)
        while (true) {
            val lat = telemetry.latitude
            val lng = telemetry.longitude
            if (lat != null && lng != null) {
                weatherRepository.refresh(lat, lng)
            } else {
                weatherRepository.refreshFromLastKnownLocation()
            }
            delay(15 * 60_000L)
        }
    }

    val handlePlayPause: () -> Unit = {
        if (internalPlayback.currentUrl != null || internalPlayback.isPlaying) {
            playbackController.togglePlayPause()
        } else {
            SystemMediaListenerService.togglePlayPause()
        }
    }

    val handleNext: () -> Unit = {
        if (internalPlayback.currentUrl != null || internalPlayback.isPlaying) {
            playbackController.nextChannel()
        } else {
            SystemMediaListenerService.skipToNext()
        }
    }

    val handlePrevious: () -> Unit = {
        if (internalPlayback.currentUrl != null || internalPlayback.isPlaying) {
            playbackController.previousChannel()
        } else {
            SystemMediaListenerService.skipToPrevious()
        }
    }

    OnyxTheme(themeMode = themeMode, geometry = geometry) {
        val palette = LocalOnyxPalette.current

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(palette.background)
        ) {
            Row(modifier = Modifier.fillMaxSize()) {
                val hideRailForActiveMirror = destination == CarDestination.MIRROR && mirrorState.isMirroring
                if (!hideRailForActiveMirror) {
                    AppRail(
                        selectedDestination = destination,
                        onSelectDestination = { next ->
                            destination = next
                        },
                        onReturnToAndroidAuto = onReturnToAndroidAuto,
                        isAudioOnlyActive = internalPlayback.isAudioOnly,
                    )
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                ) {
                    Crossfade(
                        targetState = destination,
                        animationSpec = tween(durationMillis = 220),
                        label = "carHubDestination",
                    ) { current ->
                        when (current) {
                            CarDestination.HOME -> CockpitScreen(
                                internalPlayback = internalPlayback,
                                externalMedia = externalMedia,
                                notificationAccessEnabled = notificationAccessEnabled,
                                telemetry = telemetry,
                                weatherState = weatherState,
                                bookmarks = bookmarks,
                                onPlayPause = handlePlayPause,
                                onNext = handleNext,
                                onPrevious = handlePrevious,
                                onShortcutSelected = { shortcut ->
                                    when (shortcut.destination) {
                                        CarDestination.YOUTUBE -> destination = CarDestination.YOUTUBE
                                        CarDestination.IPTV -> destination = CarDestination.IPTV
                                        else -> {
                                            browserInitialUrl = shortcut.url
                                            destination = CarDestination.BROWSER
                                        }
                                    }
                                },
                                onResetTrip = { telemetryTracker.resetTrip() },
                                onRefreshWeather = {
                                    scope.launch { weatherRepository.refreshFromLastKnownLocation(force = true) }
                                },
                            )

                            CarDestination.YOUTUBE -> YouTubeScreen(
                                onAudioModeRequested = { url, title ->
                                    playbackController.setAudioOnlyMode(true)
                                    playbackController.playStream(
                                        url = url,
                                        title = title.ifBlank { "YouTube Áudio" },
                                        subtitle = "Modo Áudio em 2º Plano",
                                    )
                                    destination = CarDestination.HOME
                                },
                                isNightMode = palette.isNight,
                                modifier = Modifier.fillMaxSize(),
                            )

                            CarDestination.IPTV -> IptvScreen(
                                repository = iptvRepository,
                                playbackController = playbackController,
                                modifier = Modifier.fillMaxSize(),
                            )

                            CarDestination.BROWSER -> BrowserScreen(
                                bookmarkRepository = bookmarkRepository,
                                initialUrl = browserInitialUrl,
                                onNavigateHome = { destination = CarDestination.HOME },
                                modifier = Modifier.fillMaxSize(),
                            )

                            CarDestination.MIRROR -> MirrorScreen(
                                engine = screenMirrorEngine,
                                onRequestScreenCapture = onRequestScreenCapture,
                                onOpenInCarBrowser = { url ->
                                    browserInitialUrl = url
                                    destination = CarDestination.BROWSER
                                },
                                onExitToOnyxDrive = { destination = CarDestination.HOME },
                                modifier = Modifier.fillMaxSize(),
                            )

                            CarDestination.SETTINGS -> QuickSettingsScreen(
                                themeMode = themeMode,
                                onThemeModeChange = { themeMode = it },
                                isAudioOnlyMode = internalPlayback.isAudioOnly,
                                onAudioOnlyModeChange = { enabled ->
                                    playbackController.setAudioOnlyMode(enabled)
                                },
                                isStandalonePreview = isStandalonePreview,
                                onSelectPreviewPreset = onSelectPreviewPreset,
                                notificationAccessEnabled = notificationAccessEnabled,
                                onRefreshWeather = {
                                    scope.launch { weatherRepository.refreshFromLastKnownLocation(force = true) }
                                },
                                onResetTrip = { telemetryTracker.resetTrip() },
                            )
                        }
                    }
                }
            }

            // Subtle standalone 8" landscape preview badge with quick preset/theme switch
            if (isStandalonePreview) {
                Row(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 6.dp, end = 10.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(palette.surface.copy(alpha = 0.88f))
                        .border(1.dp, palette.glassBorder, RoundedCornerShape(12.dp))
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "PREVIEW ${geometry.widthPx}x${geometry.heightPx}",
                        color = palette.accent,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.ExtraBold,
                        modifier = Modifier.clickable {
                            val nextPreset = if (geometry.preset == CarDisplayPreset.WVGA_480P) {
                                CarDisplayPreset.HD_720P
                            } else {
                                CarDisplayPreset.WVGA_480P
                            }
                            onSelectPreviewPreset(nextPreset)
                        },
                    )
                    Text(
                        text = if (palette.isNight) "NOITE" else "DIA",
                        color = palette.textSecondary,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.clickable {
                            themeMode = if (palette.isNight) ThemeMode.DAY else ThemeMode.NIGHT
                        },
                    )
                }
            }
        }
    }
}
