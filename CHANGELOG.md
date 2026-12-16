# Changelog

All notable changes to **Claude Sessions** are documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

### Added
- **Background Work Indicator on Idle Sessions**: Combines 3 authoritative signals — Claude Code hooks (`Monitor`, `SubagentStart`/`SubagentStop`, `CronCreate`/`ScheduleWakeup`/`CronDelete`, `TaskStop`/`TaskCompleted`), Claude Code's native `~/.claude/sessions/{pid}.json` status file (`status: "shell"` + live `name`), live JediTerm TUI footer parsing (`1 monitor`, `1 shell`, `2 background tasks`, `1 local agent`, `1 cron`), and baseline-filtered OS child process tracking. When the main thread is `Idle` with background work ongoing, the tab header and all-sessions dropdown show a pulsing teal halo around the Idle dot, a specific badge pill (`1 monitor`, `1 agent`, `1 cron`, `1 shell`, or `N bg` when mixed), and `Idle · 1 monitor` in the subtitle (plus `N bg` in the Dashboard active breakdown).

### Changed
- **Recent Sessions Ordering & Claude Session Names**: Recent Sessions now list the **last-closed session first**, and both Recent and Search results display Claude Code's official session name (`customTitle` / `aiTitle` / `agentName` / `summary` / `slug`) as the primary title, the opening prompt underneath, and the highlighted keyword match snippet.
- **Exact Stitch UI Alignment & Live Theme Parity**: Aligned Light/Dark tokens (`JBColor`), tab header pin pills (`1×` amber / `∞` blue) & card borders, live in-place pin context menu checkmarks, all-sessions count dropdown with live statuses & pins, and top-right primary `Resume` CTA in the Search/Recent popover.
- **UI Geometry & E2E Behavioral Tests**: Added layout, offscreen paint, and end-to-end behavioral regression tests covering the right-click context menu, live pin sync, all header densities, dashboard, last-closed recent ordering, and bare `Esc` PTY forwarding.

### Fixed
- **Bare `Esc` Key Forwarding in Claude Code Menus (`/mcp`, dialogs, prompts)**: Enabled `overrideIdeShortcuts()` and added a pre-key handler on `JBTerminalPanel` so pressing `Esc` forwards `0x1B` directly to Claude Code instead of being intercepted by IntelliJ's `TerminalEscapeKeyListener` (`Shift+Esc` still returns focus to the editor).

## [1.0.0] - 2026-12-15

### Added
- **Multi-Session Claude Code PTY Terminal**: Dedicated tool window for IntelliJ IDEA and Android Studio (`2026.2+`) on Linux, macOS, and Windows (ConPTY + `.cmd`/`.exe` auto-detection).
- **Live Top Session Header**: Horizontally scrollable 2-line session cards with clear status dots (`Idle`, `Running`, `Waiting for action`, `Result ready`, `Exited`), elapsed timers, pinned attention counter (`N waiting · M ready`), and instant switching without pausing background sessions.
- **Deterministic Local Hook Tracking**: Authenticated loopback HTTP server (`127.0.0.1:0`, 256-bit Bearer token) + temporary `0600` `--settings` file and PTY input observation so `Waiting for action` clears immediately on approval/reply and `Result ready` clears to `Idle` on first visit — without modifying `~/.claude/settings.json` or project files.
- **Collapsible Spend & Status Dashboard**: 4-KPI top bar (`Active Sessions`, `Today Spend`, `Month Spend`, `Next Focus`) computed 100% locally from `~/.claude/projects` JSONL transcripts with streaming `message.id` deduplication, controlled by a header toggle switch.
- **Embedded Session Search & Recent History**: Zero-dependency full-text keyword search and Recent Sessions popover across current or all projects with one-click `Resume` (`--resume <id>`).
- **One-Time & Permanent Session Pinning**: Pin any running session to auto-open the next time you launch the plugin (one-time pins automatically clear after reopening; permanent pins stay until unpinned).
- **Full Light & Dark Theme Parity**: Live `LafManagerListener` theme synchronization matching IntelliJ IDEA and Android Studio Light/Dark themes.
- **Rich Settings Panel**: Configure Claude CLI path, extra CLI arguments, working directory override, environment variables, header density, elapsed timer, terminal font size override, cursor shape, scrollback buffer, close confirmation, and desktop notifications.
