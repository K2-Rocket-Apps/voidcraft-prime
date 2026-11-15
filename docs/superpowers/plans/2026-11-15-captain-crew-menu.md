# Captain Crew Menu Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Make the Crew page inside the Captain console visually consistent with the project's custom holographic GUIs and easier to scan.

**Architecture:** Keep the change inside `CrewCaptainPage`; parse the existing roster text only for presentation and reuse the console's existing holographic drawing helpers. Keep all existing `CrewCaptainController` actions, server requests, and confirmation timing unchanged.

**Tech Stack:** Java 21, Minecraft GUI (`GuiGraphics`/`EditBox`), existing Voidcraft `HoloChrome` and console typography helpers.

**Spec:** `docs/superpowers/specs/2026-11-15-captain-crew-menu-design.md`

## Global Constraints

- Do not change the Captain console frame, other tabs, server behavior, permissions, or roster/network contract.
- Preserve the current actions and their confirmation behavior.
- Fit content inside the existing Crew viewport and above the existing tab row.
- Do not add or run tests unless requested; verify with client compilation and source review.

## Review Focus

- A roster with ship headings, crew members, and invitations must keep section boundaries and show each line once.
- A non-member message must appear as an intentional empty state, not a fake member row.
- Long names and reply messages must fit the roster and status areas without crossing card edges.
- Narrow and short viewports must keep the controls and bottom tab row separate.
- Pending Remove/Transfer confirmations must retain their existing target and timeout behavior.

---

### Task 1: Recompose the Crew page

**Files:**
- Modify: `modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/bridge/CrewCaptainPage.java`
- Modify: `modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/bridge/CaptainConsoleScreen.java` (forward Crew-area scroll input)

**Interfaces:**
- Consumes: `CrewClientState.roster()`, crew policy getters, current `CrewCaptainController`, `HoloChrome`, `ConsoleChrome`, `ConsoleTypography`.
- Produces: the same `render`, `mouseClicked`, and action methods used by `CaptainConsoleScreen`.

- [ ] Replace the single raw text dump with presentation-only parsing into owned-ship, member, and invitation sections; keep the original roster string unchanged in client state and on the wire.
- [ ] Render the roster and invitations in a spacious, scrollable card area, using role and online/offline markers in separate visual columns and fitting all server text to its card width.
- [ ] Render ship policy toggles and typed-player actions in a distinct management card; retain the current field, selected-role cycle, confirm labels, action callbacks, and click behavior.
- [ ] Use the existing Crew accent, holographic card/key treatments, and console typography; keep short-height management controls scrollable inside their card and reserve space for the existing bottom tabs.
- [ ] Review the diff for unchanged command/network calls and run `./gradlew :voidcraft-adapter-fabric-client:compileClientJava` (or the repository-equivalent task if module task naming differs); inspect `git diff --check`.
- [ ] Commit the completed Crew page change.
