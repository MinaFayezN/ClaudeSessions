# ADR 0001: Toolchain & Public API Baseline

## Status
Accepted

## Context
IntelliJ Platform plugins targeting both **IntelliJ IDEA** and **Android Studio** `2026.2+` must remain binary-compatible across IDE builds and pass all strict JetBrains Marketplace Plugin Verifier checks.

## Decision
1. **Toolchain**: Gradle `9.9.3`, Kotlin `2.5.0`, JVM `25` (`JvmDefaultMode.NO_COMPATIBILITY`), IntelliJ Platform Gradle Plugin `2.20.1`, targeting `since-build="262"` (`intellijIdea("2026.2.4")`).
2. **Zero Internal Dependencies**: Depend strictly on `<depends>com.intellij.modules.platform</depends>` and public `JBTerminalWidget` + `PtyProcessBuilder` rather than `org.jetbrains.plugins.terminal` internal classes.
3. **Strict Verifier Gate**: Enable all 5 `VerifyPluginTask.FailureLevel` checks in `build.gradle.kts` so internal, experimental, or deprecated API usages fail fast in CI.

## Consequences
- Works out of the box in IntelliJ IDEA (Community & Ultimate) and Android Studio `2026.2+` on Linux, macOS, and Windows.
- Eligible for dynamic plugin installation/uninstallation without IDE restart.
