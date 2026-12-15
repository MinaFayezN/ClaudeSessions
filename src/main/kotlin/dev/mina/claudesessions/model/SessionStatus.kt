/*
 * Copyright (C) 2026 Mina Fayez
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */
package dev.mina.claudesessions.model

/**
 * Lifecycle and attention status of a single Claude Code terminal session.
 */
enum class SessionStatus(
    val displayName: String,
    val attentionPriority: Int
) {
    /** Claude needs user confirmation, permission approval, or explicit input. */
    WAITING_FOR_ACTION("Waiting for action", 4),

    /** Claude finished a turn while the user was not viewing this session. */
    UNREAD_RESULT("Result ready", 3),

    /** Claude is actively thinking, streaming, or executing tools. */
    RUNNING("Running", 2),

    /** Claude is ready at the prompt and the user has seen the latest output. */
    IDLE("Idle", 1),

    /** Underlying Claude process has terminated. */
    EXITED("Exited", 0);

    val needsAttention: Boolean
        get() = this == WAITING_FOR_ACTION || this == UNREAD_RESULT
}
