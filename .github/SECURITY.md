# Security Policy

## Threat Model & Security Guarantees

**Claude Sessions** is a local-only IDE plugin for IntelliJ IDEA and Android Studio:

1. **Zero External Network Calls**: The plugin never transmits transcripts, prompts, or telemetry to any external server.
2. **Trusted Projects & User-Local Settings**: Process execution and auto-start are gated by IntelliJ IDEA's Trusted Projects (`TrustedProjects.isProjectTrusted`), and plugin settings are stored exclusively in gitignored user-local `.idea/workspace.xml` (`StoragePathMacros.WORKSPACE_FILE`).
3. **Authenticated Loopback Hook Server**: Status tracking binds strictly to IPv4 `127.0.0.1` on an OS-assigned ephemeral port (`0`), requires a distinct per-`(session, generation)` 256-bit `SecureRandom` Bearer token verified in constant time (`MessageDigest.isEqual`), validates exact path `/hook`, single `Host`, and absence of `Origin`, enforces a 64 KB body cap and 5-second read watchdog, and creates session-scoped `--settings` files atomically with `0600` owner-only permissions on POSIX systems.
4. **Command, Symlink & OOM Protections**: Resume IDs enforce a strict allowlist, Windows `.cmd`/`.bat` invocations reject `cmd.exe` shell metacharacters, transcript/status readers enforce `LinkOption.NOFOLLOW_LINKS` and bounded memory reads, and archive restoration verifies real-path containment.
5. **Safe UI & Notification Rendering**: Plain-text Swing labels and tooltips explicitly disable Swing HTML parsing (`html.disable = true`), OSC/status titles strip control and Unicode BiDi override characters, and IDE notifications & search snippets XML-escape all untrusted content.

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
