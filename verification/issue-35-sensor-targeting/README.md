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
| Science publication path: production caller, codec, packet, console | `ScienceReplicationHook`, `ScienceProjectionCodec`, `ScienceReportPacket`, `ScienceReportSend`, `ScienceClientNetworking`, `ScienceClientState`, `ScienceHud`, `ScienceHudPresentation` |
| Observers reconciled against seated crew | `SensorObserverSync`, `SensorTickDriver` |
| Sensors as a real power load | `PowerAllocationSystem` attached loads, `SensorPowerPort.ofAllocation` |

## Commands run, and what they reported

Every command below was run from the repository root on the branch this evidence was produced on.

| Command | Result |
|---|---|
| `./gradlew build` | **BUILD SUCCESSFUL** — 2,930 tests, 0 failures across all ten source sets |
| `./gradlew checkFormat` | **BUILD SUCCESSFUL** — `findings: 0`, `CLEAN: no formatting findings.` |
| `./gradlew checkArchitectureSources` | **BUILD SUCCESSFUL** — `violations: 0`, `CLEAN: no module boundary violations.` |
| `./gradlew checkArchitectureBytecode` | **BUILD SUCCESSFUL** (also runs inside `build`) |
| `./gradlew verifySelectedPins` | **BUILD SUCCESSFUL** |
| `./gradlew checkLifecycleEvidence` | **BUILD SUCCESSFUL** |
| `./gradlew checkForceEvidence` | **BUILD SUCCESSFUL** |
| `scripts/dedicated-server-smoke.sh` | **PASS: dedicated server booted and shut down cleanly** |

Per-source-set test counts from `build/.../test-results`: model 724, domain 1,070, contract 23,
application 59, persistence 170, replication 126, diagnostics 42, adapter-fake 179, build-tools 240,
root platform 297 — 2,930 total, 0 failures. The Science publication path this reopen closes added
`ScienceProjectionCodecTest` (contract), `ScienceReportPacketTest` (root platform, adapter-fabric
client), `ScienceReplicationHookTest` (root platform, bootstrap), and `ScienceHudPresentationTest`
(root platform, client) — 19 new test methods; the remaining growth over the count this evidence
previously recorded is from Issue #33 work landed on `main` between the two.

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
| Science UI shows confidence, freshness, scan progress, discovered facts, uncertainty; Tactical selects only entitled targets | **Met.** Tactical's half is proved by `TargetSolutionServiceTest.Entitlement` and `SensorStationHandlersTest`. The Science half is defined and unit-tested by `ScienceProjectorTest` and `ContactProjector`'s own tests, and now published end to end: `ScienceReplicationHookTest` proves the per-observer computation, `ScienceProjectionCodecTest` and `ScienceReportPacketTest` prove the wire path round-trips and stays bounded, and `ScienceHudPresentationTest` proves the console's join logic — including that "discovered facts" renders each fact's own description (a bucket index and count, an exact value, or a quantised vector), not merely how many were disclosed. See ADR-0039 D13 |
| Weapons receive a server-owned target-solution contract, not raw hidden state | `KnowledgeLockQualityProviderTest` (6 cases), `ScienceProjectorTest.Solution`, `TargetSolution` living in `voidcraft-domain` where the wire codec cannot name it |
| Damage, sensor loss, range/environment, decay, reconnect, target destruction update knowledge correctly | `SensorSweepTest.Lifecycle`, `SensorSweepTest.Acquisition`, `SensorObserverSyncTest` (6 cases), `SensorPayloadSecrecyTest.decayDropsTheFrequency` |
| Fleet/observer tick, memory, network, and payload secrecy tests pass | `SensorScaleTest` (6 cases), `SensorPayloadSecrecyTest` (7 cases) |

## Required tests and experiments, and where each lives

| Required | Where |
|---|---|
| Basic/better/deep progression; range, quality, power, health, environment variations | `ScanProgressionTest`, `SensorSuiteMathTest`, `SensorSweepTest` |
| Every shipped mode is sustainable at its own cadence, and the heat ceiling actually silences an array that is not | `SensorSweepTest.Cadence` |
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
- A ship's suite resolves to the same number of arrays with 1 component installed as with 512,
  because arrays are found by capability index rather than by scanning the hull. This is an
  assertion about the *result*, not a measurement of cost — an earlier version of this line claimed
  the cost was measured and it was not.
- The live array runtime holds one entry per installed array and no more.

`analyses=0` in that line is correct behaviour rather than a gap: the fleet fixture parks its ships
abeam of one another, and a survey array's 70-degree cone does not cover a contact at 90 degrees
off the boresight, so only the search arrays — which can never earn `DEEP` — see them. The deep path
is exercised at close quarters in `PhysicalDiscoveryTest`, `TargetSolutionServiceTest`, and
`SensorPayloadSecrecyTest`.

## What independent review found, and what changed

Two reviewers ran against the first implementation with deliberately different briefs, on the
ADR-0002 D8 bar. Both found real defects; all are fixed, each with a regression test named for the
defect it closes. ADR-0039's "What independent review found" section lists them. The short form:

| Finding | Fix |
|---|---|
| Disclosed confidence was the raw signal — invertible to a metre-accurate range and to the target's shields, reactor and speed | Confidence is now a function of the earned tier alone |
| Subsystem entitlement matched on the cell, so a component sharing a cell with a weapon mount inherited its disclosure | Entitlement is now the disclosure that actually happened, recorded at scan time |
| Three distinguishable subsystem refusals let an observer count a target's subsystems by probing | One refusal for all of them |
| Staleness was read from the live component registry — a free, non-decaying per-component destruction and repair feed | Freshness is the age of the observer's own analysis; the service never reads the registry |
| The "estimate" was the target's exact transform with an unused sigma beside it | The believed position is snapped onto a grid as coarse as the uncertainty it reports |
| `SensorArrayRuntime` grew by one entry per destroyed-and-rebuilt dish | Bounded per hull and retained on every sweep |
| Commands resolved an observer by actor and ship, so one player at two consoles got whichever seat the ledger iterated first | Observers resolve by session — the seat the command came from |
| Every array was handed the suite's *fastest* revisit interval, so a search array beside a survey array cooked it | Each array keeps its own cadence |
| `SensorMode.FOCUSED` made more heat per sweep than its interval could shed, so it could never produce the analysis it exists for | Retuned; the sustainability invariant is now asserted for every mode of every type |
| A heat test asserted the array *did* sweep; a band test compared one call to an identical one | Both replaced with tests that can fail |

Three claims in an earlier version of this file overstated what was proved, and are corrected above
and below: a work-count assertion described as a cost measurement, a signature-enforced property
described as a test assertion, and the Science presentation described as "renderer pending" when
nothing computes or transmits it.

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
- **The Science publication path, previously outstanding, is now built.** This reopen's own scope
  was a production caller for `ScienceProjector`, wire codecs for both new projections, a packet,
  and a console — `ScienceReplicationHook`, `ScienceProjectionCodec`, `ScienceReportPacket`, and
  `ScienceHud` are that path, described in ADR-0039 D13. Auditing the gap also found that the
  pre-existing Issue #34 `ContactProjection` pipeline (confidence, freshness, discovered facts —
  the rest of acceptance criterion 4's first half) had never been wired into production either, so
  `ScienceReplicationHook` publishes it alongside the two new projections in one bundled report
  rather than leaving that half of the criterion unmet by a different omission.
- **Hull size falls back to a configured constant** for a ship with no shield bank to measure it
  from, so the size band such a ship is disclosed at is a property of server configuration. That is
  documented at `HullExtentSource` and at the bootstrap constant rather than hidden.
- **The dependency-pin drift above is not fixed here**, for the reason given: it is unrelated to
  this issue and `AGENTS.md` forbids the flag that would fix it outside its own flow. It needs its
  own issue.
- **`SUBSYSTEM_INVENTORY` is capped at sixteen and the scan window at sixty-four components**, which
  has a consequence worth stating: on a hull larger than the window, `STRUCTURAL_WEAKNESS` reports
  the worst-hurt components *of that window* rather than of the hull. That is the honest cost of a
  bounded scan, and it is why the field is a scan result rather than an oracle.
