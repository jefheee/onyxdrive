package com.onyxdrive.companion

import androidx.compose.ui.graphics.Color
import com.onyxdrive.proxy.DataSaverLevel
import com.onyxdrive.proxy.ProxySettings
import com.onyxdrive.proxy.ProxyStatus

/**
 * Chevrolet Onix Plus LTZ OEM color palette shared across Companion UI and MainActivity system chrome.
 */
object OnixOemColors {
    // Dark mode — Black Piano
    val DarkBackground = Color(0xFF07080A)
    val DarkSurface = Color(0xFF101318)
    val DarkSurfaceElevated = Color(0xFF171B22)
    val DarkSurfaceHighest = Color(0xFF1F252F)
    val DarkBorder = Color(0xFF232A35)
    val DarkTextPrimary = Color(0xFFF3F6FA)
    val DarkTextSecondary = Color(0xFF9BA6B8)
    val DarkAccent = Color(0xFF2196F3)
    val DarkAccentContainer = Color(0xFF0E2A45)

    // Light mode — Brushed Silver
    val LightBackground = Color(0xFFEEF1F5)
    val LightSurface = Color(0xFFFFFFFF)
    val LightSurfaceElevated = Color(0xFFF5F7FA)
    val LightSurfaceHighest = Color(0xFFE5EAF0)
    val LightBorder = Color(0xFFD5DCE6)
    val LightTextPrimary = Color(0xFF0C1118)
    val LightTextSecondary = Color(0xFF526074)
    val LightAccent = Color(0xFF0284C7)
    val LightAccentContainer = Color(0xFFDCEFFB)

    // Brand & semantic accents
    val ChevyGold = Color(0xFFD4A017)
    val ChevyGoldDark = Color(0xFFB3860E)
    val StatusGoodDark = Color(0xFF2ECC71)
    val StatusGoodLight = Color(0xFF15803D)
    val StatusWarningDark = Color(0xFFF5B041)
    val StatusWarningLight = Color(0xFFB45309)
    val StatusDangerDark = Color(0xFFEF5350)
    val StatusDangerLight = Color(0xFFDC2626)
}

/**
 * 3-tab bottom navigation destinations for the minimalist OnyxDrive Companion app.
 */
enum class CompanionTab(val label: String) {
    HOME("Início"),
    MEDIA_TV("Mídia & TV"),
    SETTINGS("Ajustes")
}

/**
 * Compact 3-way selector for mobile data saver in Settings -> Bateria & Dados Móveis.
 */
enum class DataSaverChoice(
    val shortLabel: String,
    val detailLabel: String,
    val enabled: Boolean,
    val level: DataSaverLevel
) {
    OFF(
        shortLabel = "Desligado",
        detailLabel = "Sem limite de resolução no 4G/5G",
        enabled = false,
        level = DataSaverLevel.OFF
    ),
    HD_720P(
        shortLabel = "720p",
        detailLabel = "Equilibrado (até 720p / 2 Mbps no 4G/5G)",
        enabled = true,
        level = DataSaverLevel.BALANCED
    ),
    SD_480P(
        shortLabel = "480p",
        detailLabel = "Máximo (até 480p / 1,2 Mbps no 4G/5G)",
        enabled = true,
        level = DataSaverLevel.MAX
    );

    companion object {
        fun fromSettings(settings: ProxySettings): DataSaverChoice {
            if (!settings.dataSaverEnabled) return OFF
            return when (settings.dataSaverLevel) {
                DataSaverLevel.OFF -> OFF
                DataSaverLevel.BALANCED -> HD_720P
                DataSaverLevel.MAX -> SD_480P
            }
        }
    }
}

/**
 * Evaluated health state for the Tab 1 compact status pill.
 * Only expands pending items automatically when at least one required item is missing.
 */
data class CompanionHealthSummary(
    val allItems: List<SetupChecklist.SetupChecklistItem>,
    val pendingRequired: List<SetupChecklist.SetupChecklistItem>,
    val advisoryItems: List<SetupChecklist.SetupChecklistItem>,
    val isAllReady: Boolean,
    val shouldAutoExpandPending: Boolean,
    val pillLabel: String
)

fun evaluateCompanionHealth(
    items: List<SetupChecklist.SetupChecklistItem>
): CompanionHealthSummary {
    val pendingRequired = items.filter {
        it.status == SetupChecklist.ChecklistStatus.ACTION_REQUIRED
    }
    val advisoryItems = items.filter {
        it.status == SetupChecklist.ChecklistStatus.WARNING
    }
    val allReady = pendingRequired.isEmpty()
    val pillLabel = when {
        allReady -> "Tudo pronto para o Onix"
        pendingRequired.size == 1 -> "1 item pendente para o Onix"
        else -> "${pendingRequired.size} itens pendentes para o Onix"
    }
    return CompanionHealthSummary(
        allItems = items,
        pendingRequired = pendingRequired,
        advisoryItems = advisoryItems,
        isAllReady = allReady,
        shouldAutoExpandPending = !allReady,
        pillLabel = pillLabel
    )
}

enum class HeroTone {
    IDLE,
    CONNECTING,
    CONNECTED,
    ERROR
}

/**
 * Presentation model for the Tab 1 Hero car connection card (`myChevrolet`).
 */
data class HeroConnectionState(
    val vehicleName: String,
    val statusBadge: String,
    val headline: String,
    val detail: String,
    val primaryActionLabel: String,
    val isActive: Boolean,
    val tone: HeroTone
)

fun resolveHeroConnectionState(
    status: ProxyStatus,
    targetBluetoothName: String
): HeroConnectionState {
    val btName = targetBluetoothName.trim().ifEmpty { "myChevrolet" }
    return when (status) {
        is ProxyStatus.Idle -> HeroConnectionState(
            vehicleName = btName,
            statusBadge = "Em espera",
            headline = "Pronto para conectar",
            detail = "Aproxime-se do Onix ($btName) ou inicie a ponte wireless manualmente.",
            primaryActionLabel = "Conectar ao Onix",
            isActive = false,
            tone = HeroTone.IDLE
        )
        is ProxyStatus.Connecting -> HeroConnectionState(
            vehicleName = btName,
            statusBadge = "Conectando",
            headline = "Conectando a ${status.target}",
            detail = "Estabelecendo ponte wireless com o MyLink 3...",
            primaryActionLabel = "Cancelar conexão",
            isActive = true,
            tone = HeroTone.CONNECTING
        )
        is ProxyStatus.Running -> HeroConnectionState(
            vehicleName = btName,
            statusBadge = "Conectado",
            headline = "Conectado ao MyLink 3",
            detail = "Projeção ativa • ${status.width}×${status.height} • ${status.dpi} DPI",
            primaryActionLabel = "Desconectar",
            isActive = true,
            tone = HeroTone.CONNECTED
        )
        is ProxyStatus.DhuConnected -> HeroConnectionState(
            vehicleName = btName,
            statusBadge = "DHU Ativo",
            headline = "Simulador DHU conectado",
            detail = "Sessão de teste PC ativa em ${status.endpoint}",
            primaryActionLabel = "Encerrar sessão",
            isActive = true,
            tone = HeroTone.CONNECTED
        )
        is ProxyStatus.Error -> HeroConnectionState(
            vehicleName = btName,
            statusBadge = "Atenção",
            headline = "Falha na conexão",
            detail = status.message.ifBlank { "Não foi possível iniciar o proxy wireless." },
            primaryActionLabel = "Tentar novamente",
            isActive = false,
            tone = HeroTone.ERROR
        )
    }
}

/**
 * Normalizes user-entered URLs for Cockpit Web shortcuts.
 */
fun normalizeWebUrl(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return ""
    return if (trimmed.startsWith("http://", ignoreCase = true) ||
        trimmed.startsWith("https://", ignoreCase = true)
    ) {
        trimmed
    } else {
        "https://$trimmed"
    }
}
