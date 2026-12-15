# Claude Sessions — Deterministic Design System (`DESIGN.md`)

> Design blueprint for the **Claude Sessions** IntelliJ IDEA & Android Studio plugin.
> Stitch Project Reference: https://stitch.google.com/projects/13526384058425708542
> Synthesized with `design-ux` (Nielsen 10 + Krug), `agency-ui-designer` (token architecture, WCAG AA), and `deterministic-design` (4/8px spatial grid, zero-clipping geometry).

---

## 1. Visual Philosophy & Surface Hierarchy

- **IDE-Native First**: Feels indistinguishable from JetBrains Islands / New UI — crisp hairline borders (`1px`), subtle surface elevation steps, zero garish gradients, and full automatic Light/Dark/High-Contrast theme adaptation via `JBColor`.
- **Visual Weight Match**: The **embedded terminal** is the primary hero surface (≥ 80% of tool window height). The **top session header** is a compact, scannable navigation strip. The **Executive Dashboard** and **Session Search** use progressive disclosure (on-demand, instant toggle/popover).
- **Strict 4px / 8px Spatial Grid**: All paddings, gaps, heights, and corner radii are multiples of `2px`/`4px` scaled through `JBUI.scale(...)`.

---

## 2. Semantic Color Tokens (`JBColor` Light / Dark)

| Token | Light | Dark | Semantic Usage |
|---|---|---|---|
| `HEADER_SURFACE_BG` | `#F2F3F5` | `#232529` | Top header & dashboard backdrop |
| `CARD_IDLE_BG` | `#F7F8FA` | `#27292E` | Inactive session card & KPI card fill |
| `CARD_HOVER_BG` | `#E9ECF2` | `#2E323B` | Hover surface |
| `CARD_SELECTED_BG` | `#FFFFFF` | `#343844` | Active session card fill |
| `STATUS_WAITING` | `#D97706` | `#F2A93B` | Permission / user action required |
| `STATUS_UNREAD` | `#2E8540` | `#57AB5A` | Finished turn not yet viewed |
| `STATUS_RUNNING` | `#3574F0` | `#548AF7` | Actively thinking / executing tools |
| `STATUS_IDLE` | `#8C919B` | `#6F737A` | Ready at prompt (calm, low noise) |
| `STATUS_EXITED_ERR` | `#C93C37` | `#E06C75` | Non-zero exit code |
| `PRIMARY_CTA_BG` | `#3574F0` | `#3574F0` | Primary `+ New` button & `Resume` CTA |

---

## 3. Component Geometry & Zero-Clipping Layout Math

### 3.1 Session Header Bar (`SessionHeaderBar`)

| Density | Strip Height | Outer Margin (V) | Card Height | Card Padding (T/B/L/R) | Title Font | Subtitle Font | Dot Size | Close Icon |
|---|---|---|---|---|---|---|---|---|
| **Compact** | `42px` | `5px` | `32px` | `6 / 6 / 10 / 8` | `SMALL` bold | *(hidden)* | `14px` | `18px` |
| **Comfortable** *(default)* | `60px` | `6px` | `48px` | `7 / 9 / 12 / 8` | `SMALL` bold | `MINI` | `15px` | `18px` |
| **Spacious** | `68px` | `6px` | `56px` | `8 / 10 / 12 / 8` | `NORMAL` bold | `SMALL` | `16px` | `20px` |

- **Layout Manager**: `GridBagLayout` inside every `SessionCard` (3 columns: `[StatusDot | Title+Subtitle | Actions]`) so vertical centering, baseline alignment, and ellipsis truncation are mathematically deterministic with **zero clipping** at 1x, 1.25x, 1.5x, and 2x HiDPI.
- **Active Tab Cue**: Elevated `CARD_SELECTED_BG` + `3px` rounded bottom accent bar (`STATUS_WAITING` / `STATUS_UNREAD` / `ACTIVE_ACCENT_BAR`).
- **Right Toolbar**: Uniform `28px`-tall controls separated by a `1px × 20px` hairline divider:
  1. Clickable status summary pills (`N waiting`, `M ready`, `K running`)
  2. Live count switcher (`N ▾`) when ≥ 2 sessions
  3. Primary **`+ New`** pill button
  4. Secondary **`Search`** (`🔍`) pill button — opens the embedded `csearch`-style Session Search popover
  5. Secondary **`Resume`** pill button — direct `--resume <id>` prompt
  6. **`Dashboard`** toggle button — shows/hides the top Executive Dashboard
  7. **`⋯` Options** button — opens a **native IntelliJ `JBPopupFactory.createActionGroupPopup`** (never raw Swing `JPopupMenu`!) with Filter, Density, Terminal Font Size (`A-` / `A+` / `Reset`), Bulk Cleanup, and Settings.

### 3.2 Embedded Session Search Popover (`SessionSearchPopup`)

- **Trigger**: Click `Search` in the header bar or `Tools → Search Claude Sessions...`.
- **Geometry**: `680px × 450px` native IntelliJ `JBPopup` anchored cleanly below the header bar (resizable, movable, focusable, Esc to dismiss, Enter to Resume selected).
- **Ordering**: Recent mode orders **last-closed sessions first** (persisted in `ClaudeSessionsSettings`), followed by most recently modified transcripts.
- **Top Search Bar**: Instant debounced (180ms) `SearchTextField` + scope selector (`This Project` | `All Projects`) + time filter (`Any time` | `7d` | `30d`).
- **Result Rows**: Rich cards in a scrollable list:
  - **Row 1**: Claude's official session name (`customTitle` / `aiTitle` / `agentName` / `summary` / `slug`, bold) + top-right primary blue **`Resume`** pill CTA.
  - **Row 2**: Opening user prompt subtitle underneath Claude's main title (when distinct).
  - **Row 3**: Highlighted match snippet showing **where the keyword exists** (`...before [keyword] after...` rendered with primary accent highlight).
  - **Row 4**: Monospace metadata (`Closed Today` / date · hit count · branch · session ID prefix · `cwd`).

### 3.3 Collapsible Executive Dashboard (`ClaudeDashboardPanel`)

- 4-column equal-width KPI grid (`10px` gutter) above `SessionHeaderBar`:
  1. **Active Sessions** — live total + status breakdown
  2. **Today's Spend (Est.)** — daily USD + token volume + sessions today
  3. **Monthly Spend (Est.)** — monthly USD + token volume + daily average
  4. **Next Attention** — clickable jump card to highest-priority waiting/unread session
- Background-scanned from `~/.claude/projects/**/*.jsonl` (deduplicated by `message.id`), 30s cache, manual `↻` refresh, instant hide `×`.

### 3.4 Terminal Content Font Control

- Uses the IDE's native terminal font (`TerminalFontSize`) by default without double-scaling, or an exact user-controlled pt size (`9..28pt`) adjustable live from both `⋯ → Terminal Font Size` and `Settings → Tools → Claude Sessions`.
