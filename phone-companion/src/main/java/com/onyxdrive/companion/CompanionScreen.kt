package com.onyxdrive.companion

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudSync
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DirectionsCar
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.LiveTv
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.TabletAndroid
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.onyxdrive.carhub.CarHubActivity
import com.onyxdrive.carhub.browser.BookmarkItem
import com.onyxdrive.carhub.browser.BookmarkRepository
import com.onyxdrive.carhub.browser.WebViewThemeSync
import com.onyxdrive.carhub.iptv.IptvChannel
import com.onyxdrive.carhub.iptv.IptvRepository
import com.onyxdrive.carhub.youtube.YouTubeLoginWebView
import com.onyxdrive.proxy.DpiPreset
import com.onyxdrive.proxy.ProxyPreferencesRepository
import com.onyxdrive.proxy.ProxyServiceController
import com.onyxdrive.proxy.ProxySettings
import com.onyxdrive.proxy.ProxyStatus
import com.onyxdrive.proxy.ResolutionPreset
import kotlinx.coroutines.launch

private data class OemPalette(
    val isDark: Boolean,
    val background: Color,
    val surface: Color,
    val surfaceElevated: Color,
    val border: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val accent: Color,
    val accentContainer: Color,
    val gold: Color,
    val good: Color,
    val warning: Color,
    val danger: Color
)

@Composable
private fun rememberOemPalette(): OemPalette {
    val isDark = isSystemInDarkTheme()
    return remember(isDark) {
        if (isDark) {
            OemPalette(
                isDark = true,
                background = OnixOemColors.DarkBackground,
                surface = OnixOemColors.DarkSurface,
                surfaceElevated = OnixOemColors.DarkSurfaceElevated,
                border = OnixOemColors.DarkBorder,
                textPrimary = OnixOemColors.DarkTextPrimary,
                textSecondary = OnixOemColors.DarkTextSecondary,
                accent = OnixOemColors.DarkAccent,
                accentContainer = OnixOemColors.DarkAccentContainer,
                gold = OnixOemColors.ChevyGold,
                good = OnixOemColors.StatusGoodDark,
                warning = OnixOemColors.StatusWarningDark,
                danger = OnixOemColors.StatusDangerDark
            )
        } else {
            OemPalette(
                isDark = false,
                background = OnixOemColors.LightBackground,
                surface = OnixOemColors.LightSurface,
                surfaceElevated = OnixOemColors.LightSurfaceElevated,
                border = OnixOemColors.LightBorder,
                textPrimary = OnixOemColors.LightTextPrimary,
                textSecondary = OnixOemColors.LightTextSecondary,
                accent = OnixOemColors.LightAccent,
                accentContainer = OnixOemColors.LightAccentContainer,
                gold = OnixOemColors.ChevyGoldDark,
                good = OnixOemColors.StatusGoodLight,
                warning = OnixOemColors.StatusWarningLight,
                danger = OnixOemColors.StatusDangerLight
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CompanionScreen(
    onRequestPermissions: (List<String>) -> Unit,
    refreshSignal: Int = 0,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val palette = rememberOemPalette()

    val preferencesRepo = remember(context) { ProxyPreferencesRepository(context.applicationContext) }
    val bookmarkRepo = remember(context) { BookmarkRepository(context.applicationContext) }
    val iptvRepo = remember(context) { IptvRepository(context.applicationContext) }

    val proxyStatus by ProxyServiceController.statusFlow.collectAsStateWithLifecycle()
    val settings by preferencesRepo.settingsFlow.collectAsStateWithLifecycle(initialValue = ProxySettings())
    val bookmarks by bookmarkRepo.bookmarksFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val iptvChannels by iptvRepo.channelsFlow.collectAsStateWithLifecycle(initialValue = emptyList())

    var selectedTab by rememberSaveable { mutableStateOf(CompanionTab.HOME) }
    var internalRefreshTick by remember { mutableIntStateOf(0) }
    val combinedTick = internalRefreshTick + refreshSignal

    var checklistItems by remember {
        mutableStateOf(SetupChecklist.evaluateAll(context, settings.targetBluetoothName))
    }
    var installerReport by remember {
        mutableStateOf(InstallerDiagnostics.inspect(context))
    }
    var canWriteSettings by remember {
        mutableStateOf(Settings.System.canWrite(context))
    }
    var hasYouTubeSession by remember {
        mutableStateOf(runCatching { WebViewThemeSync.hasYouTubeSessionCookies() }.getOrDefault(false))
    }
    var showYouTubeLoginDialog by remember { mutableStateOf(false) }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        internalRefreshTick++
    }

    LaunchedEffect(combinedTick, settings.targetBluetoothName) {
        checklistItems = SetupChecklist.evaluateAll(context, settings.targetBluetoothName)
        installerReport = InstallerDiagnostics.inspect(context)
        canWriteSettings = Settings.System.canWrite(context)
        hasYouTubeSession = runCatching { WebViewThemeSync.hasYouTubeSessionCookies() }.getOrDefault(false)
    }

    val healthSummary = remember(checklistItems) { evaluateCompanionHealth(checklistItems) }

    fun handleChecklistAction(item: SetupChecklist.SetupChecklistItem) {
        when (item.id) {
            SetupChecklist.ChecklistItemId.RUNTIME_PERMISSIONS -> {
                val missing = SetupChecklist.missingRuntimePermissions(context)
                if (missing.isNotEmpty()) {
                    onRequestPermissions(missing)
                } else {
                    SetupChecklist.openAppDetailsSettings(context)
                }
            }
            SetupChecklist.ChecklistItemId.BLUETOOTH_PAIRING ->
                SetupChecklist.openBluetoothSettings(context)
            SetupChecklist.ChecklistItemId.SAMSUNG_AUTO_BLOCKER ->
                SetupChecklist.openSamsungAutoBlockerSettings(context)
            SetupChecklist.ChecklistItemId.ACCESSIBILITY_SERVICE ->
                SetupChecklist.openAccessibilitySettings(context)
            SetupChecklist.ChecklistItemId.NOTIFICATION_LISTENER ->
                SetupChecklist.openNotificationListenerSettings(context)
            SetupChecklist.ChecklistItemId.ANDROID_AUTO_DEV_MODE ->
                SetupChecklist.openAndroidAutoSettings(context)
        }
    }

    fun toggleDhuSession() {
        if (proxyStatus is ProxyStatus.DhuConnected) {
            ProxyServiceController.stopProxy(context)
            scope.launch {
                snackbarHostState.showSnackbar("Sessão de teste DHU encerrada")
            }
        } else {
            ProxyServiceController.startDhuTestSession(
                context = context,
                host = "127.0.0.1",
                port = 5000
            )
            scope.launch {
                snackbarHostState.showSnackbar("Sessão DHU iniciada em 127.0.0.1:5000")
            }
        }
    }

    fun openWriteSettings() {
        val intent = Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS).apply {
            data = Uri.parse("package:${context.packageName}")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }.onFailure {
            runCatching {
                context.startActivity(
                    Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
        }
    }

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .background(palette.background),
        containerColor = palette.background,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            Column(modifier = Modifier.background(palette.background)) {
                TopAppBar(
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            // Subtle Chevrolet Onix Plus LTZ Gold Emblem Mark
                            Box(
                                modifier = Modifier
                                    .width(4.dp)
                                    .height(26.dp)
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(palette.gold)
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Column {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = "OnyxDrive",
                                        style = MaterialTheme.typography.titleLarge,
                                        fontWeight = FontWeight.Bold,
                                        color = palette.textPrimary
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = palette.gold.copy(alpha = 0.14f),
                                        border = BorderStroke(1.dp, palette.gold.copy(alpha = 0.35f))
                                    ) {
                                        Text(
                                            text = "LTZ",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            letterSpacing = 0.8.sp,
                                            color = palette.gold,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                                Text(
                                    text = "Onix Plus • MyLink 3 Wireless",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.textSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    },
                    actions = {
                        IconButton(onClick = { internalRefreshTick++ }) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = "Atualizar status",
                                tint = palette.textSecondary
                            )
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = palette.background,
                        titleContentColor = palette.textPrimary
                    )
                )
                HorizontalDivider(color = palette.border.copy(alpha = 0.65f), thickness = 0.75.dp)
            }
        },
        bottomBar = {
            Column(modifier = Modifier.background(palette.surface)) {
                HorizontalDivider(color = palette.border.copy(alpha = 0.75f), thickness = 0.75.dp)
                NavigationBar(
                    containerColor = palette.surface,
                    tonalElevation = 0.dp
                ) {
                    CompanionTab.entries.forEach { tab ->
                        val isSelected = selectedTab == tab
                        val icon = when (tab) {
                            CompanionTab.HOME -> Icons.Rounded.Home
                            CompanionTab.MEDIA_TV -> Icons.Rounded.LiveTv
                            CompanionTab.SETTINGS -> Icons.Rounded.Settings
                        }
                        NavigationBarItem(
                            selected = isSelected,
                            onClick = { selectedTab = tab },
                            icon = {
                                Icon(
                                    imageVector = icon,
                                    contentDescription = tab.label,
                                    modifier = Modifier.size(22.dp)
                                )
                            },
                            label = {
                                Text(
                                    text = tab.label,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = palette.accent,
                                selectedTextColor = palette.accent,
                                indicatorColor = palette.accent.copy(alpha = 0.14f),
                                unselectedIconColor = palette.textSecondary,
                                unselectedTextColor = palette.textSecondary
                            )
                        )
                    }
                }
            }
        }
    ) { innerPadding ->
        when (selectedTab) {
            CompanionTab.HOME -> HomeTabContent(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                palette = palette,
                proxyStatus = proxyStatus,
                targetBluetoothName = settings.targetBluetoothName,
                healthSummary = healthSummary,
                onConnect = { ProxyServiceController.startWirelessProxy(context) },
                onDisconnect = { ProxyServiceController.stopProxy(context) },
                onOpenPreview = {
                    runCatching {
                        context.startActivity(CarHubActivity.createPreviewIntent(context))
                    }.onFailure { err ->
                        scope.launch {
                            snackbarHostState.showSnackbar("Falha ao abrir Preview: ${err.message}")
                        }
                    }
                },
                onToggleDhu = { toggleDhuSession() },
                onChecklistAction = ::handleChecklistAction,
                onRefreshHealth = { internalRefreshTick++ }
            )

            CompanionTab.MEDIA_TV -> MediaAndTvTabContent(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                palette = palette,
                hasYouTubeSession = hasYouTubeSession,
                channels = iptvChannels,
                bookmarks = bookmarks,
                onOpenYouTubeLogin = { showYouTubeLoginDialog = true },
                onClearYouTubeSession = {
                    runCatching { WebViewThemeSync.clearYouTubeCookies() }
                    hasYouTubeSession = false
                    scope.launch {
                        snackbarHostState.showSnackbar("Sessão do YouTube removida")
                    }
                },
                onSyncBrCatalog = { onDone ->
                    scope.launch {
                        val result = iptvRepo.syncPublicBrCatalog()
                        onDone()
                        result.onSuccess { count ->
                            snackbarHostState.showSnackbar("$count canais BR/SC sincronizados")
                        }.onFailure { err ->
                            snackbarHostState.showSnackbar(
                                "Erro ao sincronizar Lista BR: ${err.message ?: "falha de rede"}"
                            )
                        }
                    }
                },
                onImportM3uUrl = { url, onDone ->
                    scope.launch {
                        val result = iptvRepo.importFromUrl(url.trim())
                        onDone()
                        result.onSuccess { count ->
                            snackbarHostState.showSnackbar("$count canais importados da URL M3U")
                        }.onFailure { err ->
                            snackbarHostState.showSnackbar(
                                "Erro ao importar M3U: ${err.message ?: "falha de rede"}"
                            )
                        }
                    }
                },
                onImportM3uText = { content ->
                    scope.launch {
                        val count = iptvRepo.importFromM3uText(content)
                        if (count > 0) {
                            snackbarHostState.showSnackbar("$count canais importados do texto M3U")
                        } else {
                            snackbarHostState.showSnackbar("Nenhum canal válido encontrado no texto M3U")
                        }
                    }
                },
                onResetDefaultChannels = {
                    scope.launch {
                        iptvRepo.loadDefaultFreeChannels()
                        snackbarHostState.showSnackbar("Canais BR/SC padrão restaurados")
                    }
                },
                onAddBookmark = { title, url ->
                    val normalizedUrl = normalizeWebUrl(url)
                    if (normalizedUrl.isNotBlank()) {
                        val normalizedTitle = title.trim().ifEmpty {
                            normalizedUrl.removePrefix("https://").removePrefix("http://").substringBefore('/')
                        }
                        scope.launch {
                            bookmarkRepo.addBookmark(normalizedTitle, normalizedUrl)
                            snackbarHostState.showSnackbar("Atalho adicionado: $normalizedTitle")
                        }
                    }
                },
                onRemoveBookmark = { id ->
                    scope.launch { bookmarkRepo.removeBookmark(id) }
                },
                onResetBookmarks = {
                    scope.launch {
                        bookmarkRepo.resetDefaults()
                        snackbarHostState.showSnackbar("Atalhos padrão restaurados")
                    }
                }
            )

            CompanionTab.SETTINGS -> SettingsTabContent(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                palette = palette,
                settings = settings,
                proxyStatus = proxyStatus,
                canWriteSettings = canWriteSettings,
                installerReport = installerReport,
                onPassengerModeChange = { scope.launch { preferencesRepo.updatePassengerMode(it) } },
                onAutoConnectChange = { scope.launch { preferencesRepo.updateAutoConnect(it) } },
                onAutoStartChange = { scope.launch { preferencesRepo.updateAutoStart(it) } },
                onLockLandscapeChange = { scope.launch { preferencesRepo.updateLockLandscapeOnMirror(it) } },
                onAutoThemeSyncChange = { scope.launch { preferencesRepo.updateAutoThemeSync(it) } },
                onTargetBluetoothSave = { name ->
                    val cleaned = name.trim().ifEmpty { "myChevrolet" }
                    scope.launch {
                        preferencesRepo.updateTargetBluetooth(cleaned)
                        snackbarHostState.showSnackbar("Bluetooth do carro salvo: $cleaned")
                    }
                },
                onDataSaverChoice = { choice ->
                    scope.launch {
                        preferencesRepo.updateDataSaverEnabled(choice.enabled)
                        preferencesRepo.updateDataSaverLevel(choice.level)
                    }
                },
                onAudioOnlyDisablesVideoChange = {
                    scope.launch { preferencesRepo.updateAudioOnlyDisablesVideo(it) }
                },
                onDimScreenChange = { scope.launch { preferencesRepo.updateDimScreen(it) } },
                onOpenWriteSettings = ::openWriteSettings,
                onDpiChange = { scope.launch { preferencesRepo.updateDpi(it) } },
                onResolutionChange = { scope.launch { preferencesRepo.updateResolution(it) } },
                onSolarNightModeFallbackChange = {
                    scope.launch { preferencesRepo.updateSolarNightModeFallback(it) }
                },
                onToggleDhu = ::toggleDhuSession,
                onRefreshDiagnostics = { internalRefreshTick++ },
                onShareDiagnostics = { InstallerDiagnostics.shareDiagnosticsReport(context, installerReport) }
            )
        }
    }

    if (showYouTubeLoginDialog) {
        Dialog(
            onDismissRequest = {
                showYouTubeLoginDialog = false
                hasYouTubeSession = runCatching { WebViewThemeSync.hasYouTubeSessionCookies() }.getOrDefault(false)
            },
            properties = DialogProperties(
                usePlatformDefaultWidth = false,
                decorFitsSystemWindows = true
            )
        ) {
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = palette.background
            ) {
                YouTubeLoginWebView(
                    isDarkTheme = palette.isDark,
                    onLoginDetected = {
                        hasYouTubeSession = true
                        showYouTubeLoginDialog = false
                        scope.launch {
                            snackbarHostState.showSnackbar("Conta do YouTube conectada e sincronizada com o Onix")
                        }
                    },
                    onClose = {
                        showYouTubeLoginDialog = false
                        hasYouTubeSession = runCatching { WebViewThemeSync.hasYouTubeSessionCookies() }.getOrDefault(false)
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }
        }
    }
}

// =================================================================================================
// TAB 1 — INÍCIO (CONEXÃO)
// =================================================================================================

@Composable
private fun HomeTabContent(
    modifier: Modifier,
    palette: OemPalette,
    proxyStatus: ProxyStatus,
    targetBluetoothName: String,
    healthSummary: CompanionHealthSummary,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
    onOpenPreview: () -> Unit,
    onToggleDhu: () -> Unit,
    onChecklistAction: (SetupChecklist.SetupChecklistItem) -> Unit,
    onRefreshHealth: () -> Unit
) {
    val heroState = remember(proxyStatus, targetBluetoothName) {
        resolveHeroConnectionState(proxyStatus, targetBluetoothName)
    }

    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item(key = "hero_connection") {
            HeroCarConnectionCard(
                palette = palette,
                hero = heroState,
                isConnecting = proxyStatus is ProxyStatus.Connecting,
                onPrimaryAction = {
                    if (heroState.isActive) onDisconnect() else onConnect()
                }
            )
        }

        item(key = "health_status") {
            CompactHealthStatusSection(
                palette = palette,
                summary = healthSummary,
                onAction = onChecklistAction,
                onRefresh = onRefreshHealth
            )
        }

        item(key = "quick_actions") {
            QuickLaunchCard(
                palette = palette,
                isDhuRunning = proxyStatus is ProxyStatus.DhuConnected,
                onOpenPreview = onOpenPreview,
                onToggleDhu = onToggleDhu
            )
        }

        item(key = "home_spacer") {
            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}

@Composable
private fun HeroCarConnectionCard(
    palette: OemPalette,
    hero: HeroConnectionState,
    isConnecting: Boolean,
    onPrimaryAction: () -> Unit
) {
    val statusColor = when (hero.tone) {
        HeroTone.IDLE -> palette.accent
        HeroTone.CONNECTING -> palette.warning
        HeroTone.CONNECTED -> palette.good
        HeroTone.ERROR -> palette.danger
    }

    Card(
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = palette.surface),
        border = BorderStroke(
            width = 1.dp,
            brush = Brush.linearGradient(
                listOf(
                    statusColor.copy(alpha = if (palette.isDark) 0.55f else 0.40f),
                    palette.border
                )
            )
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(20.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(statusColor.copy(alpha = 0.14f))
                            .border(1.dp, statusColor.copy(alpha = 0.30f), RoundedCornerShape(14.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        if (isConnecting) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.5.dp,
                                color = statusColor
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.DirectionsCar,
                                contentDescription = null,
                                tint = statusColor,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column {
                        Text(
                            text = hero.vehicleName,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = palette.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = hero.headline,
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Spacer(modifier = Modifier.width(8.dp))
                OemStatusPill(text = hero.statusBadge, color = statusColor)
            }

            Spacer(modifier = Modifier.height(14.dp))

            Text(
                text = hero.detail,
                style = MaterialTheme.typography.bodyMedium,
                color = palette.textSecondary
            )

            Spacer(modifier = Modifier.height(18.dp))

            Button(
                onClick = onPrimaryAction,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp),
                shape = RoundedCornerShape(14.dp),
                colors = if (hero.isActive) {
                    ButtonDefaults.buttonColors(
                        containerColor = palette.danger.copy(alpha = if (palette.isDark) 0.22f else 0.14f),
                        contentColor = palette.danger
                    )
                } else {
                    ButtonDefaults.buttonColors(
                        containerColor = palette.accent,
                        contentColor = Color.White
                    )
                }
            ) {
                Icon(
                    imageVector = if (hero.isActive) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = hero.primaryActionLabel,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    }
}

@Composable
private fun CompactHealthStatusSection(
    palette: OemPalette,
    summary: CompanionHealthSummary,
    onAction: (SetupChecklist.SetupChecklistItem) -> Unit,
    onRefresh: () -> Unit
) {
    var userExpandedWhenReady by rememberSaveable { mutableStateOf(false) }
    val showPendingList = summary.shouldAutoExpandPending
    val showFullChecklist = summary.isAllReady && userExpandedWhenReady

    val pillColor = if (summary.isAllReady) palette.good else palette.warning
    val pillIcon = if (summary.isAllReady) Icons.Rounded.CheckCircle else Icons.Rounded.Warning

    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = palette.surface),
        border = BorderStroke(1.dp, if (summary.isAllReady) pillColor.copy(alpha = 0.28f) else palette.border),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = summary.isAllReady) {
                        userExpandedWhenReady = !userExpandedWhenReady
                    },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = pillIcon,
                        contentDescription = null,
                        tint = pillColor,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = summary.pillLabel,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = onRefresh,
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "Revalidar",
                            tint = palette.textSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    if (summary.isAllReady) {
                        Icon(
                            imageVector = if (userExpandedWhenReady) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                            contentDescription = "Ver detalhes",
                            tint = palette.textSecondary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }

            // Automatically expanded ONLY when required items are missing
            AnimatedVisibility(
                visible = showPendingList,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                Column(modifier = Modifier.padding(top = 10.dp)) {
                    summary.pendingRequired.forEachIndexed { index, item ->
                        if (index > 0) {
                            HorizontalDivider(
                                modifier = Modifier.padding(vertical = 8.dp),
                                color = palette.border.copy(alpha = 0.6f)
                            )
                        }
                        ChecklistActionRow(
                            palette = palette,
                            item = item,
                            onAction = { onAction(item) }
                        )
                    }
                }
            }

            // Optional detail view when user explicitly taps the "Tudo pronto para o Onix" pill
            AnimatedVisibility(
                visible = showFullChecklist,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                Column(modifier = Modifier.padding(top = 10.dp)) {
                    summary.allItems.forEachIndexed { index, item ->
                        if (index > 0) {
                            HorizontalDivider(
                                modifier = Modifier.padding(vertical = 8.dp),
                                color = palette.border.copy(alpha = 0.6f)
                            )
                        }
                        ChecklistActionRow(
                            palette = palette,
                            item = item,
                            onAction = { onAction(item) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ChecklistActionRow(
    palette: OemPalette,
    item: SetupChecklist.SetupChecklistItem,
    onAction: () -> Unit
) {
    val (statusIcon, statusTint) = when (item.status) {
        SetupChecklist.ChecklistStatus.READY -> Icons.Rounded.CheckCircle to palette.good
        SetupChecklist.ChecklistStatus.ACTION_REQUIRED -> Icons.Rounded.Error to palette.danger
        SetupChecklist.ChecklistStatus.WARNING -> Icons.Rounded.Warning to palette.warning
        SetupChecklist.ChecklistStatus.OPTIONAL -> Icons.Rounded.Info to palette.accent
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = statusIcon,
            contentDescription = null,
            tint = statusTint,
            modifier = Modifier.size(18.dp)
        )
        Spacer(modifier = Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = item.title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = palette.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = item.subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = palette.textSecondary
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        FilledTonalButton(
            onClick = onAction,
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
            shape = RoundedCornerShape(10.dp),
            colors = ButtonDefaults.filledTonalButtonColors(
                containerColor = palette.accentContainer,
                contentColor = palette.accent
            )
        ) {
            Text(
                text = item.actionLabel,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

@Composable
private fun QuickLaunchCard(
    palette: OemPalette,
    isDhuRunning: Boolean,
    onOpenPreview: () -> Unit,
    onToggleDhu: () -> Unit
) {
    OemCard(palette = palette) {
        Text(
            text = "Acesso Rápido",
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = palette.textSecondary
        )
        Spacer(modifier = Modifier.height(12.dp))

        FilledTonalButton(
            onClick = onOpenPreview,
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp),
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.filledTonalButtonColors(
                containerColor = palette.accentContainer,
                contentColor = palette.accent
            )
        ) {
            Icon(
                imageVector = Icons.Rounded.TabletAndroid,
                contentDescription = null,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = "Abrir Preview 8\" no celular",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                softWrap = false
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        OutlinedButton(
            onClick = onToggleDhu,
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp),
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(
                width = 1.dp,
                color = if (isDhuRunning) palette.danger.copy(alpha = 0.6f) else palette.border
            ),
            colors = ButtonDefaults.outlinedButtonColors(
                contentColor = if (isDhuRunning) palette.danger else palette.textPrimary
            )
        ) {
            Icon(
                imageVector = if (isDhuRunning) Icons.Rounded.Stop else Icons.Rounded.Terminal,
                contentDescription = null,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = if (isDhuRunning) "Encerrar Teste DHU (PC)" else "Teste DHU (PC • 127.0.0.1:5000)",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

// =================================================================================================
// TAB 2 — MÍDIA & TV
// =================================================================================================

@Composable
private fun MediaAndTvTabContent(
    modifier: Modifier,
    palette: OemPalette,
    hasYouTubeSession: Boolean,
    channels: List<IptvChannel>,
    bookmarks: List<BookmarkItem>,
    onOpenYouTubeLogin: () -> Unit,
    onClearYouTubeSession: () -> Unit,
    onSyncBrCatalog: (onDone: () -> Unit) -> Unit,
    onImportM3uUrl: (url: String, onDone: () -> Unit) -> Unit,
    onImportM3uText: (content: String) -> Unit,
    onResetDefaultChannels: () -> Unit,
    onAddBookmark: (title: String, url: String) -> Unit,
    onRemoveBookmark: (id: String) -> Unit,
    onResetBookmarks: () -> Unit
) {
    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item(key = "youtube_account") {
            YouTubeAccountCard(
                palette = palette,
                isConnected = hasYouTubeSession,
                onConnect = onOpenYouTubeLogin,
                onClearSession = onClearYouTubeSession
            )
        }

        item(key = "tv_channels") {
            TvChannelsCard(
                palette = palette,
                channels = channels,
                onSyncBrCatalog = onSyncBrCatalog,
                onImportUrl = onImportM3uUrl,
                onImportText = onImportM3uText,
                onResetDefaults = onResetDefaultChannels
            )
        }

        item(key = "web_shortcuts") {
            WebShortcutsCard(
                palette = palette,
                bookmarks = bookmarks,
                onAddBookmark = onAddBookmark,
                onRemoveBookmark = onRemoveBookmark,
                onResetDefaults = onResetBookmarks
            )
        }

        item(key = "media_spacer") {
            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}

@Composable
private fun YouTubeAccountCard(
    palette: OemPalette,
    isConnected: Boolean,
    onConnect: () -> Unit,
    onClearSession: () -> Unit
) {
    OemSectionCard(
        palette = palette,
        title = "Conta do YouTube",
        icon = Icons.Rounded.AccountCircle,
        trailing = {
            OemStatusPill(
                text = if (isConnected) "Conectada" else "Não conectada",
                color = if (isConnected) palette.good else palette.warning
            )
        }
    ) {
        Text(
            text = if (isConnected) {
                "Sessão ativa no WebView compartilhado. Suas inscrições e playlists aparecem automaticamente no MyLink 3."
            } else {
                "Faça login 1 vez pelo celular para desbloquear suas inscrições e recomendações no YouTube do carro."
            },
            style = MaterialTheme.typography.bodySmall,
            color = palette.textSecondary
        )

        Spacer(modifier = Modifier.height(14.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Button(
                onClick = onConnect,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = palette.accent,
                    contentColor = Color.White
                )
            ) {
                Text(
                    text = if (isConnected) "Gerenciar conta" else "Conectar conta do YouTube",
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (isConnected) {
                OutlinedButton(
                    onClick = onClearSession,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, palette.border),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.Logout,
                        contentDescription = null,
                        tint = palette.danger,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Limpar sessão",
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.danger,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }
    }
}

@Composable
private fun TvChannelsCard(
    palette: OemPalette,
    channels: List<IptvChannel>,
    onSyncBrCatalog: (onDone: () -> Unit) -> Unit,
    onImportUrl: (url: String, onDone: () -> Unit) -> Unit,
    onImportText: (content: String) -> Unit,
    onResetDefaults: () -> Unit
) {
    var isSyncingBr by remember { mutableStateOf(false) }
    var showM3uImporter by remember { mutableStateOf(false) }
    var useTextMode by remember { mutableStateOf(false) }
    var m3uUrl by remember { mutableStateOf("") }
    var m3uText by remember { mutableStateOf("") }
    var isImporting by remember { mutableStateOf(false) }

    OemSectionCard(
        palette = palette,
        title = "Canais de TV (BR / SC)",
        icon = Icons.Rounded.LiveTv,
        trailing = {
            OemStatusPill(
                text = "${channels.size} canais",
                color = if (channels.isNotEmpty()) palette.accent else palette.warning
            )
        }
    ) {
        Text(
            text = "Catálogo otimizado com canais de Santa Catarina, nacionais abertos e notícias ao vivo.",
            style = MaterialTheme.typography.bodySmall,
            color = palette.textSecondary
        )

        Spacer(modifier = Modifier.height(12.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Button(
                onClick = {
                    if (!isSyncingBr) {
                        isSyncingBr = true
                        onSyncBrCatalog { isSyncingBr = false }
                    }
                },
                enabled = !isSyncingBr,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = palette.accent,
                    contentColor = Color.White
                )
            ) {
                if (isSyncingBr) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = Color.White
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                } else {
                    Icon(
                        imageVector = Icons.Rounded.CloudSync,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                }
                Text(
                    text = if (isSyncingBr) "Sincronizando..." else "Sincronizar Lista BR",
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }

            OutlinedButton(
                onClick = onResetDefaults,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, palette.border),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.RestartAlt,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = palette.textSecondary
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = "Padrão",
                    style = MaterialTheme.typography.labelMedium,
                    color = palette.textPrimary,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        TextButton(
            onClick = { showM3uImporter = !showM3uImporter },
            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp)
        ) {
            Icon(
                imageVector = if (showM3uImporter) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                contentDescription = null,
                tint = palette.accent,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = if (showM3uImporter) "Ocultar importador .m3u" else "Importar lista .m3u (URL ou texto)",
                style = MaterialTheme.typography.labelMedium,
                color = palette.accent
            )
        }

        AnimatedVisibility(visible = showM3uImporter) {
            Column(modifier = Modifier.padding(top = 6.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OemChip(
                        palette = palette,
                        selected = !useTextMode,
                        label = "URL .m3u",
                        onClick = { useTextMode = false }
                    )
                    OemChip(
                        palette = palette,
                        selected = useTextMode,
                        label = "Colar texto M3U",
                        onClick = { useTextMode = true }
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))

                if (!useTextMode) {
                    OutlinedTextField(
                        value = m3uUrl,
                        onValueChange = { m3uUrl = it },
                        label = { Text("URL da lista .m3u / .m3u8") },
                        placeholder = { Text("https://exemplo.com/lista.m3u") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Button(
                        onClick = {
                            if (m3uUrl.isNotBlank() && !isImporting) {
                                isImporting = true
                                onImportUrl(m3uUrl) { isImporting = false }
                            }
                        },
                        enabled = m3uUrl.isNotBlank() && !isImporting,
                        modifier = Modifier.align(Alignment.End),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        if (isImporting) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = Color.White
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                        }
                        Text("Importar URL", maxLines = 1, softWrap = false)
                    }
                } else {
                    OutlinedTextField(
                        value = m3uText,
                        onValueChange = { m3uText = it },
                        label = { Text("Conteúdo #EXTM3U") },
                        placeholder = { Text("#EXTM3U\n#EXTINF:-1,NSC TV\nhttps://stream.m3u8") },
                        minLines = 3,
                        maxLines = 5,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Button(
                        onClick = {
                            if (m3uText.isNotBlank()) {
                                onImportText(m3uText)
                                m3uText = ""
                            }
                        },
                        enabled = m3uText.isNotBlank(),
                        modifier = Modifier.align(Alignment.End),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text("Importar Texto", maxLines = 1, softWrap = false)
                    }
                }
            }
        }

        if (channels.isNotEmpty()) {
            Spacer(modifier = Modifier.height(10.dp))
            HorizontalDivider(color = palette.border.copy(alpha = 0.6f))
            Spacer(modifier = Modifier.height(10.dp))
            channels.take(5).forEach { ch ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = if (ch.channelNumber.isNotBlank()) "${ch.channelNumber} • ${ch.name}" else ch.name,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        color = palette.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = ch.group,
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.textSecondary,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
            if (channels.size > 5) {
                Text(
                    text = "+ ${channels.size - 5} canais disponíveis no Hub do Carro",
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.accent,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
        }
    }
}

@Composable
private fun WebShortcutsCard(
    palette: OemPalette,
    bookmarks: List<BookmarkItem>,
    onAddBookmark: (title: String, url: String) -> Unit,
    onRemoveBookmark: (id: String) -> Unit,
    onResetDefaults: () -> Unit
) {
    var titleInput by remember { mutableStateOf("") }
    var urlInput by remember { mutableStateOf("") }
    var expandedAdd by remember { mutableStateOf(false) }

    OemSectionCard(
        palette = palette,
        title = "Atalhos Web (${bookmarks.size})",
        icon = Icons.Rounded.Bookmark,
        trailing = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onResetDefaults, modifier = Modifier.size(34.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.RestartAlt,
                        contentDescription = "Restaurar padrões",
                        tint = palette.textSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                }
                IconButton(onClick = { expandedAdd = !expandedAdd }, modifier = Modifier.size(34.dp)) {
                    Icon(
                        imageVector = if (expandedAdd) Icons.Rounded.ExpandLess else Icons.Rounded.Add,
                        contentDescription = "Adicionar atalho",
                        tint = palette.accent,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    ) {
        AnimatedVisibility(visible = expandedAdd) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = titleInput,
                    onValueChange = { titleInput = it },
                    label = { Text("Nome (ex: Globoplay, Disney+)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = urlInput,
                    onValueChange = { urlInput = it },
                    label = { Text("URL (ex: https://globoplay.globo.com)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    onClick = {
                        if (urlInput.isNotBlank()) {
                            onAddBookmark(titleInput, urlInput)
                            titleInput = ""
                            urlInput = ""
                            expandedAdd = false
                        }
                    },
                    enabled = urlInput.isNotBlank(),
                    modifier = Modifier.align(Alignment.End),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Adicionar", maxLines = 1, softWrap = false)
                }
            }
        }

        if (bookmarks.isEmpty()) {
            Text(
                text = "Nenhum atalho salvo. Toque em + para adicionar ou restaure os padrões.",
                style = MaterialTheme.typography.bodySmall,
                color = palette.textSecondary
            )
        } else {
            bookmarks.forEachIndexed { index, item ->
                if (index > 0) {
                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 8.dp),
                        color = palette.border.copy(alpha = 0.55f)
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color(item.accentColorHex).copy(alpha = 0.22f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = item.iconLabel.take(2).uppercase(),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = Color(item.accentColorHex)
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = item.title,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            color = palette.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = item.url,
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    IconButton(onClick = { onRemoveBookmark(item.id) }) {
                        Icon(
                            imageVector = Icons.Rounded.Delete,
                            contentDescription = "Remover ${item.title}",
                            tint = palette.textSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }
}

// =================================================================================================
// TAB 3 — AJUSTES
// =================================================================================================

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SettingsTabContent(
    modifier: Modifier,
    palette: OemPalette,
    settings: ProxySettings,
    proxyStatus: ProxyStatus,
    canWriteSettings: Boolean,
    installerReport: InstallerDiagnostics.InstallSourceReport,
    onPassengerModeChange: (Boolean) -> Unit,
    onAutoConnectChange: (Boolean) -> Unit,
    onAutoStartChange: (Boolean) -> Unit,
    onLockLandscapeChange: (Boolean) -> Unit,
    onAutoThemeSyncChange: (Boolean) -> Unit,
    onTargetBluetoothSave: (String) -> Unit,
    onDataSaverChoice: (DataSaverChoice) -> Unit,
    onAudioOnlyDisablesVideoChange: (Boolean) -> Unit,
    onDimScreenChange: (Boolean) -> Unit,
    onOpenWriteSettings: () -> Unit,
    onDpiChange: (DpiPreset) -> Unit,
    onResolutionChange: (ResolutionPreset) -> Unit,
    onSolarNightModeFallbackChange: (Boolean) -> Unit,
    onToggleDhu: () -> Unit,
    onRefreshDiagnostics: () -> Unit,
    onShareDiagnostics: () -> Unit
) {
    var advancedExpanded by rememberSaveable { mutableStateOf(false) }
    var btNameDraft by remember(settings.targetBluetoothName) {
        mutableStateOf(settings.targetBluetoothName)
    }
    val activeDataSaverChoice = remember(settings.dataSaverEnabled, settings.dataSaverLevel) {
        DataSaverChoice.fromSettings(settings)
    }

    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Group 1: Experiência no Carro
        item(key = "settings_car_experience") {
            OemSectionCard(
                palette = palette,
                title = "Experiência no Carro",
                icon = Icons.Rounded.DirectionsCar
            ) {
                OemToggleRow(
                    palette = palette,
                    title = "Modo Passageiro (VIM)",
                    subtitle = "Libera vídeo em movimento e toque sem bloqueio para o passageiro.",
                    checked = settings.passengerModeEnabled,
                    onCheckedChange = onPassengerModeChange
                )
                OemDivider(palette)

                OemToggleRow(
                    palette = palette,
                    title = "Auto-conectar Bluetooth (${settings.targetBluetoothName})",
                    subtitle = "Inicia o proxy automaticamente ao detectar o carro pareado.",
                    checked = settings.autoConnectBluetooth,
                    onCheckedChange = onAutoConnectChange
                )
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = btNameDraft,
                        onValueChange = { btNameDraft = it },
                        label = { Text("Bluetooth do carro") },
                        placeholder = { Text("myChevrolet") },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.Bluetooth,
                                contentDescription = null,
                                tint = palette.accent,
                                modifier = Modifier.size(18.dp)
                            )
                        },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { onTargetBluetoothSave(btNameDraft) }),
                        modifier = Modifier.weight(1f)
                    )
                    FilledTonalButton(
                        onClick = { onTargetBluetoothSave(btNameDraft) },
                        enabled = btNameDraft.trim().isNotEmpty() && btNameDraft.trim() != settings.targetBluetoothName,
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp)
                    ) {
                        Text("Salvar", maxLines = 1, softWrap = false)
                    }
                }
                OemDivider(palette)

                OemToggleRow(
                    palette = palette,
                    title = "Auto-iniciar Head Unit Server",
                    subtitle = "Usa Acessibilidade para ligar o servidor Android Auto sem toque.",
                    checked = settings.autoStartHeadUnitServer,
                    onCheckedChange = onAutoStartChange
                )
                OemDivider(palette)

                OemToggleRow(
                    palette = palette,
                    title = "Travar Paisagem no Espelhamento",
                    subtitle = "Mantém a tela em modo horizontal durante espelhamento 60fps.",
                    checked = settings.lockLandscapeOnMirror,
                    onCheckedChange = onLockLandscapeChange
                )
                OemDivider(palette)

                OemToggleRow(
                    palette = palette,
                    title = "Tema Dia/Noite Automático na Web",
                    subtitle = "Sincroniza YouTube, Pluto TV e navegador com os faróis do Onix.",
                    checked = settings.autoThemeSync,
                    onCheckedChange = onAutoThemeSyncChange
                )
            }
        }

        // Group 2: Bateria & Dados Móveis
        item(key = "settings_battery_data") {
            OemSectionCard(
                palette = palette,
                title = "Bateria & Dados Móveis",
                icon = Icons.Rounded.BatteryChargingFull
            ) {
                Text(
                    text = "Economia de Dados 4G/5G",
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    color = palette.textPrimary
                )
                Text(
                    text = activeDataSaverChoice.detailLabel,
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textSecondary
                )
                Spacer(modifier = Modifier.height(10.dp))

                // 3-way OEM segmented pill selector (Desligado / 720p / 480p)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(palette.surfaceElevated)
                        .border(1.dp, palette.border, RoundedCornerShape(12.dp))
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    DataSaverChoice.entries.forEach { choice ->
                        val selected = choice == activeDataSaverChoice
                        Surface(
                            onClick = { onDataSaverChoice(choice) },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(9.dp),
                            color = if (selected) palette.accent else Color.Transparent
                        ) {
                            Box(
                                modifier = Modifier.padding(vertical = 10.dp, horizontal = 4.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = choice.shortLabel,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    color = if (selected) Color.White else palette.textSecondary,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    }
                }

                OemDivider(palette)

                OemToggleRow(
                    palette = palette,
                    title = "Desligar Vídeo no Modo Áudio",
                    subtitle = "Economiza 4G/5G e bateria baixando apenas a faixa de áudio.",
                    checked = settings.audioOnlyDisablesVideo,
                    onCheckedChange = onAudioOnlyDisablesVideoChange
                )
                OemDivider(palette)

                OemToggleRow(
                    palette = palette,
                    title = "Escurecer Tela OLED ao Projetar",
                    subtitle = "Reduz brilho mínimo no celular durante o uso no carro.",
                    checked = settings.dimPhoneScreen,
                    onCheckedChange = onDimScreenChange
                )

                // Compact WRITE_SETTINGS strip without vertical bloat
                Spacer(modifier = Modifier.height(12.dp))
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = palette.surfaceElevated,
                    border = BorderStroke(
                        1.dp,
                        if (canWriteSettings) palette.border else palette.warning.copy(alpha = 0.45f)
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = if (canWriteSettings) Icons.Rounded.CheckCircle else Icons.Rounded.Warning,
                            contentDescription = null,
                            tint = if (canWriteSettings) palette.good else palette.warning,
                            modifier = Modifier.size(18.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (canWriteSettings) {
                                    "Permissão de brilho/rotação ativa"
                                } else {
                                    "Permissão WRITE_SETTINGS pendente"
                                },
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = palette.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "Usada para brilho OLED e trava de paisagem",
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        FilledTonalButton(
                            onClick = onOpenWriteSettings,
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = palette.accentContainer,
                                contentColor = palette.accent
                            )
                        ) {
                            Text(
                                text = if (canWriteSettings) "Gerenciar" else "Permitir",
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }
            }
        }

        // Group 3: Avançado (collapsible accordion, collapsed by default)
        item(key = "settings_advanced_accordion") {
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = palette.surface),
                border = BorderStroke(1.dp, palette.border),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(18.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { advancedExpanded = !advancedExpanded },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Tune,
                                contentDescription = null,
                                tint = palette.accent,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Column {
                                Text(
                                    text = "Avançado",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = palette.textPrimary
                                )
                                Text(
                                    text = "DPI MyLink, Noite Solar, DHU e Diagnóstico Samsung",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.textSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Icon(
                            imageVector = if (advancedExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                            contentDescription = if (advancedExpanded) "Recolher avançado" else "Expandir avançado",
                            tint = palette.textSecondary
                        )
                    }

                    AnimatedVisibility(
                        visible = advancedExpanded,
                        enter = expandVertically() + fadeIn(),
                        exit = shrinkVertically() + fadeOut()
                    ) {
                        Column(modifier = Modifier.padding(top = 16.dp)) {
                            // DPI MyLink
                            Text(
                                text = "DPI MyLink (Tela 8\")",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = palette.textPrimary
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                DpiPreset.entries.forEach { preset ->
                                    OemChip(
                                        palette = palette,
                                        selected = settings.dpiPreset == preset,
                                        label = preset.label,
                                        onClick = { onDpiChange(preset) }
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(14.dp))

                            // Resolução
                            Text(
                                text = "Resolução da Projeção",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = palette.textPrimary
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                ResolutionPreset.entries.forEach { preset ->
                                    OemChip(
                                        palette = palette,
                                        selected = settings.resolutionPreset == preset,
                                        label = "${preset.width}x${preset.height} ${preset.fps}fps",
                                        onClick = { onResolutionChange(preset) }
                                    )
                                }
                            }

                            OemDivider(palette)

                            // Modo Noite Solar (Fallback)
                            OemToggleRow(
                                palette = palette,
                                title = "Modo Noite Solar (Fallback)",
                                subtitle = "Calcula pôr/nascer do sol via GPS quando o sensor do carro não responde.",
                                checked = settings.solarNightModeFallback,
                                onCheckedChange = onSolarNightModeFallbackChange
                            )

                            OemDivider(palette)

                            // Sessão de Teste DHU (PC)
                            val isDhuRunning = proxyStatus is ProxyStatus.DhuConnected
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Sessão de Teste DHU (PC)",
                                        style = MaterialTheme.typography.bodyLarge,
                                        fontWeight = FontWeight.Medium,
                                        color = palette.textPrimary
                                    )
                                    Text(
                                        text = if (isDhuRunning) "Ativo em 127.0.0.1:5000" else "Simulador Google DHU via USB",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = palette.textSecondary
                                    )
                                }
                                FilledTonalButton(
                                    onClick = onToggleDhu,
                                    shape = RoundedCornerShape(10.dp),
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                                    colors = ButtonDefaults.filledTonalButtonColors(
                                        containerColor = if (isDhuRunning) {
                                            palette.danger.copy(alpha = 0.18f)
                                        } else {
                                            palette.accentContainer
                                        },
                                        contentColor = if (isDhuRunning) palette.danger else palette.accent
                                    )
                                ) {
                                    Text(
                                        text = if (isDhuRunning) "Parar" else "Iniciar",
                                        style = MaterialTheme.typography.labelMedium,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }

                            OemDivider(palette)

                            // Diagnóstico Samsung / Guia KingInstaller
                            SamsungDiagnosticsBlock(
                                palette = palette,
                                report = installerReport,
                                onRefresh = onRefreshDiagnostics,
                                onShareReport = onShareDiagnostics
                            )
                        }
                    }
                }
            }
        }

        item(key = "settings_spacer") {
            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}

@Composable
private fun SamsungDiagnosticsBlock(
    palette: OemPalette,
    report: InstallerDiagnostics.InstallSourceReport,
    onRefresh: () -> Unit,
    onShareReport: () -> Unit
) {
    var showGuidance by remember(report.status) {
        mutableStateOf(report.status != InstallerDiagnostics.AACompatibilityStatus.COMPATIBLE)
    }

    val (badgeLabel, badgeColor) = when (report.status) {
        InstallerDiagnostics.AACompatibilityStatus.COMPATIBLE -> "Compatível AA" to palette.good
        InstallerDiagnostics.AACompatibilityStatus.INCOMPATIBLE -> "Origem Inválida" to palette.danger
        InstallerDiagnostics.AACompatibilityStatus.PENDING -> "Indeterminado" to palette.warning
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Security,
                    contentDescription = null,
                    tint = palette.accent,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Diagnóstico Samsung / KingInstaller",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            OemStatusPill(text = badgeLabel, color = badgeColor)
        }

        Spacer(modifier = Modifier.height(8.dp))

        Text(
            text = report.deviceLabel(),
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium,
            color = palette.textPrimary
        )
        Text(
            text = report.installSourceSummary(),
            style = MaterialTheme.typography.bodySmall,
            color = palette.textSecondary
        )
        Text(
            text = if (report.gearheadInstalled) {
                "Android Auto (Gearhead): detectado"
            } else {
                "Android Auto (Gearhead): não encontrado"
            },
            style = MaterialTheme.typography.bodySmall,
            color = if (report.gearheadInstalled) palette.good else palette.warning
        )

        Spacer(modifier = Modifier.height(10.dp))

        // Fixed layout: left button uses weight(1f) with ellipsis; right actions never wrap vertically!
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            TextButton(
                onClick = { showGuidance = !showGuidance },
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp)
            ) {
                Icon(
                    imageVector = if (showGuidance) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = null,
                    tint = palette.accent,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = if (showGuidance) "Ocultar guia" else "Guia KingInstaller",
                    style = MaterialTheme.typography.labelMedium,
                    color = palette.accent,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }

            IconButton(
                onClick = onRefresh,
                modifier = Modifier.size(36.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Refresh,
                    contentDescription = "Atualizar diagnóstico",
                    tint = palette.textSecondary,
                    modifier = Modifier.size(18.dp)
                )
            }

            FilledTonalButton(
                onClick = onShareReport,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = palette.accentContainer,
                    contentColor = palette.accent
                )
            ) {
                Icon(
                    imageVector = Icons.Rounded.Share,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "Exportar",
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }

        AnimatedVisibility(visible = showGuidance) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = palette.surfaceElevated,
                border = BorderStroke(1.dp, palette.border),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp)
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "Guia KingInstaller (Modo Clássico)",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.accent
                    )
                    report.classicModeGuidance.forEachIndexed { idx, step ->
                        Text(
                            text = "${idx + 1}. $step",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textSecondary
                        )
                    }
                }
            }
        }
    }
}

// =================================================================================================
// OEM SHARED BUILDING BLOCKS
// =================================================================================================

@Composable
private fun OemCard(
    palette: OemPalette,
    content: @Composable () -> Unit
) {
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = palette.surface),
        border = BorderStroke(1.dp, palette.border),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            content()
        }
    }
}

@Composable
private fun OemSectionCard(
    palette: OemPalette,
    title: String,
    icon: ImageVector,
    trailing: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit
) {
    OemCard(palette = palette) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = palette.accent,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (trailing != null) {
                Spacer(modifier = Modifier.width(8.dp))
                trailing()
            }
        }
        Spacer(modifier = Modifier.height(14.dp))
        content()
    }
}

@Composable
private fun OemToggleRow(
    palette: OemPalette,
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = palette.textPrimary
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = palette.textSecondary
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = palette.accent,
                uncheckedThumbColor = palette.textSecondary,
                uncheckedTrackColor = palette.surfaceElevated,
                uncheckedBorderColor = palette.border
            )
        )
    }
}

@Composable
private fun OemChip(
    palette: OemPalette,
    selected: Boolean,
    label: String,
    onClick: () -> Unit
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                softWrap = false
            )
        },
        colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = palette.accentContainer,
            selectedLabelColor = palette.accent,
            containerColor = palette.surfaceElevated,
            labelColor = palette.textSecondary
        ),
        border = FilterChipDefaults.filterChipBorder(
            enabled = true,
            selected = selected,
            borderColor = palette.border,
            selectedBorderColor = palette.accent.copy(alpha = 0.55f)
        )
    )
}

@Composable
private fun OemStatusPill(text: String, color: Color) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = color.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, color.copy(alpha = 0.28f))
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = color,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
        )
    }
}

@Composable
private fun OemDivider(palette: OemPalette) {
    HorizontalDivider(
        modifier = Modifier.padding(vertical = 10.dp),
        color = palette.border.copy(alpha = 0.6f),
        thickness = 0.75.dp
    )
}
