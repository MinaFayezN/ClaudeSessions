/*
 * Copyright (C) 2026 Mina Fayez
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */
package dev.mina.claudesessions.usage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.nio.file.attribute.FileTime
import java.time.Instant
import java.time.ZoneOffset

class ClaudeUsageScannerTest {

    @Test
    fun scansDailyAndMonthlySpendWithStreamingMessageDeduplication() {
        val tempRoot = Files.createTempDirectory("claude-usage-test")
        try {
            val projDir = Files.createDirectories(tempRoot.resolve("-sample-project"))
            val session1 = projDir.resolve("s1.jsonl")
            val session2 = projDir.resolve("s2.jsonl")

            // Streaming duplicate message id `msg_01` (first chunk 100 output, final chunk 1000 output)
            // -> must deduplicate to max (1000 output), not sum (1100)
            Files.writeString(
                session1,
                """
                {"timestamp":"2026-12-15T10:00:00Z","message":{"id":"msg_01","model":"claude-sonnet-5-5","usage":{"input_tokens":100000,"output_tokens":100,"cache_creation_input_tokens":0,"cache_read_input_tokens":0}}}
                {"timestamp":"2026-12-15T10:00:05Z","message":{"id":"msg_01","model":"claude-sonnet-5-5","usage":{"input_tokens":100000,"output_tokens":1000,"cache_creation_input_tokens":0,"cache_read_input_tokens":0}}}
                """.trimIndent() + "\n"
            )

            // Earlier day in the same month (Dec 2) with Opus
            Files.writeString(
                session2,
                """
                {"timestamp":"2026-12-02T09:00:00Z","message":{"id":"msg_02","model":"claude-opus-4-5","usage":{"input_tokens":100000,"output_tokens":10000,"cache_creation_input_tokens":0,"cache_read_input_tokens":0}}}
                {"timestamp":"2026-11-28T09:00:00Z","message":{"id":"msg_prev_month","model":"claude-opus-4-5","usage":{"input_tokens":500000,"output_tokens":50000,"cache_creation_input_tokens":0,"cache_read_input_tokens":0}}}
                """.trimIndent() + "\n"
            )

            val now = Instant.parse("2026-12-15T12:00:00Z")
            Files.setLastModifiedTime(session1, FileTime.from(now))
            Files.setLastModifiedTime(session2, FileTime.from(Instant.parse("2026-12-02T09:05:00Z")))

            val snapshot = ClaudeUsageScanner.scan(
                claudeRootDir = tempRoot,
                zoneId = ZoneOffset.UTC,
                now = now
            )

            assertTrue(snapshot.dataAvailable)
            assertEquals(1, snapshot.todaySessions)
            assertEquals(2, snapshot.monthSessions)
            assertEquals(101_000L, snapshot.todayTokens)
            assertEquals(211_000L, snapshot.monthTokens)

            // Today: Sonnet 100k input ($0.30) + 1k output ($0.015) = $0.315
            assertEquals(0.315, snapshot.todayCostUsd, 0.0001)
            // Month: Today ($0.315) + Dec 2 Opus 100k input ($1.50) + 10k output ($0.75) = $2.565
            assertEquals(2.565, snapshot.monthCostUsd, 0.0001)
        } finally {
            tempRoot.toFile().deleteRecursively()
        }
    }

    @Test
    fun handlesMissingDirectoryGracefully() {
        val snapshot = ClaudeUsageScanner.scan(
            claudeRootDir = java.nio.file.Path.of("/definitely/nonexistent/claude-projects-dir"),
            zoneId = ZoneOffset.UTC,
            now = Instant.parse("2026-12-15T12:00:00Z")
        )
        assertFalse(snapshot.dataAvailable)
        assertEquals(0.0, snapshot.todayCostUsd, 0.0001)
        assertEquals(0.0, snapshot.monthCostUsd, 0.0001)
    }

    @Test
    fun formatsUsdAndTokensCleanly() {
        assertEquals("$0.00", ClaudeUsageScanner.formatUsd(0.0))
        assertEquals("<$0.01", ClaudeUsageScanner.formatUsd(0.003))
        assertEquals("$12.35", ClaudeUsageScanner.formatUsd(12.346))
        assertEquals("450 tok", ClaudeUsageScanner.formatTokens(450))
        assertEquals("12.5K tok", ClaudeUsageScanner.formatTokens(12_500))
        assertEquals("2.4M tok", ClaudeUsageScanner.formatTokens(2_400_000))
    }
}
