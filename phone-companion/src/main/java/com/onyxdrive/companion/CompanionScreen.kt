package com.onyxdrive.companion

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DirectionsCar
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.LiveTv
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Security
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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.onyxdrive.carhub.CarHubActivity
import com.onyxdrive.carhub.browser.BookmarkItem
import com.onyxdrive.carhub.browser.BookmarkRepository
import com.onyxdrive.carhub.iptv.IptvChannel
import com.onyxdrive.carhub.iptv.IptvRepository
import com.onyxdrive.proxy.DpiPreset
import com.onyxdrive.proxy.ProxyPreferencesRepository
import com.onyxdrive.proxy.ProxyServiceController
import com.onyxdrive.proxy.ProxySettings
import com.onyxdrive.proxy.ProxyStatus
import com.onyxdrive.proxy.ResolutionPreset
import kotlinx.coroutines.launch

private val OnyxGreen = Color(0xFF34D399)
private val OnyxCyan = Color(0xFF38BDF8)
private val OnyxAmber = Color(0xFFFBBF24)
private val OnyxRed = Color(0xFFF87171)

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

    val preferencesRepo = remember(context) { ProxyPreferencesRepository(context.applicationContext) }
    val bookmarkRepo = remember(context) { BookmarkRepository(context.applicationContext) }
    val iptvRepo = remember(context) { IptvRepository(context.applicationContext) }

    val proxyStatus by ProxyServiceController.statusFlow.collectAsStateWithLifecycle()
    val settings by preferencesRepo.settingsFlow.collectAsStateWithLifecycle(initialValue = ProxySettings())
    val bookmarks by bookmarkRepo.bookmarksFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val iptvChannels by iptvRepo.channelsFlow.collectAsStateWithLifecycle(initialValue = emptyList())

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

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        internalRefreshTick++
    }

    LaunchedEffect(combinedTick, settings.targetBluetoothName) {
        checklistItems = SetupChecklist.evaluateAll(context, settings.targetBluetoothName)
        installerReport = InstallerDiagnostics.inspect(context)
        canWriteSettings = Settings.System.canWrite(context)
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.DirectionsCar,
                            contentDescription = null,
                            tint = OnyxCyan,
                            modifier = Modifier.size(26.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text(
                                text = "OnyxDrive",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "Companion • MyLink 3 Wireless",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                },
                actions = {
                    IconButton(onClick = { internalRefreshTick++ }) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "Atualizar status"
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item(key = "status_banner") {
                ProxyStatusBanner(
                    status = proxyStatus,
                    targetBtName = settings.targetBluetoothName,
                    onStartWireless = { ProxyServiceController.startWirelessProxy(context) },
                    onStop = { ProxyServiceController.stopProxy(context) }
                )
            }

            item(key = "quick_actions") {
                QuickTestAndPreviewCard(
                    isDhuRunning = proxyStatus is ProxyStatus.DhuConnected,
                    onStartOrStopDhu = {
                        if (proxyStatus is ProxyStatus.DhuConnected) {
                            ProxyServiceController.stopProxy(context)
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
                    },
                    onOpenPreview = {
                        runCatching {
                            context.startActivity(CarHubActivity.createPreviewIntent(context))
                        }.onFailure { err ->
                            scope.launch {
                                snackbarHostState.showSnackbar("Falha ao abrir Preview: ${err.message}")
                            }
                        }
                    }
                )
            }

            item(key = "setup_checklist") {
                SetupChecklistCard(
                    items = checklistItems,
                    onRefresh = { internalRefreshTick++ },
                    onAction = { item ->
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
                )
            }

            item(key = "installer_diagnostics") {
                InstallerDiagnosticsCard(
                    report = installerReport,
                    onRefresh = { internalRefreshTick++ },
                    onShareReport = { InstallerDiagnostics.shareDiagnosticsReport(context, installerReport) }
                )
            }

            item(key = "car_control_panel") {
                CarControlPanelCard(
                    settings = settings,
                    canWriteSettings = canWriteSettings,
                    onPassengerModeChange = { enabled ->
                        scope.launch { preferencesRepo.updatePassengerMode(enabled) }
                    },
                    onAutoConnectChange = { enabled ->
                        scope.launch { preferencesRepo.updateAutoConnect(enabled) }
                    },
                    onAutoStartChange = { enabled ->
                        scope.launch { preferencesRepo.updateAutoStart(enabled) }
                    },
                    onTargetBluetoothSave = { name ->
                        val cleaned = name.trim().ifEmpty { "myChevrolet" }
                        scope.launch {
                            preferencesRepo.updateTargetBluetooth(cleaned)
                            snackbarHostState.showSnackbar("Bluetooth alvo salvo: $cleaned")
                        }
                    },
                    onResolutionChange = { preset ->
                        scope.launch { preferencesRepo.updateResolution(preset) }
                    },
                    onDpiChange = { preset ->
                        scope.launch { preferencesRepo.updateDpi(preset) }
                    },
                    onDimScreenChange = { enabled ->
                        scope.launch { preferencesRepo.updateDimScreen(enabled) }
                    },
                    onSolarNightModeFallbackChange = { enabled ->
                        scope.launch { preferencesRepo.updateSolarNightModeFallback(enabled) }
                    },
                    onLockLandscapeOnMirrorChange = { enabled ->
                        scope.launch { preferencesRepo.updateLockLandscapeOnMirror(enabled) }
                    },
                    onOpenWriteSettings = {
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
                )
            }

            item(key = "bookmarks_editor") {
                BookmarksEditorCard(
                    bookmarks = bookmarks,
                    onAddBookmark = { title, url ->
                        val normalizedUrl = normalizeWebUrl(url)
                        val normalizedTitle = title.trim().ifEmpty { normalizedUrl.removePrefix("https://").substringBefore('/') }
                        scope.launch {
                            bookmarkRepo.addBookmark(normalizedTitle, normalizedUrl)
                            snackbarHostState.showSnackbar("Favorito adicionado: $normalizedTitle")
                        }
                    },
                    onRemoveBookmark = { id ->
                        scope.launch { bookmarkRepo.removeBookmark(id) }
                    },
                    onResetDefaults = {
                        scope.launch {
                            bookmarkRepo.resetDefaults()
                            snackbarHostState.showSnackbar("Favoritos padrão restaurados")
                        }
                    }
                )
            }

            item(key = "iptv_importer") {
                IptvImporterCard(
                    channels = iptvChannels,
                    onImportUrl = { url, onDone ->
                        scope.launch {
                            val result = iptvRepo.importFromUrl(url.trim())
                            onDone()
                            result.onSuccess { count ->
                                snackbarHostState.showSnackbar("$count canais importados da URL M3U")
                            }.onFailure { err ->
                                snackbarHostState.showSnackbar("Erro ao importar M3U: ${err.message ?: "falha de rede"}")
                            }
                        }
                    },
                    onImportText = { content ->
                        scope.launch {
                            val count = iptvRepo.importFromM3uText(content)
                            if (count > 0) {
                                snackbarHostState.showSnackbar("$count canais importados do texto M3U")
                            } else {
                                snackbarHostState.showSnackbar("Nenhum canal válido encontrado no texto M3U")
                            }
                        }
                    },
                    onLoadDefaults = {
                        scope.launch {
                            iptvRepo.loadDefaultFreeChannels()
                            snackbarHostState.showSnackbar("Canais abertos padrão carregados")
                        }
                    }
                )
            }

            item(key = "bottom_spacer") {
                Spacer(modifier = Modifier.height(16.dp))
            }
        }
    }
}

@Composable
private fun ProxyStatusBanner(
    status: ProxyStatus,
    targetBtName: String,
    onStartWireless: () -> Unit,
    onStop: () -> Unit
) {
    val (accent, headline, detail, active) = when (status) {
        is ProxyStatus.Idle -> Quad(
            OnyxCyan,
            "Proxy em espera",
            "Pronto para conectar via Bluetooth a \"$targetBtName\" ou testar no DHU.",
            false
        )
        is ProxyStatus.Connecting -> Quad(
            OnyxAmber,
            "Conectando...",
            "Estabelecendo ponte wireless com ${status.target}",
            true
        )
        is ProxyStatus.Running -> Quad(
            OnyxGreen,
            "Proxy Wireless Ativo",
            "Projeção ${status.width}×${status.height} • ${status.dpi} DPI",
            true
        )
        is ProxyStatus.DhuConnected -> Quad(
            OnyxGreen,
            "Sessão DHU Conectada",
            "Endpoint local ${status.endpoint}",
            true
        )
        is ProxyStatus.Error -> Quad(
            OnyxRed,
            "Falha no Proxy",
            status.message,
            false
        )
    }

    Card(
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        modifier = Modifier
            .fillMaxWidth()
            .border(
                width = 1.dp,
                brush = Brush.horizontalGradient(listOf(accent.copy(alpha = 0.65f), accent.copy(alpha = 0.15f))),
                shape = RoundedCornerShape(22.dp)
            )
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    if (status is ProxyStatus.Connecting) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.5.dp,
                            color = accent
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .size(12.dp)
                                .clip(CircleShape)
                                .background(accent)
                        )
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = headline,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }

                if (active) {
                    FilledTonalButton(
                        onClick = onStop,
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = OnyxRed.copy(alpha = 0.2f),
                            contentColor = OnyxRed
                        ),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                    ) {
                        Icon(Icons.Rounded.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Parar")
                    }
                } else {
                    Button(
                        onClick = onStartWireless,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                    ) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Iniciar")
                    }
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = detail,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun QuickTestAndPreviewCard(
    isDhuRunning: Boolean,
    onStartOrStopDhu: () -> Unit,
    onOpenPreview: () -> Unit
) {
    SectionCard(
        title = "Teste Rápido & Simulação 8\"",
        icon = Icons.Rounded.Terminal
    ) {
        Button(
            onClick = onStartOrStopDhu,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            colors = if (isDhuRunning) {
                ButtonDefaults.buttonColors(containerColor = OnyxRed, contentColor = Color.Black)
            } else {
                ButtonDefaults.buttonColors()
            }
        ) {
            Icon(
                imageVector = if (isDhuRunning) Icons.Rounded.Stop else Icons.Rounded.Terminal,
                contentDescription = null,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = if (isDhuRunning) {
                    "Encerrar Sessão de Teste DHU (127.0.0.1:5000)"
                } else {
                    "Iniciar Sessão de Teste DHU (127.0.0.1:5000)"
                },
                fontWeight = FontWeight.SemiBold
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        FilledTonalButton(
            onClick = onOpenPreview,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.TabletAndroid,
                contentDescription = null,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = "Preview Hub 8\" Landscape",
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

@Composable
private fun SetupChecklistCard(
    items: List<SetupChecklist.SetupChecklistItem>,
    onRefresh: () -> Unit,
    onAction: (SetupChecklist.SetupChecklistItem) -> Unit
) {
    val readyCount = items.count {
        it.status == SetupChecklist.ChecklistStatus.READY ||
            it.status == SetupChecklist.ChecklistStatus.OPTIONAL
    }

    SectionCard(
        title = "Checklist de Configuração",
        icon = Icons.Rounded.CheckCircle,
        trailing = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                StatusPill(
                    text = "$readyCount/${items.size}",
                    color = if (readyCount == items.size) OnyxGreen else OnyxAmber
                )
                IconButton(onClick = onRefresh, modifier = Modifier.size(32.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = "Revalidar checklist",
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    ) {
        items.forEachIndexed { index, item ->
            if (index > 0) {
                HorizontalDivider(
                    modifier = Modifier.padding(vertical = 10.dp),
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val (statusIcon, statusTint) = when (item.status) {
                    SetupChecklist.ChecklistStatus.READY -> Icons.Rounded.CheckCircle to OnyxGreen
                    SetupChecklist.ChecklistStatus.ACTION_REQUIRED -> Icons.Rounded.Error to OnyxRed
                    SetupChecklist.ChecklistStatus.WARNING -> Icons.Rounded.Warning to OnyxAmber
                    SetupChecklist.ChecklistStatus.OPTIONAL -> Icons.Rounded.Info to OnyxCyan
                }

                Icon(
                    imageVector = statusIcon,
                    contentDescription = null,
                    tint = statusTint,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.title,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = item.subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                FilledTonalButton(
                    onClick = { onAction(item) },
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text(item.actionLabel, style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

@Composable
private fun InstallerDiagnosticsCard(
    report: InstallerDiagnostics.InstallSourceReport,
    onRefresh: () -> Unit,
    onShareReport: () -> Unit
) {
    var showGuidance by remember(report.status) {
        mutableStateOf(report.status != InstallerDiagnostics.AACompatibilityStatus.COMPATIBLE)
    }

    val (badgeLabel, badgeColor) = when (report.status) {
        InstallerDiagnostics.AACompatibilityStatus.COMPATIBLE -> "Compatível AA" to OnyxGreen
        InstallerDiagnostics.AACompatibilityStatus.INCOMPATIBLE -> "Origem Inválida" to OnyxRed
        InstallerDiagnostics.AACompatibilityStatus.PENDING -> "Indeterminado" to OnyxAmber
    }

    SectionCard(
        title = "Diagnóstico de Instalador (One UI)",
        icon = Icons.Rounded.Security,
        trailing = { StatusPill(text = badgeLabel, color = badgeColor) }
    ) {
        Text(
            text = report.deviceLabel(),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = report.installSourceSummary(),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = if (report.gearheadInstalled) {
                "Android Auto (Gearhead): detectado"
            } else {
                "Android Auto (Gearhead): não encontrado"
            },
            style = MaterialTheme.typography.bodySmall,
            color = if (report.gearheadInstalled) OnyxGreen else OnyxAmber
        )

        Spacer(modifier = Modifier.height(10.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(onClick = { showGuidance = !showGuidance }) {
                Icon(
                    imageVector = if (showGuidance) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(if (showGuidance) "Ocultar guia Modo Clássico" else "Ver guia Modo Clássico")
            }

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                IconButton(onClick = onRefresh, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Rounded.Refresh, contentDescription = "Atualizar diagnóstico", modifier = Modifier.size(18.dp))
                }
                FilledTonalButton(
                    onClick = onShareReport,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Exportar", style = MaterialTheme.typography.labelMedium)
                }
            }
        }

        AnimatedVisibility(visible = showGuidance) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLowest,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp)
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "Guia KingInstaller (Modo Clássico)",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = OnyxCyan
                    )
                    report.classicModeGuidance.forEachIndexed { idx, step ->
                        Text(
                            text = "${idx + 1}. $step",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CarControlPanelCard(
    settings: ProxySettings,
    canWriteSettings: Boolean,
    onPassengerModeChange: (Boolean) -> Unit,
    onAutoConnectChange: (Boolean) -> Unit,
    onAutoStartChange: (Boolean) -> Unit,
    onTargetBluetoothSave: (String) -> Unit,
    onResolutionChange: (ResolutionPreset) -> Unit,
    onDpiChange: (DpiPreset) -> Unit,
    onDimScreenChange: (Boolean) -> Unit,
    onSolarNightModeFallbackChange: (Boolean) -> Unit,
    onLockLandscapeOnMirrorChange: (Boolean) -> Unit,
    onOpenWriteSettings: () -> Unit
) {
    var btNameDraft by remember(settings.targetBluetoothName) {
        mutableStateOf(settings.targetBluetoothName)
    }

    SectionCard(
        title = "Painel de Controle do Carro",
        icon = Icons.Rounded.Tune
    ) {
        ToggleSettingRow(
            title = "Modo Passageiro (VIM)",
            subtitle = "Remove bloqueio de toque e libera vídeo em movimento para o passageiro.",
            checked = settings.passengerModeEnabled,
            onCheckedChange = onPassengerModeChange
        )
        HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

        ToggleSettingRow(
            title = "Auto-Conectar Bluetooth",
            subtitle = "Inicia o proxy automaticamente ao detectar o Bluetooth do carro.",
            checked = settings.autoConnectBluetooth,
            onCheckedChange = onAutoConnectChange
        )
        HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

        ToggleSettingRow(
            title = "Auto-Iniciar Head Unit Server",
            subtitle = "Usa Acessibilidade para ligar o servidor do Android Auto sem toque.",
            checked = settings.autoStartHeadUnitServer,
            onCheckedChange = onAutoStartChange
        )
        HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

        ToggleSettingRow(
            title = "Escurecer Tela do Celular",
            subtitle = "Reduz o brilho mínimo durante a projeção para evitar aquecimento e burn-in OLED.",
            checked = settings.dimPhoneScreen,
            onCheckedChange = onDimScreenChange
        )
        HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

        ToggleSettingRow(
            title = "Modo Noite Solar (Fallback)",
            subtitle = "Calcula pôr/nascer do sol via GPS quando o sensor de farol do carro não estiver ativo.",
            checked = settings.solarNightModeFallback,
            onCheckedChange = onSolarNightModeFallbackChange
        )
        HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

        ToggleSettingRow(
            title = "Travar Paisagem ao Espelhar",
            subtitle = "Força orientação horizontal no celular durante o espelhamento 60fps no MyLink 3.",
            checked = settings.lockLandscapeOnMirror,
            onCheckedChange = onLockLandscapeOnMirrorChange
        )
        HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Permissão WRITE_SETTINGS",
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium
                    )
                    StatusPill(
                        text = if (canWriteSettings) "Concedida" else "Pendente",
                        color = if (canWriteSettings) OnyxGreen else OnyxAmber
                    )
                }
                Text(
                    text = if (canWriteSettings) {
                        "Necessária para Escurecer Tela OLED e Travar Paisagem automaticamente."
                    } else {
                        "Conceda acesso a Modificar configurações do sistema para brilho mínimo e trava de rotação."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            FilledTonalButton(
                onClick = onOpenWriteSettings,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text(
                    text = if (canWriteSettings) "Gerenciar" else "Permitir",
                    style = MaterialTheme.typography.labelMedium
                )
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = btNameDraft,
                onValueChange = { btNameDraft = it },
                label = { Text("Dispositivo Bluetooth do carro") },
                placeholder = { Text("myChevrolet") },
                leadingIcon = { Icon(Icons.Rounded.Bluetooth, contentDescription = null) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { onTargetBluetoothSave(btNameDraft) }),
                modifier = Modifier.weight(1f)
            )
            FilledTonalButton(
                onClick = { onTargetBluetoothSave(btNameDraft) },
                enabled = btNameDraft.trim() != settings.targetBluetoothName,
                shape = RoundedCornerShape(12.dp)
            ) {
                Text("Salvar")
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        Text(
            text = "Resolução da Projeção",
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold
        )
        Spacer(modifier = Modifier.height(6.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ResolutionPreset.entries.forEach { preset ->
                val label = "${preset.width}x${preset.height} ${preset.fps}fps"
                FilterChip(
                    selected = settings.resolutionPreset == preset,
                    onClick = { onResolutionChange(preset) },
                    label = { Text(label) }
                )
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        Text(
            text = "Escala DPI (Tela 8\" MyLink 3)",
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold
        )
        Spacer(modifier = Modifier.height(6.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            DpiPreset.entries.forEach { preset ->
                FilterChip(
                    selected = settings.dpiPreset == preset,
                    onClick = { onDpiChange(preset) },
                    label = { Text(preset.label) }
                )
            }
        }
    }
}

@Composable
private fun BookmarksEditorCard(
    bookmarks: List<BookmarkItem>,
    onAddBookmark: (title: String, url: String) -> Unit,
    onRemoveBookmark: (id: String) -> Unit,
    onResetDefaults: () -> Unit
) {
    var titleInput by remember { mutableStateOf("") }
    var urlInput by remember { mutableStateOf("") }
    var expandedAdd by remember { mutableStateOf(false) }

    SectionCard(
        title = "Favoritos do Navegador (${bookmarks.size})",
        icon = Icons.Rounded.Bookmark,
        trailing = {
            Row {
                IconButton(onClick = onResetDefaults, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Rounded.RestartAlt, contentDescription = "Restaurar padrões", modifier = Modifier.size(18.dp))
                }
                IconButton(onClick = { expandedAdd = !expandedAdd }, modifier = Modifier.size(34.dp)) {
                    Icon(
                        imageVector = if (expandedAdd) Icons.Rounded.ExpandLess else Icons.Rounded.Add,
                        contentDescription = "Adicionar favorito",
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
                    label = { Text("Nome (ex: YouTube, Disney+)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = urlInput,
                    onValueChange = { urlInput = it },
                    label = { Text("URL (ex: https://m.youtube.com)") },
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
                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Adicionar")
                }
            }
        }

        if (bookmarks.isEmpty()) {
            Text(
                text = "Nenhum favorito salvo. Toque em + para adicionar ou restaure os padrões.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            bookmarks.forEachIndexed { index, item ->
                if (index > 0) {
                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 8.dp),
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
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
                            .background(Color(item.accentColorHex).copy(alpha = 0.25f)),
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
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = item.url,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    IconButton(onClick = { onRemoveBookmark(item.id) }) {
                        Icon(
                            imageVector = Icons.Rounded.Delete,
                            contentDescription = "Remover ${item.title}",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun IptvImporterCard(
    channels: List<IptvChannel>,
    onImportUrl: (url: String, onDone: () -> Unit) -> Unit,
    onImportText: (content: String) -> Unit,
    onLoadDefaults: () -> Unit
) {
    var useTextMode by remember { mutableStateOf(false) }
    var m3uUrl by remember { mutableStateOf("") }
    var m3uText by remember { mutableStateOf("") }
    var isImporting by remember { mutableStateOf(false) }

    SectionCard(
        title = "IPTV / TV Aberta (.m3u)",
        icon = Icons.Rounded.LiveTv,
        trailing = {
            StatusPill(
                text = "${channels.size} canais",
                color = if (channels.isNotEmpty()) OnyxGreen else OnyxAmber
            )
        }
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = !useTextMode,
                onClick = { useTextMode = false },
                label = { Text("URL .m3u") }
            )
            FilterChip(
                selected = useTextMode,
                onClick = { useTextMode = true },
                label = { Text("Colar texto M3U") }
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
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(
                    onClick = onLoadDefaults,
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Canais Abertos")
                }
                Button(
                    onClick = {
                        if (m3uUrl.isNotBlank() && !isImporting) {
                            isImporting = true
                            onImportUrl(m3uUrl) { isImporting = false }
                        }
                    },
                    enabled = m3uUrl.isNotBlank() && !isImporting,
                    shape = RoundedCornerShape(12.dp)
                ) {
                    if (isImporting) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                    }
                    Text("Importar URL")
                }
            }
        } else {
            OutlinedTextField(
                value = m3uText,
                onValueChange = { m3uText = it },
                label = { Text("Conteúdo #EXTM3U") },
                placeholder = { Text("#EXTM3U\n#EXTINF:-1,Canal Aberto\nhttps://stream.m3u8") },
                minLines = 4,
                maxLines = 6,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                OutlinedButton(
                    onClick = onLoadDefaults,
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Canais Abertos")
                }
                Button(
                    onClick = {
                        if (m3uText.isNotBlank()) {
                            onImportText(m3uText)
                            m3uText = ""
                        }
                    },
                    enabled = m3uText.isNotBlank(),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Importar Texto")
                }
            }
        }

        if (channels.isNotEmpty()) {
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = "Canais carregados (prévia):",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(4.dp))
            channels.take(5).forEach { ch ->
                Text(
                    text = "• ${ch.name} (${ch.group})",
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (channels.size > 5) {
                Text(
                    text = "+ ${channels.size - 5} canais disponíveis no Hub do Carro",
                    style = MaterialTheme.typography.labelSmall,
                    color = OnyxCyan,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
        }
    }
}

@Composable
private fun ToggleSettingRow(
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
                fontWeight = FontWeight.Medium
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun SectionCard(
    title: String,
    icon: ImageVector,
    trailing: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit
) {
    Card(
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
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
                        tint = OnyxCyan,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                trailing?.invoke()
            }
            Spacer(modifier = Modifier.height(14.dp))
            content()
        }
    }
}

@Composable
private fun StatusPill(text: String, color: Color) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = color.copy(alpha = 0.16f)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = color,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
        )
    }
}

private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)

private fun normalizeWebUrl(raw: String): String {
    val trimmed = raw.trim()
    return if (trimmed.startsWith("http://", ignoreCase = true) ||
        trimmed.startsWith("https://", ignoreCase = true)
    ) {
        trimmed
    } else {
        "https://$trimmed"
    }
}
