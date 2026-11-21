# ADR-0133: ADR-0120 Amendment 1, a Solo Skirmish mode, solo craft and Captain claims in matches

- **Status:** **Proposed**, 2026-10-14. Nothing in it is accepted, and no match code changes because of it. The
  owner asked for the amendment to be drafted now (command-experience master plan, Revision 2, §10A and decision
  D13). It becomes Accepted only when the owner accepts it **and** the measurements under "Gates" support it.
- **Decision date:** 2026-10-14 (drafted)
- **Owning issue:** a new "ADR-0120 Amendment 1: Solo Skirmish mode, solo craft and Captain claims" issue (plan
  Phase 11).
- **Amends, if accepted:** [ADR-0120](0120-fleet-battle-alpha-match-model.md) D1 (one mode becomes two), and its D10
  is restated, not changed.
- **Builds on:** [ADR-0130](0130-conn-role-and-seat-command-channel.md) (the Conn role and the seat channel),
  [ADR-0132](0132-captain-console-claims.md) (the Captain's console claims), [docs/halcyon.md](../halcyon.md) (the
  Halcyon-class runabout), [ADR-0122](0122-production-match-runtime.md) (the match runtime) and
  [ADR-0124](0124-fixed-match-arena-reset-and-crash-sweep.md) (the fixed arena).

## Context

The command-experience work adds two things the approved alpha (ADR-0120) does not contemplate:

- **A solo craft.** The Halcyon has one seat, a Conn seat whose role holds every command domain. One player flies and
  fights the whole ship through the ordinary station pipeline.
- **The Captain's console claims.** A Captain in the command chair can take one console's controls for the chair's own
  session.

ADR-0120 composes matches of crewed hulls only (D2, D3) and forbids server seats on match ships (D10). ADR-0132
already refuses claims on match ships until this amendment is accepted, and no match hull carries a Conn seat. This
record proposes how both could enter matches, and states the evidence it needs first.

### What is measured, and what is not

- ADR-0120 itself records that no measurement exists for four small hulls set up at once, or for any match with two or
  more human players.
- #412 records six fighting Endeavours on the R710 falling 2 s behind about every 40 s, a hitch the p95 hides.
- #473 is open on staging ticks over 1,000 ms (the Valkyrien Skies assembler).

Eight hulls (four crewed and four solo) is therefore **unmeasured** and already past a load that hitches. This record
does not propose it without data.

## Decision (proposed)

### A1. Solo craft

A hull with exactly one seat, and that seat a Conn, is a **solo craft**. ADR-0120 D2's "every role offered to players"
holds for it, because the Conn carries every domain. The Halcyon is proposed as the first solo craft. A solo craft plays
in the Solo Skirmish mode (A2). It joins the Fleet Battle roster only if the mixed option later passes its own gates.

### A2. Composition, compared rather than assumed

| | **(b) Solo Skirmish, a separate mode** | **(a) A mixed Fleet Battle roster** |
|---|---|---|
| What | Solo craft only: 1v1, then 2v2. 3v3 and 4v4 only if measured. The same `MatchRuntime` lifecycle, a new match definition | Each side's 1 or 2 crewed hulls **plus** 1 or 2 mirrored solo craft |
| Hulls | 2 to 4 small hulls (a Halcyon is 643 blocks), inside the four-hull envelope ADR-0120 already plans | 4 to 8 hulls, up to twice the planned envelope, with the larger hulls among them |
| Server load risk | Lowest: fewer, smaller bodies; at most one NPC per craft | Highest: #412-type hitches likely; D6's 90 s setup unproven for eight |
| Balance | Mirror matches only: one #323-style batch, Halcyon against Halcyon | A new cross-class matrix. #323's targets reopen and the approved roster's balance is disturbed |
| Effect on the approved alpha | **None to Fleet Battle**: a second mode beside it (D1 becomes "two modes") | Changes D2 and D3, and D4's dynamics (a fast solo craft running out the repair window) |
| Depends on | The Halcyon, the seat channel, #315's arena, #322's queue (mode choice), #326 measured at 2 and 4 hulls | All of (b), plus #323 rebalanced, #326 at 6 and 8 hulls, and #412 resolved |

**Recommendation: (b) first.** (a) is evaluated later, and only if it is proposed again with the measurements A6
names.

### A3. Backfill

An unmanned solo craft is flown by one NPC at its Conn (#336, #317). That needs #317's logic to work every domain from
one seat. Until it exists, solo craft are human-only, and a side's unmanned solo slot is dropped (sides stay
mirrored).

### A4. ADR-0120 D10 holds

No server seats on match ships. ENGAGE ALL and kept courses are refused at a Conn everywhere, by name (ADR-0130 D1).

### A5. Captain claims in matches

Allowed only against consoles an NPC holds (the NPC vacates, #336). Claiming a human crewmate's console needs that
crewmate's handback, never a silent takeover. Until this amendment is accepted, `ConsoleClaimHandler` refuses every
claim on a ship a match owns.

### A6. Gates

**Solo Skirmish (b):**

- a Halcyon mirror balance batch: #323's method, at least 20 seeded runs per matchup;
- a #326-style measurement at 2 and 4 hulls, meeting every number below.

**Mixed roster (a)**, only after (b) ships and only if proposed again: the cross-class balance matrix, and the 6- and
8-hull measurements meeting every number below. If they do not, (a) is rejected **by data**, not deferred
indefinitely.

The numbers, on the R710 and in a real-client run:

| Measure | Gate |
|---|---|
| Staging tick, max | under 1,000 ms |
| Setup | at most 90 s (ADR-0120 D6) |
| Server tick, p95 | at most 50 ms |
| Ticks over 1,000 ms in a 15-minute match | none (the #412 hitch class) |
| Per-observer bandwidth | within ADR-0003 |
| Client frame p95 | within the plan's §10 |

ADR-0120 D4's win and loss are unchanged: a solo craft counts as a ship.

## Measurement plan (plan Phase 11a, no gameplay code)

It extends `scripts/match-loop-smoke.sh` and the R710 harness (`scripts/space-content-r710-run.sh`'s method):

- hull counts 2, 4, 6 and 8, in Halcyon, Endeavour and Strake mixes (6 and 8 only while (a) is on the table);
- for each: setup time; tick p50, p95 and max; the ticks over 1 s and their G1 log correlation; heap; and per-observer
  KiB/s;
- every number committed under `verification/alpha-roster/solo/`.

Until those numbers exist, this record stays Proposed.

### The harness, and the first numbers (2026-10-14, not the reference server)

**The harness.** `scripts/solo-skirmish-measure.sh <2-6>` is the server half of this plan for the Halcyon. It runs on a
headless dedicated server, with no client:

- **Setup:** sequential developer spawns, each one timed.
- **Tick windows:** build (staging), idle, fire, fly and despawn. Each gives p50, p95, p99, max and the ticks over a
  second.
- **GC:** G1 pauses, placed in the window they fell in (`voidcraft.runGcLog`).
- **Heap:** the peak.

It prints the gates above as MET or NOT MET and leaves the decision to this record.

**What it does not do yet:**
- the Endeavour and Strake mixes;
- the 8-hull run (the developer spawn's cap is 6);
- a client, so no per-observer bandwidth;
- a 15-minute match;
- `voidcraft:space`.

**First numbers, on the shared 4-CPU container this program was built on (not the R710).** Every gate printed MET at
2 and at 4 Halcyons:

| Hulls | Setup | Staging max | Worst p95 of idle, fire and fly | Ticks over 1 s |
|---|---|---|---|---|
| 2 | 5.1 s | 635 ms | 21.9 ms | 0 |
| 4 | 9.2 s | 674 ms | 42.3 ms | 0 |

The steady-state tick roughly doubled from 2 to 4 hulls. The fire window at 4 hulls (42.3 ms) is within 8 ms of its
gate on this host.

These numbers decide nothing. The gates stand on the R710 and in a real-client run, and this record stays Proposed
until those runs are made. The summaries and their caveats are in
[`verification/alpha-roster/solo/`](../../verification/alpha-roster/solo/README.md).

### Numbers on the R710 (2026-11-18 and 2026-11-19)

The R710 VM was measured at `e87e2202fc3ef1ee9ca01722567d467f905d5ef1`, with eight Xeon X5690 vCPUs, 32 GiB RAM,
JDK 17 and a 12 GiB server heap. The existing server and other host VMs remained active. The long four-hull run had
one real observer, 960 seconds idle and 360 seconds fire. Its setup is sequential developer spawning on overworld
ground, not production match staging. These results leave the amendment **Proposed**; the owner makes the decision.

| Gate | Result | Measurement |
|---|---|---|
| Staging tick max < 1,000 ms | **NOT MET** | 2 hulls: 1,388.070 ms; 4 hulls: 1,157.064 ms |
| Setup ≤ 90 s | **MET** | 2 hulls: 8.2 s; 4 hulls: 13.2 s |
| Server tick p95 ≤ 50 ms | **NOT MET** | Worst idle/fire/fly: 67.625 ms at 2 hulls, 80.477 ms at 4 |
| No ticks > 1,000 ms | **NOT MET** from build onward | One at 2 hulls and two at 4, all in build; none in the 16-minute idle or six-minute fire windows |
| Per-observer bandwidth within ADR-0003 | **NOT MET** | A separate four-hull probe saw one 26,110-byte Voidcraft payload in a tick at join, over both the 16 KiB S and 24 KiB Fleet ceilings. Steady idle/fire mean was 0.009/0.375 KiB/s |
| Client frame p95 within plan §10 | **NOT MET** for measured rig render-thread elapsed time | On the local real-GPU client with mining off, a separate one-Halcyon integrated-world run measured the first-person rig world and HUD callbacks at 1.9017 ms p95 against 1.5 ms; this includes scheduler and driver waits, and does not measure asynchronous GPU completion. The CPU-only budget remains unresolved because the Windows thread timer was too coarse. The separate four-hull R710 client's 7.587 ms seated p95 is a whole-frame interval, not rig-only |

The G1 log is correlated to measurement windows, not to individual slow-tick timestamps: the long run's build
window had eight pauses totaling 1,084.1 ms, longest 235.3 ms, but that does not establish the cause of either
slow tick. The host was busy (four-hull host CPU p50/p95 83.6/91.9%); the result does not establish unloaded-host
performance. Of 3,362 fire commands in the long run, 395 were applied; later commands were mostly rejected for
unavailable components or insufficient resources. The 15-minute match gate remains a proxy rather than a production
match. The local rig callback measurement does not replace a four-hull GPU component profile or #506's other
surfaces. The raw logs, exact commands, separate network
probe, renderer, and caveats are in [`verification/alpha-roster/solo/r710/`](../../verification/alpha-roster/solo/r710/README.md).

**Owner's call, 2026-11-19:** after the results and their limits were explained, the owner said they accept Solo
Skirmish despite the failed measurements. This records the owner's decision without relabeling the failed gates.
The status above remains Proposed as Issue #499 specifies; this decision does not relabel failed measurements as
passing.

## Consequences (if accepted)

- A second match definition beside Fleet Battle, sharing `MatchRuntime`, the fixed arena and the reset.
- The Halcyon needs a `MatchHull` entry and a match variant without the target drone.
- #322's queue offers a mode choice.

## Alternatives considered

- **(a) first.** Rejected for now: it is the highest-risk option on a server that already hitches, and it reopens the
  approved roster's balance.
- **No solo craft in matches.** Possible, and the default until this is accepted. It leaves the command-experience
  work as a sandbox and scenario feature only.
