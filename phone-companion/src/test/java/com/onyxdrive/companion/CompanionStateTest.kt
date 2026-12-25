package com.onyxdrive.companion

import androidx.compose.ui.graphics.Color
import com.onyxdrive.companion.SetupChecklist.ChecklistItemId
import com.onyxdrive.companion.SetupChecklist.ChecklistStatus
import com.onyxdrive.companion.SetupChecklist.SetupChecklistItem
import com.onyxdrive.proxy.DataSaverLevel
import com.onyxdrive.proxy.ProxySettings
import com.onyxdrive.proxy.ProxyStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CompanionStateTest {

    @Test
    fun `bottom navigation exposes exact 3 minimalist tabs`() {
        val tabs = CompanionTab.entries
        assertEquals(3, tabs.size)
        assertEquals(listOf("Início", "Mídia & TV", "Ajustes"), tabs.map { it.label })
    }

    @Test
    fun `health summary collapses into ready pill when all required items pass`() {
        val items = listOf(
            sampleItem(ChecklistItemId.RUNTIME_PERMISSIONS, ChecklistStatus.READY),
            sampleItem(ChecklistItemId.BLUETOOTH_PAIRING, ChecklistStatus.READY),
            sampleItem(ChecklistItemId.SAMSUNG_AUTO_BLOCKER, ChecklistStatus.WARNING),
            sampleItem(ChecklistItemId.ACCESSIBILITY_SERVICE, ChecklistStatus.READY),
            sampleItem(ChecklistItemId.NOTIFICATION_LISTENER, ChecklistStatus.READY),
            sampleItem(ChecklistItemId.ANDROID_AUTO_DEV_MODE, ChecklistStatus.OPTIONAL)
        )

        val summary = evaluateCompanionHealth(items)

        assertTrue(summary.isAllReady)
        assertFalse(summary.shouldAutoExpandPending)
        assertEquals("Tudo pronto para o Onix", summary.pillLabel)
        assertTrue(summary.pendingRequired.isEmpty())
        assertEquals(1, summary.advisoryItems.size)
    }

    @Test
    fun `health summary auto-expands pending items when required permissions or services are missing`() {
        val items = listOf(
            sampleItem(ChecklistItemId.RUNTIME_PERMISSIONS, ChecklistStatus.ACTION_REQUIRED),
            sampleItem(ChecklistItemId.BLUETOOTH_PAIRING, ChecklistStatus.READY),
            sampleItem(ChecklistItemId.ACCESSIBILITY_SERVICE, ChecklistStatus.ACTION_REQUIRED),
            sampleItem(ChecklistItemId.NOTIFICATION_LISTENER, ChecklistStatus.READY)
        )

        val summary = evaluateCompanionHealth(items)

        assertFalse(summary.isAllReady)
        assertTrue(summary.shouldAutoExpandPending)
        assertEquals(2, summary.pendingRequired.size)
        assertEquals("2 itens pendentes para o Onix", summary.pillLabel)
    }

    @Test
    fun `health summary uses singular label for single pending required item`() {
        val items = listOf(
            sampleItem(ChecklistItemId.NOTIFICATION_LISTENER, ChecklistStatus.ACTION_REQUIRED),
            sampleItem(ChecklistItemId.RUNTIME_PERMISSIONS, ChecklistStatus.READY)
        )

        val summary = evaluateCompanionHealth(items)

        assertFalse(summary.isAllReady)
        assertEquals("1 item pendente para o Onix", summary.pillLabel)
    }

    @Test
    fun `data saver choice maps cleanly between ProxySettings and 3-way UI presets`() {
        assertEquals(
            DataSaverChoice.OFF,
            DataSaverChoice.fromSettings(
                ProxySettings(dataSaverEnabled = false, dataSaverLevel = DataSaverLevel.MAX)
            )
        )
        assertEquals(
            DataSaverChoice.OFF,
            DataSaverChoice.fromSettings(
                ProxySettings(dataSaverEnabled = true, dataSaverLevel = DataSaverLevel.OFF)
            )
        )
        assertEquals(
            DataSaverChoice.HD_720P,
            DataSaverChoice.fromSettings(
                ProxySettings(dataSaverEnabled = true, dataSaverLevel = DataSaverLevel.BALANCED)
            )
        )
        assertEquals(
            DataSaverChoice.SD_480P,
            DataSaverChoice.fromSettings(
                ProxySettings(dataSaverEnabled = true, dataSaverLevel = DataSaverLevel.MAX)
            )
        )
        assertEquals(listOf("Desligado", "720p", "480p"), DataSaverChoice.entries.map { it.shortLabel })
    }

    @Test
    fun `hero connection state handles all proxy lifecycle transitions`() {
        val idle = resolveHeroConnectionState(ProxyStatus.Idle, "myChevrolet")
        assertFalse(idle.isActive)
        assertEquals(HeroTone.IDLE, idle.tone)
        assertEquals("myChevrolet", idle.vehicleName)
        assertEquals("Conectar ao Onix", idle.primaryActionLabel)

        val connecting = resolveHeroConnectionState(ProxyStatus.Connecting("myChevrolet"), "   ")
        assertTrue(connecting.isActive)
        assertEquals(HeroTone.CONNECTING, connecting.tone)
        assertEquals("myChevrolet", connecting.vehicleName)

        val running = resolveHeroConnectionState(ProxyStatus.Running(1280, 720, 145), "Onix LTZ")
        assertTrue(running.isActive)
        assertEquals(HeroTone.CONNECTED, running.tone)
        assertEquals("Desconectar", running.primaryActionLabel)
        assertTrue(running.detail.contains("1280×720"))
        assertTrue(running.detail.contains("145 DPI"))

        val dhu = resolveHeroConnectionState(ProxyStatus.DhuConnected("127.0.0.1:5000"), "myChevrolet")
        assertTrue(dhu.isActive)
        assertEquals(HeroTone.CONNECTED, dhu.tone)
        assertTrue(dhu.detail.contains("127.0.0.1:5000"))

        val error = resolveHeroConnectionState(ProxyStatus.Error("BT indisponível"), "myChevrolet")
        assertFalse(error.isActive)
        assertEquals(HeroTone.ERROR, error.tone)
        assertEquals("BT indisponível", error.detail)
    }

    @Test
    fun `normalizeWebUrl prefixes https and preserves existing scheme`() {
        assertEquals("https://globoplay.globo.com", normalizeWebUrl("globoplay.globo.com"))
        assertEquals("https://m.youtube.com", normalizeWebUrl("  https://m.youtube.com  "))
        assertEquals("http://192.168.1.10/live", normalizeWebUrl("http://192.168.1.10/live"))
        assertEquals("", normalizeWebUrl("   "))
    }

    @Test
    fun `oem palette matches chevrolet onix plus ltz hex specification`() {
        assertEquals(Color(0xFF07080A), OnixOemColors.DarkBackground)
        assertEquals(Color(0xFF101318), OnixOemColors.DarkSurface)
        assertEquals(Color(0xFF171B22), OnixOemColors.DarkSurfaceElevated)
        assertEquals(Color(0xFF2196F3), OnixOemColors.DarkAccent)
        assertEquals(Color(0xFFEEF1F5), OnixOemColors.LightBackground)
        assertEquals(Color(0xFFFFFFFF), OnixOemColors.LightSurface)
        assertEquals(Color(0xFF0284C7), OnixOemColors.LightAccent)
        assertEquals(Color(0xFFD4A017), OnixOemColors.ChevyGold)
    }

    private fun sampleItem(id: ChecklistItemId, status: ChecklistStatus) = SetupChecklistItem(
        id = id,
        title = id.name,
        subtitle = "status=$status",
        status = status,
        actionLabel = "Ação"
    )
}
