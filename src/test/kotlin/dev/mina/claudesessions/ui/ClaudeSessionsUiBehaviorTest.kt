/*
 * Copyright (C) 2026 Mina Fayez
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */
package dev.mina.claudesessions.ui

import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import dev.mina.claudesessions.model.ClaudeHookEvent
import dev.mina.claudesessions.model.ClaudeHookEventType
import dev.mina.claudesessions.session.ClaudeSession
import dev.mina.claudesessions.session.ClaudeSessionManager
import dev.mina.claudesessions.settings.ClaudeSessionsSettings
import dev.mina.claudesessions.settings.HeaderDensity
import dev.mina.claudesessions.settings.PinMode
import dev.mina.claudesessions.terminal.ClaudeTerminalSettingsProvider
import dev.mina.claudesessions.usage.ClaudeUsageScanner
import java.awt.Component
import java.awt.Container
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import java.awt.event.MouseEvent
import java.awt.image.BufferedImage
import java.time.YearMonth
import javax.swing.JLabel
import javax.swing.JList
import javax.swing.JPanel

/**
 * UI geometry, layout, painting, and end-to-end behavioral regression tests.
 *
 * Specifically guards against collapsed popups, clipped cards, stale pin indicators,
 * broken theme sync, and painting exceptions across all Stitch-aligned components.
 */
class ClaudeSessionsUiBehaviorTest : BasePlatformTestCase() {

    override fun tearDown() {
        try {
            val manager = ClaudeSessionManager.getInstance(project)
            manager.sessions.map { it.id }.forEach { manager.closeSession(it) }
            ClaudeSessionsSettings.getInstance(project).loadState(ClaudeSessionsSettings.State())
        } finally {
            super.tearDown()
        }
    }

    fun testRightClickContextMenuHasFullNonCollapsedHeightAndAllRowsVisible() {
        val manager = ClaudeSessionManager.getInstance(project)
        val s1 = ClaudeSession(project, "Fix OAuth refresh", id = "geo-1", testComponentOverride = JPanel())
        val s2 = ClaudeSession(project, "Database Pool", id = "geo-2", testComponentOverride = JPanel())
        manager.registerTestSession(s1, select = true)
        manager.registerTestSession(s2, select = false)

        val headerBar = createTestHeaderBar(manager)
        try {
            headerBar.updateSessions(manager.sessions, manager.activeSessionId, manager.attentionSummary())
            val menu = headerBar.buildSessionContextMenuPanel(
                session = s1,
                pinModeProvider = { manager.pinModeFor(s1) },
                onClosePopup = {}
            )

            // Guard against the collapsed-popup regression (e.g. preferredSize frozen before adding children)
            val pref = menu.preferredSize
            assertTrue("Menu width should be >= 264px, was ${pref.width}", pref.width >= 264)
            assertTrue("Menu height must fit all rows (>= 280px), was ${pref.height}", pref.height >= 280)

            layoutRecursively(menu, pref.width, pref.height)

            val expectedLabels = listOf(
                "Rename Session...",
                "Restart Session",
                "AUTO-OPEN ON NEXT LAUNCH",
                "Pin for Next Launch (Once)",
                "Pin Permanently",
                "Unpin Session",
                "New Session",
                "Recent Sessions...",
                "Search Sessions...",
                "Resume by ID...",
                "Close Session"
            )
            for (text in expectedLabels) {
                val lbl = findLabel(menu, text)
                assertNotNull("Expected menu item '$text' to exist", lbl)
                assertTrue("Menu item '$text' must have non-zero height", lbl!!.height > 0)
                assertTrue("Menu item '$text' must have non-zero width", lbl.width > 0)
            }

            // Every direct child row must fit inside the menu height without clipping
            for (child in menu.components) {
                assertTrue(
                    "Menu child ${child.bounds} clipped outside menu height ${menu.height}",
                    child.y + child.height <= menu.height
                )
            }

            // Painting the full menu offscreen must succeed cleanly
            renderOffscreen(menu)
        } finally {
            Disposer.dispose(headerBar)
        }
    }

    fun testPinFlowSynchronizesContextMenuTabHeaderAndDropdownEndToEnd() {
        val manager = ClaudeSessionManager.getInstance(project)
        val s1 = ClaudeSession(project, "API Refactor", id = "pin-e2e-1", testComponentOverride = JPanel())
        manager.registerTestSession(s1, select = true)

        val headerBar = createTestHeaderBar(manager)
        try {
            fun syncHeader() {
                headerBar.updateSessions(manager.sessions, manager.activeSessionId, manager.attentionSummary())
                layoutRecursively(headerBar, 1100, headerBar.preferredSize.height)
            }

            syncHeader()
            var popupClosed = 0
            val menu = headerBar.buildSessionContextMenuPanel(
                session = s1,
                pinModeProvider = { manager.pinModeFor(s1) },
                onClosePopup = { popupClosed++ }
            )

            val pinOnce = findLabel(menu, "Pin for Next Launch (Once)")!!
            val pinPerm = findLabel(menu, "Pin Permanently")!!
            val unpin = findLabel(menu, "Unpin Session")!!

            // Step 1: Pin Once -> menu stays open, checkmark bolds, tab card shows 1× + Once, dropdown shows 1×
            clickComponent(pinOnce)
            syncHeader()
            assertEquals(0, popupClosed)
            assertEquals(PinMode.ONCE, manager.pinModeFor(s1))
            assertTrue(pinOnce.font.isBold)
            assertFalse(pinPerm.font.isBold)
            val headerLabelsOnce = collectLabelTexts(headerBar)
            assertTrue("Tab header should show 1× pill", headerLabelsOnce.contains("1×"))
            assertTrue("Tab header subtitle should include Once", headerLabelsOnce.any { it.contains("Once") })
            assertTrue("Dropdown should show 1× pill", dropdownTextsFor(manager, s1).contains("1×"))

            // Step 2: Pin Permanently -> switches live to ∞ + Pinned everywhere
            clickComponent(pinPerm)
            syncHeader()
            assertEquals(0, popupClosed)
            assertEquals(PinMode.PERMANENT, manager.pinModeFor(s1))
            assertFalse(pinOnce.font.isBold)
            assertTrue(pinPerm.font.isBold)
            val headerLabelsPerm = collectLabelTexts(headerBar)
            assertTrue("Tab header should show ∞ pill", headerLabelsPerm.contains("∞"))
            assertTrue("Tab header subtitle should include Pinned", headerLabelsPerm.any { it.contains("Pinned") })
            assertTrue("Dropdown should show ∞ pill", dropdownTextsFor(manager, s1).contains("∞"))

            // Step 3: Unpin -> clears everywhere
            clickComponent(unpin)
            syncHeader()
            assertEquals(0, popupClosed)
            assertNull(manager.pinModeFor(s1))
            assertFalse(pinOnce.font.isBold)
            assertFalse(pinPerm.font.isBold)
            val headerLabelsUnpinned = collectLabelTexts(headerBar)
            assertFalse(headerLabelsUnpinned.contains("1×"))
            assertFalse(headerLabelsUnpinned.contains("∞"))
            assertFalse(dropdownTextsFor(manager, s1).any { it == "1×" || it == "∞" })
        } finally {
            Disposer.dispose(headerBar)
        }
    }

    fun testHeaderBarRendersCleanlyAcrossAllDensitiesAndWidths() {
        val manager = ClaudeSessionManager.getInstance(project)
        val settings = ClaudeSessionsSettings.getInstance(project)

        val s1 = ClaudeSession(project, "Waiting Session", id = "d-1", testComponentOverride = JPanel())
        val s2 = ClaudeSession(project, "Running Session", id = "d-2", testComponentOverride = JPanel())
        val s3 = ClaudeSession(project, "Unread Session", id = "d-3", testComponentOverride = JPanel())
        val s4 = ClaudeSession(project, "Idle Session", id = "d-4", testComponentOverride = JPanel())
        val s5 = ClaudeSession(project, "Exited Session", id = "d-5", testComponentOverride = JPanel())
        listOf(s1, s2, s3, s4, s5).forEachIndexed { idx, s -> manager.registerTestSession(s, select = idx == 0) }

        manager.dispatchHookEventForTesting(ClaudeHookEvent("d-1", 1, ClaudeHookEventType.PERMISSION_REQUEST, detail = "Bash"))
        manager.dispatchHookEventForTesting(ClaudeHookEvent("d-2", 1, ClaudeHookEventType.USER_PROMPT_SUBMIT))
        manager.dispatchHookEventForTesting(ClaudeHookEvent("d-3", 1, ClaudeHookEventType.USER_PROMPT_SUBMIT))
        manager.dispatchHookEventForTesting(ClaudeHookEvent("d-3", 1, ClaudeHookEventType.STOP))
        s5.stateMachine.onProcessExited(1)
        manager.pinSession("d-1", PinMode.ONCE)
        manager.pinSession("d-2", PinMode.PERMANENT)

        val headerBar = createTestHeaderBar(manager)
        try {
            for (density in HeaderDensity.entries) {
                settings.headerDensity = density
                headerBar.updateSessions(manager.sessions, manager.activeSessionId, manager.attentionSummary())
                for (width in listOf(1280, 720)) {
                    layoutRecursively(headerBar, width, headerBar.preferredSize.height)
                    assertTrue(headerBar.height >= density.headerHeightPx)
                    renderOffscreen(headerBar)
                }
            }
            headerBar.syncTheme()
            renderOffscreen(headerBar)
        } finally {
            Disposer.dispose(headerBar)
        }
    }

    fun testDashboardRendersAndSyncsThemeWithoutClipping() {
        val manager = ClaudeSessionManager.getInstance(project)
        val s1 = ClaudeSession(project, "Main Task", id = "dash-ui-1", testComponentOverride = JPanel())
        manager.registerTestSession(s1, select = true)
        manager.dispatchHookEventForTesting(ClaudeHookEvent("dash-ui-1", 1, ClaudeHookEventType.PERMISSION_REQUEST, detail = "Edit"))

        val dashboard = ClaudeDashboardPanel(onJumpToSession = {}, onHideDashboard = {})
        try {
            dashboard.updateState(manager.sessions, manager.attentionSummary(), manager.nextAttentionSession())
            dashboard.applyUsageSnapshot(
                ClaudeUsageScanner.UsageSnapshot(
                    todayCostUsd = 3.42,
                    todayTokens = 1_100_000L,
                    todaySessions = 4,
                    monthCostUsd = 48.90,
                    monthTokens = 14_200_000L,
                    monthSessions = 32,
                    yearMonth = YearMonth.of(2026, 12),
                    scannedAtEpochMs = System.currentTimeMillis(),
                    dataAvailable = true
                )
            )
            val pref = dashboard.preferredSize
            assertTrue("Dashboard height should be >= 70px, was ${pref.height}", pref.height >= 70)
            layoutRecursively(dashboard, 1200, pref.height)
            renderOffscreen(dashboard)

            dashboard.syncTheme()
            renderOffscreen(dashboard)
        } finally {
            Disposer.dispose(dashboard)
        }
    }

    fun testBareEscapeForwardsToClaudeAndPreventsEditorFocusSteal() {
        val settings = ClaudeSessionsSettings.getInstance(project)
        val provider = ClaudeTerminalSettingsProvider(settings)
        assertTrue("Terminal must override IDE shortcuts so Esc reaches Claude Code", provider.overrideIdeShortcuts())

        val source = JPanel()
        var escapeSent = 0

        // 1. Bare Esc KEY_PRESSED -> sends 0x1B and consumes event so TerminalEscapeKeyListener skips it
        val bareEsc = KeyEvent(source, KeyEvent.KEY_PRESSED, System.currentTimeMillis(), 0, KeyEvent.VK_ESCAPE, KeyEvent.CHAR_UNDEFINED)
        assertTrue(ClaudeSession.forwardBareEscapeIfNeeded(bareEsc) { escapeSent++ })
        assertEquals(1, escapeSent)
        assertTrue(bareEsc.isConsumed)

        // 2. Already consumed Esc -> does not double-send
        assertFalse(ClaudeSession.forwardBareEscapeIfNeeded(bareEsc) { escapeSent++ })
        assertEquals(1, escapeSent)

        // 3. Shift+Esc -> left untouched so user can still jump back to editor
        val shiftEsc = KeyEvent(
            source,
            KeyEvent.KEY_PRESSED,
            System.currentTimeMillis(),
            InputEvent.SHIFT_DOWN_MASK,
            KeyEvent.VK_ESCAPE,
            KeyEvent.CHAR_UNDEFINED
        )
        assertFalse(ClaudeSession.forwardBareEscapeIfNeeded(shiftEsc) { escapeSent++ })
        assertEquals(1, escapeSent)
        assertFalse(shiftEsc.isConsumed)

        // 4. KEY_RELEASED Esc -> ignored (no double-send)
        val releasedEsc = KeyEvent(source, KeyEvent.KEY_RELEASED, System.currentTimeMillis(), 0, KeyEvent.VK_ESCAPE, KeyEvent.CHAR_UNDEFINED)
        assertFalse(ClaudeSession.forwardBareEscapeIfNeeded(releasedEsc) { escapeSent++ })
        assertEquals(1, escapeSent)
    }

    fun testIdleWithBackgroundWorkRendersBgPillSubtitleAndDropdownIndicator() {
        val manager = ClaudeSessionManager.getInstance(project)
        val s1 = ClaudeSession(project, "Build Watcher", id = "bg-ui-1", testComponentOverride = JPanel())
        manager.registerTestSession(s1, select = true)

        // Main thread is IDLE, while 1 subagent + 1 background shell command are active (2 bg total)
        manager.dispatchHookEventForTesting(
            ClaudeHookEvent("bg-ui-1", 1, ClaudeHookEventType.SUBAGENT_START, detail = "Explore")
        )
        assertTrue(s1.stateMachine.updateBackgroundProcessCount(1))

        val summary = manager.attentionSummary()
        assertEquals(1, summary.backgroundWorkSessionsCount)

        val headerBar = createTestHeaderBar(manager)
        try {
            headerBar.updateSessions(manager.sessions, manager.activeSessionId, summary)
            layoutRecursively(headerBar, 1100, headerBar.preferredSize.height)

            val headerTexts = collectLabelTexts(headerBar)
            assertTrue("Header card should display '2 bg' pill, got $headerTexts", headerTexts.contains("2 bg"))
            assertTrue("Header subtitle should display 'Idle · 2 bg', got $headerTexts", headerTexts.any { it.contains("Idle · 2 bg") })

            val dropdownTexts = dropdownTextsFor(manager, s1)
            assertTrue("Dropdown should display 'Idle · 2 bg', got $dropdownTexts", dropdownTexts.any { it.contains("Idle · 2 bg") })

            renderOffscreen(headerBar)

            // Also verify dedicated single-monitor label ("1 monitor") on tab card & dropdown
            val s2 = ClaudeSession(project, "CI Monitor", id = "bg-mon-1", testComponentOverride = JPanel())
            manager.registerTestSession(s2, select = false)
            manager.dispatchHookEventForTesting(
                ClaudeHookEvent("bg-mon-1", 1, ClaudeHookEventType.POST_TOOL_USE, detail = "Monitor")
            )
            manager.dispatchHookEventForTesting(
                ClaudeHookEvent("bg-mon-1", 1, ClaudeHookEventType.STOP)
            )
            s2.stateMachine.markViewed()
            headerBar.updateSessions(manager.sessions, manager.activeSessionId, manager.attentionSummary())
            layoutRecursively(headerBar, 1100, headerBar.preferredSize.height)
            val monHeaderTexts = collectLabelTexts(headerBar)
            assertTrue("Header card should display '1 monitor' pill, got $monHeaderTexts", monHeaderTexts.contains("1 monitor"))
            assertTrue("Header subtitle should display 'Idle · 1 monitor', got $monHeaderTexts", monHeaderTexts.any { it.contains("Idle · 1 monitor") })
            assertTrue("Dropdown should display 'Idle · 1 monitor'", dropdownTextsFor(manager, s2).any { it.contains("Idle · 1 monitor") })
            renderOffscreen(headerBar)
        } finally {
            Disposer.dispose(headerBar)
        }
    }

    private fun createTestHeaderBar(manager: ClaudeSessionManager): SessionHeaderBar {
        return SessionHeaderBar(
            project = project,
            onSelectSession = { manager.selectSession(it) },
            onNewSession = {},
            onRecentSessions = {},
            onSearchSessions = {},
            onResumeSession = {},
            onToggleDashboard = {},
            onPinSession = { id, mode -> manager.pinSession(id, mode) },
            onUnpinSession = { id -> manager.unpinSession(id) },
            onCloseSession = { manager.closeSession(it) },
            onCloseExitedSessions = { manager.closeExitedSessions() },
            onCloseIdleSessions = { manager.closeIdleSessions() },
            onRestartSession = {},
            onRenameSession = { id, name -> manager.renameSession(id, name) },
            onJumpToStatus = {}
        )
    }

    private fun dropdownTextsFor(manager: ClaudeSessionManager, session: ClaudeSession): List<String> {
        val list = JList(arrayOf(session))
        val renderer = SessionHeaderBar.SessionDropdownCellRenderer(
            activeSessionId = manager.activeSessionId,
            pinModeProvider = { manager.pinModeFor(it) },
            showElapsed = true,
            nowEpochMs = System.currentTimeMillis()
        )
        val cell = renderer.getListCellRendererComponent(list, session, 0, false, false)
        return collectLabelTexts(cell)
    }

    private fun findLabel(comp: Component, text: String): JLabel? {
        if (comp is JLabel && comp.text == text) return comp
        if (comp is Container) {
            for (child in comp.components) {
                findLabel(child, text)?.let { return it }
            }
        }
        return null
    }

    private fun collectLabelTexts(comp: Component): List<String> {
        val result = mutableListOf<String>()
        if (comp is JLabel && !comp.text.isNullOrBlank()) result.add(comp.text)
        if (comp is Container) {
            for (child in comp.components) result.addAll(collectLabelTexts(child))
        }
        return result
    }

    private fun clickComponent(comp: Component) {
        val event = MouseEvent(
            comp,
            MouseEvent.MOUSE_PRESSED,
            System.currentTimeMillis(),
            InputEvent.BUTTON1_DOWN_MASK,
            2,
            2,
            1,
            false,
            MouseEvent.BUTTON1
        )
        comp.mouseListeners.forEach { it.mousePressed(event) }
    }

    private fun layoutRecursively(comp: Component, width: Int, height: Int) {
        comp.setBounds(0, 0, width, height)
        if (comp is Container) {
            comp.doLayout()
            for (child in comp.components) {
                layoutRecursively(child, child.width, child.height)
            }
        }
    }

    private fun renderOffscreen(comp: Component) {
        val w = comp.width.coerceAtLeast(1)
        val h = comp.height.coerceAtLeast(1)
        val img = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB)
        val g = img.createGraphics()
        try {
            comp.paint(g)
        } finally {
            g.dispose()
        }
    }
}
