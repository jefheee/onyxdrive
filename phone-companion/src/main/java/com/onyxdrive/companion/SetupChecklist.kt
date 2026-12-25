package com.onyxdrive.companion

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.onyxdrive.carhub.SystemMediaListenerService
import com.onyxdrive.proxy.AaStarterAccessibilityService

/**
 * Live pre-flight checklist and direct Android Settings launchers for OnyxDrive
 * on Samsung One UI (Android 15/16/17) + Chevrolet MyLink 3.
 */
object SetupChecklist {

    enum class ChecklistStatus {
        READY,
        ACTION_REQUIRED,
        WARNING,
        OPTIONAL
    }

    enum class ChecklistItemId {
        RUNTIME_PERMISSIONS,
        BLUETOOTH_PAIRING,
        SAMSUNG_AUTO_BLOCKER,
        ACCESSIBILITY_SERVICE,
        NOTIFICATION_LISTENER,
        ANDROID_AUTO_DEV_MODE
    }

    data class SetupChecklistItem(
        val id: ChecklistItemId,
        val title: String,
        val subtitle: String,
        val status: ChecklistStatus,
        val actionLabel: String
    )

    fun requiredRuntimePermissions(sdkInt: Int = Build.VERSION.SDK_INT): List<String> = buildList {
        if (sdkInt >= Build.VERSION_CODES.S) {
            add(Manifest.permission.BLUETOOTH_CONNECT)
            add(Manifest.permission.BLUETOOTH_SCAN)
        }
        add(Manifest.permission.ACCESS_FINE_LOCATION)
        add(Manifest.permission.ACCESS_COARSE_LOCATION)
        add(Manifest.permission.RECORD_AUDIO)
        if (sdkInt >= Build.VERSION_CODES.TIRAMISU) {
            add(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    fun missingRuntimePermissions(context: Context): List<String> {
        return requiredRuntimePermissions().filter { permission ->
            ContextCompat.checkSelfPermission(context, permission) != PackageManager.PERMISSION_GRANTED
        }
    }

    fun isDeviceNameMatched(bondedNames: Collection<String>, targetName: String): Boolean {
        val needle = targetName.trim()
        if (needle.isEmpty()) return false
        return bondedNames.any { bonded ->
            bonded.contains(needle, ignoreCase = true)
        }
    }

    fun evaluateAll(
        context: Context,
        targetBluetoothName: String = "myChevrolet"
    ): List<SetupChecklistItem> {
        return listOf(
            checkRuntimePermissions(context),
            checkBluetoothPairing(context, targetBluetoothName),
            checkSamsungAutoBlocker(),
            checkAccessibilityService(context),
            checkNotificationListener(context),
            checkAndroidAutoDeveloperMode(context)
        )
    }

    private fun checkRuntimePermissions(context: Context): SetupChecklistItem {
        val missing = missingRuntimePermissions(context)
        return if (missing.isEmpty()) {
            SetupChecklistItem(
                id = ChecklistItemId.RUNTIME_PERMISSIONS,
                title = "Permissões do sistema",
                subtitle = "Bluetooth, Localização, Notificações e Microfone concedidos.",
                status = ChecklistStatus.READY,
                actionLabel = "Detalhes"
            )
        } else {
            val friendly = missing.map { shortPermissionLabel(it) }.distinct().joinToString(", ")
            SetupChecklistItem(
                id = ChecklistItemId.RUNTIME_PERMISSIONS,
                title = "Permissões do sistema",
                subtitle = "Pendentes: $friendly.",
                status = ChecklistStatus.ACTION_REQUIRED,
                actionLabel = "Conceder"
            )
        }
    }

    @SuppressLint("MissingPermission")
    private fun checkBluetoothPairing(
        context: Context,
        targetBluetoothName: String
    ): SetupChecklistItem {
        val normalizedTarget = targetBluetoothName.trim().ifEmpty { "myChevrolet" }
        val needsBtConnect = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.BLUETOOTH_CONNECT
            ) != PackageManager.PERMISSION_GRANTED

        if (needsBtConnect) {
            return SetupChecklistItem(
                id = ChecklistItemId.BLUETOOTH_PAIRING,
                title = "Bluetooth ($normalizedTarget)",
                subtitle = "Conceda permissão de Dispositivos Próximos para verificar o pareamento.",
                status = ChecklistStatus.WARNING,
                actionLabel = "Bluetooth"
            )
        }

        val btManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter = btManager?.adapter
        if (adapter == null) {
            return SetupChecklistItem(
                id = ChecklistItemId.BLUETOOTH_PAIRING,
                title = "Bluetooth ($normalizedTarget)",
                subtitle = "Adaptador Bluetooth indisponível neste dispositivo.",
                status = ChecklistStatus.WARNING,
                actionLabel = "Configurar"
            )
        }

        val bondedNames = runCatching {
            adapter.bondedDevices?.mapNotNull { it.name }.orEmpty()
        }.getOrDefault(emptyList())

        val paired = isDeviceNameMatched(bondedNames, normalizedTarget)
        return when {
            paired && adapter.isEnabled -> SetupChecklistItem(
                id = ChecklistItemId.BLUETOOTH_PAIRING,
                title = "Bluetooth ($normalizedTarget)",
                subtitle = "Dispositivo pareado encontrado e Bluetooth ativo.",
                status = ChecklistStatus.READY,
                actionLabel = "Bluetooth"
            )
            paired -> SetupChecklistItem(
                id = ChecklistItemId.BLUETOOTH_PAIRING,
                title = "Bluetooth ($normalizedTarget)",
                subtitle = "Dispositivo pareado, mas o Bluetooth está desligado.",
                status = ChecklistStatus.WARNING,
                actionLabel = "Ativar"
            )
            else -> SetupChecklistItem(
                id = ChecklistItemId.BLUETOOTH_PAIRING,
                title = "Bluetooth ($normalizedTarget)",
                subtitle = "Pareie o celular com \"$normalizedTarget\" no MyLink 3 para conexão automática.",
                status = ChecklistStatus.ACTION_REQUIRED,
                actionLabel = "Parear"
            )
        }
    }

    private fun checkSamsungAutoBlocker(): SetupChecklistItem {
        val isSamsung = InstallerDiagnostics.isSamsungDevice()
        return if (isSamsung) {
            SetupChecklistItem(
                id = ChecklistItemId.SAMSUNG_AUTO_BLOCKER,
                title = "Samsung Bloqueador Automático",
                subtitle = "Em Segurança e privacidade > Bloqueador automático, mantenha desativado para instalar via KingInstaller e usar ADB/DHU.",
                status = ChecklistStatus.WARNING,
                actionLabel = "Abrir"
            )
        } else {
            SetupChecklistItem(
                id = ChecklistItemId.SAMSUNG_AUTO_BLOCKER,
                title = "Samsung Bloqueador Automático",
                subtitle = "Não aplicável (dispositivo não-Samsung).",
                status = ChecklistStatus.OPTIONAL,
                actionLabel = "Segurança"
            )
        }
    }

    private fun checkAccessibilityService(context: Context): SetupChecklistItem {
        val enabled = runCatching {
            AaStarterAccessibilityService.isAccessibilityEnabled(context)
        }.getOrDefault(false)

        return if (enabled) {
            SetupChecklistItem(
                id = ChecklistItemId.ACCESSIBILITY_SERVICE,
                title = "Acessibilidade (Auto-Start HUS)",
                subtitle = "Serviço ativo para iniciar o Servidor da Unidade Principal automaticamente.",
                status = ChecklistStatus.READY,
                actionLabel = "Configurar"
            )
        } else {
            SetupChecklistItem(
                id = ChecklistItemId.ACCESSIBILITY_SERVICE,
                title = "Acessibilidade (Auto-Start HUS)",
                subtitle = "Ative o serviço do OnyxDrive em Aplicativos instalados para iniciar o Android Auto sem toque.",
                status = ChecklistStatus.ACTION_REQUIRED,
                actionLabel = "Ativar"
            )
        }
    }

    private fun checkNotificationListener(context: Context): SetupChecklistItem {
        val enabled = runCatching {
            SystemMediaListenerService.isNotificationAccessEnabled(context)
        }.getOrDefault(false)

        return if (enabled) {
            SetupChecklistItem(
                id = ChecklistItemId.NOTIFICATION_LISTENER,
                title = "Acesso a Notificações (Mídia)",
                subtitle = "Conectado ao Now Playing (Spotify, YouTube, IPTV e controles do volante).",
                status = ChecklistStatus.READY,
                actionLabel = "Configurar"
            )
        } else {
            SetupChecklistItem(
                id = ChecklistItemId.NOTIFICATION_LISTENER,
                title = "Acesso a Notificações (Mídia)",
                subtitle = "Necessário para exibir capa, título e controles de mídia no Cockpit 8\".",
                status = ChecklistStatus.ACTION_REQUIRED,
                actionLabel = "Permitir"
            )
        }
    }

    private fun checkAndroidAutoDeveloperMode(context: Context): SetupChecklistItem {
        val gearheadInstalled = InstallerDiagnostics.isPackageInstalled(
            context.packageManager,
            InstallerDiagnostics.GEARHEAD_PKG
        )
        return if (gearheadInstalled) {
            SetupChecklistItem(
                id = ChecklistItemId.ANDROID_AUTO_DEV_MODE,
                title = "Modo Desenvolvedor Android Auto",
                subtitle = "Toque 10x em Versão no Android Auto > ative Fontes desconhecidas e Iniciar servidor da unidade principal.",
                status = ChecklistStatus.OPTIONAL,
                actionLabel = "Abrir AA"
            )
        } else {
            SetupChecklistItem(
                id = ChecklistItemId.ANDROID_AUTO_DEV_MODE,
                title = "Modo Desenvolvedor Android Auto",
                subtitle = "Android Auto (com.google.android.projection.gearhead) não detectado.",
                status = ChecklistStatus.WARNING,
                actionLabel = "Abrir AA"
            )
        }
    }

    fun openAppDetailsSettings(context: Context) {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", context.packageName, null)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        launchSafely(context, intent)
    }

    fun openBluetoothSettings(context: Context) {
        launchSafely(context, Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
    }

    fun openSamsungAutoBlockerSettings(context: Context) {
        val samsungSecurity = Intent("com.samsung.android.settings.SECURITY_AND_PRIVACY").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (launchIfResolvable(context, samsungSecurity)) return
        launchSafely(context, Intent(Settings.ACTION_SECURITY_SETTINGS))
    }

    fun openAccessibilitySettings(context: Context) {
        launchSafely(context, Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
    }

    fun openNotificationListenerSettings(context: Context) {
        launchSafely(context, Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
    }

    fun openAndroidAutoSettings(context: Context) {
        val candidates = listOf(
            Intent("com.google.android.projection.gearhead.SETTINGS").apply {
                setPackage(InstallerDiagnostics.GEARHEAD_PKG)
            },
            Intent().apply {
                setClassName(
                    InstallerDiagnostics.GEARHEAD_PKG,
                    "com.google.android.projection.gearhead.companion.settings.DefaultSettingsActivity"
                )
            },
            context.packageManager.getLaunchIntentForPackage(InstallerDiagnostics.GEARHEAD_PKG),
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.fromParts("package", InstallerDiagnostics.GEARHEAD_PKG, null)
            }
        )
        for (intent in candidates) {
            if (intent != null && launchIfResolvable(context, intent)) return
        }
        launchSafely(context, Intent(Settings.ACTION_SETTINGS))
    }

    private fun launchIfResolvable(context: Context, intent: Intent): Boolean {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            if (intent.resolveActivity(context.packageManager) != null) {
                context.startActivity(intent)
                true
            } else {
                false
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun launchSafely(context: Context, intent: Intent) {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val started = runCatching { context.startActivity(intent) }.isSuccess
        if (!started) {
            runCatching {
                context.startActivity(
                    Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
        }
    }

    private fun shortPermissionLabel(permission: String): String = when (permission) {
        Manifest.permission.BLUETOOTH_CONNECT -> "Bluetooth (Conectar)"
        Manifest.permission.BLUETOOTH_SCAN -> "Bluetooth (Buscar)"
        Manifest.permission.ACCESS_FINE_LOCATION,
        Manifest.permission.ACCESS_COARSE_LOCATION -> "Localização"
        Manifest.permission.POST_NOTIFICATIONS -> "Notificações"
        Manifest.permission.RECORD_AUDIO -> "Microfone"
        else -> permission.substringAfterLast('.')
    }
}
