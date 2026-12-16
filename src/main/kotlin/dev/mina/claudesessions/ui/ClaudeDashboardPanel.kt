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
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.util.concurrency.AppExecutorUtil
import com.intellij.ui.components.JBLabel
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import dev.mina.claudesessions.model.SessionStatus
import dev.mina.claudesessions.session.ClaudeSession
import dev.mina.claudesessions.session.ClaudeSessionManager
import dev.mina.claudesessions.usage.ClaudeUsageScanner
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Cursor
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.Font
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.GridLayout
import java.awt.RenderingHints
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.CompletableFuture
import java.util.concurrent.atomic.AtomicBoolean
import javax.swing.BorderFactory
import javax.swing.Box
import javax.swing.BoxLayout
import javax.swing.JButton
import javax.swing.JPanel
import javax.swing.SwingUtilities

/**
 * Collapsible executive dashboard displayed above the session header bar.
 *
 * Surfaces live active session counts, estimated daily & monthly Claude spend from local
 * `~/.claude/projects` transcripts (scanned asynchronously off the EDT), and a one-click
 * focus card for the highest-priority session needing attention.
 */
class ClaudeDashboardPanel(
    private val onJumpToSession: (String) -> Unit,
    private val onHideDashboard: () -> Unit
) : JPanel(BorderLayout()), Disposable {

    private val activeCard = KpiMetricCard("ACTIVE SESSIONS")
    private val dailySpendCard = KpiMetricCard("TODAY'S SPEND (EST.)")
    private val monthlySpendCard = KpiMetricCard("MONTHLY SPEND (EST.)")
    private val focusCard = FocusMetricCard { targetId -> onJumpToSession(targetId) }

    private val refreshButton = JButton(AllIcons.Actions.Refresh).apply {
        toolTipText = "Refresh local Claude usage & spend metrics"
        isFocusPainted = false
        isBorderPainted = false
        isContentAreaFilled = false
        cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
        preferredSize = Dimension(JBUI.scale(22), JBUI.scale(22))
        addActionListener { refreshUsageAsync(force = true) }
    }

    private val hideButton = JButton(AllIcons.Actions.Close).apply {
        toolTipText = "Hide dashboard"
        isFocusPainted = false
        isBorderPainted = false
        isContentAreaFilled = false
        cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
        preferredSize = Dimension(JBUI.scale(22), JBUI.scale(22))
        addActionListener { onHideDashboard() }
    }

    private val scanning = AtomicBoolean(false)

    @Volatile
    private var lastUsageSnapshot: ClaudeUsageScanner.UsageSnapshot? = null

    @Volatile
    private var isDisposed = false

    init {
        isOpaque = true
        background = SessionStatusStyle.HEADER_SURFACE_BG
        border = BorderFactory.createCompoundBorder(
            BorderFactory.createMatteBorder(0, 0, 1, 0, SessionStatusStyle.DIVIDER_COLOR),
            JBUI.Borders.empty(8, 12, 10, 12)
        )

        val topBar = JPanel(BorderLayout()).apply {
            isOpaque = false
            border = JBUI.Borders.emptyBottom(6)

            val titleGroup = JPanel(FlowLayout(FlowLayout.LEFT, 8, 0)).apply {
                isOpaque = false
                add(JBLabel("CLAUDE SESSIONS DASHBOARD").apply {
                    font = UIUtil.getLabelFont(UIUtil.FontSize.MINI).deriveFont(Font.BOLD)
                    foreground = SessionStatusStyle.TEXT_SECONDARY
                })
                add(JBLabel("Local ~/.claude usage estimates").apply {
                    font = UIUtil.getLabelFont(UIUtil.FontSize.MINI)
                    foreground = SessionStatusStyle.TEXT_SECONDARY
                })
            }

            val actions = JPanel(FlowLayout(FlowLayout.RIGHT, 2, 0)).apply {
                isOpaque = false
                add(refreshButton)
                add(hideButton)
            }

            add(titleGroup, BorderLayout.WEST)
            add(actions, BorderLayout.EAST)
        }

        val grid = JPanel(GridLayout(1, 4, JBUI.scale(10), 0)).apply {
            isOpaque = false
            add(activeCard)
            add(dailySpendCard)
            add(monthlySpendCard)
            add(focusCard)
        }

        add(topBar, BorderLayout.NORTH)
        add(grid, BorderLayout.CENTER)

        dailySpendCard.setMetric("...", "Scanning local logs...", SessionStatusStyle.TEXT_PRIMARY)
        monthlySpendCard.setMetric("...", "Scanning local logs...", SessionStatusStyle.TEXT_PRIMARY)
    }

    fun syncTheme() {
        if (isDisposed) return
        background = SessionStatusStyle.HEADER_SURFACE_BG
        border = BorderFactory.createCompoundBorder(
            BorderFactory.createMatteBorder(0, 0, 1, 0, SessionStatusStyle.DIVIDER_COLOR),
            JBUI.Borders.empty(8, 12, 10, 12)
        )
        revalidate()
        repaint()
    }

    fun updateState(
        sessions: List<ClaudeSession>,
        summary: ClaudeSessionManager.AttentionSummary,
        nextAttention: ClaudeSession?
    ) {
        if (isDisposed) return

        val total = sessions.size
        val activeBreakdown = buildList {
            if (summary.runningCount > 0) add("${summary.runningCount} running")
            if (summary.waitingCount > 0) add("${summary.waitingCount} waiting")
            if (summary.unreadCount > 0) add("${summary.unreadCount} ready")
            val idleCount = sessions.count { it.status == SessionStatus.IDLE }
            if (idleCount > 0) add("$idleCount idle")
            if (summary.backgroundWorkSessionsCount > 0) add("${summary.backgroundWorkSessionsCount} bg")
            if (summary.exitedCount > 0) add("${summary.exitedCount} exited")
        }.joinToString(" · ").ifEmpty { "No open sessions" }

        val activeAccent = when {
            summary.waitingCount > 0 -> SessionStatusStyle.WAITING_COLOR
            summary.unreadCount > 0 -> SessionStatusStyle.UNREAD_COLOR
            summary.runningCount > 0 -> SessionStatusStyle.RUNNING_COLOR
            else -> SessionStatusStyle.TEXT_PRIMARY
        }
        activeCard.setMetric(total.toString(), activeBreakdown, activeAccent)

        focusCard.updateFocus(nextAttention, summary.runningCount)

        if (isVisible) {
            refreshUsageAsync(force = false)
        }
    }

    fun refreshUsageAsync(force: Boolean) {
        if (isDisposed) return
        val existing = lastUsageSnapshot
        val now = System.currentTimeMillis()
        if (!force && existing != null && (now - existing.scannedAtEpochMs) < USAGE_CACHE_TTL_MS) {
            applyUsageSnapshot(existing)
            return
        }
        if (!scanning.compareAndSet(false, true)) return

        CompletableFuture.supplyAsync({
            ClaudeUsageScanner.scan()
        }, AppExecutorUtil.getAppExecutorService()).whenComplete { snapshot, error ->
            scanning.set(false)
            if (isDisposed) return@whenComplete
            val updateUi = {
                if (!isDisposed) {
                    if (error != null || snapshot == null) {
                        dailySpendCard.setMetric("—", "Unable to read local logs", SessionStatusStyle.TEXT_SECONDARY)
                        monthlySpendCard.setMetric("—", "Unable to read local logs", SessionStatusStyle.TEXT_SECONDARY)
                    } else {
                        lastUsageSnapshot = snapshot
                        applyUsageSnapshot(snapshot)
                    }
                }
            }
            val app = ApplicationManager.getApplication()
            when {
                app != null && app.isDispatchThread -> updateUi()
                app != null -> app.invokeLater(updateUi)
                SwingUtilities.isEventDispatchThread() -> updateUi()
                else -> SwingUtilities.invokeLater(updateUi)
            }
        }
    }

    internal fun applyUsageSnapshot(snapshot: ClaudeUsageScanner.UsageSnapshot) {
        if (isDisposed) return
        if (!snapshot.dataAvailable) {
            dailySpendCard.setMetric("$0.00", "No local ~/.claude logs yet", SessionStatusStyle.TEXT_SECONDARY)
            monthlySpendCard.setMetric("$0.00", "No local ~/.claude logs yet", SessionStatusStyle.TEXT_SECONDARY)
            return
        }

        val todayDetail = "${ClaudeUsageScanner.formatTokens(snapshot.todayTokens)} · ${snapshot.todaySessions} ${pluralize(snapshot.todaySessions, "session")}"
        dailySpendCard.setMetric(
            ClaudeUsageScanner.formatUsd(snapshot.todayCostUsd),
            todayDetail,
            SessionStatusStyle.TEXT_PRIMARY
        )

        val monthLabel = snapshot.yearMonth.format(MONTH_FORMATTER).uppercase(Locale.US)
        monthlySpendCard.setTitle("MONTHLY SPEND ($monthLabel)")
        val dayOfMonth = LocalDate.now().dayOfMonth.coerceAtLeast(1)
        val avgPerDay = snapshot.monthCostUsd / dayOfMonth
        val monthDetail = "${ClaudeUsageScanner.formatTokens(snapshot.monthTokens)} · ~${ClaudeUsageScanner.formatUsd(avgPerDay)}/day"
        monthlySpendCard.setMetric(
            ClaudeUsageScanner.formatUsd(snapshot.monthCostUsd),
            monthDetail,
            SessionStatusStyle.TEXT_PRIMARY
        )
    }

    override fun dispose() {
        isDisposed = true
    }

    private class KpiMetricCard(initialTitle: String) : JPanel() {

        private val titleLabel = JBLabel(initialTitle).apply {
            font = UIUtil.getLabelFont(UIUtil.FontSize.MINI).deriveFont(Font.BOLD)
            foreground = SessionStatusStyle.TEXT_SECONDARY
            alignmentX = LEFT_ALIGNMENT
        }

        private val valueLabel = JBLabel("0").apply {
            font = UIUtil.getLabelFont().deriveFont(Font.BOLD, JBUI.scaleFontSize(17f).toFloat())
            foreground = SessionStatusStyle.TEXT_PRIMARY
            alignmentX = LEFT_ALIGNMENT
        }

        private val subtitleLabel = JBLabel(" ").apply {
            font = UIUtil.getLabelFont(UIUtil.FontSize.MINI)
            foreground = SessionStatusStyle.TEXT_SECONDARY
            alignmentX = LEFT_ALIGNMENT
        }

        init {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            isOpaque = false
            border = JBUI.Borders.empty(8, 12, 8, 12)
            val metricRow = JPanel(FlowLayout(FlowLayout.LEFT, JBUI.scale(8), 0)).apply {
                isOpaque = false
                alignmentX = LEFT_ALIGNMENT
                add(valueLabel)
                add(subtitleLabel)
            }
            add(titleLabel)
            add(Box.createVerticalStrut(JBUI.scale(3)))
            add(metricRow)
        }

        fun setTitle(title: String) {
            titleLabel.text = title
        }

        fun setMetric(value: String, subtitle: String, valueColor: Color) {
            valueLabel.text = value
            valueLabel.foreground = valueColor
            subtitleLabel.text = subtitle
            subtitleLabel.toolTipText = subtitle
        }

        override fun paintComponent(g: Graphics) {
            val g2 = g.create() as Graphics2D
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
                val arc = JBUI.scale(8)
                g2.color = SessionStatusStyle.PILL_IDLE_BG
                g2.fillRoundRect(0, 0, width - 1, height - 1, arc, arc)
                g2.color = SessionStatusStyle.CARD_BORDER
                g2.drawRoundRect(0, 0, width - 1, height - 1, arc, arc)
            } finally {
                g2.dispose()
            }
            super.paintComponent(g)
        }
    }

    private class FocusMetricCard(
        private val onJump: (String) -> Unit
    ) : JPanel() {

        private var targetSessionId: String? = null
        private var accentBorder: Color? = null

        private val titleLabel = JBLabel("NEXT ATTENTION").apply {
            font = UIUtil.getLabelFont(UIUtil.FontSize.MINI).deriveFont(Font.BOLD)
            foreground = SessionStatusStyle.TEXT_SECONDARY
            alignmentX = LEFT_ALIGNMENT
        }

        private val headlineLabel = JBLabel("All caught up").disableHtml().apply {
            font = UIUtil.getLabelFont(UIUtil.FontSize.NORMAL).deriveFont(Font.BOLD)
            foreground = SessionStatusStyle.TEXT_PRIMARY
            alignmentX = LEFT_ALIGNMENT
        }

        private val detailLabel = JBLabel("No sessions waiting").disableHtml().apply {
            font = UIUtil.getLabelFont(UIUtil.FontSize.MINI)
            foreground = SessionStatusStyle.TEXT_SECONDARY
            alignmentX = LEFT_ALIGNMENT
        }

        override fun createToolTip(): javax.swing.JToolTip = super.createToolTip().disableHtml()

        init {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            isOpaque = false
            border = JBUI.Borders.empty(9, 12, 9, 12)
            add(titleLabel)
            add(Box.createVerticalStrut(JBUI.scale(4)))
            add(headlineLabel)
            add(Box.createVerticalStrut(JBUI.scale(3)))
            add(detailLabel)

            addMouseListener(object : MouseAdapter() {
                override fun mousePressed(e: MouseEvent) {
                    val id = targetSessionId ?: return
                    if (SwingUtilities.isLeftMouseButton(e)) {
                        onJump(id)
                    }
                }
            })
        }

        fun updateFocus(nextAttention: ClaudeSession?, runningCount: Int) {
            if (nextAttention != null) {
                val snap = nextAttention.stateMachine.snapshot()
                targetSessionId = nextAttention.id
                cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
                val color = SessionStatusStyle.colorFor(snap.status, snap.exitCode)
                accentBorder = color
                headlineLabel.text = "${nextAttention.displayTitle} →"
                headlineLabel.foreground = color
                val detail = snap.statusDetail?.takeIf { it.isNotBlank() } ?: snap.status.displayName
                detailLabel.text = "${snap.status.displayName} · $detail"
                toolTipText = "Click to jump to ${nextAttention.displayTitle}"
            } else {
                targetSessionId = null
                cursor = Cursor.getDefaultCursor()
                accentBorder = null
                headlineLabel.text = if (runningCount > 0) "$runningCount running" else "All caught up"
                headlineLabel.foreground = if (runningCount > 0) {
                    SessionStatusStyle.RUNNING_COLOR
                } else {
                    SessionStatusStyle.TEXT_PRIMARY
                }
                detailLabel.text = if (runningCount > 0) "Working in background" else "No sessions waiting"
                toolTipText = null
            }
            repaint()
        }

        override fun paintComponent(g: Graphics) {
            val g2 = g.create() as Graphics2D
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
                val arc = JBUI.scale(8)
                g2.color = SessionStatusStyle.PILL_IDLE_BG
                g2.fillRoundRect(0, 0, width - 1, height - 1, arc, arc)
                accentBorder?.let { accent ->
                    g2.color = Color(accent.red, accent.green, accent.blue, 20)
                    g2.fillRoundRect(0, 0, width - 1, height - 1, arc, arc)
                }
                g2.color = accentBorder ?: SessionStatusStyle.CARD_BORDER
                g2.drawRoundRect(0, 0, width - 1, height - 1, arc, arc)
            } finally {
                g2.dispose()
            }
            super.paintComponent(g)
        }
    }

    companion object {
        private const val USAGE_CACHE_TTL_MS = 60_000L
        private val MONTH_FORMATTER = DateTimeFormatter.ofPattern("MMM yyyy", Locale.US)

        private fun pluralize(count: Int, singular: String): String {
            return if (count == 1) singular else "${singular}s"
        }
    }
}
