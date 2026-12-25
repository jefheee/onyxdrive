package com.onyxdrive.carhub.youtube

import android.Manifest
import android.content.pm.PackageManager
import android.view.View
import android.view.ViewGroup
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.widget.FrameLayout
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CloseFullscreen
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.ZoomIn
import androidx.compose.material.icons.rounded.ZoomOut
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.onyxdrive.carhub.browser.BrowserCallbacks
import com.onyxdrive.carhub.browser.SpeechRecognitionBridge
import com.onyxdrive.carhub.browser.UserAgentMode
import com.onyxdrive.carhub.browser.applyDarkMode
import com.onyxdrive.carhub.browser.configureWebView
import com.onyxdrive.carhub.browser.releaseCompletely

private const val YOUTUBE_HOME_URL = "https://m.youtube.com"
private const val MIN_ZOOM_PERCENT = 75
private const val MAX_ZOOM_PERCENT = 155
private const val ZOOM_STEP_PERCENT = 15
private const val DEFAULT_8INCH_ZOOM_PERCENT = 110

@Composable
fun YouTubeScreen(
    onAudioModeRequested: (url: String, title: String) -> Unit,
    isNightMode: Boolean,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val sponsorBlockClient = remember { SponsorBlockClient() }

    var currentUrl by remember { mutableStateOf(YOUTUBE_HOME_URL) }
    var currentTitle by remember { mutableStateOf("YouTube") }
    var isLoading by remember { mutableStateOf(true) }
    var progress by remember { mutableIntStateOf(0) }
    var canGoBack by remember { mutableStateOf(false) }
    var zoomPercent by remember { mutableIntStateOf(DEFAULT_8INCH_ZOOM_PERCENT) }
    var adBlockEnabled by remember { mutableStateOf(true) }
    var sponsorBlockEnabled by remember { mutableStateOf(true) }
    var blockedAdsCount by remember { mutableIntStateOf(0) }
    var isExpandedFullscreen by remember { mutableStateOf(false) }

    var fullscreenCustomView by remember { mutableStateOf<View?>(null) }
    var fullscreenCustomCallback by remember { mutableStateOf<WebChromeClient.CustomViewCallback?>(null) }

    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var speechBridgeRef by remember { mutableStateOf<SpeechRecognitionBridge?>(null) }

    val surfaceBg = if (isNightMode) Color(0xFF0E1117) else MaterialTheme.colorScheme.background
    val barBg = if (isNightMode) Color(0xFF171B24) else MaterialTheme.colorScheme.surfaceContainerHigh
    val chipBg = if (isNightMode) Color(0xFF222938) else MaterialTheme.colorScheme.surfaceContainer
    val primaryText = if (isNightMode) Color(0xFFF3F6FA) else MaterialTheme.colorScheme.onSurface

    // Fetch SponsorBlock segments whenever a YouTube video ID changes
    val activeVideoId = remember(currentUrl) { AdBlockEngine.extractVideoId(currentUrl) }
    LaunchedEffect(activeVideoId, sponsorBlockEnabled) {
        val videoId = activeVideoId ?: return@LaunchedEffect
        if (!sponsorBlockEnabled) return@LaunchedEffect
        val segments = sponsorBlockClient.fetchSkipSegments(videoId)
        if (segments.isNotEmpty()) {
            val js = SponsorBlockClient.buildAutoSkipJs(segments)
            webViewRef?.post {
                webViewRef?.evaluateJavascript(js, null)
            }
        }
    }

    LaunchedEffect(isNightMode) {
        webViewRef?.applyDarkMode(isNightMode)
    }

    LaunchedEffect(zoomPercent) {
        webViewRef?.settings?.textZoom = zoomPercent
    }

    DisposableEffect(Unit) {
        onDispose {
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
            // Also request native HTML5 video fullscreen if a video element is playing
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

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(surfaceBg)
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Top Car Control Bar (hidden when user expands full viewport)
            if (!isExpandedFullscreen) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(barBg)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilledTonalIconButton(
                        onClick = { webViewRef?.takeIf { it.canGoBack() }?.goBack() },
                        enabled = canGoBack,
                        modifier = Modifier.size(56.dp),
                        shape = RoundedCornerShape(18.dp),
                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = chipBg,
                            contentColor = primaryText
                        )
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Voltar")
                    }

                    FilledTonalIconButton(
                        onClick = { webViewRef?.loadUrl(YOUTUBE_HOME_URL) },
                        modifier = Modifier.size(56.dp),
                        shape = RoundedCornerShape(18.dp),
                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = chipBg,
                            contentColor = primaryText
                        )
                    ) {
                        Icon(Icons.Rounded.Home, contentDescription = "YouTube Início")
                    }

                    FilledTonalIconButton(
                        onClick = { webViewRef?.reload() },
                        modifier = Modifier.size(56.dp),
                        shape = RoundedCornerShape(18.dp),
                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = chipBg,
                            contentColor = primaryText
                        )
                    ) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Recarregar")
                    }

                    // Title + AdBlock Badge
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 4.dp)
                    ) {
                        Text(
                            text = currentTitle.ifBlank { "YouTube" },
                            color = primaryText,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Surface(
                                onClick = { adBlockEnabled = !adBlockEnabled },
                                shape = RoundedCornerShape(10.dp),
                                color = if (adBlockEnabled) Color(0xFF1B5E20) else chipBg
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Shield,
                                        contentDescription = null,
                                        tint = Color.White,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Text(
                                        text = if (adBlockEnabled) "AdBlock ($blockedAdsCount)" else "AdBlock Off",
                                        color = Color.White,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }

                            Surface(
                                onClick = { sponsorBlockEnabled = !sponsorBlockEnabled },
                                shape = RoundedCornerShape(10.dp),
                                color = if (sponsorBlockEnabled) Color(0xFF1E3A5F) else chipBg
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.FastForward,
                                        contentDescription = null,
                                        tint = Color.White,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Text(
                                        text = if (sponsorBlockEnabled) "SponsorBlock" else "SB Off",
                                        color = Color.White,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        }
                    }

                    // 8" Screen Zoom Controls (- / % / +)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        FilledTonalIconButton(
                            onClick = { zoomPercent = (zoomPercent - ZOOM_STEP_PERCENT).coerceAtLeast(MIN_ZOOM_PERCENT) },
                            enabled = zoomPercent > MIN_ZOOM_PERCENT,
                            modifier = Modifier.size(56.dp),
                            shape = RoundedCornerShape(16.dp),
                            colors = IconButtonDefaults.filledTonalIconButtonColors(
                                containerColor = chipBg,
                                contentColor = primaryText
                            )
                        ) {
                            Icon(Icons.Rounded.ZoomOut, contentDescription = "Diminuir escala")
                        }

                        Text(
                            text = "${zoomPercent}%",
                            color = primaryText,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.width(42.dp)
                        )

                        FilledTonalIconButton(
                            onClick = { zoomPercent = (zoomPercent + ZOOM_STEP_PERCENT).coerceAtMost(MAX_ZOOM_PERCENT) },
                            enabled = zoomPercent < MAX_ZOOM_PERCENT,
                            modifier = Modifier.size(56.dp),
                            shape = RoundedCornerShape(16.dp),
                            colors = IconButtonDefaults.filledTonalIconButtonColors(
                                containerColor = chipBg,
                                contentColor = primaryText
                            )
                        ) {
                            Icon(Icons.Rounded.ZoomIn, contentDescription = "Aumentar escala")
                        }
                    }

                    // Large Fullscreen Button
                    FilledTonalButton(
                        onClick = { togglePlayerFullscreen() },
                        modifier = Modifier.height(56.dp),
                        shape = RoundedCornerShape(18.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Fullscreen,
                            contentDescription = "Tela cheia",
                            modifier = Modifier.size(24.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("Tela Cheia", fontWeight = FontWeight.Bold)
                    }

                    // 1-Tap "Modo Áudio" Button
                    Button(
                        onClick = {
                            val cleanTitle = currentTitle
                                .removeSuffix(" - YouTube")
                                .trim()
                                .ifBlank { "YouTube Áudio" }
                            onAudioModeRequested(currentUrl, cleanTitle)
                        },
                        modifier = Modifier.height(56.dp),
                        shape = RoundedCornerShape(18.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFFFF0033),
                            contentColor = Color.White
                        ),
                        contentPadding = PaddingValues(horizontal = 16.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Headphones,
                            contentDescription = "Modo Áudio",
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "Modo Áudio",
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 14.sp
                        )
                    }
                }

                if (isLoading) {
                    LinearProgressIndicator(
                        progress = { progress.coerceIn(5, 100) / 100f },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp),
                        color = Color(0xFFFF0033),
                        trackColor = Color.Transparent
                    )
                }
            }

            // Dedicated YouTube WebView with AdBlock & SponsorBlock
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
                                        if (adBlockEnabled) {
                                            val blocked = AdBlockEngine.interceptRequest(request.url?.toString())
                                            if (blocked != null) {
                                                blockedAdsCount += 1
                                            }
                                            blocked
                                        } else {
                                            null
                                        }
                                    },
                                    onPageFinishedHook = { wv, _ ->
                                        if (adBlockEnabled) {
                                            wv.evaluateJavascript(AdBlockEngine.COSMETIC_AND_SKIP_JS, null)
                                        }
                                    }
                                ),
                                userAgentMode = UserAgentMode.MOBILE,
                                isNightMode = isNightMode,
                                speechBridge = bridge,
                                textZoomPercent = zoomPercent
                            )

                            webViewRef = this
                            loadUrl(YOUTUBE_HOME_URL)
                        }
                    }
                )

                // Floating exit button when in expanded car fullscreen mode
                if (isExpandedFullscreen && fullscreenCustomView == null) {
                    Row(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(14.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = {
                                val cleanTitle = currentTitle
                                    .removeSuffix(" - YouTube")
                                    .trim()
                                    .ifBlank { "YouTube Áudio" }
                                onAudioModeRequested(currentUrl, cleanTitle)
                            },
                            modifier = Modifier.height(52.dp),
                            shape = RoundedCornerShape(22.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0xCCFF0033),
                                contentColor = Color.White
                            )
                        ) {
                            Icon(Icons.Rounded.Headphones, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("Modo Áudio", fontWeight = FontWeight.Bold)
                        }

                        FilledTonalButton(
                            onClick = { isExpandedFullscreen = false },
                            modifier = Modifier.height(52.dp),
                            shape = RoundedCornerShape(22.dp)
                        ) {
                            Icon(Icons.Rounded.CloseFullscreen, contentDescription = "Sair da tela cheia")
                            Spacer(Modifier.width(6.dp))
                            Text("Sair", fontWeight = FontWeight.Bold)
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
                        .height(56.dp),
                    shape = RoundedCornerShape(24.dp)
                ) {
                    Icon(Icons.Rounded.CloseFullscreen, contentDescription = "Sair tela cheia")
                    Spacer(Modifier.width(8.dp))
                    Text("Sair Tela Cheia", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}
