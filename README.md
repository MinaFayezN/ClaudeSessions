<p align="center">
  <img src="docs/images/logo.png" alt="Claude Sessions Logo" width="128" height="128" />
</p>

<h1 align="center">Claude Sessions</h1>

<p align="center">
  <b>A lightweight, dedicated multi-session terminal for Claude Code inside IntelliJ IDEA &amp; Android Studio</b>
</p>

<p align="center">
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-GPLv3-blue.svg" alt="License: GPLv3" /></a>
  <a href="https://github.com/MinaFayezN/ClaudeSessions/releases"><img src="https://img.shields.io/badge/version-1.0.0-brightgreen.svg" alt="Version 1.0.0" /></a>
  <a href="https://github.com/MinaFayezN/ClaudeSessions/actions/workflows/build.yml"><img src="https://github.com/MinaFayezN/ClaudeSessions/actions/workflows/build.yml/badge.svg" alt="Build Status" /></a>
  <a href="https://plugins.jetbrains.com/"><img src="https://img.shields.io/badge/IDE-IntelliJ%20%26%20Android%20Studio%202026.2%2B-orange.svg" alt="IntelliJ & Android Studio 2026.2+" /></a>
  <a href=".github/SECURITY.md"><img src="https://img.shields.io/badge/Privacy-100%25%20Local-success.svg" alt="100% Local" /></a>
</p>

---

**Claude Sessions** gives you a fast, native multi-session terminal tailored specifically for [Claude Code](https://docs.anthropic.com/en/docs/claude-code) inside **IntelliJ IDEA** and **Android Studio** on **Linux, macOS, and Windows**.

Run several parallel Claude Code sessions in your project while keeping an instant, low-noise overview of which sessions are **Running**, **Waiting for action**, **Result ready**, or **Idle** — plus a collapsible local spend dashboard, embedded full-text session search, recent sessions list, and session pinning.

<p align="center">
  <img src="docs/images/dark-theme-preview.png" alt="Claude Sessions Dark Theme" width="100%" />
</p>

<details>
<summary><b>View Light Theme Preview</b></summary>
<br />
<p align="center">
  <img src="docs/images/light-theme-preview.png" alt="Claude Sessions Light Theme" width="100%" />
</p>
</details>

---

## Features

- **One-Click New & Resume Sessions** — Click the **Claude Sessions** icon in the main toolbar (or `+ New` / `Resume` inside the header) to launch a fresh Claude Code terminal or resume any session by ID (`--resume`).
- **Live Session Status Header** — Scannable 2-line session cards with clear status indicators and smooth horizontal scrolling:
  - **Idle** — Ready at the prompt (result already read). If background **monitors**, **subagents**, **scheduled crons**, or **shell commands** are still running while the main thread is idle, displays a pulsing teal halo, a specific badge pill (`1 monitor`, `1 agent`, `1 cron`, `1 shell`, or `N bg`), and `Idle · 1 monitor` in the subtitle.
  - **Running** — Claude is actively thinking or executing tools.
  - **Waiting for action** — Claude needs your permission or input (clears immediately the moment you approve or reply in the terminal).
  - **Result ready** — Claude finished while you were on another tab; automatically resets to **Idle** the first time you navigate to it.
  - **Exited** — Process ended, with one-click **Restart** in place.
- **Seamless Background Switching** — Switch freely between running, waiting, and idle sessions without pausing or interrupting any PTY process.
- **Collapsible Spend & Status Dashboard** — Flip the `Dashboard` switch in the header to show/hide a 4-card overview (`Active Sessions`, `Today Spend`, `Month Spend`, `Next Focus`) computed 100% offline from `~/.claude/projects` transcripts.
- **Embedded Session Search & Recent History** — Search across all local Claude transcripts by keyword or browse your **Recent** sessions (ordered **last-closed first**, showing Claude's official session name as the main title, the first prompt underneath, and the highlighted match location) with zero external CLI dependencies and one-click **Resume**.
- **One-Time & Permanent Session Pinning** — Right-click any session card to pin it for **Next Launch (`1×` Once)** (amber badge & border, auto-clears after reopening) or **Pin Permanently (`∞`)** (blue badge & border) with live in-place menu checkmarks and status/pin indicators in the all-sessions count dropdown.
- **Collapsed Tool Window Badge** — Even when the bottom panel is hidden while you code, its stripe icon shows a live colored badge whenever a session needs input or has an unread result.
- **Native Light & Dark Theme Parity** — Adapts live to any IntelliJ or Android Studio theme, with unscaled HiDPI console font matching and optional live font-size override.
- **Privacy-First Local Architecture** — Uses an authenticated loopback HTTP server (`127.0.0.1`) and temporary `0600` `--settings` file. Never modifies `~/.claude/settings.json`, never touches your project's `.claude/` folder, and makes zero external network calls.

---

## Requirements

| Requirement | Supported Versions |
| --- | --- |
| **IntelliJ IDEA** | `2026.2+` (Community & Ultimate) |
| **Android Studio** | `2026.2+` (Rabbit 2 and newer) |
| **Claude Code CLI** | Installed locally (`claude` on `PATH`, or configured in Settings) |
| **Operating Systems** | Linux, macOS, Windows (ConPTY + `.cmd`/`.exe` auto-detection) |

---

## Installation

### From JetBrains Marketplace (Recommended)
1. Open **Settings / Preferences → Plugins → Marketplace**.
2. Search for **Claude Sessions**.
3. Click **Install** and restart the IDE if prompted.

### From GitHub Releases (Manual ZIP Install)
1. Download the latest `ClaudeSessions-*.zip` from the [Releases](https://github.com/MinaFayezN/ClaudeSessions/releases) page.
2. Open **Settings / Preferences → Plugins → ⚙ → Install Plugin from Disk...**
3. Select the downloaded `.zip` archive and click **OK**.

---

## Quick Start & Controls

| Action | How to Trigger |
| --- | --- |
| **New Session** | Main toolbar icon, `+ New` button, or **Tools → New Claude Session** |
| **Resume by ID** | `Resume` button or **Tools → Resume Claude Session...** |
| **Search Sessions** | `Search` button or **Tools → Search Claude Sessions...** |
| **Recent Sessions** | `Recent` button or **Tools → Recent Claude Sessions...** |
| **Toggle Dashboard** | `Dashboard` toggle switch in the top header |
| **Jump to Next Attention** | Click the `N waiting · M ready` pill or **Tools → Jump to Next Claude Session Needing Attention** |
| **Rename / Pin / Restart / Close** | Right-click any session card (or middle-click to close) |
| **Bulk Actions & Settings** | Click the `⋯` overflow menu in the top-right header |

---

## Configuration

Open **Settings / Preferences → Tools → Claude Sessions** to customize:

| Setting | Description | Default |
| --- | --- | --- |
| **Claude CLI Executable** | Custom path to `claude` (supports `~`; leave empty for automatic `PATH` & common install detection) | Auto-detect |
| **Extra CLI Arguments** | Additional flags passed to every session (e.g., `--model sonnet`) | *(empty)* |
| **Working Directory** | Override the starting directory for sessions | Project root |
| **Environment Variables** | Extra `KEY=VALUE` pairs (one per line) passed to the PTY | *(empty)* |
| **Header Density** | `Compact`, `Comfortable`, or `Spacious` session cards | `Comfortable` |
| **Show Elapsed Timer** | Display elapsed time in current status on session cards | Enabled |
| **Show Spend Dashboard** | Display the collapsible 4-KPI dashboard above the header | Disabled |
| **Terminal Font Size Override** | `0` = match IDE Console Font; `9–32` pt live override | `0` (IDE default) |
| **Cursor Shape** | `Block`, `Underline`, or `Vertical Bar` | `Block` |
| **Scrollback Buffer** | Terminal scrollback lines (`500–50,000`) | `5000` |
| **Confirm Before Closing Active** | Prompt before closing a Running or Waiting session | Enabled |
| **Notify on Waiting / Unread** | IDE balloon notification when background sessions need attention | Enabled |

---

## Development & Testing

```bash
# Run all unit, platform, UI, and E2E tests
./gradlew test

# Run full verification suite (tests + plugin build + strict 5-level Marketplace verifier)
./gradlew check buildPlugin verifyPlugin

# Launch a sandboxed IntelliJ IDEA instance with Claude Sessions installed
./gradlew runIde
```

See [docs/DEVELOPING.md](docs/DEVELOPING.md) for the full developer guide and [CONTRIBUTING.md](CONTRIBUTING.md) for contribution guidelines.

---

## Documentation

- [Documentation Index](docs/README.md)
- [User Guide](docs/USER_GUIDE.md)
- [Architecture Overview](docs/ARCHITECTURE.md)
- [Developer Guide](docs/DEVELOPING.md)
- [Release Process](docs/RELEASING.md)
- [Troubleshooting](docs/TROUBLESHOOTING.md)
- [Design System](DESIGN.md)
- [Security Policy](.github/SECURITY.md)

---

## License

This project is licensed under the **GNU General Public License v3.0 (GPLv3)** — see the [LICENSE](LICENSE) file for details.
