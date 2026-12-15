# Developer Guide

## Prerequisites

- **JDK 25** (configured via Gradle toolchain or `JAVA_HOME`).
- **Claude Code CLI** installed locally if you want to launch real sessions in `runIde`.

## Common Gradle Commands

```bash
# Compile and run all unit, platform, UI, and E2E tests
./gradlew test

# Build the distributable plugin ZIP (build/distributions/ClaudeSessions-<version>.zip)
./gradlew buildPlugin

# Run the JetBrains Plugin Verifier against IntelliJ 2026.2 and 2026.3 (strict 5-level check)
./gradlew verifyPlugin

# Run the complete CI check locally
./gradlew check buildPlugin verifyPlugin

# Launch a sandboxed IntelliJ IDEA instance with the plugin loaded
./gradlew runIde
```

## Project Layout

```text
src/main/kotlin/dev/mina/claudesessions/
├── actions/    # Toolbar and Tools menu actions
├── hooks/      # Loopback HTTP callback server and hook settings generator
├── model/      # SessionStatus, ClaudeHookEvent, HookPayloadParser, SessionStateMachine
├── search/     # Embedded zero-dependency JSONL session search & recent history engine
├── session/    # ClaudeSession (PTY + JBTerminalWidget) and ClaudeSessionManager
├── settings/   # Persistent project settings, Configurable UI, cross-platform CLI locator
├── terminal/   # Unscaled HiDPI terminal settings provider, OSC title extractor, TTY connector
├── ui/         # ToolWindowPanel, SessionHeaderBar, ClaudeDashboardPanel, SessionSearchPopup
└── usage/      # Offline local ~/.claude/projects spend & token scanner
```

## Strict Verification Policy

`build.gradle.kts` enables all 5 strict `VerifyPluginTask.FailureLevel` flags:
- `COMPATIBILITY_PROBLEMS`
- `INTERNAL_API_USAGES`
- `SCHEDULED_FOR_REMOVAL_API_USAGES`
- `EXPERIMENTAL_API_USAGES`
- `INVALID_PLUGIN`

Any internal or deprecated API usage fails both local `verifyPlugin` and GitHub Actions CI.
