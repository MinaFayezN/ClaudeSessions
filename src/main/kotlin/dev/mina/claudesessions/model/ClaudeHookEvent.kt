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

    data class ParsedHookPayload(
        val notificationType: String?,
        val detail: String?,
        val isBackground: Boolean
    )

    private const val MAX_DETAIL_CHARS = 120

    /**
     * Brace-depth-aware structural parser for Claude Code HTTP hook payloads (<= 64 KB).
     * Reads top-level fields (`notification_type`, `tool_name`, `agent_type`, `message`, `title`)
     * strictly at object depth 1 so nested `tool_input` / `tool_response` keys cannot shadow them,
     * and reads `run_in_background` strictly from `tool_input.run_in_background` (or depth 1).
     */
    fun parseHookPayload(json: String?): ParsedHookPayload {
        if (json.isNullOrBlank()) return ParsedHookPayload(null, null, false)

        var notificationType: String? = null
        var toolName: String? = null
        var agentType: String? = null
        var message: String? = null
        var title: String? = null
        var topLevelBackground: Boolean? = null
        var toolInputBackground: Boolean? = null

        val len = json.length
        var i = 0
        while (i < len && json[i].isWhitespace()) i++
        if (i >= len || json[i] != '{') {
            return ParsedHookPayload(null, null, false)
        }
        i++ // consume root '{'

        while (i < len) {
            i = skipWhitespaceAndCommas(json, i)
            if (i >= len || json[i] == '}') break
            if (json[i] != '"') break

            val keyResult = readStringWithEnd(json, i + 1, maxChars = 128)
            val key = keyResult.value
            i = skipWhitespace(json, keyResult.nextIndex)
            if (i >= len || json[i] != ':') break
            i = skipWhitespace(json, i + 1)
            if (i >= len) break

            when {
                key == "tool_input" && json[i] == '{' -> {
                    val (bg, nextIdx) = scanToolInputForBackground(json, i)
                    if (bg != null) toolInputBackground = bg
                    i = nextIdx
                }
                json[i] == '"' -> {
                    val valResult = readStringWithEnd(json, i + 1, maxChars = 512)
                    when (key) {
                        "notification_type" -> if (notificationType == null) notificationType = sanitizeField(valResult.value, 64)
                        "tool_name" -> if (toolName == null) toolName = sanitizeField(valResult.value, MAX_DETAIL_CHARS)
                        "agent_type" -> if (agentType == null) agentType = sanitizeField(valResult.value, MAX_DETAIL_CHARS)
                        "message" -> if (message == null) message = sanitizeField(valResult.value, MAX_DETAIL_CHARS)
                        "title" -> if (title == null) title = sanitizeField(valResult.value, MAX_DETAIL_CHARS)
                    }
                    i = valResult.nextIndex
                }
                key == "run_in_background" -> {
                    val boolResult = readBooleanWithEnd(json, i)
                    if (boolResult.value != null) topLevelBackground = boolResult.value
                    i = boolResult.nextIndex
                }
                else -> {
                    i = skipJsonValue(json, i)
                }
            }
        }

        val detail = toolName ?: agentType ?: message ?: title
        val isBackground = (toolInputBackground ?: topLevelBackground) == true
        return ParsedHookPayload(
            notificationType = notificationType,
            detail = detail,
            isBackground = isBackground
        )
    }

    private fun scanToolInputForBackground(json: String, startBrace: Int): Pair<Boolean?, Int> {
        val len = json.length
        var i = startBrace + 1
        var found: Boolean? = null
        while (i < len) {
            i = skipWhitespaceAndCommas(json, i)
            if (i >= len) return Pair(found, len)
            if (json[i] == '}') return Pair(found, i + 1)
            if (json[i] != '"') return Pair(found, skipJsonValue(json, startBrace))
            val keyRes = readStringWithEnd(json, i + 1, maxChars = 128)
            i = skipWhitespace(json, keyRes.nextIndex)
            if (i >= len || json[i] != ':') return Pair(found, skipJsonValue(json, startBrace))
            i = skipWhitespace(json, i + 1)
            if (i >= len) return Pair(found, len)
            if (keyRes.value == "run_in_background") {
                val boolRes = readBooleanWithEnd(json, i)
                if (boolRes.value != null) found = boolRes.value
                i = boolRes.nextIndex
            } else {
                i = skipJsonValue(json, i)
            }
        }
        return Pair(found, len)
    }

    private data class StringScanResult(val value: String, val nextIndex: Int)
    private data class BoolScanResult(val value: Boolean?, val nextIndex: Int)

    private fun readStringWithEnd(json: String, startIndex: Int, maxChars: Int): StringScanResult {
        val sb = StringBuilder(minOf(128, maxChars))
        var i = startIndex
        val len = json.length
        while (i < len) {
            val c = json[i]
            if (c == '"') return StringScanResult(sb.toString(), i + 1)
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
        }
        return StringScanResult(sb.toString(), len)
    }

    private fun readBooleanWithEnd(json: String, start: Int): BoolScanResult {
        return when {
            json.startsWith("true", start) && isJsonDelimiter(json, start + 4) ->
                BoolScanResult(true, start + 4)
            json.startsWith("false", start) && isJsonDelimiter(json, start + 5) ->
                BoolScanResult(false, start + 5)
            else -> BoolScanResult(null, skipJsonValue(json, start))
        }
    }

    private fun isJsonDelimiter(json: String, pos: Int): Boolean {
        if (pos >= json.length) return true
        val ch = json[pos]
        return ch.isWhitespace() || ch == ',' || ch == '}' || ch == ']'
    }

    private fun skipWhitespace(json: String, start: Int): Int {
        var i = start
        while (i < json.length && json[i].isWhitespace()) i++
        return i
    }

    private fun skipWhitespaceAndCommas(json: String, start: Int): Int {
        var i = start
        while (i < json.length && (json[i].isWhitespace() || json[i] == ',')) i++
        return i
    }

    private fun skipJsonValue(json: String, start: Int): Int {
        val len = json.length
        if (start >= len) return len
        return when (json[start]) {
            '"' -> skipString(json, start + 1)
            '{', '[' -> {
                var depth = 0
                var i = start
                while (i < len) {
                    when (json[i]) {
                        '"' -> i = skipString(json, i + 1)
                        '{', '[' -> { depth++; i++ }
                        '}', ']' -> {
                            depth--
                            i++
                            if (depth <= 0) return i
                        }
                        else -> i++
                    }
                }
                len
            }
            else -> {
                var i = start
                while (i < len && !isJsonDelimiter(json, i)) i++
                i
            }
        }
    }

    private fun skipString(json: String, start: Int): Int {
        var i = start
        val len = json.length
        while (i < len) {
            val c = json[i]
            if (c == '"') return i + 1
            i += if (c == '\\' && i + 1 < len) 2 else 1
        }
        return len
    }

    private fun sanitizeField(raw: String, maxChars: Int): String? {
        val cleaned = buildString(minOf(raw.length, maxChars)) {
            var lastWasSpace = false
            for (ch in raw) {
                if (length >= maxChars) break
                when {
                    ch == '\r' || ch == '\n' || ch == '\t' -> {
                        if (!lastWasSpace && isNotEmpty()) {
                            append(' ')
                            lastWasSpace = true
                        }
                    }
                    ch.isISOControl() || Character.getType(ch) == Character.FORMAT.toInt() -> Unit
                    ch == ' ' -> {
                        if (!lastWasSpace && isNotEmpty()) {
                            append(' ')
                            lastWasSpace = true
                        }
                    }
                    else -> {
                        append(ch)
                        lastWasSpace = false
                    }
                }
            }
        }.trim()
        return cleaned.takeIf { it.isNotEmpty() }
    }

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
