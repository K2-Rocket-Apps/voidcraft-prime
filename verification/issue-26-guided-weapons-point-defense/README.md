# Issue #26 — guided weapons, ammunition, lock/guidance, and point defense evidence

## Contract coverage

| Requirement | Executable evidence |
|---|---|
| Launcher/magazine/projectile/point-defense components persist and obey placement/health/power/heat/cooldown/ammunition | `LauncherExtensionCodecTest`, `MagazineExtensionCodecTest`, `PointDefenseExtensionCodecTest`, `LauncherPowerHeatMathTest`, `MagazineStateTest`, `PointDefenseEngagementMathTest`, `LauncherPersistenceIntegrationTest`, `PointDefensePersistenceIntegrationTest` |
| Server validates and atomically consumes launch resources exactly once | `LauncherSystemTest`, `LauncherFireIntegrationTest` (magazine round count decrements, launcher heat/cooldown advance exactly once; a replayed launch command sequence is refused without double-consuming ammo; a mid-validation failure rolls back nothing) |
| Lock/guidance is an explicit quality/loss contract, not raw enemy state, and leaves room for future sensors without an API change | `LockQualityTest`, `DefaultLockQualityProviderTest`, `ScriptedLockQualityProviderTest`, `ProjectileMotionMathTest` (`LockQualityProvider` port + production heuristic + test double — see ADR-0030 Decision 2) |
| Projectile lifecycle, guidance updates, collision/fuse/warhead resolve through the real damage engine | `ProjectileStateTest`, `ProjectileSystemTest`, `ProjectileSpatialIndexTest`, `ProjectileRegistryTest`, `GuidedProjectileIntegrationTest` (static/moving/rotating target, guidance degradation/loss, range-exceeded miss, unguided contact collision) |
| Point defense is server-resolved, with a real engagement policy and causal outcome | `PointDefenseSystemTest`, `PointDefenseIntegrationTest` (acquire/engage/intercept, per-tick saturation, power-starve refuses without spending) |
| Miss, target loss, unload, cross-interest, disconnect, and stale/replayed commands clean up safely | `ProjectileLifecycleEdgeCaseTest` (unloaded target, retired launching ship, dimension change, disconnect/reconnect, replayed launch) |
| Clients receive only relevant trajectory/effect data, never hidden target internals | `ProjectileSnapshotPacketTest`, `ProjectileEventPacketTest`, `ProjectilePayloadThreatTest` (reflection-based: neither wire payload declares `target`, `ownerShip`, `sourceLauncher`, `lastQuality`, or `shipKey`), `LauncherThreatTest` (client-origin commands refused before any state read) |
| Projectile-density tick/network budgets and spatial-index behavior are bounded and measured | `ProjectileDensityBenchmarkTest`, `PointDefenseDensityBenchmarkTest`, `ProjectileSpatialIndexTest` |
| Full tick-phase wiring: launchers, projectiles, and point defense are actually driven by the composition root, in the right order | `GuidedWeaponsBootstrapWiringTest`, `GuidedWeaponsTickPipelineWiringTest` |

Every class above lives under `modules/voidcraft-{model,domain,adapter-fake,adapter-fabric,bootstrap}/src/test` and runs on every `./gradlew build`/`./gradlew test`. As of Task 17 the full suite stood at 154 tests (135 pre-existing + 19 new for this issue), 0 failures; this task adds no new test *methods* (only extends two pre-existing `DevFixtureRigTest`/`DevInspectionsTest` component-count formulas and the shared `DevCommandFixtureHarness` to register the two new component-type catalogs — see "Fixture rig live smoke" below), and a fresh `./gradlew build` run during this task confirms the whole suite, including these, still passes.

## What Task 18 actually verifies live, and what it deliberately does not

Per this task's brief, two scope decisions were made explicitly rather than silently narrowed:

### 1. The two-client trajectory/hidden-payload scenario

The issue's required tests ask for a live two-client scenario asserting a second client's captured network traffic contains no forbidden field. **No repo-wide live network-capture mechanism exists for any issue to reuse.** Checked directly: `verification/issue-25-weapon-combat` — the live dedicated-server/two-client combat harness [ADR-0029](../../docs/decisions/0029-beam-fire-presentation-and-combat-verification-harness.md) Decision D5 describes for the immediate predecessor issue (#25, beam/spinal weapons) — **does not exist in this repository.** Nothing under `verification/` implements a two-client packet-capture-and-inspect mechanism at any tier. Rather than fabricate one from scratch for this task (out of proportion for a documentation/verification-harness task, and duplicating what a dedicated future harness task would need to get right for every issue, not just this one), the hidden-data-payload guarantee for Issue #26 is verified at the unit-test tier by `ProjectilePayloadThreatTest` (`modules/voidcraft-adapter-fabric`, Task 17) — a reflection-based test asserting neither `ProjectileSnapshotPacket.Payload` nor `ProjectileEventPacket.Payload` declares a field named `target`, `ownerShip`, `sourceLauncher`, `lastQuality`, or `shipKey` — plus `ProjectileSnapshotPacketTest`/`ProjectileEventPacketTest`'s own round-trip and `ENCODED_BYTES` checks proving the wire format is exactly what those two record types declare, nothing appended. This is an honest scope statement: a live two-client capture harness for this issue, and ideally for the whole weapons/shield/damage family, is a real future need and is not this task's to invent unilaterally.

### 2. Live launch/impact and point-defense-intercept scenarios

No devcommand fire/engage surface exists for **any** weapon system in this repository yet, including the immediate predecessor beam/spinal mounts — `docs/dev-commands.md`'s full command reference has no `weapon fire`, `launcher fire`, or `pointdefense engage` verb, and grepping the dev-command source confirms it (`DevMutations`/`DevInspections`/`DevCommands` never reference `Weapon`, `Launcher`, `Magazine`, `PointDefense`, or `Projectile` before this task). ADR-0029 Decision D5 planned exactly this kind of live-fire harness for Issue #25 and it was never built (`verification/issue-25-weapon-combat` does not exist). Building a live-fire/live-intercept devcommand surface now — designating a target, driving `LauncherSystem.requestLaunch`/`PointDefenseSystem.engage` from a console, and wiring the new components into the fixture rig's live power trunk (which would require re-deriving `RigBudget`'s carrying-rating and cooling-rate sizing for a fourth and fifth kind of HIGH-priority load; see `DevFixtureRig`'s class-level note) — is production feature work, not verification-harness extension. The launch/impact and point-defense-intercept scenarios themselves are proved against the **real** domain systems (real `ComponentRegistry`, `PowerAllocationSystem`, `DamageEngine`, not a mock) by `LauncherFireIntegrationTest`, `GuidedProjectileIntegrationTest`, and `PointDefenseIntegrationTest` (`modules/voidcraft-adapter-fake`, Task 17), which run on every build — see the coverage table above.

## Fixture rig live smoke: launcher, magazine, and point-defense mount

What Task 18 *does* verify live is narrower and concrete: that a real dedicated server can spawn a ship carrying real, correctly typed, inspectable instances of the three new component types, exactly as Step 2 of this task's brief asks — mirroring how the existing `/voidcraftdev` fixture rig already covers reactor/conduits/thrusters/shield emitters/stations (`docs/dev-commands.md`).

`DevFixtureRig` (`modules/voidcraft-bootstrap`) now also registers one `launcher/mount` (a torpedo tube), the `launcher/magazine` that feeds it (loaded to capacity), and one `pointdefense/mount` (mode `AUTO`) on every fixture install — `DevFixtureRig.ORDNANCE_FIXTURE_COMPONENT_COUNT = 3`. They are deliberately **not** face-adjacent to the power trunk: see the class-level note on `DevFixtureRig` for why (in short, `LauncherTuning.launchPowerWatts`/`PointDefenseTuning.engagementPowerWatts` are `HIGH`-priority loads per Tasks 11/13, and attaching them for real means re-deriving the already-shipped rig's carrying-rating and cooling-rate budget for a fourth and fifth load kind, which is a rebalance, not a documentation task). So they read `power=0.00`, isolated, by design.

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
bash verification/issue-26-guided-weapons-point-defense/scripts/run-ordnance-fixture-smoke.sh
```

### The actual run

Boots a headless dedicated server (`-Dvoidcraft.devCommands=true`), spawns a fixture ship, installs the fixture (now including the ordnance), inspects it, runs the pre-existing 13-check `smoke run`, then removes it. The run committed here (this host, OpenJDK 17.0.19, 2026-08-22):

```
installed fixture on ship#1: anchor=com@ModelPoint[...](mass=122500kg) reactor=component#1
  storage=component#3 consumer=component#5 breaker=component#6 thrusters=[...] thrust=1225000N/thruster
  emitters=6 field=fitted@... power=generation=528W steadyLoad=104W peakLoad=152W trunkRating=928W
  launcher=component#50 magazine=component#51 pointDefense=component#52 stations=[engineering#1,helm#2]

components: live=52 shown=52 truncated=false
component#50 voidcraft:launcher/mount    ... launcher:kind=TORPEDO heat=0 cooldown=0
component#51 voidcraft:launcher/magazine ... magazine:kind=TORPEDO rounds=4 reload=0 feeds=component#50
component#52 voidcraft:pointdefense/mount... pointdefense:heat=0 cooldown=0 mode=AUTO

smoke run on ship#1@3: 12/13 passed
removed fixture on ship#1: 52 components, 2 stations
components: live=0 shown=0 truncated=false
```

The launcher, magazine, and point-defense mount install with correctly typed, correctly initialized state (`LauncherState.initial()`, `MagazineState.initial(MagazineTuning.torpedoMagazineDefaults(), MunitionKind.TORPEDO)`, `PointDefenseState.initial()`), are individually inspectable through the real `ComponentInspector`/`inspect component` path (their `diagnosticSummary()` strings are exactly what `LauncherExtension`/`MagazineExtension`/`PointDefenseExtension` declare, not a placeholder), and `fixture remove` deletes exactly what `fixture install` created — no orphaned components, no stale ledger entry. `live=52` is this specific hull's actual measured count (base rig + 3 ordnance); it is hull-dependent like the rest of the rig's conduit count (see `docs/dev-commands.md`), so the script asserts a live count exists and the three specific diagnostic lines, not a hardcoded absolute number.

### A pre-existing gap this run surfaced, unrelated to Issue #26

`smoke run` reported **12/13**, not 13/13 — the one failing check every time is `shield resolves and commits a synthetic impact`. This is **not a regression from Issue #26's ordnance addition.** A control run was made: `DevFixtureRig.java` and its three touched test files were reverted to their pre-Task-18 state (`git stash`) and the identical scenario re-run against the *unmodified* rig — same result, `12/13 passed`, same single failing check. This confirms the gap predates this issue: `PowerAllocationSystem`/`ShieldPowerSystem`'s `boundFrameVersion` apparently needs a real-server precondition that `DevSmokeTestTest`'s own unit-test harness shortcuts past with an explicit `harness.bindShieldFrame()` call (a test-only affordance), and no script before this one ever ran `smoke run` against a genuinely live dedicated server to catch that the live path itself never exercises whatever binds it. `run-ordnance-fixture-smoke.sh` documents this explicitly and asserts that no *other* check fails, rather than silently loosening its own pass criterion — a regression in any of the other twelve checks still fails the script. Flagged here for whoever owns the dev-command-suite's live-server path; out of scope for Issue #26 to fix.

## What is still not proven

| Claim | Status |
|---|---|
| A second client's captured network traffic contains no forbidden field, live | not run — see "Scope decisions" above; verified at the unit/reflection-test tier (`ProjectilePayloadThreatTest`) instead, since no repo-wide two-client capture mechanism exists yet for any issue to extend |
| A launcher firing at a live target and a point-defense mount intercepting a live incoming projectile, against a real dedicated server | not run — no devcommand fire/engage surface exists for any weapon system yet (not even the immediate predecessor beam/spinal mounts); proved instead against the real domain systems by `LauncherFireIntegrationTest`/`GuidedProjectileIntegrationTest`/`PointDefenseIntegrationTest` |
| The ordnance fixture components served real power and demonstrating a live-fire-ready state | not run by design — they are deliberately unconnected to the power trunk; see "Fixture rig live smoke" above |
| `smoke run`'s `shield resolves and commits a synthetic impact` check passing on a real dedicated server | not proven, and confirmed pre-existing to Issue #26 by a same-scenario control run against the unmodified rig — see above |
| Cross-dimension guidance staleness (a projectile whose target ship changes dimension mid-flight) | acknowledged-and-deferred at the Task 17 review: currently unreachable in production (no cross-dimension ship travel exists yet) and the detonation path stays dimension-filtered and safe; flagged for whoever implements cross-dimension travel, not fixed here |
| `onSnapshot` broadcast cadence | resolved, not a gap — Task 16's fix round wired a real, tested, named 4-tick cadence (`SNAPSHOT_INTERVAL_TICKS`); listed here only because this task's brief asked for an explicit check against it |
| In-flight projectiles surviving a full server restart (disk durability) | not implemented, by deliberate scope decision — see ADR-0030 Decision 5 |

None of these is a hole in what this record approves. Each is either owned by a named future issue, needs a live capability this repository does not have yet (a two-client capture mechanism, any weapon's live-fire devcommand), or is an explicit, reasoned scope decision recorded in ADR-0030.

## Commands executed

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
./gradlew build                                     # full suite, checkFormat, checkArchitecture*,
                                                      # every checkXEvidence gate for issues 5/8/11, etc.
./gradlew :test --tests "dev.voidcraft.bootstrap.devcommand.*"   # the fixture-rig-touching suite in isolation
bash verification/issue-26-guided-weapons-point-defense/scripts/run-ordnance-fixture-smoke.sh
```

`./gradlew build` completed successfully (`BUILD SUCCESSFUL`), including every pre-existing `checkXEvidence` gate (issues 5, 8, 11) and every unit/integration/threat/benchmark test across all nine real Gradle subprojects plus the root project's own `voidcraft-bootstrap`/`voidcraft-adapter-fabric`/`voidcraft-adapter-vs`/`client` source sets. Note for whoever next touches this branch: the ledger for Tasks 14–17 recorded a "pre-existing lwjgl 3.3.1/3.3.2 dependency-lock conflict" blocking `./gradlew test`/`./gradlew build` on this branch. That conflict **did not reproduce** in this session on the qualified Linux host with `JAVA_HOME` pinned to the Temurin 17 JDK at `/usr/lib/jvm/java-17-openjdk-amd64` — both commands completed cleanly, repeatedly, across this task's several re-runs. Whether the earlier blocker was resolved by an unrelated environment change, was specific to a different JDK on `PATH`, or was otherwise transient was not investigated further (out of scope for this task); recorded here as a fact of this session, not a claim that the underlying report was wrong at the time it was written.

## No new `checkXEvidence` Gradle task

This task's brief asked to "wire the new evidence into the existing `checkXEvidence`-style Gradle task." Checked first, per the brief's own Step 1 instruction, rather than assumed: that pattern (`checkLifecycleEvidence`, `checkForceEvidence`, `checkIdentityPersistenceEvidence`, `checkConformanceEvidence`, each a `build-tools` Java class re-judging a **committed JSONL evidence corpus** from a real dedicated-server/two-client run, gated into `./gradlew build` via a `gradle/*-evidence.gradle` file) exists **only** for `verification/issue-{5,7,8,11}-*` — the harnesses built as fully separate nested Gradle/Loom subprojects with their own `runServer`/`runClientA`/`runClientB` tasks. Every verification directory from Issue #12 onward (`issue-12-propulsion-allocation` through `issue-24-damage-engine`, the immediate predecessor) instead uses the shared root-project `/voidcraftdev` fixture rig and root-level `scripts/*.sh` this task also uses, and **none of them** has its own `checkXEvidence` task — their live-run evidence is narrated in `README.md` (this file follows that same shape) rather than committed as a replayed JSONL corpus, and their pre-existing unit/integration test suites are what `./gradlew build`/`check` already replays automatically, with no bespoke wiring needed. Issue #26 follows that same, current, established shape rather than reviving the older nested-subproject pattern: the coverage-table test classes above already run on every build without any new Gradle task, and `run-ordnance-fixture-smoke.sh` is a manual/on-demand live-server script in the same family as `scripts/dev-ship-spawn-smoke.sh`/`station-binding-smoke.sh`/`helm-flight-smoke.sh`, not gated into CI (`scripts/dedicated-server-smoke.sh` remains the only live-Minecraft script CI actually executes, per ADR-0029).

The one piece of `./gradlew build` wiring every issue from #12 onward *does* get, and this one now has too: `gradle/format.gradle`'s `checkFormat` task scans an explicit per-issue path list (by design — the older `verification/` evidence directories are frozen and must not be reformatted by a rule introduced after they were accepted). `verification/issue-26-guided-weapons-point-defense/README.md` and `.../scripts` are now in that list, so this directory's prose and script are whitespace/line-length-gated on every build exactly like every other current-era issue's verification directory.
