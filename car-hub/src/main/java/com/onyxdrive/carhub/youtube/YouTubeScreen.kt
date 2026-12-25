package com.onyxdrive.carhub.youtube

import android.Manifest
import android.content.pm.PackageManager
import android.speech.SpeechRecognizer
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.widget.FrameLayout
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloseFullscreen
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.ZoomIn
import androidx.compose.material.icons.rounded.ZoomOut
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.onyxdrive.carhub.browser.BrowserCallbacks
import com.onyxdrive.carhub.browser.SpeechRecognitionBridge
import com.onyxdrive.carhub.browser.UserAgentMode
import com.onyxdrive.carhub.browser.WebViewThemeSync
import com.onyxdrive.carhub.browser.configureWebView
import com.onyxdrive.carhub.browser.releaseCompletely
import java.net.URLEncoder

private const val YOUTUBE_HOME_URL = "https://m.youtube.com"
private const val YOUTUBE_SUBSCRIPTIONS_URL = "https://m.youtube.com/feed/subscriptions"
private const val YOUTUBE_LIVE_URL = "https://m.youtube.com/results?search_query=ao+vivo+brasil&sp=EgJAAQ%253D%253D"
private const val YOUTUBE_MUSIC_URL = "https://m.youtube.com/channel/UC-9-kyTW8ZkZNDHQJ6FgpwQ"
private const val YOUTUBE_LOGIN_URL =
    "https://accounts.google.com/ServiceLogin?service=youtube&passive=true&continue=https%3A%2F%2Fm.youtube.com%2F"

private const val MIN_ZOOM_PERCENT = 75
private const val MAX_ZOOM_PERCENT = 155
private const val ZOOM_STEP_PERCENT = 15
private const val DEFAULT_8INCH_ZOOM_PERCENT = 105
private const val SCROLL_STEP_PX = 360

/**
 * Pure helper building a mobile YouTube search URL for voice or quick-bar queries.
 */
fun buildYouTubeSearchUrl(query: String): String {
    val trimmed = query.trim()
    if (trimmed.isEmpty()) return YOUTUBE_HOME_URL
    val encoded = runCatching { URLEncoder.encode(trimmed, "UTF-8") }.getOrDefault(trimmed)
    return "https://m.youtube.com/results?search_query=$encoded"
}

private data class YouTubeQuickChip(
    val label: String,
    val url: String
)

private val YOUTUBE_QUICK_CHIPS = listOf(
    YouTubeQuickChip("Início", YOUTUBE_HOME_URL),
    YouTubeQuickChip("Inscrições", YOUTUBE_SUBSCRIPTIONS_URL),
    YouTubeQuickChip("Ao Vivo", YOUTUBE_LIVE_URL),
    YouTubeQuickChip("Músicas", YOUTUBE_MUSIC_URL)
)

@Composable
fun YouTubeScreen(
    onAudioModeRequested: (url: String, title: String) -> Unit,
    isNightMode: Boolean,
    isDataSaverActive: Boolean = false,
    isTabActive: Boolean = true,
    onLastMediaChanged: (title: String, url: String) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val sponsorBlockClient = remember { SponsorBlockClient() }

    var currentUrl by remember { mutableStateOf(YOUTUBE_HOME_URL) }
    var currentTitle by remember { mutableStateOf("YouTube") }
    var searchQuery by remember { mutableStateOf("") }
    var isLoading by remember { mutableStateOf(true) }
    var progress by remember { mutableIntStateOf(0) }
    var canGoBack by remember { mutableStateOf(false) }
    var zoomPercent by remember { mutableIntStateOf(DEFAULT_8INCH_ZOOM_PERCENT) }
    var isExpandedFullscreen by remember { mutableStateOf(false) }
    var audioModeActive by remember { mutableStateOf(false) }
    var activeChipLabel by remember { mutableStateOf("Início") }

    var isVoiceListening by remember { mutableStateOf(false) }
    var voiceStatus by remember { mutableStateOf<String?>(null) }
    var voiceRecognizer by remember { mutableStateOf<SpeechRecognizer?>(null) }

    var fullscreenCustomView by remember { mutableStateOf<View?>(null) }
    var fullscreenCustomCallback by remember { mutableStateOf<WebChromeClient.CustomViewCallback?>(null) }

    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var speechBridgeRef by remember { mutableStateOf<SpeechRecognitionBridge?>(null) }

    // Chevrolet Onix Plus LTZ OEM Palette
    val surfaceBg = if (isNightMode) Color(0xFF07080A) else Color(0xFFEEF1F5)
    val barBg = if (isNightMode) Color(0xFF101318) else Color(0xFFFFFFFF)
    val chipBg = if (isNightMode) Color(0xFF171B22) else Color(0xFFE6EBF2)
    val borderCol = if (isNightMode) Color(0xFF222730) else Color(0xFFD6DCE5)
    val primaryText = if (isNightMode) Color(0xFFF3F5F8) else Color(0xFF0E1116)
    val secondaryText = if (isNightMode) Color(0xFF9AA3B2) else Color(0xFF4E5868)
    val accentBlue = if (isNightMode) Color(0xFF2196F3) else Color(0xFF0284C7)

    // Notify cockpit "last media" whenever a YouTube video page resolves
    val activeVideoId = remember(currentUrl) { AdBlockEngine.extractVideoId(currentUrl) }
    LaunchedEffect(activeVideoId, currentTitle) {
        if (activeVideoId != null) {
            val cleanTitle = currentTitle.removeSuffix(" - YouTube").trim()
            if (cleanTitle.isNotBlank() && !cleanTitle.equals("YouTube", ignoreCase = true)) {
                onLastMediaChanged(cleanTitle, currentUrl)
            }
        }
    }

    // Fetch SponsorBlock segments silently in the background
    LaunchedEffect(activeVideoId) {
        val videoId = activeVideoId ?: return@LaunchedEffect
        val segments = sponsorBlockClient.fetchSkipSegments(videoId)
        if (segments.isNotEmpty()) {
            val js = SponsorBlockClient.buildAutoSkipJs(segments)
            webViewRef?.post {
                webViewRef?.evaluateJavascript(js, null)
            }
        }
    }

    // Live Day/Night synchronization with Android Auto & Quick Settings
    LaunchedEffect(isNightMode) {
        webViewRef?.let { wv ->
            WebViewThemeSync.applyTheme(wv, isDark = isNightMode, isYouTube = true)
        }
    }

    // Cellular Data Saver quality downgrade
    LaunchedEffect(isDataSaverActive) {
        webViewRef?.evaluateJavascript(WebViewThemeSync.buildYouTubeQualityJs(isDataSaverActive), null)
    }

    // Battery/CPU lifecycle: pause WebView when tab is inactive unless Audio Mode is running
    LaunchedEffect(isTabActive, audioModeActive) {
        val wv = webViewRef ?: return@LaunchedEffect
        if (isTabActive) {
            audioModeActive = false
            wv.onResume()
        } else if (!audioModeActive) {
            wv.evaluateJavascript("document.querySelectorAll('video').forEach(function(v){try{v.pause();}catch(e){}});", null)
            wv.onPause()
        }
    }

    LaunchedEffect(zoomPercent) {
        webViewRef?.settings?.textZoom = zoomPercent
    }

    DisposableEffect(Unit) {
        onDispose {
            runCatching { voiceRecognizer?.destroy() }
            voiceRecognizer = null
            fullscreenCustomCallback?.onCustomViewHidden()
            speechBridgeRef?.destroy()
            webViewRef?.releaseCompletely()
            webViewRef = null
            speechBridgeRef = null
        }
    }

    fun exitCustomFullscreen() {
        fullscreenCustomCallback?.onCustomViewHidden()
        fullscreenCustomCallback = null
        fullscreenCustomView = null
    }

    fun togglePlayerFullscreen() {
        val wv = webViewRef
        if (fullscreenCustomView != null) {
            exitCustomFullscreen()
            return
        }
        isExpandedFullscreen = !isExpandedFullscreen
        if (isExpandedFullscreen && wv != null) {
            wv.evaluateJavascript(
                """
                (function(){
                    var btn = document.querySelector('.ytp-fullscreen-button, .fullscreen-icon');
                    if (btn) btn.click();
                })();
                """.trimIndent(),
                null
            )
        }
    }

    fun submitSearch(raw: String) {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return
        focusManager.clearFocus()
        searchQuery = trimmed
        activeChipLabel = ""
        webViewRef?.loadUrl(buildYouTubeSearchUrl(trimmed))
    }

    fun triggerVoiceSearch() {
        if (isVoiceListening) {
            runCatching { voiceRecognizer?.stopListening() }
            runCatching { voiceRecognizer?.destroy() }
            voiceRecognizer = null
            isVoiceListening = false
            voiceStatus = null
            return
        }

        val hasAudioPermission = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

        if (!hasAudioPermission) {
            voiceStatus = "Permissão de microfone necessária no app Companion"
            return
        }

        isVoiceListening = true
        voiceStatus = "Ouvindo busca por voz (PT-BR)..."
        voiceRecognizer = SpeechRecognitionBridge.startToolbarVoiceSearch(
            context = context,
            languageTag = "pt-BR",
            onPartialResult = { partial -> searchQuery = partial },
            onFinalResult = { spoken ->
                isVoiceListening = false
                voiceStatus = null
                voiceRecognizer = null
                submitSearch(spoken)
            },
            onError = { err ->
                isVoiceListening = false
                voiceStatus = err
                voiceRecognizer = null
            }
        )
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(surfaceBg)
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Compact 48.dp max height top bar (auto-hides in fullscreen)
            if (!isExpandedFullscreen && fullscreenCustomView == null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 48.dp)
                        .height(48.dp)
                        .background(barBg)
                        .border(width = 1.dp, color = borderCol)
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FilledTonalIconButton(
                        onClick = { webViewRef?.takeIf { it.canGoBack() }?.goBack() },
                        enabled = canGoBack,
                        modifier = Modifier.size(40.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = chipBg,
                            contentColor = primaryText
                        )
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Voltar",
                            modifier = Modifier.size(20.dp)
                        )
                    }

                    FilledTonalIconButton(
                        onClick = {
                            activeChipLabel = "Início"
                            webViewRef?.loadUrl(YOUTUBE_HOME_URL)
                        },
                        modifier = Modifier.size(40.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = chipBg,
                            contentColor = primaryText
                        )
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Home,
                            contentDescription = "Início",
                            modifier = Modifier.size(20.dp)
                        )
                    }

                    // Prominent PT-BR Voice Search Button
                    Button(
                        onClick = { triggerVoiceSearch() },
                        modifier = Modifier.height(40.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (isVoiceListening) Color(0xFFEF4444) else accentBlue,
                            contentColor = Color.White
                        ),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Mic,
                            contentDescription = "Busca por Voz",
                            modifier = Modifier.size(19.dp)
                        )
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = if (isVoiceListening) "Ouvindo..." else "Busca por Voz",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Clip
                        )
                    }

                    Spacer(Modifier.weight(1f))

                    // Zoom (- / % / +)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        FilledTonalIconButton(
                            onClick = { zoomPercent = (zoomPercent - ZOOM_STEP_PERCENT).coerceAtLeast(MIN_ZOOM_PERCENT) },
                            enabled = zoomPercent > MIN_ZOOM_PERCENT,
                            modifier = Modifier.size(38.dp),
                            shape = RoundedCornerShape(10.dp),
                            colors = IconButtonDefaults.filledTonalIconButtonColors(
                                containerColor = chipBg,
                                contentColor = primaryText
                            )
                        ) {
                            Icon(Icons.Rounded.ZoomOut, contentDescription = "Diminuir zoom", modifier = Modifier.size(18.dp))
                        }

                        Text(
                            text = "${zoomPercent}%",
                            color = secondaryText,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false
                        )

                        FilledTonalIconButton(
                            onClick = { zoomPercent = (zoomPercent + ZOOM_STEP_PERCENT).coerceAtMost(MAX_ZOOM_PERCENT) },
                            enabled = zoomPercent < MAX_ZOOM_PERCENT,
                            modifier = Modifier.size(38.dp),
                            shape = RoundedCornerShape(10.dp),
                            colors = IconButtonDefaults.filledTonalIconButtonColors(
                                containerColor = chipBg,
                                contentColor = primaryText
                            )
                        ) {
                            Icon(Icons.Rounded.ZoomIn, contentDescription = "Aumentar zoom", modifier = Modifier.size(18.dp))
                        }
                    }

                    // Fullscreen
                    FilledTonalButton(
                        onClick = { togglePlayerFullscreen() },
                        modifier = Modifier.height(40.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = chipBg,
                            contentColor = primaryText
                        ),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Fullscreen,
                            contentDescription = "Tela Cheia",
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = "Tela Cheia",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false
                        )
                    }

                    // Single-line Modo Áudio button (never wraps vertically)
                    Button(
                        onClick = {
                            audioModeActive = true
                            val cleanTitle = currentTitle
                                .removeSuffix(" - YouTube")
                                .trim()
                                .ifBlank { "YouTube • Modo Áudio" }
                            onAudioModeRequested(currentUrl, cleanTitle)
                        },
                        modifier = Modifier.height(40.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFFEF4444),
                            contentColor = Color.White
                        ),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Headphones,
                            contentDescription = "Modo Áudio",
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = "Modo Áudio",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.ExtraBold,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }

                // Secondary compact Quick Chips + Quick Search strip (auto-hides in fullscreen)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(38.dp)
                        .background(surfaceBg)
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        YOUTUBE_QUICK_CHIPS.forEach { chip ->
                            val selected = activeChipLabel == chip.label
                            Surface(
                                onClick = {
                                    activeChipLabel = chip.label
                                    webViewRef?.loadUrl(chip.url)
                                },
                                shape = RoundedCornerShape(10.dp),
                                color = if (selected) accentBlue else chipBg
                            ) {
                                Text(
                                    text = chip.label,
                                    color = if (selected) Color.White else primaryText,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }

                    // Compact quick search input
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .height(32.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(barBg)
                            .border(1.dp, borderCol, RoundedCornerShape(10.dp))
                            .padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Search,
                            contentDescription = null,
                            tint = secondaryText,
                            modifier = Modifier.size(16.dp)
                        )
                        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                            if (searchQuery.isEmpty()) {
                                Text(
                                    text = "Buscar vídeos no YouTube...",
                                    color = secondaryText,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            BasicTextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                singleLine = true,
                                textStyle = TextStyle(
                                    color = primaryText,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium
                                ),
                                cursorBrush = SolidColor(accentBlue),
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                keyboardActions = KeyboardActions(onSearch = { submitSearch(searchQuery) }),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        if (searchQuery.isNotEmpty()) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Limpar busca",
                                tint = secondaryText,
                                modifier = Modifier
                                    .size(16.dp)
                                    .clickable { searchQuery = "" }
                            )
                        }
                    }
                }

                if (isLoading) {
                    LinearProgressIndicator(
                        progress = { progress.coerceIn(5, 100) / 100f },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.dp),
                        color = Color(0xFFEF4444),
                        trackColor = Color.Transparent
                    )
                }

                AnimatedVisibility(visible = voiceStatus != null) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(accentBlue.copy(alpha = 0.16f))
                            .padding(horizontal = 12.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = voiceStatus.orEmpty(),
                            color = primaryText,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Fechar",
                            tint = primaryText,
                            modifier = Modifier
                                .size(18.dp)
                                .clickable { voiceStatus = null }
                        )
                    }
                }
            }

            // Dedicated YouTube WebView with persistent CookieManager, CHROME_MOBILE_UA, AdBlock & ThemeSync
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

                            lateinit var bridge: SpeechRecognitionBridge
                            bridge = SpeechRecognitionBridge(this) { _ ->
                                val granted = ContextCompat.checkSelfPermission(
                                    ctx,
                                    Manifest.permission.RECORD_AUDIO
                                ) == PackageManager.PERMISSION_GRANTED
                                bridge.onPermissionResult(granted)
                            }
                            speechBridgeRef = bridge

                            WebViewThemeSync.enablePersistentCookies(this)

                            configureWebView(
                                webView = this,
                                callbacks = BrowserCallbacks(
                                    onUrlChange = { url -> currentUrl = url },
                                    onTitleChange = { title ->
                                        if (!title.isNullOrBlank()) currentTitle = title
                                    },
                                    onProgressChange = { p -> progress = p },
                                    onLoadingChange = { loading -> isLoading = loading },
                                    onNavigationStateChange = { back, _ -> canGoBack = back },
                                    onEnterFullscreen = { view, callback ->
                                        fullscreenCustomView = view
                                        fullscreenCustomCallback = callback
                                    },
                                    onExitFullscreen = {
                                        fullscreenCustomView = null
                                        fullscreenCustomCallback = null
                                    },
                                    onAudioPermissionRequest = { request: PermissionRequest ->
                                        val granted = ContextCompat.checkSelfPermission(
                                            ctx,
                                            Manifest.permission.RECORD_AUDIO
                                        ) == PackageManager.PERMISSION_GRANTED
                                        if (granted) request.grant(request.resources) else request.deny()
                                    },
                                    shouldInterceptRequest = { _, request ->
                                        AdBlockEngine.interceptRequest(request.url?.toString())
                                    },
                                    onPageFinishedHook = { wv, _ ->
                                        WebViewThemeSync.applyTheme(wv, isDark = isNightMode, isYouTube = true)
                                        wv.evaluateJavascript(AdBlockEngine.COSMETIC_AND_SKIP_JS, null)
                                        if (isDataSaverActive) {
                                            wv.evaluateJavascript(WebViewThemeSync.buildYouTubeQualityJs(true), null)
                                        }
                                    }
                                ),
                                userAgentMode = UserAgentMode.MOBILE,
                                isNightMode = isNightMode,
                                isYouTube = true,
                                speechBridge = bridge,
                                textZoomPercent = zoomPercent
                            )

                            webViewRef = this
                            loadUrl(YOUTUBE_HOME_URL)
                        }
                    }
                )

                // Right-edge floating ▲ and ▼ smooth scroll assist buttons for MyLink 3 touchscreens
                if (!isExpandedFullscreen && fullscreenCustomView == null) {
                    Column(
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .padding(end = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        FloatingScrollAssistButton(
                            isUp = true,
                            isNightMode = isNightMode,
                            onClick = {
                                webViewRef?.evaluateJavascript(
                                    WebViewThemeSync.buildSmoothScrollJs(-SCROLL_STEP_PX),
                                    null
                                )
                            }
                        )
                        FloatingScrollAssistButton(
                            isUp = false,
                            isNightMode = isNightMode,
                            onClick = {
                                webViewRef?.evaluateJavascript(
                                    WebViewThemeSync.buildSmoothScrollJs(SCROLL_STEP_PX),
                                    null
                                )
                            }
                        )
                    }
                }

                // Floating exit controls when in expanded car fullscreen mode
                if (isExpandedFullscreen && fullscreenCustomView == null) {
                    Row(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = {
                                audioModeActive = true
                                val cleanTitle = currentTitle
                                    .removeSuffix(" - YouTube")
                                    .trim()
                                    .ifBlank { "YouTube • Modo Áudio" }
                                onAudioModeRequested(currentUrl, cleanTitle)
                            },
                            modifier = Modifier.height(48.dp),
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0xCCEF4444),
                                contentColor = Color.White
                            )
                        ) {
                            Icon(Icons.Rounded.Headphones, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Modo Áudio", fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                        }

                        FilledTonalButton(
                            onClick = { isExpandedFullscreen = false },
                            modifier = Modifier.height(48.dp),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Icon(Icons.Rounded.CloseFullscreen, contentDescription = "Sair da tela cheia", modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Sair", fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                        }
                    }
                }
            }
        }

        // Native HTML5 Fullscreen Custom View Overlay
        val activeFsView = fullscreenCustomView
        if (activeFsView != null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black)
            ) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        FrameLayout(ctx).apply {
                            (activeFsView.parent as? ViewGroup)?.removeView(activeFsView)
                            addView(
                                activeFsView,
                                FrameLayout.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT
                                )
                            )
                        }
                    }
                )

                FilledTonalButton(
                    onClick = { exitCustomFullscreen() },
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(16.dp)
                        .height(48.dp),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(Icons.Rounded.CloseFullscreen, contentDescription = "Sair tela cheia")
                    Spacer(Modifier.width(8.dp))
                    Text("Sair Tela Cheia", fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                }
            }
        }
    }
}

/**
 * Shared 1-time Google / YouTube login WebView consumed by `:phone-companion` (and usable in-hub).
 * Uses [WebViewThemeSync.CHROME_MOBILE_UA] (no `wv` token) and flushes the process-shared
 * [CookieManager] so signing in once on the phone automatically authenticates YouTube in the car.
 */
@Composable
fun YouTubeLoginWebView(
    isDarkTheme: Boolean,
    onLoginDetected: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    var isLoading by remember { mutableStateOf(true) }
    var progress by remember { mutableIntStateOf(0) }
    var loginDetected by remember { mutableStateOf(WebViewThemeSync.hasYouTubeSessionCookies()) }
    var callbackFired by remember { mutableStateOf(false) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    val surfaceBg = if (isDarkTheme) Color(0xFF07080A) else Color(0xFFEEF1F5)
    val barBg = if (isDarkTheme) Color(0xFF101318) else Color(0xFFFFFFFF)
    val borderCol = if (isDarkTheme) Color(0xFF222730) else Color(0xFFD6DCE5)
    val primaryText = if (isDarkTheme) Color(0xFFF3F5F8) else Color(0xFF0E1116)
    val accentBlue = if (isDarkTheme) Color(0xFF2196F3) else Color(0xFF0284C7)

    DisposableEffect(Unit) {
        onDispose {
            runCatching { CookieManager.getInstance().flush() }
            webViewRef?.releaseCompletely()
            webViewRef = null
        }
    }

    fun inspectSession(url: String?) {
        runCatching { CookieManager.getInstance().flush() }
        val hasCookies = WebViewThemeSync.hasYouTubeSessionCookies()
        if (hasCookies) {
            loginDetected = true
            val onYouTubeHost = url?.contains("youtube.com", ignoreCase = true) == true
            if (onYouTubeHost && !callbackFired) {
                callbackFired = true
                onLoginDetected()
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(surfaceBg)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp)
                .background(barBg)
                .border(1.dp, borderCol)
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            FilledTonalIconButton(
                onClick = onClose,
                modifier = Modifier.size(40.dp),
                shape = RoundedCornerShape(12.dp)
            ) {
                Icon(Icons.Rounded.Close, contentDescription = "Fechar login")
            }

            Text(
                text = "Conectar conta do YouTube",
                color = primaryText,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )

            if (loginDetected) {
                Button(
                    onClick = {
                        if (!callbackFired) {
                            callbackFired = true
                            onLoginDetected()
                        }
                        onClose()
                    },
                    modifier = Modifier.height(38.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFF16A34A),
                        contentColor = Color.White
                    ),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp)
                ) {
                    Icon(Icons.Rounded.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(5.dp))
                    Text("Conectado", fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                }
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

        AndroidView(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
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
                            onUrlChange = { url -> inspectSession(url) },
                            onProgressChange = { p -> progress = p },
                            onLoadingChange = { loading -> isLoading = loading },
                            onPageFinishedHook = { wv, url ->
                                WebViewThemeSync.applyTheme(
                                    wv,
                                    isDark = isDarkTheme,
                                    isYouTube = url?.contains("youtube.com", ignoreCase = true) == true
                                )
                                inspectSession(url)
                            }
                        ),
                        userAgentMode = UserAgentMode.MOBILE,
                        isNightMode = isDarkTheme,
                        isYouTube = false
                    )

                    webViewRef = this
                    loadUrl(YOUTUBE_LOGIN_URL)
                }
            }
        )
    }
}

@Composable
internal fun FloatingScrollAssistButton(
    isUp: Boolean,
    isNightMode: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val bg = if (isNightMode) Color(0xCC101318) else Color(0xDDFFFFFF)
    val border = if (isNightMode) Color(0x882196F3) else Color(0x880284C7)
    val tint = if (isNightMode) Color(0xFFF3F5F8) else Color(0xFF0E1116)

    Box(
        modifier = modifier
            .size(48.dp)
            .clip(CircleShape)
            .background(bg)
            .border(1.25.dp, border, CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = if (isUp) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
            contentDescription = if (isUp) "Rolar para cima" else "Rolar para baixo",
            tint = tint,
            modifier = Modifier.size(28.dp)
        )
    }
}
