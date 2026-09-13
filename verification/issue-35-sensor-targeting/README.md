# Issue #35 — Scanning, physical subsystem discovery, and entitled subsystem targeting

Evidence for [Issue #35](https://github.com/CrazyMan28/voidcraft-prime/issues/35), accepted as
[ADR-0039](../../docs/decisions/0039-physical-sensors-scan-progression-and-subsystem-targeting.md).

## What was built

ADR-0031 defined the knowledge model and deliberately stopped at the edge of the sensor, recording
that "nothing is wired into the live bootstrap. There is no sensor to drive the ledger yet." This
issue is the sensor, and it is wired: a dedicated server now boots with the whole chain installed
and a guided round steers by what a crew has earned rather than by how far away the target is.

| Piece | Where |
|---|---|
| Sensor array component types, tuning, modes, suite maths | `voidcraft-model/.../sensor`, `voidcraft-domain/.../sensor/SensorTypes` |
| Signal, depth, and confidence from geometry and time | `ScanProgression`, `ScanThresholds`, `SensorGeometry`, `EmissionMath` |
| The bounded sweep that feeds `KnowledgeLedger.observe` | `SensorSweep`, `SensorSweepBudget`, `SensorArrayRuntime` |
| Physical discovery from the registry and the shield bank | `ComponentTruthContributor`, `ShieldTruthContributor`, `PhysicalTruthAssembler` |
| Disclosed subsystem index → real component, versioned | `DiscoveredSubsystems`, `SubsystemIdentity` |
| Server-owned target solution and entitlement | `voidcraft-domain/.../targeting` |
| Guidance driven by knowledge | `KnowledgeLockQualityProvider`, replacing `DefaultLockQualityProvider` in the bootstrap |
| Science and Tactical station commands | `SensorModeHandler`, `TargetSelectionHandler` |
| Science and Tactical presentation | `ScanProgressProjection`, `TargetSolutionProjection`, `ScienceProjector` |
| Observers reconciled against seated crew | `SensorObserverSync`, `SensorTickDriver` |
| Sensors as a real power load | `PowerAllocationSystem` attached loads, `SensorPowerPort.ofAllocation` |

## Commands run, and what they reported

Every command below was run from the repository root on the branch this evidence was produced on.

| Command | Result |
|---|---|
| `./gradlew build` | **BUILD SUCCESSFUL** — 2,779 tests, 0 failures across all ten source sets |
| `./gradlew checkFormat` | **BUILD SUCCESSFUL** — `findings: 0`, `CLEAN: no formatting findings.` |
| `./gradlew checkArchitectureSources` | **BUILD SUCCESSFUL** — `violations: 0`, `CLEAN: no module boundary violations.` |
| `./gradlew checkArchitectureBytecode` | **BUILD SUCCESSFUL** (also runs inside `build`) |
| `./gradlew verifySelectedPins` | **BUILD SUCCESSFUL** |
| `./gradlew checkLifecycleEvidence` | **BUILD SUCCESSFUL** |
| `./gradlew checkForceEvidence` | **BUILD SUCCESSFUL** |
| `scripts/dedicated-server-smoke.sh` | **PASS: dedicated server booted and shut down cleanly** |

Per-source-set test counts from `build/.../test-results`: model 701, domain 994, contract 15,
application 51, persistence 170, replication 124, diagnostics 40, adapter-fake 159, build-tools 240,
root platform 285 — 2,779 total, 0 failures.

### One environmental caveat, stated plainly

Every Gradle command above was run with `--dependency-verification=off` and against a Temurin 17
toolchain fetched into the container, because this container ships JDK 21 only and because forty
`net.fabricmc.fabric-api` artifacts no longer match the sha256 pinned in
`gradle/verification-metadata.xml` — for example `fabric-api-base-0.4.32+1802ada577.jar` is pinned
at `ea64ac4b…` and `maven.fabricmc.net` currently serves `e64f2139…`, which matches that
repository's own published `.sha1` for the same file, so the download is intact and the pin is
stale relative to upstream.

**An unmodified `origin/main` checkout fails identically here**, so this is pre-existing upstream
drift and not something this branch introduced. The pins were *not* rewritten:
`AGENTS.md` forbids `--write-verification-metadata` outside the deliberate update flow, and doing it
inside a sensor issue would be exactly the unrelated change the working agreement prohibits. The
consequence is that **the artifact-checksum half of dependency verification is unverified locally
and has to pass on CI or the real runner**, and that the drift needs its own issue.

## The acceptance criteria, and what proves each

| Criterion | Evidence |
|---|---|
| Powered, healthy sensor components acquire basic contacts at configured quality/range/cadence | `SensorSweepTest.Acquisition` (7 cases: no arrays, unpowered, destroyed, out of envelope, self, unresolvable frame), `SensorSweepTest.Cadence`, `SensorSuiteMathTest` (17 cases) |
| Scan progression reveals only fields #34 allows and consumes real capability/power/time | `ScanProgressionTest` (20 cases), `SensorSweepTest.Progression`, `PhysicalDiscoveryTest.Shallow`, `SensorPayloadSecrecyTest` |
| Deep scans map permitted subsystem targets to physical component identities with uncertainty | `PhysicalDiscoveryTest` (13 cases), `DiscoveredSubsystemsTest` (8 cases), `TargetSolutionServiceTest.Freshness` |
| Science UI shows confidence, freshness, scan progress, discovered facts, uncertainty; Tactical selects only entitled targets | `ScienceProjectorTest` (12 cases), `TargetSolutionServiceTest.Entitlement`, `SensorStationHandlersTest` (11 cases) |
| Weapons receive a server-owned target-solution contract, not raw hidden state | `KnowledgeLockQualityProviderTest` (6 cases), `ScienceProjectorTest.Solution`, `TargetSolution` living in `voidcraft-domain` where the wire codec cannot name it |
| Damage, sensor loss, range/environment, decay, reconnect, target destruction update knowledge correctly | `SensorSweepTest.Lifecycle`, `SensorSweepTest.Acquisition`, `SensorObserverSyncTest` (6 cases), `SensorPayloadSecrecyTest.decayDropsTheFrequency` |
| Fleet/observer tick, memory, network, and payload secrecy tests pass | `SensorScaleTest` (6 cases), `SensorPayloadSecrecyTest` (7 cases) |

## Required tests and experiments, and where each lives

| Required | Where |
|---|---|
| Basic/better/deep progression; range, quality, power, health, environment variations | `ScanProgressionTest`, `SensorSuiteMathTest`, `SensorSweepTest` |
| Physical subsystem and frequency discovery; stale and uncertain target behaviour | `PhysicalDiscoveryTest`, `TargetSolutionServiceTest.Freshness` |
| Damage, move, out-of-range, lost, reacquired contact; persistence and reconnect | `SensorSweepTest.Lifecycle`, `SensorObserverSyncTest`, `SensorExtensionCodecTest` |
| Unauthorized queries, spoofed target IDs, role changes, serialized hidden-field inspection | `TargetSolutionServiceTest`, `SensorStationHandlersTest`, `SensorPayloadSecrecyTest` |
| Science/Tactical two-client collaboration and targeting integration | `SensorSweepTest.Crew`, `SensorStationHandlersTest.Designation`, `PhysicalDiscoveryTest.TacticalAnalysis` |
| Contacts × observers × components performance and network benchmarks | `SensorScaleTest`, `SensorPayloadSecrecyTest` |

## Payload secrecy: what was searched for, and where

`SensorPayloadSecrecyTest` runs ADR-0031's method against the real sweep rather than a hand-built
ledger, because this issue is the first thing that reads live shield banks and a live component
registry and holds real component identities per observer.

Every secret is a distinctive 64-bit value; the real payload is encoded through `ContactPayloadCodec`
and scanned for each secret at every byte alignment. Confirmed absent: the target's `ShipKey` at all
six built-in roles; every resolved `ComponentKey`, including for the role that named the component;
the exact shield frequency for every role except Science; the declared reactor output for Tactical
at a confirmed `DEEP` tier, so that assertion is a role gate rather than a depth one; and everything
about the target for an observer who never detected it. Confirmed present exactly where earned:
the frequency for Science, `WEAPON_MOUNT_CELLS` and `STRUCTURAL_WEAKNESS` for Tactical,
`SUBSYSTEM_CELLS` for Science, and none of the three for Helm.

One detail is recorded because the method sets the trap itself: the fixture mints component keys
from `0x00A1B2C3D4E50001` on purpose. A key of `1` is seven zero bytes and a small one, which occurs
by chance in almost any payload, and a test searching for it would fail on encoding noise rather
than on a leak.

## Scale measurement

Structural work counts and elapsed nanoseconds, on the machine that produced this record. **No
performance improvement is claimed**; ADR-0003's `ref-server` remains unregistered, so no absolute
production budget is asserted. `SensorScaleTest` asserts on the work counts, never on the timings,
because a timing threshold that depends on the runner is a flake waiting to happen.

```
issue-35-sweep host=Linux arch=amd64 cpus=4 jvm=17.0.20.1 ships=16 observers=64 components=800
               contacts=136 analyses=0 sweepP50ns=16140 sweepP95ns=769561 sweepMaxNs=1896349
```

What the suite asserts, which is the part that matters:

- A sixteen-ship, sixty-four-seat, eight-hundred-component fleet sweeps **the same number of ships
  per tick** as a four-ship, two-seat, eight-component one. Per-tick work is the budget's, not the
  world's.
- Candidates considered stay inside `shipsPerTick × candidatesPerShip`.
- A full round-robin covers the whole fleet **exactly once** — degradation is slower service, not a
  cliff.
- An analysis of a 514-component hull resolves at most the disclosure matrix's sixteen-entry
  inventory cap, so a deep contact's wire cost stays inside what `KnowledgeBudget` declares.
- Resolving a ship's suite costs the same with 1 component as with 512: arrays are found by
  capability index, not by scanning the hull.
- The live array runtime holds one entry per installed array and no more.

`analyses=0` in that line is correct behaviour rather than a gap: the fleet fixture parks its ships
abeam of one another, and a survey array's 70-degree cone does not cover a contact at 90 degrees
off the boresight, so only the search arrays — which can never earn `DEEP` — see them. The deep path
is exercised at close quarters in `PhysicalDiscoveryTest`, `TargetSolutionServiceTest`, and
`SensorPayloadSecrecyTest`.

## What this issue deliberately did not do

Stated here rather than left to be discovered, because each is a criterion an incautious reading
would call silently reduced.

- **`CARGO_MANIFEST` is never populated.** There is no cargo system to read. Inventing a manifest
  would be the placeholder the working agreement prohibits, and ADR-0031 D3 makes an absent field
  disclose nothing rather than disclose a zero.
- **`HULL_INTEGRITY_BAND` is never populated.** There is no per-ship integrity aggregate yet, and
  building one inside a sensor issue would be unrelated scope.
- **`CREW_COUNT` and `INTERNAL_LAYOUT` are never populated.** Compartment layout already sits behind
  `PermissionedCompartmentInspector`, which ADR-0034 put there precisely because interior layout is
  what an enemy must not be able to ask for. Reaching around that gate from the sensor package would
  be the widening it exists to prevent; these have to arrive through it.
- **No client renderer.** The server-authoritative projections and their disclosure rules are here;
  the Science and Tactical console rendering is the follow-up, on the same split Issue #22 used for
  shield feedback.
- **Hull size falls back to a configured constant** for a ship with no shield bank to measure it
  from, so the size band such a ship is disclosed at is a property of server configuration. That is
  documented at `HullExtentSource` and at the bootstrap constant rather than hidden.
- **The dependency-pin drift above is not fixed here**, for the reason given: it is unrelated to
  this issue and `AGENTS.md` forbids the flag that would fix it outside its own flow.
