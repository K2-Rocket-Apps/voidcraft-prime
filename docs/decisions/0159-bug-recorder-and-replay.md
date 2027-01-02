# ADR-0159: The Bug Recorder, its server trace, and replay

- **Status:** **Accepted**, 2026-11-07 (the owner asked for it: "a comprehensive Voidcraft Prime Diagnostics, Bug
  Recording, and Reproduction System, starting immediately with an in-game bug recorder").
- **Owning issue:** K2-Rocket-Apps/voidcraft-prime#607 (phases 1 to 3 of the owner's five).
- **Developer guide:** [`docs/bug-recorder.md`](../bug-recorder.md).
- **Verification:** `BugRecorderCodecTest`, `ServerBugTraceTest`, `BugReportTest` on every build;
  `scripts/bug-recorder-smoke.sh` (a dedicated server and a real client), judged by `scripts/bug-recorder-judge.py`;
  results in [`verification/bug-recorder/`](../../verification/bug-recorder/README.md).
- **Review:** the owner forbade subagents for this work, so no separate-context review was run. That is the review bar
  AGENTS.md sets, and it was not met; the work was checked by its unit tests and the live run only.

## Context

The owner meets bugs after a particular sequence of console actions, on a particular ship, at a particular moment,
and a description plus `latest.log` does not carry enough to reproduce them. What each press asked for and what the
server decided for it already exists, scattered: the station pipeline's submit acknowledgement goes back to the
console; stages 5 to 10's answer exists only in the drained list `StationCommandDiagnostics` logs, once per cause;
fire results go to the seat. Nothing joins them to the press that caused them, and nothing writes them down.

## Decisions

### D1. Record at the client's one door, as stable identifiers

The client records actions inside `ClientPacketListener.send`, immediately before the call to
`Connection.send` (#1108). A held player can send a pose packet from a method-entry hook before
a click. Tagging the click after that nested send keeps each tag next to its own packet. At the method's head the
order of the two hooks was the mixin configuration's, and the recorder's ran first: the report's tag left between the
click's tag and the click, and the server, which keeps one pending tag a player, joined the press to the report.
`ConsolePressTagRegistrationTest` (`registryTest`) sends clicks through the woven `ClientPacketListener.send` and
checks that the last tag to leave ahead of each click is its own; `ServerBugTraceTest` pins that a press takes the
last tag. A console press is a
`ServerboundContainerButtonClickPacket` (container id and button id, the same id the console's own code switches
on), a console opened is a `ServerboundUseItemOnPacket` (its exact hit, with the player's position and look), and
every other Voidcraft input is a `voidcraft:` payload or a command. Recording the packet rather than the widget means
the recording is exactly what the server was sent, whichever screen or key sent it, and the replay runner can send
it again through the same door (D7). Screens opened and closed are recorded from Fabric's screen events, and the
Detailed scope adds a console menu's synced data slots, before and after. Never recorded: chat, commands other than
`voidcraftdev`, `helm` and `vcmatch`, the bytes of `voidcraft:lumen_request`, and log lines that are chat or from a
Lumen or computer logger.

### D2. The server observes; it decides nothing

`ServerBugTrace` (in `voidcraft-diagnostics`) keeps, for each recording player, a bounded queue of what the server
observed. It is fed after each decision by four observers: `StationGateway.useSubmitObserver` (every submit and its
acknowledgement), the drained list the composition root already hands `StationCommandDiagnostics`,
`FireResultReplicationHook.useDeliveryObserver` (each result a player's seat is sent), and `BugRecorderTaps` (a
console press reaching `BridgeStationBlockEntity.handleButton`). Each observer runs after the answer exists and its
return is ignored. Only the recorder's own sessions are traced: a submit from a `SERVER` seat, or under any other
actor, is not.

### D3. Two strict channels

`voidcraft:bug_recorder_control` (serverbound: START with a scope, STOP, ACTION with an action id, MARK) and
`voidcraft:bug_recorder_trace` (clientbound: a batch of at most 64 events and 32 KiB). Both codecs are versioned and
refuse trailing bytes, oversize, unknown ops and bad versions whole. Controls are rate-limited to 60 a second a player.

### D4. Correlation: an action id tag, then `(session, sequence)`

Immediately before an action's packet leaves, the client sends `ACTION <id>`. A connection's packets are handled on
the server thread in order, so the console press that follows takes the id, and every submit made while that press is
handled carries it (attributed `press`). A submit outside a press takes the player's pending tag (attributed `order`);
tags are forgotten at the end of every tick. A drain is joined to its submit by `(session, sequence)`, and a fire result
to the latest action that submitted (by order, which the steps say).

### D5. Authority and bounds

The server half is granted to the integrated server's owner or a level-4 operator, the developer suite's rule, decided
when a recording starts; anyone else gets `server.refused` with the reason and only their client half. Bounds: 8
players recording, 512 queued events each (overflow counted and reported), 20,000 events a recording on the client,
50 log lines a second. Disk is written only on one daemon thread; a failed write is reported in the screen. With
nobody recording, each hook is one volatile read.

### D6. A versioned replay file, steps, and a ZIP

`recording.json` is `{"format": "voidcraft.bugrecording", "version": 1, ...}`; a reader refuses any other format or
version by name. Alongside it go numbered steps (`steps.md`), the summary with expected against observed, the
regression candidate, environment, per-second performance samples and the two logs, and a ZIP of them all.

### D7. Replay through the player's own doors, never claiming determinism

The runner performs each recorded action as the client did: `useItemOn` with the same hit (after a `/tp` back to where
the player stood when they were more than 0.5 m away, an ordinary command that needs permission), the same button id
on the same console screen through `handleInventoryButtonClick`, the same payload bytes, the same command. It records
the replay and compares each action's chain of command kinds, statuses, fault codes and fire results with the
original's. It writes `MATCH`, `DIVERGED` or `UNOBSERVED` per action and says "Determinism: not claimed", listing what
it could not verify (ship state, other actors, timing).

## Consequences

- The station pipeline, the fire-result ledger and the consoles are unchanged in behavior; each gained one observer
  seam whose default observes nothing.
- A replay restores only the player's pose. Ship state, a world snapshot, respawning a named fixture and multiplayer
  reproduction are phase 4; a unified diagnostics GUI over every inspector and automatic incident detection are
  phase 5. Each is a follow-up issue.
- Two payload channels are added (46 in all).

## Amendment 1 (2026-12-26): a tag outlives the tick it came in

D4 forgets a tag at the end of the tick it came in. A tag and its press are two packets, and a tick can end between
them; the press then reached the server with action 0 and was joined to nothing (CI run 51395749686, press 549). A tag
now lives until the end of the next tick. The next action of the same player still replaces it, and a press still uses
it up, so nothing is attributed twice.
