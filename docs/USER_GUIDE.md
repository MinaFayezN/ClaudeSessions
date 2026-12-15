# User Guide

## Starting & Resuming Sessions

- **New Session**: Click the **Claude Sessions** icon in the main toolbar, click `+ New` in the header, or run **Tools → New Claude Session**.
- **Resume by ID**: Click `Resume` in the header (or **Tools → Resume Claude Session...**) and paste either a raw session UUID or a full `claude --resume <id>` command.

## Understanding Session Statuses

| Status | Visual Cue | Meaning |
| --- | --- | --- |
| **Idle** | Neutral dot (or pulsing teal halo + `N bg` pill) | Ready at the prompt; shows a teal **`N bg`** badge and `Idle · N bg` whenever background subagents or background shell commands are still running while the main thread is idle. |
| **Running** | Animated blue dot | Claude is actively thinking or running tools. |
| **Waiting for action** | Amber dot | Claude is waiting for your approval or reply. Clears immediately when you respond in the terminal. |
| **Result ready** | Green dot | Claude finished while you were viewing another tab or coding. Clears to **Idle** the first time you switch to the tab. |
| **Exited** | Muted dot | Process terminated; click the restart button on the card to relaunch in place. |

## Collapsible Spend & Status Dashboard

Toggle the **Dashboard** switch in the top header to expand or collapse the 4-card overview:
- **Active Sessions**: Total open sessions and live status breakdown.
- **Today Spend**: Estimated USD spend and token count for today.
- **Month Spend**: Estimated USD spend and token count for the current month.
- **Next Focus**: One-click jump to the highest-priority session needing attention.

All spend figures are computed **100% locally** from `~/.claude/projects` JSONL logs.

## Embedded Search & Recent Sessions

- **Recent**: Opens your recently used Claude Code transcripts ordered **last-closed session first**, followed by the most recently modified sessions for the current project (or toggle **All Projects**).
- **Search**: Streams through local transcripts to find keyword matches with Claude's official session name as the main title, the opening prompt underneath, a highlighted snippet showing where the search term appears, and a primary **Resume** button.

## Pinning Sessions for Next Startup

Right-click any session card (or click its pin pill) to pin or unpin live without closing the menu:
- **Pin for Next Launch (`1×` Once)**: Amber pushpin badge & card border; automatically resumes the session on next launch and then removes the pin.
- **Pin Permanently (`∞`)**: Blue filled pushpin badge & card border; automatically resumes the session on every launch until unpinned.
- Both pin badges and live session statuses are also reflected in the **All Sessions count dropdown** (`N ▾`).
