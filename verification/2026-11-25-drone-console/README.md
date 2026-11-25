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

### Bay traffic and recovery

The first live CI attempt exposed an additional deadlock after deployment. Flight traffic compared
drone airframes, while the physical bay required a wider shaft and hatch-pocket volume to be clear.
A returning drone could wait inside that volume and refuse to yield to a higher-ID docking drone.
The mechanism could not descend, so both waited until a battery was exhausted. A six-capital-bay
fixture reproduces the failure with the production clearance dimensions.

The bay travel model now supplies the same clearance regions to both layers. A moving bay has
priority over free flight; a blocker must move through checked airspace to a pose outside all active
bay regions and keep that reservation until the mechanism clears. Every actual entity, hull,
pressure, power and airframe-separation check remains in force. No battery or material is created.

The same regression with 512 items in bounded physical cargo and long pressure holds exposed a
second failure: repeated partly charged sorties could exhaust a battery during their own recovery.
The old energy admission and recall estimates included the mechanical stroke but omitted the
pressure cycle. A read-only physical-bay forecast now supplies that missing return cost to dispatch,
departure and recall. It uses actual pressure, volume, rated flow and the interlock threshold;
routine short topology changes retain a previously validated mission estimate for a bounded time.
This energy defect was reproduced in a controlled port fixture, not observed during the first
Overworld live run. The real vacuum cycle remains a required subsequent verification.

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
