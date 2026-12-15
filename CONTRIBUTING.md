# Contributing to Claude Sessions

Thank you for your interest in contributing to **Claude Sessions**!

## Development Setup

1. **JDK 25** (Zulu, Temurin, or Oracle OpenJDK 25).
2. Clone the repository:
   ```bash
   git clone https://github.com/MinaFayezN/ClaudeSessions.git
   cd ClaudeSessions
   ```
3. Run the verification suite before making changes:
   ```bash
   ./gradlew check buildPlugin verifyPlugin
   ```

## Coding Standards

- **Kotlin 2.5.0 / JVM 25** with zero compiler warnings.
- **Public IntelliJ Platform APIs only** — never import `@ApiStatus.Internal` or deprecated terminal APIs (`ShellTerminalWidget`, `LocalTerminalDirectRunner`). The CI `verifyPlugin` task enforces all 5 strict Marketplace failure levels.
- **Cross-platform safety** — every path, environment variable, and process launch must work cleanly on Linux, macOS, and Windows.
- **Thread safety** — never block the Swing EDT with filesystem or network I/O; use `AppExecutorUtil.getAppExecutorService()` and dispatch UI updates back via `SwingUtilities.invokeLater` / `ModalityState.any()`.
- **GPLv3 Header** — include the standard GPLv3 copyright header at the top of every Kotlin source file.
- **No Sensitive Data** — never commit personal paths, private repository names, API keys, or real transcripts in tests or documentation.

## Pull Request Checklist

- [ ] `./gradlew test` passes locally.
- [ ] `./gradlew buildPlugin verifyPlugin` passes with zero warnings or compatibility errors.
- [ ] New behavior is covered by unit, platform, or E2E tests.
- [ ] `CHANGELOG.md` updated under `[Unreleased]` for user-visible changes.
