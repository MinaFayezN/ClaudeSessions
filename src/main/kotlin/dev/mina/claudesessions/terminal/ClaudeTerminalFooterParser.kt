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
 * Passively parses Claude Code's rendered TUI footer lines (bottom lines of the terminal screen)
 * to extract live background activity indicators such as:
 * - `1 monitor · ↓ to manage`
 * - `2 background tasks · ↓ to manage`
 * - `1 shell · ↓ to manage` / `1 bash · ↓ to manage`
 * - `1 local agent · ↓ to manage` / `1 remote agent · ↓ to manage`
 * - `1 cron · ↓ to manage` / `1 scheduled task · ↓ to manage`
 *
 * Strictly scopes parsing to footer-styled lines so normal conversation prose never triggers
 * false positives, and naturally self-clears the moment Claude Code removes the footer line.
 */
object ClaudeTerminalFooterParser {

    data class FooterBackgroundState(
        val monitors: Int = 0,
        val agents: Int = 0,
        val crons: Int = 0,
        val shells: Int = 0,
        val genericTasks: Int = 0
    ) {
        val total: Int
            get() = monitors + agents + crons + shells + genericTasks

        val isEmpty: Boolean
            get() = total == 0

        companion object {
            val EMPTY = FooterBackgroundState()
        }
    }

    private const val MAX_PARSED_COUNT = 999
    private val MONITOR_REGEX = Regex("""\b(\d+)\s+monitors?\b""", RegexOption.IGNORE_CASE)
    private val AGENT_REGEX = Regex("""\b(\d+)\s+(?:(?:local|remote|background)\s+)?(?:sub)?agents?\b""", RegexOption.IGNORE_CASE)
    private val CRON_REGEX = Regex("""\b(\d+)\s+(?:crons?|cron\s+jobs?|scheduled\s+tasks?|recurring\s+tasks?)\b""", RegexOption.IGNORE_CASE)
    private val SHELL_REGEX = Regex("""\b(\d+)\s+(?:background\s+)?(?:shells?|bash(?:\s+shells?)?)\b""", RegexOption.IGNORE_CASE)
    private val GENERIC_TASK_REGEX = Regex("""\b(\d+)\s+(?:background\s+tasks?|bg\s+tasks?)\b""", RegexOption.IGNORE_CASE)
    private val RUNNING_BG_PHRASE = Regex("""\brunning\s+in\s+(?:the\s+)?background\b""", RegexOption.IGNORE_CASE)

    /**
     * Parses the bottom non-blank rendered lines of a Claude Code terminal screen.
     */
    fun parse(bottomLines: List<String>): FooterBackgroundState {
        if (bottomLines.isEmpty()) return FooterBackgroundState.EMPTY

        var monitors = 0
        var agents = 0
        var crons = 0
        var shells = 0
        var genericTasks = 0

        for (rawLine in bottomLines) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            if (!looksLikeClaudeFooterLine(line)) continue

            MONITOR_REGEX.find(line)?.groupValues?.get(1)?.toIntOrNull()?.coerceIn(0, MAX_PARSED_COUNT)?.let { count ->
                monitors = maxOf(monitors, count)
            }
            AGENT_REGEX.find(line)?.groupValues?.get(1)?.toIntOrNull()?.coerceIn(0, MAX_PARSED_COUNT)?.let { count ->
                agents = maxOf(agents, count)
            }
            CRON_REGEX.find(line)?.groupValues?.get(1)?.toIntOrNull()?.coerceIn(0, MAX_PARSED_COUNT)?.let { count ->
                crons = maxOf(crons, count)
            }
            SHELL_REGEX.find(line)?.groupValues?.get(1)?.toIntOrNull()?.coerceIn(0, MAX_PARSED_COUNT)?.let { count ->
                shells = maxOf(shells, count)
            }
            GENERIC_TASK_REGEX.find(line)?.groupValues?.get(1)?.toIntOrNull()?.coerceIn(0, MAX_PARSED_COUNT)?.let { count ->
                genericTasks = maxOf(genericTasks, count)
            }

            if (monitors == 0 && agents == 0 && crons == 0 && shells == 0 && genericTasks == 0 &&
                RUNNING_BG_PHRASE.containsMatchIn(line)
            ) {
                genericTasks = 1
            }
        }

        return FooterBackgroundState(
            monitors = monitors,
            agents = agents,
            crons = crons,
            shells = shells,
            genericTasks = genericTasks
        )
    }

    /**
     * Guards against normal conversation prose by requiring either a Claude TUI footer marker
     * (`↓`, `to manage`, `to view`, `shift+tab`, `ctrl+`, `·`, `•`, `│`) or a concise status-bar
     * line (`<= 72` chars with no sentence prose).
     */
    internal fun looksLikeClaudeFooterLine(line: String): Boolean {
        val lower = line.lowercase()
        if (line.contains('↓') ||
            line.contains('·') ||
            line.contains('•') ||
            line.contains('│') ||
            lower.contains("to manage") ||
            lower.contains("to view") ||
            lower.contains("shift+tab") ||
            lower.contains("ctrl+") ||
            lower.contains("esc to")
        ) {
            return true
        }
        // Short standalone status bar line without sentence punctuation
        return line.length <= 72 && !line.contains(". ") && !line.contains("? ") && !line.contains("! ")
    }
}
