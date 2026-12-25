package com.onyxdrive.proxy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AaStarterMatcherTest {

    @Test
    fun matchesPortugueseHeadUnitServerLabels() {
        assertTrue(AaStarterMatcher.isStartCommand("Servidor da unidade principal"))
        assertTrue(AaStarterMatcher.isStartCommand("Iniciar servidor da unidade principal"))
        assertTrue(AaStarterMatcher.isStartCommand("  INICIAR SERVIDOR DA UNIDADE PRINCIPAL  "))
        assertEquals(
            AaStarterMatcher.NodeRole.START_SERVER,
            AaStarterMatcher.classify("Iniciar servidor da unidade principal", null)
        )

        assertTrue(AaStarterMatcher.isStopCommand("Parar servidor da unidade principal"))
        assertFalse(AaStarterMatcher.isStartCommand("Parar servidor da unidade principal"))
        assertEquals(
            AaStarterMatcher.NodeRole.STOP_SERVER,
            AaStarterMatcher.classify("Parar servidor da unidade principal", null)
        )
    }

    @Test
    fun matchesEnglishHeadUnitServerLabels() {
        assertTrue(AaStarterMatcher.isStartCommand("Head unit server"))
        assertTrue(AaStarterMatcher.isStartCommand("Start head unit server"))
        assertEquals(
            AaStarterMatcher.NodeRole.START_SERVER,
            AaStarterMatcher.classify("Start head unit server", null)
        )

        assertTrue(AaStarterMatcher.isStopCommand("Stop head unit server"))
        assertFalse(AaStarterMatcher.isStartCommand("Stop head unit server"))
        assertEquals(
            AaStarterMatcher.NodeRole.STOP_SERVER,
            AaStarterMatcher.classify("Stop head unit server", null)
        )
    }

    @Test
    fun matchesOverflowMenuOnSamsungOneUiInPortugueseAndEnglish() {
        assertTrue(AaStarterMatcher.isOverflowButton("Mais opções"))
        assertTrue(AaStarterMatcher.isOverflowButton("Mais opcoes"))
        assertTrue(AaStarterMatcher.isOverflowButton("More options"))
        assertTrue(AaStarterMatcher.isOverflowButton(null, "androidx.appcompat.widget.ActionMenuPresenter\$OverflowMenuButton"))
        assertFalse(AaStarterMatcher.isOverflowButton("Voltar", "android.widget.ImageButton"))
    }

    @Test
    fun attemptStateMachineCompletesStartFlow() {
        val attempt = AaStarterAttempt(deadlineMs = 10_000L, stopping = false)

        // Waiting for AA window
        assertEquals(
            AaStarterAttempt.Action.WAIT,
            attempt.next(nowMs = 1_000L, locked = false, aaWindow = false, serverOn = false)
        )
        // AA settings appeared with overflow button
        assertEquals(
            AaStarterAttempt.Action.OPEN_MENU,
            attempt.next(nowMs = 1_500L, locked = false, aaWindow = true, serverOn = false, overflowVisible = true)
        )
        assertTrue(attempt.observedAa)
        assertTrue(attempt.openedMenu)

        // Repeated event with overflow still visible must NOT re-click overflow
        assertEquals(
            AaStarterAttempt.Action.WAIT,
            attempt.next(nowMs = 1_700L, locked = false, aaWindow = true, serverOn = false, overflowVisible = true)
        )

        // Start item appeared in menu -> click once
        assertEquals(
            AaStarterAttempt.Action.START,
            attempt.next(nowMs = 2_000L, locked = false, aaWindow = true, serverOn = false, startVisible = true)
        )
        assertTrue(attempt.dispatchedToggle)

        // Wait for TCP port 5277 confirmation
        assertEquals(
            AaStarterAttempt.Action.WAIT,
            attempt.next(nowMs = 2_200L, locked = false, aaWindow = true, serverOn = false)
        )
        assertEquals(
            AaStarterAttempt.Action.ON,
            attempt.next(nowMs = 2_500L, locked = false, aaWindow = true, serverOn = true)
        )
    }

    @Test
    fun attemptStateMachineDetectsAlreadyRunningAndLockScreenAndDiagnostics() {
        // Already running when "Parar servidor..." is visible
        val alreadyOn = AaStarterAttempt(deadlineMs = 10_000L, stopping = false)
        assertEquals(
            AaStarterAttempt.Action.ON,
            alreadyOn.next(nowMs = 1_000L, locked = false, aaWindow = true, stopVisible = true)
        )

        // Locked phone aborts immediately
        val lockedAttempt = AaStarterAttempt(deadlineMs = 10_000L, stopping = false)
        assertEquals(
            AaStarterAttempt.Action.LOCKED,
            lockedAttempt.next(nowMs = 1_000L, locked = true, aaWindow = true)
        )

        // Timeout diagnostics by stage
        val noWindow = AaStarterAttempt(deadlineMs = 5_000L, stopping = false)
        assertEquals(AaStarterResult.NO_AA_WINDOW, noWindow.timeoutResult())

        val noMenu = AaStarterAttempt(deadlineMs = 5_000L, stopping = false)
        noMenu.next(nowMs = 1_000L, locked = false, aaWindow = true)
        assertEquals(AaStarterResult.MENU_UNAVAILABLE, noMenu.timeoutResult())

        val noStart = AaStarterAttempt(deadlineMs = 5_000L, stopping = false)
        noStart.next(nowMs = 1_000L, locked = false, aaWindow = true, overflowVisible = true)
        assertEquals(AaStarterResult.START_UNAVAILABLE, noStart.timeoutResult())

        val notConfirmed = AaStarterAttempt(deadlineMs = 5_000L, stopping = false)
        notConfirmed.next(nowMs = 1_000L, locked = false, aaWindow = true, startVisible = true)
        assertEquals(AaStarterResult.NOT_CONFIRMED, notConfirmed.timeoutResult())
    }
}
