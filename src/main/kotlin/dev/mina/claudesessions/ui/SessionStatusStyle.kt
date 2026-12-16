/*
 * Copyright (C) 2026 Mina Fayez
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */
package dev.mina.claudesessions.ui

import com.intellij.openapi.util.IconLoader
import com.intellij.ui.JBColor
import dev.mina.claudesessions.model.SessionStatus
import dev.mina.claudesessions.settings.PinMode
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Component
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import javax.swing.Icon
import javax.swing.JComponent
import kotlin.math.sin

/**
 * Disables Swing's automatic `<html>...` parsing on plain-text components rendering untrusted
 * dynamic strings (OSC titles, hook details, transcript metadata, error messages).
 */
fun <T : JComponent> T.disableHtml(): T = apply {
    putClientProperty("html.disable", true)
}

/**
 * Exact Stitch Design System (`Claude Sessions — Design System`) color tokens and vector icons
 * calibrated for both Light and Dark IntelliJ IDEA / Android Studio Islands themes.
 */
object SessionStatusStyle {

    val BASE_TOOL_WINDOW_ICON: Icon =
        IconLoader.getIcon("/icons/claudeToolWindow.svg", SessionStatusStyle::class.java)
    val WAITING_TOOL_WINDOW_ICON: Icon =
        IconLoader.getIcon("/icons/claudeToolWindow_waiting.svg", SessionStatusStyle::class.java)
    val UNREAD_TOOL_WINDOW_ICON: Icon =
        IconLoader.getIcon("/icons/claudeToolWindow_unread.svg", SessionStatusStyle::class.java)
    val RUNNING_TOOL_WINDOW_ICON: Icon =
        IconLoader.getIcon("/icons/claudeToolWindow_running.svg", SessionStatusStyle::class.java)

    // Stitch semantic status tokens (exact Light / Dark hexes)
    val WAITING_COLOR: Color = JBColor(Color(0xD97706), Color(0xF2A93B))
    val UNREAD_COLOR: Color = JBColor(Color(0x2E8540), Color(0x57AB5A))
    val RUNNING_COLOR: Color = JBColor(Color(0x3574F0), Color(0x548AF7))
    val IDLE_COLOR: Color = JBColor(Color(0x8C919B), Color(0x6F737A))
    val BACKGROUND_WORK_COLOR: Color = JBColor(Color(0x0D9488), Color(0x2DD4BF))
    val BACKGROUND_WORK_BG: Color = JBColor(Color(0x0D, 0x94, 0x88, 24), Color(0x2D, 0xD4, 0xBF, 36))
    val BACKGROUND_WORK_BORDER: Color = JBColor(Color(0x0D, 0x94, 0x88, 130), Color(0x2D, 0xD4, 0xBF, 145))
    val EXITED_OK_COLOR: Color = JBColor(Color(0x8C919B), Color(0x6F737A))
    val EXITED_ERROR_COLOR: Color = JBColor(Color(0xC93C37), Color(0xE06C75))

    val WAITING_BORDER_COLOR: Color = JBColor(Color(0xD97706), Color(0xF2A93B))
    val UNREAD_BORDER_COLOR: Color = JBColor(Color(0x2E8540), Color(0x57AB5A))
    val ACTIVE_ACCENT_BAR_COLOR: Color = JBColor(Color(0x3574F0), Color(0x548AF7))

    // Stitch typography color tokens (dynamic JBColor — never frozen UIUtil snapshots)
    val TEXT_PRIMARY: Color = JBColor(Color(0x1E1F22), Color(0xDFE1E5))
    val TEXT_SECONDARY: Color = JBColor(Color(0x5A5D66), Color(0x9DA0A8))

    // Stitch surface & card elevation tokens (exact Light / Dark hexes)
    val SURFACE_PANEL_BG: Color = JBColor(Color(0xFFFFFF), Color(0x1E1F22))
    val HEADER_SURFACE_BG: Color = JBColor(Color(0xF2F3F5), Color(0x232529))
    val PILL_IDLE_BG: Color = JBColor(Color(0xF7F8FA), Color(0x27292E))
    val PILL_HOVER_BG: Color = JBColor(Color(0xE9ECF2), Color(0x2E323B))
    val PILL_SELECTED_BG: Color = JBColor(Color(0xFFFFFF), Color(0x343844))
    val CARD_BORDER: Color = JBColor(Color(0xD3D5DB), Color(0x393B40))
    val CARD_ACTIVE_BORDER: Color = JBColor(Color(0xB8C0CE), Color(0x4E5157))
    val DIVIDER_COLOR: Color = JBColor(Color(0xEBECF0), Color(0x2B2D30))

    // Stitch context menu tokens
    val MENU_SURFACE_BG: Color = HEADER_SURFACE_BG
    val MENU_HOVER_ROW_BG: Color = PILL_HOVER_BG
    val MENU_SELECTED_ROW_BG: Color = PILL_SELECTED_BG
    val CHECKMARK_COLOR: Color = JBColor(Color(0x3574F0), Color(0x548AF7))

    val ACTION_BUTTON_BG: Color = PILL_IDLE_BG
    val ACTION_BUTTON_HOVER_BG: Color = PILL_HOVER_BG
    val OUTLINE_COLOR: Color = CARD_BORDER
    val PRIMARY_BUTTON_BG: Color = JBColor(Color(0x3574F0), Color(0x3574F0))
    val PRIMARY_BUTTON_HOVER_BG: Color = JBColor(Color(0x3068D8), Color(0x4682F5))
    val CLOSE_HOVER_BG: Color = JBColor(Color(0, 0, 0, 22), Color(255, 255, 255, 32))
    val TOGGLE_OFF_TRACK: Color = JBColor(Color(0xC5CAD4), Color(0x4A4E58))
    val TOGGLE_THUMB: Color = JBColor(Color(0xFFFFFF), Color(0xF5F7FA))

    // Stitch pin badge & card border tokens (Once = amber, Permanent = primary blue)
    val PIN_ONCE_COLOR: Color = WAITING_COLOR
    val PIN_ONCE_BG: Color = JBColor(Color(0xD9, 0x77, 0x06, 26), Color(0xF2, 0xA9, 0x3B, 36))
    val PIN_ONCE_BORDER: Color = JBColor(Color(0xD9, 0x77, 0x06, 185), Color(0xF2, 0xA9, 0x3B, 195))

    val PIN_PERMANENT_COLOR: Color = RUNNING_COLOR
    val PIN_PERMANENT_BG: Color = JBColor(Color(0x35, 0x74, 0xF0, 24), Color(0x54, 0x8A, 0xF7, 36))
    val PIN_PERMANENT_BORDER: Color = JBColor(Color(0x35, 0x74, 0xF0, 178), Color(0x54, 0x8A, 0xF7, 178))

    // Dropdown active pill tokens
    val ACTIVE_TAG_BG: Color = JBColor(Color(0x35, 0x74, 0xF0, 26), Color(0x54, 0x8A, 0xF7, 42))
    val ACTIVE_TAG_FG: Color = JBColor(Color(0x3574F0), Color(0x7AA6FF))

    fun pinColorFor(mode: PinMode): Color = when (mode) {
        PinMode.ONCE -> PIN_ONCE_COLOR
        PinMode.PERMANENT -> PIN_PERMANENT_COLOR
    }

    fun pinBackgroundFor(mode: PinMode): Color = when (mode) {
        PinMode.ONCE -> PIN_ONCE_BG
        PinMode.PERMANENT -> PIN_PERMANENT_BG
    }

    fun pinBorderFor(mode: PinMode): Color = when (mode) {
        PinMode.ONCE -> PIN_ONCE_BORDER
        PinMode.PERMANENT -> PIN_PERMANENT_BORDER
    }

    fun pinShortLabel(mode: PinMode): String = when (mode) {
        PinMode.ONCE -> "1×"
        PinMode.PERMANENT -> "∞"
    }

    fun pinSubtitleTag(mode: PinMode): String = when (mode) {
        PinMode.ONCE -> "Once"
        PinMode.PERMANENT -> "Pinned"
    }

    fun pinDescription(mode: PinMode): String = when (mode) {
        PinMode.ONCE -> "Pinned for next launch (one-time)"
        PinMode.PERMANENT -> "Pinned permanently (opens on every launch)"
    }

    fun colorFor(status: SessionStatus, exitCode: Int? = null): Color = when (status) {
        SessionStatus.WAITING_FOR_ACTION -> WAITING_COLOR
        SessionStatus.UNREAD_RESULT -> UNREAD_COLOR
        SessionStatus.RUNNING -> RUNNING_COLOR
        SessionStatus.IDLE -> IDLE_COLOR
        SessionStatus.EXITED -> if (exitCode != null && exitCode != 0) EXITED_ERROR_COLOR else EXITED_OK_COLOR
    }

    fun tintedBackgroundFor(status: SessionStatus): Color? {
        val base = when (status) {
            SessionStatus.WAITING_FOR_ACTION -> WAITING_COLOR
            SessionStatus.UNREAD_RESULT -> UNREAD_COLOR
            else -> return null
        }
        val alpha = if (JBColor.isBright()) 20 else 24
        return Color(base.red, base.green, base.blue, alpha)
    }

    fun badgeIconFor(highestStatus: SessionStatus?, enabled: Boolean = true): Icon {
        if (!enabled || highestStatus == null) {
            return BASE_TOOL_WINDOW_ICON
        }
        return when (highestStatus) {
            SessionStatus.WAITING_FOR_ACTION -> WAITING_TOOL_WINDOW_ICON
            SessionStatus.UNREAD_RESULT -> UNREAD_TOOL_WINDOW_ICON
            SessionStatus.RUNNING -> RUNNING_TOOL_WINDOW_ICON
            SessionStatus.IDLE, SessionStatus.EXITED -> BASE_TOOL_WINDOW_ICON
        }
    }

    fun formatElapsed(sinceEpochMs: Long, nowEpochMs: Long = System.currentTimeMillis()): String {
        val seconds = ((nowEpochMs - sinceEpochMs) / 1000L).coerceAtLeast(0L)
        return when {
            seconds < 5L -> "now"
            seconds < 60L -> "${seconds}s"
            seconds < 3600L -> "${seconds / 60L}m"
            else -> "${seconds / 3600L}h ${(seconds % 3600L) / 60L}m"
        }
    }
}

/**
 * Crisp 16x16 anti-aliased status circle rendered inside session cards and popup switchers.
 */
class StatusDotIcon(
    private val status: SessionStatus,
    private val exitCode: Int? = null,
    private val pulsePhase: Double = 0.0,
    private val sizePx: Int = 16,
    private val hasBackgroundWork: Boolean = false
) : Icon {

    override fun getIconWidth(): Int = sizePx
    override fun getIconHeight(): Int = sizePx

    override fun paintIcon(c: Component?, g: Graphics, x: Int, y: Int) {
        val g2 = g.create() as Graphics2D
        try {
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            val baseColor = SessionStatusStyle.colorFor(status, exitCode)
            val innerSize = (sizePx * 0.625).toInt().coerceAtLeast(8)
            val inset = (sizePx - innerSize) / 2

            when (status) {
                SessionStatus.RUNNING -> {
                    val alpha = (0.22 + 0.42 * (0.5 + 0.5 * sin(pulsePhase))).toFloat()
                    g2.color = Color(baseColor.red, baseColor.green, baseColor.blue, (alpha * 255).toInt())
                    g2.fillOval(x, y, sizePx, sizePx)
                    g2.color = baseColor
                    g2.fillOval(x + inset, y + inset, innerSize, innerSize)
                }

                SessionStatus.WAITING_FOR_ACTION -> {
                    g2.color = Color(baseColor.red, baseColor.green, baseColor.blue, 74)
                    g2.fillOval(x, y, sizePx, sizePx)
                    g2.color = baseColor
                    g2.fillOval(x + inset, y + inset, innerSize, innerSize)
                }

                SessionStatus.UNREAD_RESULT -> {
                    g2.color = Color(baseColor.red, baseColor.green, baseColor.blue, 60)
                    g2.fillOval(x, y, sizePx, sizePx)
                    g2.color = baseColor
                    g2.fillOval(x + inset, y + inset, innerSize, innerSize)
                }

                SessionStatus.IDLE -> {
                    if (hasBackgroundWork) {
                        val bg = SessionStatusStyle.BACKGROUND_WORK_COLOR
                        val alpha = (0.24 + 0.38 * (0.5 + 0.5 * sin(pulsePhase))).toFloat()
                        g2.color = Color(bg.red, bg.green, bg.blue, (alpha * 255).toInt())
                        g2.fillOval(x, y, sizePx, sizePx)
                        g2.color = bg
                        g2.stroke = BasicStroke(1.5f)
                        g2.drawOval(x + 1, y + 1, sizePx - 2, sizePx - 2)
                    }
                    g2.color = baseColor
                    g2.fillOval(x + inset, y + inset, innerSize, innerSize)
                }

                SessionStatus.EXITED -> {
                    g2.color = baseColor
                    g2.stroke = BasicStroke(1.8f)
                    g2.drawOval(x + inset, y + inset, innerSize, innerSize)
                }
            }
        } finally {
            g2.dispose()
        }
    }
}

/**
 * Vector pushpin icon matching Stitch's hollow amber (Pin Once) and filled blue (Pin Permanently)
 * icons used inside both the tab header pills and the tab context menu.
 */
class PinGlyphIcon(
    private val mode: PinMode,
    private val sizePx: Int = 14
) : Icon {

    override fun getIconWidth(): Int = sizePx
    override fun getIconHeight(): Int = sizePx

    override fun paintIcon(c: Component?, g: Graphics, x: Int, y: Int) {
        val g2 = g.create() as Graphics2D
        try {
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g2.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)
            g2.color = SessionStatusStyle.pinColorFor(mode)

            val cx = x + sizePx / 2
            val headR = (sizePx * 0.24).toInt().coerceAtLeast(2)
            val headTop = y + (sizePx * 0.12).toInt().coerceAtLeast(1)
            val pinBottom = y + sizePx - (sizePx * 0.12).toInt().coerceAtLeast(1)
            val collarY = headTop + headR * 2 + 1

            if (mode == PinMode.PERMANENT) {
                g2.fillOval(cx - headR, headTop, headR * 2, headR * 2)
                g2.stroke = BasicStroke(1.6f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
                g2.drawLine(cx - headR - 1, collarY, cx + headR + 1, collarY)
            } else {
                g2.stroke = BasicStroke(1.4f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
                g2.drawOval(cx - headR, headTop, headR * 2, headR * 2)
                g2.drawLine(cx - headR, collarY, cx + headR, collarY)
            }
            g2.stroke = BasicStroke(1.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
            g2.drawLine(cx, collarY, cx, pinBottom)
        } finally {
            g2.dispose()
        }
    }
}

/**
 * Vector unpin icon (crossed-out pushpin) matching Stitch's `keep_off` menu icon.
 */
class UnpinGlyphIcon(
    private val colorProvider: () -> Color = { SessionStatusStyle.TEXT_SECONDARY },
    private val sizePx: Int = 14
) : Icon {

    override fun getIconWidth(): Int = sizePx
    override fun getIconHeight(): Int = sizePx

    override fun paintIcon(c: Component?, g: Graphics, x: Int, y: Int) {
        val g2 = g.create() as Graphics2D
        try {
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g2.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)
            g2.color = colorProvider()
            g2.stroke = BasicStroke(1.35f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)

            val cx = x + sizePx / 2
            val headR = (sizePx * 0.22).toInt().coerceAtLeast(2)
            val headTop = y + 2
            g2.drawOval(cx - headR, headTop, headR * 2, headR * 2)
            g2.drawLine(cx, headTop + headR * 2, cx, y + sizePx - 2)
            // Diagonal slash
            g2.drawLine(x + 2, y + 2, x + sizePx - 2, y + sizePx - 2)
        } finally {
            g2.dispose()
        }
    }
}

/**
 * Crisp blue vector checkmark icon matching Stitch's active pin menu row indicator.
 */
class CheckmarkGlyphIcon(
    private val colorProvider: () -> Color = { SessionStatusStyle.CHECKMARK_COLOR },
    private val sizePx: Int = 14
) : Icon {

    override fun getIconWidth(): Int = sizePx
    override fun getIconHeight(): Int = sizePx

    override fun paintIcon(c: Component?, g: Graphics, x: Int, y: Int) {
        val g2 = g.create() as Graphics2D
        try {
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g2.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)
            g2.color = colorProvider()
            g2.stroke = BasicStroke(1.9f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
            val x1 = x + (sizePx * 0.18).toInt()
            val y1 = y + (sizePx * 0.54).toInt()
            val x2 = x + (sizePx * 0.42).toInt()
            val y2 = y + (sizePx * 0.78).toInt()
            val x3 = x + (sizePx * 0.84).toInt()
            val y3 = y + (sizePx * 0.24).toInt()
            g2.drawLine(x1, y1, x2, y2)
            g2.drawLine(x2, y2, x3, y3)
        } finally {
            g2.dispose()
        }
    }
}
