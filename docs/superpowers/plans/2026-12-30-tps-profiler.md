# In-game TPS profiler implementation plan

Requested by the owner on 2026-12-30. One feature branch `codex/tps-profiler` from
`origin/develop` at `0e26635ac`, one pull request to `develop`. This first commit contains
the plan only. Link the matching owner issue and check its dependencies before implementation.
No dependency on the Tactical branch, SuperTPS, a client plugin, a web service or a new mod.

## What the player should be able to do

Open the HUD while flying, move it out of the way of other instruments, see a TPS dip, and find
out which work consumed the tick. An operator should be able to answer “How much time did our
ships take?”, “Was that the damage engine?”, “Which ship was expensive?” and “Which systems on
that ship were running?” from the same sample. A player debugging a server should be able to
see its timing without discovering hidden ships.

Proposed controls and visibility are defaults for this implementation. The owner requested
admin and user debugging, graphs, placement and a complete breakdown, without specifying keys,
time windows or a permission policy.

| View | Interaction | Data |
| --- | --- | --- |
| Compact | Assign **Toggle performance HUD** in Controls or use `/vctps on`, `off`, `status` | Observed TPS over 1, 5 and 60 seconds, current MSPT, p95, sample age |
| Graph | Expand the HUD | Aligned TPS and MSPT histories with 20 TPS and 50 ms guides, p50/p95/p99, peak, count over budget |
| Systems | Operator opens **Details** or `/vcadmin tps systems` | Average, peak, share of the server tick and calls per tick for each named system, with phase and global work visible |
| Ships | Operator opens **Ships** or `/vcadmin tps ships` | Active count, combined measured ship time, shared work, highest-cost ships, paging and stable ship key |
| Inspect | Select a ship or run `/vcadmin tps ship <key>` | Per-system cost for that ship. Selecting a system instead ranks ships within it. Both support a live graph and freeze for inspection. |
| Edit | **Edit performance HUD** or `/vctps edit` | Drag, snap to screen edges, nudge with arrows, resize, choose anchor, scale, opacity, visible rows, graph span and compact mode. Preview, Apply, Cancel and Reset. |

Start hidden. Register remappable keys unbound to avoid taking a flight or console key. Use
normal HUD rendering during play, hide with F1, and restrict mouse capture to the editor or detail
screen. Store only display preferences under the client config directory, using a versioned file,
normalized anchor offsets, range checks, safe replacement and corrupt-file fallback. Clamp the
whole panel after GUI scale, window, fullscreen or language changes. Preserve keyboard navigation,
text labels, tooltips, screen-reader feedback and a reduced-motion display. A disconnected, denied,
paused, stale or warming-up feed must say which state it is in. No invented zeroes or flat 20 TPS.

## Measurement contract

- Reuse the existing `ServerTickMeter.start()` in `VoidcraftBootstrap.startTick` and its single
  `read()` in the `endTick` finally block. `ServerTickCost` already carries wall nanoseconds,
  optional server-thread CPU nanoseconds and JVM collection milliseconds. Preserve existing
  match, space, planet, collision and bug-recorder behavior. Describe the boundary precisely,
  from Fabric START through Voidcraft's END work. Other mods' callbacks after that point and
  server pacing sleep are outside this MSPT measurement.
- Derive TPS from completed server ticks over actual monotonic elapsed time. Keep a predecessor
  timestamp for the first interval, use the elapsed span of the measured intervals and count
  catch-up bursts accurately. Include long stalls. Flag pauses, reset across server lifetimes and
  report insufficient data until there is at least one interval. Use server tick cadence even
  when the development simulation clock skips a solve. Display slow simulation separately.
- MSPT is elapsed server work per tick. A system takes milliseconds and a share of the nominal
  50 ms budget. For example, 5 ms per tick is 10% of that budget. There is one server TPS value.
  Do not add independent “TPS losses”. CPU and GC annotate a slow tick and may overlap its wall
  time. Never add them as further costs. Keep asynchronous work and VS physics separate. Measure
  submission, waiting and results on the server thread, label off-thread time unavailable unless
  a measured, bounded source exists.
- Keep a fixed ring of 1,200 completed ticks and 300 one-second summary bins. Store elapsed time,
  sample count, sums, maxima, over-budget counts and bounded distributions. Display 10/60/300 s
  histories. Use measured time for the horizontal axis, preserve empty bins as gaps and mark a
  stall when its sample arrives. Show exact percentile ranks where raw samples remain and label
  histogram estimates for older intervals. Never average percentiles. A frozen point identifies
  its own interval and peak tick. Do not match a past spike to today's ship list.
- Compute component percentages from the same interval and denominator, including zero-cost
  ticks for inactive systems. Show active-only cost separately. Allow negative reconciliation
  only as an explicit invalid sample diagnostic. Retain the previous good sample with its age.

## Instrumentation and attribution

1. **Inventory first.** Trace both `VoidcraftBootstrap.startTick` and `runEndTick`, associated
   callbacks and nested driver loops at the implementation head. Record each timed call site,
   system, phase, ship ownership and test in a coverage table. Include the work ahead of both
   slow-clock gates. Check the table against the actual entrypoints in CI, including optional
   features and every early return. Additions to a tick driver should require an explicit
   classification or documented exclusion.
2. **One time ledger.** Add stable system identifiers and a lightweight timing port at the
   model/contract boundary. The server-thread implementation belongs in `voidcraft-diagnostics`.
   Inject it from bootstrap. Application and domain code depend only on the allowed port. Use
   a no-op path when details are disabled. Read the monotonic clock outside deterministic game
   decisions. Close scopes in finally blocks, use a preallocated stack, and charge exclusive
   time once. Inclusive phase totals are drill-down headers. Charge the profiler's own work
   separately where it falls inside the sample.
3. **Follow the actual execution order.** Observe the existing P0–P10 work without moving any
   operation or splitting a transaction. The following is the minimum coverage to verify against
   the source inventory.

| Work | Timings to expose separately |
| --- | --- |
| P0–P3 and pre-solve | Lifecycle, physics ingest, structure events, stations and command queues, scenario/match, vessels and hangars, crew, automation, AI, repair, collision discovery, demand declaration |
| P4–P5 | Topology publication and rebuilding, power allocation, heat and coolant, atmosphere topology |
| P6 | Flight and propulsion, shields, hull fields, environment, atmosphere, decompression, doors and airlocks, life support, hazards, gravity, tractor, transport, warp, navigation, space, planets, sensors, IFF, locks, EWAR, decoys, weapons, launchers, magazines and point defense |
| P7–P8 | Beam and projectile resolution, personal weapons, damage planning and commit, contact and kinetic damage, physical mutations, hazard and repair commits, drone work, thermal and shield commits, transporter operations |
| P9–P10 and tail | Replication by channel family, readouts and effects, journals, persistence enqueue/drain, physics publication, diagnostics and other registered callbacks |

4. **Real ship ownership.** Carry the current `ShipHandle` through existing per-ship iterations.
   Use key and incarnation to avoid joining a retired vessel to a replacement. Instrument
   `FlightTickDriver` bind/solve/commit/publish and `DamageTickDriver` begin/refresh/resolve/commit,
   including the existing ship or target batch inside those drivers where present. Charge
   firing work to the shooter and applying damage to its recipient when those scopes are separate.
   Keep indivisible multi-ship or global work under **Shared**, including a coupled collision.
   Never multiply one elapsed duration by ship count or infer costs from block counts. In a view
   of one tick, the sum of measured ship rows plus shared, overflow and unattributed time must
   reconcile to the measured interval. Display uninstrumented Voidcraft time separately from
   work outside its callbacks. Label residuals honestly. They can include other mods and waits.
5. **Limits.** Use bounded counters keyed by stable integer IDs. Start with 256 tracked ships,
   top 12 per page and one selected ship per inspector. Reserve an **Other ships** bucket and
   report overflow. Cap detail history by bytes, retain a bounded interval of ship summaries and
   age out retired entries. No new ship or block walk per tick, per-block stopwatch, allocation
   per timing scope, per-tick logging, file I/O or network broadcast. Aggregate once per interval.
   Keep existing specialized timers such as `TransporterTickTimer` for cross-checks only.

## Permission and transport

- A normal player may request aggregate TPS and MSPT when enabled by server policy. Operators
  use the existing `ServerAdminCommands` gate, including `voidcraft.admin.operator`, explicit
  provider denials and configured vanilla level 3 or 4. A specific debug grant may authorize a
  non-op tester for detail without granting server control. Default detailed access is operators
  only. Do not require `-Dvoidcraft.devCommands` for normal operator use.
- Provide a read-only application query and bounded immutable contract snapshots. Register the
  Fabric request and response channels in the existing server and client entrypoints. Authorize
  subscribe, query, page, inspect and each send on the server. No ship identifiers, ship counts,
  crew, location, subsystem workload, hidden ship existence or drill-down history on the public
  channel. Apply identical access policy to commands and packets, including tab completion. Keep
  operator diagnostics out of crew-facing Lumen tools.
- Sample locally on the server. Send one compact summary per second only to subscribers, with
  generation, sequence and actual elapsed interval. Use one selected detail page per update,
  bounded integer units, a versioned codec, size and enum checks, and a bounded request rate.
  Target at most 256 bytes for a public update and 1,024 bytes for a detailed update. Measure
  encoded lengths with the existing observer traffic, schedule below ADR-0003 limits and drop
  superseded samples under pressure. Never backlog history. Handle incompatible peers gracefully.
- Recheck grants on every publication. Stop on revocation, disconnect, stop, world change or
  expired subscription, clear cached sensitive data including frozen views and start fresh on
  reconnect. Start detailed timing only while there is authorized demand. A bounded lease covers
  silent clients. Expose effective policy and sample age in operator status.

## Implementation and acceptance sequence

- [ ] Write failing clock, accounting and bounded-history tests. Cover 20 TPS pacing, 10 TPS
      overload, a multi-second stall, pause, catch-up, partial start, missing CPU support, timer
      wrap, nested work, throws, ring rollover, slow simulation and resets. Prove no double charge
      for overlapping damage scopes or a shared collision.
- [ ] Wire the inventory and compare profiler-off and profiler-on gameplay results. In a two-ship
      fixture prove asymmetric propulsion and damage work, per-ship and combined reconciliation,
      destruction, reactivation, overflow, idle cost and no additional game-state mutation.
- [ ] Test policy, commands and the wire codec including malicious requests, rate limits, denial,
      packet truncation, old sequences and revoked subscriptions. Exercise a dedicated server
      without developer commands and a separate integrated server.
- [ ] Implement the HUD, detail view and editor with translated strings. Test layout at small and
      large GUI scales, window resize, dragging beyond edges, keyboard edits, cancel/reset, restart,
      malformed preferences and denied file replacement on Windows and Linux.
- [ ] Run the real client and dedicated server with an operator and a regular player. Capture the
      same ship launch, powered flight, damage burst, recovery, slow tick and live permission
      change from both perspectives. Verify timestamps, movement and persistence with screenshots
      and a short recording, and check packet logs for forbidden fields.
- [ ] Compare identical idle, one-ship, fleet and damage scenarios with profiling off, summary only
      and details enabled. Record hardware, JVM, fixture, warmup, repetitions, p50/p95/p99/max,
      server CPU, allocations, memory cap, GC and network cost. Compare to existing tick samples
      and an independent JVM profile. Proposed overhead gate is at most 0.10 ms added p95 for
      summary and 0.50 ms for detail on the same fixture, with no ADR-0003 regression. Report
      noise and rerun ambiguous measurements before making performance claims.
- [ ] Run focused tests, `./gradlew checkFormat checkArchitectureSources checkArchitectureBytecode
      verifySelectedPins`, `./gradlew build`, `scripts/dedicated-server-smoke.sh` and
      `scripts/client-smoke.sh` in their supported environments. Serialize live rigs sharing
      Gradle outputs. Publish exact commands, results and platform gaps.
- [ ] Document usage, access grants, metric definitions, coverage, costs and limitations in
      `docs/server-operations.md` and a profiler reference. Add the developer pointer to
      `AGENTS.md`, update public counts where affected and record new boundaries or policies.
- [ ] Open one feature PR to `develop` before the final local run. Request independent subagent
      review of attribution, access, UI and tests. Fix findings, rerun affected checks, and watch
      CI on the final head. Merge only after green checks and required reviews. If branch rules
      prevent merging, give the owner the PR link, exact status and remaining action.

## Repository references

[Architecture and tick phases](../../ARCHITECTURE_PLAN.md),
[technology pins](../../TECHNOLOGY.md), [performance targets](../../PERFORMANCE_TARGETS.md),
[ADR-0002](../../decisions/0002-boundaries-authority-tick-thread-model.md),
[ADR-0003](../../decisions/0003-scale-tiers-budgets-fixtures-replication-profiling.md) and
[server operations](../../server-operations.md). Client integration follows the existing
`HudRenderCallback` and `BugRecorderClient` key-registration patterns. Dedicated server code
must never link client classes.
