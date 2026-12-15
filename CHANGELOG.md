# Changelog

All notable changes to **Claude Sessions** are documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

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
