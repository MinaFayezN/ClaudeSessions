/*
 * Copyright (C) 2026 Mina Fayez
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */
package dev.mina.claudesessions.ui

import com.intellij.icons.AllIcons
import com.intellij.ide.ui.LafManagerListener
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.InputValidator
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.wm.ToolWindow
import com.intellij.terminal.JBTerminalWidget
import com.intellij.ui.components.JBLabel
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import dev.mina.claudesessions.model.SessionStatus
import dev.mina.claudesessions.search.ClaudeSessionSearchEngine
import dev.mina.claudesessions.session.ClaudeSession
import dev.mina.claudesessions.session.ClaudeSessionManager
import dev.mina.claudesessions.settings.ClaudeCliLocator
import dev.mina.claudesessions.settings.ClaudeSessionsConfigurable
import dev.mina.claudesessions.settings.ClaudeSessionsSettings
import java.awt.BorderLayout
import java.awt.CardLayout
import java.awt.Component
import java.awt.FlowLayout
import java.awt.Font
import javax.swing.BorderFactory
import javax.swing.Box
import javax.swing.BoxLayout
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.SwingUtilities

/**
 * Root panel inside the "Claude Sessions" tool window.
 *
 * Uses a dedicated [CardLayout] host so every live [com.intellij.terminal.JBTerminalWidget] stays
 * mounted in the Swing hierarchy and switching between sessions is instantaneous, atomic, and never
 * gets stuck on a waiting or running session.
 */
class ClaudeSessionsPanel(
    private val project: Project,
    private val toolWindow: ToolWindow?
) : JPanel(BorderLayout()), Disposable {

    private val logger = Logger.getInstance(ClaudeSessionsPanel::class.java)
    private val sessionManager = ClaudeSessionManager.getInstance(project)

    private val headerBar = SessionHeaderBar(
        project = project,
        onSelectSession = { id ->
            sessionManager.selectSession(id)
            SwingUtilities.invokeLater {
                if (!isDisposed) {
                    sessionManager.activeSession?.requestTerminalFocus()
                }
            }
        },
        onNewSession = { startNewSession() },
        onRecentSessions = { anchor -> openRecentSessions(anchor) },
        onSearchSessions = { anchor -> openSessionSearch(anchor) },
        onResumeSession = { promptAndResumeSession() },
        onToggleDashboard = { toggleDashboard() },
        onPinSession = { id, mode -> sessionManager.pinSession(id, mode) },
        onUnpinSession = { id -> sessionManager.unpinSession(id) },
        onCloseSession = { id -> sessionManager.closeSession(id) },
        onCloseExitedSessions = { sessionManager.closeExitedSessions() },
        onCloseIdleSessions = { sessionManager.closeIdleSessions() },
        onRestartSession = { id -> restartSession(id) },
        onRenameSession = { id, newName -> sessionManager.renameSession(id, newName) },
        onJumpToStatus = { status -> jumpToStatus(status) }
    )

    private val dashboardPanel = ClaudeDashboardPanel(
        onJumpToSession = { id ->
            sessionManager.selectSession(id)
            SwingUtilities.invokeLater {
                if (!isDisposed) {
                    sessionManager.activeSession?.requestTerminalFocus()
                }
            }
        },
        onHideDashboard = { setDashboardVisible(false) }
    )

    private val topChrome = JPanel(BorderLayout()).apply {
        isOpaque = false
        add(dashboardPanel, BorderLayout.NORTH)
        add(headerBar, BorderLayout.SOUTH)
    }

    private val cardLayout = CardLayout()
    private val bodyContainer = JPanel(cardLayout)
    private val mountedCards = LinkedHashMap<String, JComponent>()
    private val emptyStatePanel: JComponent = createEmptyStatePanel()

    private val exitedBanner = ExitedSessionBanner(
        onRestart = { sessionManager.activeSessionId?.let { restartSession(it) } },
        onClose = { sessionManager.activeSessionId?.let { sessionManager.closeSession(it) } }
    )

    private var currentCardKey: String = EMPTY_CARD_KEY
    private var lastErrorPanel: JComponent? = null
    private var lastAppliedToolWindowIcon: javax.swing.Icon? = null

    @Volatile
    private var isDisposed = false

    init {
        Disposer.register(this, headerBar)
        Disposer.register(this, dashboardPanel)

        mountCard(EMPTY_CARD_KEY, emptyStatePanel)
        cardLayout.show(bodyContainer, EMPTY_CARD_KEY)

        dashboardPanel.isVisible = ClaudeSessionsSettings.getInstance(project).showDashboard

        add(topChrome, BorderLayout.NORTH)
        add(bodyContainer, BorderLayout.CENTER)
        add(exitedBanner, BorderLayout.SOUTH)
        exitedBanner.isVisible = false

        sessionManager.addListener(
            object : ClaudeSessionManager.Listener {
                override fun onSessionsChanged() {
                    if (!isDisposed) {
                        refreshUi()
                    }
                }
            },
            this
        )

        // Live Light/Dark IDE theme sync across header, dashboard, cards, empty state, and terminals
        ApplicationManager.getApplication()?.messageBus?.connect(this)?.subscribe(
            LafManagerListener.TOPIC,
            LafManagerListener {
                SwingUtilities.invokeLater {
                    if (!isDisposed) {
                        syncTheme()
                    }
                }
            }
        )

        refreshUi()
    }

    fun syncTheme() {
        if (isDisposed) return
        background = SessionStatusStyle.SURFACE_PANEL_BG
        bodyContainer.background = SessionStatusStyle.SURFACE_PANEL_BG
        emptyStatePanel.background = SessionStatusStyle.SURFACE_PANEL_BG
        exitedBanner.syncTheme()
        dashboardPanel.syncTheme()
        headerBar.syncTheme()
        sessionManager.sessions.forEach { it.applyLiveTerminalSettings() }
        refreshUi()
        revalidate()
        repaint()
    }

    fun startNewSession(resumeTargetId: String? = null) {
        clearErrorCard()
        when (val result = sessionManager.createSession(resumeTargetId = resumeTargetId)) {
            is ClaudeSessionManager.CreateSessionResult.Created -> {
                refreshUi()
                SwingUtilities.invokeLater {
                    if (!isDisposed) {
                        result.session.requestTerminalFocus()
                    }
                }
            }

            is ClaudeSessionManager.CreateSessionResult.CliNotFound -> {
                showErrorCard(createCliNotFoundPanel(result.searchedLocations))
                refreshUi()
            }

            is ClaudeSessionManager.CreateSessionResult.StartFailed -> {
                showErrorCard(createStartErrorPanel(result.reason))
                refreshUi()
            }
        }
    }

    fun promptAndResumeSession() {
        val validator = object : InputValidator {
            override fun checkInput(inputString: String?): Boolean {
                return ClaudeCliLocator.normalizeResumeId(inputString) != null
            }

            override fun canClose(inputString: String?): Boolean = checkInput(inputString)
        }

        val raw = Messages.showInputDialog(
            project,
            "Enter the Claude session ID or name to resume (you can also paste `claude --resume <id>`):",
            "Resume Claude Session",
            null,
            "",
            validator
        ) ?: return

        val resumeId = ClaudeCliLocator.normalizeResumeId(raw) ?: return
        startNewSession(resumeTargetId = resumeId)
    }

    fun openSessionSearch(anchor: JComponent? = null) {
        val effectiveAnchor = anchor ?: headerBar.searchAnchorComponent()
        SessionSearchPopup.show(project, effectiveAnchor, recentMode = false) { hit ->
            resumeSearchHit(hit)
        }
    }

    fun openRecentSessions(anchor: JComponent? = null) {
        val effectiveAnchor = anchor ?: headerBar.recentAnchorComponent()
        SessionSearchPopup.show(project, effectiveAnchor, recentMode = true) { hit ->
            resumeSearchHit(hit)
        }
    }

    private fun resumeSearchHit(hit: ClaudeSessionSearchEngine.SearchHit) {
        if (!hit.isArchived) {
            startNewSession(resumeTargetId = hit.sessionId)
            return
        }
        com.intellij.util.concurrency.AppExecutorUtil.getAppExecutorService().execute {
            val restored = ClaudeSessionSearchEngine.restoreArchivedSessionIfNeeded(hit)
            SwingUtilities.invokeLater {
                if (project.isDisposed) return@invokeLater
                if (restored) {
                    startNewSession(resumeTargetId = hit.sessionId)
                } else {
                    showErrorCard(createStartErrorPanel("Unable to restore archived session ${hit.sessionId}."))
                }
            }
        }
    }

    private fun restartSession(sessionId: String) {
        clearErrorCard()
        when (val result = sessionManager.restartSession(sessionId)) {
            is ClaudeSessionManager.CreateSessionResult.Created -> {
                refreshUi()
                SwingUtilities.invokeLater {
                    if (!isDisposed) {
                        result.session.requestTerminalFocus()
                    }
                }
            }

            is ClaudeSessionManager.CreateSessionResult.CliNotFound -> {
                showErrorCard(createCliNotFoundPanel(result.searchedLocations))
                refreshUi()
            }

            is ClaudeSessionManager.CreateSessionResult.StartFailed -> {
                showErrorCard(createStartErrorPanel(result.reason))
                refreshUi()
            }
        }
    }

    fun jumpToNextAttention() {
        val next = sessionManager.nextAttentionSession() ?: return
        sessionManager.selectSession(next.id)
        SwingUtilities.invokeLater {
            if (!isDisposed) {
                next.requestTerminalFocus()
            }
        }
    }

    private fun jumpToStatus(status: SessionStatus) {
        val next = sessionManager.nextSessionWithStatus(status) ?: return
        sessionManager.selectSession(next.id)
        SwingUtilities.invokeLater {
            if (!isDisposed) {
                next.requestTerminalFocus()
            }
        }
    }

    fun toggleDashboard() {
        val settings = ClaudeSessionsSettings.getInstance(project)
        setDashboardVisible(!settings.showDashboard)
    }

    fun setDashboardVisible(visible: Boolean) {
        val settings = ClaudeSessionsSettings.getInstance(project)
        settings.showDashboard = visible
        dashboardPanel.isVisible = visible
        if (visible) {
            dashboardPanel.refreshUsageAsync(force = false)
        }
        topChrome.revalidate()
        topChrome.repaint()
        refreshUi()
    }

    internal fun isDashboardVisibleForTesting(): Boolean = dashboardPanel.isVisible

    fun refreshUi() {
        if (isDisposed) return

        val sessions = sessionManager.sessions
        val active = sessionManager.activeSession
        val summary = sessionManager.attentionSummary()

        // Always mount and switch the active terminal card FIRST so nothing can block switching.
        syncMountedSessionCards(sessions)

        val targetKey = when {
            lastErrorPanel != null && sessions.isEmpty() -> ERROR_CARD_KEY
            active != null && mountedCards.containsKey(active.cardKey) -> active.cardKey
            else -> EMPTY_CARD_KEY
        }

        showCard(targetKey)
        val showDash = ClaudeSessionsSettings.getInstance(project).showDashboard
        if (dashboardPanel.isVisible != showDash) {
            dashboardPanel.isVisible = showDash
        }
        if (showDash) {
            dashboardPanel.updateState(sessions, summary, sessionManager.nextAttentionSession())
        }
        headerBar.updateSessions(sessions, active?.id, summary)
        updateExitedBanner(active)
        updateToolWindowBadge(summary)
    }

    private fun syncMountedSessionCards(sessions: List<ClaudeSession>) {
        val validSessionKeys = HashSet<String>(sessions.size)

        for (session in sessions) {
            val key = session.cardKey
            val comp = session.component ?: continue
            validSessionKeys.add(key)
            if (mountedCards[key] !== comp) {
                unmountCard(key)
                mountCard(key, comp)
            }
        }

        val staleKeys = mountedCards.keys.filter { key ->
            key != EMPTY_CARD_KEY && key != ERROR_CARD_KEY && key !in validSessionKeys
        }
        for (staleKey in staleKeys) {
            unmountCard(staleKey)
        }
    }

    private fun mountCard(key: String, component: JComponent) {
        mountedCards[key] = component
        bodyContainer.add(component, key)
    }

    private fun unmountCard(key: String) {
        val removed = mountedCards.remove(key) ?: return
        bodyContainer.remove(removed)
    }

    private fun showCard(targetKey: String) {
        currentCardKey = targetKey
        cardLayout.show(bodyContainer, targetKey)
        for ((key, comp) in mountedCards) {
            val shouldBeVisible = key == targetKey
            if (comp.isVisible != shouldBeVisible) {
                comp.isVisible = shouldBeVisible
            }
        }
        bodyContainer.revalidate()
        bodyContainer.doLayout()
        bodyContainer.repaint()

        val activeComp = mountedCards[targetKey]
        if (activeComp is JBTerminalWidget) {
            activeComp.revalidate()
            activeComp.doLayout()
            activeComp.terminalPanel.repaint()
            activeComp.repaint()
        }
    }

    private fun showErrorCard(panel: JComponent) {
        clearErrorCard()
        lastErrorPanel = panel
        mountCard(ERROR_CARD_KEY, panel)
    }

    private fun clearErrorCard() {
        lastErrorPanel = null
        unmountCard(ERROR_CARD_KEY)
    }

    internal fun visibleCardKeyForTesting(): String = currentCardKey

    internal fun visibleComponentForTesting(): JComponent? {
        return mountedCards.values.firstOrNull { it.isVisible }
    }

    internal fun mountedCardKeysForTesting(): Set<String> = mountedCards.keys.toSet()

    private fun updateExitedBanner(active: ClaudeSession?) {
        if (active == null) {
            exitedBanner.isVisible = false
            return
        }
        val snap = active.stateMachine.snapshot()
        if (snap.status == SessionStatus.EXITED) {
            val code = snap.exitCode ?: 0
            val message = if (code == 0) {
                "Claude session ended."
            } else {
                "Claude session exited with code $code."
            }
            exitedBanner.setMessage(message)
            exitedBanner.isVisible = true
        } else {
            exitedBanner.isVisible = false
        }
    }

    private fun updateToolWindowBadge(summary: ClaudeSessionManager.AttentionSummary) {
        val tw = toolWindow ?: return
        if (tw.isDisposed) return
        try {
            val enabled = ClaudeSessionsSettings.getInstance(project).showToolWindowBadge
            val nextIcon = SessionStatusStyle.badgeIconFor(summary.highestPriorityStatus, enabled)
            if (nextIcon !== lastAppliedToolWindowIcon) {
                tw.setIcon(nextIcon)
                lastAppliedToolWindowIcon = nextIcon
            }
        } catch (e: Throwable) {
            logger.warn("Unable to update Claude Sessions tool window icon badge", e)
        }
    }

    private fun createEmptyStatePanel(): JComponent {
        val wrapper = JPanel(BorderLayout()).apply {
            isOpaque = true
            background = SessionStatusStyle.SURFACE_PANEL_BG
        }
        val center = JPanel().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            isOpaque = false
            border = JBUI.Borders.empty(32, 24)
        }

        val title = JBLabel("No active Claude sessions").apply {
            font = UIUtil.getLabelFont().deriveFont(Font.BOLD, JBUI.scaleFontSize(14f).toFloat())
            foreground = SessionStatusStyle.TEXT_PRIMARY
            alignmentX = Component.CENTER_ALIGNMENT
        }
        val subtitle = JBLabel("Start a dedicated Claude Code terminal session for this project.").apply {
            foreground = SessionStatusStyle.TEXT_SECONDARY
            alignmentX = Component.CENTER_ALIGNMENT
        }
        val buttons = JPanel(FlowLayout(FlowLayout.CENTER, 8, 0)).apply {
            isOpaque = false
            alignmentX = Component.CENTER_ALIGNMENT
            add(JButton("New Claude Session", AllIcons.General.Add).apply {
                addActionListener { startNewSession() }
            })
            add(JButton("Recent Sessions...", AllIcons.Vcs.History).apply {
                addActionListener { openRecentSessions() }
            })
            add(JButton("Search Sessions...", AllIcons.Actions.Search).apply {
                addActionListener { openSessionSearch() }
            })
            add(JButton("Resume by ID...", AllIcons.Actions.Execute).apply {
                addActionListener { promptAndResumeSession() }
            })
        }

        center.add(Box.createVerticalGlue())
        center.add(title)
        center.add(Box.createVerticalStrut(JBUI.scale(6)))
        center.add(subtitle)
        center.add(Box.createVerticalStrut(JBUI.scale(14)))
        center.add(buttons)
        center.add(Box.createVerticalGlue())

        wrapper.add(center, BorderLayout.CENTER)
        return wrapper
    }

    private fun createCliNotFoundPanel(searchedLocations: List<String>): JComponent {
        val wrapper = JPanel(BorderLayout()).apply {
            isOpaque = true
            background = SessionStatusStyle.SURFACE_PANEL_BG
        }
        val center = JPanel().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            isOpaque = false
            border = JBUI.Borders.empty(32, 24)
        }

        val title = JBLabel("Claude CLI not found").apply {
            font = UIUtil.getLabelFont().deriveFont(Font.BOLD, JBUI.scaleFontSize(14f).toFloat())
            foreground = SessionStatusStyle.TEXT_PRIMARY
            alignmentX = Component.CENTER_ALIGNMENT
        }
        val subtitle = JBLabel(
            "Install Claude Code CLI or set the executable path in Settings → Tools → Claude Sessions."
        ).apply {
            foreground = SessionStatusStyle.TEXT_SECONDARY
            alignmentX = Component.CENTER_ALIGNMENT
        }

        val buttons = JPanel(FlowLayout(FlowLayout.CENTER, 8, 0)).apply {
            isOpaque = false
            alignmentX = Component.CENTER_ALIGNMENT
            add(JButton("Configure Path...", AllIcons.General.Settings).apply {
                addActionListener {
                    ShowSettingsUtil.getInstance()
                        .showSettingsDialog(project, ClaudeSessionsConfigurable::class.java)
                }
            })
            add(JButton("Retry", AllIcons.Actions.Refresh).apply {
                addActionListener { startNewSession() }
            })
        }

        center.add(Box.createVerticalGlue())
        center.add(title)
        center.add(Box.createVerticalStrut(JBUI.scale(6)))
        center.add(subtitle)
        if (searchedLocations.isNotEmpty()) {
            center.add(Box.createVerticalStrut(JBUI.scale(6)))
            val hint = JBLabel("Checked ${searchedLocations.size} locations (e.g. ${searchedLocations.first()})").apply {
                font = UIUtil.getLabelFont(UIUtil.FontSize.SMALL)
                foreground = SessionStatusStyle.TEXT_SECONDARY
                alignmentX = Component.CENTER_ALIGNMENT
            }
            center.add(hint)
        }
        center.add(Box.createVerticalStrut(JBUI.scale(14)))
        center.add(buttons)
        center.add(Box.createVerticalGlue())

        wrapper.add(center, BorderLayout.CENTER)
        return wrapper
    }

    private fun createStartErrorPanel(reason: String): JComponent {
        val wrapper = JPanel(BorderLayout()).apply {
            isOpaque = true
            background = SessionStatusStyle.SURFACE_PANEL_BG
        }
        val center = JPanel().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            isOpaque = false
            border = JBUI.Borders.empty(32, 24)
        }

        val title = JBLabel("Unable to start Claude session").apply {
            font = UIUtil.getLabelFont().deriveFont(Font.BOLD, JBUI.scaleFontSize(14f).toFloat())
            foreground = SessionStatusStyle.TEXT_PRIMARY
            alignmentX = Component.CENTER_ALIGNMENT
        }
        val detail = JBLabel(reason).disableHtml().apply {
            foreground = SessionStatusStyle.TEXT_SECONDARY
            alignmentX = Component.CENTER_ALIGNMENT
        }
        val retry = JButton("Try Again", AllIcons.Actions.Refresh).apply {
            alignmentX = Component.CENTER_ALIGNMENT
            addActionListener { startNewSession() }
        }

        center.add(Box.createVerticalGlue())
        center.add(title)
        center.add(Box.createVerticalStrut(JBUI.scale(6)))
        center.add(detail)
        center.add(Box.createVerticalStrut(JBUI.scale(14)))
        center.add(retry)
        center.add(Box.createVerticalGlue())

        wrapper.add(center, BorderLayout.CENTER)
        return wrapper
    }

    override fun dispose() {
        isDisposed = true
        mountedCards.clear()
        lastErrorPanel = null
    }

    private class ExitedSessionBanner(
        onRestart: () -> Unit,
        onClose: () -> Unit
    ) : JPanel(BorderLayout()) {

        private val messageLabel = JBLabel().apply {
            border = JBUI.Borders.emptyLeft(8)
        }

        init {
            isOpaque = true
            background = SessionStatusStyle.HEADER_SURFACE_BG
            border = BorderFactory.createMatteBorder(1, 0, 0, 0, SessionStatusStyle.DIVIDER_COLOR)
            messageLabel.foreground = SessionStatusStyle.TEXT_PRIMARY

            val actions = JPanel(FlowLayout(FlowLayout.RIGHT, 6, 4)).apply {
                isOpaque = false
                add(JButton("Restart", AllIcons.Actions.Restart).apply {
                    addActionListener { onRestart() }
                })
                add(JButton("Close").apply {
                    addActionListener { onClose() }
                })
            }

            add(messageLabel, BorderLayout.WEST)
            add(actions, BorderLayout.EAST)
        }

        fun setMessage(text: String) {
            messageLabel.text = text
        }

        fun syncTheme() {
            background = SessionStatusStyle.HEADER_SURFACE_BG
            border = BorderFactory.createMatteBorder(1, 0, 0, 0, SessionStatusStyle.DIVIDER_COLOR)
            messageLabel.foreground = SessionStatusStyle.TEXT_PRIMARY
            repaint()
        }
    }

    companion object {
        internal const val EMPTY_CARD_KEY = "__empty__"
        internal const val ERROR_CARD_KEY = "__error__"
    }
}
