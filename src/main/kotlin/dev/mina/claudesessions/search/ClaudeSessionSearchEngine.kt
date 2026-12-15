/*
 * Copyright (C) 2026 Mina Fayez
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */
package dev.mina.claudesessions.search

import com.intellij.openapi.diagnostic.Logger
import dev.mina.claudesessions.model.HookPayloadParser
import dev.mina.claudesessions.settings.ClaudeCliLocator
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Lightweight, zero-dependency, 100% embedded Claude session search engine.
 *
 * Works out of the box for all users by streaming local `~/.claude/projects/` transcripts
 * (and optional `~/claude-archive/projects/` archives) with zero per-line lowercase allocations,
 * resilient UTF-8 decoding, worktree/path-aware project matching, and automatic archive restore.
 */
object ClaudeSessionSearchEngine {

    private val logger = Logger.getInstance(ClaudeSessionSearchEngine::class.java)

    enum class SearchScope(val displayName: String) {
        CURRENT_PROJECT("This Project"),
        ALL_PROJECTS("All Projects")
    }

    enum class TimeRange(val displayName: String, val days: Long?) {
        ANY("Any time", null),
        LAST_7_DAYS("7d", 7L),
        LAST_30_DAYS("30d", 30L)
    }

    data class SearchQuery(
        val text: String = "",
        val scope: SearchScope = SearchScope.CURRENT_PROJECT,
        val timeRange: TimeRange = TimeRange.ANY,
        val projectBasePath: String? = null,
        val limit: Int = 30
    )

    data class SearchHit(
        val sessionId: String,
        val title: String,
        val matchedSnippet: String?,
        val matchedTerm: String?,
        val matchCount: Int,
        val cwd: String?,
        val gitBranch: String?,
        val lastModifiedEpochMs: Long,
        val isArchived: Boolean,
        val sourcePath: Path
    ) {
        fun formattedDate(zoneId: ZoneId = ZoneId.systemDefault()): String {
            val date = Instant.ofEpochMilli(lastModifiedEpochMs).atZone(zoneId).toLocalDate()
            val today = LocalDate.now(zoneId)
            return when {
                date == today -> "Today"
                date == today.minusDays(1) -> "Yesterday"
                else -> date.format(DATE_FORMATTER)
            }
        }
    }

    private data class CandidateFile(
        val sessionId: String,
        val path: Path,
        val lastModifiedMs: Long,
        val isArchived: Boolean
    )

    private val DATE_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd")
    private val XML_TAG_REGEX = Regex("<[^>]{1,120}>")
    private val WHITESPACE_REGEX = Regex("\\s+")
    private val JSON_NOISE_REGEX = Regex("""[{}"\\]+""")
    private val DIR_ENCODE_REGEX = Regex("[^A-Za-z0-9-]")

    fun search(
        query: SearchQuery,
        liveProjectsDir: Path = defaultLiveProjectsDir(),
        archiveProjectsDir: Path = defaultArchiveProjectsDir(),
        now: Instant = Instant.now()
    ): List<SearchHit> {
        val terms = parseQueryTerms(query.text)
        val cutoffMs = query.timeRange.days?.let { days ->
            now.minus(Duration.ofDays(days)).toEpochMilli()
        }

        val candidates = collectCandidates(
            liveProjectsDir = liveProjectsDir,
            archiveProjectsDir = archiveProjectsDir,
            scope = query.scope,
            projectBasePath = query.projectBasePath,
            cutoffMs = cutoffMs
        )

        val results = ArrayList<SearchHit>(query.limit.coerceAtLeast(1))
        for (candidate in candidates) {
            if (results.size >= query.limit) break
            val hit = inspectSessionFile(candidate, terms)
            if (hit != null) {
                results.add(hit)
            }
        }
        return results
    }

    /**
     * If [hit] comes from `~/claude-archive/projects/`, copies its transcript (and optional
     * sidecar folder) back into `~/.claude/projects/` so `claude --resume <id>` can open it.
     */
    fun restoreArchivedSessionIfNeeded(
        hit: SearchHit,
        liveProjectsDir: Path = defaultLiveProjectsDir(),
        archiveProjectsDir: Path = defaultArchiveProjectsDir()
    ): Boolean {
        if (!hit.isArchived) return true
        return try {
            val normalizedArchive = archiveProjectsDir.toAbsolutePath().normalize()
            val normalizedSource = hit.sourcePath.toAbsolutePath().normalize()
            if (!normalizedSource.startsWith(normalizedArchive)) return false

            val relative = normalizedArchive.relativize(normalizedSource)
            val destination = liveProjectsDir.resolve(relative)
            if (!Files.exists(destination)) {
                Files.createDirectories(destination.parent)
                Files.copy(normalizedSource, destination, StandardCopyOption.REPLACE_EXISTING)

                val sidecarName = normalizedSource.fileName.toString().removeSuffix(".jsonl")
                val sidecarSource = normalizedSource.parent.resolve(sidecarName)
                if (Files.isDirectory(sidecarSource)) {
                    val sidecarDest = destination.parent.resolve(sidecarName)
                    copyDirectoryRecursively(sidecarSource, sidecarDest)
                }
            }
            true
        } catch (e: Exception) {
            logger.warn("Failed to restore archived Claude session ${hit.sessionId}", e)
            false
        }
    }

    private fun copyDirectoryRecursively(source: Path, dest: Path) {
        Files.walk(source).use { stream ->
            stream.forEach { src ->
                val target = dest.resolve(source.relativize(src))
                if (Files.isDirectory(src)) {
                    Files.createDirectories(target)
                } else {
                    Files.createDirectories(target.parent)
                    Files.copy(src, target, StandardCopyOption.REPLACE_EXISTING)
                }
            }
        }
    }

    private fun collectCandidates(
        liveProjectsDir: Path,
        archiveProjectsDir: Path,
        scope: SearchScope,
        projectBasePath: String?,
        cutoffMs: Long?
    ): List<CandidateFile> {
        val bySessionId = LinkedHashMap<String, CandidateFile>()
        val encodedProject = if (scope == SearchScope.CURRENT_PROJECT && !projectBasePath.isNullOrBlank()) {
            encodeProjectDirName(projectBasePath)
        } else {
            null
        }

        scanRoot(liveProjectsDir, isArchived = false, encodedProject, cutoffMs, bySessionId)
        scanRoot(archiveProjectsDir, isArchived = true, encodedProject, cutoffMs, bySessionId)

        return bySessionId.values.sortedByDescending { it.lastModifiedMs }
    }

    private fun scanRoot(
        rootDir: Path,
        isArchived: Boolean,
        encodedProject: String?,
        cutoffMs: Long?,
        out: MutableMap<String, CandidateFile>
    ) {
        if (!Files.isDirectory(rootDir)) return

        val allDirs = try {
            Files.list(rootDir).use { stream ->
                stream.filter { Files.isDirectory(it) }.toList()
            }
        } catch (_: Exception) {
            emptyList()
        }

        val dirsToScan: List<Path> = if (encodedProject != null) {
            val normalizedTarget = normalizeDirForMatch(encodedProject)
            allDirs.filter { dir ->
                val name = dir.fileName?.toString() ?: return@filter false
                val normalizedName = normalizeDirForMatch(name)
                normalizedName == normalizedTarget ||
                    normalizedName.startsWith("$normalizedTarget-") ||
                    normalizedTarget.startsWith("$normalizedName-") && normalizedName.length > 12
            }
        } else {
            allDirs
        }

        for (projectDir in dirsToScan) {
            try {
                Files.list(projectDir).use { stream ->
                    stream
                        .filter { path ->
                            val name = path.fileName?.toString() ?: return@filter false
                            name.endsWith(".jsonl") && !name.startsWith("agent-") && Files.isRegularFile(path)
                        }
                        .forEach { file ->
                            val mtime = runCatching { Files.getLastModifiedTime(file).toMillis() }.getOrDefault(0L)
                            if (cutoffMs != null && mtime < cutoffMs) return@forEach

                            val sessionId = file.fileName.toString().removeSuffix(".jsonl")
                            val existing = out[sessionId]
                            if (existing == null || (existing.isArchived && !isArchived)) {
                                out[sessionId] = CandidateFile(sessionId, file, mtime, isArchived)
                            }
                        }
                }
            } catch (e: IOException) {
                logger.debug("Skipping unreadable Claude project dir: $projectDir", e)
            }
        }
    }

    private fun inspectSessionFile(
        candidate: CandidateFile,
        terms: List<String>
    ): SearchHit? {
        var firstPrompt: String? = null
        var cwd: String? = null
        var gitBranch: String? = null
        var matchCount = 0
        var bestSnippet: String? = null
        var bestTerm: String? = null
        val matchedTermsInSession = if (terms.isNotEmpty()) HashSet<String>(terms.size) else null

        try {
            openLenientUtf8Reader(candidate.path).use { reader ->
                var linesScannedForEmptyQuery = 0
                while (true) {
                    val line = reader.readLine() ?: break

                    if (cwd == null && line.contains("\"cwd\"")) {
                        cwd = HookPayloadParser.extractStringField(line, "cwd")
                    }
                    if (gitBranch == null && line.contains("\"gitBranch\"")) {
                        gitBranch = HookPayloadParser.extractStringField(line, "gitBranch")
                    }

                    if (firstPrompt == null && isUserMessageLine(line)) {
                        val extracted = extractReadableText(line)
                        val cleaned = cleanPromptTitle(extracted)
                        if (cleaned != null) {
                            firstPrompt = cleaned
                        }
                    }

                    if (terms.isEmpty()) {
                        // Fast path for Recent listing: stop once we have title, cwd, and branch.
                        linesScannedForEmptyQuery++
                        if ((firstPrompt != null && cwd != null) || linesScannedForEmptyQuery >= MAX_HEADER_SCAN_LINES) {
                            break
                        }
                    } else {
                        var lineMatchedTerm: String? = null
                        for (term in terms) {
                            // Zero-allocation case-insensitive substring check
                            if (line.contains(term, ignoreCase = true)) {
                                matchedTermsInSession!!.add(term)
                                if (lineMatchedTerm == null) {
                                    lineMatchedTerm = term
                                }
                            }
                        }

                        if (lineMatchedTerm != null) {
                            matchCount++
                            if (bestSnippet == null) {
                                val readable = extractReadableText(line)
                                val snippet = if (readable != null) {
                                    buildSnippetAround(readable, lineMatchedTerm)
                                } else {
                                    null
                                } ?: buildSnippetAround(stripJsonNoise(line), lineMatchedTerm)
                                if (snippet != null) {
                                    bestSnippet = snippet
                                    bestTerm = lineMatchedTerm
                                }
                            }
                        }
                    }
                }
            }
        } catch (e: Exception) {
            logger.debug("Failed reading session file ${candidate.path}", e)
            return null
        }

        if (terms.isNotEmpty() && (matchedTermsInSession?.size ?: 0) < terms.size) {
            return null
        }

        val title = firstPrompt ?: "Session ${candidate.sessionId.take(8)}"
        if (terms.isNotEmpty() && bestSnippet == null) {
            bestSnippet = buildSnippetAround("$title ${cwd.orEmpty()} ${gitBranch.orEmpty()}", terms.first())
            bestTerm = terms.first()
        }

        return SearchHit(
            sessionId = candidate.sessionId,
            title = title,
            matchedSnippet = bestSnippet,
            matchedTerm = bestTerm,
            matchCount = matchCount,
            cwd = cwd,
            gitBranch = gitBranch,
            lastModifiedEpochMs = candidate.lastModifiedMs,
            isArchived = candidate.isArchived,
            sourcePath = candidate.path
        )
    }

    private fun openLenientUtf8Reader(path: Path): BufferedReader {
        val decoder = StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPLACE)
            .onUnmappableCharacter(CodingErrorAction.REPLACE)
        return BufferedReader(InputStreamReader(Files.newInputStream(path), decoder), 16 * 1024)
    }

    private fun isUserMessageLine(line: String): Boolean {
        return line.contains("\"role\":\"user\"") || line.contains("\"role\": \"user\"")
    }

    private fun stripJsonNoise(line: String): String {
        val capped = if (line.length > 4000) line.substring(0, 4000) else line
        return JSON_NOISE_REGEX.replace(capped, " ")
    }

    internal fun extractReadableText(jsonLine: String): String? {
        return HookPayloadParser.extractStringField(jsonLine, "text", maxChars = 4096)
            ?: HookPayloadParser.extractStringField(jsonLine, "content", maxChars = 4096)
    }

    internal fun cleanPromptTitle(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val stripped = XML_TAG_REGEX.replace(raw, " ")
            .let { WHITESPACE_REGEX.replace(it, " ") }
            .trim()
        if (stripped.length < 2) return null
        if (stripped.startsWith("[Request interrupted")) return null
        return if (stripped.length > MAX_TITLE_LEN) {
            stripped.substring(0, MAX_TITLE_LEN - 1).trimEnd() + "…"
        } else {
            stripped
        }
    }

    internal fun buildSnippetAround(text: String, term: String): String? {
        if (text.isBlank()) return null
        val normalized = XML_TAG_REGEX.replace(text, " ")
            .let { WHITESPACE_REGEX.replace(it, " ") }
            .trim()
        if (normalized.isEmpty()) return null

        val idx = normalized.indexOf(term, ignoreCase = true)
        if (idx < 0) return null

        val start = (idx - SNIPPET_RADIUS).coerceAtLeast(0)
        val end = (idx + term.length + SNIPPET_RADIUS).coerceAtMost(normalized.length)
        val prefix = if (start > 0) "…" else ""
        val suffix = if (end < normalized.length) "…" else ""
        return prefix + normalized.substring(start, end).trim() + suffix
    }

    internal fun parseQueryTerms(raw: String): List<String> {
        if (raw.isBlank()) return emptyList()
        return ClaudeCliLocator.parseCommandArguments(raw)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinctBy { it.lowercase(Locale.ROOT) }
    }

    /**
     * Matches Claude Code's project folder encoding (non-alphanumeric characters replaced by `-`).
     */
    internal fun encodeProjectDirName(projectBasePath: String): String {
        val normalized = projectBasePath.trimEnd('/', '\\')
        return DIR_ENCODE_REGEX.replace(normalized, "-")
    }

    private fun normalizeDirForMatch(name: String): String {
        return DIR_ENCODE_REGEX.replace(name, "-").lowercase(Locale.ROOT)
    }

    fun defaultLiveProjectsDir(): Path =
        Path.of(System.getProperty("user.home", "."), ".claude", "projects")

    fun defaultArchiveProjectsDir(): Path =
        Path.of(System.getProperty("user.home", "."), "claude-archive", "projects")

    private const val MAX_HEADER_SCAN_LINES = 80
    private const val MAX_TITLE_LEN = 88
    private const val SNIPPET_RADIUS = 52
}
