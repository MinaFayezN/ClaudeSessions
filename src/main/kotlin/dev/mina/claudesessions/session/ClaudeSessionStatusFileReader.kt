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
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path

/**
 * Reads Claude Code's native per-process session status file (`~/.claude/sessions/{pid}.json`).
 *
 * Enforces `NOFOLLOW_LINKS` and a 16 KB read cap to prevent symlink traversal and OOM on
 * corrupted or maliciously oversized status files.
 */
object ClaudeSessionStatusFileReader {

    private const val MAX_STATUS_FILE_BYTES = 16 * 1024

    data class StatusFileSnapshot(
        val pid: Long,
        val status: String?,
        val name: String?,
        val sessionId: String?
    )

    fun readForPid(
        pid: Long,
        sessionsDir: Path? = defaultSessionsDir()
    ): StatusFileSnapshot? {
        if (pid <= 0L || sessionsDir == null) return null
        val file = sessionsDir.resolve("$pid.json")
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) return null
        return try {
            val content = readBoundedUtf8(file, MAX_STATUS_FILE_BYTES)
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

    private fun readBoundedUtf8(file: Path, maxBytes: Int): String {
        Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS).use { input ->
            val out = ByteArrayOutputStream(1024)
            val buf = ByteArray(4096)
            var remaining = maxBytes
            while (remaining > 0) {
                val read = input.read(buf, 0, minOf(buf.size, remaining))
                if (read <= 0) break
                out.write(buf, 0, read)
                remaining -= read
            }
            return out.toString(StandardCharsets.UTF_8)
        }
    }

    fun defaultSessionsDir(): Path? {
        val home = System.getProperty("user.home")?.trim()
        if (home.isNullOrEmpty()) return null
        return Path.of(home, ".claude", "sessions")
    }
}
