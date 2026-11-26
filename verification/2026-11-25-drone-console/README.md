# Drone console crash and automatic deployment follow-up

## Report and scope

The owner reported a crash after Damage Control → Drones → a drone control, and repair drones
not automatically deploying when a capital ship was hit by Nullstars. `reported-crash.log` retains
the supplied build identity and fatal stack. Its build is the inspected `develop` commit
`2bef40a08f85b702aee321a9224ed40d6256f065`, which already contains navigation PR #804.

The fatal exception is `decompression packet exceeds byte budget`, from
`DecompressionStatePacket.write` through the decompression replication hook in the server tick.
Before it, Bastion bay 2 advances its launch from stroke 0 to 17, then waits on the inner hatch.
The single initial `NO_POWER` line is followed by movement; it does not establish sustained power
failure. The separate Nullstar report has no task, cargo or bay telemetry in this log, so its exact
runtime refusal cannot be identified from the attachment alone.

## 2026-11-26 continuation: CI #981 completed on `a2c4fcaf`

The earlier "CI #981 building / current mission pending" status is superseded for
`a2c4fcafd4e7ad45c2d1aff5d878c68617720654` by the completed
[CI #981](https://github.com/K2-Rocket-Apps/voidcraft-prime/actions/runs/45679788145)
logs. Its PR merge checkout was `0424ab39fa5f92db0002140c5e94bd0ebd923fe7`, tree
`caf0510108f000632eda35339e833de291438e0f`, against `develop` at `2bef40a08f85`.
The exact commands, job links, provenance, log-copy hashes and limits are retained in
[`ci-981-result.json`](ci-981-result.json).

- **Full build PASS in 35m14s:** 94 actionable tasks, 81 executed and 13 cached;
  zero format, source-boundary or bytecode-boundary findings. Root tests, registry tests
  and affected module tests executed. The complete JUnit case total is unavailable.
- **113/113 Python witness tests PASS.** The real Bastion AUTO repair/redock mission
  passed in Overworld at tick 2,760 and natural vacuum at tick 13,580. Each phase
  restored all six named damaged panels with matching material receipts, emptied the
  complete queue, observed six simultaneous flights and returned the same six drones
  to their own physical cradles with positive battery/health and no fault.
- Space retained 13 qualified pressure holds with 1,212-1,305 positive-transfer ticks
  and final pressure 4,932.076-4,998.403 Pa below the unchanged 5,000 Pa interlock.
  Real encoded packet maxima were 1,875 bytes in Overworld and 1,961 in space.
- Client boot/capture scripts and protected-JAR checks passed. **Overall CI still
  failed** at the later match-staging gate: 37/39 assertions passed; worst ticks were
  1,449.659 and 6,799.490 ms against the 1,000 ms limit. Both matches otherwise finished
  and reset cleanly. The timings do not identify the responsible stack. Hull lint and
  TNT were skipped; the timing gate remains unchanged.

The drone mission uses a real development dedicated server (`runServer`) with observation
instrumentation. Packaged protected-JAR boot and ship-system smoke are separate checks.
Damage uses the production damage-injection command; this is not a rendered console-click,
two-client/LAN, player-fired Null Star or moving-carrier qualification. GitHub artifact
quota prevented retention of raw CSVs, screenshots and the exact built JAR, so the completed
console summaries are the retained evidence and unavailable values are not inferred.

### Additional clear-retry correction from this review

Independent review found that the composition hook removed a retired ship's engine ID
immediately even when its clear packet was rejected, threw or exhausted the observer budget.
The coordinator correctly retained the clear, but subsequent attempts had no transport route.
The hook now retains the ID until every delivered observer state has cleared or disconnected.
A single immutable retained-ship snapshot keeps cleanup linear; active-only ticks allocate none.
Entitlements, atmosphere state, packet limits and gameplay are unchanged.

The four new retirement tests exercise the real coordinator and hook cleanup. They cover
refused/throwing clears, two observers and final disconnect, 911 simultaneous retirements
forcing a clear into the next tick, and active ships with no remaining observer. Restoring
only the original cleanup in an isolated source copy fails three of the four tests; the
unaffected active/disconnect control passes. The correction passes all four, the two existing
hook tests and six coordinator tests: **12/12**. A separate agent reviewed the final source.

Fresh Java 17 verification also passes **94/94** drone and Null Star integration cases and
**18/18** packet/observer cases. Six coordinator cases overlap the two networking runs, so this
is **118 distinct Java tests**, with no failures/errors/skips, plus **113/113** Python witness
tests. The new correction changes neither the drone controller nor the live witness. Runtime
class-loading audits found no changed source reused from the cached binary baseline.
The source and format gates pass on the hydrated source subset. Exact commands, source hashes,
review scope and the failing-before evidence are in
[`continuation-review-result.json`](continuation-review-result.json).

These are focused source-overlay checks, not a new full local Gradle or Minecraft run. The
complete CI and physical-mission results above belong to parent `a2c4fcaf`; the subsequent
clear-retry source requires its own CI. The PR remains draft while normal CI and the original
rendered console/two-client acceptance are incomplete. No gate is waived and no issue is closed.

## Completed verification on published `90467e9a`

The corrected source passed **93/93 focused Java 17 tests**, with zero failures, errors or skips.
All 98 production sources compiled into 278 class files. Independent checks matched all 87 PR paths
and 164 source/evidence blobs to publication, found no format issues, and found no source-boundary
violations across 160 source files and 6 resources. The existing 100-tick blocked-bay failover test
passed unchanged. Ordinary return redocked at tick 248, airborne retask at 397, and docked AUTO at 679;
each retained health 250 and positive battery. Both preferred-only UNKNOWN and actual budget-DEFERRED
variants waited without a hard fault or material spend, then completed paid repair and all 208 launch
and 208 recovery strokes. [Focused result](departure-classification-90467e9a-result.json) records the
per-class totals, exact source/seal identities and lifecycle trace hashes.

All six predeclared pressure-model processes completed with exit 0 and PASS before the local execution
workspace became unavailable. Each finished 12 paid repairs, an empty queue and six healthy exact docks,
with all 512 initial items accounted for (500 remaining), no collision/loss/material violation and gas
error below 5e-10 mol. Their 160 warmup and 18,000 post-damage tick limits were unchanged.

| Mode and profile | Finish tick | Launches | Emergency recalls | Minimum charge |
| --- | ---: | ---: | ---: | ---: |
| Same-controller single-bay natural-admission control | 16986 | 20 | 8 | 26% |
| FITTED full-control | 11132 | 14 | 3 | 32% |
| FITTED local-observed-rounded | 10568 | 14 | 2 | 32% |
| FITTED four-partial | 12841 | 15 | 4 | 29% |
| FITTED natural-admission | 13247 | 16 | 4 | 29% |
| FITTED staggered-damage | 12824 | 16 | Not extracted | 31% |

The same-controller old-forecast control also passed. The FITTED comparison finished 3,739 ticks sooner,
with 4 fewer launches and 4 fewer recalls; this does not isolate the individual endpoint/admission/cost
corrections or prove the shared forecast was uniquely necessary to finish. The prior measured pressure
underestimate remains independently demonstrated. [Completed model results](shared-cabin-90467e9a-model-result.json)
preserve all outcomes, input hashes, assumptions, observed gas/material values and the attribution limit.

The independent reviewer checked every model input and read the first four completed cases before the
outage. The last two completed outputs were retained by the producer, but the subsequent full raw-data
review and aggregate/hash/archive command were interrupted. Per-case files were saved by each runner;
a complete aggregate manifest or downloadable evidence archive is not claimed. No separate local
real-server mission started. Normal packaged CI remains the available current-head live verification
path; its results are recorded on the PR as the jobs finish. Historical game passes below retain their
actual source revisions. [CI #977 protected result](ci-977-protected-result.json) also records that older
revision's completed protected build, persistence and real-server checks, without implying a new-head run.

## CI #976 reliability follow-up at `d735f78a`

The complete build and the first real Overworld/space mission passed on this published production
version. Its later match-loop gate failed two staging-time limits that also fail on the exact source
tree of pre-PR `develop`. The one unchanged failed-jobs retry then exposed a different, blocking result:
Overworld passed again, but a fresh space fleet observation met the catastrophic-state predicate before
the mission deadline. The prior successful mission does not clear that loss.

The last stored noncatastrophic flight summary is at tick 9,760. A queue sample at 9,800 has eight tasks
pending and only two named targets restored. Neither timestamp identifies the first catastrophic row.
The completed console log names `failure-space-drones.txt` but does not contain its text. Artifact quota
discarded that report and the raw CSVs, so the affected drone, first failing tick, battery, health and
navigation cause are unknown. No particular failure mechanism is inferred from the retained summaries.

[Attempt 1](ci-976-attempt1-result.json) preserves the first mission pass and later match failure;
[attempt 2](ci-976-attempt2-live-failure.json) preserves the new mission failure and its exact unknowns.
One exact-production local diagnostic completed and was independently rejudged PASS: Overworld at
tick 2,940 and space at 19,320, with twelve paid repairs, an empty complete queue and six healthy physical
docks in each phase. Space minimum charge was 27%, minimum health 250, and 21 qualified launches each
had 1,192 to 1,367 positive pump ticks. The actual process exited zero. The retained raw local traces
support this pass, which did not reproduce or identify the CI loss.
[Local diagnostic result](local-diagnostic-ci976-loss-result.json) records its provenance and limits.

The launcher now emits bounded failure evidence to Actions stdout after its existing cleanup: the
captured console report, the first catastrophic fleet row in the retained scan, recent per-unit
navigation/bay transitions and final rows. Each CSV read is bounded to a 2 MiB tail; omitted prefixes,
rows and truncated text are labeled. At most ten 16 KiB records are emitted, including an error fallback.
Missing files or broken stdout cannot replace the original failure. No live command, mission predicate,
deadline, pressure/battery/material requirement or cleanup behavior changes in this diagnostic update.

## Follow-up diagnosis on published production

A separate, executed controller lifecycle proves an ordinary-return endpoint defect. The planner
uses the mouth cell centre, but flight substitutes the actual even-width mouth. At the committed
partial-block geometry, the cell-centre connector is clear, the actual direct connector is blocked,
and a checked two-segment detour to the physical mouth exists. The old production never moves: it
replans 2,914 times and reaches `DISABLED_ADRIFT` at tick 6,000 with health 250, battery zero and its
carried item conserved. No peer, bay reservation or pressure delay is present.
[The baseline](ordinary-return-endpoint-d45b66c4-result.json) preserves the precise pose, shape and trace hashes.
This is a controlled domain-port case: its thin shape can intersect the physical adapter's larger shaft
exclusion. It does not prove that the full Minecraft bay adapter would admit that exact damaged bay.

Ordinary homeward planning now declares the actual mouth position before choosing a checked departure.
The resulting request preserves that endpoint throughout search, caching and final connector checks.
Unavailable departure clearance remains waiting and does not consume the hard failed-plan counter.
Collision envelopes, battery drain, traffic priority, the 100-attempt policy and all 208 physical
recovery steps are unchanged. After publication at `7e91d271`, all 26 selected Java 17 tests passed.
The exact formerly fatal case takes the checked detour, reaches the physical mouth at tick 26, completes
all 208 recovery strokes at 234, and docks/unloads at 248 with 96% charge, health 250 and no fault.
All 192 independently fetched blobs match, formatting is clean and the hydrated 157-source boundary
check has zero violations. [Postpublication result](ordinary-return-endpoint-7e91d271-result.json) retains
the exact scope and hashes. This demonstrated defect is not attributed to CI #976 attempt 2 without
the missing trace.

Two additional powered-bay lifecycles on published `7e91d271` prove the same offset problem at mission
admission using an obstruction **outside both the real shaft and roof-pocket regions**. The actual mouth
body and full vertical sweep are clear. An airborne `AssignTask` order is falsely refused with
`NO_WORK_POSITION`; a full-charge, stocked AUTO bay remains docked through tick 100 with
`NAVIGATION_START_BLOCKED`. The corresponding checked physical-mouth routes are clear and reversible,
including the repaired target treated as solid. [Admission baselines](bay-mouth-admission-7e91d271-result.json)
retain the observed power, faults, battery, material and source identities.

The prospective airborne return now declares the real mouth. Both docked planning boundaries validate
the mouth-to-first-waypoint connector, preserving the usual waypoint when clear and selecting a checked
alternative otherwise. Its measured connector length and existing acceleration/deceleration allowance
are priced in each reversible leg. No reserve, capacity, timeout or failed-plan policy changes. The
three regression cases have separate traces and require paid repair/material accounting where
applicable, the full mechanical travel and exact healthy docking. Their final execution follows
publication; [PR #805](https://github.com/K2-Rocket-Apps/voidcraft-prime/pull/805) records the current results.

The combined `3f9adb30` candidate compiled all 98 production sources / 277 classes and passed formatting
and source boundaries, but its focused execution was **88/92**, with four failures.
[The failed result](shared-cabin-3f9adb30-test-result.json) is preserved. One was a real regression:
a definitely blocked launch connector became pending and retained a task that a healthy bay should
receive. The existing 100-tick failover regression remains unchanged. A classified departure result now
distinguishes all checked connectors blocked from unavailable geometry or budget. Both launch callers
reuse the existing per-drone denial/cooldown or preflight abort/refund. The original Optional-only
return/bypass wrapper and seven-candidate bound are unchanged. Uncertainty on the separate preferred
diagonal connector is preserved even when every fallback is blocked.

The other three failures were new fixture/accounting errors, not production material or pressure
failures. Actual repair commits occur before the drone statistic updates on the following tick; the
per-tick conservation assertion now counts authoritative commit events and retains final counters,
restored blocks and full mechanical checks. One nominal 64-cell peer raises an empty 1,509-cell cabin
only 4,297.42 Pa, below the 5,000 Pa interlock; the pressure test preserves that valid zero estimate,
then adds a distinct second chamber to exercise 8,594.83 Pa and the positive-pump refusal. A further
initial-mouth lifecycle covers a verified preferred-only UNKNOWN connector and a genuinely exhausted
planning budget; each must wait without spending material and later complete paid repair and all
208 launch plus 208 recovery strokes. Final corrected execution follows publication.

A separately reviewed five-case pressure/admission probe finished with **three passes and two deadline
failures**. It uses the production controller, navigator, finite battery/cargo, pump and flow math with
six 64-cell chambers, their real 16-cell connector banks and a shared 1,509-cell cabin. Every case has
160 powered warmup ticks and the same 18,000-tick post-damage limit. It remains a reduced deterministic
port model, not a Minecraft run or a reconstruction of unknown CI charge values.

| Initial charge | Result | Final tick | Paid repairs | Accepted launches |
| --- | --- | ---: | ---: | ---: |
| Six at 100% | PASS | 10,983 | 12/12 | 13 |
| Observed local rounded 75/100/98/100/100/100% | PASS | 12,008 | 12/12 | 16 |
| Synthetic 75/75/75/75/100/100%, simultaneous damage | TIMEOUT | 18,160 | 12/12 | 27 |
| Synthetic 30/30/30/30/100/100%, natural admission | TIMEOUT | 18,160 | 2/12 | 30 |
| Synthetic four at 75%, damage pairs six ticks apart | PASS | 15,921 | 12/12 | 21 |

No case lost a drone, violated body separation or created gas/material. The four-at-75% timeout had
one healthy, positively pumping recovery unfinished after all work was paid. The low-charge case
repeatedly admitted roughly 55 to 61% sorties that conservatively recalled as the shared-cabin recovery
cost rose. This is evidence of nonproductive cycling within this bounded model; it neither establishes
an infinite cycle nor explains the CI loss. Its omitted topology latency, moving-carrier effects,
entities and complete carrier geometry remain material limits. The original incorrect merged-volume
model was excluded. [Frozen outcomes and assumptions](partial-charge-model-result.json) retain the
failed aggregate and exact source/evidence hashes. No battery policy was changed on this evidence alone.

CI #977's full build on `d45b66c4` passed in 27m30s: zero format or source/bytecode boundary findings,
fresh root and registry test tasks, and nine cached inward-module test tasks. Raw XML and JAR uploads
hit quota, so no aggregate test count or downloaded-JAR identity is inferred. Its dedicated mission is
complete: its strict mission passed Overworld at tick 3,060 and space at 14,360. All six named panels
were restored with real receipts, the complete queues emptied and all six drones physically docked.
The completed console judge records 13 qualifying vacuum launches with 1,265 to 1,349 positive-transfer
ticks and final pressures 4,924.112 to 4,979.338 Pa. Space maximum encoded packet was 1,961 bytes.
Its later match gate failed 2 of 39 assertions: worst staging ticks 1,353.117 and 1,710.697 ms against
the existing 1,000 ms limit. Both matches otherwise completed and reset; the process exited zero.
Hull lint was skipped. [Build accounting](ci-977-build-result.json) and
[live result](ci-977-live-result.json) preserve the exact source and console-only scope. This run
predates the endpoint and shared-pressure corrections and does not identify CI #976's missing loss row.

## Root fixes

### Packet size, issue #797

The old projector limited rows but not their encoded bytes. The test of the maximum rows used
sparse task records and missed the six populated context strings. The exact old encoder admits
a legal rich projection, writes **17,199 bytes**, then throws against its **8,192-byte** ceiling.

The shared transport-independent budget retains the source and bulkhead sections and the longest
priority-ordered task prefix that fits. It adds omitted task counts truthfully. The server's repair
queue and atmosphere simulation are unchanged. The projector applies this before caching;
packet construction also normalizes direct callers. The limit and wire schema remain unchanged.

Delivery now caps this channel's aggregate bytes per observer per publish, serves deferred ships
fairly, sends permission clears first, retries failed deliveries without acknowledging their
version, and isolates transport exceptions with rate-limited diagnostics.

The same rich ASCII reproduction now encodes **22 tasks in 8,043 bytes** and round-trips. Maximum
CJK and supplementary-character fixtures also stay below the limit. For malformed UTF-16 the
budget is conservative; ordinary valid Unicode byte counts match the actual Minecraft encoder.

### Automatic deployment

A repair assignment could remain on a drone stuck in a damaged or persistently held bay forever,
preventing another bay from taking it. A damaged bay now releases the task immediately; other
bay faults release it after 600 ticks without physical progress. The failed bay receives a
retry cooldown. A partly raised drone reverses through the actual mechanism and keeps its cargo
until it reaches the cradle; no safety interlock or physical movement is skipped.

A healthy capital chamber can take more than 600 ticks to pump down at the real two-moles-per-tick
rating. Actual gas transferred toward the pressure target therefore renews the deadline through
the bay port's progress result, even while the drone stays still. An outstanding command, available
power or a zero transfer does not count as progress. Review caught and reproduced this edge case
against the initial PR commit before its timeout could repeatedly abort healthy vacuum launches.

An independent `BastionHull.blueprint()` / `ProductionSealCatalog` / `FullFloodOracle` inspection
finds 203,415 blocks, 11 compartments and 19 connections. All six shaft chambers are sealed,
distinct 64-cell compartments connected through 16-cell inner banks to the same sealed 1,509-cell
cabin, and through 16-cell outer banks to the exterior. With the actual 101,325 Pa nominal pressure,
2,437.3847164667 Pa m³/mol gas constant, 2 mol/tick pump and 5,000 Pa interlock, each chamber needs
at least **1,265 powered pumping ticks** to permit opening in vacuum. This is a production geometry
and constant inspection, not a live flight measurement.

Automatic dispatch previously treated the first bounded transfer from stocked physical cargo as
missing material, discarded its planned route and cooled down the task. It now retains the plan
while the actual cargo transfer proceeds. A 100-tick no-progress deadline prevents stale positive
cargo observations from monopolizing a drone indefinitely. Only real inventory progress renews it.

Defaults remain AUTO/NORMAL. Hull and essential repairs are allowed under threat; finite material,
battery, grade, collision and pressure requirements remain authoritative.

### Return budget for bays sharing a cabin

The single-bay forecast omitted gas transferred by neighboring shafts into the same cabin. In the
controlled low-charge case, one mission was admitted with a 1,333-tick recovery estimate. Other chambers
then raised the cabin pressure, increasing that cost to 1,588 ticks by launch completion. The drone
immediately recalled. After docking, its fresh lower forecast permitted the same unproductive cycle.

One isolated replay of the unchanged pressure model on the published endpoint-only `7e91d271` controller
produced the exact same four fleet/event/pump/gas CSVs as the earlier production: thirty accepted launches,
two paid repairs and ten tasks pending at the unchanged deadline. This isolates the pressure issue from
the ordinary-return correction. [Parent baseline](partial-charge-parent-7e91d271-result.json) preserves
the comparison and source/class identity. It remains a reduced-model deadline failure, not a live loss.

The physical forecast now receives the complete fitted bay list, bounded by the existing eight-bay
maximum. One clean authoritative topology view groups the actual cabin and distinct chamber identities;
it counts a shared chamber only once and ignores bays on other cabins. Known retained gas in a breached
peer still contributes because it can flow through an open connector. Clean absent/shared peer space
cannot veto healthy-bay reassignment; a real same-cabin chamber with unavailable gas remains unknown.

The estimate prices separate highest and lowest possible cabin pressures from these measured reservoirs.
Positive and negative transfers are never netted together, because their order can expose either
extreme. In the recorded vacuum state this prices 1,604 ticks before the neighboring pumps start, covering
the observed later 1,588 without requiring a full charge. All gas transfer, cabin reserve, hardware and
pressure interlocks remain authoritative. The existing measured zero-conditioning exception, finite
battery, mission high-water estimate and bounded dirty-topology grace remain. Final focused tests and
the predeclared model cases run after publication under the owner's workflow; current results are
recorded on [PR #805](https://github.com/K2-Rocket-Apps/voidcraft-prime/pull/805). This section records
the diagnosis and correction, without claiming an unexecuted after-pass.

### Bay traffic and recovery

The first live CI attempt exposed an additional deadlock after deployment. Flight traffic compared
drone airframes, while the physical bay required a wider shaft and hatch-pocket volume to be clear.
A returning drone could wait inside that volume and refuse to yield to a higher-ID docking drone.
The mechanism could not descend, so both waited until a battery was exhausted. A six-capital-bay
fixture reproduces the failure with the production clearance dimensions.

The bay travel model now supplies the same clearance regions to both layers. A moving bay has
priority over free flight; a blocker must move through checked airspace to a pose outside all active
bay regions and respect those reservations while their mechanisms remain active. Every actual entity, hull,
pressure, power and airframe-separation check remains in force. No battery or material is created.

The same regression with 512 items in bounded physical cargo and long pressure holds exposed a
second failure: repeated partly charged sorties could exhaust a battery during their own recovery.
The old energy admission and recall estimates included the mechanical stroke but omitted the
pressure cycle. A read-only physical-bay forecast now supplies that missing return cost to dispatch,
departure and recall. It uses actual pressure, volume, rated flow and the interlock threshold;
routine short topology changes retain a previously validated mission estimate for a bounded time.
This energy defect was reproduced in a controlled port fixture, not observed during the first
Overworld live run. The full real-server qualification and its exact revision are recorded on the PR.

The subsequent real vacuum experiment exposed a separate admission failure: after one bay recovered,
it could immediately start another long launch cycle across an older returner's approach. The waiting
drone eventually reached its own bay but exhausted its remaining energy during refill. New dispatch
and the final transition from power-up to preflight now defer for an active homebound drone whose body
or remaining route intersects the proposed bay's full clearance regions. The check reuses the bounded
route and current fleet state; it adds no path search or durable wait reservation. Independent bays can
keep working, and an existing mechanism finishes normally. A manual order keeps its real cargo and
assignment; automatic work remains available to another bay. Paused ordinary returns and explicit bay
failures do not reserve an approach, while emergency and damaged returns retain their moving priority.
Review also reproduced and removed exemptions based on stale outbound faults or unobserved power.

The next vacuum replay completed eleven repairs but exposed a remaining pathfinding defect. Once a
returner reached its checked escape pose, it waited through each active mechanism in turn. The navigator
did not know those reserved volumes, so simply clearing the hold would choose the same blocked route.
Navigation requests now carry an immutable, bounded snapshot of active bay regions as actual obstacles,
including in resumable search, cache identity and final route validation. A returning flyer can leave its
hold only after the normal bounded navigator finds a route around all active volumes to its own physical
bay mouth. Departure from a fractional escape pose also checks those regions before choosing a grid cell.
Normal swept-body, terrain, unknown-data and per-tick movement checks remain authoritative. The regression
reproduces battery exhaustion on the published predecessor, then requires a 34%-charged returner to reach
its own recovery while both other real Bastion mechanisms are still pumping, with all three drones safely
redocked and the carried material conserved.

A further full mission exposed a dynamic yielding defect. A waypoint could be safe when selected,
then become blocked by another returning drone. The existing movement guard correctly refused the
new collision, but the retained waypoint prevented selection of another escape. Repeated homebound
timeouts preserved the stale goal, so two safely separated drones waited until one exhausted its charge.

Ordinary yielding now revalidates the entire remaining peer sweep after the world sweep is definitively
clear. A stale goal releases only its route/search state and returns to the existing bounded priority
and escape selection. Bay-owned escapes also require a current clear peer sweep before reuse; a blocked
goal is reselected through the existing full-region exit selector while retaining the constrained bay
owner. Neither path resets wait age, claims physical progress, moves a drone or relaxes a safety check.
Two real-controller regressions make an initially checked escape unsafe by resuming another drone.
Both exhaust charge on the published predecessor; the fixed cases require all three drones to complete
their physical recovery and return the exact carried material. The bay fixture also proves that the
owner remains physically held while its shaft is occupied.

### Battery status after recovery

The following full mission completed every repair and physically recovered all six drones, but the
strict healthy-fleet gate still failed. Two units retained `BATTERY_LOW` after reaching full charge;
with no remaining work, no successful dispatch was available to replace that historical fault.

Battery faults now clear at two existing lifecycle boundaries: completion of a real docked recharge,
and a due scheduler evaluation with no currently available work for an already full, unassigned
docked drone. Active crew orders, planned work and unrelated faults remain intact. The scheduler's
available-work list excludes work already assigned or in cooldown; it is not a claim that the entire
authoritative repair queue is empty. Clearing on every full-battery tick would repeatedly dirty the
scheduler when a mission is still unaffordable even at capacity. The fix preserves that real refusal
and the normal evaluation cadence. Live fleet views read the current fault directly; status cleanup
does not need to trigger another planning pass.

### Capital physics during relocation

CI #967 completed the Overworld repair mission, then exposed the previously documented ADR-0082
drag-controller backlog during the Bastion's move to space. The current production hull has 203,415
blocks inside 608,000 bounding cells, below the old 2,000,000-cell safeguard. The inventory regression
had checked the old 1,598-block scenario fixture instead of the production Bastion. All six drones
were still doing valid launch pump-down when the server's physics-frame backlog reached the watchdog.

The performance policy now retains the volume fallback and also recognizes at least 150,000 known
blocks. The actual generator inventory shows that only the production Bastion changes classification;
the smaller craft and lower scale probes retain their existing behavior. Generic streamed construction
announces its already materialized workload before writing sections. A supported versioned plain-data marker
retains capital qualification, and a supported synchronous ship-load callback disables a replacement
controller before its first physics frame is published. It does not drain in that callback; the existing
four-physics-firing gate and bounded normal drain remain unchanged.

Existing unmarked hulls use a bounded resident-block lower bound. A complete legacy Bastion can qualify
before its first frame; partial observations never become a fabricated complete count. The exact Ship API
count still refuses incomplete residency. The detailed ordering limit for an initially unclassified,
partially loaded legacy hull is recorded in
[ADR-0082 Amendment 3](../../docs/decisions/0082-capital-hulls-fly-without-valkyrien-skies-aerodynamics.md).
Late qualification cannot undo an engine step that already began. Known construction, saved qualification
and latched replacements avoid that window. No temporary aerodynamic flag restoration or new private-engine
exception was added.

Independent review also checks that construction-advisory retries reuse one materialized hull, and that
qualification, unload and shutdown release resident chunk observation references. The real-controller
regressions queue 203,415 actual events and retain the existing concurrent in-flight drain tests. These
in-process results do not replace the required new full server vacuum mission; the PR records its outcome.

The separate actual save/reload check exposed a persistence incompatibility in the initial marker.
VS 2.4.11's binary attachment strategy writes a binary node through JSON, which reloads as a text node;
its reader then casts that text to a binary node before calling the marker decoder. The saved twelve bytes
were correct, but the engine marked the attachment as failed. Later qualification could not replace that
failed key and crashed the server tick. Direct binary codec tests had not exercised this JSON boundary.

The marker now uses the public Jackson serializer strategy with explicit `schema` and `knownBlocks`
fields. Its bounded legacy decoder also accepts the valid old twelve-byte record in its saved base64
text form, keeping the stable key and schema semantics. Regression verification passes through actual
VS mapper JSON bytes and checks registration strategy, rather than relying on a direct in-memory codec
roundtrip. Production names no private engine serializer or attachment-holder implementation, and the
architecture rules remain unchanged. Actual fresh-JVM legacy-save migration and a second reload of the
new representation are recorded separately from the passing drone mission.

## Executed local evidence

- Actual Java 17, JUnit, mapped Minecraft/Fabric libraries and the existing compiled baseline were
  used with the current production-source overlays. These are focused compilation and JUnit runs,
  not a local Gradle build or an in-game claim.
- The original packet reproduction throws at 17,199 bytes; the changed production codec passes
  the same input at 8,043 bytes. Rich projection, omission, two-recipient delivery, unchanged-state
  suppression, entitlement revocation, deferred-ship fairness and failed-send retries are covered.
- The original exact drone scheduler fails four of the initial six deployment regressions.
  The changed scheduler passes the expanded seven cases, including stale cargo, alongside the
  existing drone/model suite: **112 tests passed, none skipped**.
- After review, the combined source-overlay suite passes **206 tests, none skipped**. This includes
  a healthy pressure cycle that keeps its assignment beyond 1,500 ticks, the real pump's duration
  and gas conservation, and the clear/disconnect retry cases. The initial PR scheduler fails the
  long healthy pressure-cycle regression; the corrected progress-aware scheduler passes it.
- `NullstarDroneRepairIntegrationTest` runs the production Nullstar → damage commit → repair task
  → default automatic Capital drone → navigation → physical repair → redock chain over the fake
  Ship API. Hostile evidence stays true. It asserts the real destroyed/restored capital plating,
  exact material bill, actual cargo withdrawals and no player-inventory access. It sends no drone
  console orders. Bay power and the open aperture are controlled fixture ports.
- The Bastion witness distinguishes replacement block from consumed recipe material: ablative
  plating is restored with hull plating. Its judge must reject the wrong restored block and wrong
  consumed material independently. All Python witness checks and the actual Java 17 witness
  compilation passed before the PR was opened.
- The expanded Overworld/space witness compiles on actual Java 17; **71 Python checks pass** after
  independent review. Negative cases reject false gas progress, nonconservation, wrong targets,
  premature opening, pooled short holds or aborted attempts, and unbounded destination residency.
- CI run #965 compiled the production code and passed the bytecode boundary check, then rejected a
  Minecraft buffer import in the composition-root integration test. The test now delegates only
  its byte encoding/decoding to an adapter-owned test fixture. The real-codec suite passes 25/25
  and the unchanged source boundary checker reports zero violations over the hydrated source.
  No architecture rule or test assertion was weakened; the next CI run rechecks the complete tree.

## Full build and live verification

The PR runs the repository's normal build, format, architecture, pin, server, client and protected
jar gates. The dedicated-server job now also executes:

```sh
python3 scripts/repair-drone-smoke.py
```

That launcher boots a disposable real Minecraft/Fabric/VS server, commissions a real six-drone
Bastion and damages six real panels through the production damage pipeline. After automatic repair
and redocking in the Overworld, the production ship relocation command moves the same pressurised
carrier to space. Fresh observations and a second damage cycle must complete there as well. Both
phases require automatic deployment, exact repair consumption, restored blocks and correct healthy
dock poses, followed by clean server shutdown. The complete repair queue, including collateral and
omitted tasks, must settle empty in fresh consecutive observations before a phase can complete.

Its development-only observers encode/decode the live Damage Control projections through the real
packet codec and measure actual chamber/cabin gas before and after bay work. The vacuum gate must
observe a single continuing launch pump past the old 600-tick deadline, with conserved gas at the
rated flow and pressure reaching the opening threshold before physical launch completes. Commands,
false progress flags, separate short waits or aborted attempts cannot supply that proof. Small
decisive CSV/JSON/log evidence is retained in the existing CI runtime artifact. A timeout, incomplete
recovery or missing evidence fails the run.

The PR description is the current result record. Adding or compiling this launcher is not a live
pass. A rendered console click, two real LAN clients, moving/rotating ships and the full vacuum
pressure matrix in #800/#784 remain separate checks unless actual results are explicitly reported.

### CI #966: full build passed; the first live repair attempt failed

[CI #966](https://github.com/K2-Rocket-Apps/voidcraft-prime/actions/runs/45574052367) tested the
`3a4f6de1` PR source. The full `./gradlew build --build-cache --no-daemon --console=plain --stacktrace`
completed successfully. Its retained reports contain 11,491 Java cases: 11,486 passed, no failures
or errors, and five Windows-only cases skipped on Linux. Of the passing results, 2,106 came from
the valid model/build-tools Gradle test cache. All 37 changed-area regressions ran fresh. Formatting
and both source and bytecode architecture checks reported no violations. The exact accounting and
artifact identity are retained in [ci-966-build-summary.json](ci-966-build-summary.json).

The dedicated server booted and shut down normally. The new Bastion exercise then failed in the
Overworld; the space phase was not reached. All six drones deployed. Five of six target panels
were restored with matching `hull_plating` receipts, and the system recorded nine repair commits
in total. The first adrift observation is tick 6,673 with minimum battery zero and health still
250. The flight/recovery failure is real and is not the older match-loop timing failure: those
later steps were skipped.
The observed panel histories, material receipts, first adrift row and artifact checksum are retained
in [ci-966-live-failure.json](ci-966-live-failure.json).

The initial judge reported no restored targets because it recognized only air as destruction,
while the production damage pipeline left `voidcraft:slag`. The corrected judge recognizes that
actual residue and retains the exact-coordinate, exact-recipe, consumption-before-restoration and
healthy-redocking requirements. It also distinguishes an early assertion failure from a timeout.
Additional bounded observers retain individual drone states and actual blocking entity identity.

The same failed flight run completed 329 real Damage Control encode/decode observations across
ticks 140–6,700, with up to 12 tasks and 16 bulkheads and a maximum packet size of 1,875 bytes.
This is live codec evidence for that workload; the richer 17,199-byte regression remains the
separate proof at the byte-budget boundary. The overall live smoke is still a failure until a
subsequent run completes both repair/redock cycles. Build and runtime evidence are retained in
the run's `build-reports` and `dedicated-server-smoke` artifacts; the PR records the latest result.

### CI #967: full build and Overworld mission passed; space was interrupted by a watchdog

[CI #967](https://github.com/K2-Rocket-Apps/voidcraft-prime/actions/runs/45591055285) tested
`60e19d14`. Its complete Gradle build passed in 40m41s: 11,496 Java cases passed, none failed,
and the same five Windows-only cases were skipped on Linux. The 1,837 suites include 9,201 fresh
cases and 2,300 cases from the unchanged build-tools, contract and model caches. All changed-area
drone, Nullstar and decompression suites ran fresh. Formatting and both architecture checks passed.
Artifact identity, checksum and exact accounting are in [ci-967-build-summary.json](ci-967-build-summary.json).

The real six-drone Bastion completed its Overworld mission in 2,980 simulation ticks. All six
target panels were restored, all 12 repair tasks settled, and 12 distinct material receipts consumed
exactly 12 hull plating. The complete queue was empty at ticks 3,220 and 3,240. All six bays completed
physical launch and recovery cycles; every drone returned to its own cradle. Minimum observed health
was 250 and minimum battery was 66%, with no adrift, destroyed or misplaced drone. The actual packet
codec passed 158 observations, with a maximum of 1,379 bytes. Independent rejudging of the retained
rows passed the original gates. The complete phase evidence is in
[ci-967-live-result.json](ci-967-live-result.json).

Natural relocation to space succeeded. All six drones then automatically entered PREFLIGHT with
assigned repair tasks. Before the simulation stopped, each had 360–453 measured positive exterior
pumping ticks at the real 2 mol/tick rate. Every final bay observation had a distinct, valid 64-cell
chamber and 1,509-cell cabin, conserving transferred gas to within 1.4e-11 mol. Chamber pressures
were still 66.8–74.1 kPa, correctly above the 5 kPa opening threshold. Final health was 250 and
batteries were 82–100%; no vacuum launch or repair had yet completed.

The actual server crashed at 10:54:51 UTC with `java.lang.Error: Watchdog`. The captured server
thread was waiting in VS `FQ.postTickGame`, while the physics thread was in `Eh.physTick`. The
preceding log records physics-frame backpressure while real pressure progress continued. That
single sampled stack does not establish corruption or a drone energy failure. The space cycle and
the complete dedicated-server job remain failed; neither vacuum recovery nor the required completed
launch after more than 600 pumping ticks is claimed from this run. The PR records the continuing
investigation and later results.

The launcher originally noticed the failure only at its repair deadline. It now checks actual
process liveness, crash reports and fatal server log records before consuming observations or
waiting for console responses. A server crash fails immediately and is recorded separately from
a genuine repair deadline. Regression tests preserve normal optional-compatibility warnings and
reject stale successful startup markers after process exit. Physical and material acceptance gates
are unchanged.

### Local real-server follow-up at `8a393529`

A separate scratch experiment overlaid 275 remapped classes from 97 production sources at
`8a393529` onto the SHA-verified CI #967 artifact. Independent verification matched every source
and named class to the published seal, checked all runtime mod hashes, and confirmed 7,918 parent
entries were unchanged. This is real Minecraft/Fabric/VS execution, not packaged CI qualification.
The frozen result and provenance are in
[local-overlay-8a393529-result.json](local-overlay-8a393529-result.json).

The full Overworld mission passed: all six drones deployed, all 12 tasks settled, all six target
panels were restored with actual material commits, and every drone physically redocked healthy.
The real Damage Control codec completed 161 encode/decode observations. Natural relocation and
all six initial vacuum launches then succeeded without physics-frame backpressure or a watchdog.

The unchanged vacuum gate exposed another scheduling failure. Drone 17 finished its repair at
tick 5,524 and waited behind bay 2's recovery. That mechanism finished at 7,148, but drone 18
re-entered PREFLIGHT at 7,187 and held the shared corridor through another long pressure cycle.
Drone 17 finally entered its own recovery at 8,916 with insufficient charge to finish. The first
per-tick catastrophic fleet row was 10,020: one drone adrift at zero battery, with health still 250.
Six space repair commits completed, six tasks remained and four of six named targets were restored.
The witness correctly failed, the server remained responsive and shutdown returned zero. This
failure is distinct from the earlier physics watchdog and motivated the recovery-priority fix.

### Repeated local replay at `f55857b5`

The next experiment used the same parent runtime, observers, commands, judges and deadlines. Independent
comparison found that its only changed production payloads were `RepairDroneSystem` and its nested classes.
The Overworld mission passed again at tick 3,100, with all twelve tasks complete and all six drones healthy
at their physical docks. Natural vacuum execution showed the new conflict-local launch deferral working.

The complete vacuum mission nevertheless failed. Drone 19 returned from its second repair at tick 8,820
with 62% charge, then waited through bay 4's recovery (8,619–10,179) and bay 1's recovery (10,333–11,851).
Its own recovery began at 11,979; the first actual adrift row was 12,590, after only 497 positive refill
steps. Eleven paid repair commits completed, five of six named targets were restored, and one full-owner
queue task remained. Health was still 250. There was no physics backlog or watchdog and shutdown returned
zero. The unchanged complete-queue and healthy-return gates correctly rejected the phase. The frozen
independent result is in [local-overlay-f55857b5-result.json](local-overlay-f55857b5-result.json).

This failure exposed the cumulative hold described above. The navigation follow-up requires an actual
safe detour while the other mechanisms remain active, followed by the same full real-server mission.
The PR records that later result separately from these failed experimental revisions.

### Repeated local replay at `461c55b0`

The next experiment retained the same parent runtime, observers, mission commands and acceptance gates.
Independent source and payload checks found only `DroneNavigator`, `RepairDroneSystem` and their nested
production classes changed from the preceding experiment. Its frozen result and provenance are in
[local-overlay-461c55b0-result.json](local-overlay-461c55b0-result.json).

The Overworld mission failed before relocation. All six named panels were restored, but only eleven
paid repair commits completed and one task remained in the complete owner queue. Drones 21 and 22
remained at mutually blocking positions from tick 1,900 onward. The first actual adrift row was tick
6,925, identifying drone 21 at zero charge and health 250. Drone 22 still reported a return state with
a rounded zero-percent display at the final sample; a second loss was not observed. This is the stale
yielding-waypoint defect described above, separate from the earlier active-bay and physics failures.

The real packet codec completed 343 observations with a maximum of 1,875 bytes. There was no watchdog,
physics backlog or crash report; the responsive server shut down with exit code zero. The unchanged
healthy-return and complete-queue gates correctly rejected the mission despite all six named panels
being restored. The space phase did not run and is not qualified by this revision.

### Repeated local replay at `29717de3`

The next sealed experiment changed only `RepairDroneSystem` and its nested runtime classes from the
previous replay. The same observer, dependencies, missions and strict acceptance rules remained in use.
The independently frozen result is in
[local-overlay-29717de3-result.json](local-overlay-29717de3-result.json).

The Overworld mission passed at tick 3,040. In natural space, all twelve material-paid tasks completed,
all six target panels were restored, and the complete owner queue was empty from tick 14,140. All six
drones reached their exact physical docks by tick 15,771; every displayed battery reached 100% by
16,314, with health 250 throughout. The fifteen completed vacuum launches each satisfy the unchanged
single-attempt pressure witness, with 1,192–1,279 actual positive gas-transfer ticks.

The run nevertheless failed at its original 900-second phase deadline. Drones 17 and 18 still carried
`BATTERY_LOW` despite full recharge and no remaining work. Those two stale faults were the sole remaining
healthy-fleet rejection, and the fault check was not removed. Raw observations extend through tick 21,300
without an adrift or destroyed drone. There was no watchdog or physics backlog, and shutdown returned
zero. Successful physical work and pressure observations are retained separately from this failed overall
mission result. The production fault-lifecycle follow-up above is required to clear the final gate.

### Passing local real-server replay at `bef34126`

The following unchanged full mission passed on the published battery-fault revision. Independent
verification matched all 97 overlaid production sources and 275 compiled/remapped classes to that
revision and retained all 7,918 other parent artifact entries. The observer payload, runtime dependencies,
commands, judges and deadlines remained unchanged. Its compact result, source seal and raw-evidence
checksums are in [local-overlay-bef34126-result.json](local-overlay-bef34126-result.json).

The Overworld phase passed at tick 3,120 after 2,820 simulation ticks. Natural relocation then carried
the same partly charged fleet to space; that phase passed at tick 19,500 after 16,160 simulation ticks,
within the original 900-second deadline. Each phase completed twelve distinct material-paid tasks,
restored all six named panels and settled the complete owner repair queue. All six drones returned
to their own exact physical dock poses with zero faults. The required fresh queue observations and
twenty healthy docked observations passed, and subsequent retained rows remained safe. Minimum health
was 250 throughout; the lowest observed battery was 69% in the Overworld and 27% in space. No drone
became adrift or was destroyed.

The space phase includes twenty-one physical launches and recoveries as AUTO safely recalls and
reassigns energy-limited sorties. Every completed launch passes the strict continuing-pressure witness:
1,192–1,366 actual positive-transfer ticks in one attempt, conserved gas at the rated flow, the real
5,000 Pa opening interlock, subsequent mechanism movement and physical departure. No pressure, collision,
battery, material, timeout or healthy-fleet gate was relaxed.

The actual Damage Control codec passed 150 Overworld observations (maximum 1,379 bytes) and 817 space
observations (maximum 1,961 bytes). The richer 17,199-byte crash reproduction remains the independent
boundary regression; these live counts describe the actual mission workload. The server shut down with
exit code zero, no crash report, fatal log or VS physics-frame backlog. This is a passing real runtime
experiment using a sealed class overlay, not a replacement for the packaged CI qualification recorded
on the PR.

### Separate marker restart failure at `bef34126`

Normal developer-fixture teardown deletes the successful mission's temporary ship before final save.
Its empty saved ship list therefore cannot prove persistence. A separate intact Bastion was saved with
`save-off` and an acknowledged `save-all flush`, and all 103 saved files were copied and hash-checked
before normal cleanup. An independent NBT decoder found one saved engine ship and the actual marker
`000000010000000000031a67`: schema 1, known workload 203,367. The runtime files and Java command matched
the successful mission.

The pristine snapshot's fresh-JVM reload crashed before completing the check. The binary attachment
strategy rejected its JSON text representation; a fallback resident-section count protected the ship
with workload 150,383, then attempting to persist qualification hit the failed attachment key and threw.
The required exact restored count caught this: the bounded fallback stops after reaching 150,000 and
can report at most 154,095, so a generic protection log is insufficient evidence of marker restoration.

The crash report and unchanged snapshot are retained separately in
[capital-marker-restart-bef34126-result.json](capital-marker-restart-bef34126-result.json). The old scratch
wrapper did not capture the failed JVM's exit code after its crash check interrupted cleanup; that exit
is deliberately unclaimed. The process is no longer running. This failure does not alter the successful
repair/return results; the serializer follow-up must pass both legacy migration and a new-format reload.

### Passing legacy migration and new-save reload at `1209d254`

Both separate fresh-JVM persistence checks passed on the published JSON serializer correction. The first
loaded the untouched legacy base64 snapshot, restored the exact saved workload of 203,367 at the supported
early-load protection boundary, and wrote `{"schema":1,"knownBlocks":203367}` through a real acknowledged
save. The second booted that newly saved world and restored the same record again. Independent full NBT
decoding verifies both representations; all 103 pristine input files remain unchanged, and all 107 files
from the first run match the second run's input.

Each run observed six healthy, fully charged `DOCKED_IDLE` drones, performed no construction or damage,
and shut down normally with actual exit code zero. No forced cleanup, attachment error, server-thread
error, watchdog, physics backlog or crash report occurred. The startup log confirms the production
profile, and the parsed VS/Forge settings match the passing gameplay experiment. Only `VsCapitalHull.class`
changed from that experiment and the obsolete nested binary serializer was removed; 8,191 other archive
entries, the other mod payloads and the Java command were unchanged.

The exact restored count exceeds the legacy fallback maximum, so these runs prove marker restoration,
not merely a new resident-block classification. The compact independent result and full evidence hashes
are in [capital-marker-restart-1209d254-result.json](capital-marker-restart-1209d254-result.json).

The published correction also passed 303 Java 17 regression cases with no failures or skips, all 102
unchanged Python checks and a fresh observer compilation. The later three line wraps in its test file
change formatting only; no additional test execution is claimed for those wraps. The full drone mission
and these two persistence checks retain their distinct exact source revisions. The PR records the latest
packaged CI result and any artifact-retention limitation separately.

### CI #971: actual full-build resource integration passed

[CI #971](https://github.com/K2-Rocket-Apps/voidcraft-prime/actions/runs/45618712428) built the earlier
`461c55b0` source successfully in 52m37s. Its retained 1,838 suites contain 11,517 passing Java cases,
five Windows-only skips and no failures or errors. Of 11,522 total cases, 11,276 ran fresh; only the
246 unchanged build-tools cases came from cache. Formatting and source/bytecode boundaries report
zero violations. The real root `processTestResources` task executed, and all five occupied-block-count
tests passed fresh, qualifying the additive fixture-resource root in the complete Gradle build.
This earlier-head result does not qualify the later yielding or battery-fault changes; the PR records
the current revision's complete CI outcome separately.

### CI #975: test registration helper boundary correction

[CI #975](https://github.com/K2-Rocket-Apps/voidcraft-prime/actions/runs/45636253569) compiled the
`a8eaf424` production, client and test sources and passed the bytecode boundary check, but the source
checker rejected one public VS return signature in the anonymous `AttachmentRegistration` test helper.
No unit tests ran, and all downstream runtime jobs were skipped.

The helper now uses the same public-API proxy pattern as its builder and API doubles, preserving the
stable-key, attachment-class and Jackson-strategy assertions without declaring a public VS signature.
Production sources, serialization behavior, architecture rules and runtime evidence are unchanged.
The affected seven-test suite and exact source gate are checked again; their results and the subsequent
complete packaged CI run are recorded on the PR.

## Reproduction commands in a complete checkout

```sh
./gradlew build --build-cache --no-daemon --console=plain --stacktrace
python3 -m unittest discover -s verification/repair-drone-live/bastion -p 'test_*.py' -v
python3 scripts/repair-drone-smoke.py
```

Independent agents investigated the packet and deployment paths. Cross-review checked assignment
release, physical reversal, material ownership, bounded waits, delivery/clear ordering and the
live witness. Review found and fixed the stale-cargo wait and the witness's incorrect recipe
expectation. No cross-model or real-client verification is claimed from that review.
