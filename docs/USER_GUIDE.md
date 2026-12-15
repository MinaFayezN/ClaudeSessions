# User Guide

## Starting & Resuming Sessions

- **New Session**: Click the **Claude Sessions** icon in the main toolbar, click `+ New` in the header, or run **Tools → New Claude Session**.
- **Resume by ID**: Click `Resume` in the header (or **Tools → Resume Claude Session...**) and paste either a raw session UUID or a full `claude --resume <id>` command.

## Understanding Session Statuses

| Status | Visual Cue | Meaning |
| --- | --- | --- |
| **Idle** | Neutral dot | Ready at the prompt; latest response has already been viewed. |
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

- **Recent**: Opens your most recently updated Claude Code transcripts for the current project (or toggle **All projects**).
- **Search**: Streams through local transcripts to find keyword matches with a highlighted snippet and one-click **Resume**.

## Pinning Sessions for Next Startup

Right-click any session card to pin it:
- **Pin for Next Startup Only**: Automatically resumes the session the next time you open the project and launch Claude Sessions, then removes the pin.
- **Pin Permanently**: Automatically resumes the session on every startup until you unpin it.
