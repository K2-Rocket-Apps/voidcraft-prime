# Bug Recorder: recording, reproduction steps, bug-report ZIPs and replay

The Bug Recorder is the in-game tool for turning "I did something in a console and it went wrong" into
something a developer (or Claude) can reproduce. It records what the player did in Voidcraft GUIs as stable
action identifiers, what the server actually decided for each action, and what failed, and exports that as
copyable numbered steps, a versioned replay file, and a bug-report ZIP. A replay runner plays a recording back
through the normal client input, GUI, networking, permission and station-command paths and compares what the
server decides this time with what it decided originally.

Record: [ADR-0159](decisions/0159-bug-recorder-and-replay.md). Issue: the "Bug Recorder" issue linked from it.

## Audit: what already exists and is reused

| Existing piece | What it already gives | How the recorder uses it |
|---|---|---|
| `StationGateway.submit` (application) | the one door every station command goes through (stages 0 to 3) | an observer reports each submit's envelope and acknowledgement; nothing is re-decided |
| `StationTickDriver.ingest` drained list (bootstrap, fed to `StationCommandDiagnostics`) | stages 5 to 10's final status and fault code per `(session, sequence)` | the same list is handed to the recorder, joined to the submit by `(session, sequence)` |
| `StationCommandDiagnostics`, `BridgeStationDiagnostics` | log-only, refusals once per cause | unchanged; their log lines are captured by the log tap while recording |
| `FireResultLedger` / `FireResultReplicationHook` (ADR-0067) | every fire/launch answer delivered to a seat | the delivery sink also records the delivered result for a recording player |
| `ShipSpawnService.spawned()` | which spawned ship is which kind and ship key | quoted verbatim in the initial-state snapshot, so a replay can name its fixture |
| `BoundedCausalJournal` (domain) | bounded per-ship causal facts for component invalidation | not duplicated; it has no player/command correlation, and the recorder does not re-journal component facts. Ship-level `inspect` lines remain the tool for those |
| `PermissionedInspector`s (diagnostics) | permission/rate boundaries for sensitive state | the recorder's server half follows the same rule: server trace only for an authorized principal |
| `/voidcraftdev` gate (flag + level 4) | developer authority | the recorder's server half is granted to the integrated server's owner or a level-4 operator; nobody else is sent any server trace |
| `verification/player-usability/PlayerDriver.java.txt` | a real client's hands: walk, use, press, click widgets | the Bug Recorder smoke's driver is that harness plus recorder verbs |
| JFR / `jfr-summary.py`, `space stats`, tick probes | deep profiling | not duplicated; the recorder keeps only bounded per-second frame and tick percentiles, enough to flag a hitch in a report |

Nothing in the recorder decides a game outcome or recomputes one. It observes.

## What is recorded

One recording is a list of typed events, each stamped with the client's tick and milliseconds since the
recording started, and, for server events, the server tick.

Client events (always available):

- `screen.open` / `screen.close`: a stable screen id (the screen's class name) and the menu's container id.
- `use.block`: the exact arguments the client handed `useItemOn`: hit position, face, block position, hand,
  the player's position, yaw and pitch, and the block id the client saw there.
- `button`: a console button press as the client sent it (`containerId`, `buttonId`), the screen it came from,
  and a client-generated **action id**.
- `payload`: every serverbound `voidcraft:` payload with its channel and length, and its bytes (up to 1 KiB) for
  replay. `voidcraft:lumen_request` is recorded as "content withheld" with no bytes.
- `command`: a command the client sent whose root is `voidcraftdev`, `helm` or `vcmatch`. Nothing else typed is
  recorded: no chat, no other commands.
- `menu.data` (detailed scope only): every synced console status slot as the console opens, then each one that
  changes, with its before and after value.
- `mark`: a manual incident marker, with the expected and observed text the player typed.
- `perf.client`: per second, frame time p50/p95/max and the recorder's own time.

Server events (only for an authorized recorder, see below):

- `server.button`: the console the press reached (station id, role, ship), the button id, the page, and the
  action id it carried.
- `server.submit`: `(session, sequence)`, command kind, the immediate status and fault code, a bounded
  `toString` of the payload, and the action id of the press that caused it.
- `server.drain`: the same `(session, sequence)`'s final status and fault code a tick later.
- `server.fire_result`: the fire/launch result the player's seat was sent.
- `server.snapshot`: at start and on each mark: player position, rotation, dimension, game mode; the ship the
  player is aboard and its stations; `ship spawned` lines.
- `server.log`: `WARN`/`ERROR` lines, and `INFO` lines from Voidcraft loggers, logged while recording
  (Lumen/computer loggers excluded).
- `server.tick`: per second, mean and max tick milliseconds.
- `server.refused` / `server.overflow`: the server half was refused, or dropped events (counted).

### The correlation chain

A press is tagged before it leaves the client: the client sends `voidcraft:bug_recorder_control ACTION <id>`
immediately before the vanilla button-click packet. Packets on one connection are handled on the server thread
in order, so the next console press from that player takes that id, also when a server tick ends between the
two, and every `StationGateway.submit` made while that press is handled carries it as its cause. The drain is joined to the submit by `(session,
sequence)`. A fire result is joined to the press by ship and order (labelled so in the steps).

### What is never recorded

Passwords, API keys, chat, Lumen conversation contents (`lumen_request` bytes are withheld; computer-seat
commands are under the ship's actor and are not the player's), other commands, other players' actions,
keystrokes that are not a Voidcraft action, and screen contents. The client log tap drops every line containing
`[CHAT]` and every Lumen/computer logger.

## Authority

The client half records only the client's own actions and is always available. The server half is sent only to
a player who is the integrated server's owner or holds permission level 4, decided on the server each time a
recording starts. Anyone else gets `server.refused` and a report that says the server trace is missing and why.
A developer-only reading never reaches an unauthorized client.

## Bounds and failure

- Client: at most 20,000 events per recording; then events are counted as dropped, not stored.
- Server: per recording player, at most 512 queued events; the outbox sends at most 64 events (and 32 KiB) a
  tick; an overflow is counted and reported as `server.overflow`. At most 8 players record at once.
- Log tap: at most 50 lines a second and 2,000 a recording.
- Nothing writes to disk on the game thread: export and ZIP writing run on one daemon thread; a disk failure is
  shown in the recorder screen and logged, and gameplay never waits for it.
- With recording off, each hook is one volatile read.

## Using it

Press **Insert** in game (Controls, "Voidcraft: Bug Recorder", to rebind) to open the recorder. **End**
marks an incident at once from any screen, console screens included, without closing it.

The screen has Start, Stop, Mark Bug, Scope (Normal or Detailed), Copy Steps, Export Replay, Export ZIP, Open
Folder, Replay Latest, View (actions, or logs and performance), and a scrolling list of recorded actions with the server's answer beside each, and the
latest frame/tick numbers.

Files go to `<game dir>/voidcraft/bug-reports/<stamp>/`:

- `recording.json`: the replay artifact (`"format": "voidcraft.bugrecording", "version": 1`).
- `steps.md`: numbered reproduction steps ("4. In the Tactical console, press button 32 (submit
  `tactical.request_fire` ACCEPTED, drained REJECTED NO_LEASE)").
- `summary.md`: expected versus observed for every mark, the first refusal, the environment, and what the
  recording cannot establish.
- `environment.json`, `perf.json`, `client-log.txt`, `server-log.txt`.
- `regression-candidate.md`: the replay command and the outcome chain a fix must change.
- `bug-report-<stamp>.zip`: all of the above.

## Replay

**Replay Latest** (or `-Dvoidcraft.bugReplay=<recording.json>` once a world is joined) plays a recording back:

- `use.block` is replayed with the same `useItemOn` arguments; when the player stands more than 0.5 m from
  where they stood, the runner first sends `/tp @s x y z yaw pitch` (an ordinary command, refused without
  permission, which is then reported as an unrestored precondition).
- `button` waits up to 5 s for a screen of the same id, then presses the same button id on that menu with
  `handleInventoryButtonClick`, exactly as a console widget does.
- `payload` resends the recorded bytes on the same channel (withheld channels are skipped and reported).
- `command` sends the same command.
- `screen.close` closes the screen as Escape does.
- Gaps between actions are kept as recorded (at least one tick, at most 10 s).

While replaying, the recorder records the replay. The runner then compares, for each original action, the
server's chain (command kinds with their submit and drain status and fault code, and the fire results) with the
replay's, and writes `replay-comparison.md` beside the replay's own report: `MATCH`, `DIVERGED` (expected and
observed), or `UNOBSERVED`.

**Determinism is never claimed by the runner.** The comparison says how many observed chains matched on this
run, and lists every condition it could not verify (ship pose and state, other players, the server build, the
world). A match is evidence for the reproduction, not proof that the bug is deterministic.

## Live verification

`scripts/bug-recorder-smoke.sh` runs a dedicated server and one real client under Xvfb (display `:89`) with
`verification/bug-recorder/RecorderDriver.java.txt`: on the sandbox Endeavour it records the Tactical console
(next target, fire, launch) and the Helm, then a second ship (a hand-built fixture plate with its own Tactical
console) fired from, marks an incident, exports the ZIP, replays it, and judges with
`scripts/bug-recorder-judge.py`. It also measures frame and tick percentiles with recording off, Normal and
Detailed. Its evidence and results are in [`verification/bug-recorder/`](../verification/bug-recorder/README.md).

## Phases and what is not built yet

Built here (phases 1 to 3): the audit and design, the recorder GUI, semantic capture, the correlation chain,
marks, steps, ZIP export, the replay runner for console buttons, block use, Voidcraft payloads and allowlisted
commands, and the comparison as a regression candidate.

Not built yet, each a follow-up issue: phase 4's test-world snapshots and controlled restoration of ship state
(a replay today restores only the player's pose; it names a spawned fixture but does not respawn it), and
multiplayer reproduction (only the recording player's own actions are captured); phase 5's unified diagnostics
GUI over every inspector, automatic incident detection, and per-subsystem coverage beyond station commands and
fire results.
