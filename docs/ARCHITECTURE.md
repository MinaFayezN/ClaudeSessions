# Architecture Overview

**Claude Sessions** is a single-module IntelliJ Platform plugin (`dev.mina.ClaudeSessions`) that depends **only** on `com.intellij.modules.platform`. It works identically in IntelliJ IDEA and Android Studio across Linux, macOS, and Windows.

## High-Level Components

```mermaid
flowchart TD
    TW["ClaudeSessionsToolWindowPanel (CardLayout)"]
    DB["ClaudeDashboardPanel (4-KPI Spend & Status)"]
    HB["SessionHeaderBar (Scrollable 2-Line Cards)"]
    SP["SessionSearchPopup (Recent & Keyword Search)"]
    SM["ClaudeSessionManager (Project Service)"]
    HS["HookCallbackServer (127.0.0.1:0 + Bearer Token)"]
    CS["ClaudeSession (JBTerminalWidget + PtyProcess)"]
    ST["SessionStateMachine"]
    SE["ClaudeSessionSearchEngine (~/.claude/projects)"]
    US["ClaudeUsageScanner (~/.claude/projects)"]

    TW --> DB
    TW --> HB
    TW --> CS
    HB --> SP
    HB --> SM
    SM --> CS
    SM --> HS
    CS --> ST
    HS --> SM
    SP --> SE
    DB --> US
```

## Key Design Decisions

1. **Public Terminal Hosting (`JBTerminalWidget` + `PtyProcessBuilder`)**
   - Avoids `@ApiStatus.Internal` and deprecated terminal plugin APIs (`ShellTerminalWidget`, `LocalTerminalDirectRunner`) so the plugin passes all 5 strict JetBrains Plugin Verifier checks and stays compatible across IntelliJ IDEA and Android Studio releases.
   - Each session runs in its own PTY inside a `CardLayout` card. Switching tabs changes the visible card without pausing, suspending, or blocking background PTY processes.
2. **Authenticated Local Loopback Hooks (`HookCallbackServer`)**
   - Binds to `127.0.0.1:0` with a per-project 256-bit `SecureRandom` Bearer token.
   - Generates a temporary `0600` JSON file passed to Claude Code via `--settings <temp-file>`, avoiding any mutation of `~/.claude/settings.json` or project-local `.claude/` files.
   - Tracks `UserPromptSubmit`, `PreToolUse`, `PostToolUse`, `PostToolUseFailure`, `PermissionRequest`, `Notification`, `Stop`, and `SessionEnd` events.
3. **PTY Input Observation (`SessionTtyConnector` → `SessionStateMachine`)**
   - Observing keystrokes written to the PTY ensures `WAITING_FOR_ACTION` clears immediately to `RUNNING` when the user approves (`y`, `Enter`, `1`–`9`) or cancels (`Ctrl+C`) in the terminal, while ignoring cursor-navigation CSI escape sequences.
4. **Zero-Dependency Embedded Search & Usage Scanning**
   - `ClaudeSessionSearchEngine` streams `~/.claude/projects/**/*.jsonl` files directly in Kotlin using a bounded iterative JSON parser (immune to regex `StackOverflowError` on large lines) with lenient UTF-8 decoding.
   - `ClaudeUsageScanner` computes offline daily and monthly USD & token estimates with `message.id` deduplication for streaming responses.
5. **Cross-Platform Process Launch (`ClaudeCliLocator` & `ClaudeSession`)**
   - Resolves `claude` across Linux, macOS, and Windows (`Path`/`PATH`, `APPDATA`, `LOCALAPPDATA`, `USERPROFILE`, `nvm`, Homebrew, `~/.local/bin`).
   - Wraps Windows `.cmd`/`.bat` shims via `cmd.exe /c` and performs case-insensitive environment variable deduplication.
