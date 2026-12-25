package com.onyxdrive.carhub.browser

import android.Manifest
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.speech.SpeechRecognizer
import android.view.View
import android.view.ViewGroup
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.widget.FrameLayout
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloseFullscreen
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material.icons.rounded.Tab
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.onyxdrive.carhub.youtube.FloatingScrollAssistButton
import kotlinx.coroutines.launch

private const val BROWSER_SCROLL_STEP_PX = 360

@Composable
fun BrowserScreen(
    bookmarkRepository: BookmarkRepository,
    initialUrl: String?,
    onNavigateHome: () -> Unit,
    isDarkTheme: Boolean = (LocalConfiguration.current.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES,
    isTabActive: Boolean = true,
    onLastMediaChanged: (title: String, url: String) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val scope = rememberCoroutineScope()

    val bookmarkManager = remember(bookmarkRepository) { BookmarkManager(bookmarkRepository) }
    val tabManager = remember(context) { TabManager(context) }

    val bookmarks by bookmarkRepository.bookmarksFlow.collectAsState(initial = BookmarkRepository.DEFAULT_BOOKMARKS)
    val tabs by tabManager.tabsFlow.collectAsState()
    val activeTabId by tabManager.activeTabIdFlow.collectAsState()
    val activeTab = remember(tabs, activeTabId) { tabs.firstOrNull { it.id == activeTabId } }

    var addressInput by remember { mutableStateOf(initialUrl.orEmpty()) }
    var showTabDrawer by remember { mutableStateOf(false) }
    var isVoiceListening by remember { mutableStateOf(false) }
    var voiceStatusMessage by remember { mutableStateOf<String?>(null) }
    var activeVoiceRecognizer by remember { mutableStateOf<SpeechRecognizer?>(null) }

    var fullscreenView by remember { mutableStateOf<View?>(null) }
    var fullscreenCallback by remember { mutableStateOf<WebChromeClient.CustomViewCallback?>(null) }

    LaunchedEffect(Unit) {
        tabManager.ensureInitialTab(initialUrl)
    }

    LaunchedEffect(initialUrl) {
        if (!initialUrl.isNullOrBlank()) {
            val target = BookmarkManager.formatNavigableUrl(initialUrl)
            if (tabManager.activeTab?.url != target) {
                tabManager.ensureInitialTab(target)
                tabManager.loadUrlInActiveTab(target)
            }
        }
    }

    LaunchedEffect(activeTab?.id, activeTab?.url) {
        val url = activeTab?.url.orEmpty()
        addressInput = url
        if (BookmarkManager.isActiveWebsiteUrl(url)) {
            val title = activeTab?.title?.takeIf { it.isNotBlank() } ?: BookmarkManager.displayTitleForUrl(url)
            onLastMediaChanged(title, url)
        }
    }

    // Live Day/Night synchronization across all WebView tabs
    LaunchedEffect(isDarkTheme) {
        tabManager.applyThemeToAll(isDarkTheme)
    }

    // Pause inactive WebViews to save battery & CPU when user leaves this tab
    LaunchedEffect(isTabActive) {
        if (isTabActive) {
            tabManager.resumeActive()
        } else {
            tabManager.pauseAll()
        }
    }

    DisposableEffect(tabManager) {
        onDispose {
            runCatching { activeVoiceRecognizer?.destroy() }
            activeVoiceRecognizer = null
            fullscreenCallback?.onCustomViewHidden()
            tabManager.releaseAll()
        }
    }

    // Chevrolet Onix Plus LTZ OEM Palette
    val surfaceBg = if (isDarkTheme) Color(0xFF07080A) else Color(0xFFEEF1F5)
    val toolbarBg = if (isDarkTheme) Color(0xFF101318) else Color(0xFFFFFFFF)
    val cardBg = if (isDarkTheme) Color(0xFF171B22) else Color(0xFFE6EBF2)
    val borderCol = if (isDarkTheme) Color(0xFF222730) else Color(0xFFD6DCE5)
    val primaryText = if (isDarkTheme) Color(0xFFF3F5F8) else Color(0xFF0E1116)
    val secondaryText = if (isDarkTheme) Color(0xFF9AA3B2) else Color(0xFF4E5868)
    val accentBlue = if (isDarkTheme) Color(0xFF2196F3) else Color(0xFF0284C7)

    val currentUrl = activeTab?.url.orEmpty()
    val matchingBookmark = remember(bookmarks, currentUrl) {
        bookmarks.firstOrNull { it.url.equals(currentUrl, ignoreCase = true) }
    }

    fun exitFullscreen() {
        fullscreenCallback?.onCustomViewHidden()
        fullscreenCallback = null
        fullscreenView = null
    }

    fun triggerVoiceSearch() {
        if (isVoiceListening) {
            runCatching { activeVoiceRecognizer?.stopListening() }
            runCatching { activeVoiceRecognizer?.destroy() }
            activeVoiceRecognizer = null
            isVoiceListening = false
            return
        }

        val hasAudioPermission = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

        if (!hasAudioPermission) {
            voiceStatusMessage = "Ative a permissão de Microfone no app Companion"
            return
        }

        isVoiceListening = true
        voiceStatusMessage = "Ouvindo busca por voz (PT-BR)..."
        activeVoiceRecognizer = SpeechRecognitionBridge.startToolbarVoiceSearch(
            context = context,
            languageTag = "pt-BR",
            onPartialResult = { partial -> addressInput = partial },
            onFinalResult = { spoken ->
                isVoiceListening = false
                voiceStatusMessage = null
                activeVoiceRecognizer = null
                addressInput = spoken
                tabManager.loadUrlInActiveTab(spoken)
            },
            onError = { msg ->
                isVoiceListening = false
                voiceStatusMessage = msg
                activeVoiceRecognizer = null
            }
        )
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(surfaceBg)
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Compact OEM Car Browser Toolbar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(toolbarBg)
                    .border(1.dp, borderCol)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                CarToolbarIconButton(
                    icon = Icons.Rounded.Home,
                    contentDescription = "Início do Navegador",
                    onClick = {
                        if (currentUrl.isNotBlank()) {
                            tabManager.showStartPageInActiveTab()
                        } else {
                            onNavigateHome()
                        }
                    },
                    containerColor = cardBg,
                    contentColor = primaryText
                )

                CarToolbarIconButton(
                    icon = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "Voltar",
                    enabled = activeTab?.canGoBack == true || currentUrl.isNotBlank(),
                    onClick = { tabManager.goBack() },
                    containerColor = cardBg,
                    contentColor = primaryText
                )

                CarToolbarIconButton(
                    icon = Icons.AutoMirrored.Rounded.ArrowForward,
                    contentDescription = "Avançar",
                    enabled = activeTab?.canGoForward == true,
                    onClick = { tabManager.goForward() },
                    containerColor = cardBg,
                    contentColor = primaryText
                )

                CarToolbarIconButton(
                    icon = if (activeTab?.isLoading == true) Icons.Rounded.Close else Icons.Rounded.Refresh,
                    contentDescription = if (activeTab?.isLoading == true) "Parar" else "Recarregar",
                    enabled = currentUrl.isNotBlank(),
                    onClick = { tabManager.reloadOrStop() },
                    containerColor = cardBg,
                    contentColor = primaryText
                )

                // Editable Address / Search Bar
                OutlinedTextField(
                    value = addressInput,
                    onValueChange = { addressInput = it },
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp),
                    singleLine = true,
                    placeholder = {
                        Text(
                            text = "Pesquisar ou digitar URL (Netflix, Globoplay...)",
                            color = secondaryText,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    trailingIcon = {
                        if (addressInput.isNotBlank()) {
                            FilledTonalIconButton(
                                onClick = { addressInput = "" },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(Icons.Rounded.Close, contentDescription = "Limpar", modifier = Modifier.size(16.dp))
                            }
                        }
                    },
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = cardBg,
                        unfocusedContainerColor = cardBg,
                        focusedTextColor = primaryText,
                        unfocusedTextColor = primaryText,
                        focusedBorderColor = accentBlue,
                        unfocusedBorderColor = borderCol
                    ),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(
                        onGo = {
                            focusManager.clearFocus()
                            if (addressInput.isNotBlank()) {
                                tabManager.loadUrlInActiveTab(addressInput)
                            }
                        }
                    )
                )

                // Voice Search Button
                CarToolbarIconButton(
                    icon = Icons.Rounded.Mic,
                    contentDescription = "Busca por voz",
                    onClick = { triggerVoiceSearch() },
                    containerColor = if (isVoiceListening) Color(0xFFEF4444) else cardBg,
                    contentColor = if (isVoiceListening) Color.White else primaryText
                )

                // Bookmark Toggle Button
                CarToolbarIconButton(
                    icon = if (matchingBookmark != null) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                    contentDescription = "Favoritar página",
                    enabled = BookmarkManager.isActiveWebsiteUrl(currentUrl),
                    onClick = {
                        scope.launch {
                            if (matchingBookmark != null) {
                                bookmarkManager.removeBookmark(matchingBookmark.id)
                            } else {
                                bookmarkManager.addBookmarkFromUrl(currentUrl, activeTab?.title)
                            }
                        }
                    },
                    containerColor = cardBg,
                    contentColor = if (matchingBookmark != null) Color(0xFFD4A017) else primaryText
                )

                // User-Agent Switcher (Mobile / Desktop / Android TV)
                val uaMode = activeTab?.userAgentMode ?: UserAgentMode.MOBILE
                FilledTonalButton(
                    onClick = { tabManager.cycleUserAgentInActiveTab() },
                    modifier = Modifier.height(48.dp),
                    shape = RoundedCornerShape(14.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Devices,
                        contentDescription = "Perfil de navegador",
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = uaMode.shortLabel,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        maxLines = 1,
                        softWrap = false
                    )
                }

                // Multi-Tab Switcher Button
                FilledTonalButton(
                    onClick = { showTabDrawer = !showTabDrawer },
                    modifier = Modifier.height(48.dp),
                    shape = RoundedCornerShape(14.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Tab,
                        contentDescription = "Abas abertas",
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = "${tabs.size}",
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }

            // Loading progress bar
            if (activeTab?.isLoading == true) {
                LinearProgressIndicator(
                    progress = { (activeTab.progress.coerceIn(5, 100)) / 100f },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp),
                    color = accentBlue,
                    trackColor = Color.Transparent
                )
            }

            // Voice feedback banner
            AnimatedVisibility(visible = voiceStatusMessage != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(accentBlue.copy(alpha = 0.16f))
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = voiceStatusMessage.orEmpty(),
                        color = primaryText,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium
                    )
                    FilledTonalIconButton(
                        onClick = { voiceStatusMessage = null },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(Icons.Rounded.Close, contentDescription = "Fechar aviso", modifier = Modifier.size(16.dp))
                    }
                }
            }

            // Main Content: Start Page Bookmarks Hub OR Active WebView
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                if (activeTab == null || activeTab.url.isBlank()) {
                    BookmarksStartPage(
                        bookmarks = bookmarks,
                        cardBg = toolbarBg,
                        borderCol = borderCol,
                        primaryText = primaryText,
                        secondaryText = secondaryText,
                        onOpenBookmark = { item -> tabManager.loadUrlInActiveTab(item.url) },
                        onResetDefaults = { scope.launch { bookmarkManager.resetDefaults() } }
                    )
                } else {
                    val tabId = activeTab.id
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { ctx ->
                            FrameLayout(ctx).apply {
                                layoutParams = ViewGroup.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT
                                )
                            }
                        },
                        update = { container ->
                            val webView = tabManager.getOrCreateWebView(
                                tabId = tabId,
                                isNightMode = isDarkTheme,
                                callbacksBuilder = { currentTabId ->
                                    BrowserCallbacks(
                                        onUrlChange = { url ->
                                            tabManager.updateTab(currentTabId) { it.copy(url = url) }
                                        },
                                        onTitleChange = { title ->
                                            if (!title.isNullOrBlank()) {
                                                tabManager.updateTab(currentTabId) { it.copy(title = title) }
                                            }
                                        },
                                        onProgressChange = { progress ->
                                            tabManager.updateTab(currentTabId) { it.copy(progress = progress) }
                                        },
                                        onLoadingChange = { loading ->
                                            tabManager.updateTab(currentTabId) { it.copy(isLoading = loading) }
                                        },
                                        onNavigationStateChange = { back, forward ->
                                            tabManager.updateTab(currentTabId) {
                                                it.copy(canGoBack = back, canGoForward = forward)
                                            }
                                        },
                                        onEnterFullscreen = { view, callback ->
                                            fullscreenView = view
                                            fullscreenCallback = callback
                                        },
                                        onExitFullscreen = {
                                            fullscreenView = null
                                            fullscreenCallback = null
                                        },
                                        onAudioPermissionRequest = { request: PermissionRequest ->
                                            val granted = ContextCompat.checkSelfPermission(
                                                context,
                                                Manifest.permission.RECORD_AUDIO
                                            ) == PackageManager.PERMISSION_GRANTED
                                            if (granted) {
                                                request.grant(request.resources)
                                            } else {
                                                request.deny()
                                            }
                                        },
                                        onPageFinishedHook = { wv, url ->
                                            val isYt = url?.contains("youtube.com", ignoreCase = true) == true
                                            WebViewThemeSync.applyTheme(wv, isDark = isDarkTheme, isYouTube = isYt)
                                        }
                                    )
                                },
                                onRequestSpeechPermission = { reqTabId, _ ->
                                    val granted = ContextCompat.checkSelfPermission(
                                        context,
                                        Manifest.permission.RECORD_AUDIO
                                    ) == PackageManager.PERMISSION_GRANTED
                                    tabManager.getSpeechBridge(reqTabId)?.onPermissionResult(granted)
                                }
                            )

                            if (container.childCount != 1 || container.getChildAt(0) !== webView) {
                                container.removeAllViews()
                                (webView.parent as? ViewGroup)?.removeView(webView)
                                container.addView(webView)
                            }
                        }
                    )

                    // Right-edge ▲ / ▼ smooth scroll assist buttons
                    if (fullscreenView == null && !showTabDrawer) {
                        Column(
                            modifier = Modifier
                                .align(Alignment.CenterEnd)
                                .padding(end = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            FloatingScrollAssistButton(
                                isUp = true,
                                isNightMode = isDarkTheme,
                                onClick = { tabManager.scrollActiveBy(-BROWSER_SCROLL_STEP_PX) }
                            )
                            FloatingScrollAssistButton(
                                isUp = false,
                                isNightMode = isDarkTheme,
                                onClick = { tabManager.scrollActiveBy(BROWSER_SCROLL_STEP_PX) }
                            )
                        }
                    }
                }

                // Multi-Tab Drawer Overlay
                if (showTabDrawer) {
                    TabsOverlayPanel(
                        tabs = tabs,
                        activeTabId = activeTabId,
                        panelBg = toolbarBg,
                        cardBg = cardBg,
                        accentBlue = accentBlue,
                        primaryText = primaryText,
                        secondaryText = secondaryText,
                        onSelectTab = { id ->
                            tabManager.switchToTab(id)
                            showTabDrawer = false
                        },
                        onCloseTab = { id -> tabManager.closeTab(id) },
                        onAddTab = {
                            tabManager.createTab(initialUrl = null, activate = true)
                            showTabDrawer = false
                        },
                        onDismiss = { showTabDrawer = false }
                    )
                }
            }
        }

        // Fullscreen Video CustomView Overlay (Widevine / HTML5 Fullscreen)
        val activeFsView = fullscreenView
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
                    onClick = { exitFullscreen() },
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(16.dp)
                        .height(48.dp),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(Icons.Rounded.CloseFullscreen, contentDescription = "Sair da tela cheia")
                    Spacer(Modifier.width(8.dp))
                    Text("Sair Tela Cheia", fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                }
            }
        }
    }
}

@Composable
private fun BookmarksStartPage(
    bookmarks: List<BookmarkItem>,
    cardBg: Color,
    borderCol: Color,
    primaryText: Color,
    secondaryText: Color,
    onOpenBookmark: (BookmarkItem) -> Unit,
    onResetDefaults: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column {
                Text(
                    text = "Streamings & Favoritos",
                    color = primaryText,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Suporte Widevine DRM, Tela Cheia e tema sincronizado",
                    color = secondaryText,
                    fontSize = 12.sp
                )
            }

            FilledTonalButton(
                onClick = onResetDefaults,
                modifier = Modifier.height(44.dp),
                shape = RoundedCornerShape(14.dp)
            ) {
                Icon(Icons.Rounded.RestartAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Restaurar Padrões", maxLines = 1, softWrap = false)
            }
        }

        Spacer(Modifier.height(14.dp))

        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 190.dp),
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            items(bookmarks, key = { it.id }) { item ->
                val accent = Color(item.accentColorHex)
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(104.dp)
                        .clip(RoundedCornerShape(20.dp))
                        .clickable { onOpenBookmark(item) },
                    shape = RoundedCornerShape(20.dp),
                    color = cardBg
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .border(
                                width = 1.dp,
                                color = borderCol,
                                shape = RoundedCornerShape(20.dp)
                            )
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(accent.copy(alpha = 0.2f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = item.iconLabel.take(2),
                                color = accent,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                        }

                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = item.title,
                                color = primaryText,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(Modifier.height(3.dp))
                            Text(
                                text = BookmarkManager.displayHostForUrl(item.url),
                                color = secondaryText,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TabsOverlayPanel(
    tabs: List<BrowserTab>,
    activeTabId: Long?,
    panelBg: Color,
    cardBg: Color,
    accentBlue: Color,
    primaryText: Color,
    secondaryText: Color,
    onSelectTab: (Long) -> Unit,
    onCloseTab: (Long) -> Unit,
    onAddTab: () -> Unit,
    onDismiss: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.55f))
            .clickable(onClick = onDismiss)
    ) {
        Column(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .fillMaxHeight()
                .width(320.dp)
                .background(panelBg)
                .clickable(enabled = false) {}
                .padding(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Abas (${tabs.size}/${TabManager.DEFAULT_MAX_TABS})",
                    color = primaryText,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )
                FilledTonalButton(
                    onClick = onAddTab,
                    enabled = tabs.size < TabManager.DEFAULT_MAX_TABS,
                    modifier = Modifier.height(44.dp),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null)
                    Spacer(Modifier.width(4.dp))
                    Text("Nova", maxLines = 1, softWrap = false)
                }
            }

            Spacer(Modifier.height(12.dp))

            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(tabs, key = { it.id }) { tab ->
                    val isSelected = tab.id == activeTabId
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(if (isSelected) accentBlue.copy(alpha = 0.16f) else cardBg)
                            .border(
                                width = if (isSelected) 1.5.dp else 0.dp,
                                color = if (isSelected) accentBlue else Color.Transparent,
                                shape = RoundedCornerShape(16.dp)
                            )
                            .clickable { onSelectTab(tab.id) }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Language,
                            contentDescription = null,
                            tint = if (isSelected) accentBlue else secondaryText,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = tab.title.ifBlank { "Nova Aba" },
                                color = primaryText,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = tab.url.ifBlank { "Página Inicial • ${tab.userAgentMode.displayName}" },
                                color = secondaryText,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        FilledTonalIconButton(
                            onClick = { onCloseTab(tab.id) },
                            modifier = Modifier.size(40.dp),
                            shape = CircleShape
                        ) {
                            Icon(Icons.Rounded.Close, contentDescription = "Fechar aba", modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CarToolbarIconButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    containerColor: Color,
    contentColor: Color,
    enabled: Boolean = true
) {
    FilledTonalIconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.size(48.dp),
        shape = RoundedCornerShape(14.dp),
        colors = IconButtonDefaults.filledTonalIconButtonColors(
            containerColor = containerColor,
            contentColor = contentColor
        )
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            modifier = Modifier.size(22.dp)
        )
    }
}
