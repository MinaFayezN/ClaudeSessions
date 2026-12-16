/*
 * Copyright (C) 2026 Mina Fayez
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */
package dev.mina.claudesessions.session

import dev.mina.claudesessions.model.HookPayloadParser
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path

/**
 * Reads Claude Code's native per-process session status file (`~/.claude/sessions/{pid}.json`).
 *
 * Claude Code writes live status (`"busy"`, `"waiting"`, `"shell"`, `"idle"`), live session `name`,
 * and `sessionId` to this file across Linux, macOS, and Windows.
 */
object ClaudeSessionStatusFileReader {

    data class StatusFileSnapshot(
        val pid: Long,
        val status: String?,
        val name: String?,
        val sessionId: String?
    )

    fun readForPid(
        pid: Long,
        sessionsDir: Path = defaultSessionsDir()
    ): StatusFileSnapshot? {
        if (pid <= 0L) return null
        val file = sessionsDir.resolve("$pid.json")
        if (!Files.isRegularFile(file)) return null
        return try {
            val content = Files.readString(file, StandardCharsets.UTF_8)
            if (content.isBlank()) return null
            val status = HookPayloadParser.extractStringField(content, "status", maxChars = 64)
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
            val name = HookPayloadParser.extractStringField(content, "name", maxChars = 160)
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
            val sessionId = HookPayloadParser.extractStringField(content, "sessionId", maxChars = 128)
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
            StatusFileSnapshot(
                pid = pid,
                status = status,
                name = name,
                sessionId = sessionId
            )
        } catch (_: Exception) {
            // File may be mid-write by Claude Code; caller will retry on next poll
            null
        }
    }

    fun defaultSessionsDir(): Path =
        Path.of(System.getProperty("user.home", "."), ".claude", "sessions")
}
