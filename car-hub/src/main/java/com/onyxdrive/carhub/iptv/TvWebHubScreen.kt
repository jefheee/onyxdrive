package com.onyxdrive.carhub.iptv

import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.widget.FrameLayout
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.CloseFullscreen
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.LiveTv
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.onyxdrive.carhub.browser.BookmarkRepository
import com.onyxdrive.carhub.browser.BrowserCallbacks
import com.onyxdrive.carhub.browser.BrowserScreen
import com.onyxdrive.carhub.browser.UserAgentMode
import com.onyxdrive.carhub.browser.WebViewThemeSync
import com.onyxdrive.carhub.browser.configureWebView
import com.onyxdrive.carhub.browser.releaseCompletely
import com.onyxdrive.carhub.media.CarPlaybackController
import com.onyxdrive.carhub.media.PlaybackSource
import com.onyxdrive.carhub.youtube.AdBlockEngine
import com.onyxdrive.carhub.youtube.FloatingScrollAssistButton
import kotlinx.coroutines.launch

enum class TvWebTab {
    TV_ABERTA,
    PLUTO_TV,
    WEB_STREAMINGS
}

private const val PLUTO_TV_URL = "https://pluto.tv"
private const val PLUTO_SCROLL_STEP_PX = 360

/**
 * Unified 3-tab media hub for OnyxDrive Car Hub (`TV Aberta`, `Pluto TV`, `Web / Streamings`)
 * built in the Chevrolet Onix Plus LTZ OEM palette with hybrid ExoPlayer + WebView fallback,
 * `PlaybackSource` isolation (zero YouTube Audio bleed), and MyLink 3 scroll assist buttons.
 */
@Composable
fun TvWebHubScreen(
    initialTab: TvWebTab,
    initialWebUrl: String?,
    isDarkTheme: Boolean,
    isDataSaverActive: Boolean,
    isTabActive: Boolean,
    iptvRepository: IptvRepository,
    bookmarkRepository: BookmarkRepository,
    playbackController: CarPlaybackController,
    onLastMediaChanged: (title: String, url: String) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier
) {
    var activeTab by remember { mutableStateOf(initialTab) }
    var isChildFullscreen by remember { mutableStateOf(false) }

    LaunchedEffect(initialTab) {
        activeTab = initialTab
    }

    LaunchedEffect(initialWebUrl) {
        if (!initialWebUrl.isNullOrBlank()) {
            activeTab = TvWebTab.WEB_STREAMINGS
        }
    }

    val surfaceBg = if (isDarkTheme) Color(0xFF07080A) else Color(0xFFEEF1F5)
    val tabBarBg = if (isDarkTheme) Color(0xFF101318) else Color(0xFFFFFFFF)
    val borderCol = if (isDarkTheme) Color(0xFF222730) else Color(0xFFD6DCE5)
    val primaryText = if (isDarkTheme) Color(0xFFF3F5F8) else Color(0xFF0E1116)
    val secondaryText = if (isDarkTheme) Color(0xFF9AA3B2) else Color(0xFF4E5868)
    val accentBlue = if (isDarkTheme) Color(0xFF2196F3) else Color(0xFF0284C7)

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(surfaceBg)
    ) {
        // Clean 44.dp 3-tab bar (hidden when a player enters fullscreen)
        if (!isChildFullscreen) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp)
                    .background(tabBarBg)
                    .border(width = 1.dp, color = borderCol)
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TvWebTabPill(
                    label = "TV Aberta",
                    icon = Icons.Rounded.LiveTv,
                    selected = activeTab == TvWebTab.TV_ABERTA,
                    accentBlue = accentBlue,
                    primaryText = primaryText,
                    secondaryText = secondaryText,
                    modifier = Modifier.weight(1f),
                    onClick = { activeTab = TvWebTab.TV_ABERTA }
                )

                TvWebTabPill(
                    label = "Pluto TV",
                    icon = Icons.Rounded.Tv,
                    selected = activeTab == TvWebTab.PLUTO_TV,
                    accentBlue = accentBlue,
                    primaryText = primaryText,
                    secondaryText = secondaryText,
                    modifier = Modifier.weight(1f),
                    onClick = { activeTab = TvWebTab.PLUTO_TV }
                )

                TvWebTabPill(
                    label = "Web / Streamings",
                    icon = Icons.Rounded.Language,
                    selected = activeTab == TvWebTab.WEB_STREAMINGS,
                    accentBlue = accentBlue,
                    primaryText = primaryText,
                    secondaryText = secondaryText,
                    modifier = Modifier.weight(1f),
                    onClick = { activeTab = TvWebTab.WEB_STREAMINGS }
                )
            }
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            when (activeTab) {
                TvWebTab.TV_ABERTA -> TvAbertaContent(
                    isDarkTheme = isDarkTheme,
                    isDataSaverActive = isDataSaverActive,
                    isTabActive = isTabActive && activeTab == TvWebTab.TV_ABERTA,
                    iptvRepository = iptvRepository,
                    playbackController = playbackController,
                    onFullscreenChanged = { isChildFullscreen = it },
                    onLastMediaChanged = onLastMediaChanged,
                    modifier = Modifier.fillMaxSize()
                )

                TvWebTab.PLUTO_TV -> PlutoTvContent(
                    isDarkTheme = isDarkTheme,
                    isTabActive = isTabActive && activeTab == TvWebTab.PLUTO_TV,
                    onFullscreenChanged = { isChildFullscreen = it },
                    onLastMediaChanged = onLastMediaChanged,
                    modifier = Modifier.fillMaxSize()
                )

                TvWebTab.WEB_STREAMINGS -> BrowserScreen(
                    bookmarkRepository = bookmarkRepository,
                    initialUrl = initialWebUrl,
                    onNavigateHome = { activeTab = TvWebTab.TV_ABERTA },
                    isDarkTheme = isDarkTheme,
                    isTabActive = isTabActive && activeTab == TvWebTab.WEB_STREAMINGS,
                    onLastMediaChanged = onLastMediaChanged,
                    modifier = Modifier.fillMaxSize()
                )
            }
        }
    }
}

@Composable
private fun TvWebTabPill(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean,
    accentBlue: Color,
    primaryText: Color,
    secondaryText: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val bg = if (selected) accentBlue.copy(alpha = 0.18f) else Color.Transparent
    val border = if (selected) accentBlue else Color.Transparent
    val contentCol = if (selected) primaryText else secondaryText

    Row(
        modifier = modifier
            .fillMaxHeight()
            .clip(RoundedCornerShape(10.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (selected) accentBlue else secondaryText,
            modifier = Modifier.size(17.dp)
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = label,
            color = contentCol,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun TvAbertaContent(
    isDarkTheme: Boolean,
    isDataSaverActive: Boolean,
    isTabActive: Boolean,
    iptvRepository: IptvRepository,
    playbackController: CarPlaybackController,
    onFullscreenChanged: (Boolean) -> Unit,
    onLastMediaChanged: (title: String, url: String) -> Unit,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    val channels by iptvRepository.channelsFlow.collectAsState(initial = IptvRepository.DEFAULT_FREE_CHANNELS)
    val playbackState by playbackController.stateFlow.collectAsState()
    val listState = rememberLazyListState()

    var selectedGroup by remember { mutableStateOf("Todos") }
    var selectedChannelId by remember { mutableStateOf<String?>(null) }
    var useWebFallback by remember { mutableStateOf(false) }
    var isFullscreen by remember { mutableStateOf(false) }
    var isSyncingBr by remember { mutableStateOf(false) }
    var syncBanner by remember { mutableStateOf<String?>(null) }
    var showImportDialog by remember { mutableStateOf(false) }
    var importInput by remember { mutableStateOf("") }
    var importFeedback by remember { mutableStateOf<String?>(null) }

    var hybridWebViewRef by remember { mutableStateOf<WebView?>(null) }
    var webFullscreenView by remember { mutableStateOf<View?>(null) }
    var webFullscreenCallback by remember { mutableStateOf<WebChromeClient.CustomViewCallback?>(null) }

    val groups = remember(channels) {
        listOf("Todos") + channels.map { it.group }.distinct()
    }
    val filteredChannels = remember(channels, selectedGroup) {
        if (selectedGroup == "Todos") channels else channels.filter { it.group == selectedGroup }
    }

    // Isolate TV Aberta state from YouTube Audio Mode so "YouTube • Modo Áudio" never bleeds here!
    val isIptvActive = playbackState.source == PlaybackSource.IPTV
    val activeChannel = remember(channels, selectedChannelId, playbackState.currentUrl, isIptvActive) {
        channels.firstOrNull { it.id == selectedChannelId }
            ?: (if (isIptvActive) channels.firstOrNull { it.url == playbackState.currentUrl } else null)
            ?: channels.firstOrNull()
    }

    fun selectChannel(channel: IptvChannel) {
        selectedChannelId = channel.id
        onLastMediaChanged(channel.name, channel.url)
        if (channel.preferWebPlayer) {
            playbackController.stopPlayback()
            useWebFallback = true
        } else {
            useWebFallback = false
            val playableChannels = channels.filterNot { it.preferWebPlayer }
            val idx = playableChannels.indexOfFirst { it.id == channel.id }
            if (idx >= 0) {
                playbackController.setChannelList(playableChannels, startIndex = idx)
            } else {
                playbackController.playStream(channel.url, channel.name, channel.group)
            }
        }
    }

    // Auto-select first channel cleanly on first visit
    LaunchedEffect(channels) {
        if (channels.isNotEmpty() && selectedChannelId == null) {
            val initial = if (isIptvActive) {
                channels.firstOrNull { it.url == playbackState.currentUrl } ?: channels.first()
            } else {
                channels.first()
            }
            selectedChannelId = initial.id
            useWebFallback = initial.preferWebPlayer
            if (!initial.preferWebPlayer && !isIptvActive) {
                val playable = channels.filterNot { it.preferWebPlayer }
                val idx = playable.indexOfFirst { it.id == initial.id }.coerceAtLeast(0)
                if (playable.isNotEmpty()) {
                    playbackController.setChannelList(playable, startIndex = idx)
                }
            }
        }
    }

    LaunchedEffect(isFullscreen, webFullscreenView) {
        onFullscreenChanged(isFullscreen || webFullscreenView != null)
    }

    LaunchedEffect(isDarkTheme) {
        hybridWebViewRef?.let { wv ->
            WebViewThemeSync.applyTheme(
                wv,
                isDark = isDarkTheme,
                isYouTube = wv.url?.contains("youtube.com", ignoreCase = true) == true
            )
        }
    }

    LaunchedEffect(isTabActive, useWebFallback) {
        val wv = hybridWebViewRef ?: return@LaunchedEffect
        if (isTabActive && useWebFallback) {
            wv.onResume()
        } else {
            wv.onPause()
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            webFullscreenCallback?.onCustomViewHidden()
            hybridWebViewRef?.releaseCompletely()
            hybridWebViewRef = null
        }
    }

    val surfaceBg = if (isDarkTheme) Color(0xFF07080A) else Color(0xFFEEF1F5)
    val panelBg = if (isDarkTheme) Color(0xFF101318) else Color(0xFFFFFFFF)
    val cardBg = if (isDarkTheme) Color(0xFF171B22) else Color(0xFFE6EBF2)
    val borderCol = if (isDarkTheme) Color(0xFF222730) else Color(0xFFD6DCE5)
    val primaryText = if (isDarkTheme) Color(0xFFF3F5F8) else Color(0xFF0E1116)
    val secondaryText = if (isDarkTheme) Color(0xFF9AA3B2) else Color(0xFF4E5868)
    val accentBlue = if (isDarkTheme) Color(0xFF2196F3) else Color(0xFF0284C7)

    Box(modifier = modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .background(surfaceBg)
                .onPreviewKeyEvent { keyEvent ->
                    if (keyEvent.type == KeyEventType.KeyDown) {
                        when (keyEvent.nativeKeyEvent.keyCode) {
                            KeyEvent.KEYCODE_MEDIA_NEXT,
                            KeyEvent.KEYCODE_CHANNEL_UP -> {
                                playbackController.nextChannel()
                                true
                            }

                            KeyEvent.KEYCODE_MEDIA_PREVIOUS,
                            KeyEvent.KEYCODE_CHANNEL_DOWN -> {
                                playbackController.previousChannel()
                                true
                            }

                            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                                playbackController.togglePlayPause()
                                true
                            }

                            else -> false
                        }
                    } else {
                        false
                    }
                }
                .padding(if (isFullscreen) 0.dp else 10.dp),
            horizontalArrangement = Arrangement.spacedBy(if (isFullscreen) 0.dp else 10.dp)
        ) {
            // Left Video / Hybrid Web Player Canvas
            Box(
                modifier = Modifier
                    .weight(if (isFullscreen) 1f else 0.64f)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(if (isFullscreen) 0.dp else 20.dp))
                    .background(Color.Black)
                    .border(
                        width = if (isFullscreen) 0.dp else 1.dp,
                        color = borderCol,
                        shape = RoundedCornerShape(if (isFullscreen) 0.dp else 20.dp)
                    )
            ) {
                val player = remember(playbackController) { playbackController.getPlayer() }
                val iptvAudioOnly = isIptvActive && playbackState.isAudioOnly
                val hybridUrl = activeChannel?.fallbackWebUrl ?: activeChannel?.url

                when {
                    useWebFallback && !hybridUrl.isNullOrBlank() -> {
                        AndroidView(
                            modifier = Modifier.fillMaxSize(),
                            factory = { ctx ->
                                WebView(ctx).apply {
                                    layoutParams = ViewGroup.LayoutParams(
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                        ViewGroup.LayoutParams.MATCH_PARENT
                                    )
                                    val isYt = hybridUrl.contains("youtube.com", ignoreCase = true)
                                    WebViewThemeSync.enablePersistentCookies(this)
                                    configureWebView(
                                        webView = this,
                                        callbacks = BrowserCallbacks(
                                            onEnterFullscreen = { view, callback ->
                                                webFullscreenView = view
                                                webFullscreenCallback = callback
                                            },
                                            onExitFullscreen = {
                                                webFullscreenView = null
                                                webFullscreenCallback = null
                                            },
                                            shouldInterceptRequest = { _, req ->
                                                AdBlockEngine.interceptRequest(req.url?.toString())
                                            },
                                            onPageFinishedHook = { wv, loadedUrl ->
                                                val ytPage = loadedUrl?.contains("youtube.com", ignoreCase = true) == true
                                                WebViewThemeSync.applyTheme(wv, isDark = isDarkTheme, isYouTube = ytPage)
                                                if (ytPage) {
                                                    wv.evaluateJavascript(AdBlockEngine.COSMETIC_AND_SKIP_JS, null)
                                                }
                                            }
                                        ),
                                        userAgentMode = UserAgentMode.MOBILE,
                                        isNightMode = isDarkTheme,
                                        isYouTube = isYt
                                    )
                                    hybridWebViewRef = this
                                    loadUrl(hybridUrl)
                                }
                            },
                            update = { wv ->
                                if (wv.url != hybridUrl && wv.originalUrl != hybridUrl) {
                                    wv.loadUrl(hybridUrl)
                                }
                            }
                        )
                    }

                    !iptvAudioOnly -> {
                        AndroidView(
                            modifier = Modifier.fillMaxSize(),
                            factory = { ctx ->
                                PlayerView(ctx).apply {
                                    layoutParams = ViewGroup.LayoutParams(
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                        ViewGroup.LayoutParams.MATCH_PARENT
                                    )
                                    useController = false
                                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                                    keepScreenOn = true
                                    this.player = player
                                }
                            },
                            update = { pv ->
                                if (pv.player !== player) {
                                    pv.player = player
                                }
                            }
                        )
                    }

                    else -> {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color(0xFF0C1018))
                                .padding(24.dp),
                            verticalArrangement = Arrangement.Center,
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(72.dp)
                                    .clip(CircleShape)
                                    .background(accentBlue.copy(alpha = 0.2f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Headphones,
                                    contentDescription = null,
                                    tint = accentBlue,
                                    modifier = Modifier.size(38.dp)
                                )
                            }
                            Spacer(Modifier.height(14.dp))
                            Text(
                                text = "Modo Áudio — TV Aberta",
                                color = Color.White,
                                fontSize = 19.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = activeChannel?.name ?: "Selecione um canal",
                                color = Color(0xFF9AA3B2),
                                fontSize = 14.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                // Top-Left AO VIVO badge & Channel Title (clean, isolated from YouTube Audio!)
                Row(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(12.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color.Black.copy(alpha = 0.68f))
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (useWebFallback) accentBlue else Color(0xFFEF4444))
                            .padding(horizontal = 7.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(Color.White)
                        )
                        Text(
                            text = if (useWebFallback) "WEB AO VIVO" else "AO VIVO",
                            color = Color.White,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.ExtraBold,
                            maxLines = 1,
                            softWrap = false
                        )
                    }

                    Column {
                        Text(
                            text = activeChannel?.name ?: "Selecione um canal",
                            color = Color.White,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val sub = buildString {
                            if (!activeChannel?.channelNumber.isNullOrBlank()) {
                                append("Ch ${activeChannel?.channelNumber} • ")
                            }
                            append(activeChannel?.group.orEmpty())
                            if (isDataSaverActive) {
                                append(" • Dados 4G")
                            }
                        }
                        if (sub.isNotBlank()) {
                            Text(
                                text = sub,
                                color = Color(0xFFCBD5E1),
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                // Buffering Spinner (only for active IPTV ExoPlayer stream)
                if (!useWebFallback && isIptvActive && playbackState.isBuffering) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .clip(RoundedCornerShape(16.dp))
                            .background(Color.Black.copy(alpha = 0.78f))
                            .padding(horizontal = 18.dp, vertical = 12.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(22.dp),
                                color = accentBlue,
                                strokeWidth = 2.5.dp
                            )
                            Text(
                                text = playbackState.errorMessage ?: "Conectando transmissão...",
                                color = Color.White,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                } else if (!useWebFallback && isIptvActive && !playbackState.errorMessage.isNullOrBlank()) {
                    // Clean non-overlapping error banner with 1-tap Retry & Web Player Fallback
                    Column(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(horizontal = 24.dp, vertical = 68.dp)
                            .clip(RoundedCornerShape(18.dp))
                            .background(Color(0xE6101318))
                            .border(1.dp, Color(0x66EF4444), RoundedCornerShape(18.dp))
                            .padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = playbackState.errorMessage.orEmpty(),
                            color = Color(0xFFFCA5A5),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(
                                onClick = { playbackController.retryCurrentStream() },
                                modifier = Modifier.height(44.dp),
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = accentBlue,
                                    contentColor = Color.White
                                )
                            ) {
                                Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Reconectar", fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                            }

                            if (!activeChannel?.fallbackWebUrl.isNullOrBlank()) {
                                FilledTonalButton(
                                    onClick = {
                                        playbackController.stopPlayback()
                                        useWebFallback = true
                                    },
                                    modifier = Modifier.height(44.dp),
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Icon(Icons.Rounded.Language, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Player Web", fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                                }
                            }
                        }
                    }
                }

                // Bottom Car Transport Bar (52dp touch targets, clean layout)
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .background(Color.Black.copy(alpha = 0.72f))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalIconButton(
                            onClick = {
                                val currentIdx = channels.indexOfFirst { it.id == activeChannel?.id }
                                if (channels.isNotEmpty()) {
                                    val prevIdx = if (currentIdx <= 0) channels.lastIndex else currentIdx - 1
                                    selectChannel(channels[prevIdx])
                                }
                            },
                            modifier = Modifier.size(48.dp),
                            shape = RoundedCornerShape(14.dp),
                            colors = IconButtonDefaults.filledTonalIconButtonColors(
                                containerColor = Color(0xFF171B22),
                                contentColor = Color.White
                            )
                        ) {
                            Icon(Icons.Rounded.SkipPrevious, contentDescription = "Canal anterior")
                        }

                        if (!useWebFallback) {
                            FilledTonalIconButton(
                                onClick = { playbackController.togglePlayPause() },
                                modifier = Modifier.size(48.dp),
                                shape = RoundedCornerShape(14.dp),
                                colors = IconButtonDefaults.filledTonalIconButtonColors(
                                    containerColor = accentBlue,
                                    contentColor = Color.White
                                )
                            ) {
                                Icon(
                                    imageVector = if (isIptvActive && playbackState.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                    contentDescription = if (isIptvActive && playbackState.isPlaying) "Pausar" else "Reproduzir",
                                    modifier = Modifier.size(26.dp)
                                )
                            }
                        } else {
                            FilledTonalIconButton(
                                onClick = { hybridWebViewRef?.reload() },
                                modifier = Modifier.size(48.dp),
                                shape = RoundedCornerShape(14.dp),
                                colors = IconButtonDefaults.filledTonalIconButtonColors(
                                    containerColor = accentBlue,
                                    contentColor = Color.White
                                )
                            ) {
                                Icon(Icons.Rounded.Refresh, contentDescription = "Recarregar Web")
                            }
                        }

                        FilledTonalIconButton(
                            onClick = {
                                val currentIdx = channels.indexOfFirst { it.id == activeChannel?.id }
                                if (channels.isNotEmpty()) {
                                    val nextIdx = (currentIdx + 1) % channels.size
                                    selectChannel(channels[nextIdx])
                                }
                            },
                            modifier = Modifier.size(48.dp),
                            shape = RoundedCornerShape(14.dp),
                            colors = IconButtonDefaults.filledTonalIconButtonColors(
                                containerColor = Color(0xFF171B22),
                                contentColor = Color.White
                            )
                        ) {
                            Icon(Icons.Rounded.SkipNext, contentDescription = "Próximo canal")
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (!activeChannel?.fallbackWebUrl.isNullOrBlank() && activeChannel?.preferWebPlayer == false) {
                            FilledTonalButton(
                                onClick = {
                                    if (useWebFallback) {
                                        useWebFallback = false
                                        activeChannel?.let { selectChannel(it) }
                                    } else {
                                        playbackController.stopPlayback()
                                        useWebFallback = true
                                    }
                                },
                                modifier = Modifier.height(48.dp),
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.filledTonalButtonColors(
                                    containerColor = if (useWebFallback) accentBlue else Color(0xFF171B22),
                                    contentColor = Color.White
                                ),
                                contentPadding = PaddingValues(horizontal = 12.dp)
                            ) {
                                Icon(Icons.Rounded.Language, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(5.dp))
                                Text(
                                    text = if (useWebFallback) "Usar HLS" else "Web",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }

                        if (!useWebFallback) {
                            FilledTonalButton(
                                onClick = { playbackController.setAudioOnlyMode(!iptvAudioOnly) },
                                modifier = Modifier.height(48.dp),
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.filledTonalButtonColors(
                                    containerColor = if (iptvAudioOnly) Color(0xFF16A34A) else Color(0xFF171B22),
                                    contentColor = Color.White
                                ),
                                contentPadding = PaddingValues(horizontal = 12.dp)
                            ) {
                                Icon(Icons.Rounded.Headphones, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(5.dp))
                                Text(
                                    text = if (iptvAudioOnly) "Áudio ON" else "Só Áudio",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }

                        FilledTonalIconButton(
                            onClick = { isFullscreen = !isFullscreen },
                            modifier = Modifier.size(48.dp),
                            shape = RoundedCornerShape(14.dp),
                            colors = IconButtonDefaults.filledTonalIconButtonColors(
                                containerColor = Color(0xFF171B22),
                                contentColor = Color.White
                            )
                        ) {
                            Icon(
                                imageVector = if (isFullscreen) Icons.Rounded.CloseFullscreen else Icons.Rounded.Fullscreen,
                                contentDescription = if (isFullscreen) "Sair tela cheia" else "Tela cheia"
                            )
                        }
                    }
                }
            }

            // Right Channel List Panel with ▲ / ▼ Scroll Assist Buttons (hidden in fullscreen)
            if (!isFullscreen) {
                Column(
                    modifier = Modifier
                        .weight(0.36f)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(20.dp))
                        .background(panelBg)
                        .border(1.dp, borderCol, RoundedCornerShape(20.dp))
                        .padding(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.LiveTv,
                                contentDescription = null,
                                tint = accentBlue,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                text = "TV BR/SC (${filteredChannels.size})",
                                color = primaryText,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            // 1-tap BR catalog health sync
                            FilledTonalIconButton(
                                onClick = {
                                    if (!isSyncingBr) {
                                        isSyncingBr = true
                                        syncBanner = "Sincronizando lista BR..."
                                        scope.launch {
                                            val result = iptvRepository.syncPublicBrCatalog()
                                            isSyncingBr = false
                                            syncBanner = result.fold(
                                                onSuccess = { count -> "$count canais BR verificados!" },
                                                onFailure = { err -> err.message ?: "Falha na sincronização BR" }
                                            )
                                        }
                                    }
                                },
                                modifier = Modifier.size(40.dp),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                if (isSyncingBr) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp
                                    )
                                } else {
                                    Icon(Icons.Rounded.Sync, contentDescription = "Sincronizar BR", modifier = Modifier.size(18.dp))
                                }
                            }

                            FilledTonalIconButton(
                                onClick = {
                                    importFeedback = null
                                    showImportDialog = true
                                },
                                modifier = Modifier.size(40.dp),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Icon(Icons.AutoMirrored.Rounded.PlaylistAdd, contentDescription = "Importar M3U", modifier = Modifier.size(18.dp))
                            }
                        }
                    }

                    if (!syncBanner.isNullOrBlank()) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = syncBanner.orEmpty(),
                            color = accentBlue,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    // Group Filter Chips
                    if (groups.size > 1) {
                        Spacer(Modifier.height(6.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            groups.forEach { group ->
                                FilterChip(
                                    selected = selectedGroup == group,
                                    onClick = { selectedGroup = group },
                                    label = {
                                        Text(
                                            text = group,
                                            fontSize = 11.sp,
                                            maxLines = 1,
                                            softWrap = false
                                        )
                                    }
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(6.dp))

                    Box(modifier = Modifier.weight(1f)) {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            contentPadding = PaddingValues(bottom = 44.dp)
                        ) {
                            itemsIndexed(filteredChannels, key = { _, ch -> ch.id }) { idx, channel ->
                                val isCurrent = activeChannel?.id == channel.id
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(58.dp)
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(if (isCurrent) accentBlue.copy(alpha = 0.18f) else cardBg)
                                        .border(
                                            width = if (isCurrent) 1.5.dp else 1.dp,
                                            color = if (isCurrent) accentBlue else borderCol,
                                            shape = RoundedCornerShape(14.dp)
                                        )
                                        .clickable { selectChannel(channel) }
                                        .padding(horizontal = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .width(42.dp)
                                            .height(34.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(if (isCurrent) accentBlue else panelBg),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = channel.channelNumber.ifBlank { "${idx + 1}" },
                                            color = if (isCurrent) Color.White else primaryText,
                                            fontWeight = FontWeight.ExtraBold,
                                            fontSize = 11.sp,
                                            maxLines = 1,
                                            softWrap = false
                                        )
                                    }

                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = channel.name,
                                            color = primaryText,
                                            fontSize = 13.sp,
                                            fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = channel.group,
                                            color = secondaryText,
                                            fontSize = 11.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }

                                    if (isCurrent) {
                                        Surface(
                                            shape = RoundedCornerShape(6.dp),
                                            color = if (useWebFallback) accentBlue else Color(0xFFEF4444)
                                        ) {
                                            Text(
                                                text = if (useWebFallback) "WEB" else "NO AR",
                                                color = Color.White,
                                                fontSize = 9.sp,
                                                fontWeight = FontWeight.ExtraBold,
                                                maxLines = 1,
                                                softWrap = false,
                                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        // ▲ / ▼ Scroll Assist Buttons anchored at bottom-end of channel list
                        Row(
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(top = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Surface(
                                onClick = {
                                    scope.launch {
                                        val target = (listState.firstVisibleItemIndex - 3).coerceAtLeast(0)
                                        listState.animateScrollToItem(target)
                                    }
                                },
                                shape = RoundedCornerShape(10.dp),
                                color = if (isDarkTheme) Color(0xE6171B22) else Color(0xF0FFFFFF),
                                modifier = Modifier
                                    .size(width = 48.dp, height = 36.dp)
                                    .border(1.dp, accentBlue.copy(alpha = 0.65f), RoundedCornerShape(10.dp))
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Rounded.KeyboardArrowUp,
                                        contentDescription = "Subir lista de canais",
                                        tint = primaryText
                                    )
                                }
                            }

                            Surface(
                                onClick = {
                                    scope.launch {
                                        val lastIdx = (filteredChannels.size - 1).coerceAtLeast(0)
                                        val target = (listState.firstVisibleItemIndex + 3).coerceAtMost(lastIdx)
                                        listState.animateScrollToItem(target)
                                    }
                                },
                                shape = RoundedCornerShape(10.dp),
                                color = if (isDarkTheme) Color(0xE6171B22) else Color(0xF0FFFFFF),
                                modifier = Modifier
                                    .size(width = 48.dp, height = 36.dp)
                                    .border(1.dp, accentBlue.copy(alpha = 0.65f), RoundedCornerShape(10.dp))
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Rounded.KeyboardArrowDown,
                                        contentDescription = "Descer lista de canais",
                                        tint = primaryText
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Hybrid WebView Native Fullscreen Overlay
        val activeFs = webFullscreenView
        if (activeFs != null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black)
            ) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        FrameLayout(ctx).apply {
                            (activeFs.parent as? ViewGroup)?.removeView(activeFs)
                            addView(
                                activeFs,
                                FrameLayout.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT
                                )
                            )
                        }
                    }
                )
                FilledTonalButton(
                    onClick = {
                        webFullscreenCallback?.onCustomViewHidden()
                        webFullscreenCallback = null
                        webFullscreenView = null
                    },
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(16.dp)
                        .height(48.dp),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(Icons.Rounded.CloseFullscreen, contentDescription = "Sair tela cheia")
                    Spacer(Modifier.width(6.dp))
                    Text("Sair Tela Cheia", fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                }
            }
        }
    }

    if (showImportDialog) {
        AlertDialog(
            onDismissRequest = { showImportDialog = false },
            title = { Text("Importar Playlist M3U") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Cole uma URL .m3u/.m3u8 ou o conteúdo da playlist:",
                        fontSize = 13.sp
                    )
                    OutlinedTextField(
                        value = importInput,
                        onValueChange = { importInput = it },
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("https://... ou #EXTM3U...") },
                        maxLines = 4
                    )
                    if (!importFeedback.isNullOrBlank()) {
                        Text(
                            text = importFeedback.orEmpty(),
                            color = MaterialTheme.colorScheme.primary,
                            fontSize = 12.sp
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val trimmed = importInput.trim()
                        scope.launch {
                            if (trimmed.startsWith("http://", true) || trimmed.startsWith("https://", true)) {
                                val res = iptvRepository.importFromUrl(trimmed)
                                res.onSuccess { count ->
                                    importFeedback = "$count canais importados!"
                                    showImportDialog = false
                                }.onFailure { err ->
                                    importFeedback = err.message ?: "Erro ao importar URL"
                                }
                            } else {
                                val count = iptvRepository.importFromM3uText(trimmed)
                                if (count > 0) {
                                    importFeedback = "$count canais importados!"
                                    showImportDialog = false
                                } else {
                                    importFeedback = "Nenhum canal válido detectado."
                                }
                            }
                        }
                    }
                ) {
                    Text("Importar")
                }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(
                        onClick = {
                            scope.launch {
                                iptvRepository.loadDefaultFreeChannels()
                                showImportDialog = false
                            }
                        }
                    ) {
                        Text("Padrão BR/SC")
                    }
                    TextButton(onClick = { showImportDialog = false }) {
                        Text("Fechar")
                    }
                }
            }
        )
    }
}

@Composable
private fun PlutoTvContent(
    isDarkTheme: Boolean,
    isTabActive: Boolean,
    onFullscreenChanged: (Boolean) -> Unit,
    onLastMediaChanged: (title: String, url: String) -> Unit,
    modifier: Modifier = Modifier
) {
    var currentUrl by remember { mutableStateOf(PLUTO_TV_URL) }
    var isLoading by remember { mutableStateOf(true) }
    var progress by remember { mutableIntStateOf(0) }
    var canGoBack by remember { mutableStateOf(false) }
    var isExpandedFullscreen by remember { mutableStateOf(false) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var fullscreenView by remember { mutableStateOf<View?>(null) }
    var fullscreenCallback by remember { mutableStateOf<WebChromeClient.CustomViewCallback?>(null) }

    LaunchedEffect(isTabActive) {
        val wv = webViewRef ?: return@LaunchedEffect
        if (isTabActive) {
            wv.onResume()
            onLastMediaChanged("Pluto TV", currentUrl)
        } else {
            wv.evaluateJavascript("document.querySelectorAll('video').forEach(function(v){try{v.pause();}catch(e){}});", null)
            wv.onPause()
        }
    }

    LaunchedEffect(isDarkTheme) {
        webViewRef?.let { wv ->
            WebViewThemeSync.applyTheme(wv, isDark = isDarkTheme, isYouTube = false)
        }
    }

    LaunchedEffect(isExpandedFullscreen, fullscreenView) {
        onFullscreenChanged(isExpandedFullscreen || fullscreenView != null)
    }

    DisposableEffect(Unit) {
        onDispose {
            fullscreenCallback?.onCustomViewHidden()
            webViewRef?.releaseCompletely()
            webViewRef = null
        }
    }

    val surfaceBg = if (isDarkTheme) Color(0xFF07080A) else Color(0xFFEEF1F5)
    val barBg = if (isDarkTheme) Color(0xFF101318) else Color(0xFFFFFFFF)
    val chipBg = if (isDarkTheme) Color(0xFF171B22) else Color(0xFFE6EBF2)
    val borderCol = if (isDarkTheme) Color(0xFF222730) else Color(0xFFD6DCE5)
    val primaryText = if (isDarkTheme) Color(0xFFF3F5F8) else Color(0xFF0E1116)
    val accentBlue = if (isDarkTheme) Color(0xFF2196F3) else Color(0xFF0284C7)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(surfaceBg)
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            if (!isExpandedFullscreen && fullscreenView == null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(44.dp)
                        .background(barBg)
                        .border(1.dp, borderCol)
                        .padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilledTonalIconButton(
                        onClick = { webViewRef?.takeIf { it.canGoBack() }?.goBack() },
                        enabled = canGoBack,
                        modifier = Modifier.size(36.dp),
                        shape = RoundedCornerShape(10.dp),
                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = chipBg,
                            contentColor = primaryText
                        )
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Voltar", modifier = Modifier.size(18.dp))
                    }

                    FilledTonalIconButton(
                        onClick = { webViewRef?.loadUrl(PLUTO_TV_URL) },
                        modifier = Modifier.size(36.dp),
                        shape = RoundedCornerShape(10.dp),
                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = chipBg,
                            contentColor = primaryText
                        )
                    ) {
                        Icon(Icons.Rounded.Home, contentDescription = "Pluto TV Início", modifier = Modifier.size(18.dp))
                    }

                    FilledTonalIconButton(
                        onClick = { webViewRef?.reload() },
                        modifier = Modifier.size(36.dp),
                        shape = RoundedCornerShape(10.dp),
                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = chipBg,
                            contentColor = primaryText
                        )
                    ) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Recarregar Pluto TV", modifier = Modifier.size(18.dp))
                    }

                    Text(
                        text = "Pluto TV — TV & Filmes Gratuitos",
                        color = primaryText,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )

                    FilledTonalButton(
                        onClick = { isExpandedFullscreen = true },
                        modifier = Modifier.height(36.dp),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp)
                    ) {
                        Icon(Icons.Rounded.Fullscreen, contentDescription = "Tela cheia", modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Tela Cheia", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                    }
                }

                if (isLoading) {
                    LinearProgressIndicator(
                        progress = { progress.coerceIn(5, 100) / 100f },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.dp),
                        color = accentBlue,
                        trackColor = Color.Transparent
                    )
                }
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        WebView(ctx).apply {
                            layoutParams = ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT
                            )
                            WebViewThemeSync.enablePersistentCookies(this)
                            configureWebView(
                                webView = this,
                                callbacks = BrowserCallbacks(
                                    onUrlChange = { url -> currentUrl = url },
                                    onProgressChange = { p -> progress = p },
                                    onLoadingChange = { loading -> isLoading = loading },
                                    onNavigationStateChange = { back, _ -> canGoBack = back },
                                    onEnterFullscreen = { view, cb ->
                                        fullscreenView = view
                                        fullscreenCallback = cb
                                    },
                                    onExitFullscreen = {
                                        fullscreenView = null
                                        fullscreenCallback = null
                                    },
                                    shouldInterceptRequest = { _, req ->
                                        AdBlockEngine.interceptRequest(req.url?.toString())
                                    },
                                    shouldOverrideUrl = { _, uri ->
                                        val host = uri.host?.lowercase().orEmpty()
                                        // Block third-party ad/store popups while allowing Pluto TV and auth flows
                                        host.isNotBlank() &&
                                            !host.endsWith("pluto.tv") &&
                                            !host.endsWith("paramount.com") &&
                                            !host.endsWith("cbsinteractive.com") &&
                                            !host.endsWith("google.com")
                                    },
                                    onPageFinishedHook = { wv, _ ->
                                        WebViewThemeSync.applyTheme(wv, isDark = isDarkTheme, isYouTube = false)
                                    }
                                ),
                                userAgentMode = UserAgentMode.MOBILE,
                                isNightMode = isDarkTheme,
                                isYouTube = false
                            )
                            webViewRef = this
                            loadUrl(PLUTO_TV_URL)
                        }
                    }
                )

                if (!isExpandedFullscreen && fullscreenView == null) {
                    Column(
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .padding(end = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        FloatingScrollAssistButton(
                            isUp = true,
                            isNightMode = isDarkTheme,
                            onClick = {
                                webViewRef?.evaluateJavascript(
                                    WebViewThemeSync.buildSmoothScrollJs(-PLUTO_SCROLL_STEP_PX),
                                    null
                                )
                            }
                        )
                        FloatingScrollAssistButton(
                            isUp = false,
                            isNightMode = isDarkTheme,
                            onClick = {
                                webViewRef?.evaluateJavascript(
                                    WebViewThemeSync.buildSmoothScrollJs(PLUTO_SCROLL_STEP_PX),
                                    null
                                )
                            }
                        )
                    }
                }

                if (isExpandedFullscreen && fullscreenView == null) {
                    FilledTonalButton(
                        onClick = { isExpandedFullscreen = false },
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(14.dp)
                            .height(46.dp),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(Icons.Rounded.CloseFullscreen, contentDescription = "Sair tela cheia")
                        Spacer(Modifier.width(6.dp))
                        Text("Sair", fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                    }
                }
            }
        }

        val activeFs = fullscreenView
        if (activeFs != null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black)
            ) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        FrameLayout(ctx).apply {
                            (activeFs.parent as? ViewGroup)?.removeView(activeFs)
                            addView(
                                activeFs,
                                FrameLayout.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT
                                )
                            )
                        }
                    }
                )
                FilledTonalButton(
                    onClick = {
                        fullscreenCallback?.onCustomViewHidden()
                        fullscreenCallback = null
                        fullscreenView = null
                    },
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(16.dp)
                        .height(48.dp),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(Icons.Rounded.CloseFullscreen, contentDescription = "Sair tela cheia")
                    Spacer(Modifier.width(6.dp))
                    Text("Sair Tela Cheia", fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                }
            }
        }
    }
}
