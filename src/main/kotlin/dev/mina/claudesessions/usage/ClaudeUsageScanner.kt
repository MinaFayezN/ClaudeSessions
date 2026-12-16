/*
 * Copyright (C) 2026 Mina Fayez
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */
package dev.mina.claudesessions.usage

import com.intellij.openapi.diagnostic.Logger
import dev.mina.claudesessions.model.HookPayloadParser
import dev.mina.claudesessions.search.BoundedLineReader
import java.io.BufferedReader
import java.io.InputStreamReader
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.util.Locale
import kotlin.math.max

/**
 * Scans Claude Code's local JSONL transcripts (`~/.claude/projects/<project>/<session>.jsonl`) to compute
 * estimated daily and monthly USD spend and token totals completely offline (zero network calls).
 *
 * Streaming assistant chunks share the same `message.id`; we deduplicate by `message.id` keeping
 * the maximum token counts seen for each message so costs are never double-counted.
 */
object ClaudeUsageScanner {

    private val logger = Logger.getInstance(ClaudeUsageScanner::class.java)

    data class UsageSnapshot(
        val todayCostUsd: Double,
        val todayTokens: Long,
        val todaySessions: Int,
        val monthCostUsd: Double,
        val monthTokens: Long,
        val monthSessions: Int,
        val yearMonth: YearMonth,
        val scannedAtEpochMs: Long,
        val dataAvailable: Boolean
    )

    internal data class ModelPricing(
        val inputPerMillion: Double,
        val outputPerMillion: Double,
        val cacheWritePerMillion: Double,
        val cacheReadPerMillion: Double
    )

    private data class MessageUsageRecord(
        val date: LocalDate,
        val model: String,
        val sessionKey: String,
        var inputTokens: Long,
        var outputTokens: Long,
        var cacheWriteTokens: Long,
        var cacheReadTokens: Long
    )

    private val INPUT_TOKENS_REGEX = Regex(""""input_tokens"\s*:\s*(\d+)""")
    private val OUTPUT_TOKENS_REGEX = Regex(""""output_tokens"\s*:\s*(\d+)""")
    private val CACHE_WRITE_REGEX = Regex(""""cache_creation_input_tokens"\s*:\s*(\d+)""")
    private val CACHE_READ_REGEX = Regex(""""cache_read_input_tokens"\s*:\s*(\d+)""")
    private val MESSAGE_ID_REGEX = Regex(""""id"\s*:\s*"(msg_[^"]+)"""")

    fun scan(
        claudeRootDir: Path = defaultClaudeProjectsDir(),
        zoneId: ZoneId = ZoneId.systemDefault(),
        now: Instant = Instant.now()
    ): UsageSnapshot {
        val today = now.atZone(zoneId).toLocalDate()
        val currentMonth = YearMonth.from(today)
        val monthStartInstant = currentMonth.atDay(1).atStartOfDay(zoneId).toInstant()

        if (!Files.isDirectory(claudeRootDir)) {
            return UsageSnapshot(0.0, 0L, 0, 0.0, 0L, 0, currentMonth, now.toEpochMilli(), dataAvailable = false)
        }

        val recordsByMsgId = HashMap<String, MessageUsageRecord>(512)
        var anyFileFound = false

        try {
            Files.walk(claudeRootDir, 3).use { stream ->
                stream
                    .filter { path ->
                        path.fileName?.toString()?.endsWith(".jsonl") == true &&
                            Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)
                    }
                    .forEach { file ->
                        try {
                            val modified = Files.getLastModifiedTime(file, LinkOption.NOFOLLOW_LINKS).toInstant()
                            if (modified.isBefore(monthStartInstant)) return@forEach
                            anyFileFound = true
                            parseTranscriptFile(file, currentMonth, zoneId, recordsByMsgId)
                        } catch (e: Exception) {
                            logger.debug("Skipping unreadable Claude transcript: $file", e)
                        }
                    }
            }
        } catch (e: Exception) {
            logger.debug("Unable to scan Claude projects directory: $claudeRootDir", e)
        }

        var todayCost = 0.0
        var todayTokens = 0L
        val todaySessionKeys = HashSet<String>()

        var monthCost = 0.0
        var monthTokens = 0L
        val monthSessionKeys = HashSet<String>()

        for (rec in recordsByMsgId.values) {
            val tokens = rec.inputTokens + rec.outputTokens + rec.cacheWriteTokens + rec.cacheReadTokens
            val cost = estimateCostUsd(
                model = rec.model,
                inputTokens = rec.inputTokens,
                outputTokens = rec.outputTokens,
                cacheWriteTokens = rec.cacheWriteTokens,
                cacheReadTokens = rec.cacheReadTokens
            )

            monthCost += cost
            monthTokens += tokens
            monthSessionKeys.add(rec.sessionKey)

            if (rec.date == today) {
                todayCost += cost
                todayTokens += tokens
                todaySessionKeys.add(rec.sessionKey)
            }
        }

        return UsageSnapshot(
            todayCostUsd = todayCost,
            todayTokens = todayTokens,
            todaySessions = todaySessionKeys.size,
            monthCostUsd = monthCost,
            monthTokens = monthTokens,
            monthSessions = monthSessionKeys.size,
            yearMonth = currentMonth,
            scannedAtEpochMs = now.toEpochMilli(),
            dataAvailable = anyFileFound
        )
    }

    private fun parseTranscriptFile(
        file: Path,
        currentMonth: YearMonth,
        zoneId: ZoneId,
        recordsByMsgId: MutableMap<String, MessageUsageRecord>
    ) {
        val sessionKey = file.toAbsolutePath().toString()
        val decoder = StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPLACE)
            .onUnmappableCharacter(CodingErrorAction.REPLACE)
        BufferedReader(InputStreamReader(Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS), decoder), 16 * 1024).use { reader ->
            var lineNum = 0
            while (true) {
                val line = BoundedLineReader.readLine(reader) ?: break
                lineNum++
                if (!line.contains("\"usage\"")) continue

                val timestampRaw = HookPayloadParser.extractStringField(line, "timestamp") ?: continue
                val instant = runCatching { Instant.parse(timestampRaw) }.getOrNull() ?: continue
                val date = instant.atZone(zoneId).toLocalDate()
                if (YearMonth.from(date) != currentMonth) continue

                val model = HookPayloadParser.extractStringField(line, "model") ?: "claude-sonnet"
                val msgId = MESSAGE_ID_REGEX.find(line)?.groupValues?.get(1) ?: "$sessionKey#$lineNum"

                val inputTokens = extractLong(INPUT_TOKENS_REGEX, line)
                val outputTokens = extractLong(OUTPUT_TOKENS_REGEX, line)
                val cacheWriteTokens = extractLong(CACHE_WRITE_REGEX, line)
                val cacheReadTokens = extractLong(CACHE_READ_REGEX, line)

                val existing = recordsByMsgId[msgId]
                if (existing == null) {
                    recordsByMsgId[msgId] = MessageUsageRecord(
                        date = date,
                        model = model,
                        sessionKey = sessionKey,
                        inputTokens = inputTokens,
                        outputTokens = outputTokens,
                        cacheWriteTokens = cacheWriteTokens,
                        cacheReadTokens = cacheReadTokens
                    )
                } else {
                    existing.inputTokens = max(existing.inputTokens, inputTokens)
                    existing.outputTokens = max(existing.outputTokens, outputTokens)
                    existing.cacheWriteTokens = max(existing.cacheWriteTokens, cacheWriteTokens)
                    existing.cacheReadTokens = max(existing.cacheReadTokens, cacheReadTokens)
                }
            }
        }
    }

    private fun extractLong(regex: Regex, line: String): Long {
        return regex.find(line)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
    }

    internal fun pricingForModel(model: String): ModelPricing {
        val lower = model.lowercase(Locale.ROOT)
        return when {
            lower.contains("opus") -> ModelPricing(
                inputPerMillion = 15.0,
                outputPerMillion = 75.0,
                cacheWritePerMillion = 18.75,
                cacheReadPerMillion = 1.50
            )

            lower.contains("haiku") -> ModelPricing(
                inputPerMillion = 0.80,
                outputPerMillion = 4.0,
                cacheWritePerMillion = 1.00,
                cacheReadPerMillion = 0.08
            )

            else -> ModelPricing(
                // Sonnet family default
                inputPerMillion = 3.0,
                outputPerMillion = 15.0,
                cacheWritePerMillion = 3.75,
                cacheReadPerMillion = 0.30
            )
        }
    }

    internal fun estimateCostUsd(
        model: String,
        inputTokens: Long,
        outputTokens: Long,
        cacheWriteTokens: Long,
        cacheReadTokens: Long
    ): Double {
        val p = pricingForModel(model)
        return (inputTokens * p.inputPerMillion +
            outputTokens * p.outputPerMillion +
            cacheWriteTokens * p.cacheWritePerMillion +
            cacheReadTokens * p.cacheReadPerMillion) / 1_000_000.0
    }

    fun formatUsd(amount: Double): String {
        return when {
            amount <= 0.0 -> "$0.00"
            amount < 0.01 -> "<$0.01"
            else -> String.format(Locale.US, "$%.2f", amount)
        }
    }

    fun formatTokens(tokens: Long): String {
        return when {
            tokens >= 1_000_000_000L -> String.format(Locale.US, "%.2fB tok", tokens / 1_000_000_000.0)
            tokens >= 1_000_000L -> String.format(Locale.US, "%.1fM tok", tokens / 1_000_000.0)
            tokens >= 1_000L -> String.format(Locale.US, "%.1fK tok", tokens / 1_000.0)
            else -> "$tokens tok"
        }
    }

    fun defaultClaudeProjectsDir(): Path {
        return Path.of(System.getProperty("user.home", "."), ".claude", "projects")
    }
}
