/*
 * Copyright (C) 2026 Mina Fayez
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */
package dev.mina.claudesessions.terminal

import com.jediterm.core.util.TermSize
import com.jediterm.terminal.ProcessTtyConnector
import com.pty4j.PtyProcess
import com.pty4j.WinSize
import java.nio.charset.StandardCharsets

/**
 * JediTerm [ProcessTtyConnector] backed by a real [PtyProcess].
 *
 * Handles terminal window resize events, passively extracts OSC window titles for automatic
 * session labeling, and forwards user keystrokes to the state machine so waiting prompts
 * clear immediately when the user approves or replies.
 */
class SessionTtyConnector(
    private val ptyProcess: PtyProcess,
    command: List<String>,
    onTitleChanged: (String) -> Unit,
    private val onUserInput: (ByteArray) -> Unit = {}
) : ProcessTtyConnector(ptyProcess, StandardCharsets.UTF_8, command) {

    private val oscTitleExtractor = OscTitleExtractor(onTitleChanged)

    override fun getName(): String = "Claude Code"

    override fun resize(termWinSize: TermSize) {
        if (ptyProcess.isAlive) {
            try {
                ptyProcess.winSize = WinSize(
                    termWinSize.columns.coerceAtLeast(1),
                    termWinSize.rows.coerceAtLeast(1)
                )
            } catch (_: Exception) {
                // Process may have exited concurrently with resize
            }
        }
    }

    override fun read(buf: CharArray, offset: Int, length: Int): Int {
        val count = super.read(buf, offset, length)
        if (count > 0) {
            oscTitleExtractor.feed(buf, offset, count)
        }
        return count
    }

    override fun write(bytes: ByteArray) {
        if (bytes.isNotEmpty()) {
            onUserInput(bytes)
        }
        super.write(bytes)
    }

    override fun write(string: String) {
        if (string.isNotEmpty()) {
            onUserInput(string.toByteArray(StandardCharsets.UTF_8))
        }
        super.write(string)
    }
}
