/*
 * Copyright (C) 2026 Mina Fayez
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */
package dev.mina.claudesessions.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionStateMachineTest {

    private fun event(
        type: ClaudeHookEventType,
        gen: Int = 1,
        notificationType: String? = null,
        detail: String? = null
    ) = ClaudeHookEvent(
        sessionId = "s-1",
        generation = gen,
        type = type,
        notificationType = notificationType,
        detail = detail
    )

    @Test
    fun startsInIdleToPreventBootFlicker() {
        val sm = SessionStateMachine()
        assertEquals(SessionStatus.IDLE, sm.status)
        assertNull(sm.statusDetail)
        assertNull(sm.exitCode)
        assertEquals(1, sm.generation)
    }

    @Test
    fun stopWhileUnviewedTransitionsToUnreadAndClearsOnFirstVisit() {
        val sm = SessionStateMachine()
        assertTrue(sm.onHookEvent(event(ClaudeHookEventType.USER_PROMPT_SUBMIT), isCurrentlyViewed = true))
        assertEquals(SessionStatus.RUNNING, sm.status)

        // User switches away, then Claude finishes
        assertTrue(sm.onHookEvent(event(ClaudeHookEventType.STOP), isCurrentlyViewed = false))
        assertEquals(SessionStatus.UNREAD_RESULT, sm.status)
        assertTrue(sm.status.needsAttention)

        // User navigates to the session for the first time -> becomes IDLE
        assertTrue(sm.markViewed())
        assertEquals(SessionStatus.IDLE, sm.status)
        assertNull(sm.statusDetail)

        // Subsequent markViewed is a no-op
        assertFalse(sm.markViewed())
    }

    @Test
    fun stopWhileActivelyViewedGoesDirectlyToIdle() {
        val sm = SessionStateMachine()
        sm.onHookEvent(event(ClaudeHookEventType.USER_PROMPT_SUBMIT), isCurrentlyViewed = true)
        assertEquals(SessionStatus.RUNNING, sm.status)

        assertTrue(sm.onHookEvent(event(ClaudeHookEventType.STOP), isCurrentlyViewed = true))
        assertEquals(SessionStatus.IDLE, sm.status)
        assertFalse(sm.status.needsAttention)
    }

    @Test
    fun permissionAndNotificationPromptsTriggerWaitingForAction() {
        val sm = SessionStateMachine()
        sm.onHookEvent(event(ClaudeHookEventType.USER_PROMPT_SUBMIT), isCurrentlyViewed = false)

        assertTrue(
            sm.onHookEvent(
                event(ClaudeHookEventType.PERMISSION_REQUEST, detail = "Bash"),
                isCurrentlyViewed = false
            )
        )
        assertEquals(SessionStatus.WAITING_FOR_ACTION, sm.status)
        assertTrue(sm.statusDetail!!.contains("Bash"))

        // Tool executes after user grants permission
        assertTrue(
            sm.onHookEvent(
                event(ClaudeHookEventType.PRE_TOOL_USE, detail = "Bash"),
                isCurrentlyViewed = true
            )
        )
        assertEquals(SessionStatus.RUNNING, sm.status)

        // Tool failure still keeps session RUNNING while Claude recovers
        assertTrue(
            sm.onHookEvent(
                event(ClaudeHookEventType.POST_TOOL_USE_FAILURE),
                isCurrentlyViewed = true
            )
        )
        assertEquals(SessionStatus.RUNNING, sm.status)

        // Elicitation notification triggers waiting
        assertTrue(
            sm.onHookEvent(
                event(ClaudeHookEventType.NOTIFICATION, notificationType = "elicitation_dialog", detail = "Choose option"),
                isCurrentlyViewed = false
            )
        )
        assertEquals(SessionStatus.WAITING_FOR_ACTION, sm.status)

        // idle_prompt notification finishes turn when unviewed -> UNREAD_RESULT
        assertTrue(
            sm.onHookEvent(
                event(ClaudeHookEventType.NOTIFICATION, notificationType = "idle_prompt"),
                isCurrentlyViewed = false
            )
        )
        assertEquals(SessionStatus.UNREAD_RESULT, sm.status)
    }

    @Test
    fun informationalNotificationDoesNotFalselyLockWaiting() {
        val sm = SessionStateMachine()
        assertFalse(
            sm.onHookEvent(
                event(ClaudeHookEventType.NOTIFICATION, notificationType = "auth_success", detail = "Logged in"),
                isCurrentlyViewed = true
            )
        )
        assertEquals(SessionStatus.IDLE, sm.status)
    }

    @Test
    fun userApprovalOrReplyImmediatelyClearsWaitingState() {
        val sm = SessionStateMachine()
        sm.onHookEvent(event(ClaudeHookEventType.PERMISSION_REQUEST, detail = "Edit"), isCurrentlyViewed = true)
        assertEquals(SessionStatus.WAITING_FOR_ACTION, sm.status)

        // Arrow keys in interactive prompt menu must NOT prematurely clear WAITING
        assertFalse(sm.onUserInput(byteArrayOf(0x1B, '['.code.toByte(), 'B'.code.toByte())))
        assertFalse(sm.onUserInput(byteArrayOf(0x1B, '['.code.toByte(), 'A'.code.toByte())))
        assertEquals(SessionStatus.WAITING_FOR_ACTION, sm.status)

        // Pressing Enter approves/submits -> immediately transitions to RUNNING
        assertTrue(sm.onUserInput("\r".toByteArray()))
        assertEquals(SessionStatus.RUNNING, sm.status)

        // Another permission prompt approved with 'y' -> RUNNING
        sm.onHookEvent(event(ClaudeHookEventType.PERMISSION_REQUEST, detail = "Bash"), isCurrentlyViewed = true)
        assertEquals(SessionStatus.WAITING_FOR_ACTION, sm.status)
        assertTrue(sm.onUserInput("y".toByteArray()))
        assertEquals(SessionStatus.RUNNING, sm.status)

        // Another permission prompt approved with '1' -> RUNNING
        sm.onHookEvent(event(ClaudeHookEventType.PERMISSION_REQUEST, detail = "Write"), isCurrentlyViewed = true)
        assertTrue(sm.onUserInput("1".toByteArray()))
        assertEquals(SessionStatus.RUNNING, sm.status)

        // Standalone Esc clears waiting -> RUNNING
        sm.onHookEvent(event(ClaudeHookEventType.PERMISSION_REQUEST, detail = "Bash"), isCurrentlyViewed = true)
        assertTrue(sm.onUserInput(byteArrayOf(0x1B)))
        assertEquals(SessionStatus.RUNNING, sm.status)
    }

    @Test
    fun ctrlCCancelsWaitingOrRunningToIdle() {
        val sm = SessionStateMachine()
        sm.onHookEvent(event(ClaudeHookEventType.PERMISSION_REQUEST, detail = "Bash"), isCurrentlyViewed = true)
        assertEquals(SessionStatus.WAITING_FOR_ACTION, sm.status)

        assertTrue(sm.onUserInput(byteArrayOf(0x03)))
        assertEquals(SessionStatus.IDLE, sm.status)

        sm.onHookEvent(event(ClaudeHookEventType.USER_PROMPT_SUBMIT), isCurrentlyViewed = true)
        assertEquals(SessionStatus.RUNNING, sm.status)
        assertTrue(sm.onUserInput(byteArrayOf(0x03)))
        assertEquals(SessionStatus.IDLE, sm.status)
    }

    @Test
    fun anyUserInputClearsUnreadResult() {
        val sm = SessionStateMachine()
        sm.onHookEvent(event(ClaudeHookEventType.USER_PROMPT_SUBMIT), isCurrentlyViewed = false)
        sm.onHookEvent(event(ClaudeHookEventType.STOP), isCurrentlyViewed = false)
        assertEquals(SessionStatus.UNREAD_RESULT, sm.status)

        assertTrue(sm.onUserInput("h".toByteArray()))
        assertEquals(SessionStatus.IDLE, sm.status)
    }

    @Test
    fun stateEnteredTimestampAdvancesOnlyOnStatusChange() {
        var now = 1000L
        val sm = SessionStateMachine(clock = { now })
        assertEquals(1000L, sm.stateEnteredEpochMs)

        now = 5000L
        sm.onHookEvent(event(ClaudeHookEventType.USER_PROMPT_SUBMIT), isCurrentlyViewed = true)
        assertEquals(5000L, sm.stateEnteredEpochMs)

        // Another RUNNING detail event keeps stateEnteredEpochMs at 5000L
        now = 9000L
        sm.onHookEvent(event(ClaudeHookEventType.PRE_TOOL_USE, detail = "Read"), isCurrentlyViewed = true)
        assertEquals(5000L, sm.stateEnteredEpochMs)
        assertEquals(9000L, sm.lastActivityEpochMs)

        // Transition to WAITING updates stateEnteredEpochMs
        now = 12000L
        sm.onHookEvent(event(ClaudeHookEventType.PERMISSION_REQUEST, detail = "Bash"), isCurrentlyViewed = true)
        assertEquals(12000L, sm.stateEnteredEpochMs)
    }

    @Test
    fun exitedIsStrictlyTerminalAndDelayedHooksCannotResurrectIt() {
        val sm = SessionStateMachine()
        sm.onHookEvent(event(ClaudeHookEventType.USER_PROMPT_SUBMIT), isCurrentlyViewed = false)

        assertTrue(sm.onProcessExited(code = 130, expectedGeneration = 1))
        assertEquals(SessionStatus.EXITED, sm.status)
        assertEquals(130, sm.exitCode)

        // Late hooks or input arriving after exit are ignored
        assertFalse(sm.onHookEvent(event(ClaudeHookEventType.STOP), isCurrentlyViewed = false))
        assertFalse(sm.onHookEvent(event(ClaudeHookEventType.PERMISSION_REQUEST), isCurrentlyViewed = false))
        assertFalse(sm.onUserInput("\r".toByteArray()))
        assertEquals(SessionStatus.EXITED, sm.status)
    }

    @Test
    fun restartAdvancesGenerationAndDiscardsStaleCallbacks() {
        val sm = SessionStateMachine()
        sm.onProcessExited(code = 0, expectedGeneration = 1)
        assertEquals(SessionStatus.EXITED, sm.status)

        val newGen = sm.resetForRestart()
        assertEquals(2, newGen)
        assertEquals(SessionStatus.IDLE, sm.status)
        assertNull(sm.exitCode)

        // Stale event from generation 1 is rejected
        assertFalse(sm.onHookEvent(event(ClaudeHookEventType.USER_PROMPT_SUBMIT, gen = 1), isCurrentlyViewed = true))
        assertEquals(SessionStatus.IDLE, sm.status)

        // Fresh event from generation 2 is accepted
        assertTrue(sm.onHookEvent(event(ClaudeHookEventType.USER_PROMPT_SUBMIT, gen = 2), isCurrentlyViewed = true))
        assertEquals(SessionStatus.RUNNING, sm.status)
    }

    @Test
    fun tracksBackgroundSubagentsAndShellProcessesWhileMainThreadIsIdle() {
        val sm = SessionStateMachine()
        assertFalse(sm.hasBackgroundWork)
        assertEquals(0, sm.backgroundWorkCount)

        // Subagent starts while main thread runs, then main thread finishes -> IDLE with 1 bg task
        assertTrue(sm.onHookEvent(event(ClaudeHookEventType.USER_PROMPT_SUBMIT), isCurrentlyViewed = true))
        assertTrue(sm.onHookEvent(event(ClaudeHookEventType.SUBAGENT_START, detail = "Explore"), isCurrentlyViewed = true))
        assertTrue(sm.onHookEvent(event(ClaudeHookEventType.STOP), isCurrentlyViewed = true))

        assertEquals(SessionStatus.IDLE, sm.status)
        assertTrue(sm.hasBackgroundWork)
        assertEquals(1, sm.backgroundWorkCount)

        // Background shell process also active -> 2 bg tasks total
        assertTrue(sm.updateBackgroundProcessCount(1))
        assertEquals(2, sm.backgroundWorkCount)
        assertEquals(2, sm.snapshot().backgroundWorkCount)
        assertTrue(sm.snapshot().hasBackgroundWork)

        // Subagent stops -> 1 bg task remaining
        assertTrue(sm.onHookEvent(event(ClaudeHookEventType.SUBAGENT_STOP), isCurrentlyViewed = true))
        assertEquals(1, sm.backgroundWorkCount)

        // Background shell exits -> 0 bg tasks
        assertTrue(sm.updateBackgroundProcessCount(0))
        assertFalse(sm.hasBackgroundWork)
        assertEquals(0, sm.backgroundWorkCount)

        // Process exit clears any remaining background work
        sm.updateBackgroundProcessCount(2)
        assertTrue(sm.hasBackgroundWork)
        sm.onProcessExited(0)
        assertFalse(sm.hasBackgroundWork)
        assertEquals(0, sm.snapshot().backgroundWorkCount)
    }

    @Test
    fun parsesBooleanRunInBackgroundFieldFromHookPayload() {
        assertEquals(true, HookPayloadParser.extractBooleanField("""{"tool_name":"Bash","tool_input":{"run_in_background":true}}""", "run_in_background"))
        assertEquals(false, HookPayloadParser.extractBooleanField("""{"tool_input":{"run_in_background": false}}""", "run_in_background"))
        assertNull(HookPayloadParser.extractBooleanField("""{"tool_name":"Bash"}""", "run_in_background"))
    }

    @Test
    fun tracksMonitorsCronsAndDeduplicatesMonitorChildShell() {
        val sm = SessionStateMachine()

        // Monitor starts and spawns 1 child shell PID -> must display "1 monitor", not "2 bg"
        sm.onHookEvent(event(ClaudeHookEventType.USER_PROMPT_SUBMIT), isCurrentlyViewed = true)
        sm.onHookEvent(event(ClaudeHookEventType.POST_TOOL_USE, detail = "Monitor"), isCurrentlyViewed = true)
        sm.updateBackgroundProcessCount(1)
        sm.onHookEvent(event(ClaudeHookEventType.STOP), isCurrentlyViewed = true)

        val snapMonitor = sm.snapshot()
        assertEquals(SessionStatus.IDLE, snapMonitor.status)
        assertEquals(1, snapMonitor.backgroundMonitors)
        assertEquals(0, snapMonitor.backgroundShells)
        assertEquals(1, snapMonitor.backgroundWorkCount)
        assertEquals("1 monitor", snapMonitor.backgroundCompactLabel)

        // Adding a CronCreate -> mixed categories show "2 bg" with detailed tooltip
        sm.onHookEvent(event(ClaudeHookEventType.POST_TOOL_USE, detail = "CronCreate"), isCurrentlyViewed = true)
        sm.onHookEvent(event(ClaudeHookEventType.STOP), isCurrentlyViewed = true)
        val snapMixed = sm.snapshot()
        assertEquals(2, snapMixed.backgroundWorkCount)
        assertEquals("2 bg", snapMixed.backgroundCompactLabel)
        assertEquals("1 monitor, 1 cron running in background", snapMixed.backgroundTooltipDetail)

        // Monitor's child process exits (1 -> 0) -> clears monitor, leaves "1 cron"
        assertTrue(sm.updateBackgroundProcessCount(0))
        assertEquals("1 cron", sm.snapshot().backgroundCompactLabel)

        // CronDelete clears remaining cron -> back to plain Idle
        sm.onHookEvent(event(ClaudeHookEventType.POST_TOOL_USE, detail = "CronDelete"), isCurrentlyViewed = true)
        sm.onHookEvent(event(ClaudeHookEventType.STOP), isCurrentlyViewed = true)
        assertFalse(sm.hasBackgroundWork)
        assertNull(sm.snapshot().backgroundCompactLabel)
    }

    @Test
    fun mergesTerminalFooterAndSessionStatusFileAndSelfClears() {
        val sm = SessionStateMachine()

        // 1. Native ~/.claude/sessions/{pid}.json reports status="shell" -> shows "1 shell"
        assertTrue(sm.updateObservedBackgroundState(footer = null, sessionFileStatus = "shell"))
        assertEquals(SessionStatus.IDLE, sm.status)
        assertEquals("1 shell", sm.snapshot().backgroundCompactLabel)

        // 2. Terminal footer reports "1 monitor" while status file is "idle" -> shows "1 monitor"
        assertTrue(
            sm.updateObservedBackgroundState(
                footer = dev.mina.claudesessions.terminal.ClaudeTerminalFooterParser.FooterBackgroundState(monitors = 1),
                sessionFileStatus = "idle"
            )
        )
        assertEquals("1 monitor", sm.snapshot().backgroundCompactLabel)

        // 3. Footer reports generic "2 background tasks" -> shows "2 bg"
        assertTrue(
            sm.updateObservedBackgroundState(
                footer = dev.mina.claudesessions.terminal.ClaudeTerminalFooterParser.FooterBackgroundState(genericTasks = 2),
                sessionFileStatus = "idle"
            )
        )
        assertEquals("2 bg", sm.snapshot().backgroundCompactLabel)

        // 4. Footer clears to EMPTY and status file is idle -> self-clears back to plain Idle
        assertTrue(
            sm.updateObservedBackgroundState(
                footer = dev.mina.claudesessions.terminal.ClaudeTerminalFooterParser.FooterBackgroundState.EMPTY,
                sessionFileStatus = "idle"
            )
        )
        assertFalse(sm.hasBackgroundWork)
        assertNull(sm.snapshot().backgroundCompactLabel)
    }
}
