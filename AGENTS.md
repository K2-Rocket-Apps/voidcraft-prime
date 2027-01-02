# Voidcraft Prime agent working agreement

These instructions apply to every human or AI contributor in this repository, regardless of vendor or model.

## Before starting

For Halcyon/single-pilot flight, read [the owner's Direct Mouselook control contract](docs/halcyon-control-contract.md).
The 2026-10-26 decision selects Mode #2, full 6DOF and no auto-leveling; it supersedes the earlier pending
inverted-neutral question. It contains the owner's exact specification, key defaults and architecture constraints.
For this owner-directed Halcyon work, boost is documentation-only for now, and any further subagent work
requires asking the owner first. Preserve these session preferences in subsequent handoffs.
The later [six-ship comparison request](docs/halcyon-flight-comparison.md) adds a separate playable
scenario: four supplied control styles plus two original alternatives. Six explicitly overrides the
attachment's four-only wording; Method #2 remains the normal default. One code-review agent is authorized.
The owner's subsequent [second comparison request](docs/halcyon-flight-comparison-2.md) adds
`halcyon-flight-2`, six additional mouse behaviors. Preserve the first scenario. PR #530 was owner-merged;
follow-up work is in PR #541. The normal Method #2 choice and no-boost constraint remain.

1. Read `VISION.md`, then the architecture and technology documents linked from it.
2. Work from one approved GitHub issue. Do not invent an implementation task because it sounds adjacent or useful.
3. Read the issue's prerequisites and confirm that blocking issues are closed or that an explicit integration plan exists.
4. Inspect the existing architecture, tests, and recent history before modifying anything.
5. Restate any ambiguity or external blocker. Do not hide it by silently shrinking scope.

## Non-negotiable architecture rules

- **Keep Valkyrien Skies behind Voidcraft's Ship API.** Gameplay code must not scatter direct VS types, lookups, transforms, attachments, or force calls across subsystems for convenience. VS-specific code belongs in the adapter/integration boundary. Exceptions require an architecture decision and targeted tests.
- Treat Valkyrien Skies as the moving-structure and physics foundation, not as Voidcraft's gameplay architecture. Do not reimplement reliable VS behavior, and do not delegate Voidcraft's power, atmosphere, shields, damage, sensors, weapons, navigation, warp, or crew semantics to VS.
- **Voidcraft's own ship engine replaces Valkyrien Skies in Phase 8** ([ADR-0183](docs/decisions/0183-voidcraft-owns-its-ship-engine.md)).
  Until then the game runs on VS and the two rules above still apply. Follow [the engine rules](docs/ship-engine-rules.md)
  for anything the engine will own, and add no new crash features to the VS path.
- Ship-local space is explicit. Never mix world, ship, block, render, or physics coordinates without named conversion boundaries and tests.
- Critical simulation state is server authoritative. Clients may predict, interpolate, cache, and render; they do not decide hits, damage, shield state, atmosphere, power, inventory cost, or ship-system outcomes.
- Scale work with active or changed state. Avoid whole-ship or all-block work on every tick. Use cached topology, dirty regions, graphs, spatial indexes, event queues, bounded budgets, and measured degradation.
- Simulation systems communicate through explicit state and events. Visual/audio feedback must derive from authoritative outcomes, and failures must preserve enough provenance for players and developers to understand why they occurred.
- Human crew, automation, NPC crew, and enemy ships should use the same fundamental ship capabilities and commands. Do not create a fake parallel simulation solely for AI convenience.
- Preserve extension boundaries without implementing speculative complexity. Add the smallest contract that satisfies the issue and a demonstrated near-term consumer.

## Issue contract

The GitHub issue is the unit of ownership. A valid implementation issue contains context, goal, scope, explicit non-goals, prerequisites, invariants, acceptance criteria, required tests, performance considerations, multiplayer/server-authority considerations, model recommendations, and a definition of done.

- Do not reduce, reinterpret, or omit acceptance criteria silently.
- Do not combine unrelated cleanup or rewrites with issue work.
- If the issue is too large or a prerequisite is missing, surface the blocker and propose a follow-up issue before proceeding.
- Do not mark an issue complete while required tests, documentation, migration handling, or acceptance criteria remain unfinished.

## Implementation and verification

- Commit coherent work. Keep generated files and mechanical formatting separate when that improves reviewability.
- Owner's rule (2026-11-04): when the work is ready apart from a final local test run, commit, push and open the pull
  request first, then run the final tests while CI runs. Keep working while long local tests run instead of waiting
  on them; report their results on the pull request when they finish.
- Add tests in proportion to risk: pure unit tests for math and graphs, contract tests at boundaries, dedicated-server tests for authority, integration tests for subsystem chains, and benchmarks for scale-sensitive code.
- Report the exact build, test, benchmark, and manual verification commands used. Do not say "tests pass" without naming them. The baseline set is:

  | Command | Enforces |
  |---|---|
  | `./gradlew build` | compilation, unit tests, and every gate below |
  | `./gradlew checkFormat` | whitespace, encoding, and code column limit |
  | `./gradlew checkArchitectureSources` | ADR-0002 boundaries over source (fast, `file:line`) |
  | `./gradlew checkArchitectureBytecode` | ADR-0002 boundaries over compiled classes (authoritative) |
  | `./gradlew verifySelectedPins` | the resolved graph still matches the ADR-0001 pins |
  | `./gradlew checkLifecycleEvidence` | the committed Issue #5 Valkyrien Skies runtime evidence still satisfies its acceptance criteria |
  | `./gradlew checkForceEvidence` | the committed Issue #11 force/torque/backend evidence still satisfies its acceptance criteria |
  | `./gradlew test` (`ClientAssetCompletenessTest`) | every registered `voidcraft:` block/item has a resolvable blockstate/model and lang key, and every `CombatCue` has a registered sound event, a `sounds.json` entry, a subtitle, and valid mono Ogg files ([`docs/combat-audio.md`](docs/combat-audio.md)) |
  | `scripts/dedicated-server-smoke.sh` | headless server boots, loads the mod, and shuts down cleanly |
  | `scripts/collision-range-smoke.sh [case ...]` | Issue #659/A6's real collision range: drop, 10,000-tick rest, miss, 5/10/30/100/300 m/s, three repetitions with variance; `collision-range-judge.py` refuses incomplete/overflowed traces. `COLLISION_CLIENT=1` adds a real Xvfb camera (free display >=101). `scripts/gate-failure-experiments.sh --collision-only` halves the real launch in a disposable source copy and requires measured-speed failure. Shares Gradle outputs: run nothing else meanwhile; see [`docs/collision-range.md`](docs/collision-range.md) |
  | `scripts/client-smoke.sh` | development client starts under Xvfb without errors |
  | `scripts/shield-boundary-tnt-smoke.sh` | Issue #267/#410's live two-ship block-built TNT acceptance, with one real client under Xvfb: moving external TNT stops at a charged bubble once, successive contacts collapse the face, a later blast reaches roof stone, inside-bubble TNT bypasses charge, and the client's framebuffer changes at impact (CI runs it as `shield-boundary-tnt-live`; [ADR-0108](docs/decisions/0108-shield-contact-and-world-block-impacts.md)) |
  | `scripts/world-block-weapons-smoke.sh` | Issue #410's dedicated-server and real-client check: a beam removes one ordinary glass world block, an unbreakable bedrock wall stops the next shot intact, and both authoritative tracer endpoints land at the wall. |
  | `scripts/space-content-smoke.sh` | Issue #38's live acceptance for the space content ([ADR-0109](docs/decisions/0109-space-content-framework.md)), on a dedicated server with one real client under Xvfb. It decides, with PASS/FAIL per assertion: the default pack boots with nothing refused; a client teleported around the Cradle Field holds the dust (angular radius `atan(3000 / 10000)`) from afar, the dust and individual rocks at the rim, and only the rocks inside; its framebuffers show stars, the Sun's disc and corona, and four different images; the server's told set equals the client's asteroids exactly; and a restart changes no key, no fingerprint and no byte of `space-objects.dat`. Set `SPACE_CONTENT_EVIDENCE=1` to keep the screenshots under `verification/issue-38-space-content/pr1/`. Software rendering, so no frame time is recorded |
  | `scripts/space-realization-smoke.sh` | Issue #38 slice 2's live acceptance for realized space content ([ADR-0109](docs/decisions/0109-space-content-framework.md) D6 to D8), on a dedicated server with one real client under Xvfb (display `:98`), judged by `scripts/space-realization-judge.py` with PASS/FAIL per assertion. A client in spectator is teleported to the Cradle's station, rock and wreck: each activates (`PLAYER_RANGE`) and is built, `space objects verify` finds every blueprint block in the world and the client's own level, the client is told `SIMULATED` and its scene builder draws no glyph, the wreck's chests hold loot; held 230 m out, beyond the client's view distance, the station's chunks stay loaded by tickets alone, and after the grace they lapse and the glyph returns; at a cap of one the protected object is never evicted while a second demand is deferred (once, warned once) and is evicted for it when only hysteresis holds it; a block a real client breaks marks the rock modified; the placer never exceeded its budget in a tick. A restart verifies the station and wreck (`RESTORED_FROM_SAVE`) and writes no block, checks the modified rock for chunks a crash lost and refills nothing (the one broken block stays missing), and leaves `space-objects.dat` byte for byte; a corrupt file and a newer-schema file are left byte for byte with procedural placement off. Set `SPACE_REALIZATION_EVIDENCE=1` to keep the screenshots under `verification/issue-38-space-content/pr2/`. Software rendering, so no frame time is recorded |
  | `scripts/space-discovery-smoke.sh` | Issue #38 slice 3's live acceptance for per-player discovery, the ion current and vessels ([ADR-0109](docs/decisions/0109-space-content-framework.md) D8 to D11), on a dedicated server with **two real clients** under two Xvfb displays (`:97` and `:95`), judged by `scripts/space-discovery-judge.py` with PASS/FAIL per assertion. Two clients stand 400 m from the Cradle's hidden ion current: neither sky holds it; A steps into its 96 m field, the server logs the discovery within a tick or two of the teleport, A's client holds the key within a few ticks of that, **B's client never does** (and the witness counted every sky B was sent, so a skipped sky cannot hide a leak), and A's framebuffer shows the glow where B's, looking the same way, shows none. A suited survival player put at rest in the field accelerates at 0.3 m/s^2 within 20% (a quadratic fit of the server's own positions against the server tick), is not rewound, and a control outside the field does not move. A fixture ship is bound to a declared vessel and is held in both clients' skies at 19,980 m and gone at 20,040 m, never held by the player standing inside it, and follows an unbind and a rebind. A client stopped and started again is sent the anomaly in the first usable sky it is ever sent (the witness records it). A restart gives the same discoveries and binding, a new player is told nothing until they enter the field, and a corrupt, a schema 4 and a hand-built schema 2 `space-objects.dat` are each left byte for byte. Slice 4's `fly` phase (after `vessel`): the fixture hull is given engines and flown 1,500 m under its autopilot between A (19,500 m west of it) and B (20,500 m east), so the 20,000 m naked-eye range is crossed by a moving hull in both directions with no client missing a sky, and a curated rock 150 m off its line is held `ACTIVE` with the cause `HULL_RANGE` and built with no player within 19 km. Set `SPACE_DISCOVERY_EVIDENCE=1` to keep the screenshots under `verification/issue-38-space-content/pr3/`. Software rendering, so no frame time is recorded |
  | `scripts/space-content-r710-run.sh` | Issue #38 slice 4's measurement of the framework on the reference server ([ADR-0109](docs/decisions/0109-space-content-framework.md) "Slice 4 as built"): a dedicated server in a directory and on a port of its own on the Proxmox VM, one real client under Xvfb `:96`, and the stats of every stage saved: idle, 32 and 64 active objects while building (sampled **a second at a time**) and standing, 24 fresh rocks built at each of four values of `realization_blocks_per_tick`, a flight of 100 m jumps a second, leaving, and what 8 and 32 standing vessels cost. It reads `space stats`' `server whole tick` line, the tick wall time to the end of Voidcraft's end-of-tick work (vanilla's own `server:` tally ends before it), and the G1 log, so a tick over 50 ms can be matched to a collection. Evidence in `verification/issue-38-space-content/pr4/r710/` (the framework and the old vessel stage) and `pr4/r710-vessels/` (the vessel sweep), every number of it printed by `pr4/analyze-r710.py`; it exits non-zero when a wait timed out or ADR-0003's network limits are exceeded, and notes where its whole-server tick targets are not met. `R710_STAGES` picks `framework`, `vessels` or `sweep`. |
  | `scripts/space-renderer-matrix.sh` | Issue #38 slice 4's renderer matrix on this machine's **real GPU display** (`:0`: windows open on the desktop for about 40 minutes): vanilla, Sodium, Sodium with Iris with shaders off, and Iris with one named shader pack as an observation (ADR-0060 claims no shader pack). Mods and the pack are fetched into a scratch directory (`MATRIX_MODS`), never committed. For each: the loader's mod list and the GL renderer, the sky, a rock realized, the station, the ion current, fast and fancy graphics, render distances 2 and 32, a resource reload, two window sizes, x = 2,000,000, z = 2,000,000 and x = 29,999,000, with a lit-pixel count and a framebuffer hash at 12 of the steps and a frame time over 6 to 10 s at four of them. `MATRIX_EVIDENCE=1` keeps eight key frames of each as JPEG and every witness line in `verification/issue-38-space-content/pr4/matrix/`; the script exits non-zero when a variant's server did not exit cleanly, its client reported fewer than 12 pixel counts or no frame time, or a step failed. |
  | `scripts/vessel-spawn-smoke.sh` | Issue #414's live acceptance for production vessel spawning ([ADR-0111](docs/decisions/0111-production-vessel-spawning-from-content.md)), on a dedicated server with one real client under Xvfb (display `:100`), judged by `scripts/vessel-spawn-oracle.py` with PASS/FAIL per assertion across ten boots: a declared vessel appears once at its place holding the template's block count and the plate's; a graceful restart builds nothing and leaves the ledger byte for byte; a hit's holes stay open across a restart; a `kill -KILL` the moment a second vessel's intent is written ends with two ships (one each, none duplicated) and the first untouched; the keys survive a hard stop; five malformed declarations are refused by name beside two good ones; a despawn is refused with a player aboard and works once they leave. |
  | `scripts/solo-shuttle-smoke.sh` | Master plan Phase 9's live acceptance for the single-seat Halcyon ([ADR-0129](docs/decisions/0129-command-seats-seat-entity-and-seated-lifecycle.md) to [ADR-0131](docs/decisions/0131-seat-hologram-rig-and-display-classes.md)): a dedicated server and one real client under Xvfb (`:94`) whose harness only presses the seat's keys. Judged by `scripts/solo-shuttle-judge.py` with PASS/FAIL per assertion from the server's own `inspect` output and seat and fire-result logs: sitting takes the Conn lease; all twelve stick axes; throttle, pips and shield focus; a lock, a bank salvo and a torpedo; a shield hit seen on the server and on the pilot's client; release and retake; standing up within 20 ticks with her plant dead; and a dimension change, a death and a kick each freeing the station. See [`verification/solo-shuttle/README.md`](verification/solo-shuttle/README.md) |
  | `scripts/solo-skirmish-measure.sh <2-6>` | plan Phase 11a ([ADR-0133](docs/decisions/0133-adr-0120-amendment-1-solo-skirmish-proposed.md)): what N Halcyon solo craft cost a headless dedicated server. It reports per-spawn setup and, for the build, idle, fire, fly and despawn windows, tick p50/p95/p99/max, ticks over 1 s, G1 pauses per window and the heap peak, and prints ADR-0133's gates as MET or NOT MET; they are decided only on the R710 and in a real-client run. Not part of `build`. `SKIRMISH_REPORT_ONLY=1` rewrites a summary from a finished run. Container numbers and caveats are in `verification/alpha-roster/solo/` |
  | `scripts/match-loop-smoke.sh` | Issue #313's live acceptance for the production match runtime ([ADR-0122](docs/decisions/0122-production-match-runtime.md)): a dedicated server started **without** `-Dvoidcraft.devCommands`, two consecutive matches started with `vcadmin match start` at the console, using the operator config file, each going STAGING -> COUNTDOWN -> LIVE -> ENDED (a time-limit DRAW) -> RESETTING -> IDLE by itself, with no reset problem, no ship active and `forceload query` back to its baseline after each, and every whole server tick under 1,000 ms while it stages (but for the engine's own plate assembly, a NOTE line) and from its reset to the next match, or for 600 ticks after the second (Issue #473: when the deleted ships' chunks unload). A failing tick is named with its step, server thread time and garbage collection time, and the worst LIVE tick of each match is a NOTE line too; PASS/FAIL per assertion in `build/reports/runtime/match-loop-smoke.txt` |
  | `scripts/match-block-guard-smoke.sh` | Issue #314's live check of the match block guard ([ADR-0123](docs/decisions/0123-match-sides-crew-gated-consoles-and-side-claims.md) D5), on a dedicated server with `-Dvoidcraft.devCommands`: `/voidcraftdev match guardprobe` has a server-side Fabric `FakePlayer` in Survival break, place stone, pour water and light fire through `ServerPlayerGameMode.destroyBlock`, `useItemOn` and `BucketItem.emptyContents`, so the real callbacks and mixins decide. With no match an arena cell and a control cell outside it take all four; while a match is LIVE all four are refused in the arena and on both match ships, and the control still takes them; after the reset the arena takes them again. PASS/FAIL per assertion in `build/reports/runtime/match-block-guard-smoke.txt` |
  | `scripts/arena-crash-recovery-smoke.sh` | Issue #315's live acceptance for the fixed match arena ([ADR-0124](docs/decisions/0124-fixed-match-arena-reset-and-crash-sweep.md)), judged by `scripts/arena-crash-recovery-judge.py`: a match in `voidcraft:space` (no pads, side B turned bow-to-bow by `/vs teleport`) killed with `kill -KILL` mid-match after tagged crew stand-ins were summoned; on the next boot the crash sweep's line names both ships, the forced chunks and both stand-ins, and `forceload query`, the engine's `voidcraft-match-*` ships and the crew count are all empty; then ten matches each reset "verified clean" with the world folder's growth recorded; then (`fly`, developer flag) a ship flown out of a small play volume is warned, counted out after 10 s and the match ends on it, and #294 is re-run for a spawned Endeavour. `ARENA_PHASES` picks `crash`, `recover`, `fly`; `ARENA_CLIENT=1` adds one real client under Xvfb to the `fly` boot |
  | `scripts/crew-speed-smoke.sh` | Issue #513's live check ([ADR-0079](docs/decisions/0079-artificial-gravity-and-inertial-dampers.md) Amendment 1) on a dedicated server with one real client under Xvfb (`:84`), judged by `scripts/crew-speed-judge.py` with PASS/FAIL per hull: each hull in `CREW_SPEED_SHIPS` is spawned in `voidcraft:space`, the client boards her beside a gravity generator and walks her deck with the movement keys while the Helm drives her through `CREW_SPEED_SPEEDS` (25 to 250 m/s, with a turn), and no release may happen until every generator is removed under way, which must release with `NO_FIELD`. `CREW_SPEED_POSE=off` is the before half. Shares Gradle's build outputs: run nothing else meanwhile ([`verification/issue-513-crew-speed/`](verification/issue-513-crew-speed/README.md)) |
  | `scripts/multiplayer-ship-sync-smoke.sh` | [ADR-0145](docs/decisions/0145-one-valkyrien-skies-identity-per-player-across-respawns.md)'s live acceptance with **two real clients** under Xvfb (`:93`, `:92`), on a dedicated server or (`SHIP_SYNC_HOST=integrated`) with client A hosting its own world opened to LAN, judged by `scripts/multiplayer-ship-sync-judge.py` with PASS/FAIL per assertion. It replays the 2026-10-30 playtest: ships spawned in `voidcraft:space`, a player suffocated in vacuum twice and `/kill`ed once (each time respawned in the overworld and `/tp`'d back), three never-seen ships despawned in one tick, a dimension round trip, and a reconnect followed by another death. Harness-only mixins log every ship create and remove the server sends and every one each client applies. At 13 checks each client must hold exactly what it was sent and no ship of another dimension, and no client may log a duplicate create or an unknown-ship delta. `SHIP_SYNC_WITHOUT_FIX=1` takes the fix's two mixins out for the before half ([`verification/multiplayer-ship-sync/`](verification/multiplayer-ship-sync/README.md)) |
  | `scripts/multiplayer-ship-columns-smoke.sh` | [ADR-0146](docs/decisions/0146-every-player-sent-the-same-ship-data-delta.md)'s live acceptance with **two real clients** under Xvfb (`:91`, `:90`), with client A hosting its own world opened to LAN (default) or on a dedicated server (`SHIP_COLUMNS_HOST=dedicated`), judged by `scripts/multiplayer-ship-columns-judge.py` with PASS/FAIL per assertion. B spawns an Endeavour, A a Strake and B a second Strake beside both players; at the check each client's census of every ship (active chunk columns, blocks and their digest, solid columns not drawn, shipyard box) must equal the server's, each client's first create of a ship must predate her growth (so a run cannot pass without exercising the defect), and a witness on VS's network pass (`Et.i()`) must show players diffed for the same ships sent the same bytes (length and CRC32). Each ship is checked and photographed beside both players. `SHIP_COLUMNS_WITHOUT_FIX=1` takes the fix's mixin out for the before half ([`verification/multiplayer-ship-columns/`](verification/multiplayer-ship-columns/README.md)) |
  | `scripts/automation-console-smoke.sh` | ADR-0147's live check of the Automation Console on a dedicated server over two boots: Return Fire switched off per ship, a starter rule added, switched on and RUN, its ALL STOP pressed from a server seat at the cascade hull's own Helm and applied, and the rules and switches back from `<world>/voidcraft/automation/` after a restart, the file deleted once the ship is back to every switch on and no rules. Waiting for a pilot, a hit-triggered rule and match suspension are `ShipAutomationIntegrationTest` |
  | `scripts/torpedo-cascade-smoke.sh` | a real torpedo, fired through the Tactical station pipeline on four dedicated-server boots, breaches Issue #31's hull, isolates its forward power run, closes its blast door, and survives restarts — including one mid-cascade — with nothing lost or repeated ([ADR-0055](docs/decisions/0055-live-fire-server-seats-and-the-cascade-rig.md)) |
  | `scripts/bug-recorder-smoke.sh` | Issue #607's live acceptance for the Bug Recorder ([ADR-0159](docs/decisions/0159-bug-recorder-and-replay.md)), on a dedicated server with one real client under Xvfb (`:89`) driven by `verification/bug-recorder/RecorderDriver.java.txt`, judged by `scripts/bug-recorder-judge.py` with PASS/FAIL per assertion: the Endeavour's Tactical and Helm presses and a fixture plate's Tactical presses recorded through the recorder screen's own buttons, each press joined to the console it reached, its submit and its drain; a marked incident; the exported ZIP's files and no chat; the recording replayed and compared; the Detailed scope's menu data; a deopped player refused the server trace; frame and tick percentiles off, Normal and Detailed. `BUG_REPLAY=<recording.json>` replays a given file instead. Shares Gradle's build outputs: run nothing else meanwhile |
  | `python3 scripts/protected-jar-live.py` | not part of `build`: Issue #702's protected jar run the way a jar is run (a packaged dedicated server and Loom's production client, never `runServer`/`runClient`), beside the unprotected jar: ship systems and a flight on a fixture hull; `scenario dogfight` fought by a protected client against a protected and an unprotected server, with the protected jar's mixins applied to exactly the unprotected jar's targets; Sodium and Iris; pre-obfuscation V1/V2/V3 crew fixtures decoded through the mapping and a ReTrace; a Vineflower decompilation; and the Tempest's whole-tick cost. See [`verification/protected-jar/README.md`](verification/protected-jar/README.md) |
  | `./gradlew verifyProtectedJar` | not part of `build`: Issue #702's protected jar (`protectedJar`: ProGuard, rename only, after `remapJar`, against the intermediary Minecraft widened as at run time) checked against its input by `scripts/protected-jar-check.py`: resources byte-identical, every inventory class kept as its rule says, most classes and methods renamed, no local variable tables, line numbers and reflective attributes kept ([`docs/obfuscation.md`](docs/obfuscation.md), [ADR-0162](docs/decisions/0162-rename-only-obfuscation-of-the-distributed-jar.md)). The mapping in `build/obfuscation/` is private |
  | `./gradlew checkShipFlightBaseline` | every ship's recorded flight in [`verification/ship-engine/flight-baseline/`](verification/ship-engine/flight-baseline/README.md) follows from the samples kept beside it and covers both dimensions or says why not, and the recorder and `scripts/ship-flight-compare.py` refuse a ship that accelerates, starts, holds still, turns or stops differently, a ship that lost engines, a recording of other code, a missing measurement, wrong units and a truncated recording |
  | `python3 scripts/check-player-download.py <jar> --sha256 <hex>` | not part of `build`: whether one jar may be served to players (Issue #702 stage 4): its SHA-256 is the tested one, it is a `-protected.jar` with no source and no mapping, carries `META-INF/LICENSE`, and most classes are renamed. The protected jar passes; the unprotected and sources jars fail. See [`docs/obfuscation-release.md`](docs/obfuscation-release.md) |
  | `python3 scripts/planet-transition-smoke.py --round-trip` | Issue #39's live planet transition acceptance ([ADR-0163](docs/decisions/0163-planet-orbit-and-surface-transitions.md)), on a dedicated server with **two real clients** under Xvfb (`:86`, `:85`), judged by `python3 scripts/planet-transition-judge.py round-trip` with PASS/FAIL per assertion: a two-deck powered hull with two chests is captured from Earth's upper orbit into the Overworld and released back to space twice (one native move each, engine and hull census agreeing on the owner, component/power/cargo digests matching, velocities surviving the move, one ship identity, cargo and crew inventories exactly once), lands by ordinary physics, leaves B behind in space and on the surface, and places A, offline during the ascent, aboard when A rejoins. `--fault-matrix` kills the server with SIGKILL at every durable stage and judges recovery (`... fault-matrix`); `--boot-guard` checks corrupt and newer journals keep the world closed (`... boot-guard`). The client witness is copied in for the run: run nothing else under Gradle meanwhile. See [`verification/issue-39-planets/runtime/README.md`](verification/issue-39-planets/runtime/README.md) |
  | `python scripts/planet-visuals-live.py [--scenario cap-disc\|cubes-off]` | Issue #40's live acceptance for planet visuals ([ADR-0168](docs/decisions/0168-planet-category-visuals-lod-and-diagnostics.md)), on **whatever display and GPU the machine has, Windows or Linux** (not Xvfb; run it where a real GPU is): one real client with its own singleplayer world, the showcase pack ([`verification/issue-40-planets/showcase-pack.json`](verification/issue-40-planets/showcase-pack.json)) loaded as operator content, and a witness that aims, shoots and sends commands. PASS/FAIL per assertion from the client's own log: the GL renderer (a software one is flagged); every showcase body aimed at and its frame not blank; `/voidcraftsky` naming every surface category; Gaia simple, then full, then larger at 1,200, 400 and 120 km; Luna and Jove full as cubes close up; looking straight up culls bodies as off screen; standing 150 km from Gaia on the line from Glare culls Glare as occluded; the external (third-person) view shows the same tiers and turn; the server's `space bodies` naming nine bodies and refusing no look; a real resource reload with a wrong-size map on the pack list, named once per load and ignored; and a frame-rate sample with vsync off. `--scenario cap-disc` (`-Dvoidcraft.space.bodyDetail=disc`) and `--scenario cubes-off` (`-Dvoidcraft.space.cubeBodies=off`) check the setting paths and print their frame rates beside the full one. `--keep` writes 960-pixel JPEGs under `verification/issue-40-planets/live/<tag>/`. It installs the witness for the run and removes it, and shares Gradle's outputs: run nothing else meanwhile. Results are in [`verification/issue-40-planets/README.md`](verification/issue-40-planets/README.md) |
  | `scripts/world-weather-smoke.sh` | ADR-0176 Amendment 1's live check that Earth's weather and sky stay on Earth, on a dedicated server started twice on one world (the second time while it rains) with one real client under Xvfb (`:78`), judged by `scripts/world-weather-judge.py` with PASS/FAIL per assertion: a client on Luna, in the Nether and in space sees none of Earth's storm; no clouds, sunrise colours or Earth moon over Luna and Mars, and the Sun two thirds as wide over Mars; snow falls at y 250 and 300 and nothing falls from y 400 to 5,000; rain puts out a burning player at y 260 and not at y 460; no snow blocks on a ship at y 700 over Earth, on a ship and a roof at y 500 in space (lower down space is too warm for snow and the test would prove nothing), or on Luna and Mars; no dust mote in a ship's room or a room of world blocks, though the same measure finds them in open space. `WORLD_WEATHER_MODS` adds client mod jars such as Sodium and Iris. `WeatherMixinRegistrationTest` (`registryTest`, on every build) asks the woven game classes the same rules. Shares Gradle's build outputs: run nothing else meanwhile ([`verification/world-weather/`](verification/world-weather/README.md)) |
  | `scripts/gate-failure-experiments.sh` | every gate above still fails on a seeded defect |
  | `./gradlew capitalScenarioTest` | not part of `build`: the `@Tag("capital")` in-process tests with a 4 GB heap — the million-block USS Cosco and the 244,000-block USS Tempest built, fitted and boarded through `scenario sandbox ship cosco` and `... ship tempest` ([`docs/uss-cosco.md`](docs/uss-cosco.md), [`docs/uss-tempest.md`](docs/uss-tempest.md)) |

  [`CONTRIBUTING.md`](CONTRIBUTING.md) documents each of these, the dependency-update flow, and troubleshooting. Never pass `--write-locks`, `--refresh-dependencies`, or `--write-verification-metadata` outside the deliberate update flow: those flags rewrite the state the gates exist to protect.
- **Independent review by a separate agent context is the review bar, and it is
  met by the same model family.** It counts when the reviewer actually found
  issues and those issues were fixed and *re-verified by execution* — a review
  that ran and found nothing is not evidence, and neither is a fix nobody re-ran.
  Give concurrent reviewers deliberately different briefs; on Issue #6 two
  same-family reviewers with different briefs found disjoint sets of real
  blockers, which is where the value came from. **Cross-model review is not
  required unless the repository owner asks for it**, including on an issue
  labelled `review:cross-model` — ADR-0002 Decision D8's text still says
  otherwise and would need a superseding record to match. When a record demands a
  review that did not happen, say so and name what the work *was* reviewed by;
  never relabel a same-family review as cross-model to close a checklist item.
- **Every new feature is checked for Lumen** (owner's rule, 2026-11-28). When a change adds or changes something
  a crew member can do or read at a console (a station command kind, a console page, a status a console shows),
  decide in the same change whether Lumen, the ship computer, should be able to do or read it too. If it should,
  add the tool in the same pull request: an action is exactly the station command a console key already sends,
  through `ConsoleActionTool` (so the seat's role, lease, claims and every consent the feature needs, such as a
  crew member's agreement, the Captain's authorization or a server config switch, still decide it), and a read
  shows only what that console shows its own seat. Add a `voidcraft_manual` topic when the feature needs
  explaining, and keep the catalog under `LumenReply.MAX_TOOLS` by giving a family one tool with a choice rather
  than one tool per key. If Lumen should not have it (for example it bypasses a person's consent, or reveals what
  the crew cannot see), say why in the pull request. See [`docs/lumen.md`](docs/lumen.md) ("Tools").
- Profile before claiming a performance improvement. Include fixture, hardware/runtime context, before/after measurements, percentiles, allocation/network data where relevant, and the profiler or harness used.
- For asynchronous work, prove that snapshots are immutable or safely owned, budgets are bounded, cancellation/staleness is handled, and world mutation returns to the authoritative server thread.
- Validate client-only and dedicated-server paths separately whenever rendering, networking, classloading, native libraries, or environment detection is involved.
- **Owner's rule (2026-11-29): anything that touches the operating system must be double- and triple-checked to work
  on both Windows and Linux.** That covers files and directories (fsync, directory channels, atomic moves, locks,
  path case, separators, reserved names), processes, native libraries, sockets and environment detection. The owner
  plays on Windows; every live rig here runs on Linux. ADR-0170 A6 is why: `DurablePlanetFile` forced a directory
  with `FileChannel.open(dir, READ)`, which Windows refuses, so on Windows Earth, Luna and Mars never bound and no
  ship ever crossed, while every Linux test and live run passed. For such a change:
  - write Java tests that exercise the Windows behaviour (inject the exception Windows throws, e.g.
    `AccessDeniedException` from opening a directory) and the Linux behaviour, as `DurablePlanetFileWindowsTest` does;
  - run the whole test suite (`./gradlew build`), not only the new tests;
  - follow the existing cross-platform pattern rather than inventing one (every other store already tolerates the
    missing directory force on Windows);
  - say plainly in the pull request which platforms were actually run, and ask the owner for a Windows run when
    none was.
- Reuse the `voidcraft-prime-shared-runner` concurrency group on self-hosted workflows until `docs/RUNNERS.md` records an approved capacity change. Do not run untrusted fork code on the persistent runner pool.

## Documentation and project state

- Update architecture or technology documentation when a boundary, dependency, data model, or invariant changes.
- Update `VISION.md` only when merged work changes project status, a milestone, a major decision, or a blocker.
- Update `README.md` in the same change that makes it stale. The README is the public summary of where the mod is: the status paragraph, the system table, the snapshot counts (commits, ADRs, Java files, tests, blocks, channels, verification directories, scripts), the release channels, the licence line and the roadmap. Take each claim from `VISION.md`, the ADRs and the code rather than from memory. Where the README and `VISION.md` disagree, `VISION.md` wins and the README is the thing to fix. Refresh the snapshot counts when they drift, and do not add a README claim that no code, script, or ADR backs.
- Check a roadmap box only when its stated outcome is complete and verified.
- Link material decisions to the implementing issue and pull request. Prefer a small architecture decision record when a choice is difficult to reverse.
- Keep the GitHub issue's dependency relationships accurate; do not use a stale `blocked` label as a substitute for native dependencies.

## Server operations

- See [`docs/server-operations.md`](docs/server-operations.md) for the alpha server config, boot checks,
  `/vcadmin`, and match health records.

## Skills

- [`.claude/skills/`](.claude/skills/README.md) holds reusable how-to guides for work that comes up again in this
  repository. Claude Code loads them by itself; every other agent looks at the list there and reads the matching
  `SKILL.md` before starting. The first is
  [copying a movie into the game](.claude/skills/copying-a-movie-into-the-game/SKILL.md): how an artifact page's look,
  camera, motion and sounds are brought into Minecraft. When you work out a method that others will need again, add a
  skill there in the same pull request.

## Developer tooling

- **One ship engine binding** ([`modules/voidcraft-bootstrap/README.md`](modules/voidcraft-bootstrap/README.md)): in
  `voidcraft-bootstrap` only `dev.voidcraft.bootstrap.engine.vs` may name `dev.voidcraft.adapter.vs`, and only
  `ShipEngines` may name that binding. Everything else takes the smallest of the engine package's interfaces
  (`ShipApi`, `ReplicatedShips`, `ShipMoves` and the rest). The `confine` and `forbid-text` lines in
  `module-rules.txt` enforce it in both architecture gates, in types, strings and resources
  (`SHIP_ENGINE_OUTSIDE_BINDING`, `SHIP_ENGINE_NAMESPACE`), and `ShipEngineBindingTest` and
  `ShipEngineBindingBytecodeTest` in `build-tools` prove they bite.

- **Server tick profiler**. See [in-game controls, timing boundaries and access](docs/tps-profiler.md)
  and [the fleet benchmark and client smoke](verification/tps-profiler/README.md). Extend the
  existing P0-P10 work markers when adding a new tick subsystem.

- **Repair drone navigation** (#803): [the runtime contract and live matrix](docs/drone-navigation.md) describes
  bounded planning, shape/world collision, retained jobs, traffic and console diagnostics. Use
  [`verification/repair-drone-live/bastion/README.md`](verification/repair-drone-live/bastion/README.md) for the
  selected-ship material-and-redock witness. A passed judge fixture or compiled witness is not live acceptance.

- **Adaptive viewscreen verification** (#626): `python3 verification/issue-626-adaptive-viewscreens/capture.py`
  checks native picture sizes, GL state, pass on/off samples and 50 preset transitions using an isolated compiled
  client copy. Generate normal client launch metadata first and run no Gradle work during capture. See
  [`verification/issue-626-adaptive-viewscreens/README.md`](verification/issue-626-adaptive-viewscreens/README.md);
  the owner deferred real GPU qualification to a local laptop agent, so #626 remains open for it.

- **Ship engine inventories** ([`docs/ship-engine-inventory.md`](docs/ship-engine-inventory.md), ADR-0183): every VS
  patch, Voidcraft mixin and crash source has a row that says keep, rework, drop or scrap. `ShipEngineInventoryTest` and
  `VsPatchInventoryTest` (part of `build`) fail when a new mixin, or a source that uses the collision or contact types,
  has none; add the row in the same change. A crash source that uses none of those types is not seen: add its row
  yourself.

- **Hull surface index** (#661/A8, [ADR-0164](docs/decisions/0164-hull-surface-index.md)): `HullSurfaceIndex` answers
  which cells of a demanded hull near a ship-local box are occupied and exterior, exact on every hull (Cosco included),
  `UNKNOWN`/`STALE` when it does not know. Consumers act only on `CURRENT`. `/voidcraftdev surface <ship> demand|query`
  and `inspect surface <ship>`; see [`docs/dev-commands.md`](docs/dev-commands.md). Capital measurements are
  `HullSurfaceIndexCapitalTest` (`capitalScenarioTest`).

- **Collision range** (#659/A6): `/voidcraftdev collide` builds its own terrain/material fixtures, launches or observes
  one/two ships and records raw physics steps and bounded block digests. Reset owns only its fixtures, ships and new
  chunk tickets. [Commands, limits and evidence](docs/collision-range.md); no damage, no A2 witness and no capital
  claim while #599 is open. `CollisionBodyPort` is the developer seam; engine types remain in `VsCollisionBodies`.

- **Engine contact feasibility** (#644/A1, [ADR-0166](docs/decisions/0166-engine-contact-feasibility.md)): range
  recordings are schema 3 and carry the engine's own `@VsBeta` collision events raw (`VsNativeContacts`, listeners
  only while a case records). Krunch Classic, the default, reports none; no backend reports an impulse.
  `scripts/collision-range-smoke.sh a1-...` runs the feasibility cases (`COLLISION_BACKEND=KRUNCH_JOLT|KRUNCH_PHYSX`,
  `COLLISION_WORLD_RESIDENCY=false`); `scripts/collision-feasibility-analyze.py` prints every ADR number, and
  `--compare` two runs. Evidence: `verification/collision-feasibility/`. Same Gradle rule as the range.

- `python scripts/helm-camera-smoke.py --prepare` runs Issue #518's real-client moving-hull camera checks;
  `--negative` reproduces the unchecked eye in generated classes only. Run without concurrent Gradle work.
  See [`verification/issue-518-helm-camera/README.md`](verification/issue-518-helm-camera/README.md).

- `python scripts/large-hull-visibility-smoke.py --prepare` runs Issue #494's real-client hull
  census and framebuffer captures for Strake, Tempest, Cosco and the Endeavour control. Run it
  without concurrent Gradle work: its temporary witness occupies generated outputs, restored on
  exit. It checks exact server/client blocks and active columns in fresh worlds without a reload
  or remesh. See `verification/issue-494-large-hulls/README.md` and ADR-0127.

- `python3 scripts/asset_pipeline.py export|verify` generates and checks Issue #424's
  Blockbench sample assets; `./gradlew checkAssetPipeline` runs source/export drift
  and seeded-defect tests on every build. See
  [`verification/issue-424-asset-pipeline/README.md`](verification/issue-424-asset-pipeline/README.md)
  for editing limits and the real-client screenshot harness.

- The supercapital and strategic models are generated: `python3 scripts/render-five-class-weapons.py`, `...-flak.py`,
  `...-machines.py` and `...-textures.py` (`--check`, `--preview DIR`), on the shared kit `scripts/five_class_models.py`
  (`sheet DIR` draws a family's five classes side by side). `checkAssetPipeline` runs every check and its tests. The look,
  the quad budgets and how to add a family are in [`docs/design/five-class-model-look.md`](docs/design/five-class-model-look.md).

- `/voidcraftdev lint <ship> [ship-class]` runs Issue #138's read-only shipyard checks over
  published power, propulsion, atmosphere, shield, component, and station views. It reports
  `[PASS]`/`[WARN]`/`[FAIL]` lines with ship-local coordinates and a `LINT_JSON` record, and
  stays behind the existing dev-command flag and permission-level-4 gate. See
  [`docs/dev-commands.md`](docs/dev-commands.md); `scripts/shipyard-lint-smoke.sh` captures a
  clean fixture and broken hull on a real dedicated server.

- A developer-only, permission-gated in-game command suite (`/voidcraftdev`) exists for exercising
  already-implemented systems — ships, components, power, reactors, shields, propulsion, stations —
  against a normal Minecraft world. It is off by default behind `-Dvoidcraft.devCommands=true` and
  additionally requires permission level 4. `/voidcraftdev ship spawnfixture` creates the real
  Valkyrien Skies ship the rest of the suite needs, so the whole flow works from a fresh world; it
  does so through the supported assembler-item workflow, because 2.4.11 still publishes no
  ship-creation API. See [`docs/dev-commands.md`](docs/dev-commands.md) for the exact command
  reference, the fixture rig it installs, what was verified against the pinned Valkyrien Skies jar,
  and a manual test walkthrough.
- `-Dvoidcraft.bridgeDiagnostics=true` raises the physical bridge console's diagnostics from
  `DEBUG` to `INFO` — binding and seating, what stages 0 to 3 answered when a key was pressed, and
  what stages 5 to 10 decided a tick later (`StationCommandDiagnostics`), which is where a refused
  command actually lands and which nothing reported before. It is the flag to reach for when a Helm or Engineering console opens
  nothing when right-clicked: it names which of no owning ship, unreadable ship frame, conflicting
  station cell, refused session, or refused lease actually happened, once per console per change.
  `scripts/station-binding-smoke.sh` drives the whole flow against a real dedicated server. See
  [`docs/dev-commands.md`](docs/dev-commands.md) and
  [ADR-0026](docs/decisions/0026-placed-block-ship-ownership.md).
- `/voidcraftdev inspect flight <ship>` prints the whole flight chain on one screen, in the order a
  Forward press travels it: the live Helm stick, the demanded acceleration, the allocation outcome,
  the achieved wrench, the actuator frame P10 published, what the physics thread consumed and
  applied, whether Valkyrien Skies has the body pinned static or asleep, the body's own speed
  either side of the step, and what `kinematicsOf` answers. It is the command to reach for when a
  ship will not move: every link had a diagnostic before and none of them shared a screen, so
  "where does the command stop being a command" needed four inspectors correlated by hand.
  `scripts/helm-flight-smoke.sh` asserts the same chain against a real dedicated server —
  including that a forward maneuver actually moves the hull — and `docs/dev-commands.md` has
  a line-by-line table of what each wrong line means. `/voidcraftdev helm <ship> <maneuver>`
  is what that smoke flies with: it takes the stick with a server-origin grant, bypassing
  the station lease a console would hold and nothing else, because a headless server has no
  player to stand at a console block.
- `/voidcraftdev helm <ship> throttle <0-100>` and `/voidcraftdev helm <ship> autopilot
  <off|hold|cruise|goto x y z|approach|follow>` drive Issue #283's throttle lever and autopilot with the
  same server grant; `approach`/`follow` use the target a seat at the ship's Helm console selected.
  `inspect flight` line `1a nav:` (and `inspect helm`) reports the lever and what the autopilot is
  doing and why it last let go. Players use `/helm goto x y z` and `/helm autopilot …` from a seated
  Helm console instead — not a dev command, lease-checked. See
  [`docs/helm-console.md`](docs/helm-console.md), [`docs/dev-commands.md`](docs/dev-commands.md) and
  [ADR-0077](docs/decisions/0077-helm-throttle-autopilot-and-navigation-target.md);
  `EndeavourAutopilotTest` is the in-process flight to a waypoint. A course the autopilot is flying
  when its pilot closes the console or logs out is flown on by `CourseKeeper`'s server seat until the
  crew take the Helm back or the autopilot lets go; `inspect helm` reads `helm course kept …`
  ([ADR-0091](docs/decisions/0091-helm-courses-that-outlive-their-pilot.md),
  `CourseKeeperIntegrationTest`); an APPROACH or FOLLOW handed back is re-aimed at the crew seat's own
  contact. The Helm's FLIGHT page also divides her power between engines, shields and weapons in twelve
  pips (`helm.set_power_distribution`); `1a nav:` ends `power=E4 S4 W4`
  ([ADR-0098](docs/decisions/0098-helm-power-distribution-and-courses-handed-back.md)).
  The Helm's flight view (V, or the VIEW tab) puts the panel away for a chase camera, a flight strip and a
  heading-up navigation plot, and flies her from the keyboard
  ([ADR-0099](docs/decisions/0099-helm-flight-view.md), `HelmFlightHudTest`).
  `verification/helm-course/capture.sh` clicks out of every kind of course, clicks the pips, and flies from the
  flight view, in a real client.
- `scripts/block-built-flight-smoke.sh` is the same chain for a hull nobody installed a fixture on.
  It assembles a real Valkyrien Skies ship, asserts the hull has **no** actuators, places
  `voidcraft:thruster` and `voidcraft:main_engine` blocks in the ship's own shipyard region with
  `/setblock`, and then asserts from the server's own `inspect component` output that each nozzle
  authored thrust on the *opposite* axis, that rotating a block re-authors that axis, and that
  breaking one removes exactly its own actuator. It asserts that `fixture install` never ran,
  because a run that quietly installed one would be measuring the fixture instead of the
  placement path — which is precisely how the placement path stayed absent from Issue #12 to
  Issue #157 with every gate green. It never places a power block either, so its own thrusters are
  correctly `POWER_STARVED` — that is this script's own scope, not a remaining gap:
  `scripts/power-block-flight-smoke.sh` (Issue #127) is the run that builds a power trunk beside a
  placed thruster and asserts the same actuator becomes fed. See
  [`docs/dev-commands.md`](docs/dev-commands.md) and
  [ADR-0046](docs/decisions/0046-placed-thruster-orientation-and-discovery-refusal.md).
- `scripts/power-block-flight-smoke.sh` places `voidcraft:power_generator` (or `reactor_core`),
  conduit, `voidcraft:power_breaker`, `voidcraft:power_storage`, and `voidcraft:power_consumer`
  blocks into one connected trunk beside a placed thruster on a real dedicated server, and
  asserts from `inspect power` and `inspect propulsion` that the network forms with the declared
  generation/storage/demand the placed blocks name, that the thruster stops reporting
  `POWER_STARVED`, and that opening the placed breaker through `/voidcraftdev power breaker`
  isolates the network exactly as a fixture-installed breaker does — closing the gap
  `block-built-flight-smoke.sh` named. See [`docs/dev-commands.md`](docs/dev-commands.md) and
  [ADR-0047](docs/decisions/0047-placed-power-blocks-and-the-reactor-core.md).
- `scripts/block-built-sensor-smoke.sh` assembles a real Valkyrien Skies hull, places a reactor
  core, conduit, `voidcraft:search_array`, and `voidcraft:survey_array`, and reads the server's
  own `inspect component`/`inspect power` output to assert each array's block provenance,
  facing-derived ship-local axis, sensor/power invalidations, rotation, and removal. A headless
  console has no seated observer, so the same server-authoritative per-observer sweep and
  disclosure checks live in `SensorArrayPlacementIntegrationTest`; see
  [`docs/dev-commands.md`](docs/dev-commands.md) and
  [ADR-0054](docs/decisions/0054-placed-sensor-arrays-and-directional-sensing.md).
- `/voidcraftdev fire <ship> <mount> [target]` fires an installed or placed launcher or weapon on a
  live server **through the station command pipeline a Tactical console uses**: a server-origin seat
  (`StationAccessMode.SERVER`, which waives only proximity) at the ship's own fire-control station,
  its real lease, and the shipped handler on the next drain, whose outcome is logged.
  `/voidcraftdev door <ship> <door> <open|close|automatic>` is the Damage Control counterpart, and
  `/voidcraftdev fixture cascade <ship>` commits Issue #31's canonical multi-deck hull onto a fresh
  test plate as real blocks. `scripts/torpedo-cascade-smoke.sh` drives all three against four
  dedicated-server boots and asserts the whole cascade from `inspect` output; set
  `VOIDCRAFT_LIVE_GATE_EXPERIMENTS=1` for `scripts/gate-failure-experiments.sh` to prove it fails on
  a seeded defect. See [`docs/dev-commands.md`](docs/dev-commands.md) ("Firing at a hull on a live
  server") and [ADR-0055](docs/decisions/0055-live-fire-server-seats-and-the-cascade-rig.md).
- `/voidcraftdev tractor <ship> <emitter> <hold|pull|push|release|tow|dock> [boresight|designated]`
  (and `... strength <permille>`, `... length <metres>`) commands a tractor emitter through the same
  Tactical station pipeline and server seat as `fire`; `/voidcraftdev inspect tractor <ship>` (permissioned, like `inspect
  lock`) shows each emitter's link, strain, power, heat and last fault by name, and `inspect flight`'s
  line **4b** is the tractor wrench folded into that ship's one actuator frame.
  `scripts/block-built-tractor-smoke.sh` places an emitter on one of two hand-built hulls and
  asserts the boresight latch and equal and opposite 4b lines. See
  [`docs/tractor-beams.md`](docs/tractor-beams.md), [`docs/dev-commands.md`](docs/dev-commands.md)
  ("Towing with a tractor beam") and
  [ADR-0072](docs/decisions/0072-tractor-beam-simulation.md). `/voidcraftdev scenario tow` plays a
  shield refusal, an overstrain and a whole tow (HOLD, PULL, a Helm burn, PUSH) through the Tactical
  keys; `TractorScenarioIntegrationTest` runs it in process (1.0, 0.25x and a restart) and
  `scripts/combat-scenarios-live.sh tow` is its live run — see
  [`docs/quick-combat-scenarios.md`](docs/quick-combat-scenarios.md) ("Tow").
  `verification/tow-tour/capture.sh` films the same scenario from a real client whose camera follows
  each beat, and asserts the reel-in, tow and push from where the client draws the hulls. It passed
  live on 2026-09-28 (21/21).
  Tractor v2's emitter cycle, groups, levels, kept settings and auto catch are in
  [`docs/tractor-beams.md`](docs/tractor-beams.md) ("The emitter cycle, groups and automatic levels");
  `/voidcraftdev scenario towline|pushoff|bringin` are its movie scenarios (`TractorFilmScenarioIntegrationTest`).
  Issue #289 ([ADR-0081](docs/decisions/0081-tractor-classes-tow-and-dock.md)) adds light and capital
  emitters, TOW (a one-sided tether at the crew's tow length) and DOCK (to a hangar bay's dock cell,
  which `HangarService` names), and `/voidcraftdev scenario capture`. In it the Endeavour's capital beam
  catches a running corvette, she turns round and carries it off on a 60 m tether, and the Tender's bay
  beam docks and recovers her shuttle. `CaptureScenarioIntegrationTest` runs it in process (1.0, 0.25x and
  a restart). It has not been run live yet; its chat beats are listed in
  [`docs/quick-combat-scenarios.md`](docs/quick-combat-scenarios.md) ("Capture").
- `scripts/combat-scenario-smoke.sh` fights Issue #171's whole two-ship engagement on one dedicated
  server with one real development client under Xvfb, and records it to video. The player is put
  aboard with `/tp`. The client then flies the Helm and locks, fires and launches from the Tactical
  console by pressing its buttons. The raider shoots back through `/voidcraftdev fire`, and the
  client repairs whichever conduits the hit destroyed with a Conduit Splicer.
  `scripts/combat-scenario-assert.py` then decides each of the sixteen beats from the server's own
  `inspect` output and the client's log. The client harness (`CombatCrew`) and the server tick probe
  (`CombatTickProbe`) live in `verification/issue-171-combat-scenario/` as `.java.txt`. They are
  copied in for the run and restored on exit, as the other evidence harnesses are.
  `scripts/combat-scenario-layout.py` prints the `/fill` and `/setblock` lines for both hulls.
  `/voidcraftdev inspect component <ship> <type>` lists one component type, because a fitted combat
  hull exceeds the unfiltered listing's cap. The in-process half of the same engagement is
  `CascadeEngagementTest` and its authority, disclosure and budget siblings, which run on every
  build. See [`docs/combat-scenario.md`](docs/combat-scenario.md),
  [`docs/dev-commands.md`](docs/dev-commands.md) ("Fighting the Issue #171 engagement"), and
  [ADR-0057](docs/decisions/0057-first-playable-combat-scenario-and-its-live-rig.md).
- `/voidcraftdev scenario dogfight|ambush|damage-control` fights a whole engagement from **one
  command**: it surveys an empty arena beside the player, builds and fits the ships, seats scripted
  crews at their consoles through `StationGateway` server seats, switches the player to Creative where they stand (the
  dogfight and damage-control never move them; the ambush is fought in `voidcraft:space` and carries them there, at the
  same x, y and z, and back on `stop`, as `scenario warp` does), and runs to an outcome read from committed state;
  `scenario status` and `scenario stop` report and
  undo it. The crews are scripted demonstrations, not NPCs or enemy AI (#46, #47): the scenario
  decides when a button is pressed, the production systems decide what happens. What is
  substituted (ship creation, in-memory scoped damage claims, the repair roster, reactor caps) is
  listed in [`docs/quick-combat-scenarios.md`](docs/quick-combat-scenarios.md) and
  [ADR-0058](docs/decisions/0058-one-command-combat-scenarios.md).
  `scripts/combat-scenarios-live.sh <name> [--stop-restart]` is its live check against a real
  dedicated server and client; the in-process half is `DogfightScenarioIntegrationTest` and its two
  siblings, which run on every build. With `-Dvoidcraft.bridgeDiagnostics=true` the logger
  `voidcraft/scenario-damage` writes every hit on a scenario's ship and what it cut, in her own cells, and the
  ambush's aim at Raider B before each salvo ([ADR-0058](docs/decisions/0058-one-command-combat-scenarios.md)
  Amendment 2), so a live fight and an in-process one compare hit by hit.
- **Scenario casts** ([ADR-0138](docs/decisions/0138-scenario-casts.md)): `tow`, `capture` and `dogfight` cast their
  ships in parts (tower/towed/runner/shielded, capturer/captured/shielded, fighter/opponent). A player's bare command
  opens the cast picker (one holographic dropdown a part, `HoloDropdown`); `scenario <name> cast [<role>=<ship> ...]
  [at x y z]` names them and skips it, and a bare `cast` is the scenario as written, which scripts and harnesses type.
  `CastHull` is the catalog of castable hulls and their builds; each scenario keeps its own refits. The default casts are
  fingerprinted by `ScenarioDefaultCastSnapshotTest`; `TowCastIntegrationTest`, `CaptureCastIntegrationTest`,
  `DogfightCastIntegrationTest` and the capital `DogfightTempestCastTest` run every option, and
  `verification/scenario-cast-picker/capture.sh` is the real-client check of the picker.
- `/voidcraftdev ship spawn <kind> [x y z]` builds a ship beside the player or near the requested point.
  See [the full list of hulls](docs/dev-commands.md) for the Endeavour and Resolution refits, the Cosco and
  other choices. This leaves running scenarios and their ships alone. `ship spawned` lists them.
  `ship despawn <number|all>` takes one away with its pad and chunks. `ShipSpawnService` runs each spawn as its own run from the sandbox's own build steps; see
  [`docs/dev-commands.md`](docs/dev-commands.md) ("Spawning a ship beside you") and
  `ShipSpawnServiceTest`. `scripts/strake-live-smoke.sh` asserts Strake STANDARD phasers/tractor and
  Endeavour LIGHT phasers/tractor on a dedicated server. `verification/strake-tour/capture.sh` is the real-client tour of the redesigned hull (stills in
  `captures/`; `STRAKE_FILM=1` films it); see [`docs/uss-strake.md`](docs/uss-strake.md).
- `/voidcraftdev ship select <here|id>` then `/voidcraftdev ship copy` (or `ship copy <here|id>`) builds a second,
  independent ship from the blocks any ship holds *now*, beside her: `ShipScan` reads her section by section within a
  per-tick budget, the copy is streamed by the same build every spawn uses, and production discovery authors her
  components, so nothing of the source's runtime state crosses. It is an ordinary spawn (`ship spawned`, `ship despawn`).
  Block state properties other than the facing cross the Ship API ([ADR-0144](docs/decisions/0144-block-state-properties-across-the-ship-api.md));
  the ones Voidcraft's simulation paints on its own blocks do not (`CopiedBlockState`). See
  [`docs/dev-commands.md`](docs/dev-commands.md) ("Copying a ship") and `ShipCopyIntegrationTest`.
- **Command seats** ([ADR-0129](docs/decisions/0129-command-seats-seat-entity-and-seated-lifecycle.md) to
  [ADR-0131](docs/decisions/0131-seat-hologram-rig-and-display-classes.md)): `voidcraft:conn_seat` (role CONN, every
  domain) and `voidcraft:command_chair` (CAPTAIN) are chairs a player right-clicks to sit in. They ride a seat entity in
  the shipyard. `voidcraft:seat_command` and `voidcraft:seat_status` carry seated input and console words. A world-space
  hologram rig boots round the pilot, and the canopy overlay is drawn over the view. STAND and RELEASE are lifecycle
  requests that nothing can refuse, with a server-side failsafe of shift held 2 s. `/voidcraftdev ship spawn halcyon` and
  `/voidcraftdev scenario solo` build the single-seat Halcyon runabout ([`docs/halcyon.md`](docs/halcyon.md)).
  `-Dvoidcraft.bridgeDiagnostics=true` logs every seat command on `voidcraft/seat`.
  Seated in the Captain's chair, K/N/M/. claim the Helm, Tactical, Engineering or Science console's controls and `,`
  hands them back ([ADR-0132](docs/decisions/0132-captain-console-claims.md), `ConsoleClaimsTest`).
  `scripts/solo-shuttle-smoke.sh` is the dedicated-server acceptance of the whole solo seat, judged from the server's
  output (`verification/solo-shuttle/`).
  V while seated is the chase view behind the ship, over Valkyrien Skies' mounted camera (`SeatChaseView`,
  `GameRendererSeatChaseMixin`; ADR-0129 Amendment 2).
  `verification/command-seat/capture.sh` is the real-client check: sit, boot, look round, designate, fire, black
  out, stand up. See [`docs/command-experience.md`](docs/command-experience.md).
  In first person the seat's readouts are a screen HUD (`SeatScreenHud`), and the hotbar and crosshair are
  hidden. The Halcyon's canopy uses the `canopy_glass`/`canopy_slope`/`hull_slope` blocks, which
  `scripts/render-hull-shapes.py` generates (ADR-0131 Amendment 1). `verification/command-cockpit/capture.sh`
  photographs and films her cockpit and a fight with the drone in `voidcraft:space` (`COCKPIT_SIZE=1920x1080` for
  GUI scale 3).
  Both chairs' models are generated from the approved design: `scripts/chair_design.py` is the design, and
  `python3 scripts/render-command-chairs.py` then `python3 scripts/asset_pipeline.py export` rebuild them (ADR-0129
  Amendment 1). `verification/chair-concepts/capture.sh` photographs them in the Halcyon and on the Endeavour's bridge.
- **Lumen, the ship computer** ([ADR-0136](docs/decisions/0136-lumen-ship-computer.md),
  [ADR-0137](docs/decisions/0137-computer-control-yielding-claims-and-the-shipboard-link.md),
  [ADR-0141](docs/decisions/0141-every-ship-its-own-computer.md)): `voidcraft:computer_core`
  (8 W; the computer runs while one is intact and served) and `voidcraft:computer_station` (role `voidcraft:computer`).
  `voidcraft:lumen_request`/`lumen_reply` (wire version 2) carry its tool catalog and calls, and name which ship's
  computer the player is with. Each ship has one computer seat of her own (`ShipComputerSeats`, a SERVER session at
  her Computer Station under the ship's actor): every call is a station command through `StationGateway` from the
  speaker's own console when it holds the controls, else from that seat, which takes a console nobody attends by a
  yielding claim as part of the order (`ControlTaking`), gives way to any crew member and to the Captain, and keeps
  running after the speaker leaves. Each ship's computer keeps its own conversation; a call meant for the ship the
  speaker left is refused (`WRONG_COMPUTER`). Inference runs on the player's client or at their chosen cloud provider,
  never on the server. `config/voidcraft-lumen.properties` (`enabled`; `link=false` answers only at a station) or
  `-Dvoidcraft.lumen=off` / `-Dvoidcraft.lumen.link=off`. A line starting with `/`
  in its chat is the typed console, which runs a tool by name with no model. `./gradlew lumenLiveEval`
  (`LUMEN_EVAL_KEY_FILE`, `LUMEN_EVAL_MODELS`, `LUMEN_EVAL_LOCAL`; not part of `build`) runs four orders against a
  real model and judges them from the simulated ship's state. `python3 scripts/render-computer-blocks.py` rebuilds the
  two blocks' models (`checkComputerBlocks` checks them). Lumen's Voice settings' **Enable Wake Word** (Issue #522,
  [ADR-0139](docs/decisions/0139-lumen-wake-word.md)) listens for "Lumen" with sherpa-onnx's keyword spotter, on the
  player's machine and only aboard a ship whose computer works, and confirms it with Moonshine's transcript
  (`WakeWordListener`). See [`docs/lumen.md`](docs/lumen.md).
- **Lumen's voice, without a person at the microphone** (Issue #526): `-Dvoidcraft.lumen.dev.micWav=<file.wav>` makes
  every microphone Lumen opens hear that WAV at real-time pace, then silence, and `-Dvoidcraft.lumen.dev.speakerTee=<dir>`
  also writes every clip it plays (chime, acknowledgement, reply sentences, preview) there as numbered WAVs; both are off
  unless set and log a warning when on. `LUMEN_VOICE_GAME_DIR=<a copied game dir> ./gradlew lumenLiveEval --tests
  "*LumenVoiceLiveCheck"` (not part of `build`; it repairs the runtime in that directory, so never a player's own) runs
  the real sherpa-onnx programs, models, speaker and default microphone, and times every step. On Windows the speech
  runtime's DLLs are put beside its programs (`SherpaInstall`), and `LocalVoice` checks the runtime once a session
  before first use. See [`docs/lumen.md`](docs/lumen.md) ("Testing voice without a microphone").
- **Lumen in a real client** (Issue #526, [ADR-0141](docs/decisions/0141-every-ship-its-own-computer.md)):
  `python verification/lumen-live/run.py` flies `LumenTour`: each ship's own computer, an order from the bridge floor,
  the orders that outlive the speaker, a helmsman taking the Helm back, and a destroyed core, all judged by the
  server's `inspect` output. `--ai` flies `LumenAiTour` instead, which gives plain-word orders to the local Gemma 4 E4B
  on the recommended GPU backend. `python scripts/lumen-ui-smoke.py` photographs and audits the Voidcraft menu, the
  Computer Station, the G overlay and the pause menu at several sizes, in a game directory of its own (build
  `classes clientClasses jar` first). See [`docs/lumen.md`](docs/lumen.md) ("Real-client checks").
- **Hull silhouettes** ([ADR-0134](docs/decisions/0134-hull-silhouette-knowledge-field.md), milestone M-E): a contact
  classified at `BETTER` or `DEEP` may be sent its exterior-only voxel shell on `voidcraft:hull_silhouette`, gated by the
  `HULL_SILHOUETTE` knowledge field. The shell is built on demand by `HullSilhouetteService` (budgeted section reads)
  and chosen and rate-limited by `HullSilhouetteReplicator`. A decoy wears its launcher's shell. The seat's target glass
  draws it in place of the class glyph. `HullSilhouettePipelineTest` is the in-process proof.
- `/voidcraftdev scenario sandbox ship cosco` builds the USS Cosco (Issue #279): the generated
  million-block flagship — two bridges of eight consoles, eight airlocks the sandbox keeper minds, her
  interior blast doors put on their automatic policy (shut, opening for whoever walks up to one) by a
  scripted Damage Control crew that then stands down, and a target drone off her bow. Her plan (`CoscoHull`) is made on a daemon thread
  and kept; everything else is the streamed build of ADR-0069. She is the picker's default; scripts and
  harnesses that want the Endeavour name her (`ship endeavour`).
  See [`docs/uss-cosco.md`](docs/uss-cosco.md) (her decks, systems, measured flight, what is missing and
  the live-run commands) and [`docs/quick-combat-scenarios.md`](docs/quick-combat-scenarios.md);
  `./gradlew capitalScenarioTest` is her in-process end-to-end run; `verification/uss-cosco/capture.sh`
  is her real-client tour (picker, build time, exterior and interior frames, Tactical's Banks page, a
  flight on every axis, the stop), which raises Valkyrien Skies' ship load distances for the run and
  gives the client `-Xmx7G`. Its last run (2026-09-29, 38/47) passed everything but the flight checks after she came to rest outside the arena; see its README.
  `scenario fleet ship cosco <1-8>` fights corvettes from her. Since
  [ADR-0097](docs/decisions/0097-capital-fleet-arenas-hold-their-ground-and-their-ship.md) she is held still
  while she is streamed in, and once every ship stands only their pads and pylons stay force-loaded;
  `-Dvoidcraft.scenario.keepWholeArena=true` keeps the whole arena loaded instead. `verification/fleet-cosco/capture.sh`
  (`FLEET_COSCO_COUNT=8`) is the live run: it times every setup step, counts every server tick by phase, and
  records the server with JFR.
- `/voidcraftdev scenario sandbox ship tempest`, `scenario fleet ship tempest <1-8>` and `ship spawn tempest`
  build the USS Tempest (Issue #337, [ADR-0110](docs/decisions/0110-capital-hull-profiles-and-the-uss-tempest.md)):
  the Cosco's smaller sister, 243,709 blocks from the same generator at `HullProfile.TEMPEST` (length 256). She is
  offered beside the Cosco in the picker (the Cosco stays the sandbox's default); the Endeavour and every other
  scenario are unchanged. `docs/uss-tempest.md` has her plan, her named omissions, her flight table and a side-by-side
  of what she and the Cosco cost to run. `scripts/capital-hull-server-compare.sh <cosco|tempest> [sandbox|spawn]` is that
  measurement on a headless dedicated server (the whole server tick by window, heap, thread CPU), and
  `verification/uss-tempest/capture.sh` (57 checks, all twelve flight axes) and
  `FLEET_TEMPEST_COUNT=8 verification/fleet-tempest/capture.sh` are her real-client runs. She is not let go after her
  build (Issue #340, ADR-0110 D9 as amended): her drydock clamps (`DrydockClamp`) hold her level until the first thrust
  is published for her, and her pylons stop four blocks short of her plating so she lifts clear of them.
  `scripts/capital-rest-pose.sh <cosco|tempest> [runs]` reads either hull's rest pose from a real dedicated server over
  N boots and fails outside a 1.0 degree tolerance; `-Dvoidcraft.scenario.drydockClamp=off` (`CAPITAL_REST_CLAMP=off`)
  restores the free release it was measured against. `docs/uss-tempest.md` ("Her rest pose") has the numbers.
  ADR-0082 Amendment 3 applies the same performance rule to every hull: `CapitalHullBound.CELLS` (2,000,000)
  bounding cells or `WORKLOAD_BLOCKS` (150,000) known occupied blocks. Streamed construction announces its
  materialized workload before writes; a plain persisted marker and the supported load event protect replacement
  controllers before their first physics frame. Existing unmarked hulls use a bounded resident lower-bound count;
  incomplete reads remain retryable, and cached chunk identities are released on qualification or unload.
  Since Issue #338 (ADR-0082 Amendment 2) the adapter also empties, up to 32,768 events or 2 ms a tick per ship and
  never while the engine's own step could still be taking them (it waits for the physics callback to fire four times
  after the disable), the block-change queue Valkyrien Skies keeps filling on a capital hull's disabled drag
  controller. Bounded by argument, and measured over 829,440 block changes (about 11 minutes) on the Tempest: nothing
  here ran for days. `-Dvoidcraft.capitalDragQueue=off` (or `false`) leaves the queue alone, as before;
  `CAPITAL_SOAK_CYCLES=N CAPITAL_DRAG_QUEUE=<on|off> scripts/capital-hull-server-compare.sh <cosco|tempest> sandbox` places
  and breaks a cube of plating N times on a real dedicated server and reports the queue, the live set and the physics
  thread, with and without the drain (`docs/uss-tempest.md`, "The disabled controller's queue"), and
  `verification/issue-338-drag-queue/drain-cost.sh` costs turning the controller back on instead. The adapter's own
  code names no Valkyrien Skies implementation class (it finds the queue by shape on the live controller) but does
  read a private field of one, which ADR-0082 D6 records as an exception to ADR-0001; `VsCapitalDragRealControllerTest`
  is the one test that names the class, and `module-rules.txt` carries one `permit-test` line for it, which applies only
  under `voidcraft-adapter-vs`'s own `src/test/` tree: a production class that names it fails both architecture gates
  (Issue #390, after the owner confirmed the exception).
- `/voidcraftdev scenario shield-stress` fires two beam gunboats' volleys into a shielded target's
  one-emitter starboard and two-emitter port faces for two minutes and reports every shot in the
  shield system's own numbers (absorbed energy, collapse, charge against capacity); the run fails if
  the hull is touched while every face is up. `/voidcraftdev scenario sandbox` builds the
  *Endeavour* — every console role on one bridge, a main viewscreen, a working airlock the scenario
  cycles as the player walks up to it — with **nobody aboard** and an unguarded arena, plus a
  shielded target drone, for testing every console by hand. `/voidcraftdev scenario fleet [count]`
  puts the same crewless *Endeavour* against 1 to 8 scripted corvettes (5 by default) laid on her
  from every side, scored from committed state (`FleetScenarioIntegrationTest`).
  `-Dvoidcraft.shieldTuning=issue21`
  selects Issue #21's original shield balance (the canonical cascade smokes pass it). See
  [`docs/quick-combat-scenarios.md`](docs/quick-combat-scenarios.md),
  [`docs/dev-commands.md`](docs/dev-commands.md) ("Shield balance profiles", "Flying the Endeavour
  by hand") and
  [ADR-0063](docs/decisions/0063-shield-balance-impact-localization-and-combat-presentation.md);
  `verification/sandbox-tour/` and `verification/shield-bubble/` are their real-client
  screenshot harnesses; `verification/fleet-battle/` films `scenario fleet 5` fought from the
  Endeavour's Tactical console, and `verification/enemy-gallery/` photographs the enemy hulls'
  industrial dressing (ADR-0063 D12) in `shield-stress` and `dogfight`.
- **Fire results** (ADR-0067): every Tactical fire or launch press is answered to its seat on
  `voidcraft:fire_result` — HIT SHIELD/HULL/OWN HULL, MISS, NOT AUTHORISED, REFUSED with its reason,
  LAUNCHED, DUD — and logged with server ship keys by `voidcraft/fire-result` (DEBUG, or INFO with
  `-Dvoidcraft.bridgeDiagnostics=true`). It is the first thing to read when "the weapon fired and
  nothing happened". `-Dvoidcraft.damage.unclaimed=open|protected` (default `open`) decides whether a
  ship no claim names can be damaged. See [`docs/tactical-console.md`](docs/tactical-console.md)
  ("Firing feedback"), [`docs/damage-protection.md`](docs/damage-protection.md) and
  [ADR-0067](docs/decisions/0067-fire-result-channel.md); `BlockBuiltBlindFireIntegrationTest` is
  the in-process proof on two hand-built ships.
- `scripts/explosion-ingress-smoke.sh` is the headless live check of what vanilla TNT and creepers do to real ships
  ([ADR-0064](docs/decisions/0064-generalized-shield-damage-boundary.md)'s October 2026 amendment): a held TNT drains
  exactly its 64 energy from a live face, a radius-16 creeper collapses it and the remainder breaches the hull, a
  collapsed face lets a TNT through, an inside-envelope TNT leaves a charged face alone, and creepers of radius
  4/16/32/64 cut ever more cells of capital armour (counted with `/clone ... filtered`; 0, 1, 13 and 96 in the
  in-process test, 0, 1, 13 and 89 live: the 89 is not explained, ADR-0064). Set
  `-Dvoidcraft.bridgeDiagnostics=true` and the Fabric bridge logs one `voidcraft/explosion-ingress` line per
  explosion that reached a ship. `/voidcraftdev inspect shield <ship>` prints a `field:` line, the box the bank
  classifies against, before its six face lines; `/voidcraftdev helm <ship> power <engines|shields|weapons> <2-8>`
  (or `power balance`) moves the Helm's power pips from the console
  ([`docs/dev-commands.md`](docs/dev-commands.md)).
- `/voidcraftdev engage <ship> on|off [hostile|all]` orders ADR-0087's ENGAGE ALL (the Tactical
  console's key, button `108`): two server seats at the ship's own Tactical and Helm consoles designate,
  lock, fire and fly the autopilot against every hostile her sensors hold, one after another, until none
  is left, then hold station. Since ADR-0093 each press fires the mounts that do not bear on the target at
  the other hostiles its seat holds (`AimMode.EVERY_HOSTILE`), and the Helm flies ORBIT, circling the
  target, instead of FOLLOW. `/voidcraftdev inspect combat <ship>` shows its target, score, doctrine,
  seats and decisions, or why it last stood down. See [`docs/dev-commands.md`](docs/dev-commands.md)
  ("ENGAGE ALL from the console"), [`docs/tactical-console.md`](docs/tactical-console.md) and
  [ADR-0087](docs/decisions/0087-engage-all-ship-automation.md); `EngageAllIntegrationTest` is the
  in-process run; `EndeavourAutopilotTest.sheOrbitsTheDrone` is the ORBIT flight. Since ADR-0096 the
  console's key orders weapons free (`all`), a target whose weapons her sensors no longer show is set aside
  for one that still shows one, and her seats are server seats with no screen: nothing they know or are
  answered reaches a player. Closing the console leaves it fighting, and opening the Helm or Tactical console
  again watches it rather than standing it down; DISENGAGE, or any other control, takes it back. All of that holds
  at every Helm and Tactical console of a ship (a seat that already held its console's lease when it started, or a
  Helm lease without the flight token, is not a watcher), and the key orders what the ship's state says, not what the
  pressing seat's lease says ([ADR-0100](docs/decisions/0100-engage-all-and-kept-courses-hold-the-ships-role.md);
  `EngageAllIntegrationTest` drives a two-bridge hull). `verification/engage-console/capture.sh` presses the key from a real client and
  counts what the console's screen draws, before and after.
- `/voidcraftdev crew <ship> enlist|dismiss|suspend|disconnect|resume|order throttle|cancel ...` and
  `/voidcraftdev inspect crew <ship>` drive and read Issue #44's shared crew framework
  ([ADR-0112](docs/decisions/0112-shared-crew-work-framework.md)). Producers post tasks to a ship's board, an
  enlisted actor of the right role takes one, and it acts only from a server seat at her consoles or through the
  repair gate. It takes no console while anybody but the crew holds one of the same role on her, yields every
  console of a role the moment anybody else claims one, and its own claim stands no automation down
  (`StationCrewActions.over`). `inspect crew` names why each task was selected, rejected, retried or left, and
  why each actor is idle. Boards persist under `<world>/voidcraft/crew/` (an unreadable file is set aside as
  `.unreadable`). `CrewFrameworkIntegrationTest` is the in-process run on the Endeavour, and
  `scripts/crew-work-smoke.sh` the live one: a crew Helm order carried out on the fixture cascade hull over two
  dedicated-server boots; see [`docs/dev-commands.md`](docs/dev-commands.md) ("Crew work"). #45, #46 and #47 post
  their work onto this board rather than writing their own loops.
- `/vcmatch start [1|2] [seconds]`, `/vcmatch abort` and `/vcmatch status` run the server's one **production** match
  (Issue #313, [ADR-0122](docs/decisions/0122-production-match-runtime.md)): not a developer command, no dev flag, its
  own permission node `voidcraft.match.operator` (vanilla operator level 3 until #324; `-Dvoidcraft.match.permissionLevel`).
  `MatchRuntime` stages two sides of Endeavours (and Strakes) by the sandbox's own builds, counts down, decides
  ADR-0120 D4's outcome from ADR-0121's ship status, holds the result 30 s and resets to IDLE by itself; every participant
  is told everything and held in Adventure, never Creative. Since Issue #315
  ([ADR-0124](docs/decisions/0124-fixed-match-arena-reset-and-crash-sweep.md)) every match is fought in one fixed arena,
  by default in `voidcraft:space` at x = z = 40,000, moved with `-Dvoidcraft.match.arena=<dim>,<x>,<y>,<z>`,
  `-Dvoidcraft.match.arena.halfExtents=<x>,<y>,<z>` and `-Dvoidcraft.match.arena.spawnGap=<m>`; its bounds count a ship
  out after 10 s outside; `<world>/voidcraft/match/arena-ledger.properties` is what the crash sweep reads at boot, and
  `vcmatch status` shows the arena, the sweep's summary, the engine's `voidcraft-match-*` ships and the crew-tag count.
  NPC crew (#336) must carry the scoreboard tags `voidcraft.match.crew` and `MatchRuntime.crewTag()`. Since Issue #314 ([ADR-0123](docs/decisions/0123-match-sides-crew-gated-consoles-and-side-claims.md))
  each ship is on a side and each participant crews one ship (`MatchSideRegistry`). IFF reads allies `FRIENDLY`, a
  ship's consoles refuse anyone but her crew as `NOT_CREW`, her side is her damage claim (`FRIENDLY_FIRE`,
  `NOT_IN_MATCH`), and `MatchBlockGuard` stops every player breaking or placing on match ships and in the arena;
  `MatchSidesIntegrationTest` is the in-process proof. See [`docs/fleet-battle.md`](docs/fleet-battle.md); the in-process proof is
  `MatchRuntimeIntegrationTest` and its Fault, Abort and IdleCost siblings, and `scripts/match-loop-smoke.sh` the live one.
- `/voidcraftdev scenario hangar` builds the *Tender*, a carrier with a docked shuttle and a docked
  escape pod, and registers her bays with `HangarService` (ADR-0076). A `voidcraft:hangar_console`
  beside a bay launches, boards and recovers its craft; `/voidcraftdev hangar status|launch|board|recover|pod
  <bay>` drives the same checks without a console. A docked craft is an inert shell of blocks in her
  carrier, and a launch builds her as a new ship with the assembler item. `HangarSite` is how a
  generator lane declares a bay. See [`docs/hangars-and-shuttles.md`](docs/hangars-and-shuttles.md) and
  [ADR-0076](docs/decisions/0076-hangars-shuttles-and-escape-pods.md); `HangarServiceTest` is the
  in-process proof. `verification/hangar-tour/capture.sh` is the real-client live check: it boards,
  flies back and recovers the shuttle, and launches the pod. It passed live on 2026-09-28 (40/40).
- `/voidcraftdev timescale <0.1-1.0>|reset` slows **Voidcraft's simulation, not the server**, for
  watching a fight: the whole P0–P10 pipeline runs only on the server ticks an integer accumulator
  admits, and the Voidcraft tick is the server tick minus the ticks skipped, so every cooldown,
  recharge, flight, repair and watchdog slows together while players, chat and vanilla run at full
  speed. Valkyrien Skies hull motion is **not** slowed. Any stamp taken outside the pipeline must use
  `BridgeStationBridge.simulationTick`. See [`docs/dev-commands.md`](docs/dev-commands.md) ("Slow
  motion") and [ADR-0059](docs/decisions/0059-developer-simulation-timescale.md).
- `/voidcraftdev inspect atmosphere <ship>` prints one ship's compartment topology and its gas from
  retained authoritative state: every room's volume, boundary faces, pressure, and oxygen
  percentage, the life-support units serving it and whether they are starved, every aperture's kind,
  open state, area, endpoints, and vacuum flag, the published topology version against the live
  mirror version, the dirty and ownership flags, how many cells are still queued for classification,
  how many durable breach cells the ship carries, and what last marked the mirror dirty. One
  ship-level line reports whether the last Issue #29 solve ran or degraded and why, the active
  compartment and connection counts, and the tick's conservation ledger. It is the command
  to reach for when a room reports the wrong volume, a door will not open, a breach will not
  clear, or a room is not breathable: the backlog and last-cause lines say whether the topology is
  behind the world or actually disagrees with it, and the ledger line says whether gas is leaving
  faster than life support can replace it. Every line is derived — nothing here re-floods the ship — and bounded: the
  compartment and connection lists are capped and the cap is reported, and the one spatial answer
  (`visualize`) refuses a region above its cell limit rather than serving it. The command itself is
  gated the way the whole suite is, by `-Dvoidcraft.devCommands=true` plus permission level 4;
  `PermissionedCompartmentInspector` is the separate per-principal permission and rate boundary for
  any future caller that is not already behind that flag, because interior layout is exactly the
  state an enemy must not be able to ask for. See
  [`docs/dev-commands.md`](docs/dev-commands.md),
  [ADR-0033](docs/decisions/0033-production-compartment-topology-wiring.md), and
  [ADR-0034](docs/decisions/0034-compartment-atmosphere-pressure-oxygen-and-life-support.md).
- `/voidcraftdev inspect airlock <ship>` reports every airlock controller on one hull: the cycle's
  phase, which side it is working toward, why it is not advancing, the pump's demanded and served
  watts, the lock and the room beside it with their pressures, both apertures, the moles the pump
  moved, and the last pressure-interlock decision with the differential and the rating that decided
  it. It is the command to reach for when a lock will not let anyone through, because the three
  failures that actually happen — a pump with no watts, a room with no air to spare, and a door that
  is not allowed to open yet — are indistinguishable from inside the lock. `/voidcraftdev airlock
  cycle <ship> <controller> <interior|exterior>` and `/voidcraftdev airlock override <ship> <door>`
  drive it with a server-origin grant that replaces the station lease and the exterior-access
  entitlement a seated console would be checked for, and nothing else, exactly as `helm` replaces
  only the lease. `docs/dev-commands.md`'s "Boarding a pressurised ship from vacuum" is the
  hand-built walkthrough, and
  [ADR-0049](docs/decisions/0049-pressure-interlock-airlock-cycle-and-exterior-access.md) records the
  interlock's rating, the cycle, the exterior-access policy, and what the manual override cannot
  bypass.
- `/voidcraftdev inspect condition <ship>` prints ADR-0068's one ship condition as every bridge
  surface reads it: level, causes, intact-but-unfed equipment and Damage Control's task list. It is
  how a live run proves a hull went NOMINAL → CRITICAL under damage and back after repair. See
  [`docs/dev-commands.md`](docs/dev-commands.md) and
  [ADR-0068](docs/decisions/0068-one-ship-condition-and-honest-damage-control.md).
- `/voidcraftdev inspect status <ship>` prints ADR-0121's authoritative combat status (OPERATIONAL, MISSION_KILLED
  or DESTROYED), its cause with the damage that struck each lost piece of core equipment, and a power loss held in
  its grace; `/voidcraftdev status reset <ship>` returns it to a fresh record. ENGAGE ALL, return fire and
  `scenario fleet` read that status. See [`docs/dev-commands.md`](docs/dev-commands.md) and
  [ADR-0121](docs/decisions/0121-authoritative-ship-combat-status.md).
- `/voidcraftdev inspect sensors <ship>` prints every sensor array on one hull, one line each: type, class, which
  console sets its mode (Tactical for the fire-control array, Science for the rest), mode, heat against its limit and
  watts served, read from retained state without seeding the sweep. See [`docs/dev-commands.md`](docs/dev-commands.md)
  and [ADR-0192](docs/decisions/0192-fire-control-array-structural-scanner-and-tacticals-sensor-mode.md) (the
  fire-control array, the structural scanner, and Tactical's `sensor.set_fire_control_mode`).
- `/voidcraftdev inspect lock <ship>` reports every target lock the crew of one hull are holding:
  the lock's state and the cause that last moved it, what it delivers to guidance, how far an
  acquisition has got, its grace and retention clocks, the interference against it, and the ship
  each lock is on. It is the command to reach for when fire control will not hold a target: the
  cause distinguishes being jammed from losing the contact from never having classified it in the
  first place, and those three look identical on a console. It is the one reader that names a
  lock's target, so unlike its neighbours it is permissioned, rate-limited and audited
  (`PermissionedLockInspector`); the suite supplies a fixed `server-console` principal. See
  [`docs/dev-commands.md`](docs/dev-commands.md) and
  [ADR-0040](docs/decisions/0040-target-locks-guidance-quality-ewar-and-bounded-spoofing.md).
- `voidcraft:space` is 1,024 m tall (y -384 to 639) and a placement generation owns its band (Issue #415,
  [ADR-0113](docs/decisions/0113-a-taller-space-dimension.md)): `scripts/space-taller-migration-smoke.sh` crosses a
  pre-change world to it, `scripts/space-taller-live-smoke.sh` (a real client) builds in the new range and checks that a
  world whose band does not fit is refused, and `verification/issue-415-taller-space/` holds the measurement harness that
  decided the height (re-run on another host: see its README).
- ADR-0126's space visuals (cube stars and planets with atmospheres, clouds and rings at a visual radius, the galaxy
  backdrop, sunlight and eclipses on hulls, drifting motes, the held frame across a dimension change) each turn off by
  name for a before-and-after or a frame-time comparison: `-Dvoidcraft.space.cubeBodies=off`, `...backdrop=off`,
  `...sunlight=off`, `...motes=off` (forwarded to `runClient`). Under an active shader pack the cube bodies and sunlight
  fall back by themselves. `verification/space-visuals/capture.sh` photographs the named viewpoints from a real client
  (`SPACE_VISUALS_PROPS`, `SPACE_VISUALS_TAG`), and `python3 scripts/space-visual-scale.py` checks every visual radius
  against the approved apparent sizes. See [`docs/space-visuals-plan.md`](docs/space-visuals-plan.md) and
  [ADR-0126](docs/decisions/0126-space-visuals-presentation-and-cube-celestials.md).
- `/voidcraftdev ship space <here|id> [x y z]` (Issue #745) sends a ship and every player standing aboard her to
  `voidcraft:space` through the planet transfer's fenced native move and crew placement (`DevSpaceRelocation`,
  `VsShipAdapter.beginDeveloperRelocation`); `ship overworld <here|id> [x y z]` brings her back (by default to where
  she left), and `ship space status` says how either went. No journal, so no crash recovery. See
  [`docs/dev-commands.md`](docs/dev-commands.md) ("Sending a ship to space and back"). `scripts/ship-space-smoke.sh` is its live
  check with one real client under Xvfb (`:83`), judged by `scripts/ship-space-judge.py`; same Gradle rule.
- `/voidcraftdev space go [x y z]` puts the player who runs it in `voidcraft:space` (the default arrival is in front of the
  default pack's Cradle), and vanilla's `/execute in minecraft:overworld run tp @s ...` brings them back.
- `/voidcraftdev space content status|reload` and `/voidcraftdev space objects near|inspect` (Issue #38,
  [ADR-0109](docs/decisions/0109-space-content-framework.md)) show and reload the data-driven space content: the
  default pack in the jar plus an operator's `<world>/voidcraft/space-content.json`, validated strictly, placed
  deterministically under a generation pinned in `space-objects.dat`, and projected to each player as directions
  and apparent sizes. `objects near` and `objects inspect` report what is around you, at what level of detail, and
  *why* an object is or is not told to an observer; since slice 2 `inspect` also says whether the object is held,
  what its durable record holds, and where a derelict's chests are. `/voidcraftdev space activity` shows what is made
  real: every held object with its state and cause, the caps against what is used, the placer's counters (the most blocks
  it wrote in one tick against its budget), how often each cause has happened, and the last events, which include every
  deferral and eviction with its cause. `/voidcraftdev space objects verify <key>` compares one object's blueprint with
  the world, read only. Since slice 3, `/voidcraftdev space discoveries [player]` lists which player has discovered which
  hidden ion current (and how full the shared durable cap is), and `/voidcraftdev space vessels [bind <key> <ship> | unbind
  <key> | status | despawn <key> [revision]]` shows and sets the binding of a declared vessel to a ship, and shows and removes the vessels
  the server builds itself from a template (Issue #414, [ADR-0111](docs/decisions/0111-production-vessel-spawning-from-content.md):
  one ship, built once, found again by its label, never rebuilt; `scripts/vessel-spawn-smoke.sh` is its live proof).
  See [`docs/space-content.md`](docs/space-content.md) for the file format, the operational caps and
  their ceilings, what refuses at them, and the honest gaps; the dedicated-server smoke asserts the content boots with
  nothing refused.
- **Client-side evidence harnesses** exist for judging things a test cannot: how something
  looks. Each lives beside its captures as a `.java.txt` with a capture script, is copied into the
  source tree to run and reverted afterwards, and is deliberately not part of the mod and not a
  `/voidcraftdev` command. `verification/issue-163-lock-ui/` feeds the real `LockIndicator`
  synthetic lock reports and draws them on the title screen
  ([`docs/target-lock-ui.md`](docs/target-lock-ui.md)).
  `verification/issue-149-beam-vfx/` goes further: it creates a world, assembles the fixture ship,
  poses the camera and asks Minecraft for its own screenshots, so what it photographs is the real
  renderer against a real Valkyrien Skies hull
  ([`docs/beam-presentation.md`](docs/beam-presentation.md)).
  `verification/issue-126-repair-assets/` places the four Issue #33 repair blocks in a superflat
  world and screenshots each one, the creative-inventory tabs that hold them, and every selected-item
  name, from a real development client.
  `verification/block-render-audit/` photographs every registered `voidcraft:` block in-world, fails
  on a block that bakes to the missing model or a `missingno` quad, logs each block's baked quad count,
  and times a dense interior, a dense exterior and a solid mass of open models; run it against the
  commit a model or texture change replaces (`TREE=<worktree>`) so the #424–#427 kits arrive with
  their render cost measured.
  `verification/issue-162-tactical-console/` draws the whole redesigned Tactical console panel from
  synthetic per-observer projections in six states, and audits every frame for clipped, hidden,
  overlapping or misaligned text with the client's own font
  ([`docs/tactical-console.md`](docs/tactical-console.md)).
  `verification/issue-164-tactical-plot/` draws the HUD's tactical contact plot and the lock rows
  under it from synthetic Science reports: an empty sky, mixed confidence, stale and lost contacts,
  jamming, a decoy mixed in, colour-safe, and text alternatives off
  ([`docs/tactical-plot.md`](docs/tactical-plot.md)).
  `verification/issue-216-tactical-overlay/` draws the conformal tactical overlay (brackets, strobes,
  edge chevrons, lock rings, lead pips and stacked tags) from synthetic reports and a synthetic view in
  eight states, audits every frame's text for overlap, clipping and leaving the view with the client's
  own font, and times the overlay at its draw cap ([`docs/tactical-overlay.md`](docs/tactical-overlay.md)).
  `verification/issue-161-ship-alerts/` draws the combat HUD and the console alert strips from
  alerts pushed through the real `ShipAlertBook`, `ShipAlertProjector` and codec — a single alert, a
  mixed burst, a saturating burst, three stations, colour-safe, text alternatives off and reduced
  motion/flash — and audits every row's width with the client's own font
  ([`docs/ship-alerts.md`](docs/ship-alerts.md)).
  `verification/systems-display/` opens the Endeavour's Captain's console — the Master Systems
  Display — during `scenario fleet 3` from a real development client, presses through all seven of
  its modes, and photographs it while `shield hit`, `damage inject` and a reactor scram change her
  authoritative state
  ([`docs/ship-systems-display.md`](docs/ship-systems-display.md),
  [ADR-0061](docs/decisions/0061-whole-ship-systems-display-and-the-captains-feed.md)).
  `verification/tractor-beam-vfx/` assembles two fixture plates and photographs the real tractor beam
  renderer between them in every mode, band 3's flicker, each accessibility switch, at 120 m and
  through a break's fade ([`docs/tractor-beams.md`](docs/tractor-beams.md),
  [ADR-0073](docs/decisions/0073-tractor-beam-presentation.md)). It was run live on 2026-09-28, and all
  16 shots were taken.
  `verification/hangar-tour/` flies ADR-0076's whole hangar procedure in a real client: launch and
  board, fly her back in by autopilot, walk out through her hatch, recover, relaunch, both refusals,
  and the escape pod. It passed live on 2026-09-28 (40/40).
  Reach for one when an issue says its acceptance is judged from screenshots — and read what each one
  says it does *not* prove.
- The Tactical console's fourth page, **Target** (number key 4), draws the designated contact as a turning hologram:
  its disclosed shell (ADR-0134) or its class glyph, by `TargetProjector`, the seat HUD's own drawing
  ([ADR-0135](docs/decisions/0135-tactical-v3-target-page.md)). Since its Amendment 1 the model fills most of the page
  with a shield bubble and hull band from disclosed fields, and the lock, range and closing rate are in large type
  (`TargetPageModel` folds every value). `verification/tactical-banks/capture.sh` photographs it.
  Its Plot page's **Radar** key draws the same report on a flat, heading-up radar disc in the look of the cockpit's
  Sensor Radar (`RadarProjector`, `PlotRadar`; ADR-0135 Amendment 2); the 2D plot stays the default.
- Every bridge console is drawn as a hologram through one class, `HoloChrome` (glass panels, cards, segmented
  bars, ring gauges, lit keys; `HoloButton`/`ConsoleButton` draw every console key with it); see
  [`docs/holographic-consoles.md`](docs/holographic-consoles.md). `verification/holo-consoles/capture.sh` is its
  real-client check, filmed: it spawns an Endeavour with `ship spawn` out in `voidcraft:space`, opens every console
  (and again after cutting her hull open), and asserts each opened as its own screen.
- The combat HUD is compact by default: the contact plot and one line for each of four contacts, drawn
  no larger than at GUI scale 2 ([ADR-0094](docs/decisions/0094-a-compact-combat-hud.md)). The **Combat
  HUD** key (H) cycles COMPACT, FULL (the whole paged legend) and OFF. Scenario alert beats go to
  `scenario status` and the server log, not chat (`ScenarioRun.quietBeat`).
  `verification/hud-cleanup/capture.sh` photographs all three at 1920×1080 and GUI scale 4 in
  `scenario fleet ship endeavour 3`, and checks that no alert reaches chat.
- `-Dvoidcraft.viewscreen.pass=off` turns the main viewscreen's hull-camera pass off — every panel shows
  its status field — so a frame-time problem can be put on the viewscreen or cleared of it by comparing two
  runs. The pass runs at a bounded, adaptive rate (at most one a frame, 20 a second near, 8 beyond 16 m,
  slowed only as far as keeps its passes under a tenth of the time, never below 2 a second, ADR-0092), and
  its rate, mean, p50 and p95 are logged on `voidcraft/viewscreen`
  at `DEBUG`, or `INFO` with `-Dvoidcraft.bridgeDiagnostics=true`. See
  [`docs/viewscreen.md`](docs/viewscreen.md) ("Render budget") and
  [ADR-0083](docs/decisions/0083-massive-main-viewscreens-and-a-bounded-hull-camera-pass.md).
- The main viewscreen capture matrix and 0/1/2-target timing record live in
  [`verification/issue-215-main-viewscreen/`](verification/issue-215-main-viewscreen/README.md).
  It records the real hull-camera/panel states and exactly what a capture can and cannot establish;
  see [`docs/viewscreen.md`](docs/viewscreen.md) for operating limits.
- `verification/issue-286-viewscreen/` is ADR-0078's real-client harness for the one-click external
  views: it presses every key on the Endeavour's `voidcraft:viewscreen_console` and the Captain's Viewer
  page in `scenario sandbox`, photographs the main viewscreen in the AFT and CHASE views and Tactical's
  View while a lock is made (lock-on v2), and logs the viewer keys' label widths in the client's own font
  and frame-time percentiles per view. Its "AUDIT strip" and "AUDIT view" lines check that the
  header clears its badge and that the View's keys clear its read-out. It was last run live on
  2026-09-28 and passed, with all 23 frames and the audits ok; see
  [`docs/viewscreen.md`](docs/viewscreen.md) and
  [ADR-0078](docs/decisions/0078-one-click-external-views-and-lock-on-overlay-v2.md). ADR-0083 (massive
  screens, up to 48×27) added a `passes` line after every `frames` line (pass min/p50/p95 and rate), an
  A/B frame with the pass off, and `AUDIT panel` lines (floods, framebuffer allocations and sizes); those
  additions have not been run live yet.
- `scripts/player-usability-live.sh` is the player-usability acceptance run: a real dedicated server
  and a real development client driven by `verification/player-usability/PlayerDriver.java.txt`
  (copied in for the run and removed afterwards), which acts only through a player's keys and
  clicks — walking with the movement keys, right-clicking consoles, pressing their buttons. Phases
  (`PLAYER_USABILITY_PHASES`): a survival player walks through the Endeavour's airlock to her bridge
  and back; designates, locks, fires and launches from her Tactical console and photographs the
  viewscreen under return fire; takes a hull hit, reads `inspect condition`, photographs the MSD and
  Damage Control, and repairs every task by hand until she is NOMINAL; flies her whole envelope from
  the Helm while the console records `inspect flight`'s pose line; stages, starts and stops
  `scenario fleet` with its torpedo boats; and blind-fires between two fixture plates built by hand
  with `/setblock` (the ghost-ship case: shielded, then unshielded). `/voidcraftdev scenario fleet start|status|stop`
  and the lift-engine/hover Helm are described in
  [`docs/quick-combat-scenarios.md`](docs/quick-combat-scenarios.md) and
  [`docs/helm-console.md`](docs/helm-console.md) ([ADR-0064](docs/decisions/0064-lift-engines-and-weight-support.md));
  the block orientation dialog in [`docs/orientation.md`](docs/orientation.md).
- `verification/artificial-gravity/capture.sh` is ADR-0079's live check. It builds
  `scenario sandbox` in a real development client, stands the player on the Endeavour's bridge,
  and rolls, pitches and turns her with `/voidcraftdev helm`, filming the run with ffmpeg. It
  asserts from the client's own `GRAVITYTOUR SAMPLE` lines that the player's feet stay on the deck
  in her frame and that the camera stands on her deck. It then removes both gravity generators and
  asserts the player is released. See [`docs/artificial-gravity.md`](docs/artificial-gravity.md).
- `verification/cosco-program-tour/capture.sh` is the live check for the Cosco program's player-facing
  pieces on the Endeavour. It opens the ship picker (ADR-0074) and rides a turbolift between two
  `/setblock` pads and back (ADR-0075). It flies the Helm's throttle, NAV page and autopilot `goto`
  (ADR-0077), then takes one more ride while she flies at speed, asserting the held rider lands on the
  pad in her own frame (ADR-0079). Its README records the last run and one intermittent integrated-server
  crash that is not yet explained.
- `verification/tactical-banks/capture.sh` is the live check for the Tactical Banks page (ADR-0071). On
  the Endeavour it sets powered phaser arrays into her hull with `/setblock`, steps the view selector
  to Banks, and fires a bank along its facings. With the drone locked it fires everything bearing, a
  torpedo salvo and one mount, then sets point defense off and on. Last, an array fires through her
  own front wall and must be refused. It asserts each answer from the server's `voidcraft/fire-result`
  salvo lines (run with `-Dvoidcraft.bridgeDiagnostics=true`) and from `inspect component`. See its
  README; it passed live on 2026-09-29 (48/48).
- `verification/cosco-lag/capture.sh` measures the client's frame times aboard the USS Cosco in a real
  development client. It stands the player at the main bridge's turbolift, walks to the Tactical console
  with the movement keys, flies her from the bridge and from a corridor, and logs `FRAMES` percentiles and
  every 100 ms `HITCH` per phase. It also records a Java Flight Recording of the client, taken with
  `-XX:+DebugNonSafepoints` so inlined frames are attributed correctly. `jfr-summary.py` slices that
  recording to a phase's window. `verification/ticker-audit/` counts what the client and server levels'
  block-entity ticker lists hold. See
  [ADR-0085](docs/decisions/0085-client-frame-cost-aboard-capital-hulls.md), which records what they found
  (Valkyrien Skies' per-ship particle pass, her chests, the hull-camera pass), and the fair before/after.
- `python3 scripts/render-visual-language.py` rebuilds Issue #139's interim block textures and the
  models a cube cannot carry (grate, catwalk, rib, conduits, nozzles, consoles), then re-derives the
  light and capital class variants. [`docs/visual-language.md`](docs/visual-language.md) describes that
  interim pass; it is not the approved art direction and does not bind the #424–#427 3D kits. Reactor
  heat and conduit load are written onto block light from the committed thermal view, at most 32 block
  updates a tick.
- **Bug Recorder** ([ADR-0159](docs/decisions/0159-bug-recorder-and-replay.md),
  [`docs/bug-recorder.md`](docs/bug-recorder.md), Issue #607): Insert opens it, End marks an incident from any screen.
  It records a player's Voidcraft actions where they leave the client (`ClientPacketListenerBugRecorderMixin`) and,
  for the integrated owner or a level-4 operator, the server's trace (`ServerBugTrace`: submits, drains, console
  presses, fire results, Voidcraft log lines, tick samples), joined by action id and `(session, sequence)`. It writes
  numbered steps, `recording.json` (`voidcraft.bugrecording` v1), a summary and a ZIP under
  `<game dir>/voidcraft/bug-reports/`, and Replay Latest (or `-Dvoidcraft.bugReplay=<file>`) plays a recording back
  through the client's own paths and writes `replay-comparison.md`, never claiming determinism. When the owner
  reports a hard-to-reproduce bug, ask for that ZIP first.
- **Distant terrain** ([terrain LOD](docs/distant-terrain.md)): `verification/terrain-lod/flight.sh` flies the
  Endeavour on the same seeded terrain at a chosen vanilla and visual distance. It needs an X11 display and optional
  FFmpeg for capture. The fixture temporarily installs a witness in the client build, so run Gradle tasks sequentially.
- **Far hulls and served distant ground** (Issues #999, #1002, [ADR-0182](docs/decisions/0182-far-hulls-and-served-distant-ground.md)):
  the server sends each player the outside shape and pose of every ship in plain sight beyond Valkyrien Skies' load
  distance (never a cloaked one, no chunk ticket), and distant-ground pages on a server or in another dimension.
  `/voidcraftdev farhull`, `farhull gallery [space]` (Cosco, Tempest, Endeavours at 1 to 10 km) and `terrain` read the
  server; the client's `/voidcraftfar [terrain|distance <km>]` reads the client. See [`docs/far-hulls.md`](docs/far-hulls.md)
  and [`docs/distant-terrain.md`](docs/distant-terrain.md) ("Distant ground from the server").
- **Obfuscation inventory** (Issue #702, [ADR-0162](docs/decisions/0162-rename-only-obfuscation-of-the-distributed-jar.md),
  [`docs/obfuscation.md`](docs/obfuscation.md)): `obfuscation/voidcraft.pro` and the generated
  `obfuscation/compatibility-inventory.pro` are the ProGuard rules for the protected jar. `ObfuscationInventoryTest`
  (part of `build`) fails when a new mixin, crew record, Lumen-rendered record or screen is not in the inventory;
  run `./gradlew writeObfuscationInventory` and review the diff.
- **Recorded sound set** ([`docs/combat-audio.md`](docs/combat-audio.md), "The recorded sound set"): the flak, phaser,
  beam, spinal, Nullstar, hull-impact and alert cues are layered from CC0 recordings by
  `python3 scripts/render-recorded-sounds.py <sources>` ([`docs/audio-sources.md`](docs/audio-sources.md) lists every
  pack and file; a new source must be CC0 and recorded there). The samples they replaced stay under `sounds/classic/`
  for the menu's **Use old sounds** switch (`SoundSet`, `SoundSetHolder`). Shield cues are the owner's to choose and
  were not changed. The owner judges sound by ear: do not present a measurement as proof a sound is right.
  The ship's standing and mechanical sounds are `ShipSoundscapeClient` (three `LoopMixer`s: machines, turret motors,
  Nullstars in flight). A machine block is heard because its client display tick reports it (`ShipAmbience`,
  `AmbientBlock`), a door or airlock because the server sends `voidcraft:ship_cue` (`ShipCuePacket`), and any sound
  at a block on a ship must go through `ShipPoints`: shipyard coordinates are out of everyone's earshot.
- When you add developer-only tooling like this (diagnostic commands, fixture harnesses, debug
  flags), document it in `docs/` and add a short pointer here so the next contributor sees it
  exists without having to rediscover it from source.
- **Automation Console** ([ADR-0147](docs/decisions/0147-ship-automation-console.md),
  [`docs/automation-console.md`](docs/automation-console.md)): `voidcraft:automation_console` (role `voidcraft:automation`,
  domain AUTOMATION) shows every existing automation, holds per-ship Return Fire, course-keeper and custom-rules
  switches, and runs crew-made WHEN/IF/THEN rules (`ShipAutomationRules`) whose every action is an existing station
  command pressed from a server seat at the ship's own console, never over a crew member or another automation.
  `/voidcraftdev automation <ship> list|add|enable|disable|run|delete|switch ...` and `inspect automation <ship>` drive
  and read it; `scripts/automation-console-smoke.sh` is the live check. Return Fire and custom rules are off in a Fleet
  Battle.
- **Survival ship ownership** ([ADR-0160](docs/decisions/0160-survival-ship-ownership-and-crew.md),
  [`docs/survival-ownership.md`](docs/survival-ownership.md)): a player who assembles a ship with
  `valkyrienskies:ship_assembler` owns it. A level-4 operator commissions an unclaimed ship that is not a scenario or
  match ship with `/voidcraft ownership commission <player>` while standing on it. `/shipcrew` is the player command
  for invite, role, leave, and transfer. An owned ship enforces those permissions on stations, repair, hull edits,
  cargo, Voidcraft doors, and communicator pair and recall. Files are `<world>/voidcraft/ownership/ship-<id>.dat`.
  Fleet Battle does not read the record. `scripts/survival-ownership-security-smoke.sh` is the two-client check,
  judged by `scripts/survival-ownership-security-judge.py`. A run counts only when that judge exits 0. The Captain
  console's Crew tab (key 0) and the Voidcraft menu's Crew invitations page call the same service. Notices arrive on
  `voidcraft:crew_notice` and wait while a screen is open. `scripts/survival-crew-gui-smoke.sh` is that two-client
  check, judged by `scripts/survival-crew-gui-judge.py`. A run counts only when that judge exits 0.
- **Survival economy** ([ADR-0196](docs/decisions/0196-survival-economy-sell-prices-and-auction-house.md),
  [`docs/economy.md`](docs/economy.md)): `/sell`, `/worth`, `/bal`, `/ah` and the operator's `/vceconomy` (level 3).
  Hand prices are `raw-prices.txt` in `voidcraft-domain`, anchored to `mining_hour_credits`; everything else is derived
  from the server's recipes (`PriceDeriver`, `RecipeReader`), again after each data-pack reload. Every trade goes
  through `EconomyDesk`: journal (`<world>/voidcraft/economy/journal.log`), inventory, the `voidcraft:economy_stamp`
  attachment, that player's save, and a commit only once the file read back carries the stamp. A new way to move
  items or credits must use the desk, never a balance of its own. `scripts/survival-economy-smoke.sh` is the
  two-client live check (a `kill -KILL` mid-run), judged by `scripts/survival-economy-judge.py`; same Gradle rule.
- `scripts/space-hold-smoke.sh` is the live check that a ship in `voidcraft:space` stops where the pilot lets
  go: a dedicated server and one real client under Xvfb, the Endeavour and the Strake (and the Tempest with
  `SPACE_HOLD_TEMPEST=1`) built in space and flown Up, All Stop, Down, All Stop through the Helm, judged by
  `scripts/space-hold-judge.py` from `inspect flight`. See [`docs/helm-console.md`](docs/helm-console.md)
  ("Flying in space").
- **Multiplayer ship sync** ([ADR-0145](docs/decisions/0145-one-valkyrien-skies-identity-per-player-across-respawns.md),
  [`docs/multiplayer-ship-sync.md`](docs/multiplayer-ship-sync.md)): Valkyrien Skies 2.4.11 gave every `Player` entity a
  random identity, so a respawn made the server forget what a client held. `ServerPlayerVsIdentityMixin` and
  `MinecraftPlayerIdentityMixin` keep one identity per player across respawns. `scripts/multiplayer-ship-sync-smoke.sh`
  is the two-client live check (`SHIP_SYNC_HOST=integrated` for a host's own world opened to LAN); it shares Gradle's
  build outputs, so run nothing else under Gradle meanwhile. When a playtest reports `Received ship create packet for
  already loaded ship?!`, ask for both `latest.log` files and replay what the player did with that script.
- **The appearance tool** ([ADR-0146](docs/decisions/0146-block-appearance-tool.md),
  [`docs/appearance-tool.md`](docs/appearance-tool.md)): `voidcraft:appearance_tool` makes placed blocks look like other
  blocks without changing them. Records live in the chunk attachment `voidcraft:block_appearances` and are drawn only by
  `RenderChunkRegionAppearanceMixin`; nothing else may read them. `verification/appearance-tool/capture.sh` is its
  real-client acceptance (integrated server, drone turned by `/vs teleport`, save and reload, a 32,000-block sweep).
  Under Sodium looks are not drawn (named gap).
  [ADR-0146](docs/decisions/0146-every-player-sent-the-same-ship-data-delta.md): VS sent a ship's data changes (her
  active chunk columns among them) correctly only to the first player of its per-tick pass, so other players drew a
  newly built hull with whole columns missing; `VsShipDeltaFanOutMixin` diffs each ship once per tick from the same
  baseline for every player, and resets a ship's encoder whenever she is sent whole.
  `scripts/multiplayer-ship-columns-smoke.sh` is its two-client live check (a LAN-hosted world by default,
  `SHIP_COLUMNS_HOST=dedicated` otherwise, `SHIP_COLUMNS_WITHOUT_FIX=1` for the before half): it compares each
  client's census of every ship with the server's and photographs each ship from both clients. Same Gradle rule.
- **Hull defense** ([ADR-0148](docs/decisions/0148-hull-polarization-breach-fields-and-cloaking.md),
  [`docs/hull-defense.md`](docs/hull-defense.md)): hull field emitters and cloaking devices (three classes each), the
  `voidcraft:breach_field` block their ledger alone owns, and the Defense Console. `/voidcraftdev defense <ship>
  polarize|power|stealth|fields clear|strike` sets them as the console does; `/voidcraftdev inspect defense <ship>`
  prints sections, emitters, fields, stealth, block writes and orphans, and who the server counts aboard.
  `-Dvoidcraft.defense.renderDiagnostics=true` (client) logs the hide path and each ship's draw mode.
  `verification/hull-defense/capture.sh` is the filmed real-client tour on a spawned Strake (`HULL_DEFENSE_MODS` for
  Sodium/Iris jars), judged by `judge.py` from the server's replies and fixed-camera frames. The Valkyrien Skies render
  events it hides ships through are an exception recorded in `module-rules.txt` and pinned by `VsShipHideContractTest`.
  `scripts/hull-defense-multiplayer-smoke.sh` is the dedicated-server run with two real clients (one aboard, one
  outside; walk-outs, a late join, what each is sent, a restart), judged by `scripts/hull-defense-multiplayer-judge.py`;
  `scripts/hull-defense-server-perf.sh [strakes]` measures the server tick, GC and heap per window (fields off,
  polarized, fire, breach, camouflage, cloak) for the R710. Both share Gradle's build outputs: run nothing else meanwhile.
  The Captain's console shows all of it on its Defense tab (key 8), view only, from the `ship_systems` feed
  ([ADR-0158](docs/decisions/0158-hull-defense-on-the-master-systems-display.md),
  `HullDefenseIntegrationTest.theCaptainsFeedCarriesHerDefenses`).
- **Transporters** ([ADR-0152](docs/decisions/0152-transporter-architecture.md) to
  [ADR-0157](docs/decisions/0157-transporter-factory-fit-out.md), [`docs/transporters.md`](docs/transporters.md), the
  plan in `docs/superpowers/plans/2026-11-05-transporter-system-master-plan.md`): the core (three classes), pad,
  emitter and pattern buffer (two classes) are built (T2, #572); `TransporterSystem` binds and powers them and
  `/voidcraftdev inspect transporter <ship>` prints every installation. Their models are generated:
  `python3 scripts/render-transporter-blocks.py` then `python3 scripts/asset_pipeline.py export`
  (`checkTransporterBlocks` checks them). `python3 scripts/render-transporter-sounds.py` regenerates the thirteen cues (`--only <names>` writes just those);
  every transport's look and sound follows `voidcraft:transporter_cycle` events (ADR-0152 Amendment 5). The console's
  hologram, its projection (`voidcraft:transporter_camera`, `transporter_projection`) and landing markers
  (`TransportSiteCatalog`, `transporter.select_site`) are Amendments 6 and 7. Scans, life-sign tracks and pattern
  locks (`PersonnelSensing`, `InteriorDisclosure`; `/voidcraftdev transporter <ship> scan|pattern`), the CREW SIGNALS
  tab and the personal scrambler are Amendment 13; `python3 scripts/render-transporter-items.py` paints the
  scrambler's icon and the brig field (`--check` verifies them). Involuntary transport, the brig receiver and the
  Captain's authorization (off unless `config/voidcraft-transporter.properties` turns it on; `/voidcraftdev transporter
  <ship> authorize|involuntary|release`) are Amendment 14. Inhibitor classes, rooms and modes (`... inhibitor <n>
  <mode>`), the communicator's overlay and cell, `no_transport` landings and the located intruder alert are Amendment 15.
  Window requests and Tactical's WINDOWS page, Engineering's loads, distant destinations held loaded, the vacuum
  acknowledgement, the generators' room names, the focused view's camera and list view, the projector table, the
  request limits, a permissioned `inspect transporter`, `transporter <ship> lock|energize|abort` and transporter
  diagnostics on `voidcraft/transporter` (with `-Dvoidcraft.bridgeDiagnostics=true`) are Amendment 16.
  The passenger's shader dissolve, the beam's looks, ribbons and particles, the client's Transporter settings page,
  the parts' animations (`motion`/`charge` block states) and the charge, hum and scan loops are Amendment 17;
  `python3 scripts/render-transporter-noise.py` and `render-transporter-particles.py` make the dissolve noise and the
  mote and spark sprites (`checkTransporterEffects` checks both). The hologram's shield-path line, scan sweep, scale
  bar and systems markers for Transporter seats, and the inhibitor's wall ripple (`voidcraft:inhibitor_field`), are
  Amendment 18. A hostile contact's appearance shell (`AppearanceShellService`, `voidcraft:hull_appearance`), her
  attitude at DEEP with a lock, and the life signs drawn on her are Amendment 19.
  Physical mode's primary technique (greedy textured quads through `transporter_hologram_physical`, baked ambient
  occlusion, model blocks, glass and glow passes; the per-cell path under a shader pack or a failure) is Amendment 20.
  Space deployment of suited passengers into open space beside the hull (the console's SPACE row,
  `transporter.select_deployment`, `SpaceDeployment`) is Amendment 21.
  Stations and derelicts as destinations (the STATIONS tab, `transporter.select_station`, `TransportStations`,
  `StationSiteCatalog`, the activation cause `TRANSPORT_DESTINATION`) are Amendment 22.
  The transport beacon (`voidcraft:transport_beacon`, on a ship or in the world; the BEACONS tab and EXTRACT,
  `transporter.select_beacon`/`extract_beacon`, `TransportBeacons`, `<world>/voidcraft/transporter/beacons.dat`) is
  Amendment 23.
  The console's SHIPS tab, which offers only the ships her crew's sensors hold (`CrewSensorPicture`,
  `TransportDestinationShips`) and lands on a friendly ship with no pad at a landing site, is Amendment 24.
  Lumen's `transporter_targets` and `transporter_choose`, which read the console's own rows as tokens and press their
  keys (`TransporterTargetTokens`, `TransporterConsoles.Source.computerView`/`computerPress`), are Amendment 25.
  A lock counts range once, and the console says why one under 75% waits (Amendment 26).
  The console's workflow guide (`TransporterWorkflow`: the step and the next key, a shut shield face named before
  ENERGIZE) is Amendment 27.
  The final reviews' fixes (SHIPS reasons from disclosure only, decoys listed, row keys resolved against the rows last
  shown, a world beacon's owner, appearance shells dropped with the entitlement) are Amendment 28.
  `verification/transporter-tour/capture.sh` is the real-client tour, ship to ship from the SHIPS tab to the Strake's pad
  through both ships' shield windows. Run nothing else under Gradle meanwhile.
  `scripts/transporter-ship-to-ship-smoke.sh` is plan 18.8's dedicated-server run with two real clients (an operator
  beamed onto the moving Strake, a bystander whose client must draw it), judged by
  `scripts/transporter-ship-to-ship-judge.py`; see `verification/transporter-ship-to-ship/README.md`. Same Gradle rule.
  `scripts/transporter-same-ship-smoke.sh` is plan T3's live same-ship transport: one real client on a dedicated
  server beams from the Bastion's pad 1 to pad 4 with the console's keys, judged by
  `scripts/transporter-same-ship-judge.py`; see `verification/transporter-same-ship/README.md`. Same Gradle rule.
  `scripts/transporter-recall-smoke.sh` is plan T9's live recall with two real clients: from open space onto the flying
  Endeavour, refused aboard the shielded Strake, then home once her faces are down, judged by
  `scripts/transporter-recall-judge.py` from the server's own stage lines; see `verification/transporter-recall/`.
  `scripts/transporter-involuntary-smoke.sh` is plan T12's two-client involuntary transport (the rules turned on for the
  run only, in `run/config/voidcraft-transporter.properties`, and put back): the target's own client must show the
  warning banner and tone at least 2.4 s before it is moved, and a scrambler switched on at the warning must abort it,
  judged by `scripts/transporter-involuntary-judge.py`. Same Gradle rule.
  `/voidcraftdev transporter <ship> stats [reset]` prints the transporter's own share of the server tick over the last
  minute (`TransporterTickTimer`); `scripts/transporter-load-measure.sh [ships] [hull]` reads it on a headless server
  with that many idle installations (plan section 20.1; the busy row needs clients and is not measured there).
  `scripts/transporter-crash-recovery-smoke.sh` is plan 19.6's live crash recovery: at each of the journal's five fault
  points (`-Dvoidcraft.transporter.faultPause=<point>`) the dedicated server is killed with `kill -KILL` mid-transport
  and booted again, judged by `scripts/transporter-crash-recovery-judge.py` (journal settled, one player, at the source
  or the destination, inventory unchanged); see `verification/transporter-crash-recovery/README.md`. Same Gradle rule.
  `scripts/gate-failure-experiments.sh` seeds a commit that relocates twice (in process, and live with
  `VOIDCRAFT_LIVE_GATE_EXPERIMENTS=1` against the ship-to-ship smoke).
  `verification/transporter-hologram/capture.sh` is plan 6.11's real-client hologram captures (Physical from four
  angles, Technical with a collapsed face, a shield-path line, Cutaway deck by deck, 1920x1080). Same Gradle rule.
- **Handheld phasers and personal combat** ([ADR-0149](docs/decisions/0149-handheld-phasers-and-unified-energy-weapon-damage.md),
  [`docs/handheld-phasers.md`](docs/handheld-phasers.md)): `voidcraft:phaser_pistol`, `phaser_rifle`, their cells and
  the `voidcraft:phaser_armory` rack (a ship component charged from ship power). Every energy weapon, ship-mounted or
  handheld, now meets living bodies on its line (`EntityImpactPort`, `FabricEntityImpact`; `BodyInterception` shares the
  energy), and `EnergyAccount` counts `personnelAbsorbed`. Every handheld setting, stun included, is an ordinary physical
  shot resolved in P7 by `PersonalWeaponSystem`. `python3 scripts/render-personal-weapons.py` regenerates the models and
  textures, `python3 scripts/render-personal-weapon-sounds.py` the fourteen cues.
- `verification/phaser-handling/capture.sh` is ADR-0149 Amendment 2's real-client check of how a phaser is held
  (`PhaserHold`), where its beam starts, the rifle's scope and the holographic sight: first person, the holder's own
  F5 views and a filmed first-person showcase (`PHASER_HANDLING_VIDEO=1`). `friend-view.sh` beside it is the
  two-client check: a dedicated server, a shooter and a second player who photographs and films them
  (`PHASER_FRIEND_PHASES=walkfire views`). Run either with nothing else using Gradle's build outputs.
- `scripts/blender/build_phasers.py` models the phaser pistol and rifle in Blender (`bpy==5.2.3`, Python 3.13),
  bakes their textures and writes the `.vmesh` meshes `PhaserMeshRenderer` draws; see
  [`docs/handheld-phasers.md`](docs/handheld-phasers.md).
- `python3 scripts/shield-emitter-stacking-smoke.py` stacks light, standard and capital emitters (1 to 30, each with
  its own capital core) on a spawned Endeavour's Dorsal face on a real dedicated server, hits it with 1,000 and judges
  count, capacity, fill and absorption from `inspect shield`'s `power` lines and the `shield hit` reply. `--layout roof`
  puts them on her roof as a player does, placed by hand (ADR-0048 Amendment 1); `--placed none --expect-dorsal
  report` records where unplaced ones go. It needs `build/endeavour-roof.csv` from `EndeavourShieldStackingTest`. Run nothing else
  under Gradle meanwhile.
- **Collision witnesses** (Issue #645, A2, [collision reference](docs/collisions.md)): P1 drains bounded dimension
  callbacks and P3 checks swept occupied cells against resident geometry and the measured body response. The existing
  range's `a2-*` cases verify the witness. [ADR-0166](docs/decisions/0166-engine-contact-feasibility.md) records
  the backend measurements and the restrictions on damage.
- **Collision configuration** (Issue #660, A7, [`docs/collisions.md`](docs/collisions.md)): `CollisionConfig` is the one
  object every collision issue reads: nine gates (all off until their behaviour lands, `CollisionGate.IMPLEMENTED`),
  per-dimension switches, caps with ceilings in code, and the one joule-to-EU boundary, `MechanicalToGameEnergy`
  (refuses until `config/voidcraft-collision.properties` carries a calibration; never 1:1; rounds toward less damage).
  `-Dvoidcraft.collision=off` is the kill switch; a bad file leaves collisions off. `/voidcraftdev collision config
  [reload]` prints the effective values and their origins; `scripts/collision-config-smoke.sh` boots a dedicated server
  with a missing, corrupt, newer-version and premature-gate file and the kill switch. An implementing issue adds its
  gate to `CollisionGate.IMPLEMENTED`; nothing may convert joules to EU except `MechanicalToGameEnergy`.
- **Contact mathematics** (Issue #646, A3, [`docs/collisions.md`](docs/collisions.md)): `ContactMath` is the pure
  kernel for one contact patch (point velocities, effective mass, ideal impulse, joule ledger, authorized crush work)
  and `ContactWorkBudget` the shared A+B ceiling. Model-axes inertia, B-to-A normal, fixed bodies at inverse mass zero.
  `python3 scripts/collision-contact-golden.py` recomputes its golden values in exact rationals.
- **Contact episodes** (Issue #647, A4, [ADR-0169](docs/decisions/0169-contact-episodes-work-ledger-and-the-two-ship-coordinator.md),
  [`docs/collisions.md`](docs/collisions.md)): `ContactEpisodeBook` turns A2's witnesses into one impact pulse per real
  crash (separation only on measured poses), keeps each episode's integer joule ledger, and saves live episodes in
  `<world>/voidcraft/collision/ship-<key>.episodes`. P7 `reserve` and P8 `acknowledge` are the only way work is consumed;
  a later damage issue must use them, not a contact cache of its own. `/voidcraftdev collision episodes [trace]` prints
  it; `scripts/collision-range-smoke.sh a4-ground a4-ships` is its live check (same Gradle rule as the range).
- **Collision diagnostics** (Issue #662, A9): `/voidcraftdev inspect collision <ship> [episode]` and
  `/voidcraftdev collision stats [reset]` read bounded retained evidence, work ledgers and the server tick sample;
  collision lifecycle events join the Bug Recorder trace. See [Reading a collision](docs/dev-commands.md#reading-a-collision).
- **Structural shock** (Issue #679, D3, [`docs/collisions.md`](docs/collisions.md)): `gate.structuralShock` and
  `caps.shock_permille` reserve a share of a ground crash's first slice for `StructuralShock`, which costs nearby
  components health in the same P7/P8 transaction and never removes a block. `scripts/collision-range-smoke.sh
  d3-drop-engine-40` is its live case (same Gradle rule as the range).
- **Collision events** (Issue #683, E1, [`docs/collisions.md`](docs/collisions.md)): committed crush and scrape slices
  become `CollisionCue`s (`CollisionCueBook`, 64 a tick), sent on `voidcraft:collision_event` (`CollisionEventWire`, 16
  a packet) to players within 160 m who are not kept out by stealth, and drawn by `CollisionEffectsClient` from the
  shared hull-spark budget. `-Dvoidcraft.collisionVfx=off` draws none; `collision stats` prints what was sent.
- **Kinetic shields** (Issue #672, C5, [ADR-0179](docs/decisions/0179-kinetic-shield-barrier.md)): with
  `gate.kineticShields` on, `KineticShieldBarrier` (P8) drains a charged bubble face against another hull's closing
  energy and stops or slows it with a one-time `ActuatorFrame.impulse`, applied on the frame's first physics step only.
  `collision stats` prints its counters and last contacts. Any new kinetic effect on a ship rides that impulse, never
  a per-tick wrench a stalled server would repeat.
- **Planet transitions** (Issue #39, [ADR-0163](docs/decisions/0163-planet-orbit-and-surface-transitions.md)):
  `/voidcraftdev planet bind-earth|park|board|approach|where|status|cancel` drives the staged space-to-surface prototype
  (`PlanetRuntime` over `PlanetTransferCoordinator`); `-Dvoidcraft.planet.faultPause=<stage>` holds a transfer at a
  durable point for a crash test. See [`docs/dev-commands.md`](docs/dev-commands.md) ("Planet transitions").
- **Production planet handoff** (Issue #41, [ADR-0170](docs/decisions/0170-production-planet-handoff.md)): a pilot asks
  with `/helm orbit enter [<face> <u> <v>]|leave|cancel` (`voidcraft:nav.planet_transition`; automation and #42/#43
  submit the same command from a server seat, `/voidcraftdev planet request <ship> ...`); `PlanetTransitionValidator`
  refuses by name. Insertion from 290 km, every surface-world ship classified and released by climbing, non-player
  passengers by UUID, the arrival walk, `TransferCompatibility` participants (`planet compat`, `/vcadmin planet
  compat`), crew-only progress on `voidcraft:planet_transition`, `config/voidcraft-planets.properties`.
  `python3 scripts/planet-transition-smoke.py --production` judged by `... judge.py production`; same Gradle rule.
- **Endeavour-class planet crossings** ([ADR-0170](docs/decisions/0170-production-planet-handoff.md) Amendment 1):
  the hull limit is 4,096 blocks in 16 shipyard columns (all three Endeavours cross; the Strake does not), hover climbs
  and sinks on `ClearAirCorridor`'s curve above a world's build height + 256 m (up to 200 m/s; `inspect flight` 1a's
  `climbLimit=`), and an arrived hull is held still (`VsShipAdapter.holdForCrew`, `crew-hold.properties`) until the
  players she carries have changed dimension and her artificial gravity holds them. `python3 scripts/endeavour-planet-smoke.py` flies all three
  up and down with two real clients and restarts (judged by `scripts/endeavour-planet-judge.py`); `--faults` kills an
  Endeavour at six durable stages (`... judge.py faults`). Same Gradle rule. See
  [`verification/endeavour-planet/README.md`](verification/endeavour-planet/README.md).
  `verification/planet-ascent-helm/capture.sh` flies her up from her Helm console in a singleplayer client
  (`ASCENT_STALL=<ms>` adds client frame hitches), the case that left the owner behind (A5). Same Gradle rule.
- **Physical orbit entry** ([ADR-0181](docs/decisions/0181-physical-planetary-approach.md)): ENTER ORBIT (and warp's
  arrival) engages the INTERCEPT autopilot, which `PlanetIntercept` (pure, domain) re-solves every 10 ticks from the
  body's ephemeris and her own thrust (`HelmSystem.interceptAcceleration`); she flies onto the body's track on her
  engines and is handed to the surface world only when the capture line reaches her, at her own pose. Nothing moves
  her but her engines. `planet status` lists approaches; each solve logs `PLANET-INTERCEPT`. `/voidcraftdev planet
  ahead <ship> <s> [<m>] [body=...]` sets a hull at rest on a body's track (fixture). `python3
  scripts/planet-intercept-live.py` flies Earth, Luna and Mars with two real clients (judged by
  `scripts/planet-intercept-judge.py`; evidence in `verification/planet-intercept/`). Same Gradle rule.
- **Navigation** (Issue #42, [ADR-0169](docs/decisions/0169-navigation-destinations-routes-and-helm-map.md),
  [`docs/navigation.md`](docs/navigation.md)): `data/voidcraft/navigation/charts.json` (and an operator's
  `<world>/voidcraft/navigation-charts.json`) is the Galaxy-to-Surface hierarchy over the celestial registry;
  `NavigationService` holds the catalog, every ship's charts and her confirmed route (`navigation.dat`). Routes are
  planned only on the server from the ship's own charts; `nav.set_route` confirms one under the Helm lease, and
  #43 reads it through `RoutePlanBook.check`. The Helm's NAV page opens the star map (`HelmNavigationMapScreen`,
  channels `voidcraft:nav_map_request`, `nav_route`, `nav_map`). `/voidcraftdev nav status|reload|where|route|plan|chart`
  reads and drives it ([`docs/dev-commands.md`](docs/dev-commands.md), "Navigation").
  `verification/issue-42-star-map/capture.sh` is the real-client check of the star map (Xvfb; run nothing else under
  Gradle meanwhile), judged by its `judge.py`.
- **Warp drive** (Issue #43, [ADR-0171](docs/decisions/0171-warp-drive-state-machine-transit-and-hazards.md),
  [`docs/warp.md`](docs/warp.md)): `WarpMachine` (pure) decides, `WarpRuntime` carries out two fenced native moves
  through a subspace corridor at (5.6M, 128, 5.6M), journalled in `<world>/voidcraft/warp/warp.dat` and recovered by
  observation. Orders are `warp.helm|engineering|command` station commands: the warp panel (Helm NAV, Engineering, the
  Captain's W) and `/warp <order>`. `/voidcraftdev warp status | <ship> inspect|arm|confirm|engage|abort|resume|return|
  hazard <kind>` and `/voidcraftdev ship jump`; `config/voidcraft-warp.properties`; hazards in
  `data/voidcraft/warp/hazards.json` with an operator overlay. `VsClientDragGuard` keeps VS's client dragger from moving
  a player placed aboard a teleported hull. `python3 verification/issue-43-warp/live/warp_live.py` (dedicated server)
  and `verification/warp-visuals/capture.sh` (`WARP_VISUALS_UI=1`: every order through the panels) are the live
  checks; run nothing else under Gradle meanwhile. `python3 scripts/render-warp-sounds.py` and
  `scripts/render-warp-blocks.py` regenerate the cues and the coil models.
  The emergency override (ADR-0171 Amendment 5) is `/warp emergency`, the panels' held EMERGENCY WARP key, Lumen's
  `warp_emergency` and `/voidcraftdev warp <ship> emergency`. The tunnel and screen effects (Amendment 6) are
  prototyped in `verification/warp-visuals/prototype/index.html`, which opens in a browser.
  Warp scanners, wakes and INTERCEPT ([ADR-0186](docs/decisions/0186-warp-scanners-wakes-and-intercept.md)):
  `voidcraft:warp_scanner` (five classes) reads forming fields per class on `voidcraft:warp_scan`, never a ship her
  stealth hides; `/voidcraftdev warp <ship> scan` prints the picture and each scanner's phase, and `warp <ship> intercept
  <handle>` (or `/warp intercept <handle>`, `voidcraft:nav.intercept`) arms her for the end of a read field's lane.
  The slipstream chase ([ADR-0187](docs/decisions/0187-slipstream-chase.md)): `warp <ship> slipstream <handle>
  [behind|above|below]|cancel` (or `/warp slipstream ...`, `voidcraft:nav.slipstream`) chases a read ship into her
  bubble; `/voidcraftdev scenario chase [1-5]` (and `chase-quarry`, `transwarp-chase`, `riptide-chase`) runs one by
  itself, and `chase-fly` gives the player the chaser's Helm. The Helm chase page is `voidcraft:warp_chase`.
  Inside the bubble a guest flies and fights after her break-in, out to 1,500 m (`BubbleFlight`; ADR-0187 D6, D14
  to D16; log lines `WARP-FLY`, `WARP-KEEPOUT`, `WARP-EDGE`, `WARP-HELD`).
  PURSUE and ENGAGE ALL follow their target through warp from ENGAGE ALL's own Helm seat, by her own scanner only
  (ADR-0187 D18; `WarpPursuit`, `WarpFollowPort`, log `WARP-FOLLOW`, `inspect combat`'s `warp follow:` line, Tactical
  words `WarpFollowWords`); the Automation Console switches `warp_follow_pursuit` (on) and `warp_follow_engage` (off).
  The second galaxy ([ADR-0194](docs/decisions/0194-the-second-galaxy.md)): Andromeda, reached by the Transwarp-only
  lane `voidcraft:lane/vael-ilith` (`Lane.requiredDrive`, `RouteFault`/`Warp.Refusal.NEEDS_TRANSWARP`); the sky names
  the viewer's galaxy (`SkyProjection.galaxy`, client `ViewerGalaxy`) and the map has a level above the galaxies
  (`NavMapRequest.KNOWN_SPACE`). `/voidcraftdev scenario galaxy-crossing` (or `-full`) flies an Endeavour there, and
  `warp <ship> trip <percent>` shortens one ship's charge and transit for looking only (not saved).
- **Batteries, breakers and the life support lock** ([ADR-0016](docs/decisions/0016-power-generation-storage-allocation.md)
  Amendment 1, PR #1065): battery sizes and limits are `PowerBlockRatings`. `LifeSupportLock` keeps batteries for life
  support once her plant is lost, and `power.release_life_support_lock` turns it off. It is not saved. Every breaker
  move is named (`BreakerMover`) and drained for the Engineering panel (`PowerPanelProjector`, `PowerPanelNetwork`,
  `PowerPanelClient`). `ShipBreakerPurposeTest` checks that every breaker on every hull separates something, and
  `EndeavourBatteryScenarioTest` checks a dead plant with the lock on and off. The USS Resolution, the Endeavour's
  two-deck sister in five versions, is in [`docs/uss-resolution.md`](docs/uss-resolution.md).
- `scripts/halcyon-flight-comparison-smoke.sh` visits the six actual `halcyon-flight` chairs and checks physical
  response, independent settings, mouse capture, ordinary exit/re-entry and occupied cleanup. It shares the flight
  harness's exclusive Gradle slot. See [comparison controls](docs/halcyon-flight-comparison.md).
- **Measuring the server's tick**: `-Dvoidcraft.runJfr=<name>.jfr` records from launch (with `-XX:+DebugNonSafepoints`;
  never attach `jcmd JFR.start` to a server being measured), and `-Dvoidcraft.slowTickLog=<ms>` logs every whole tick
  over that many ms with its phases on `voidcraft/slow-tick` (`SlowTickLog`). See
  [`docs/dev-commands.md`](docs/dev-commands.md) ("Measuring the server's tick").
- `scripts/ship-launch-repro.sh` (Issue #599, [ADR-0167](docs/decisions/0167-actuator-frames-expire-on-a-stalled-server.md))
  flies hulls on a dedicated server with `-Dvoidcraft.flightTrace=true` (`VsFlightRecorder`: per physics step, the
  velocity change nothing applied explains) in `LAUNCH_MODE` `programme`, `soak`, `stall`, `fire`, `ram` or `owner`, optionally
  with a riding real client (`LAUNCH_CLIENT=1`); `/voidcraftdev stall <ms>` stalls the server on purpose and
  `-Dvoidcraft.actuatorFrameSteps=0` restores the old unbounded frame hold for a before-and-after. Copy the script
  under `build/` before running it if you will edit it meanwhile. See
  [`verification/issue-599-ship-launch/README.md`](verification/issue-599-ship-launch/README.md).
- **Crew gravity under way** (Issue #513, ADR-0079 Amendment 1): a held player's client reports their feet in the
  ship's frame (`voidcraft:crew_gravity_pose`) and the server judges the field there, not from a world position read
  through its newer transform. Every release is logged on `voidcraft/gravity` with its cause;
  `/voidcraftdev gravity` and `/voidcraftdev residency` print the holds and each ship's physics residency budget;
  `-Dvoidcraft.gravity.pose=off` is the before half of `scripts/crew-speed-smoke.sh`.
  `/voidcraftdev dampers` (Issue #682, ADR-0079 Amendment 4) prints each generator's inertial damper: rated
  acceleration and pulse headroom by class, served power and health (`DamperBook`, `damper.*` collision config keys).
- **The holographic Tactical console** (Issue #505, [ADR-0135](docs/decisions/0135-tactical-v3-target-page.md)
  Amendment 3): `TacticalHoloScreen` is what a Tactical console opens: Battlespace, Target, Weapons, Defense and View
  pages drawn as CPU-projected holograms (`HoloPen`, `HoloSolids`) from the seat's own projections. Its View page and
  the Target page's TRACK CAM look out through the ship's own exterior cameras under the main viewer's rules
  (`HoloExteriorView`). `-Dvoidcraft.tactical.layout=classic` (forwarded to `runClient`) opens the classic console,
  which harnesses that click it by position pass. `verification/tactical-holo/capture.sh` is the real-client tour; run
  nothing else under Gradle meanwhile. See [`docs/tactical-console.md`](docs/tactical-console.md).
- **ORBIT round a silhouette** ([ADR-0095](docs/decisions/0095-standoffs-measured-hull-to-hull.md) Amendment 1):
  round a hull whose silhouette the seat holds (`BETTER`/`DEEP`), ENGAGE ALL's circle clears its plating, not its box
  (`SilhouetteOutlines`, `AutopilotRun.outlineRadius`). `-Dvoidcraft.helm.silhouetteStandoff=off` restores the box for
  a before-and-after; `CoscoDuelIntegrationTest` (`capitalScenarioTest`) measures both.
- **Scanning in space** ([ADR-0184](docs/decisions/0184-scanning-in-space-survey-instruments-and-the-long-range-array.md)):
  every ship's survey log of space objects (`SpaceSurveyLog`, `<world>/voidcraft/navigation/space-survey.dat`), the
  space sensor, planet, far planet and solar system scanners (`SurveyInstrumentTypes`, five classes each, their own
  capability so the sweep never reads them), the listening `long_range_array`, and a blind warp corridor
  (`CorridorBlindness`). `/voidcraftdev inspect survey <ship>` prints the log, reach and flare horizon; Lumen's
  `survey_log` reads the same `SurveyReport`. Switches in `config/voidcraft-sensors.properties`,
  `-Dvoidcraft.sensors.space=off`. `python3 scripts/render-sensor-blocks.py` (`checkSensorBlocks`) draws the blocks.
  See [`docs/space-content.md`](docs/space-content.md) and [`docs/navigation.md`](docs/navigation.md).
  In warp the charting scanners survey the end of her lane from the charts only ([ADR-0193](docs/decisions/0193-surveying-the-destination-during-warp.md):
  `WarpDestinationSurvey`, `WarpSurveyPass`, `WarpSurveyRuntime`; finds and the survey saved in the same file, schema 2;
  log `WARP-SURVEY found`; `inspect survey`'s "survey ahead in warp" lines; client `WarpSurveyView` on
  `voidcraft:warp_survey`).
- `scripts/halcyon-fighter-flight-smoke.sh` drives the Halcyon's fighter profile with XTest on a dedicated
  server and two real clients, retaining physical-motion, input, camera, lease and exit evidence. Reserve the
  Gradle build directory for the run; see [`docs/halcyon-flight-verification.md`](docs/halcyon-flight-verification.md).
- `python3 scripts/ship-flight-baseline.py fly|write|table` records how ships fly on a headless dedicated server, and
  `python3 scripts/ship-flight-compare.py <baseline> <recording>` says `MATCH` or lists what differs beyond the measured
  scatter; it refuses a recording flown on other code than this checkout's commit. Fly a change into a folder of its own
  with `--out`. The recordings every ship must still match on the new ship engine are in
  [`verification/ship-engine/flight-baseline/`](verification/ship-engine/flight-baseline/README.md). Run nothing else on
  the machine while it flies: a flight on a slow server is refused.

## Prohibited shortcuts

- No placeholder classes, empty registries, fake tests, hard-coded demo success paths, or broad scaffolding whose only purpose is to make the repository look active.
- No global `shipHealth` substitute for physical damage where the issue requires block, component, or topology consequences.
- No client-trusted combat or resource state.
- No per-tick full flood fill, conduit search, component scan, or whole-ship replication.
- No separate simplified AI-only ship rules unless a measured scalability constraint is documented and approved.
- No unrelated dependency upgrades or sweeping rewrites.

When blocked, stop at a truthful, buildable state, preserve evidence, and report the blocker. An honest incomplete result is preferable to a false completion claim.
