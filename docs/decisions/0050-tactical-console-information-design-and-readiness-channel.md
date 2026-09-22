# ADR-0050: Tactical console information design and the tactical readiness channel

- **Status:** **Proposed**. It adds one new per-observer projection with its own codec and channel
  (`voidcraft:tactical_readiness`), extends two existing ones (the own-shield rows on
  `voidcraft:bridge_readout`, and the alert role filter), gates the Science report's resend
  cadence, and rebuilds the Tactical screen around a pure presentation layer. There is no new
  `StationCommandKind`. It is proved by contract, projector, coordinator, presentation, panel, codec
  and bandwidth tests on every `./gradlew build`.
- **Decision date:** 2026-09-22
- **Owner:** [Issue #162](https://github.com/CrazyMan28/voidcraft-prime/issues/162)
- **Prerequisites:** [ADR-0003](0003-scale-tiers-budgets-fixtures-replication-profiling.md),
  [ADR-0018](0018-station-sessions-leases-and-the-shared-command-surface.md),
  [ADR-0031](0031-per-observer-sensor-knowledge-and-disclosure.md),
  [ADR-0040](0040-target-locks-guidance-quality-ewar-and-bounded-spoofing.md),
  [ADR-0045](0045-bridge-readout-channel-and-role-scoped-console-disclosure.md),
  [ADR-0047](0047-tactical-science-captain-damage-control-consoles.md)

## Context

When Issue #162 started, the Tactical console (Issues #163 and #135) showed this seat's locks, six
shield region lines, and a few preset buttons. Most of what an operator needs was not on it:

- the target, and how well it is known;
- whether each weapon can fire;
- what is in the magazines;
- what point defense is doing;
- whether each shield region is being fed;
- what is jamming the seat;
- and the shield alerts, which the alert filter withheld from every seat without `POWER`.

There was also no weapon-readiness projection anywhere in the codebase.

## Decision D1 — A real projection, codec and channel for armament readiness

`contract.tactical.TacticalReadinessProjection` lists this hull's weapon mounts, launchers (each
with its magazine) and point-defense mounts. The lists are bounded at 16, 8 and 16 rows; any mounts
beyond that are reported as an omitted count. `TacticalReadinessCodec` owns the byte format and is
strict: counts are bounded before allocation, ordinals are range-checked, flags must be 0 or 1,
trailing bytes are refused, and every record revalidates the values it decodes.
`replication.tactical.TacticalReadinessProjector` builds the projection.
`TacticalReadinessCoordinator` delivers it with the same rules as the bridge readout:

- change-only;
- interval-gated at `BridgeReadoutCadence.MIN_PUBLISH_INTERVAL_TICKS`;
- cleared when a seat loses entitlement;
- reset on disconnect;
- projected once per hull.

It rides `voidcraft:tactical_readiness`, published from the same entitlement frame as the bridge
readout, so the two channels cannot disagree about who is seated.

**Only a seat that holds `WEAPONS` receives it.** `WEAPONS` is the domain every fire, launch and
point-defense command requires, so what a seat may read is what it may ask for. The projection only
ever describes the seat's own hull. Mounts are named by slot, never by component key or cell.

**"Why not" is the fire path's own answer.** A mount's `blocking` code comes from the same pure
maths the command path runs (`WeaponPowerHeatMath.fire`, `LauncherPowerHeatMath.launch`), against
the same committed state, and in `LauncherSystem.requestLaunch`'s own check order. The tunings come
from new `WeaponTuning.forKind`, `LauncherTuning.forKind` and `MagazineTuning.forKind` lookups,
which the two systems now also use. The one refusal the report cannot predict depends on the
request itself: out-of-arc, and a guided round with no target. The contract refuses to carry either.

**It is display-quantised.** Heat and capacitor charge travel in 50-permille steps and cooldowns in
whole seconds, so a mount cooling by one heat unit a tick does not produce a packet a tick.

**Power comes from the committed share alone.** Mounts use the same `PowerFeed` vocabulary as the
shield regions in D2:

- `FED`: served in full.
- `UNFED`: served nothing because the allocation shed it `ISOLATED`, a cut conduit.
- `SHORT`: any other shortfall, including zero for priority or a degraded solve.
- `IDLE`: no share at all, because the mount reserved nothing in P3. A demand that starts later in
  the tick (a cooldown ending in P6, a repair in P8) is next tick's allocation to answer. An
  independent review caught an earlier draft that guessed `UNFED` from current demand, which put
  "unfed" beside a launcher that had just come off cooldown.

## Decision D2 — Own shields: the existing row, plus whether the region is fed

The own-shield projection already existed as `TacticalStationProjection` on
`voidcraft:bridge_readout`, which is a real per-observer channel rather than `ContainerData`. Each
row now also carries a `PowerFeed` and a quantised `feedPermille`, read from the tick's committed
`ShieldPowerView`:

- `IDLE`: the region asked for no power;
- `FED`: it got everything it asked for;
- `SHORT`: it got less, including zero for priority or link reasons;
- `UNFED`: it was shed as `ISOLATED` by a cut conduit.

That is the allocation fact Tactical acts on. The watt figures and shed reasons stay on
Engineering's `POWER` surface.

## Decision D3 — Shield alerts reach SHIELDS-permitted seats

Before this change, `BridgeAlertProjector` sent every non-atmosphere alert only to `POWER` seats, so
Tactical saw the ship's condition rise with no cause next to it. A `SHIELDS` alert now reaches a
seat granted `SHIELDS` or `POWER`. Tactical still receives no reactor, thermal, network, atmosphere
or hazard entries.

## Decision D4 — The console reads three projections and derives nothing new

`client.tactical.TacticalConsolePresentation` is pure and engine-agnostic. It turns the seat's own
`ScienceProjection`, `BridgeReadoutProjection` and `TacticalReadinessProjection` (plus the shared
lock tracker's readouts) into nine sections, in the order an operator decides: target, lock, target
shields, weapons, ordnance, point defense, own shields, EWAR, and alerts. It reuses the existing
derivations instead of rebuilding them:

- `ScienceHudPresentation` for contact rows, the solution, the point-defense headline and the band;
- `LockIndicatorPresentation` for the lock's state, reason and quality band;
- `DisclosureMatrix` to explain an absent field.

**Unearned knowledge is `UNKNOWN`, with its reason.** Every value is a `TacticalReading`: either
`Known` or `Unknown`. The `Unknown` reason is one of:

- `NO_REPORT`: nothing has been received;
- `NEEDS_SCAN`: the matrix discloses the field only at a deeper tier;
- `NOT_ENTITLED`: the field is gated to a domain the role lacks. This is checked first, because
  scanning deeper cannot fix it;
- `NO_DATA`: the field is disclosed at this depth but was not carried.

`SHIELD_PRESENCE` is the one exception, because it is an existence field. At a tier that discloses
it, its absence means "none detected", not unknown.

`TacticalConsolePanel` lays the sections out in fixed boxes on a 476×266 panel, which fits the
480×270 GUI that a 1080p display auto-selects:

- Alerts run across the top.
- The target, lock, target shields and EWAR are in the left column, with the designation controls
  under them.
- Weapons, ordnance, point defense and own shields are in the right column, with their commands on
  one bar underneath.

Weapons, ordnance and own shields are **tables**: one row per mount or region, with column headings
on the section's heading row. The other sections are lists.

**No line ever wraps.** A line is exactly one row, and text that does not fit its place is cut
short with an ellipsis. So a row never pushes another out of its box, and each own-shield row is
always level with its own overcharge buttons.

An independent review found why the first draft's wrapping had to go. It hid the solution, severe
jamming, the second launcher and most shield regions in ordinary combat states, and it could put
one region's text beside another region's buttons. `TacticalConsolePanelTest` now draws
representative states (no target; BASIC, BETTER and DEEP targets; under fire and jammed) and
asserts three things for each:

- nothing is cut short;
- no section hides a row;
- the decisive rows are drawn.

It also asserts that shield rows line up with their buttons, and that no text lies under a button
or across the lock indicator.

A list with more lines than its box says how many it hid. The panel has no colour of its own: the
state colours come from `ConsolePalette` and the accent from `ConsoleAccent.TACTICAL`. With
`textAlternatives` on, every non-normal value carries its state's cue, so no state is shown by
colour alone. The designated contact's lock is drawn by the shared `LockIndicator`.

## Decision D5 — Designation through the merged commands, chosen by the server

"Next target" and "Release" submit the merged `targeting.select_target` and
`targeting.release_target` commands through the ten-stage pipeline. A button id cannot carry a token,
so the server picks the token. `BridgeStatusSource.nextDesignationToken` chooses the seat's next
projectable contact above `NONE` tier, in token order and wrapping round, from that seat's own
ledger (keyed by session, as `ObserverDirectory` keys it). Stage 9 still decides whether the seat
has earned that contact.

The Launch button still fires undesignated, so guided rounds are refused. This is declared absent,
not faked. For the same reason the console calls a launcher with nothing blocking it **ARMED**, not
READY: the readiness report's empty `blocking` assumes a designated target, and the button cannot
supply one yet. The button's tooltip says so. Mount selection beyond slot 1 is declared absent too.
Both are Issue #211.

The designation step offers only contacts that are still **plotted** (not merely projectable),
because `TargetSolutionService` refuses anything else. It reads only the knowledge of the seat at
this console's own ship and role, the check `ObserverDirectory.ofLedger` makes.

## Decision D6 — Bandwidth: gate the Science report, sequence the channels, and measure

`TacticalBandwidthBudgetTest` encodes every channel a Tactical seat receives at the widest the
contract allows. For Science, that means a full `KnowledgeBudget` contact list with every contact
saturated to every field a `SHIELDS`+`WEAPONS` role may see. The measurement found that the Science
report went out whole on **every tick**, because contact ages change every tick. That is 118 KB/s at
S-Patrol, against a 24 KiB/s p95. Two changes follow:

- `ScienceReportCadence`: no report within 4 ticks of the last one, and a drift-only change waits
  a second. Drift means contact age, confidence, scan progress, solution age and quality, **and the
  knowledge version**. The ledger bumps the version on every re-observation, even one that changes
  nothing disclosed. An independent review caught that a first draft compared it and so treated
  every sweep as structural.
- The composition root publishes Science first. The bridge readout and armament coordinators then
  hold back for one tick any seat that was just sent a report, so no tick carries all three.

Measured after both changes. Rates are upper bounds with every gate open.

| Tier | Science | Widest readout / Tactical readout | Readiness | Worst tick | Settled | Engaged bound | p95 |
|---|---:|---:|---:|---:|---:|---:|---:|
| S-Patrol | 5,902 B | 4,091 / 843 B | 528 B | 5,902 B (ceiling 16,384) | 5,902 B/s (mean 8,192) | 36,365 B/s | 24,576 B/s |
| L-Capital | 15,478 B | 4,091 / 843 B | 528 B | 15,478 B (ceiling 16,384) | 15,478 B/s (mean 24,576) | 84,245 B/s | 65,536 B/s |

The test asserts the tick ceiling and the settled mean at both tiers. It also asserts that the
armament channel alone stays under half the tier mean (at most 2,640 B/s).

The engaged upper bound does **not** fit p95 at the widest. The whole Science knowledge set is
re-sent on every structural change, which is Issue #210 (knowledge deltas), so the engaged figure is
printed rather than asserted. The two channels this ADR adds are not the cause: together they cost
at most 6,855 B/s.

## Consequences

- Tactical is the one console built entirely from per-observer projections, with an
  explicit-unknown rule a test enforces for every section.
- A new Tactical control needs a merged command. If it needs identity the client does not hold, the
  server resolves that identity from the seat's own state, as D5 does.
- The Science HUD's displayed age can lag by up to a second, which is how often drift is refreshed.
