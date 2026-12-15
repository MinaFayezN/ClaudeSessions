# Troubleshooting

## "Claude CLI not found" when starting a session
- Open **Settings / Preferences → Tools → Claude Sessions** and set **Claude CLI Executable** to the full path of your `claude` binary (e.g., `~/.local/bin/claude`, `/opt/homebrew/bin/claude`, or `C:\Users\<you>\AppData\Roaming\npm\claude.cmd`).
- On macOS/Linux, IDE launches from desktop shortcuts sometimes omit shell `PATH` entries from `~/.zshrc` or `~/.bashrc`; setting the explicit path resolves this immediately.

## Status stays Idle instead of Running/Waiting
- Claude Sessions uses Claude Code's `--settings` HTTP hook mechanism. Make sure your installed Claude Code CLI supports `--settings` and HTTP hooks (`claude --version`).
- Verify no local firewall blocks loopback (`127.0.0.1`) HTTP connections from child processes.

## Search or Recent Sessions shows no results
- Click **All projects** in the Search / Recent popup to search outside the current workspace directory.
- Ensure Claude Code has created at least one transcript under `~/.claude/projects/`.

## Terminal font looks too large or too small
- By default (`0`), Claude Sessions matches **Settings → Editor → Color Scheme → Console Font** without double-scaling on HiDPI displays.
- You can set a custom size (`9–32` pt) in **Settings → Tools → Claude Sessions → Terminal Font Size Override**, which applies live to all open sessions.

## Windows-specific tips
- Both `claude.exe` and npm's `claude.cmd` / `claude.bat` shims are supported automatically.
- If you pass Windows paths in **Extra CLI Arguments**, quote paths containing spaces (e.g., `--add-dir "C:\path with spaces"`).
