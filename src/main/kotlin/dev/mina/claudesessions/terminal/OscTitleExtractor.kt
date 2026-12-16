/*
 * Copyright (C) 2026 Mina Fayez
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */
package dev.mina.claudesessions.terminal

/**
 * Streaming parser that extracts OSC 0 / OSC 2 window title sequences
 * (`ESC ] 0 ; <title> BEL` or `ESC ] 2 ; <title> ESC \`) from terminal output chunks.
 *
 * Used strictly for optional automatic session labeling; never used for status heuristics.
 */
class OscTitleExtractor(
    private val onTitle: (String) -> Unit
) {
    private enum class State {
        NORMAL,
        ESC,
        OSC_CODE,
        OSC_BODY,
        OSC_BODY_ESC
    }

    private var state = State.NORMAL
    private val codeBuffer = StringBuilder(4)
    private val titleBuffer = StringBuilder(64)
    private var lastEmittedTitle: String? = null

    fun feed(chars: CharArray, offset: Int, length: Int) {
        val end = (offset + length).coerceAtMost(chars.size)
        for (i in offset until end) {
            processChar(chars[i])
        }
    }

    private fun processChar(ch: Char) {
        when (state) {
            State.NORMAL -> {
                if (ch == '\u001B') {
                    state = State.ESC
                }
            }

            State.ESC -> {
                if (ch == ']') {
                    codeBuffer.setLength(0)
                    titleBuffer.setLength(0)
                    state = State.OSC_CODE
                } else {
                    state = if (ch == '\u001B') State.ESC else State.NORMAL
                }
            }

            State.OSC_CODE -> {
                when {
                    ch == ';' -> {
                        val code = codeBuffer.toString()
                        state = if (code == "0" || code == "2") State.OSC_BODY else State.NORMAL
                    }

                    ch.isDigit() && codeBuffer.length < 4 -> {
                        codeBuffer.append(ch)
                    }

                    else -> {
                        state = State.NORMAL
                    }
                }
            }

            State.OSC_BODY -> {
                when (ch) {
                    '\u0007' -> {
                        emitCurrentTitle()
                        state = State.NORMAL
                    }

                    '\u001B' -> {
                        state = State.OSC_BODY_ESC
                    }

                    else -> {
                        if (titleBuffer.length < MAX_RAW_TITLE_LEN) {
                            titleBuffer.append(ch)
                        }
                    }
                }
            }

            State.OSC_BODY_ESC -> {
                when (ch) {
                    '\\' -> {
                        emitCurrentTitle()
                        state = State.NORMAL
                    }
                    '\u001B' -> {
                        state = State.ESC
                    }
                    else -> {
                        state = State.NORMAL
                    }
                }
            }
        }
    }

    private fun emitCurrentTitle() {
        val cleaned = sanitizeTitle(titleBuffer.toString())
        if (cleaned != null && cleaned != lastEmittedTitle) {
            lastEmittedTitle = cleaned
            onTitle(cleaned)
        }
    }

    companion object {
        private const val MAX_RAW_TITLE_LEN = 128
        private const val MAX_DISPLAY_TITLE_LEN = 32
        private const val SPINNER_AND_GLYPH_PREFIX = "⠋⠙⠹⠸⠼⠴⠦⠧⠇⠏✳⠐⠂⠄⠈⠠•●○◦✦✧★☆⚡🤖 "

        internal fun sanitizeTitle(raw: String): String? {
            val stripped = buildString(raw.length) {
                for (ch in raw) {
                    when {
                        ch == '\r' || ch == '\n' -> append(' ')
                        ch.isISOControl() -> Unit
                        Character.getType(ch) == Character.FORMAT.toInt() -> Unit
                        else -> append(ch)
                    }
                }
            }
            val trimmed = stripped
                .trim()
                .trimStart { it in SPINNER_AND_GLYPH_PREFIX }
                .trim()

            if (trimmed.isEmpty()) return null
            if (trimmed.equals("Claude Code", ignoreCase = true) || trimmed.equals("claude", ignoreCase = true)) {
                return null
            }

            return if (trimmed.length > MAX_DISPLAY_TITLE_LEN) {
                trimmed.substring(0, MAX_DISPLAY_TITLE_LEN - 1).trimEnd() + "…"
            } else {
                trimmed
            }
        }
    }
}
