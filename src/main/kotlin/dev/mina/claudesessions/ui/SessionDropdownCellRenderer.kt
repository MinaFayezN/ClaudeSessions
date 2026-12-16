/*
 * Copyright (C) 2026 Mina Fayez
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */
package dev.mina.claudesessions.ui

import com.intellij.ui.components.JBLabel
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import dev.mina.claudesessions.model.SessionStatus
import dev.mina.claudesessions.session.ClaudeSession
import dev.mina.claudesessions.settings.PinMode
import java.awt.BorderLayout
import java.awt.Component
import java.awt.FlowLayout
import java.awt.Font
import java.awt.GridBagLayout
import javax.swing.Box
import javax.swing.BoxLayout
import javax.swing.JList
import javax.swing.JPanel
import javax.swing.ListCellRenderer

/**
 * Rich Light/Dark-aware renderer for the all-sessions count dropdown showing live status dot,
 * session title, active badge, semantic status subtitle, and pin pill (`1×` / `∞`).
 */
internal open class SessionDropdownCellRendererBase(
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
