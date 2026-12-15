# Security Policy

## Threat Model & Security Guarantees

**Claude Sessions** is a local-only IDE plugin for IntelliJ IDEA and Android Studio:

1. **Zero External Network Calls**: The plugin never transmits transcripts, prompts, or telemetry to any external server.
2. **Authenticated Loopback Hook Server**: Status tracking binds strictly to `127.0.0.1` on an OS-assigned ephemeral port (`0`), requires a per-session 256-bit `SecureRandom` Bearer token verified in constant time (`MessageDigest.isEqual`), caps request bodies at 64 KB, and writes session-scoped `--settings` files with `0600` owner-only permissions on POSIX systems.
3. **Zero Project/User Config Mutation**: Hook settings are injected via temporary files cleaned up on session close, project disposal, and startup sweep — `~/.claude/settings.json` and project `.claude/` files are never modified.
4. **Safe HTML Rendering**: Search snippet highlighting XML-escapes all transcript content before rendering inside Swing labels.

## Supported Versions

| Version | Supported |
| --- | --- |
| 1.0.x | Yes |

## Reporting a Vulnerability

Please do **not** open a public GitHub issue for security vulnerabilities.

Instead, report privately via:
- **GitHub Private Vulnerability Advisory**: https://github.com/MinaFayezN/ClaudeSessions/security/advisories/new
- **Email**: `MinaFayezN@gmail.com`

We aim to acknowledge reports within 48 hours and provide a fix timeline promptly.
