package com.onyxdrive.carhub.cockpit

import android.content.Context
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.onyxdrive.carhub.SystemMediaListenerService
import com.onyxdrive.carhub.browser.BookmarkRepository
import com.onyxdrive.carhub.design.CarGeometry
import com.onyxdrive.carhub.design.LocalOnyxPalette
import com.onyxdrive.carhub.design.OnyxTheme
import com.onyxdrive.carhub.design.ThemeMode
import com.onyxdrive.carhub.iptv.IptvRepository
import com.onyxdrive.carhub.iptv.TvWebHubScreen
import com.onyxdrive.carhub.iptv.TvWebTab
import com.onyxdrive.carhub.media.CarPlaybackController
import com.onyxdrive.carhub.mirror.MirrorScreen
import com.onyxdrive.carhub.mirror.ScreenMirrorEngine
import com.onyxdrive.carhub.youtube.YouTubeScreen
import com.onyxdrive.proxy.DataSaverPolicy
import com.onyxdrive.proxy.ProxyPreferencesRepository
import com.onyxdrive.proxy.ProxySettings
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val PREFS_LAST_MEDIA = "onyx_carhub_last_media"
private const val KEY_LAST_TITLE = "last_title"
private const val KEY_LAST_URL = "last_url"
private const val KEY_LAST_DEST = "last_dest"
private const val KEY_LAST_TV_TAB = "last_tv_tab"

/**
 * Root Compose shell for [com.onyxdrive.carhub.CarHubActivity].
 * Hosts the fixed 4-tab Chevrolet Onix Plus LTZ [AppRail] and switches smoothly between
 * Cockpit, YouTube, TV & Web Hub, and Screen Mirror while enforcing [DataSaverPolicy] and
 * lifecycle-aware `isTabActive` WebView pausing.
 */
@Composable
fun CarHubRoot(
    geometry: CarGeometry,
    playbackController: CarPlaybackController,
    bookmarkRepository: BookmarkRepository,
    iptvRepository: IptvRepository,
    weatherRepository: WeatherRepository,
    telemetryTracker: TelemetryTracker,
    screenMirrorEngine: ScreenMirrorEngine,
    preferencesRepository: ProxyPreferencesRepository,
    onRequestScreenCapture: () -> Unit,
    onReturnToAndroidAuto: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    val proxySettings by preferencesRepository.settingsFlow.collectAsStateWithLifecycle(
        initialValue = ProxySettings(),
    )

    var themeMode by remember { mutableStateOf(ThemeMode.AUTO) }
    var destination by remember { mutableStateOf(CarDestination.HOME) }
    var tvWebInitialTab by remember { mutableStateOf(TvWebTab.TV_ABERTA) }
    var tvWebInitialUrl by remember { mutableStateOf<String?>(null) }
    var isActivityResumed by remember { mutableStateOf(true) }
    var lastMedia by remember { mutableStateOf(loadLastMedia(context)) }

    val internalPlayback by playbackController.stateFlow.collectAsStateWithLifecycle()
    val externalMedia by SystemMediaListenerService.activeMediaFlow.collectAsStateWithLifecycle()
    val telemetry by telemetryTracker.state.collectAsStateWithLifecycle()
    val weatherState by weatherRepository.state.collectAsStateWithLifecycle()
    val mirrorState by screenMirrorEngine.uiState.collectAsStateWithLifecycle()
    val notificationAccessEnabled = remember(destination) {
        SystemMediaListenerService.isNotificationAccessEnabled(context)
    }

    // Track activity foreground state so inactive WebViews pause cleanly in background
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> isActivityResumed = true
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> isActivityResumed = false
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Keep Android Auto theme sync active when preference requests it
    LaunchedEffect(proxySettings.autoThemeSync) {
        if (proxySettings.autoThemeSync && themeMode != ThemeMode.AUTO) {
            themeMode = ThemeMode.AUTO
        }
    }

    // Apply DataSaverPolicy reactively to ExoPlayer and WebView tabs
    val isCellular = remember(destination, proxySettings.dataSaverEnabled, proxySettings.dataSaverLevel, isActivityResumed) {
        DataSaverPolicy.isOnCellular(context)
    }
    val streamConstraints = remember(
        isCellular,
        proxySettings.dataSaverEnabled,
        proxySettings.dataSaverLevel,
        internalPlayback.isAudioOnly,
        proxySettings.audioOnlyDisablesVideo,
    ) {
        DataSaverPolicy.resolve(
            isCellular = isCellular,
            dataSaverEnabled = proxySettings.dataSaverEnabled,
            level = proxySettings.dataSaverLevel,
            isAudioOnly = internalPlayback.isAudioOnly,
            audioOnlyDisablesVideo = proxySettings.audioOnlyDisablesVideo,
        )
    }
    val isDataSaverActive = streamConstraints.maxVideoBitrateBps < Int.MAX_VALUE ||
        streamConstraints.disableVideoTrack

    LaunchedEffect(streamConstraints) {
        playbackController.applyDataSaver(streamConstraints)
    }

    // Coarse passive location only (ZERO continuous 1s GPS)
    DisposableEffect(telemetryTracker) {
        telemetryTracker.start()
        onDispose { telemetryTracker.stop() }
    }

    // Periodic 15-minute local weather refresh using passive/coarse coordinates only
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
            delay(WeatherRepository.REFRESH_INTERVAL_MS)
        }
    }

    fun recordLastMedia(title: String, url: String, dest: CarDestination, tab: TvWebTab?) {
        val cleanTitle = title.trim()
        val cleanUrl = url.trim()
        if (cleanTitle.isBlank() && cleanUrl.isBlank()) return
        val entry = LastMediaEntry(
            title = cleanTitle.ifBlank { cleanUrl },
            url = cleanUrl,
            destination = dest,
            tvWebTab = tab,
        )
        lastMedia = entry
        saveLastMedia(context, entry)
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

    val handleDirectAccess: (DirectAccessApp) -> Unit = { app ->
        when (app) {
            DirectAccessApp.YOUTUBE -> destination = CarDestination.YOUTUBE
            DirectAccessApp.ESPELHAR -> destination = CarDestination.MIRROR
            DirectAccessApp.TV_ABERTA,
            DirectAccessApp.PLUTO_TV,
            DirectAccessApp.GLOBOPLAY,
            DirectAccessApp.NETFLIX -> {
                tvWebInitialTab = app.tvWebTab ?: TvWebTab.TV_ABERTA
                tvWebInitialUrl = app.webUrl
                destination = CarDestination.TV_WEB
            }
        }
    }

    val handleContinueLastMedia: () -> Unit = {
        val saved = lastMedia
        if (saved == null) {
            tvWebInitialTab = TvWebTab.TV_ABERTA
            tvWebInitialUrl = null
            destination = CarDestination.TV_WEB
        } else {
            when (saved.destination) {
                CarDestination.YOUTUBE -> destination = CarDestination.YOUTUBE
                CarDestination.TV_WEB -> {
                    tvWebInitialTab = saved.tvWebTab ?: TvWebTab.TV_ABERTA
                    tvWebInitialUrl = if (tvWebInitialTab == TvWebTab.WEB_STREAMINGS) saved.url else null
                    destination = CarDestination.TV_WEB
                }
                CarDestination.MIRROR -> destination = CarDestination.MIRROR
                CarDestination.HOME -> {
                    tvWebInitialTab = TvWebTab.TV_ABERTA
                    tvWebInitialUrl = null
                    destination = CarDestination.TV_WEB
                }
            }
        }
    }

    OnyxTheme(themeMode = themeMode, geometry = geometry) {
        val palette = LocalOnyxPalette.current

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(palette.background),
        ) {
            Row(modifier = Modifier.fillMaxSize()) {
                val hideRailForActiveMirror = destination == CarDestination.MIRROR && mirrorState.isMirroring
                if (!hideRailForActiveMirror) {
                    AppRail(
                        selectedDestination = destination,
                        onSelectDestination = { next ->
                            if (next == CarDestination.TV_WEB && destination != CarDestination.TV_WEB) {
                                tvWebInitialUrl = null
                            }
                            destination = next
                        },
                        onReturnToAndroidAuto = onReturnToAndroidAuto,
                    )
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                ) {
                    Crossfade(
                        targetState = destination,
                        animationSpec = tween(durationMillis = 180),
                        label = "carHubDestination",
                    ) { current ->
                        when (current) {
                            CarDestination.HOME -> CockpitScreen(
                                internalPlayback = internalPlayback,
                                externalMedia = externalMedia,
                                notificationAccessEnabled = notificationAccessEnabled,
                                weatherState = weatherState,
                                lastMedia = lastMedia,
                                isAudioOnly = internalPlayback.isAudioOnly,
                                isDataSaverEnabled = proxySettings.dataSaverEnabled,
                                themeMode = themeMode,
                                onPlayPause = handlePlayPause,
                                onNext = handleNext,
                                onPrevious = handlePrevious,
                                onDirectAccessSelected = handleDirectAccess,
                                onContinueLastMedia = handleContinueLastMedia,
                                onToggleAudioOnly = {
                                    playbackController.setAudioOnlyMode(!internalPlayback.isAudioOnly)
                                },
                                onToggleDataSaver = {
                                    scope.launch {
                                        preferencesRepository.updateDataSaverEnabled(!proxySettings.dataSaverEnabled)
                                    }
                                },
                                onCycleThemeMode = {
                                    val nextMode = when (themeMode) {
                                        ThemeMode.AUTO -> ThemeMode.NIGHT
                                        ThemeMode.NIGHT -> ThemeMode.DAY
                                        ThemeMode.DAY -> ThemeMode.AUTO
                                    }
                                    themeMode = nextMode
                                    scope.launch {
                                        preferencesRepository.updateAutoThemeSync(nextMode == ThemeMode.AUTO)
                                    }
                                },
                                onRefreshWeather = {
                                    scope.launch { weatherRepository.refreshFromLastKnownLocation(force = true) }
                                },
                            )

                            CarDestination.YOUTUBE -> YouTubeScreen(
                                onAudioModeRequested = { url, title ->
                                    val resolvedTitle = title.ifBlank { "YouTube Áudio" }
                                    playbackController.playYouTubeAudio(
                                        url = url,
                                        title = resolvedTitle,
                                    )
                                    recordLastMedia(resolvedTitle, url, CarDestination.YOUTUBE, null)
                                    destination = CarDestination.HOME
                                },
                                isNightMode = palette.isNight,
                                isDataSaverActive = isDataSaverActive,
                                isTabActive = isActivityResumed && destination == CarDestination.YOUTUBE,
                                onLastMediaChanged = { title, url ->
                                    recordLastMedia(title, url, CarDestination.YOUTUBE, null)
                                },
                                modifier = Modifier.fillMaxSize(),
                            )

                            CarDestination.TV_WEB -> TvWebHubScreen(
                                initialTab = tvWebInitialTab,
                                initialWebUrl = tvWebInitialUrl,
                                isDarkTheme = palette.isNight,
                                isDataSaverActive = isDataSaverActive,
                                isTabActive = isActivityResumed && destination == CarDestination.TV_WEB,
                                iptvRepository = iptvRepository,
                                bookmarkRepository = bookmarkRepository,
                                playbackController = playbackController,
                                onLastMediaChanged = { title, url ->
                                    val inferredTab = when {
                                        url.contains("pluto.tv", ignoreCase = true) -> TvWebTab.PLUTO_TV
                                        url.contains(".m3u8", ignoreCase = true) -> TvWebTab.TV_ABERTA
                                        else -> tvWebInitialTab
                                    }
                                    recordLastMedia(title, url, CarDestination.TV_WEB, inferredTab)
                                },
                                modifier = Modifier.fillMaxSize(),
                            )

                            CarDestination.MIRROR -> MirrorScreen(
                                engine = screenMirrorEngine,
                                onRequestScreenCapture = onRequestScreenCapture,
                                onOpenInCarBrowser = { url ->
                                    tvWebInitialTab = TvWebTab.WEB_STREAMINGS
                                    tvWebInitialUrl = url
                                    destination = CarDestination.TV_WEB
                                },
                                onExitToOnyxDrive = { destination = CarDestination.HOME },
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun saveLastMedia(context: Context, entry: LastMediaEntry) {
    runCatching {
        context.applicationContext
            .getSharedPreferences(PREFS_LAST_MEDIA, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LAST_TITLE, entry.title)
            .putString(KEY_LAST_URL, entry.url)
            .putString(KEY_LAST_DEST, entry.destination.name)
            .putString(KEY_LAST_TV_TAB, entry.tvWebTab?.name)
            .apply()
    }
}

private fun loadLastMedia(context: Context): LastMediaEntry? = runCatching {
    val prefs = context.applicationContext.getSharedPreferences(PREFS_LAST_MEDIA, Context.MODE_PRIVATE)
    val title = prefs.getString(KEY_LAST_TITLE, null)?.takeIf { it.isNotBlank() } ?: return null
    val url = prefs.getString(KEY_LAST_URL, "").orEmpty()
    val destName = prefs.getString(KEY_LAST_DEST, CarDestination.TV_WEB.name)
    val dest = CarDestination.entries.firstOrNull { it.name == destName } ?: CarDestination.TV_WEB
    val tabName = prefs.getString(KEY_LAST_TV_TAB, null)
    val tab = tabName?.let { name -> TvWebTab.entries.firstOrNull { it.name == name } }
    LastMediaEntry(
        title = title,
        url = url,
        destination = dest,
        tvWebTab = tab,
    )
}.getOrNull()
