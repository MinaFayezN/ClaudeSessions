/*
 * Copyright (C) 2026 Mina Fayez
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */
package dev.mina.claudesessions.model

enum class ClaudeHookEventType(val wireName: String) {
    USER_PROMPT_SUBMIT("UserPromptSubmit"),
    PRE_TOOL_USE("PreToolUse"),
    POST_TOOL_USE("PostToolUse"),
    POST_TOOL_USE_FAILURE("PostToolUseFailure"),
    SUBAGENT_START("SubagentStart"),
    SUBAGENT_STOP("SubagentStop"),
    TASK_COMPLETED("TaskCompleted"),
    PERMISSION_REQUEST("PermissionRequest"),
    NOTIFICATION("Notification"),
    STOP("Stop"),
    SESSION_END("SessionEnd"),
    UNKNOWN("Unknown");

    companion object {
        fun fromWireName(name: String?): ClaudeHookEventType {
            if (name.isNullOrBlank()) return UNKNOWN
            return entries.firstOrNull { it.wireName.equals(name.trim(), ignoreCase = true) } ?: UNKNOWN
        }
    }
}

data class ClaudeHookEvent(
    val sessionId: String,
    val generation: Int,
    val type: ClaudeHookEventType,
    val notificationType: String? = null,
    val detail: String? = null,
    val isBackground: Boolean = false
)

/**
 * Lightweight, zero-dependency, stack-safe iterative extractor for JSON string fields.
 *
 * Deliberately avoids recursive `java.util.regex` alternations like `(?:[^"\\]|\\.)*` which
 * trigger `StackOverflowError` on large (50 KB+) Claude transcript lines.
 */
object HookPayloadParser {

    fun extractStringField(json: String?, fieldName: String, maxChars: Int = 4096): String? {
        if (json.isNullOrBlank()) return null
        val needle = "\"$fieldName\""
        var idx = json.indexOf(needle)
        while (idx >= 0) {
            var pos = idx + needle.length
            while (pos < json.length && json[pos].isWhitespace()) pos++
            if (pos < json.length && json[pos] == ':') {
                pos++
                while (pos < json.length && json[pos].isWhitespace()) pos++
                if (pos < json.length && json[pos] == '"') {
                    return readJsonStringLiteral(json, pos + 1, maxChars)
                }
            }
            idx = json.indexOf(needle, idx + needle.length)
        }
        return null
    }

    internal fun readJsonStringLiteral(json: String, startIndex: Int, maxChars: Int = 4096): String {
        val sb = StringBuilder(minOf(128, maxChars))
        var i = startIndex
        val len = json.length
        while (i < len) {
            val c = json[i]
            if (c == '"') {
                return sb.toString()
            }
            if (c == '\\' && i + 1 < len) {
                val next = json[i + 1]
                when (next) {
                    '"' -> { if (sb.length < maxChars) sb.append('"'); i += 2 }
                    '\\' -> { if (sb.length < maxChars) sb.append('\\'); i += 2 }
                    '/' -> { if (sb.length < maxChars) sb.append('/'); i += 2 }
                    'b' -> { if (sb.length < maxChars) sb.append('\b'); i += 2 }
                    'f' -> { if (sb.length < maxChars) sb.append('\u000C'); i += 2 }
                    'n' -> { if (sb.length < maxChars) sb.append('\n'); i += 2 }
                    'r' -> { if (sb.length < maxChars) sb.append('\r'); i += 2 }
                    't' -> { if (sb.length < maxChars) sb.append('\t'); i += 2 }
                    'u' -> {
                        if (i + 5 < len) {
                            val code = json.substring(i + 2, i + 6).toIntOrNull(16)
                            if (code != null) {
                                if (sb.length < maxChars) sb.append(code.toChar())
                                i += 6
                            } else {
                                if (sb.length < maxChars) sb.append(c)
                                i += 1
                            }
                        } else {
                            if (sb.length < maxChars) sb.append(c)
                            i += 1
                        }
                    }
                    else -> { if (sb.length < maxChars) sb.append(next); i += 2 }
                }
            } else {
                if (sb.length < maxChars) sb.append(c)
                i += 1
            }
            if (sb.length >= maxChars) {
                return sb.toString()
            }
        }
        return sb.toString()
    }

    internal fun unescapeJsonString(raw: String): String {
        if (!raw.contains('\\')) return raw
        return readJsonStringLiteral("$raw\"", 0, raw.length)
    }

    /**
     * Stack-safe iterative extractor for JSON boolean fields (e.g. `"run_in_background": true`).
     */
    fun extractBooleanField(json: String?, fieldName: String): Boolean? {
        if (json.isNullOrBlank()) return null
        val needle = "\"$fieldName\""
        var idx = json.indexOf(needle)
        while (idx >= 0) {
            var pos = idx + needle.length
            while (pos < json.length && json[pos].isWhitespace()) pos++
            if (pos < json.length && json[pos] == ':') {
                pos++
                while (pos < json.length && json[pos].isWhitespace()) pos++
                if (json.startsWith("true", pos)) return true
                if (json.startsWith("false", pos)) return false
            }
            idx = json.indexOf(needle, idx + needle.length)
        }
        return null
    }
}
