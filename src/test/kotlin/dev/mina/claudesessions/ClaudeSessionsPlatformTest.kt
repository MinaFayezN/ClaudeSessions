/*
 * Copyright (C) 2026 Mina Fayez
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */
package dev.mina.claudesessions

import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.wm.ToolWindow
import com.intellij.terminal.JBTerminalWidget
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import dev.mina.claudesessions.hooks.HookCallbackServer
import dev.mina.claudesessions.model.ClaudeHookEvent
import dev.mina.claudesessions.model.ClaudeHookEventType
import dev.mina.claudesessions.model.SessionStatus
import dev.mina.claudesessions.session.ClaudeSession
import dev.mina.claudesessions.session.ClaudeSessionManager
import dev.mina.claudesessions.settings.ClaudeSessionsSettings
import dev.mina.claudesessions.settings.HeaderDensity
import dev.mina.claudesessions.settings.PinMode
import dev.mina.claudesessions.settings.TerminalCursorOption
import dev.mina.claudesessions.terminal.ClaudeTerminalSettingsProvider
import dev.mina.claudesessions.ui.ClaudeDashboardPanel
import dev.mina.claudesessions.ui.ClaudeSessionsPanel
import dev.mina.claudesessions.ui.SessionHeaderBar
import dev.mina.claudesessions.ui.SessionStatusStyle
import dev.mina.claudesessions.usage.ClaudeUsageScanner
import io.mockk.every
import io.mockk.mockk
import java.awt.Container
import java.net.HttpURLConnection
import java.net.URI
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.time.YearMonth
import javax.swing.JLabel
import javax.swing.JList
import javax.swing.JPanel
import javax.swing.SwingUtilities

class ClaudeSessionsPlatformTest : BasePlatformTestCase() {

    override fun tearDown() {
        try {
            val manager = ClaudeSessionManager.getInstance(project)
            manager.sessions.map { it.id }.forEach { manager.closeSession(it) }
            ClaudeSessionsSettings.getInstance(project).loadState(ClaudeSessionsSettings.State())
        } finally {
            super.tearDown()
        }
    }

    fun testServicesAndActionsAreRegistered() {
        val manager = ClaudeSessionManager.getInstance(project)
        assertNotNull("ClaudeSessionManager service should be available", manager)
        assertEquals(0, manager.sessions.size)
        assertEquals(0, manager.attentionSummary().totalAttentionCount)

        val settings = ClaudeSessionsSettings.getInstance(project)
        assertNotNull("ClaudeSessionsSettings service should be available", settings)
        settings.extraArguments = "--model sonnet"
        settings.headerDensity = HeaderDensity.SPACIOUS
        settings.cursorShape = TerminalCursorOption.VERTICAL_BAR
        settings.fontSizeOverride = 15
        assertEquals("--model sonnet", ClaudeSessionsSettings.getInstance(project).extraArguments)
        assertEquals(HeaderDensity.SPACIOUS, ClaudeSessionsSettings.getInstance(project).headerDensity)
        assertEquals(TerminalCursorOption.VERTICAL_BAR, ClaudeSessionsSettings.getInstance(project).cursorShape)
        assertEquals(15, ClaudeSessionsSettings.getInstance(project).fontSizeOverride)

        val actionManager = ActionManager.getInstance()
        assertNotNull(
            "NewClaudeSessionAction must be registered",
            actionManager.getAction("dev.mina.claudesessions.actions.NewClaudeSessionAction")
        )
        assertNotNull(
            "ResumeClaudeSessionAction must be registered",
            actionManager.getAction("dev.mina.claudesessions.actions.ResumeClaudeSessionAction")
        )
        assertNotNull(
            "SearchClaudeSessionsAction must be registered",
            actionManager.getAction("dev.mina.claudesessions.actions.SearchClaudeSessionsAction")
        )
        assertNotNull(
            "RecentClaudeSessionsAction must be registered",
            actionManager.getAction("dev.mina.claudesessions.actions.RecentClaudeSessionsAction")
        )
        assertNotNull(
            "JumpToAttentionSessionAction must be registered",
            actionManager.getAction("dev.mina.claudesessions.actions.JumpToAttentionSessionAction")
        )
    }

    fun testSwitchingBetweenSessionsWorksEvenWhenOneIsWaitingAndAfterApproval() {
        val manager = ClaudeSessionManager.getInstance(project)
        val panel = ClaudeSessionsPanel(project, toolWindow = null)
        try {
            val comp1 = JPanel().apply { add(JLabel("Terminal 1")) }
            val comp2 = JPanel().apply { add(JLabel("Terminal 2")) }
            val comp3 = JPanel().apply { add(JLabel("Terminal 3")) }

            val s1 = ClaudeSession(project, "Session 1", id = "s1", testComponentOverride = comp1)
            val s2 = ClaudeSession(project, "Session 2", id = "s2", testComponentOverride = comp2)
            val s3 = ClaudeSession(project, "Session 3", id = "s3", testComponentOverride = comp3)

            manager.registerTestSession(s1, select = true)
            manager.registerTestSession(s2, select = false)
            manager.registerTestSession(s3, select = false)

            // Session 1 enters WAITING_FOR_ACTION
            manager.dispatchHookEventForTesting(
                ClaudeHookEvent("s1", 1, ClaudeHookEventType.PERMISSION_REQUEST, detail = "Bash")
            )
            assertEquals(SessionStatus.WAITING_FOR_ACTION, s1.status)
            assertEquals(s1.cardKey, panel.visibleCardKeyForTesting())
            assertSame(comp1, panel.visibleComponentForTesting())
            assertTrue(comp1.isVisible)
            assertFalse(comp2.isVisible)
            assertFalse(comp3.isVisible)

            // Switching to Session 2 MUST switch visible content even while Session 1 is WAITING
            manager.selectSession("s2")
            assertEquals("s2", manager.activeSessionId)
            assertEquals(s2.cardKey, panel.visibleCardKeyForTesting())
            assertSame(comp2, panel.visibleComponentForTesting())
            assertFalse(comp1.isVisible)
            assertTrue(comp2.isVisible)
            assertFalse(comp3.isVisible)

            // Switching to Session 3 works cleanly as well
            manager.selectSession("s3")
            assertEquals(s3.cardKey, panel.visibleCardKeyForTesting())
            assertSame(comp3, panel.visibleComponentForTesting())
            assertFalse(comp1.isVisible)
            assertFalse(comp2.isVisible)
            assertTrue(comp3.isVisible)

            // Switch back to Session 1 and approve via terminal input -> status clears to RUNNING
            manager.selectSession("s1")
            assertEquals(s1.cardKey, panel.visibleCardKeyForTesting())
            assertTrue(s1.stateMachine.onUserInput("y".toByteArray()))
            assertEquals(SessionStatus.RUNNING, s1.status)
            panel.refreshUi()

            // Switch to Session 2 again after approving -> content switches cleanly
            manager.selectSession("s2")
            assertEquals(s2.cardKey, panel.visibleCardKeyForTesting())
            assertSame(comp2, panel.visibleComponentForTesting())
            assertTrue(comp2.isVisible)
            assertFalse(comp1.isVisible)
        } finally {
            Disposer.dispose(panel)
        }
    }

    fun testUnreadResultClearsOnFirstNavigationAndAttentionPrioritization() {
        val manager = ClaudeSessionManager.getInstance(project)
        val panel = ClaudeSessionsPanel(project, toolWindow = null)
        try {
            val s1 = ClaudeSession(project, "Session 1", id = "a1", testComponentOverride = JPanel())
            val s2 = ClaudeSession(project, "Session 2", id = "a2", testComponentOverride = JPanel())
            val s3 = ClaudeSession(project, "Session 3", id = "a3", testComponentOverride = JPanel())

            manager.registerTestSession(s1, select = false)
            manager.registerTestSession(s2, select = false)
            manager.registerTestSession(s3, select = true)

            // s1 is WAITING, s2 finishes in background -> UNREAD_RESULT
            manager.dispatchHookEventForTesting(
                ClaudeHookEvent("a1", 1, ClaudeHookEventType.PERMISSION_REQUEST, detail = "Edit")
            )
            manager.dispatchHookEventForTesting(
                ClaudeHookEvent("a2", 1, ClaudeHookEventType.USER_PROMPT_SUBMIT)
            )
            manager.dispatchHookEventForTesting(
                ClaudeHookEvent("a2", 1, ClaudeHookEventType.STOP)
            )

            assertEquals(SessionStatus.WAITING_FOR_ACTION, s1.status)
            assertEquals(SessionStatus.UNREAD_RESULT, s2.status)
            assertEquals(SessionStatus.IDLE, s3.status)

            val summary = manager.attentionSummary()
            assertEquals(1, summary.waitingCount)
            assertEquals(1, summary.unreadCount)
            assertEquals(2, summary.totalAttentionCount)
            assertEquals(SessionStatus.WAITING_FOR_ACTION, summary.highestPriorityStatus)

            // Attention jump prioritizes WAITING over UNREAD
            assertEquals("a1", manager.nextAttentionSession()?.id)
            assertEquals("a2", manager.nextSessionWithStatus(SessionStatus.UNREAD_RESULT)?.id)

            // Navigating to s2 clears UNREAD_RESULT -> IDLE immediately
            manager.selectSession("a2")
            assertEquals(SessionStatus.IDLE, s2.status)
            assertEquals(0, manager.attentionSummary().unreadCount)
            assertEquals(s2.cardKey, panel.visibleCardKeyForTesting())
        } finally {
            Disposer.dispose(panel)
        }
    }

    fun testClosingSessionsUnmountsCardsAndFallsBackToEmptyState() {
        val manager = ClaudeSessionManager.getInstance(project)
        val panel = ClaudeSessionsPanel(project, toolWindow = null)
        try {
            val s1 = ClaudeSession(project, "Session 1", id = "c1", testComponentOverride = JPanel())
            val s2 = ClaudeSession(project, "Session 2", id = "c2", testComponentOverride = JPanel())

            manager.registerTestSession(s1, select = true)
            manager.registerTestSession(s2, select = false)
            assertTrue(panel.mountedCardKeysForTesting().contains(s1.cardKey))
            assertTrue(panel.mountedCardKeysForTesting().contains(s2.cardKey))

            manager.closeSession("c1")
            assertFalse(panel.mountedCardKeysForTesting().contains(s1.cardKey))
            assertEquals(s2.cardKey, panel.visibleCardKeyForTesting())

            manager.closeSession("c2")
            assertEquals(ClaudeSessionsPanel.EMPTY_CARD_KEY, panel.visibleCardKeyForTesting())
        } finally {
            Disposer.dispose(panel)
        }
    }

    fun testSwitchingBetweenRealJBTerminalWidgetsWorksEvenIfToolWindowIconFails() {
        val manager = ClaudeSessionManager.getInstance(project)
        val settings = ClaudeSessionsSettings.getInstance(project)
        val failingToolWindow = mockk<ToolWindow>(relaxed = true)
        every { failingToolWindow.isDisposed } returns false
        every { failingToolWindow.setIcon(any()) } throws IllegalStateException("Simulated UI icon failure")

        val panel = ClaudeSessionsPanel(project, toolWindow = failingToolWindow)
        panel.setSize(900, 500)
        panel.doLayout()

        val w1 = JBTerminalWidget(project, ClaudeTerminalSettingsProvider(settings), panel)
        val w2 = JBTerminalWidget(project, ClaudeTerminalSettingsProvider(settings), panel)
        try {
            val s1 = ClaudeSession(project, "Session 1", id = "real1", testComponentOverride = w1.component)
            val s2 = ClaudeSession(project, "Session 2", id = "real2", testComponentOverride = w2.component)

            manager.registerTestSession(s1, select = true)
            manager.registerTestSession(s2, select = false)

            // Trigger WAITING on s1 and RUNNING on s2 (both trigger tool window icon updates)
            manager.dispatchHookEventForTesting(
                ClaudeHookEvent("real1", 1, ClaudeHookEventType.PERMISSION_REQUEST, detail = "Bash")
            )
            manager.dispatchHookEventForTesting(
                ClaudeHookEvent("real2", 1, ClaudeHookEventType.USER_PROMPT_SUBMIT)
            )

            assertEquals(s1.cardKey, panel.visibleCardKeyForTesting())
            assertTrue(w1.isVisible)
            assertFalse(w2.isVisible)

            // Switch to s2 -> real JBTerminalWidget w2 becomes visible and w1 is hidden
            manager.selectSession("real2")
            assertEquals(s2.cardKey, panel.visibleCardKeyForTesting())
            assertSame(w2.component, panel.visibleComponentForTesting())
            assertFalse(w1.isVisible)
            assertTrue(w2.isVisible)

            // Switch back to s1 -> w1 becomes visible and w2 is hidden
            manager.selectSession("real1")
            assertEquals(s1.cardKey, panel.visibleCardKeyForTesting())
            assertSame(w1.component, panel.visibleComponentForTesting())
            assertTrue(w1.isVisible)
            assertFalse(w2.isVisible)
        } finally {
            Disposer.dispose(panel)
        }
    }

    fun testDashboardTogglePersistsAndUpdatesVisibility() {
        val settings = ClaudeSessionsSettings.getInstance(project)
        settings.showDashboard = false
        val panel = ClaudeSessionsPanel(project, toolWindow = null)
        try {
            assertFalse(panel.isDashboardVisibleForTesting())
            panel.toggleDashboard()
            assertTrue(panel.isDashboardVisibleForTesting())
            assertTrue(settings.showDashboard)

            panel.setDashboardVisible(false)
            assertFalse(panel.isDashboardVisibleForTesting())
            assertFalse(settings.showDashboard)
        } finally {
            Disposer.dispose(panel)
        }
    }

    fun testEndToEndLoopbackHookServerDrivesSessionManagerAndPanel() {
        val manager = ClaudeSessionManager.getInstance(project)
        val panel = ClaudeSessionsPanel(project, toolWindow = null)
        val dispatched = java.util.concurrent.CountDownLatch(3)
        val server = HookCallbackServer { event ->
            SwingUtilities.invokeLater {
                manager.dispatchHookEventForTesting(event)
                dispatched.countDown()
            }
        }
        try {
            val s1 = ClaudeSession(project, "API Work", id = "e2e-1", testComponentOverride = JPanel())
            val s2 = ClaudeSession(project, "Docs Work", id = "e2e-2", testComponentOverride = JPanel())
            manager.registerTestSession(s1, select = true)
            manager.registerTestSession(s2, select = false)

            val tokenRegex = Regex(""""Authorization":\s*"Bearer ([0-9a-f]+)"""")
            val token1 = tokenRegex.find(Files.readString(server.createHookSettingsFile("e2e-1", generation = 1)))!!.groupValues[1]
            val token2 = tokenRegex.find(Files.readString(server.createHookSettingsFile("e2e-2", generation = 1)))!!.groupValues[1]

            fun postHook(sessionId: String, token: String, eventParam: String, body: String): Int {
                val url = URI("http://127.0.0.1:${server.port}${HookCallbackServer.HOOK_PATH}?session=$sessionId&gen=1&event=$eventParam").toURL()
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    doOutput = true
                    setRequestProperty("Authorization", "Bearer $token")
                    setRequestProperty("Content-Type", "application/json")
                }
                conn.outputStream.use { it.write(body.toByteArray(StandardCharsets.UTF_8)) }
                val code = conn.responseCode
                conn.disconnect()
                return code
            }

            // 1. Background session receives UserPromptSubmit then Stop -> UNREAD_RESULT
            assertEquals(200, postHook("e2e-2", token2, "UserPromptSubmit", """{"hook_event_name":"UserPromptSubmit"}"""))
            assertEquals(200, postHook("e2e-2", token2, "Stop", """{"hook_event_name":"Stop"}"""))
            // 2. Active session requests permission -> WAITING_FOR_ACTION
            assertEquals(200, postHook("e2e-1", token1, "PermissionRequest", """{"hook_event_name":"PermissionRequest","tool_name":"Bash"}"""))

            // Pump EDT until all 3 async hook dispatches have been applied
            val deadline = System.currentTimeMillis() + 5_000L
            while (dispatched.count > 0 && System.currentTimeMillis() < deadline) {
                com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents()
                if (dispatched.count > 0) Thread.sleep(10)
            }
            assertEquals(0L, dispatched.count)
            assertEquals(SessionStatus.WAITING_FOR_ACTION, s1.status)
            assertEquals(SessionStatus.UNREAD_RESULT, s2.status)
            assertEquals(2, manager.attentionSummary().totalAttentionCount)

            // 3. Approve s1 via terminal input -> RUNNING, then switch to s2 -> s2 clears to IDLE
            assertTrue(s1.stateMachine.onUserInput("y".toByteArray()))
            assertEquals(SessionStatus.RUNNING, s1.status)

            manager.selectSession("e2e-2")
            assertEquals(SessionStatus.IDLE, s2.status)
            assertEquals(s2.cardKey, panel.visibleCardKeyForTesting())
        } finally {
            server.dispose()
            Disposer.dispose(panel)
        }
    }

    fun testBulkCloseAndPinLifecycle() {
        val manager = ClaudeSessionManager.getInstance(project)
        val settings = ClaudeSessionsSettings.getInstance(project)

        val sIdle = ClaudeSession(project, "Idle", id = "bulk-idle", testComponentOverride = JPanel())
        val sRun = ClaudeSession(project, "Running", id = "bulk-run", testComponentOverride = JPanel())
        val sExit = ClaudeSession(project, "Exited", id = "bulk-exit", testComponentOverride = JPanel())

        manager.registerTestSession(sIdle, select = true)
        manager.registerTestSession(sRun, select = false)
        manager.registerTestSession(sExit, select = false)

        manager.dispatchHookEventForTesting(
            ClaudeHookEvent("bulk-run", 1, ClaudeHookEventType.USER_PROMPT_SUBMIT)
        )
        sExit.stateMachine.onProcessExited(0)

        // Pin running session once, then permanently, then unpin
        manager.pinSession("bulk-run", PinMode.ONCE)
        assertEquals(PinMode.ONCE, settings.pinModeFor(sRun.claudeConversationId))
        manager.pinSession("bulk-run", PinMode.PERMANENT)
        assertEquals(PinMode.PERMANENT, settings.pinModeFor(sRun.claudeConversationId))
        manager.unpinSession("bulk-run")
        assertNull(settings.pinModeFor(sRun.claudeConversationId))

        // Bulk close exited leaves idle + running
        manager.closeExitedSessions()
        assertEquals(listOf("bulk-idle", "bulk-run"), manager.sessions.map { it.id })

        // Bulk close idle leaves only running
        manager.closeIdleSessions()
        assertEquals(listOf("bulk-run"), manager.sessions.map { it.id })
        assertEquals("bulk-run", manager.activeSessionId)
    }

    fun testDashboardPanelRendersUsageSnapshotWithoutError() {
        val dashboard = ClaudeDashboardPanel(
            onJumpToSession = {},
            onHideDashboard = {}
        )
        try {
            val s1 = ClaudeSession(project, "Active", id = "dash-1", testComponentOverride = JPanel())
            dashboard.updateState(
                sessions = listOf(s1),
                summary = ClaudeSessionManager.AttentionSummary(
                    waitingCount = 0,
                    unreadCount = 0,
                    runningCount = 1,
                    exitedCount = 0,
                    highestPriorityStatus = SessionStatus.RUNNING
                ),
                nextAttention = null
            )
            dashboard.applyUsageSnapshot(
                ClaudeUsageScanner.UsageSnapshot(
                    todayCostUsd = 1.42,
                    todayTokens = 125_000L,
                    todaySessions = 2,
                    monthCostUsd = 18.75,
                    monthTokens = 1_850_000L,
                    monthSessions = 14,
                    yearMonth = YearMonth.of(2026, 12),
                    scannedAtEpochMs = 1_797_336_000_000L,
                    dataAvailable = true
                )
            )
            assertTrue(dashboard.componentCount > 0)
        } finally {
            Disposer.dispose(dashboard)
        }
    }

    fun testDropdownRendererReflectsAllStatusesAndPinModesAndThemeSync() {
        val manager = ClaudeSessionManager.getInstance(project)
        val panel = ClaudeSessionsPanel(project, toolWindow = null)
        try {
            val sWaiting = ClaudeSession(project, "Auth Fix", id = "dd-1", testComponentOverride = JPanel())
            val sUnread = ClaudeSession(project, "Docs Update", id = "dd-2", testComponentOverride = JPanel())
            val sIdle = ClaudeSession(project, "Scratch", id = "dd-3", testComponentOverride = JPanel())

            manager.registerTestSession(sWaiting, select = true)
            manager.registerTestSession(sUnread, select = false)
            manager.registerTestSession(sIdle, select = false)

            manager.dispatchHookEventForTesting(
                ClaudeHookEvent("dd-1", 1, ClaudeHookEventType.PERMISSION_REQUEST, detail = "Bash")
            )
            manager.dispatchHookEventForTesting(
                ClaudeHookEvent("dd-2", 1, ClaudeHookEventType.USER_PROMPT_SUBMIT)
            )
            manager.dispatchHookEventForTesting(
                ClaudeHookEvent("dd-2", 1, ClaudeHookEventType.STOP)
            )

            // Pin Once on sWaiting, Pin Forever on sUnread, none on sIdle
            manager.pinSession("dd-1", PinMode.ONCE)
            manager.pinSession("dd-2", PinMode.PERMANENT)

            val list = JList(arrayOf(sWaiting, sUnread, sIdle))
            val renderer = SessionHeaderBar.SessionDropdownCellRenderer(
                activeSessionId = "dd-1",
                pinModeProvider = { session -> manager.pinModeFor(session) },
                showElapsed = true,
                nowEpochMs = System.currentTimeMillis()
            )

            fun collectLabels(comp: java.awt.Component): List<String> {
                val out = mutableListOf<String>()
                if (comp is JLabel && !comp.text.isNullOrBlank()) out.add(comp.text)
                if (comp is Container) {
                    for (child in comp.components) out.addAll(collectLabels(child))
                }
                return out
            }

            val waitingTexts = collectLabels(renderer.getListCellRendererComponent(list, sWaiting, 0, false, false))
            assertTrue(waitingTexts.any { it.contains("Auth Fix") })
            assertTrue(waitingTexts.any { it == "Active" })
            assertTrue(waitingTexts.any { it.contains("Waiting") && it.contains("Bash") })
            assertTrue(waitingTexts.any { it == SessionStatusStyle.pinShortLabel(PinMode.ONCE) })

            val unreadTexts = collectLabels(renderer.getListCellRendererComponent(list, sUnread, 1, false, false))
            assertTrue(unreadTexts.any { it.contains("Docs Update") })
            assertTrue(unreadTexts.any { it.contains("Result ready") })
            assertTrue(unreadTexts.any { it == SessionStatusStyle.pinShortLabel(PinMode.PERMANENT) })

            val idleTexts = collectLabels(renderer.getListCellRendererComponent(list, sIdle, 2, true, true))
            assertTrue(idleTexts.any { it.contains("Scratch") })
            assertTrue(idleTexts.any { it.contains("Idle") })
            assertFalse(idleTexts.any { it == "1×" || it == "∞" })

            // Live theme sync must run cleanly across header, dashboard, cards, and panel
            panel.syncTheme()
        } finally {
            Disposer.dispose(panel)
        }
    }

    fun testStitchContextMenuTogglesPinCheckmarksLiveInPlace() {
        val manager = ClaudeSessionManager.getInstance(project)
        val s1 = ClaudeSession(project, "OAuth Refresh", id = "ctx-1", testComponentOverride = JPanel())
        manager.registerTestSession(s1, select = true)

        var closedCount = 0
        val headerBar = SessionHeaderBar(
            project = project,
            onSelectSession = {},
            onNewSession = {},
            onRecentSessions = {},
            onSearchSessions = {},
            onResumeSession = {},
            onToggleDashboard = {},
            onPinSession = { id, mode -> manager.pinSession(id, mode) },
            onUnpinSession = { id -> manager.unpinSession(id) },
            onCloseSession = {},
            onCloseExitedSessions = {},
            onCloseIdleSessions = {},
            onRestartSession = {},
            onRenameSession = { _, _ -> },
            onJumpToStatus = {}
        )
        try {
            val menu = headerBar.buildSessionContextMenuPanel(
                session = s1,
                pinModeProvider = { manager.pinModeFor(s1) },
                onClosePopup = { closedCount++ }
            )

            fun findRowLabel(comp: java.awt.Component, text: String): JLabel? {
                if (comp is JLabel && comp.text == text) return comp
                if (comp is Container) {
                    for (child in comp.components) {
                        findRowLabel(child, text)?.let { return it }
                    }
                }
                return null
            }

            fun clickLabel(label: JLabel) {
                val event = java.awt.event.MouseEvent(
                    label,
                    java.awt.event.MouseEvent.MOUSE_PRESSED,
                    System.currentTimeMillis(),
                    java.awt.event.InputEvent.BUTTON1_DOWN_MASK,
                    2,
                    2,
                    1,
                    false,
                    java.awt.event.MouseEvent.BUTTON1
                )
                label.mouseListeners.forEach { it.mousePressed(event) }
            }

            val pinOnceLabel = findRowLabel(menu, "Pin for Next Launch (Once)")!!
            val pinPermLabel = findRowLabel(menu, "Pin Permanently")!!
            val unpinLabel = findRowLabel(menu, "Unpin Session")!!

            // 1. Click "Pin for Next Launch (Once)" -> pins ONCE and keeps popup open
            clickLabel(pinOnceLabel)
            assertEquals(PinMode.ONCE, manager.pinModeFor(s1))
            assertEquals(0, closedCount)
            assertTrue(pinOnceLabel.font.isBold)
            assertFalse(pinPermLabel.font.isBold)

            // 2. Click "Pin Permanently" -> switches live to PERMANENT and unchecks ONCE
            clickLabel(pinPermLabel)
            assertEquals(PinMode.PERMANENT, manager.pinModeFor(s1))
            assertEquals(0, closedCount)
            assertFalse(pinOnceLabel.font.isBold)
            assertTrue(pinPermLabel.font.isBold)

            // 3. Click "Unpin Session" -> clears pin live in-place
            clickLabel(unpinLabel)
            assertNull(manager.pinModeFor(s1))
            assertEquals(0, closedCount)
            assertFalse(pinOnceLabel.font.isBold)
            assertFalse(pinPermLabel.font.isBold)
        } finally {
            Disposer.dispose(headerBar)
        }
    }

    fun testSecurityNotificationEscapingAndInvalidResumeRejection() {
        val escaped = ClaudeSessionManager.formatNotificationContent(
            "<html><img src=\"http://evil.invalid\">",
            "<a href=\"http://phish.invalid\">Click</a>"
        )
        assertFalse(escaped.contains("<html"))
        assertFalse(escaped.contains("<img"))
        assertFalse(escaped.contains("<a "))
        assertTrue(escaped.contains("&lt;html&gt;"))
        assertTrue(escaped.contains("&lt;a href="))

        val manager = ClaudeSessionManager.getInstance(project)
        val result = manager.createSession(resumeTargetId = "123&calc.exe")
        assertTrue(result is ClaudeSessionManager.CreateSessionResult.StartFailed)
    }

    fun testHeaderBarDisablesHtmlOnUntrustedSessionTitleAndTooltip() {
        val manager = ClaudeSessionManager.getInstance(project)
        val evil = ClaudeSession(project, "<html><img src=\"http://evil.invalid\">", id = "evil-1", testComponentOverride = JPanel())
        manager.registerTestSession(evil, select = true)
        val headerBar = SessionHeaderBar(
            project = project,
            onSelectSession = {},
            onNewSession = {},
            onRecentSessions = {},
            onSearchSessions = {},
            onResumeSession = {},
            onToggleDashboard = {},
            onPinSession = { _, _ -> },
            onUnpinSession = {},
            onCloseSession = {},
            onCloseExitedSessions = {},
            onCloseIdleSessions = {},
            onRestartSession = {},
            onRenameSession = { _, _ -> },
            onJumpToStatus = {}
        )
        try {
            headerBar.updateSessions(listOf(evil), evil.id, manager.attentionSummary())
            val labels = collectAllLabels(headerBar)
            val titleLabel = labels.firstOrNull { it.text == "<html><img src=\"http://evil.invalid\">" }
            assertNotNull("Expected evil title label to render literal text", titleLabel)
            assertEquals(true, titleLabel!!.getClientProperty("html.disable"))
        } finally {
            Disposer.dispose(headerBar)
        }
    }

    private fun collectAllLabels(root: java.awt.Container): List<javax.swing.JLabel> {
        val out = mutableListOf<javax.swing.JLabel>()
        for (child in root.components) {
            if (child is javax.swing.JLabel) out.add(child)
            if (child is java.awt.Container) out.addAll(collectAllLabels(child))
        }
        return out
    }
}
