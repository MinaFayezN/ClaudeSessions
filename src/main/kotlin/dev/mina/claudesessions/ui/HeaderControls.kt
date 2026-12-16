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
import dev.mina.claudesessions.settings.PinMode
import java.awt.Color
import java.awt.Cursor
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.Font
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.Icon
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.SwingUtilities

internal class HeaderPillButton(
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
        getAccessibleContext().accessibleName = text.ifBlank { tooltip }
        add(label)

        val handler = object : MouseAdapter() {
            override fun mouseEntered(e: MouseEvent) {
                hovered = true
                repaint()
            }

            override fun mouseExited(e: MouseEvent) {
                val pt = SwingUtilities.convertPoint(e.component, e.point, this@HeaderPillButton)
                if (!contains(pt)) {
                    hovered = false
                    repaint()
                }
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
        getAccessibleContext().accessibleName = newText.ifBlank { toolTipText }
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

internal class StatusSummaryChip(
    private val accentColor: Color,
    tooltip: String,
    private val onClick: () -> Unit
) : JPanel(FlowLayout(FlowLayout.CENTER, JBUI.scale(5), 0)) {

    private var hovered = false

    private val dot = object : JComponent() {
        init {
            val size = JBUI.scale(8)
            preferredSize = Dimension(size, size)
            minimumSize = Dimension(size, size)
            maximumSize = Dimension(size, size)
        }

        override fun paintComponent(g: Graphics) {
            val g2 = g.create() as Graphics2D
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
                g2.color = accentColor
                g2.fillOval(0, 0, width, height)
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
        getAccessibleContext().accessibleName = tooltip
        add(dot)
        add(label)

        val handler = object : MouseAdapter() {
            override fun mouseEntered(e: MouseEvent) {
                hovered = true
                repaint()
            }

            override fun mouseExited(e: MouseEvent) {
                val pt = SwingUtilities.convertPoint(e.component, e.point, this@StatusSummaryChip)
                if (!contains(pt)) {
                    hovered = false
                    repaint()
                }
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
        getAccessibleContext().accessibleName = text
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
internal class DashboardToggleSwitch(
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
        getAccessibleContext().accessibleName = labelText
        add(textLabel)
        add(track)

        val handler = object : MouseAdapter() {
            override fun mouseEntered(e: MouseEvent) {
                hovered = true
                repaint()
            }

            override fun mouseExited(e: MouseEvent) {
                val pt = SwingUtilities.convertPoint(e.component, e.point, this@DashboardToggleSwitch)
                if (!contains(pt)) {
                    hovered = false
                    repaint()
                }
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
    private val label = JBLabel(text).disableHtml().apply {
        font = UIUtil.getLabelFont(UIUtil.FontSize.MINI).deriveFont(Font.BOLD)
        foreground = SessionStatusStyle.BACKGROUND_WORK_COLOR
    }

    init {
        isOpaque = false
        border = JBUI.Borders.empty(1, 5, 1, 5)
        toolTipText = tooltip
        add(label)
    }

    override fun createToolTip(): javax.swing.JToolTip = super.createToolTip().disableHtml()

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
        getAccessibleContext().accessibleName = SessionStatusStyle.pinDescription(mode)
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
