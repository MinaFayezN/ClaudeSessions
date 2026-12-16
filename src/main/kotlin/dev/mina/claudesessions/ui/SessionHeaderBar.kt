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
import com.intellij.ide.DataManager
import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.actionSystem.Separator
import com.intellij.openapi.actionSystem.ToggleAction
import com.intellij.openapi.actionSystem.Toggleable
import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.ui.popup.JBPopup
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import dev.mina.claudesessions.model.SessionStatus
import dev.mina.claudesessions.session.ClaudeSession
import dev.mina.claudesessions.session.ClaudeSessionManager
import dev.mina.claudesessions.settings.ClaudeSessionsConfigurable
import dev.mina.claudesessions.settings.ClaudeSessionsSettings
import dev.mina.claudesessions.settings.HeaderDensity
import dev.mina.claudesessions.settings.PinMode
import java.awt.BasicStroke
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Component
import java.awt.Cursor
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.Font
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.GridBagConstraints
import java.awt.GridBagLayout
import java.awt.RenderingHints
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.BorderFactory
import javax.swing.Box
import javax.swing.BoxLayout
import javax.swing.Icon
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JList
import javax.swing.JPanel
import javax.swing.ListCellRenderer
import javax.swing.ScrollPaneConstants
import javax.swing.SwingUtilities
import javax.swing.Timer

/**
 * Deterministic, IDE-native top session header bar built on a strict 4/8px grid.
 *
 * Uses `GridBagLayout` inside every [SessionCard] for pixel-exact padding and zero 2-line clipping,
 * and IntelliJ's native [JBPopupFactory.createActionGroupPopup] for the `⋯` options and card menus.
 */
class SessionHeaderBar(
    private val project: Project,
    private val onSelectSession: (String) -> Unit,
    private val onNewSession: () -> Unit,
    private val onRecentSessions: (JComponent) -> Unit,
    private val onSearchSessions: (JComponent) -> Unit,
    private val onResumeSession: () -> Unit,
    private val onToggleDashboard: () -> Unit,
    private val onPinSession: (String, PinMode) -> Unit,
    private val onUnpinSession: (String) -> Unit,
    private val onCloseSession: (String) -> Unit,
    private val onCloseExitedSessions: () -> Unit,
    private val onCloseIdleSessions: () -> Unit,
    private val onRestartSession: (String) -> Unit,
    private val onRenameSession: (String, String?) -> Unit,
    private val onJumpToStatus: (SessionStatus) -> Unit
) : JPanel(BorderLayout()), Disposable {

    private enum class SessionFilter(val label: String) {
        ALL("All Sessions"),
        ATTENTION("Needs Attention"),
        RUNNING("Running Only")
    }

    private var activeFilter: SessionFilter = SessionFilter.ALL

    private val pillsContainer = JPanel().apply {
        layout = BoxLayout(this, BoxLayout.X_AXIS)
        isOpaque = false
        border = JBUI.Borders.empty(6, 10, 6, 8)
    }

    private val scrollPane = JBScrollPane(
        pillsContainer,
        ScrollPaneConstants.VERTICAL_SCROLLBAR_NEVER,
        ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER
    ).apply {
        border = JBUI.Borders.empty()
        isOpaque = false
        viewport.isOpaque = false
        addMouseWheelListener { e ->
            scrollBy(e.unitsToScroll * 40)
        }
    }

    private val scrollLeftButton = createHeaderIconButton(
        icon = AllIcons.General.ArrowLeft,
        tooltip = "Scroll sessions left"
    ) { scrollBy(-180) }.apply { isVisible = false }

    private val scrollRightButton = createHeaderIconButton(
        icon = AllIcons.General.ArrowRight,
        tooltip = "Scroll sessions right"
    ) { scrollBy(180) }.apply { isVisible = false }

    private val scrollArea = JPanel(BorderLayout()).apply {
        isOpaque = false
        add(scrollLeftButton, BorderLayout.WEST)
        add(scrollPane, BorderLayout.CENTER)
        add(scrollRightButton, BorderLayout.EAST)
    }

    private val filterChip = StatusSummaryChip(
        accentColor = SessionStatusStyle.ACTIVE_ACCENT_BAR_COLOR,
        tooltip = "Click to clear session filter"
    ) {
        activeFilter = SessionFilter.ALL
        rebuildFromCache()
    }.apply { isVisible = false }

    private val waitingChip = StatusSummaryChip(
        accentColor = SessionStatusStyle.WAITING_COLOR,
        tooltip = "Jump to next Claude session waiting for action"
    ) { onJumpToStatus(SessionStatus.WAITING_FOR_ACTION) }.apply { isVisible = false }

    private val unreadChip = StatusSummaryChip(
        accentColor = SessionStatusStyle.UNREAD_COLOR,
        tooltip = "Jump to next Claude session with an unread result"
    ) { onJumpToStatus(SessionStatus.UNREAD_RESULT) }.apply { isVisible = false }

    private val runningChip = StatusSummaryChip(
        accentColor = SessionStatusStyle.RUNNING_COLOR,
        tooltip = "Jump to next running Claude session"
    ) { onJumpToStatus(SessionStatus.RUNNING) }.apply { isVisible = false }

    private val switcherButton = HeaderPillButton(
        text = "2",
        icon = AllIcons.General.ChevronDown,
        isPrimary = false,
        tooltip = "Switch between all Claude sessions"
    ) { showSessionsPopup() }.apply { isVisible = false }

    private val newSessionButton = HeaderPillButton(
        text = "New",
        icon = AllIcons.General.Add,
        isPrimary = true,
        tooltip = "Start a new Claude Code session"
    ) { onNewSession() }

    private val recentSessionsButton: HeaderPillButton = HeaderPillButton(
        text = "Recent",
        icon = AllIcons.Vcs.History,
        isPrimary = false,
        tooltip = "Show recently used Claude sessions and resume any of them"
    ) { onRecentSessions(it) }

    private val searchSessionButton: HeaderPillButton = HeaderPillButton(
        text = "Search",
        icon = AllIcons.Actions.Search,
        isPrimary = false,
        tooltip = "Search past Claude sessions by keyword and resume"
    ) { onSearchSessions(it) }

    private val resumeSessionButton = HeaderPillButton(
        text = "Resume ID",
        icon = AllIcons.Actions.Execute,
        isPrimary = false,
        tooltip = "Resume a Claude session directly by ID (--resume)"
    ) { onResumeSession() }

    private val dashboardToggle = DashboardToggleSwitch(
        labelText = "Dashboard",
        tooltip = "Toggle the top sessions & Claude spend dashboard"
    ) { onToggleDashboard() }

    private val moreButton = createHeaderIconButton(
        icon = AllIcons.Actions.More,
        tooltip = "View options, terminal font size & cleanup actions"
    ) { showNativeOptionsPopup() }

    private val settingsButton = createHeaderIconButton(
        icon = AllIcons.General.Settings,
        tooltip = "Claude Sessions Settings"
    ) { openSettings() }

    private val verticalDivider = object : JComponent() {
        init {
            preferredSize = Dimension(JBUI.scale(1), JBUI.scale(20))
            minimumSize = Dimension(JBUI.scale(1), JBUI.scale(20))
            maximumSize = Dimension(JBUI.scale(1), JBUI.scale(20))
        }

        override fun paintComponent(g: Graphics) {
            g.color = SessionStatusStyle.DIVIDER_COLOR
            g.fillRect(0, 0, width, height)
        }
    }

    private val rightControls = JPanel(FlowLayout(FlowLayout.RIGHT, JBUI.scale(6), 0)).apply {
        isOpaque = false
        border = JBUI.Borders.empty(0, 6, 0, 10)
        add(filterChip)
        add(waitingChip)
        add(unreadChip)
        add(runningChip)
        add(switcherButton)
        add(verticalDivider)
        add(newSessionButton)
        add(recentSessionsButton)
        add(searchSessionButton)
        add(resumeSessionButton)
        add(dashboardToggle)
        add(moreButton)
        add(settingsButton)
    }

    private val rightWrapper = JPanel(BorderLayout()).apply {
        isOpaque = false
        val inner = JPanel().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            isOpaque = false
            add(Box.createVerticalGlue())
            add(rightControls)
            add(Box.createVerticalGlue())
        }
        add(inner, BorderLayout.CENTER)
    }

    private var currentSessions: List<ClaudeSession> = emptyList()
    private var currentActiveId: String? = null
    private var currentSummary: ClaudeSessionManager.AttentionSummary =
        ClaudeSessionManager.AttentionSummary(0, 0, 0, 0, null)
    private var pulsePhase: Double = 0.0
    private val cardRefs = mutableListOf<SessionCard>()

    private val pulseTimer = Timer(90) {
        if (isShowing) {
            pulsePhase = (pulsePhase + 0.35) % (2.0 * Math.PI)
            pillsContainer.repaint()
        }
    }

    private val elapsedTimer = Timer(5000) {
        if (cardRefs.isNotEmpty() && isShowing) {
            val now = System.currentTimeMillis()
            for (card in cardRefs) {
                card.refreshElapsedSubtitle(now)
            }
        }
    }

    init {
        isOpaque = true
        background = SessionStatusStyle.HEADER_SURFACE_BG
        border = BorderFactory.createMatteBorder(0, 0, 1, 0, SessionStatusStyle.DIVIDER_COLOR)
        applyDensityHeight(ClaudeSessionsSettings.getInstance(project).headerDensity)

        add(scrollArea, BorderLayout.CENTER)
        add(rightWrapper, BorderLayout.EAST)

        scrollPane.viewport.addComponentListener(object : ComponentAdapter() {
            override fun componentResized(e: ComponentEvent?) {
                updateScrollButtonsVisibility()
            }
        })
        scrollPane.horizontalScrollBar.addAdjustmentListener {
            updateScrollButtonsVisibility()
        }
    }

    fun searchAnchorComponent(): JComponent = searchSessionButton

    fun recentAnchorComponent(): JComponent = recentSessionsButton

    fun syncTheme() {
        background = SessionStatusStyle.HEADER_SURFACE_BG
        border = BorderFactory.createMatteBorder(0, 0, 1, 0, SessionStatusStyle.DIVIDER_COLOR)
        switcherButton.syncTheme()
        newSessionButton.syncTheme()
        recentSessionsButton.syncTheme()
        searchSessionButton.syncTheme()
        resumeSessionButton.syncTheme()
        dashboardToggle.syncTheme()
        rebuildFromCache()
    }

    fun updateSessions(
        sessions: List<ClaudeSession>,
        activeSessionId: String?,
        summary: ClaudeSessionManager.AttentionSummary
    ) {
        currentSessions = sessions
        currentActiveId = activeSessionId
        currentSummary = summary
        rebuildFromCache()
    }

    private fun rebuildFromCache() {
        val settings = ClaudeSessionsSettings.getInstance(project)
        val density = settings.headerDensity
        applyDensityHeight(density)

        val visibleSessions = when (activeFilter) {
            SessionFilter.ALL -> currentSessions
            SessionFilter.ATTENTION -> currentSessions.filter {
                it.status.needsAttention || it.id == currentActiveId
            }
            SessionFilter.RUNNING -> currentSessions.filter {
                it.status == SessionStatus.RUNNING || it.id == currentActiveId
            }
        }

        pillsContainer.removeAll()
        cardRefs.clear()
        var activeCard: JComponent? = null

        for ((index, session) in visibleSessions.withIndex()) {
            if (index > 0) {
                pillsContainer.add(Box.createHorizontalStrut(JBUI.scale(8)))
            }
            val isActive = session.id == currentActiveId
            val card = SessionCard(
                session = session,
                isActive = isActive,
                density = density,
                showSubtitle = settings.showStatusSubtitle && density.twoLine,
                showElapsed = settings.showElapsedTime
            )
            pillsContainer.add(card)
            cardRefs.add(card)
            if (isActive) {
                activeCard = card
            }
        }

        pillsContainer.add(Box.createHorizontalGlue())
        pillsContainer.revalidate()
        pillsContainer.repaint()

        if (activeCard != null) {
            val target = activeCard
            SwingUtilities.invokeLater {
                pillsContainer.scrollRectToVisible(target.bounds)
                updateScrollButtonsVisibility()
            }
        } else {
            SwingUtilities.invokeLater { updateScrollButtonsVisibility() }
        }

        updateFilterChip()
        updateSummaryChips(currentSummary)
        dashboardToggle.setChecked(settings.showDashboard)

        if (currentSessions.isNotEmpty()) {
            switcherButton.updateText("${currentSessions.size}")
            switcherButton.isVisible = true
        } else {
            switcherButton.isVisible = false
        }

        verticalDivider.isVisible = currentSessions.isNotEmpty()

        if (currentSummary.runningCount > 0 || currentSummary.backgroundWorkSessionsCount > 0) {
            if (!pulseTimer.isRunning) pulseTimer.start()
        } else {
            if (pulseTimer.isRunning) pulseTimer.stop()
        }

        if (currentSessions.isNotEmpty() && settings.showElapsedTime) {
            if (!elapsedTimer.isRunning) elapsedTimer.start()
        } else {
            if (elapsedTimer.isRunning) elapsedTimer.stop()
        }

        revalidate()
        repaint()
    }

    private fun updateFilterChip() {
        if (activeFilter == SessionFilter.ALL) {
            filterChip.isVisible = false
        } else {
            filterChip.setText("${activeFilter.label} ×")
            filterChip.isVisible = true
        }
    }

    private fun applyDensityHeight(density: HeaderDensity) {
        val h = JBUI.scale(density.headerHeightPx)
        if (preferredSize.height != h) {
            preferredSize = Dimension(0, h)
            minimumSize = Dimension(0, h)
        }
    }

    private fun scrollBy(deltaPx: Int) {
        val bar = scrollPane.horizontalScrollBar
        bar.value = (bar.value + deltaPx).coerceIn(bar.minimum, bar.maximum)
        updateScrollButtonsVisibility()
    }

    private fun updateScrollButtonsVisibility() {
        val viewWidth = scrollPane.viewport.extentSize.width
        val contentWidth = pillsContainer.preferredSize.width
        val overflowing = contentWidth > viewWidth + 2
        if (!overflowing) {
            scrollLeftButton.isVisible = false
            scrollRightButton.isVisible = false
            return
        }
        val bar = scrollPane.horizontalScrollBar
        scrollLeftButton.isVisible = bar.value > bar.minimum
        scrollRightButton.isVisible = bar.value + bar.visibleAmount < bar.maximum - 2
    }

    private fun updateSummaryChips(summary: ClaudeSessionManager.AttentionSummary) {
        if (summary.waitingCount > 0) {
            waitingChip.setText("${summary.waitingCount} waiting")
            waitingChip.isVisible = true
        } else {
            waitingChip.isVisible = false
        }

        if (summary.unreadCount > 0) {
            unreadChip.setText("${summary.unreadCount} ready")
            unreadChip.isVisible = true
        } else {
            unreadChip.isVisible = false
        }

        if (summary.runningCount > 0) {
            runningChip.setText("${summary.runningCount} running")
            runningChip.isVisible = true
        } else {
            runningChip.isVisible = false
        }
    }

    private fun showSessionsPopup() {
        val snapshot = currentSessions
        if (snapshot.isEmpty()) return

        val manager = ClaudeSessionManager.getInstance(project)
        val settings = ClaudeSessionsSettings.getInstance(project)
        val now = System.currentTimeMillis()
        val renderer = SessionDropdownCellRenderer(
            activeSessionId = currentActiveId,
            pinModeProvider = { session -> manager.pinModeFor(session) },
            showElapsed = settings.showElapsedTime,
            nowEpochMs = now
        )

        JBPopupFactory.getInstance()
            .createPopupChooserBuilder(snapshot)
            .setTitle("Claude Sessions (${snapshot.size})")
            .setRenderer(renderer)
            .setItemChosenCallback { chosen ->
                onSelectSession(chosen.id)
            }
            .setMinSize(Dimension(JBUI.scale(360), JBUI.scale(96)))
            .createPopup()
            .showUnderneathOf(switcherButton)
    }

    /**
     * Native IntelliJ ActionGroup popup for the `⋯` menu (Islands/New UI styling, icons, checkmarks).
     */
    private fun showNativeOptionsPopup() {
        val settings = ClaudeSessionsSettings.getInstance(project)
        val group = DefaultActionGroup()

        group.add(Separator.create("View"))
        group.add(simpleToggle("Show Top Dashboard", { settings.showDashboard }) {
            onToggleDashboard()
        })
        group.add(simpleToggle("Show Status Subtitle", { settings.showStatusSubtitle }) { selected ->
            settings.showStatusSubtitle = selected
            ClaudeSessionManager.getInstance(project).notifySettingsChanged()
        })
        group.add(simpleToggle("Show Elapsed Time", { settings.showElapsedTime }) { selected ->
            settings.showElapsedTime = selected
            ClaudeSessionManager.getInstance(project).notifySettingsChanged()
        })

        val densityGroup = DefaultActionGroup("Header Density", true)
        for (density in HeaderDensity.entries) {
            densityGroup.add(simpleToggle(density.displayName, { settings.headerDensity == density }) {
                settings.headerDensity = density
                ClaudeSessionManager.getInstance(project).notifySettingsChanged()
            })
        }
        group.add(densityGroup)

        val filterGroup = DefaultActionGroup("Filter Tabs", true)
        for (filter in SessionFilter.entries) {
            filterGroup.add(simpleToggle(filter.label, { activeFilter == filter }) {
                activeFilter = filter
                rebuildFromCache()
            })
        }
        group.add(filterGroup)

        val currentSize = settings.fontSizeOverride
        val sizeSuffix = if (currentSize > 0) "${currentSize}pt" else "IDE Default"
        group.add(Separator.create("Terminal Font ($sizeSuffix)"))
        group.add(simpleAction("Decrease Font Size (A-)", AllIcons.General.Remove) {
            val base = if (settings.fontSizeOverride > 0) settings.fontSizeOverride else 13
            settings.fontSizeOverride = (base - 1).coerceAtLeast(ClaudeSessionsSettings.MIN_FONT_SIZE)
            ClaudeSessionManager.getInstance(project).notifySettingsChanged()
        })
        group.add(simpleAction("Increase Font Size (A+)", AllIcons.General.Add) {
            val base = if (settings.fontSizeOverride > 0) settings.fontSizeOverride else 13
            settings.fontSizeOverride = (base + 1).coerceAtMost(ClaudeSessionsSettings.MAX_FONT_SIZE)
            ClaudeSessionManager.getInstance(project).notifySettingsChanged()
        })
        if (settings.fontSizeOverride > 0) {
            group.add(simpleAction("Reset to IDE Default", AllIcons.Actions.Undo) {
                settings.fontSizeOverride = 0
                ClaudeSessionManager.getInstance(project).notifySettingsChanged()
            })
        }

        val exitedCount = currentSessions.count { it.status == SessionStatus.EXITED }
        val idleCount = currentSessions.count { it.status == SessionStatus.IDLE }
        if (exitedCount > 0 || idleCount > 0) {
            group.add(Separator.create("Cleanup"))
            if (exitedCount > 0) {
                group.add(simpleAction("Close Exited Sessions ($exitedCount)", AllIcons.Actions.Close) {
                    onCloseExitedSessions()
                })
            }
            if (idleCount > 0) {
                group.add(simpleAction("Close Idle Sessions ($idleCount)", AllIcons.Actions.Close) {
                    onCloseIdleSessions()
                })
            }
        }

        group.addSeparator()
        group.add(simpleAction("Claude Sessions Settings...", AllIcons.General.Settings) {
            openSettings()
        })

        val dataContext = DataManager.getInstance().getDataContext(moreButton)
        JBPopupFactory.getInstance()
            .createActionGroupPopup(
                null,
                group,
                dataContext,
                JBPopupFactory.ActionSelectionAid.SPEEDSEARCH,
                true
            )
            .showUnderneathOf(moreButton)
    }

    private fun showNativeCardContextMenu(session: ClaudeSession, invoker: JComponent) {
        val manager = ClaudeSessionManager.getInstance(project)
        var popupRef: JBPopup? = null
        val menuPanel = buildSessionContextMenuPanel(
            session = session,
            pinModeProvider = { manager.pinModeFor(session) },
            onClosePopup = { popupRef?.cancel() }
        )

        val popup = JBPopupFactory.getInstance()
            .createComponentPopupBuilder(menuPanel, menuPanel)
            .setFocusable(true)
            .setRequestFocus(true)
            .setCancelOnClickOutside(true)
            .setCancelOnOtherWindowOpen(true)
            .createPopup()
        popupRef = popup
        popup.showUnderneathOf(invoker)
    }

    /**
     * Stitch-exact JetBrains Islands Tab Context Menu (`node_9609522099647841694`).
     *
     * Renders amber hollow pushpin (`Pin for Next Launch (Once)`), blue filled pushpin (`Pin Permanently`),
     * live blue right-aligned checkmarks with highlighted active row, `AUTO-OPEN ON NEXT LAUNCH` eyebrow,
     * dynamic `Unpin Session`, and destructive red `Close Session` — updating pin state live in-place
     * without closing the menu.
     */
    internal fun buildSessionContextMenuPanel(
        session: ClaudeSession,
        pinModeProvider: () -> PinMode?,
        onClosePopup: () -> Unit
    ): JPanel {
        val container = JPanel().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            isOpaque = true
            background = SessionStatusStyle.MENU_SURFACE_BG
            border = BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(SessionStatusStyle.CARD_BORDER, 1),
                JBUI.Borders.empty(4, 0, 4, 0)
            )
        }

        val liveRefreshers = mutableListOf<() -> Unit>()
        fun refreshLiveRows() {
            liveRefreshers.forEach { it() }
            container.revalidate()
            container.repaint()
        }

        fun addDivider() {
            val sep = JPanel().apply {
                isOpaque = true
                background = SessionStatusStyle.DIVIDER_COLOR
                preferredSize = Dimension(JBUI.scale(264), 1)
                minimumSize = Dimension(0, 1)
                maximumSize = Dimension(Int.MAX_VALUE, 1)
            }
            val wrap = JPanel(BorderLayout()).apply {
                isOpaque = false
                border = JBUI.Borders.empty(4, 0, 4, 0)
                add(sep, BorderLayout.CENTER)
                maximumSize = Dimension(Int.MAX_VALUE, JBUI.scale(9))
            }
            container.add(wrap)
        }

        fun addEyebrow(text: String) {
            val label = JBLabel(text.uppercase()).apply {
                font = UIUtil.getLabelFont(UIUtil.FontSize.MINI).deriveFont(Font.BOLD, JBUI.scaleFontSize(10f).toFloat())
                foreground = SessionStatusStyle.TEXT_SECONDARY
                border = JBUI.Borders.empty(4, 12, 4, 12)
                alignmentX = Component.LEFT_ALIGNMENT
            }
            val row = JPanel(BorderLayout()).apply {
                isOpaque = false
                add(label, BorderLayout.WEST)
                maximumSize = Dimension(Int.MAX_VALUE, JBUI.scale(22))
            }
            container.add(row)
        }

        fun addMenuRow(
            text: String,
            icon: Icon?,
            destructive: Boolean = false,
            checkedProvider: (() -> Boolean)? = null,
            enabledProvider: (() -> Boolean)? = null,
            keepOpenOnClick: Boolean = false,
            onClick: () -> Unit
        ) {
            var hovered = false
            val checkIcon = CheckmarkGlyphIcon(sizePx = 14)

            val iconLabel = JBLabel(icon).apply {
                preferredSize = Dimension(JBUI.scale(16), JBUI.scale(16))
                horizontalAlignment = JBLabel.CENTER
            }
            val textLabel = JBLabel(text).apply {
                font = UIUtil.getLabelFont(UIUtil.FontSize.SMALL)
            }
            val checkLabel = JBLabel(checkIcon).apply {
                preferredSize = Dimension(JBUI.scale(16), JBUI.scale(16))
                horizontalAlignment = JBLabel.CENTER
                isVisible = false
            }

            val leftGroup = JPanel(FlowLayout(FlowLayout.LEFT, JBUI.scale(8), 0)).apply {
                isOpaque = false
                add(iconLabel)
                add(textLabel)
            }

            val row = object : JPanel(BorderLayout(JBUI.scale(8), 0)) {
                override fun paintComponent(g: Graphics) {
                    val isEnabled = enabledProvider?.invoke() ?: true
                    val isChecked = checkedProvider?.invoke() ?: false
                    g.color = when {
                        !isEnabled -> SessionStatusStyle.MENU_SURFACE_BG
                        hovered -> SessionStatusStyle.MENU_HOVER_ROW_BG
                        isChecked -> SessionStatusStyle.MENU_SELECTED_ROW_BG
                        else -> SessionStatusStyle.MENU_SURFACE_BG
                    }
                    g.fillRect(0, 0, width, height)
                    super.paintComponent(g)
                }
            }.apply {
                isOpaque = false
                border = JBUI.Borders.empty(6, 12, 6, 12)
                maximumSize = Dimension(Int.MAX_VALUE, JBUI.scale(30))
                add(leftGroup, BorderLayout.CENTER)
                add(checkLabel, BorderLayout.EAST)
            }

            fun syncRowState() {
                val isEnabled = enabledProvider?.invoke() ?: true
                val isChecked = checkedProvider?.invoke() ?: false
                checkLabel.isVisible = isChecked
                val baseFont = UIUtil.getLabelFont(UIUtil.FontSize.SMALL)
                textLabel.font = baseFont.deriveFont(if (isChecked) Font.BOLD else Font.PLAIN)
                textLabel.foreground = when {
                    !isEnabled -> SessionStatusStyle.IDLE_COLOR
                    destructive -> SessionStatusStyle.EXITED_ERROR_COLOR
                    else -> SessionStatusStyle.TEXT_PRIMARY
                }
                row.cursor = if (isEnabled) {
                    Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
                } else {
                    Cursor.getDefaultCursor()
                }
                row.repaint()
            }

            syncRowState()
            liveRefreshers.add(::syncRowState)

            val handler = object : MouseAdapter() {
                override fun mouseEntered(e: MouseEvent) {
                    hovered = true
                    row.repaint()
                }

                override fun mouseExited(e: MouseEvent) {
                    val pt = SwingUtilities.convertPoint(e.component, e.point, row)
                    if (!row.contains(pt)) {
                        hovered = false
                        row.repaint()
                    }
                }

                override fun mousePressed(e: MouseEvent) {
                    if (!SwingUtilities.isLeftMouseButton(e)) return
                    if (enabledProvider != null && !enabledProvider()) return
                    onClick()
                    if (keepOpenOnClick) {
                        refreshLiveRows()
                    } else {
                        onClosePopup()
                    }
                }
            }
            row.addMouseListener(handler)
            leftGroup.addMouseListener(handler)
            iconLabel.addMouseListener(handler)
            textLabel.addMouseListener(handler)
            checkLabel.addMouseListener(handler)
            container.add(row)
        }

        // Primary session actions
        addMenuRow("Rename Session...", AllIcons.Actions.Edit) {
            promptRename(session)
        }
        addMenuRow("Restart Session", AllIcons.Actions.Restart) {
            onRestartSession(session.id)
        }

        addDivider()
        addEyebrow("Auto-Open on Next Launch")

        // Stitch Pin Once (amber hollow pushpin + live blue checkmark)
        addMenuRow(
            text = "Pin for Next Launch (Once)",
            icon = PinGlyphIcon(PinMode.ONCE, sizePx = 14),
            checkedProvider = { pinModeProvider() == PinMode.ONCE },
            keepOpenOnClick = true
        ) {
            if (pinModeProvider() == PinMode.ONCE) {
                onUnpinSession(session.id)
            } else {
                onPinSession(session.id, PinMode.ONCE)
            }
        }

        // Stitch Pin Permanently (blue filled pushpin + live blue checkmark)
        addMenuRow(
            text = "Pin Permanently",
            icon = PinGlyphIcon(PinMode.PERMANENT, sizePx = 14),
            checkedProvider = { pinModeProvider() == PinMode.PERMANENT },
            keepOpenOnClick = true
        ) {
            if (pinModeProvider() == PinMode.PERMANENT) {
                onUnpinSession(session.id)
            } else {
                onPinSession(session.id, PinMode.PERMANENT)
            }
        }

        // Dynamic Unpin Session (crossed-out pin, enabled whenever pinned)
        addMenuRow(
            text = "Unpin Session",
            icon = UnpinGlyphIcon(
                colorProvider = {
                    if (pinModeProvider() != null) SessionStatusStyle.TEXT_SECONDARY else SessionStatusStyle.IDLE_COLOR
                },
                sizePx = 14
            ),
            enabledProvider = { pinModeProvider() != null },
            keepOpenOnClick = true
        ) {
            onUnpinSession(session.id)
        }

        addDivider()

        addMenuRow("New Session", AllIcons.General.Add) {
            onNewSession()
        }
        addMenuRow("Recent Sessions...", AllIcons.Vcs.History) {
            onRecentSessions(recentSessionsButton)
        }
        addMenuRow("Search Sessions...", AllIcons.Actions.Search) {
            onSearchSessions(searchSessionButton)
        }
        addMenuRow("Resume by ID...", AllIcons.Actions.Execute) {
            onResumeSession()
        }

        addDivider()

        addMenuRow("Close Session", AllIcons.Actions.Close, destructive = true) {
            requestClose(session)
        }
        if (currentSessions.size > 1) {
            addMenuRow("Close Other Sessions", null) {
                currentSessions
                    .filter { it.id != session.id }
                    .forEach { onCloseSession(it.id) }
            }
        }
        if (currentSessions.any { it.status == SessionStatus.EXITED }) {
            addMenuRow("Close Exited Sessions", null) {
                onCloseExitedSessions()
            }
        }

        val computed = container.layout.preferredLayoutSize(container)
        val menuWidth = maxOf(JBUI.scale(264), computed.width)
        val menuHeight = computed.height.coerceAtLeast(JBUI.scale(220))
        val exactSize = Dimension(menuWidth, menuHeight)
        container.preferredSize = exactSize
        container.minimumSize = exactSize
        return container
    }

    private fun simpleAction(text: String, icon: Icon?, onRun: () -> Unit): AnAction {
        return object : DumbAwareAction(text, null, icon) {
            override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.EDT
            override fun actionPerformed(e: AnActionEvent) = onRun()
        }
    }

    private fun simpleToggle(
        text: String,
        isSelectedProvider: () -> Boolean,
        onToggle: (Boolean) -> Unit
    ): ToggleAction {
        return object : ToggleAction(text) {
            override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.EDT
            override fun isSelected(e: AnActionEvent): Boolean = isSelectedProvider()
            override fun setSelected(e: AnActionEvent, state: Boolean) {
                onToggle(state)
                Toggleable.setSelected(e.presentation, isSelectedProvider())
            }
        }
    }

    private fun openSettings() {
        ShowSettingsUtil.getInstance()
            .showSettingsDialog(project, ClaudeSessionsConfigurable::class.java)
    }

    private fun createHeaderIconButton(icon: Icon, tooltip: String, onClick: () -> Unit): JButton {
        return JButton(icon).apply {
            toolTipText = tooltip
            isFocusPainted = false
            isBorderPainted = false
            isContentAreaFilled = false
            cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
            preferredSize = Dimension(JBUI.scale(28), JBUI.scale(28))
            addActionListener { onClick() }
        }
    }

    override fun dispose() {
        if (pulseTimer.isRunning) pulseTimer.stop()
        if (elapsedTimer.isRunning) elapsedTimer.stop()
        cardRefs.clear()
    }

    /**
     * Pixel-precise session tab card built with `GridBagLayout` (3 columns: Dot | Text Stack | Actions)
     * so paddings, vertical centering, and 2-line heights never clip or drift across HiDPI scales.
     */
    private inner class SessionCard(
        private val session: ClaudeSession,
        private val isActive: Boolean,
        private val density: HeaderDensity,
        private val showSubtitle: Boolean,
        private val showElapsed: Boolean
    ) : JPanel(GridBagLayout()) {

        private var isHovered = false
        private val snap = session.stateMachine.snapshot()
        private val closeButton: CardActionIconButton
        private val restartButton: CardActionIconButton?
        private val subtitleLabel: JBLabel?

        init {
            isOpaque = false
            cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)

            val padTop = when (density) {
                HeaderDensity.COMPACT -> 5
                HeaderDensity.COMFORTABLE -> 6
                HeaderDensity.SPACIOUS -> 7
            }
            val padBottom = when (density) {
                HeaderDensity.COMPACT -> 6
                HeaderDensity.COMFORTABLE -> 8
                HeaderDensity.SPACIOUS -> 9
            }
            val padLeft = when (density) {
                HeaderDensity.COMPACT -> 10
                HeaderDensity.COMFORTABLE -> 11
                HeaderDensity.SPACIOUS -> 12
            }
            val padRight = 8
            border = JBUI.Borders.empty(padTop, padLeft, padBottom, padRight)

            val pinMode = ClaudeSessionManager.getInstance(project).pinModeFor(session)
            val cardHeight = JBUI.scale(density.headerHeightPx - 12)
            val pinExtraWidth = if (pinMode != null) 34 else 0
            val minWidth = JBUI.scale((if (showSubtitle) 164 else 116) + pinExtraWidth)
            val maxWidth = JBUI.scale((if (density == HeaderDensity.SPACIOUS) 268 else 242) + pinExtraWidth)
            preferredSize = Dimension(JBUI.scale((if (showSubtitle) 188 else 134) + pinExtraWidth), cardHeight)
            minimumSize = Dimension(minWidth, cardHeight)
            maximumSize = Dimension(maxWidth, cardHeight)

            val dotSize = when (density) {
                HeaderDensity.COMPACT -> 14
                HeaderDensity.COMFORTABLE -> 15
                HeaderDensity.SPACIOUS -> 16
            }
            val dotComponent = object : JComponent() {
                init {
                    preferredSize = Dimension(dotSize, dotSize)
                    minimumSize = Dimension(dotSize, dotSize)
                    maximumSize = Dimension(dotSize, dotSize)
                }

                override fun paintComponent(g: Graphics) {
                    val icon = StatusDotIcon(
                        status = snap.status,
                        exitCode = snap.exitCode,
                        pulsePhase = pulsePhase,
                        sizePx = dotSize,
                        hasBackgroundWork = snap.hasBackgroundWork
                    )
                    icon.paintIcon(this, g, 0, (height - icon.iconHeight) / 2)
                }
            }

            val titleFontSize = when (density) {
                HeaderDensity.COMPACT, HeaderDensity.COMFORTABLE -> UIUtil.FontSize.SMALL
                HeaderDensity.SPACIOUS -> UIUtil.FontSize.NORMAL
            }
            val titleLabel = JBLabel(session.displayTitle).disableHtml().apply {
                val baseFont = UIUtil.getLabelFont(titleFontSize)
                font = if (isActive || snap.status.needsAttention) {
                    baseFont.deriveFont(Font.BOLD)
                } else {
                    baseFont
                }
                foreground = if (snap.status == SessionStatus.EXITED) {
                    SessionStatusStyle.TEXT_SECONDARY
                } else {
                    SessionStatusStyle.TEXT_PRIMARY
                }
            }

            val pinPill = pinMode?.let { mode ->
                PinStatusPill(mode) {
                    showNativeCardContextMenu(session, this@SessionCard)
                }
            }
            val bgPill = snap.backgroundCompactLabel?.let { label ->
                BackgroundWorkPill(label, snap.backgroundTooltipDetail ?: "$label running in background")
            }
            val titleRow = JPanel(BorderLayout(JBUI.scale(5), 0)).apply {
                isOpaque = false
                add(titleLabel, BorderLayout.CENTER)
                if (bgPill != null || pinPill != null) {
                    val badges = JPanel(FlowLayout(FlowLayout.RIGHT, JBUI.scale(4), 0)).apply {
                        isOpaque = false
                        if (bgPill != null) add(bgPill)
                        if (pinPill != null) add(pinPill)
                    }
                    add(badges, BorderLayout.EAST)
                }
            }

            val textStack = JPanel(GridBagLayout()).apply {
                isOpaque = false
                val tc = GridBagConstraints().apply {
                    gridx = 0
                    gridy = 0
                    weightx = 1.0
                    fill = GridBagConstraints.HORIZONTAL
                    anchor = GridBagConstraints.WEST
                }
                add(titleRow, tc)

                if (showSubtitle) {
                    val subFontSize = if (density == HeaderDensity.SPACIOUS) UIUtil.FontSize.SMALL else UIUtil.FontSize.MINI
                    val sub = JBLabel(buildSubtitleText(System.currentTimeMillis())).disableHtml().apply {
                        font = UIUtil.getLabelFont(subFontSize)
                        foreground = when (snap.status) {
                            SessionStatus.WAITING_FOR_ACTION -> SessionStatusStyle.WAITING_COLOR
                            SessionStatus.UNREAD_RESULT -> SessionStatusStyle.UNREAD_COLOR
                            SessionStatus.RUNNING -> SessionStatusStyle.RUNNING_COLOR
                            SessionStatus.EXITED -> if (snap.exitCode != null && snap.exitCode != 0) {
                                SessionStatusStyle.EXITED_ERROR_COLOR
                            } else {
                                SessionStatusStyle.TEXT_SECONDARY
                            }
                            SessionStatus.IDLE -> if (snap.hasBackgroundWork) {
                                SessionStatusStyle.BACKGROUND_WORK_COLOR
                            } else {
                                SessionStatusStyle.TEXT_SECONDARY
                            }
                        }
                    }
                    subtitleLabel = sub
                    val sc = GridBagConstraints().apply {
                        gridx = 0
                        gridy = 1
                        weightx = 1.0
                        fill = GridBagConstraints.HORIZONTAL
                        anchor = GridBagConstraints.WEST
                        insets = JBUI.insetsTop(2)
                    }
                    add(sub, sc)
                } else {
                    subtitleLabel = null
                }
            }

            val actionBtnSize = if (density == HeaderDensity.SPACIOUS) 20 else 18
            restartButton = if (snap.status == SessionStatus.EXITED) {
                CardActionIconButton(
                    kind = CardActionIconButton.Kind.RESTART,
                    sizePx = actionBtnSize,
                    tooltip = "Restart session"
                ) { onRestartSession(session.id) }
            } else {
                null
            }

            closeButton = CardActionIconButton(
                kind = CardActionIconButton.Kind.CLOSE,
                sizePx = actionBtnSize,
                tooltip = "Close session"
            ) { requestClose(session) }.apply {
                isVisible = isActive
            }

            val actionsPanel = JPanel(FlowLayout(FlowLayout.RIGHT, JBUI.scale(2), 0)).apply {
                isOpaque = false
                if (restartButton != null) add(restartButton)
                add(closeButton)
            }

            // Column 0: Status Dot
            add(
                dotComponent,
                GridBagConstraints().apply {
                    gridx = 0
                    gridy = 0
                    weightx = 0.0
                    anchor = GridBagConstraints.CENTER
                    insets = JBUI.insetsRight(8)
                }
            )
            // Column 1: Title + optional Subtitle
            add(
                textStack,
                GridBagConstraints().apply {
                    gridx = 1
                    gridy = 0
                    weightx = 1.0
                    fill = GridBagConstraints.HORIZONTAL
                    anchor = GridBagConstraints.CENTER
                }
            )
            // Column 2: Action buttons
            add(
                actionsPanel,
                GridBagConstraints().apply {
                    gridx = 2
                    gridy = 0
                    weightx = 0.0
                    anchor = GridBagConstraints.CENTER
                    insets = JBUI.insetsLeft(6)
                }
            )

            toolTipText = buildTooltip()

            val mouseHandler = object : MouseAdapter() {
                override fun mouseEntered(e: MouseEvent) {
                    isHovered = true
                    closeButton.isVisible = true
                    repaint()
                }

                override fun mouseExited(e: MouseEvent) {
                    val pt = SwingUtilities.convertPoint(e.component, e.point, this@SessionCard)
                    if (!contains(pt)) {
                        isHovered = false
                        closeButton.isVisible = isActive
                        repaint()
                    }
                }

                override fun mousePressed(e: MouseEvent) {
                    if (e.isPopupTrigger) {
                        showNativeCardContextMenu(session, this@SessionCard)
                    } else if (SwingUtilities.isMiddleMouseButton(e)) {
                        requestClose(session)
                    } else if (SwingUtilities.isLeftMouseButton(e)) {
                        if (e.clickCount == 2) {
                            promptRename(session)
                        } else {
                            onSelectSession(session.id)
                        }
                    }
                }

                override fun mouseReleased(e: MouseEvent) {
                    if (e.isPopupTrigger) {
                        showNativeCardContextMenu(session, this@SessionCard)
                    }
                }
            }

            addMouseListener(mouseHandler)
            textStack.addMouseListener(mouseHandler)
            titleRow.addMouseListener(mouseHandler)
            titleLabel.addMouseListener(mouseHandler)
            dotComponent.addMouseListener(mouseHandler)
            subtitleLabel?.addMouseListener(mouseHandler)
        }

        fun refreshElapsedSubtitle(nowEpochMs: Long) {
            val label = subtitleLabel ?: return
            label.text = buildSubtitleText(nowEpochMs)
        }

        private fun buildSubtitleText(nowEpochMs: Long): String {
            val base = when (snap.status) {
                SessionStatus.WAITING_FOR_ACTION ->
                    snap.statusDetail?.takeIf { it.isNotBlank() }?.let { "Waiting · $it" } ?: "Waiting for action"

                SessionStatus.UNREAD_RESULT ->
                    "Result ready · Click to read"

                SessionStatus.RUNNING ->
                    snap.statusDetail?.takeIf { it.isNotBlank() } ?: "Running..."

                SessionStatus.IDLE -> {
                    val idleText = snap.statusDetail?.takeIf { it.isNotBlank() } ?: "Idle"
                    val bgLabel = snap.backgroundCompactLabel
                    if (bgLabel != null) "$idleText · $bgLabel" else idleText
                }

                SessionStatus.EXITED ->
                    snap.statusDetail?.takeIf { it.isNotBlank() } ?: "Exited"
            }

            val pinTag = ClaudeSessionManager.getInstance(project).pinModeFor(session)
                ?.let { " · ${SessionStatusStyle.pinSubtitleTag(it)}" }
                ?: ""

            if (!showElapsed || snap.status == SessionStatus.EXITED) {
                return "$base$pinTag"
            }

            val elapsed = SessionStatusStyle.formatElapsed(snap.stateEnteredEpochMs, nowEpochMs)
            return "$base$pinTag · $elapsed"
        }

        override fun createToolTip(): javax.swing.JToolTip = super.createToolTip().disableHtml()

        private fun buildTooltip(): String {
            val detail = snap.statusDetail?.takeIf { it.isNotBlank() }?.let { " — $it" } ?: ""
            val pinSuffix = when (ClaudeSessionManager.getInstance(project).pinModeFor(session)) {
                PinMode.ONCE -> " · Pinned for next launch (once)"
                PinMode.PERMANENT -> " · Pinned permanently"
                null -> ""
            }
            val bgSuffix = snap.backgroundTooltipDetail?.let { " · $it" } ?: ""
            return "${session.displayTitle} (${snap.status.displayName}$detail)$bgSuffix$pinSuffix"
        }

        override fun paintComponent(g: Graphics) {
            val g2 = g.create() as Graphics2D
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
                val arc = JBUI.scale(8)
                val pinMode = ClaudeSessionManager.getInstance(project).pinModeFor(session)

                val bgColor = when {
                    isActive -> SessionStatusStyle.PILL_SELECTED_BG
                    isHovered -> SessionStatusStyle.PILL_HOVER_BG
                    else -> SessionStatusStyle.PILL_IDLE_BG
                }
                g2.color = bgColor
                g2.fillRoundRect(0, 0, width - 1, height - 1, arc, arc)

                if (!isActive) {
                    SessionStatusStyle.tintedBackgroundFor(snap.status)?.let { tint ->
                        g2.color = tint
                        g2.fillRoundRect(0, 0, width - 1, height - 1, arc, arc)
                    }
                }

                val borderColor = when {
                    snap.status == SessionStatus.WAITING_FOR_ACTION -> SessionStatusStyle.WAITING_BORDER_COLOR
                    snap.status == SessionStatus.UNREAD_RESULT -> SessionStatusStyle.UNREAD_BORDER_COLOR
                    pinMode == PinMode.ONCE -> SessionStatusStyle.PIN_ONCE_BORDER
                    pinMode == PinMode.PERMANENT -> SessionStatusStyle.PIN_PERMANENT_BORDER
                    isActive -> SessionStatusStyle.CARD_ACTIVE_BORDER
                    else -> SessionStatusStyle.CARD_BORDER
                }
                g2.color = borderColor
                g2.drawRoundRect(0, 0, width - 1, height - 1, arc, arc)

                // Crisp 3px bottom accent bar on the selected session card (Stitch style)
                if (isActive) {
                    val accent = when {
                        snap.status == SessionStatus.WAITING_FOR_ACTION -> SessionStatusStyle.WAITING_COLOR
                        snap.status == SessionStatus.UNREAD_RESULT -> SessionStatusStyle.UNREAD_COLOR
                        pinMode == PinMode.ONCE -> SessionStatusStyle.PIN_ONCE_COLOR
                        else -> SessionStatusStyle.ACTIVE_ACCENT_BAR_COLOR
                    }
                    g2.color = accent
                    val barInset = JBUI.scale(8)
                    val barHeight = JBUI.scale(3)
                    g2.fillRoundRect(
                        barInset,
                        height - barHeight - 1,
                        (width - barInset * 2).coerceAtLeast(10),
                        barHeight,
                        3,
                        3
                    )
                }
            } finally {
                g2.dispose()
            }
            super.paintComponent(g)
        }
    }

    private fun promptRename(session: ClaudeSession) {
        val current = session.customName ?: session.displayTitle
        val updated = Messages.showInputDialog(
            project,
            "Enter a display name for this Claude session (leave blank to reset):",
            "Rename Claude Session",
            null,
            current,
            null
        ) ?: return
        onRenameSession(session.id, updated)
    }

    private fun requestClose(session: ClaudeSession) {
        val settings = ClaudeSessionsSettings.getInstance(project)
        if (settings.confirmCloseRunning && session.status == SessionStatus.RUNNING) {
            val confirm = Messages.showYesNoDialog(
                project,
                "\"${session.displayTitle}\" is currently running. Close and terminate it?",
                "Close Running Claude Session",
                "Close Session",
                "Cancel",
                Messages.getQuestionIcon()
            )
            if (confirm != Messages.YES) return
        }
        onCloseSession(session.id)
    }

    private class CardActionIconButton(
        private val kind: Kind,
        sizePx: Int,
        tooltip: String,
        private val onClick: () -> Unit
    ) : JComponent() {

        enum class Kind { CLOSE, RESTART }

        private var hovered = false

        init {
            val sz = JBUI.scale(sizePx)
            preferredSize = Dimension(sz, sz)
            minimumSize = Dimension(sz, sz)
            maximumSize = Dimension(sz, sz)
            cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
            toolTipText = tooltip

            addMouseListener(object : MouseAdapter() {
                override fun mouseEntered(e: MouseEvent) {
                    hovered = true
                    repaint()
                }

                override fun mouseExited(e: MouseEvent) {
                    hovered = false
                    repaint()
                }

                override fun mousePressed(e: MouseEvent) {
                    if (SwingUtilities.isLeftMouseButton(e)) {
                        e.consume()
                        onClick()
                    }
                }
            })
        }

        override fun paintComponent(g: Graphics) {
            val g2 = g.create() as Graphics2D
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
                g2.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)

                if (hovered) {
                    g2.color = SessionStatusStyle.CLOSE_HOVER_BG
                    val arc = JBUI.scale(6)
                    g2.fillRoundRect(0, 0, width, height, arc, arc)
                }

                g2.color = if (hovered) SessionStatusStyle.TEXT_PRIMARY else SessionStatusStyle.TEXT_SECONDARY
                g2.stroke = BasicStroke(1.75f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)

                val cx = width / 2
                val cy = height / 2
                when (kind) {
                    Kind.CLOSE -> {
                        val r = JBUI.scale(4)
                        g2.drawLine(cx - r, cy - r, cx + r, cy + r)
                        g2.drawLine(cx + r, cy - r, cx - r, cy + r)
                    }

                    Kind.RESTART -> {
                        val r = JBUI.scale(4)
                        g2.drawArc(cx - r, cy - r, r * 2, r * 2, 45, 280)
                        val ax = cx + r
                        val ay = cy - r + 1
                        g2.drawLine(ax, ay, ax - 3, ay)
                        g2.drawLine(ax, ay, ax, ay + 3)
                    }
                }
            } finally {
                g2.dispose()
            }
        }
    }

    private class HeaderPillButton(
        text: String,
        icon: Icon,
        private val isPrimary: Boolean,
        tooltip: String,
        private val onClick: (HeaderPillButton) -> Unit
    ) : JPanel(FlowLayout(FlowLayout.CENTER, JBUI.scale(5), 0)) {

        private var hovered = false
        private val label = JBLabel(text, icon, JBLabel.CENTER).apply {
            font = UIUtil.getLabelFont(UIUtil.FontSize.SMALL).let {
                if (isPrimary) it.deriveFont(Font.BOLD) else it
            }
            foreground = if (isPrimary) Color.WHITE else SessionStatusStyle.TEXT_PRIMARY
        }

        init {
            isOpaque = false
            cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
            border = JBUI.Borders.empty(5, 9, 5, 9)
            toolTipText = tooltip
            add(label)

            val handler = object : MouseAdapter() {
                override fun mouseEntered(e: MouseEvent) {
                    hovered = true
                    repaint()
                }

                override fun mouseExited(e: MouseEvent) {
                    hovered = false
                    repaint()
                }

                override fun mousePressed(e: MouseEvent) {
                    if (SwingUtilities.isLeftMouseButton(e)) {
                        onClick(this@HeaderPillButton)
                    }
                }
            }
            addMouseListener(handler)
            label.addMouseListener(handler)
        }

        fun updateText(newText: String) {
            label.text = newText
            revalidate()
            repaint()
        }

        fun syncTheme() {
            label.foreground = if (isPrimary) Color.WHITE else SessionStatusStyle.TEXT_PRIMARY
            repaint()
        }

        override fun paintComponent(g: Graphics) {
            val g2 = g.create() as Graphics2D
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
                val arc = JBUI.scale(8)
                g2.color = when {
                    isPrimary && hovered -> SessionStatusStyle.PRIMARY_BUTTON_HOVER_BG
                    isPrimary -> SessionStatusStyle.PRIMARY_BUTTON_BG
                    hovered -> SessionStatusStyle.ACTION_BUTTON_HOVER_BG
                    else -> SessionStatusStyle.ACTION_BUTTON_BG
                }
                g2.fillRoundRect(0, 0, width - 1, height - 1, arc, arc)

                if (!isPrimary) {
                    g2.color = SessionStatusStyle.OUTLINE_COLOR
                    g2.drawRoundRect(0, 0, width - 1, height - 1, arc, arc)
                }
            } finally {
                g2.dispose()
            }
            super.paintComponent(g)
        }
    }

    private class StatusSummaryChip(
        private val accentColor: Color,
        tooltip: String,
        private val onClick: () -> Unit
    ) : JPanel(FlowLayout(FlowLayout.CENTER, JBUI.scale(5), 0)) {

        private var hovered = false

        private val dot = object : JComponent() {
            init {
                preferredSize = Dimension(8, 8)
                minimumSize = Dimension(8, 8)
                maximumSize = Dimension(8, 8)
            }

            override fun paintComponent(g: Graphics) {
                val g2 = g.create() as Graphics2D
                try {
                    g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
                    g2.color = accentColor
                    g2.fillOval(0, 0, 8, 8)
                } finally {
                    g2.dispose()
                }
            }
        }

        private val label = JBLabel().apply {
            font = UIUtil.getLabelFont(UIUtil.FontSize.SMALL).deriveFont(Font.BOLD)
            foreground = accentColor
        }

        init {
            isOpaque = false
            cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
            border = JBUI.Borders.empty(5, 8, 5, 8)
            toolTipText = tooltip
            add(dot)
            add(label)

            val handler = object : MouseAdapter() {
                override fun mouseEntered(e: MouseEvent) {
                    hovered = true
                    repaint()
                }

                override fun mouseExited(e: MouseEvent) {
                    hovered = false
                    repaint()
                }

                override fun mousePressed(e: MouseEvent) {
                    if (SwingUtilities.isLeftMouseButton(e)) {
                        onClick()
                    }
                }
            }
            addMouseListener(handler)
            label.addMouseListener(handler)
            dot.addMouseListener(handler)
        }

        fun setText(text: String) {
            label.text = text
            revalidate()
            repaint()
        }

        override fun paintComponent(g: Graphics) {
            val g2 = g.create() as Graphics2D
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
                val arc = JBUI.scale(10)
                val bgAlpha = if (hovered) 46 else 28
                g2.color = Color(accentColor.red, accentColor.green, accentColor.blue, bgAlpha)
                g2.fillRoundRect(0, 0, width - 1, height - 1, arc, arc)
                g2.color = Color(accentColor.red, accentColor.green, accentColor.blue, 140)
                g2.drawRoundRect(0, 0, width - 1, height - 1, arc, arc)
            } finally {
                g2.dispose()
            }
            super.paintComponent(g)
        }
    }

    /**
     * Tactile, UX-friendly pill toggle switch (`Dashboard` label + 32x18 sliding track + thumb).
     */
    private class DashboardToggleSwitch(
        labelText: String,
        tooltip: String,
        private val onToggle: () -> Unit
    ) : JPanel(FlowLayout(FlowLayout.CENTER, JBUI.scale(6), 0)) {

        private var checked = false
        private var hovered = false

        private val textLabel = JBLabel(labelText).apply {
            font = UIUtil.getLabelFont(UIUtil.FontSize.SMALL)
            foreground = SessionStatusStyle.TEXT_PRIMARY
        }

        private val track = object : JComponent() {
            init {
                val w = JBUI.scale(32)
                val h = JBUI.scale(18)
                preferredSize = Dimension(w, h)
                minimumSize = Dimension(w, h)
                maximumSize = Dimension(w, h)
            }

            override fun paintComponent(g: Graphics) {
                val g2 = g.create() as Graphics2D
                try {
                    g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
                    val w = width
                    val h = height
                    g2.color = when {
                        checked && hovered -> SessionStatusStyle.PRIMARY_BUTTON_HOVER_BG
                        checked -> SessionStatusStyle.PRIMARY_BUTTON_BG
                        else -> SessionStatusStyle.TOGGLE_OFF_TRACK
                    }
                    g2.fillRoundRect(0, 0, w, h, h, h)

                    val pad = JBUI.scale(2)
                    val thumb = h - pad * 2
                    val thumbX = if (checked) w - thumb - pad else pad
                    g2.color = SessionStatusStyle.TOGGLE_THUMB
                    g2.fillOval(thumbX, pad, thumb, thumb)
                } finally {
                    g2.dispose()
                }
            }
        }

        init {
            isOpaque = false
            cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
            border = JBUI.Borders.empty(4, 6, 4, 6)
            toolTipText = tooltip
            add(textLabel)
            add(track)

            val handler = object : MouseAdapter() {
                override fun mouseEntered(e: MouseEvent) {
                    hovered = true
                    repaint()
                }

                override fun mouseExited(e: MouseEvent) {
                    hovered = false
                    repaint()
                }

                override fun mousePressed(e: MouseEvent) {
                    if (SwingUtilities.isLeftMouseButton(e)) {
                        onToggle()
                    }
                }
            }
            addMouseListener(handler)
            textLabel.addMouseListener(handler)
            track.addMouseListener(handler)
        }

        fun setChecked(isChecked: Boolean) {
            if (checked != isChecked) {
                checked = isChecked
                textLabel.font = UIUtil.getLabelFont(UIUtil.FontSize.SMALL).let {
                    if (checked) it.deriveFont(Font.BOLD) else it
                }
                repaint()
            }
        }

        fun syncTheme() {
            textLabel.foreground = SessionStatusStyle.TEXT_PRIMARY
            repaint()
        }
    }

    /**
     * Compact teal pill badge on session cards indicating active background monitors, agents,
     * crons, or shell commands while the main Claude thread is Idle (or running).
     */
    internal class BackgroundWorkPill(
        text: String,
        tooltip: String
    ) : JPanel(FlowLayout(FlowLayout.CENTER, JBUI.scale(3), 0)) {
        private val label = JBLabel(text).apply {
            font = UIUtil.getLabelFont(UIUtil.FontSize.MINI).deriveFont(Font.BOLD)
            foreground = SessionStatusStyle.BACKGROUND_WORK_COLOR
        }

        init {
            isOpaque = false
            border = JBUI.Borders.empty(1, 5, 1, 5)
            toolTipText = tooltip
            add(label)
        }

        override fun paintComponent(g: Graphics) {
            val g2 = g.create() as Graphics2D
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
                val arc = JBUI.scale(8)
                g2.color = SessionStatusStyle.BACKGROUND_WORK_BG
                g2.fillRoundRect(0, 0, width - 1, height - 1, arc, arc)
                g2.color = SessionStatusStyle.BACKGROUND_WORK_BORDER
                g2.drawRoundRect(0, 0, width - 1, height - 1, arc, arc)
            } finally {
                g2.dispose()
            }
            super.paintComponent(g)
        }
    }

    /**
     * Crisp, theme-aware pill badge on session cards and dropdown rows showing One-Time (`1×`, amber)
     * vs Permanent (`∞`, blue) pin status at a glance.
     */
    internal class PinStatusPill(
        private val mode: PinMode,
        private val onClick: (() -> Unit)? = null
    ) : JPanel(FlowLayout(FlowLayout.CENTER, JBUI.scale(3), 0)) {

        private val pinGlyph = JBLabel(PinGlyphIcon(mode, sizePx = 12))

        private val label = JBLabel(SessionStatusStyle.pinShortLabel(mode)).apply {
            font = UIUtil.getLabelFont(UIUtil.FontSize.MINI).deriveFont(Font.BOLD)
            foreground = SessionStatusStyle.pinColorFor(mode)
        }

        init {
            isOpaque = false
            border = JBUI.Borders.empty(1, 5, 1, 5)
            toolTipText = SessionStatusStyle.pinDescription(mode)
            add(pinGlyph)
            add(label)

            if (onClick != null) {
                cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
                val clickHandler = object : MouseAdapter() {
                    override fun mousePressed(e: MouseEvent) {
                        if (SwingUtilities.isLeftMouseButton(e)) {
                            e.consume()
                            onClick.invoke()
                        }
                    }
                }
                addMouseListener(clickHandler)
                pinGlyph.addMouseListener(clickHandler)
                label.addMouseListener(clickHandler)
            }
        }

        override fun paintComponent(g: Graphics) {
            val g2 = g.create() as Graphics2D
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
                val arc = JBUI.scale(8)
                g2.color = SessionStatusStyle.pinBackgroundFor(mode)
                g2.fillRoundRect(0, 0, width - 1, height - 1, arc, arc)
                g2.color = SessionStatusStyle.pinBorderFor(mode)
                g2.drawRoundRect(0, 0, width - 1, height - 1, arc, arc)
            } finally {
                g2.dispose()
            }
            super.paintComponent(g)
        }
    }

    /**
     * Rich Light/Dark-aware renderer for the all-sessions count dropdown showing live status dot,
     * session title, active badge, semantic status subtitle, and pin pill (`1×` / `∞`).
     */
    internal class SessionDropdownCellRenderer(
        private val activeSessionId: String?,
        private val pinModeProvider: (ClaudeSession) -> PinMode?,
        private val showElapsed: Boolean,
        private val nowEpochMs: Long
    ) : ListCellRenderer<ClaudeSession> {

        override fun getListCellRendererComponent(
            list: JList<out ClaudeSession>,
            value: ClaudeSession?,
            index: Int,
            isSelected: Boolean,
            cellHasFocus: Boolean
        ): Component {
            val row = JPanel(BorderLayout(JBUI.scale(10), 0)).apply {
                isOpaque = true
                border = JBUI.Borders.empty(8, 12, 8, 12)
                background = if (isSelected) {
                    UIUtil.getListSelectionBackground(true)
                } else {
                    SessionStatusStyle.SURFACE_PANEL_BG
                }
            }
            if (value == null) return row

            val snap = value.stateMachine.snapshot()
            val isActive = value.id == activeSessionId
            val pinMode = pinModeProvider(value)

            val dotLabel = JBLabel(
                StatusDotIcon(
                    status = snap.status,
                    exitCode = snap.exitCode,
                    sizePx = 14,
                    hasBackgroundWork = snap.hasBackgroundWork
                )
            ).apply {
                verticalAlignment = JBLabel.CENTER
            }

            val primaryFg = if (isSelected) UIUtil.getListSelectionForeground(true) else SessionStatusStyle.TEXT_PRIMARY
            val secondaryFg = if (isSelected) {
                UIUtil.getListSelectionForeground(true)
            } else {
                SessionStatusStyle.TEXT_SECONDARY
            }

            val titleLabel = JBLabel(value.displayTitle).disableHtml().apply {
                val baseFont = UIUtil.getLabelFont(UIUtil.FontSize.NORMAL)
                font = if (isActive || snap.status.needsAttention) baseFont.deriveFont(Font.BOLD) else baseFont
                foreground = primaryFg
            }

            val titleLine = JPanel(FlowLayout(FlowLayout.LEFT, JBUI.scale(6), 0)).apply {
                isOpaque = false
                add(titleLabel)
                if (isActive) {
                    add(JBLabel("Active").apply {
                        font = UIUtil.getLabelFont(UIUtil.FontSize.MINI).deriveFont(Font.BOLD)
                        foreground = if (isSelected) primaryFg else SessionStatusStyle.ACTIVE_TAG_FG
                        border = JBUI.Borders.empty(1, 5, 1, 5)
                        isOpaque = !isSelected
                        if (!isSelected) {
                            background = SessionStatusStyle.ACTIVE_TAG_BG
                        }
                    })
                }
            }

            val statusBase = when (snap.status) {
                SessionStatus.WAITING_FOR_ACTION ->
                    snap.statusDetail?.takeIf { it.isNotBlank() }?.let { "Waiting · $it" } ?: "Waiting for action"
                SessionStatus.UNREAD_RESULT ->
                    "Result ready"
                SessionStatus.RUNNING ->
                    snap.statusDetail?.takeIf { it.isNotBlank() } ?: "Running..."
                SessionStatus.IDLE -> {
                    val idleText = snap.statusDetail?.takeIf { it.isNotBlank() } ?: "Idle"
                    val bgLabel = snap.backgroundCompactLabel
                    if (bgLabel != null) "$idleText · $bgLabel" else idleText
                }
                SessionStatus.EXITED ->
                    snap.statusDetail?.takeIf { it.isNotBlank() } ?: "Exited"
            }
            val elapsedPart = if (showElapsed && snap.status != SessionStatus.EXITED) {
                " · ${SessionStatusStyle.formatElapsed(snap.stateEnteredEpochMs, nowEpochMs)}"
            } else {
                ""
            }
            val statusLabel = JBLabel("$statusBase$elapsedPart").disableHtml().apply {
                font = UIUtil.getLabelFont(UIUtil.FontSize.SMALL)
                foreground = if (isSelected) {
                    primaryFg
                } else when (snap.status) {
                    SessionStatus.WAITING_FOR_ACTION -> SessionStatusStyle.WAITING_COLOR
                    SessionStatus.UNREAD_RESULT -> SessionStatusStyle.UNREAD_COLOR
                    SessionStatus.RUNNING -> SessionStatusStyle.RUNNING_COLOR
                    SessionStatus.EXITED -> if (snap.exitCode != null && snap.exitCode != 0) {
                        SessionStatusStyle.EXITED_ERROR_COLOR
                    } else {
                        secondaryFg
                    }
                    SessionStatus.IDLE -> if (snap.hasBackgroundWork) {
                        SessionStatusStyle.BACKGROUND_WORK_COLOR
                    } else {
                        secondaryFg
                    }
                }
            }

            val centerStack = JPanel().apply {
                layout = BoxLayout(this, BoxLayout.Y_AXIS)
                isOpaque = false
                titleLine.alignmentX = Component.LEFT_ALIGNMENT
                statusLabel.alignmentX = Component.LEFT_ALIGNMENT
                add(titleLine)
                add(Box.createVerticalStrut(JBUI.scale(2)))
                add(statusLabel)
            }

            row.add(dotLabel, BorderLayout.WEST)
            row.add(centerStack, BorderLayout.CENTER)
            if (pinMode != null) {
                val rightWrapper = JPanel(GridBagLayout()).apply {
                    isOpaque = false
                    add(PinStatusPill(pinMode))
                }
                row.add(rightWrapper, BorderLayout.EAST)
            }
            return row
        }
    }
}
