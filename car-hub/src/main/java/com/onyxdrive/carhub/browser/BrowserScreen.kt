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
import androidx.compose.material3.MaterialTheme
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
import kotlinx.coroutines.launch

@Composable
fun BrowserScreen(
    bookmarkRepository: BookmarkRepository,
    initialUrl: String?,
    onNavigateHome: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val isNightMode = (configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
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
        addressInput = activeTab?.url.orEmpty()
    }

    DisposableEffect(tabManager) {
        onDispose {
            runCatching { activeVoiceRecognizer?.destroy() }
            activeVoiceRecognizer = null
            fullscreenCallback?.onCustomViewHidden()
            tabManager.releaseAll()
        }
    }

    val surfaceBg = if (isNightMode) Color(0xFF0E1117) else MaterialTheme.colorScheme.background
    val toolbarBg = if (isNightMode) Color(0xFF171B24) else MaterialTheme.colorScheme.surfaceContainerHigh
    val cardBg = if (isNightMode) Color(0xFF1C2230) else MaterialTheme.colorScheme.surfaceContainer
    val primaryText = if (isNightMode) Color(0xFFF3F6FA) else MaterialTheme.colorScheme.onSurface
    val secondaryText = if (isNightMode) Color(0xFFA0AEC0) else MaterialTheme.colorScheme.onSurfaceVariant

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
        voiceStatusMessage = "Ouvindo busca por voz..."
        activeVoiceRecognizer = SpeechRecognitionBridge.startToolbarVoiceSearch(
            context = context,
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
            // Top Car-Optimized Browser Toolbar (56dp touch targets)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(toolbarBg)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                CarToolbarIconButton(
                    icon = Icons.Rounded.Home,
                    contentDescription = "Início do Hub",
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
                        .height(56.dp),
                    singleLine = true,
                    placeholder = {
                        Text(
                            text = "Pesquisar ou digitar URL (Netflix, Globoplay...)",
                            color = secondaryText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    trailingIcon = {
                        if (addressInput.isNotBlank()) {
                            FilledTonalIconButton(
                                onClick = { addressInput = "" },
                                modifier = Modifier.size(36.dp)
                            ) {
                                Icon(Icons.Rounded.Close, contentDescription = "Limpar")
                            }
                        }
                    },
                    shape = RoundedCornerShape(20.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = cardBg,
                        unfocusedContainerColor = cardBg,
                        focusedTextColor = primaryText,
                        unfocusedTextColor = primaryText,
                        focusedBorderColor = Color(0xFF4F8CFF),
                        unfocusedBorderColor = Color.Transparent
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
                    containerColor = if (isVoiceListening) Color(0xFFE53935) else cardBg,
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
                    contentColor = if (matchingBookmark != null) Color(0xFFFFC107) else primaryText
                )

                // User-Agent Switcher (Mobile / Desktop / Android TV)
                val uaMode = activeTab?.userAgentMode ?: UserAgentMode.MOBILE
                FilledTonalButton(
                    onClick = { tabManager.cycleUserAgentInActiveTab() },
                    modifier = Modifier.height(56.dp),
                    shape = RoundedCornerShape(18.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Devices,
                        contentDescription = "Perfil de navegador",
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = uaMode.shortLabel,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp
                    )
                }

                // Multi-Tab Switcher Button
                FilledTonalButton(
                    onClick = { showTabDrawer = !showTabDrawer },
                    modifier = Modifier.height(56.dp),
                    shape = RoundedCornerShape(18.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Tab,
                        contentDescription = "Abas abertas",
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "${tabs.size}",
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp
                    )
                }
            }

            // Loading progress bar
            if (activeTab?.isLoading == true) {
                LinearProgressIndicator(
                    progress = { (activeTab.progress.coerceIn(5, 100)) / 100f },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp),
                    color = Color(0xFF4F8CFF),
                    trackColor = Color.Transparent
                )
            }

            // Voice feedback banner
            AnimatedVisibility(visible = voiceStatusMessage != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0xFF1F2A44))
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = voiceStatusMessage.orEmpty(),
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium
                    )
                    FilledTonalIconButton(
                        onClick = { voiceStatusMessage = null },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(Icons.Rounded.Close, contentDescription = "Fechar aviso")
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
                        cardBg = cardBg,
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
                                isNightMode = isNightMode,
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
                }

                // Multi-Tab Drawer Overlay
                if (showTabDrawer) {
                    TabsOverlayPanel(
                        tabs = tabs,
                        activeTabId = activeTabId,
                        panelBg = toolbarBg,
                        cardBg = cardBg,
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
                        .height(56.dp),
                    shape = RoundedCornerShape(24.dp)
                ) {
                    Icon(Icons.Rounded.CloseFullscreen, contentDescription = "Sair da tela cheia")
                    Spacer(Modifier.width(8.dp))
                    Text("Sair Tela Cheia", fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun BookmarksStartPage(
    bookmarks: List<BookmarkItem>,
    cardBg: Color,
    primaryText: Color,
    secondaryText: Color,
    onOpenBookmark: (BookmarkItem) -> Unit,
    onResetDefaults: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(20.dp)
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
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Suporte Widevine DRM, Tela Cheia e User-Agent Mobile / PC / TV",
                    color = secondaryText,
                    fontSize = 13.sp
                )
            }

            FilledTonalButton(
                onClick = onResetDefaults,
                modifier = Modifier.height(52.dp),
                shape = RoundedCornerShape(18.dp)
            ) {
                Icon(Icons.Rounded.RestartAlt, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text("Restaurar Padrões")
            }
        }

        Spacer(Modifier.height(16.dp))

        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 180.dp),
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            items(bookmarks, key = { it.id }) { item ->
                val accent = Color(item.accentColorHex)
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(124.dp)
                        .clip(RoundedCornerShape(24.dp))
                        .clickable { onOpenBookmark(item) },
                    shape = RoundedCornerShape(24.dp),
                    color = cardBg
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .border(
                                width = 1.dp,
                                color = accent.copy(alpha = 0.35f),
                                shape = RoundedCornerShape(24.dp)
                            )
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(56.dp)
                                .clip(RoundedCornerShape(18.dp))
                                .background(accent.copy(alpha = 0.22f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = item.iconLabel.take(2),
                                color = accent,
                                fontSize = 20.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                        }

                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = item.title,
                                color = primaryText,
                                fontSize = 17.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(Modifier.height(4.dp))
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
                .width(340.dp)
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
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold
                )
                FilledTonalButton(
                    onClick = onAddTab,
                    enabled = tabs.size < TabManager.DEFAULT_MAX_TABS,
                    modifier = Modifier.height(48.dp),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null)
                    Spacer(Modifier.width(4.dp))
                    Text("Nova")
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
                            .clip(RoundedCornerShape(20.dp))
                            .background(if (isSelected) Color(0xFF283552) else cardBg)
                            .border(
                                width = if (isSelected) 1.5.dp else 0.dp,
                                color = if (isSelected) Color(0xFF4F8CFF) else Color.Transparent,
                                shape = RoundedCornerShape(20.dp)
                            )
                            .clickable { onSelectTab(tab.id) }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Language,
                            contentDescription = null,
                            tint = if (isSelected) Color(0xFF6EA8FE) else secondaryText,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = tab.title.ifBlank { "Nova Aba" },
                                color = primaryText,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = tab.url.ifBlank { "Página Inicial • ${tab.userAgentMode.displayName}" },
                                color = secondaryText,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        FilledTonalIconButton(
                            onClick = { onCloseTab(tab.id) },
                            modifier = Modifier.size(44.dp),
                            shape = CircleShape
                        ) {
                            Icon(Icons.Rounded.Close, contentDescription = "Fechar aba")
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
        modifier = Modifier.size(56.dp),
        shape = RoundedCornerShape(18.dp),
        colors = IconButtonDefaults.filledTonalIconButtonColors(
            containerColor = containerColor,
            contentColor = contentColor,
            disabledContainerColor = containerColor.copy(alpha = 0.4f),
            disabledContentColor = contentColor.copy(alpha = 0.35f)
        )
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            modifier = Modifier.size(24.dp)
        )
    }
}
