/*
 * Copyright (C) 2026 Mina Fayez
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */
package dev.mina.claudesessions.settings

import com.intellij.openapi.util.SystemInfo
import com.intellij.util.EnvironmentUtil
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale

/**
 * Resolves the `claude` CLI executable across Linux, macOS, and Windows, accounting for GUI IDE
 * launches where login-shell PATH entries (`~/.local/bin`, Homebrew, nvm, npm global) may not
 * be present in the default JVM environment.
 */
object ClaudeCliLocator {

    data class ResolutionResult(
        val executablePath: String?,
        val searchedLocations: List<String>
    )

    fun resolve(
        configuredPath: String = "",
        env: Map<String, String> = EnvironmentUtil.getEnvironmentMap(),
        userHome: String = System.getProperty("user.home", ""),
        isWindows: Boolean = SystemInfo.isWindows
    ): ResolutionResult {
        val searched = mutableListOf<String>()

        val trimmedConfigured = configuredPath.trim()
        if (trimmedConfigured.isNotEmpty()) {
            val expanded = expandTilde(trimmedConfigured, userHome)
            searched.add(expanded)
            val candidate = runCatching { Path.of(expanded) }.getOrNull()
            if (candidate != null && candidate.isAbsolute && isValidExecutable(candidate, isWindows)) {
                return ResolutionResult(candidate.toAbsolutePath().toString(), searched)
            }
            return ResolutionResult(null, searched)
        }

        val binaryNames = if (isWindows) {
            listOf("claude.exe", "claude.cmd", "claude.bat")
        } else {
            listOf("claude")
        }

        val pathValue = getEnvCaseInsensitive(env, "PATH") ?: System.getenv("PATH") ?: ""
        val pathSeparator = if (isWindows) ';' else ':'
        val pathEntries = pathValue.split(pathSeparator)
            .map { rawEntry ->
                val trimmed = rawEntry.trim()
                if (isWindows && trimmed.length >= 2 && trimmed.startsWith('"') && trimmed.endsWith('"')) {
                    trimmed.substring(1, trimmed.length - 1).trim()
                } else {
                    trimmed
                }
            }
            .filter { it.isNotEmpty() }

        for (dir in pathEntries) {
            val dirPath = runCatching { Path.of(dir) }.getOrNull() ?: continue
            if (!dirPath.isAbsolute) continue
            for (name in binaryNames) {
                val candidate = runCatching { dirPath.resolve(name) }.getOrNull() ?: continue
                searched.add(candidate.toString())
                if (isValidExecutable(candidate, isWindows)) {
                    return ResolutionResult(candidate.toAbsolutePath().toString(), searched)
                }
            }
        }

        val commonCandidates = commonInstallPaths(userHome, env, isWindows)
        for (candidate in commonCandidates) {
            val str = candidate.toString()
            if (str !in searched) {
                searched.add(str)
            }
            if (isValidExecutable(candidate, isWindows)) {
                return ResolutionResult(candidate.toAbsolutePath().toString(), searched)
            }
        }

        return ResolutionResult(null, searched)
    }

    internal fun expandTilde(path: String, userHome: String): String {
        if (userHome.isBlank()) return path
        return when {
            path == "~" -> userHome
            path.startsWith("~/") || path.startsWith("~\\") -> userHome + path.substring(1)
            else -> path
        }
    }

    private fun commonInstallPaths(userHome: String, env: Map<String, String>, isWindows: Boolean): List<Path> {
        val list = mutableListOf<Path>()
        if (isWindows) {
            if (userHome.isNotBlank()) {
                list.add(Path.of(userHome, ".local", "bin", "claude.exe"))
                list.add(Path.of(userHome, ".claude", "local", "claude.exe"))
            }
            val appData = getEnvCaseInsensitive(env, "APPDATA") ?: System.getenv("APPDATA")
            if (!appData.isNullOrBlank()) {
                list.add(Path.of(appData, "npm", "claude.exe"))
                list.add(Path.of(appData, "npm", "claude.cmd"))
            }
            val localAppData = getEnvCaseInsensitive(env, "LOCALAPPDATA") ?: System.getenv("LOCALAPPDATA")
            if (!localAppData.isNullOrBlank()) {
                list.add(Path.of(localAppData, "Programs", "claude", "claude.exe"))
            }
        } else {
            if (userHome.isNotBlank()) {
                list.add(Path.of(userHome, ".local", "bin", "claude"))
                list.add(Path.of(userHome, ".claude", "local", "claude"))
                list.add(Path.of(userHome, ".npm-global", "bin", "claude"))
                list.add(Path.of(userHome, "bin", "claude"))
            }
            list.add(Path.of("/opt/homebrew/bin/claude"))
            list.add(Path.of("/usr/local/bin/claude"))
            list.add(Path.of("/usr/bin/claude"))
        }
        return list
    }

    private fun getEnvCaseInsensitive(env: Map<String, String>, key: String): String? {
        env[key]?.let { return it }
        val upper = key.uppercase(Locale.ROOT)
        return env.entries.firstOrNull { it.key.uppercase(Locale.ROOT) == upper }?.value
    }

    private fun isValidExecutable(path: Path, isWindows: Boolean): Boolean {
        return try {
            Files.isRegularFile(path) && (isWindows || Files.isExecutable(path))
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Splits a user-configured extra CLI arguments string into individual arguments, supporting
     * single quotes, double quotes, and backslash escapes without invoking a shell.
     */
    fun parseCommandArguments(raw: String): List<String> {
        val result = mutableListOf<String>()
        val current = StringBuilder()
        var inSingleQuote = false
        var inDoubleQuote = false
        var hasToken = false

        var i = 0
        while (i < raw.length) {
            val ch = raw[i]
            when {
                // Only treat backslash as escape when preceding a quote or another backslash inside quotes
                ch == '\\' && !inSingleQuote && i + 1 < raw.length && (raw[i + 1] == '"' || raw[i + 1] == '\\') -> {
                    current.append(raw[i + 1])
                    i += 2
                    hasToken = true
                }

                ch == '\'' && !inDoubleQuote -> {
                    inSingleQuote = !inSingleQuote
                    hasToken = true
                    i++
                }

                ch == '"' && !inSingleQuote -> {
                    inDoubleQuote = !inDoubleQuote
                    hasToken = true
                    i++
                }

                ch.isWhitespace() && !inSingleQuote && !inDoubleQuote -> {
                    if (hasToken) {
                        result.add(current.toString())
                        current.setLength(0)
                        hasToken = false
                    }
                    i++
                }

                else -> {
                    current.append(ch)
                    hasToken = true
                    i++
                }
            }
        }

        if (hasToken) {
            result.add(current.toString())
        }
        return result
    }

    internal val SAFE_RESUME_ID_REGEX = Regex("^[A-Za-z0-9][A-Za-z0-9 ._-]{0,127}$")

    /**
     * Normalizes user-entered resume input so both raw session IDs/names and pasted CLI commands
     * like `claude --resume <id>`, `--resume=<id>`, or `-r <id>` resolve cleanly to `<id>`.
     * Enforces a strict safe-character allowlist to prevent argument and Windows `cmd.exe` injection.
     */
    fun normalizeResumeId(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val trimmed = raw.trim()
        val tokens = parseCommandArguments(trimmed)
        if (tokens.isEmpty()) return null

        val extracted = extractResumeToken(tokens) ?: return null
        val cleaned = extracted.trim()
        return cleaned.takeIf { SAFE_RESUME_ID_REGEX.matches(it) }
    }

    private fun extractResumeToken(tokens: List<String>): String? {
        for (i in tokens.indices) {
            val token = tokens[i]
            when {
                token == "--resume" || token == "-r" -> {
                    return tokens.getOrNull(i + 1)
                }
                token.startsWith("--resume=") -> {
                    return token.substringAfter("--resume=")
                }
                token.startsWith("-r=") -> {
                    return token.substringAfter("-r=")
                }
            }
        }
        return if (tokens.size == 1 && !tokens[0].startsWith("-")) tokens[0] else null
    }
}
