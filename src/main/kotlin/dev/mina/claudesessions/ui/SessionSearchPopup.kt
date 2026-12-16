/*
 * Copyright (C) 2026 Mina Fayez
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */
package dev.mina.claudesessions.ui

import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.ui.popup.JBPopup
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.openapi.ui.popup.JBPopupListener
import com.intellij.openapi.ui.popup.LightweightWindowEvent
import com.intellij.openapi.util.text.StringUtil
import com.intellij.util.concurrency.AppExecutorUtil
import com.intellij.ui.SearchTextField
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import dev.mina.claudesessions.search.ClaudeSessionSearchEngine
import dev.mina.claudesessions.settings.ClaudeSessionsSettings
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Component
import java.awt.Cursor
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.Font
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.event.KeyAdapter
import java.awt.event.KeyEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.util.concurrent.CompletableFuture
import java.util.concurrent.atomic.AtomicInteger
import javax.swing.BorderFactory
import javax.swing.Box
import javax.swing.BoxLayout
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.ScrollPaneConstants
import javax.swing.SwingUtilities
import javax.swing.Timer
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener

/**
 * Interactive IntelliJ native popup for searching local Claude Code sessions (live & archived),
 * showing each matching session's title, highlighted keyword match snippet, branch, date, and
 * a one-click Resume button.
 */
object SessionSearchPopup {

    private val logger = Logger.getInstance(SessionSearchPopup::class.java)

    fun show(
        project: Project,
        anchor: JComponent?,
        recentMode: Boolean = false,
        onResumeHit: (ClaudeSessionSearchEngine.SearchHit) -> Unit
    ) {
        val content = SearchPopupContent(project, recentMode, onResumeHit)
        val title = if (recentMode) "Recent Claude Sessions" else "Search Claude Sessions"
        val popup: JBPopup = JBPopupFactory.getInstance()
            .createComponentPopupBuilder(content, content.searchField.textEditor)
            .setTitle(title)
            .setFocusable(true)
            .setRequestFocus(true)
            .setResizable(true)
            .setMovable(true)
            .setCancelOnClickOutside(true)
            .setCancelOnOtherWindowOpen(true)
            .setMinSize(Dimension(JBUI.scale(560), JBUI.scale(340)))
            .createPopup()

        content.bindPopup(popup)

        if (anchor != null && anchor.isShowing) {
            popup.showUnderneathOf(anchor)
        } else {
            popup.showCenteredInCurrentWindow(project)
        }

        content.triggerSearchNow()
    }

    private class SearchPopupContent(
        private val project: Project,
        private val recentMode: Boolean,
        private val onResumeHit: (ClaudeSessionSearchEngine.SearchHit) -> Unit
    ) : JPanel(BorderLayout()) {

        val searchField = SearchTextField(false).apply {
            textEditor.emptyText.text = if (recentMode) {
                "Filter recent sessions by keyword..."
            } else {
                "Search sessions by keyword, phrase, or leave empty for recent..."
            }
        }

        private val scopeCombo = ComboBox(ClaudeSessionSearchEngine.SearchScope.entries.toTypedArray()).apply {
            selectedItem = ClaudeSessionSearchEngine.SearchScope.CURRENT_PROJECT
        }

        private val timeCombo = ComboBox(ClaudeSessionSearchEngine.TimeRange.entries.toTypedArray()).apply {
            selectedItem = ClaudeSessionSearchEngine.TimeRange.ANY
        }

        private val statusLabel = JBLabel("Searching...").apply {
            font = UIUtil.getLabelFont(UIUtil.FontSize.SMALL)
            foreground = SessionStatusStyle.TEXT_SECONDARY
        }

        private val resultsContainer = JPanel().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            isOpaque = false
            border = JBUI.Borders.empty(8, 10, 10, 10)
        }

        private val scrollPane = JBScrollPane(
            resultsContainer,
            ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED,
            ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER
        ).apply {
            border = JBUI.Borders.empty()
            viewport.background = SessionStatusStyle.SURFACE_PANEL_BG
            verticalScrollBar.unitIncrement = 20
        }

        private val searchGeneration = AtomicInteger(0)
        private var currentHits: List<ClaudeSessionSearchEngine.SearchHit> = emptyList()
        private var renderedCards: List<SearchResultCard> = emptyList()
        private var selectedIndex: Int = 0
        private var popupRef: JBPopup? = null

        private val debounceTimer = Timer(180) {
            triggerSearchNow()
        }.apply { isRepeats = false }

        init {
            preferredSize = Dimension(JBUI.scale(680), JBUI.scale(450))
            background = SessionStatusStyle.SURFACE_PANEL_BG

            scopeCombo.setRenderer { _, value, _, isSelected, _ ->
                JBLabel(value?.displayName ?: "").apply {
                    isOpaque = true
                    border = JBUI.Borders.empty(3, 6)
                    background = if (isSelected) UIUtil.getListSelectionBackground(true) else UIUtil.getListBackground()
                    foreground = if (isSelected) UIUtil.getListSelectionForeground(true) else UIUtil.getListForeground()
                }
            }
            timeCombo.setRenderer { _, value, _, isSelected, _ ->
                JBLabel(value?.displayName ?: "").apply {
                    isOpaque = true
                    border = JBUI.Borders.empty(3, 6)
                    background = if (isSelected) UIUtil.getListSelectionBackground(true) else UIUtil.getListBackground()
                    foreground = if (isSelected) UIUtil.getListSelectionForeground(true) else UIUtil.getListForeground()
                }
            }

            val topPanel = JPanel(BorderLayout(0, JBUI.scale(8))).apply {
                isOpaque = true
                background = SessionStatusStyle.HEADER_SURFACE_BG
                border = BorderFactory.createCompoundBorder(
                    BorderFactory.createMatteBorder(0, 0, 1, 0, SessionStatusStyle.DIVIDER_COLOR),
                    JBUI.Borders.empty(10, 12, 10, 12)
                )

                val filtersRow = JPanel(BorderLayout()).apply {
                    isOpaque = false
                    val leftFilters = JPanel(FlowLayout(FlowLayout.LEFT, 6, 0)).apply {
                        isOpaque = false
                        add(JBLabel("Scope:").apply {
                            font = UIUtil.getLabelFont(UIUtil.FontSize.SMALL)
                            foreground = UIUtil.getContextHelpForeground()
                        })
                        add(scopeCombo)
                        add(Box.createHorizontalStrut(JBUI.scale(4)))
                        add(JBLabel("Time:").apply {
                            font = UIUtil.getLabelFont(UIUtil.FontSize.SMALL)
                            foreground = UIUtil.getContextHelpForeground()
                        })
                        add(timeCombo)
                    }
                    add(leftFilters, BorderLayout.WEST)
                    add(statusLabel, BorderLayout.EAST)
                }

                add(searchField, BorderLayout.NORTH)
                add(filtersRow, BorderLayout.SOUTH)
            }

            add(topPanel, BorderLayout.NORTH)
            add(scrollPane, BorderLayout.CENTER)

            searchField.addDocumentListener(object : DocumentListener {
                override fun insertUpdate(e: DocumentEvent?) = scheduleDebouncedSearch()
                override fun removeUpdate(e: DocumentEvent?) = scheduleDebouncedSearch()
                override fun changedUpdate(e: DocumentEvent?) = scheduleDebouncedSearch()
            })

            searchField.textEditor.addKeyListener(object : KeyAdapter() {
                override fun keyPressed(e: KeyEvent) {
                    when (e.keyCode) {
                        KeyEvent.VK_DOWN -> {
                            if (currentHits.isNotEmpty()) {
                                updateSelectedIndex((selectedIndex + 1).coerceAtMost(currentHits.lastIndex))
                                e.consume()
                            }
                        }
                        KeyEvent.VK_UP -> {
                            if (currentHits.isNotEmpty()) {
                                updateSelectedIndex((selectedIndex - 1).coerceAtLeast(0))
                                e.consume()
                            }
                        }
                        KeyEvent.VK_ENTER -> {
                            if (currentHits.isNotEmpty()) {
                                val target = currentHits.getOrNull(selectedIndex) ?: currentHits.first()
                                resumeAndClose(target)
                            }
                        }
                    }
                }
            })

            scopeCombo.addActionListener { triggerSearchNow() }
            timeCombo.addActionListener { triggerSearchNow() }
        }

        fun bindPopup(popup: JBPopup) {
            popupRef = popup
            popup.addListener(object : JBPopupListener {
                override fun onClosed(event: LightweightWindowEvent) {
                    debounceTimer.stop()
                    searchGeneration.incrementAndGet()
                    popupRef = null
                }
            })
        }

        private fun scheduleDebouncedSearch() {
            debounceTimer.restart()
        }

        fun triggerSearchNow() {
            debounceTimer.stop()
            val gen = searchGeneration.incrementAndGet()
            val queryText = searchField.text.trim()
            val scope = (scopeCombo.selectedItem as? ClaudeSessionSearchEngine.SearchScope)
                ?: ClaudeSessionSearchEngine.SearchScope.CURRENT_PROJECT
            val timeRange = (timeCombo.selectedItem as? ClaudeSessionSearchEngine.TimeRange)
                ?: ClaudeSessionSearchEngine.TimeRange.ANY

            statusLabel.text = "Searching..."

            val settings = ClaudeSessionsSettings.getInstance(project)
            val query = ClaudeSessionSearchEngine.SearchQuery(
                text = queryText,
                scope = scope,
                timeRange = timeRange,
                projectBasePath = project.basePath,
                limit = 30,
                recentlyClosedOrder = settings.recentlyClosedTimestamps(),
                recentlyClosedTitles = settings.recentlyClosedTitles()
            )

            CompletableFuture.supplyAsync({
                ClaudeSessionSearchEngine.search(
                    query = query,
                    isCancelled = { searchGeneration.get() != gen || project.isDisposed }
                )
            }, AppExecutorUtil.getAppExecutorService()).whenComplete { hits, error ->
                if (error != null) {
                    logger.warn("Error searching Claude sessions", error)
                }
                if (searchGeneration.get() != gen) return@whenComplete
                val safeHits = hits ?: emptyList()
                SwingUtilities.invokeLater {
                    val activePopup = popupRef
                    if (searchGeneration.get() == gen && !project.isDisposed && (activePopup == null || !activePopup.isDisposed)) {
                        renderHits(safeHits, queryText)
                    }
                }
            }
        }

        private fun renderHits(hits: List<ClaudeSessionSearchEngine.SearchHit>, queryText: String) {
            currentHits = hits
            selectedIndex = 0
            renderedCards = emptyList()
            resultsContainer.removeAll()

            statusLabel.text = when {
                hits.isEmpty() -> "No matching sessions"
                queryText.isEmpty() -> "${hits.size} recent ${if (hits.size == 1) "session" else "sessions"}"
                else -> "${hits.size} matching ${if (hits.size == 1) "session" else "sessions"}"
            }

            if (hits.isEmpty()) {
                val emptyStack = JPanel().apply {
                    layout = BoxLayout(this, BoxLayout.Y_AXIS)
                    isOpaque = false
                    border = JBUI.Borders.empty(24, 12)
                    alignmentX = Component.CENTER_ALIGNMENT

                    val msg = JBLabel(
                        if (queryText.isEmpty()) {
                            "No local Claude sessions found for this scope."
                        } else {
                            "No sessions matched \"$queryText\" in this scope."
                        }
                    ).disableHtml().apply {
                        foreground = UIUtil.getContextHelpForeground()
                        alignmentX = Component.CENTER_ALIGNMENT
                    }
                    add(msg)

                    if (scopeCombo.selectedItem == ClaudeSessionSearchEngine.SearchScope.CURRENT_PROJECT) {
                        add(Box.createVerticalStrut(JBUI.scale(10)))
                        add(JButton("Search Across All Projects").apply {
                            alignmentX = Component.CENTER_ALIGNMENT
                            addActionListener {
                                scopeCombo.selectedItem = ClaudeSessionSearchEngine.SearchScope.ALL_PROJECTS
                            }
                        })
                    }
                }
                resultsContainer.add(emptyStack)
            } else {
                val cards = ArrayList<SearchResultCard>(hits.size)
                for ((idx, hit) in hits.withIndex()) {
                    if (idx > 0) {
                        resultsContainer.add(Box.createVerticalStrut(JBUI.scale(6)))
                    }
                    val card = SearchResultCard(hit) { resumeAndClose(hit) }
                    card.setKeyboardSelected(idx == 0)
                    cards.add(card)
                    resultsContainer.add(card)
                }
                renderedCards = cards
            }

            resultsContainer.add(Box.createVerticalGlue())
            resultsContainer.revalidate()
            resultsContainer.repaint()
            SwingUtilities.invokeLater {
                scrollPane.verticalScrollBar.value = 0
            }
        }

        private fun updateSelectedIndex(newIndex: Int) {
            if (renderedCards.isEmpty()) return
            val clamped = newIndex.coerceIn(0, renderedCards.lastIndex)
            selectedIndex = clamped
            renderedCards.forEachIndexed { idx, card -> card.setKeyboardSelected(idx == clamped) }
            renderedCards[clamped].scrollRectToVisible(renderedCards[clamped].bounds)
        }

        private fun resumeAndClose(hit: ClaudeSessionSearchEngine.SearchHit) {
            popupRef?.cancel()
            onResumeHit(hit)
        }
    }

    private class SearchResultCard(
        private val hit: ClaudeSessionSearchEngine.SearchHit,
        private val onResume: () -> Unit
    ) : JPanel(BorderLayout(JBUI.scale(8), JBUI.scale(4))) {

        private var hovered = false
        private var keyboardSelected = false

        fun setKeyboardSelected(selected: Boolean) {
            if (keyboardSelected != selected) {
                keyboardSelected = selected
                repaint()
            }
        }

        init {
            isOpaque = false
            alignmentX = Component.LEFT_ALIGNMENT
            border = JBUI.Borders.empty(10, 12, 10, 12)
            cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)

            val titleLabel = JBLabel(hit.title).disableHtml().apply {
                font = UIUtil.getLabelFont(UIUtil.FontSize.SMALL).deriveFont(Font.BOLD)
                foreground = SessionStatusStyle.TEXT_PRIMARY
            }

            // Stitch primary blue Resume pill CTA in the top-right header row
            var resumeHovered = false
            val resumePill = object : JPanel(FlowLayout(FlowLayout.CENTER, JBUI.scale(4), 0)) {
                override fun paintComponent(g: Graphics) {
                    val g2 = g.create() as Graphics2D
                    try {
                        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
                        val arc = JBUI.scale(6)
                        g2.color = if (resumeHovered) {
                            SessionStatusStyle.PRIMARY_BUTTON_HOVER_BG
                        } else {
                            SessionStatusStyle.PRIMARY_BUTTON_BG
                        }
                        g2.fillRoundRect(0, 0, width - 1, height - 1, arc, arc)
                    } finally {
                        g2.dispose()
                    }
                    super.paintComponent(g)
                }
            }.apply {
                isOpaque = false
                cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
                border = JBUI.Borders.empty(4, 10, 4, 10)
                toolTipText = "Resume session ${hit.sessionId.take(12)} (--resume)"
                val lbl = JBLabel("Resume").apply {
                    font = UIUtil.getLabelFont(UIUtil.FontSize.MINI).deriveFont(Font.BOLD)
                    foreground = Color.WHITE
                }
                add(lbl)
                val btnMouse = object : MouseAdapter() {
                    override fun mouseEntered(e: MouseEvent) {
                        resumeHovered = true
                        repaint()
                    }

                    override fun mouseExited(e: MouseEvent) {
                        resumeHovered = false
                        repaint()
                    }

                    override fun mousePressed(e: MouseEvent) {
                        if (SwingUtilities.isLeftMouseButton(e)) {
                            e.consume()
                            onResume()
                        }
                    }
                }
                addMouseListener(btnMouse)
                lbl.addMouseListener(btnMouse)
            }

            val topRow = JPanel(BorderLayout(JBUI.scale(10), 0)).apply {
                isOpaque = false
                add(titleLabel, BorderLayout.CENTER)
                add(resumePill, BorderLayout.EAST)
            }

            val childLabels = mutableListOf<JBLabel>(titleLabel)

            val centerStack = JPanel().apply {
                layout = BoxLayout(this, BoxLayout.Y_AXIS)
                isOpaque = false
                topRow.alignmentX = Component.LEFT_ALIGNMENT
                add(topRow)

                val promptPreview = hit.promptPreview
                if (!promptPreview.isNullOrBlank()) {
                    add(Box.createVerticalStrut(JBUI.scale(2)))
                    val previewLabel = JBLabel(promptPreview).disableHtml().apply {
                        font = UIUtil.getLabelFont(UIUtil.FontSize.MINI)
                        foreground = SessionStatusStyle.TEXT_SECONDARY
                        alignmentX = Component.LEFT_ALIGNMENT
                    }
                    childLabels.add(previewLabel)
                    add(previewLabel)
                }

                val snippet = hit.matchedSnippet
                if (!snippet.isNullOrBlank()) {
                    add(Box.createVerticalStrut(JBUI.scale(4)))
                    val snippetLabel = JBLabel(formatHighlightedSnippetHtml(snippet, hit.matchedTerm)).apply {
                        font = UIUtil.getLabelFont(UIUtil.FontSize.MINI)
                        foreground = SessionStatusStyle.TEXT_PRIMARY
                        alignmentX = Component.LEFT_ALIGNMENT
                    }
                    childLabels.add(snippetLabel)
                    add(snippetLabel)
                }

                add(Box.createVerticalStrut(JBUI.scale(6)))
                val metaParts = buildList {
                    add(hit.formattedDate())
                    if (hit.matchCount > 0) add("${hit.matchCount} ${if (hit.matchCount == 1) "hit" else "hits"}")
                    hit.gitBranch?.takeIf { it.isNotBlank() }?.let { add("branch: $it") }
                    add("id: ${hit.sessionId.take(8)}")
                    if (hit.isArchived) add("archived")
                    hit.cwd?.takeIf { it.isNotBlank() }?.let { add(it) }
                }
                val metaLabel = JBLabel(metaParts.joinToString("  ·  ")).disableHtml().apply {
                    font = Font(Font.MONOSPACED, Font.PLAIN, JBUI.scaleFontSize(11f))
                    foreground = SessionStatusStyle.TEXT_SECONDARY
                    alignmentX = Component.LEFT_ALIGNMENT
                }
                childLabels.add(metaLabel)
                add(metaLabel)
            }

            add(centerStack, BorderLayout.CENTER)

            val mouseHandler = object : MouseAdapter() {
                override fun mouseEntered(e: MouseEvent) {
                    hovered = true
                    repaint()
                }

                override fun mouseExited(e: MouseEvent) {
                    val pt = SwingUtilities.convertPoint(e.component, e.point, this@SearchResultCard)
                    if (!contains(pt)) {
                        hovered = false
                        repaint()
                    }
                }

                override fun mouseClicked(e: MouseEvent) {
                    if (SwingUtilities.isLeftMouseButton(e) && e.clickCount == 2) {
                        onResume()
                    }
                }
            }
            addMouseListener(mouseHandler)
            childLabels.forEach { it.addMouseListener(mouseHandler) }
        }

        override fun getMaximumSize(): Dimension {
            val pref = preferredSize
            return Dimension(Int.MAX_VALUE, pref.height)
        }

        override fun paintComponent(g: Graphics) {
            val g2 = g.create() as Graphics2D
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
                val arc = JBUI.scale(8)
                val highlighted = hovered || keyboardSelected
                g2.color = if (highlighted) SessionStatusStyle.PILL_HOVER_BG else SessionStatusStyle.PILL_IDLE_BG
                g2.fillRoundRect(0, 0, width - 1, height - 1, arc, arc)
                g2.color = if (highlighted) SessionStatusStyle.ACTIVE_ACCENT_BAR_COLOR else SessionStatusStyle.CARD_BORDER
                g2.drawRoundRect(0, 0, width - 1, height - 1, arc, arc)
            } finally {
                g2.dispose()
            }
            super.paintComponent(g)
        }
    }

    internal fun formatHighlightedSnippetHtml(snippet: String, matchedTerm: String?): String {
        if (matchedTerm.isNullOrBlank()) {
            return "<html>${StringUtil.escapeXmlEntities(snippet)}</html>"
        }
        val accent = SessionStatusStyle.RUNNING_COLOR
        val accentHex = "#%02X%02X%02X".format(accent.red, accent.green, accent.blue)
        val regex = Regex(Regex.escape(matchedTerm), RegexOption.IGNORE_CASE)
        val sb = StringBuilder(snippet.length + 64)
        sb.append("<html>")
        var cursor = 0
        for (match in regex.findAll(snippet)) {
            if (match.range.first > cursor) {
                sb.append(StringUtil.escapeXmlEntities(snippet.substring(cursor, match.range.first)))
            }
            sb.append("<b style='color:").append(accentHex).append(";'>")
            sb.append(StringUtil.escapeXmlEntities(match.value))
            sb.append("</b>")
            cursor = match.range.last + 1
        }
        if (cursor < snippet.length) {
            sb.append(StringUtil.escapeXmlEntities(snippet.substring(cursor)))
        }
        sb.append("</html>")
        return sb.toString()
    }
}
