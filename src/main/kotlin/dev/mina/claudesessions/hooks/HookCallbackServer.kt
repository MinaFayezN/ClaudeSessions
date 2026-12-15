/*
 * Copyright (C) 2026 Mina Fayez
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */
package dev.mina.claudesessions.hooks

import com.intellij.openapi.Disposable
import com.intellij.openapi.diagnostic.Logger
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import dev.mina.claudesessions.model.ClaudeHookEvent
import dev.mina.claudesessions.model.ClaudeHookEventType
import dev.mina.claudesessions.model.HookPayloadParser
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Duration
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Ephemeral localhost-only HTTP server that receives deterministic lifecycle hook callbacks
 * from Claude Code sessions launched with `--settings <temp-file>`.
 *
 * Security & reliability guarantees:
 * - Binds strictly to `127.0.0.1` on an OS-assigned ephemeral port (`0`).
 * - Requires a per-server 256-bit random Bearer token verified in constant time.
 * - Uses a single-threaded executor so hook events are processed strictly in arrival order.
 * - Writes temporary hook settings files with `0600` POSIX permissions and cleans them up
 *   on session close, disposal, and startup sweep of stale files.
 */
class HookCallbackServer(
    private val onEvent: (ClaudeHookEvent) -> Unit
) : Disposable {

    private val logger = Logger.getInstance(HookCallbackServer::class.java)
    private val authToken: String = generateToken()
    private val expectedAuthHeader: ByteArray = "Bearer $authToken".toByteArray(StandardCharsets.UTF_8)
    private val tempFiles = ConcurrentHashMap.newKeySet<Path>()

    @Volatile
    private var isDisposed = false

    private val executor: ExecutorService = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "ClaudeSessions-HookServer").apply { isDaemon = true }
    }

    private val server: HttpServer = HttpServer.create(
        InetSocketAddress(InetAddress.getLoopbackAddress(), 0),
        32
    ).apply {
        createContext(HOOK_PATH) { exchange -> handleHookExchange(exchange) }
        executor = this@HookCallbackServer.executor
        start()
    }

    val port: Int
        get() = server.address.port

    init {
        sweepStaleTempFiles()
    }

    /**
     * Creates a session-scoped Claude Code `--settings` JSON file that forwards lifecycle
     * events to this loopback server without modifying `~/.claude/settings.json` or the project.
     */
    fun createHookSettingsFile(sessionId: String, generation: Int): Path {
        val json = buildHookSettingsJson(sessionId, generation)
        val file = Files.createTempFile(TEMP_FILE_PREFIX, TEMP_FILE_SUFFIX)
        trySetOwnerOnlyPermissions(file)
        Files.writeString(file, json, StandardCharsets.UTF_8)
        tempFiles.add(file)
        return file
    }

    fun deleteTempFile(path: Path?) {
        if (path == null) return
        tempFiles.remove(path)
        try {
            Files.deleteIfExists(path)
        } catch (e: IOException) {
            logger.debug("Failed to delete hook settings temp file: $path", e)
        }
    }

    internal fun buildHookSettingsJson(sessionId: String, generation: Int): String {
        val events = listOf(
            ClaudeHookEventType.USER_PROMPT_SUBMIT,
            ClaudeHookEventType.PRE_TOOL_USE,
            ClaudeHookEventType.POST_TOOL_USE,
            ClaudeHookEventType.POST_TOOL_USE_FAILURE,
            ClaudeHookEventType.SUBAGENT_START,
            ClaudeHookEventType.SUBAGENT_STOP,
            ClaudeHookEventType.TASK_COMPLETED,
            ClaudeHookEventType.PERMISSION_REQUEST,
            ClaudeHookEventType.NOTIFICATION,
            ClaudeHookEventType.STOP,
            ClaudeHookEventType.SESSION_END
        )

        val entriesJson = events.joinToString(",\n") { eventType ->
            val encodedSession = URLEncoder.encode(sessionId, StandardCharsets.UTF_8)
            val url = "http://127.0.0.1:$port$HOOK_PATH?session=$encodedSession&gen=$generation&event=${eventType.wireName}"
            """
            |    "${eventType.wireName}": [
            |      {
            |        "hooks": [
            |          {
            |            "type": "http",
            |            "url": "$url",
            |            "timeout": 5,
            |            "headers": {
            |              "Authorization": "Bearer $authToken"
            |            }
            |          }
            |        ]
            |      }
            |    ]
            """.trimMargin()
        }

        return "{\n  \"hooks\": {\n$entriesJson\n  }\n}\n"
    }

    private fun handleHookExchange(exchange: HttpExchange) {
        try {
            if (isDisposed) {
                sendResponse(exchange, 503, "{}")
                return
            }

            if (!"POST".equals(exchange.requestMethod, ignoreCase = true)) {
                sendResponse(exchange, 405, "{}")
                return
            }

            val authHeader = exchange.requestHeaders.getFirst("Authorization")
            val providedBytes = authHeader?.toByteArray(StandardCharsets.UTF_8) ?: ByteArray(0)
            if (!MessageDigest.isEqual(expectedAuthHeader, providedBytes)) {
                sendResponse(exchange, 401, "{}")
                return
            }

            val params = parseQueryParams(exchange.requestURI.rawQuery)
            val sessionId = params["session"]
            val generation = params["gen"]?.toIntOrNull() ?: 1
            val eventType = ClaudeHookEventType.fromWireName(params["event"])

            val body = readBoundedBody(exchange)

            // Respond immediately so Claude Code never stalls waiting on UI updates.
            sendResponse(exchange, 200, "{}")

            if (!sessionId.isNullOrBlank() && eventType != ClaudeHookEventType.UNKNOWN) {
                val notificationType = HookPayloadParser.extractStringField(body, "notification_type")
                val detail = HookPayloadParser.extractStringField(body, "tool_name")
                    ?: HookPayloadParser.extractStringField(body, "agent_type")
                    ?: HookPayloadParser.extractStringField(body, "message")
                    ?: HookPayloadParser.extractStringField(body, "title")
                val isBackground = HookPayloadParser.extractBooleanField(body, "run_in_background") == true

                onEvent(
                    ClaudeHookEvent(
                        sessionId = sessionId,
                        generation = generation,
                        type = eventType,
                        notificationType = notificationType,
                        detail = detail,
                        isBackground = isBackground
                    )
                )
            }
        } catch (e: Exception) {
            logger.debug("Error handling Claude hook callback", e)
            try {
                sendResponse(exchange, 500, "{}")
            } catch (_: Exception) {
                // Ignore secondary send errors
            }
        } finally {
            exchange.close()
        }
    }

    private fun readBoundedBody(exchange: HttpExchange): String {
        val stream = exchange.requestBody ?: return ""
        val buffer = ByteArray(MAX_BODY_BYTES)
        var offset = 0
        while (offset < MAX_BODY_BYTES) {
            val read = stream.read(buffer, offset, MAX_BODY_BYTES - offset)
            if (read <= 0) break
            offset += read
        }
        return String(buffer, 0, offset, StandardCharsets.UTF_8)
    }

    private fun sendResponse(exchange: HttpExchange, statusCode: Int, body: String) {
        val bytes = body.toByteArray(StandardCharsets.UTF_8)
        exchange.responseHeaders.set("Content-Type", "application/json")
        exchange.sendResponseHeaders(statusCode, bytes.size.toLong())
        exchange.responseBody.use { it.write(bytes) }
    }

    private fun trySetOwnerOnlyPermissions(path: Path) {
        try {
            Files.setPosixFilePermissions(path, PosixFilePermissions.fromString("rw-------"))
        } catch (_: UnsupportedOperationException) {
            // Non-POSIX filesystem (e.g. Windows)
        } catch (e: IOException) {
            logger.debug("Could not tighten permissions on $path", e)
        }
    }

    private fun sweepStaleTempFiles() {
        try {
            val tmpDir = Path.of(System.getProperty("java.io.tmpdir"))
            val cutoff = Instant.now().minus(Duration.ofHours(24))
            Files.list(tmpDir).use { stream ->
                stream
                    .filter { path ->
                        val name = path.fileName?.toString() ?: return@filter false
                        name.startsWith(TEMP_FILE_PREFIX) && name.endsWith(TEMP_FILE_SUFFIX)
                    }
                    .forEach { path ->
                        try {
                            val modified = Files.getLastModifiedTime(path).toInstant()
                            if (modified.isBefore(cutoff)) {
                                Files.deleteIfExists(path)
                            }
                        } catch (_: Exception) {
                            // Ignore locked or already-removed files
                        }
                    }
            }
        } catch (_: Exception) {
            // Best-effort cleanup
        }
    }

    override fun dispose() {
        isDisposed = true
        try {
            server.stop(0)
        } catch (e: Exception) {
            logger.debug("Error stopping hook callback server", e)
        }
        executor.shutdownNow()
        val files = tempFiles.toList()
        tempFiles.clear()
        files.forEach { path ->
            try {
                Files.deleteIfExists(path)
            } catch (_: Exception) {
                // Best-effort cleanup
            }
        }
    }

    companion object {
        const val HOOK_PATH = "/hook"
        private const val MAX_BODY_BYTES = 64 * 1024
        private const val TEMP_FILE_PREFIX = "claude-sessions-hook-"
        private const val TEMP_FILE_SUFFIX = ".json"

        private fun generateToken(): String {
            val bytes = ByteArray(32)
            SecureRandom().nextBytes(bytes)
            return bytes.joinToString("") { "%02x".format(it) }
        }

        internal fun parseQueryParams(rawQuery: String?): Map<String, String> {
            if (rawQuery.isNullOrBlank()) return emptyMap()
            val result = LinkedHashMap<String, String>()
            for (pair in rawQuery.split('&')) {
                if (pair.isEmpty()) continue
                val idx = pair.indexOf('=')
                if (idx <= 0) continue
                val key = URLDecoder.decode(pair.substring(0, idx), StandardCharsets.UTF_8)
                val value = URLDecoder.decode(pair.substring(idx + 1), StandardCharsets.UTF_8)
                result[key] = value
            }
            return result
        }

        private fun escapeJson(value: String): String {
            return value.replace("\\", "\\\\").replace("\"", "\\\"")
        }
    }
}
