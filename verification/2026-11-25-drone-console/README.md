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
bay faults release it after 600 ticks without mechanical progress. The failed bay receives a
retry cooldown. A partly raised drone reverses through the actual mechanism and keeps its cargo
until it reaches the cradle; no safety interlock or physical movement is skipped.

Automatic dispatch previously treated the first bounded transfer from stocked physical cargo as
missing material, discarded its planned route and cooled down the task. It now retains the plan
while the actual cargo transfer proceeds. A 100-tick no-progress deadline prevents stale positive
cargo observations from monopolizing a drone indefinitely. Only real inventory progress renews it.

Defaults remain AUTO/NORMAL. Hull and essential repairs are allowed under threat; finite material,
battery, grade, collision and pressure requirements remain authoritative.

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
- `NullstarDroneRepairIntegrationTest` runs the production Nullstar → damage commit → repair task
  → default automatic Capital drone → navigation → physical repair → redock chain over the fake
  Ship API. Hostile evidence stays true. It asserts the real destroyed/restored capital plating,
  exact material bill, actual cargo withdrawals and no player-inventory access. It sends no drone
  console orders. Bay power and the open aperture are controlled fixture ports.
- The Bastion witness distinguishes replacement block from consumed recipe material: ablative
  plating is restored with hull plating. Its judge must reject the wrong restored block and wrong
  consumed material independently. All Python witness checks and the actual Java 17 witness
  compilation passed before the PR was opened.

## Full build and live verification

The PR runs the repository's normal build, format, architecture, pin, server, client and protected
jar gates. The dedicated-server job now also executes:

```sh
python3 scripts/repair-drone-smoke.py
```

That launcher boots a disposable real Minecraft/Fabric/VS server, commissions a real six-drone
Bastion, damages six real panels through the production damage pipeline, and requires automatic
deployment, exact repair consumption, restored blocks, correct healthy dock poses and clean server
shutdown. Its development-only observer also encodes/decodes the live Damage Control projections
through the actual packet codec. Small decisive CSV/JSON/log evidence is retained in the existing
CI runtime artifact. A timeout, incomplete recovery or missing evidence fails the run.

The PR description is the current result record. Adding or compiling this launcher is not a live
pass. A rendered console click, two real LAN clients, moving/rotating ships and the full vacuum
pressure matrix in #800/#784 remain separate checks unless actual results are explicitly reported.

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
