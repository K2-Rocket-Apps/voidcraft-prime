# ADR-0072: Tractor beam simulation — one actuator frame, a critically damped spring, and physical links

- **Status:** **Accepted**
- **Decision date:** 2026-09-28
- **Owning issues:** #273 (Tractor T1), #274 (Tractor T2), #275 (Tractor T3), #278 (Tractor T6),
  children of #269. The presentation (T5, #277) is [ADR-0073](0073-tractor-beam-presentation.md), and so
  is the console (T4, #276: the Tactical Tractor page, readiness v3 and the Helm tow row, its D6).
- **Plan:** [`docs/superpowers/plans/2026-09-27-tractor-beams.md`](../superpowers/plans/2026-09-27-tractor-beams.md),
  written against `3c567d3` and re-verified against `6d2739f` (PR #268: lift engines, ADR-0064; the
  fire-result channel, ADR-0067; multi-mount Tactical fire). The plan named this record ADR-0061;
  0061–0068 were taken by the time it was written, so it is 0072, and the presentation record the
  plan calls ADR-0062 will be ADR-0073 (T5).
- **Owner's answers to the plan's open questions:** its proposed defaults — Tactical/WEAPONS operates
  tractors; shields block; a latched beam ignores EWAR; F_max = 1.5 MN for the standard emitter and
  several emitters' forces add; boresight grabs are allowed; non-damaging interactions are allowed
  when protection is unconfigured; an active beam is not hostile IFF conduct; terrain, entity
  targets, persistence and gravity feed-forward are out of scope; the Plot button becomes the view
  selector (T4: ADR-0073 D6).
- **Verification:** `TractorSpringMathTest`, `TractorStabilityTest`, `TractorPowerHeatMathTest`,
  `InertiaTensorInverseTest`, `TractorCoordinateGoldenTest`, `TractorPublishedWrenchTest`,
  `TractorFakeShipIntegrationTest`, `PermissionedTractorInspectorTest`, `DevStationCommandsTest`
  (T1); `TractorDiscoveryRulesTest`, `TractorEmitterPlacementIntegrationTest`,
  `TractorBlockRegistrationTest`, `ClientAssetCompletenessTest`, `CombatAudioTest`,
  `scripts/block-built-tractor-smoke.sh` (T2; written, not yet run — see D11);
  `TractorAuthorityTest`, `TractorFaultTest`, `TractorLineOfFireTest`, `TractorLineCheckBudgetTest`,
  `TractorProtectionPoliciesTest`, `TractorPresetsTest`, `ShipAlertFeedTest`,
  `ShipConditionDerivationTest` (T3); `TractorScenarioIntegrationTest` (1.0, 0.25x, restart),
  `TractorBudgetTest`, `ScenarioFrameworkTest`, and the `tractor-reaction-sign` and
  `tractor-external-dropped` experiments in `scripts/gate-failure-experiments.sh` (T6, D12); every
  build. `scripts/combat-scenarios-live.sh tow` is the live run: its first run failed at `tow-pull`,
  which D13 records with its fix and `TowOnTheGroundTest`, the in-process run on the ground.
  After D13, `verification/tow-tour/capture.sh` ran the scenario live in a real client and passed
  (2026-09-28, 21/21). It measured, as the client drew the hulls, the reel-in from 30.0 m to
  21.0 m, the Drone following the Tug's 28.2 m burn by 29.8 m, and a push to 92 m. The same day,
  `scripts/combat-scenarios-live.sh tow` passed all 8 of its checks on a dedicated server: the Drone
  was reeled in to 13.0 m, towed 28.0 m and pushed clear at 92 m, and the Corvette broke free at 37 m.

## Context

A tractor beam is a force between two ships that neither ship's actuators produce. Three things the
code already decided shape it:

- **One force frame per ship per tick, one publisher.** The physics thread reads exactly one
  `ActuatorFrame` per ship from a latest-wins mailbox (`model/physics/ActuatorFrame.java:7-14`,
  `domain/bridge/ActuatorMailbox`), and `PropulsionSystem.publish` is its only writer. A second
  publisher would race that slot and one of the two wrenches would vanish.
- **Valkyrien Skies applies one net wrench per ship** as a force at the centre of mass plus a pure
  couple, re-applied every physics step (ADR-0011), and a static body discards every force.
- **Weapons already answer "what stands on this line"**: an own-hull walk (`WeaponRaycast.trace`),
  a sweep of every other hull (`ShipSegmentSweep.firstContact`) and of holding shield faces
  (`ShipSegmentSweep.firstField`), in that order (`WeaponSystem.resolveFire`).

## Decision D1 — External wrenches are composed into the one actuator frame

`domain/propulsion/ExternalWrenchSource` is the seam. `PropulsionSystem.publish` publishes
`achieved + external` in the ship's one frame. Each half is checked for freshness the same way — a
propulsion solution and an external wrench are published only when stamped with this tick and this
incarnation (`ExternalWrench.freshFor`) — so a ship with no solve this tick still publishes a fresh
tow, and a tow whose source stopped solving publishes nothing. The external half last folded in is
retained (`lastPublishedExternal`) and printed by `inspect flight` as line **4b**, between the
achieved wrench (4) and the published frame (5).

`TractorWrenchLedger` implements the source: each link writes two stamped entries per tick (the
source's reaction, the target's pull), a ship's entries are summed — several beams' forces add — and a
link that breaks in P7 or P8 has its entries cleared before P10. **No Valkyrien Skies call is added;
`voidcraft-adapter-vs` is untouched.** VS joints/constraints were rejected: an unqualified surface
outside the Ship API that would need a new adapter, conformance rows and its own record.

## Decision D2 — A critically damped spring on generalised effective mass

`model/tractor/TractorSpringMath` (pure). `E` is the emitter cell centre (source model space), `A` the
latched cell centre (target model space), `u₀` the beam direction captured at latch in the source's
model axes, `ℓ` the commanded length, `P* = E + ℓ·u₀` carried rigidly with the source:

```
e     = A_w − P*_w
v_rel = (v_T + ω_T × (A_w − c_T)) − (v_S + ω_S × (P*_w − c_S))
F_w   = −(k·e + c·v_rel),  k = μω²,  c = 2ζμω,  ω = 1 rad/s,  ζ = 1
μ     = 1 / max_n (w_S(n) + w_T(n)),  w(n) = 1/m + (r×n)·I⁻¹(r×n),  n over the world axes
```

μ is taken at the attachment points: a point off the centre of mass is lighter than its hull, and a
gain from hull masses would be over-stiff there. The target receives `F_w` at `A`, the source `−F_w`
at `E`, each through `Wrench.fromForceAt` on its own model axes about its own centre of mass. **Linear
momentum is conserved exactly; angular momentum is not, on purpose** — `(A − E) × F` is the couple of
a rigid lever, which is what a hold is. Relative spin is damped by an equal and opposite pair
`τ_T = −c_rot·(ω_T − ω_S)`, `c_rot` = 1 s⁻¹ × the effective inertia about the relative spin axis.

`InertiaTensor.inverseTimes` is now the repository's one adjugate inverse: it moved out of
`FakeShipWorld`, which calls it, so the fake's integration and the tractor's effective mass share one
tested implementation. Its invertibility test is relative to the tensor's own scale.

**Clamps.** `|F| ≤ F_max × strength × served × health × range falloff × latch ramp` and
`|F| ≤ a_max × min(m_S, m_T)`, `a_max` = 20 m/s² (the Helm stick's). Range falloff is full to R/2,
linear to 40 % at R, held there to the 1.1 R break. The force ramps in over 20 ticks after a latch; strain is
counted against the cap without the ramp (amended 31 December 2026: counted against the ramp, a beam that took
a hull already running tore off in its first ticks, `TractorLatchRampTest`). The
damping torque is capped at the force cap × 4 m.

**Stability** (`TractorStabilityTest`, which re-derives the plan's table from the exact
zero-order-hold matrices and a characteristic-polynomial eigen-solve):

| Hold period T (s) | Cadence | ρ, no delay | ρ, one full-sample delay | ρ + Helm damping 1.3/s |
|---|---|---|---|---|
| 0.05 | 1.0× | 0.957 | 0.961 | 0.983 |
| 0.25 | 0.2× | 0.824 | 0.843 | 0.919 |
| 0.5 | 0.1× | 0.695 | 1.094 (does not occur) | 0.846 |

A whole sample of measurement delay at 0.1× would be unstable; it does not occur, because the pinned
view is at most one physics step old. A 1/60 s-step simulation with exactly that lag decays for every
ω ≤ 2 at 0.1×, so ω = 1 has about twice the margin; the shipped spring itself decays two bodies of mass
ratio 1:1, 1:100 and 100:1, a static target, and hulls whose Helm damping fights it, at every cadence.
A heavier-than-modelled body (static, grounded, friction) only lowers ω′ and ζ′: softer, never
unstable. **Gains are fixed and not rescaled by the developer timescale** (ADR-0059 D3 precedent).

## Decision D3 — Coordinates are named at every step

Cell → model by `BlockCell.centreInModel`; model → world by `ShipFrame.toWorld`; the world force back
onto each ship's model axes by `ShipFrame.toModel(WorldVector)`; inertia on model axes about the centre
of mass. `TractorCoordinateGoldenTest` checks hand-worked numbers on a source turned a quarter turn
about +Y (whose model +Z is world +X) and invariants on arbitrarily turned frames.

## Decision D4 — Tuning is a class record; only STANDARD ships

`TractorTuning(grade, maxForceNewtons, rangeMetres, powerMultiplierPermille, behaviour)` over a shared
`TractorBehaviour`. `STANDARD` is 1.5 MN, 96 m, ×1: it out-pulls a maneuvering thruster (250 kN) and
loses to a main engine's full burn (2.5 MN), so a disabled hull can be towed and a hull under power
can break free (`OVERSTRAINED`). The owner's LIGHT (0.5 MN, 64 m) and CAPITAL (12 MN, 160 m, power
×6) arrive with the component-class work that lets a placed block carry a grade; each is one more
constant and one more arm of `TractorTypes.tuningOf`. The behaviour (gains, cones, reel rate, strain,
grace, budgets, heat ladder) is shared so no class can change the gain the stability envelope was
derived for. Every duration is in Voidcraft ticks (ADR-0059 D2).

## Decision D5 — Power from the command, heat from the force

The emitter declares `W = 40 + 200 × s × (0.5 + 0.5·L/R)` watts (40–240 W at STANDARD) in P3 from
the crew's strength and last tick's length — never the instantaneous force, so there is no
power↔force loop — as a same-tick transient reservation, NORMAL priority, which Engineering can raise
with `power.set_priority` because `PowerAllocationSystem.isLoad` knows the type. The cap scales with
the served share; under 25 % served for 20 ticks breaks the link (`POWER_LOST`); zero served goes
limp at once.

Heat rises 10 × |F|/F_max a tick and cools 3 a tick; between the warning and the damage heat the emitter's
radiators cool it faster, from 3 a tick at 600 to just under 6 at 800, and back to 3 at 800 and above (amended
31 December 2026, `TractorPowerHeatMath.coolingPerTick`, so a beam left alone on an ordinary load settles short of
damage: anything under 60 % of full force settles below 800, a 38 % push at 653). Warning 600, damage 800, trip 900:
past 800 the
emitter loses one health point a tick, **committed in P8** (not in the P6 solve, which is where
`WeaponSystem.solve` bends ADR-0002 G2), and at 900 it lets go (`EMITTER_OVERHEATED`) and refuses to
engage until it cools below 600. Held at full force from cold it warns at 4.3 s, is damaged from
6.15 s and trips at 6.9 s, sixteen health points later (5.75 s, 6.45 s and fifteen before the radiators). Heat and strength persist on
`TractorEmitterExtension`, heat written only per 10-unit quantum.

## Decision D6 — Every refusal and every break is named

`model/tractor/TractorFaultCode` — `UNAUTHORIZED_ORIGIN`, `NO_EMITTER`, `EMITTER_OFFLINE`, `EMITTER_DESTROYED`,
`NO_DESIGNATION`, `NO_LOCK`, `SELF_TARGET`, `LINK_CAP`, `OUT_OF_RANGE`, `OUT_OF_ARC`,
`OWN_HULL_OCCLUDED`, `LINE_OCCLUDED`, `TARGET_SHIELDED`, `NO_HULL_ON_LINE`, `TARGET_PROTECTED`,
`OVERSTRAINED`, `POWER_LOST`, `EMITTER_OVERHEATED`, `ATTACHMENT_LOST`, `TARGET_GONE`,
`SOURCE_LIFECYCLE`, `VIEW_LOST`, `NUMERIC_FAULT`, and the two non-faults `RELEASED_BY_CREW` and
`PUSHED_CLEAR` — each says whether it can refuse an engage, break a link, and whether it is a fault.
Strain grows by `|F_unclamped|/F_cap − 1` a tick while overloaded, decays 0.05 a tick otherwise, and
breaks at 20. A spring input or output that is not a finite number is `NUMERIC_FAULT` — reported by
`TractorSpringMath.solve` as a non-finite result, never thrown out of the server tick (the coordinate
types refuse non-finite components, so the damping term is formed in doubles and checked first).
An emitter with nothing left to do keeps its last fault for a minute (`FAULT_RETENTION_TICKS`) so
`inspect tractor` can still name it; `TractorFaultTest` produces every code by name and fails when a
code is added without a scenario. Every latch, refusal and end is journaled as `CausalKind.TRACTOR_LINK` /
`CausalOutcome.TractorLink` and told to `TractorLinkHook`s in P8; `inspect tractor` shows each
emitter's last fault and tick.

## Decision D7 — Tick placement, and links are not persisted

| Phase | Where (`VoidcraftBootstrap`) | Work |
|---|---|---|
| P3 | after the station drain and the per-ship demand loop | handlers store mode/strength; `declareDemand` |
| P3 | after `flight().bind` | `tractors().bind(directory, flight().pinned(state))` — one pinned view (ADR-0002 G5) |
| P6 | before `flight().solve` | spring, reel, range, arc, strain, heat; ledger; breaks staged |
| P7 | after `locks().tick()` and the weapons | engages, budgeted line checks; staged (ADR-0002 G3) |
| P8 | after the damage and shield commits | latches/breaks committed, ledger cleared, heat, self-damage, journal, hooks |
| P10 | `flight().publish` | `PropulsionSystem.publish` sums the ledger |

`FlightTickDriver.pinned(state)` is new and public so the tractor binds to exactly the view propulsion
bound. **Links are not persisted**: a restart, or any lifecycle transition of either ship (every
transition bumps the incarnation), ends the link (`SOURCE_LIFECYCLE` / `TARGET_GONE`). Heat and
strength persist. Work is proportional to links and to emitters with something to do; an idle cold
emitter holds no state.

## Decision D8 — Targeting: boresight or the seat's own designation; the line decides; then physical

`TRACTOR_SET_MODE` (`TractorModePayload(mode, aim)`) and `TRACTOR_SET_STRENGTH`
(`TractorStrengthPayload(permille)`, 100–1000) are WEAPONS-domain desired-state kinds, coalesced per
`(kind, emitter)`. Tactical holds WEAPONS; the Helm does not. **The payload never carries a ship.**
`TractorModeHandler` hands the tractor system the principal the admitted command mints and, for a
designated engage, the seat's own observer resolved from its session (`ObserverDirectory`), so the
designation spent is this seat's. A mode sent to a held link changes only its mode; retargeting takes a
release. The developer suite's `tractor` verb, `ScriptedCrew` and future AI submit the same commands.

- **Boresight** grabs the first foreign hull down the emitter's facing — no designation needed (the
  owner allowed it; it also lets a headless smoke run without a lock waiver).
- **Designated** needs the seat's designation to still resolve and the seat to hold a *guiding* lock
  on it (`NO_DESIGNATION`, `NO_LOCK`); the beam aims at the lock's believed position, within 45° of the
  emitter's facing (`OUT_OF_ARC`) and range (`OUT_OF_RANGE`).
- `TractorLineOfFire` walks own hull → other hulls → holding shield faces in `WeaponSystem`'s order:
  own hull first → `OWN_HULL_OCCLUDED`; another ship first → `LINE_OCCLUDED` (never grab a bystander);
  the target's holding face first → `TARGET_SHIELDED`, a third party's → `LINE_OCCLUDED`; nothing →
  `NO_HULL_ON_LINE` (decoys and stale estimates grab nothing; validation stays spatial, ADR-0041).
- **Shields block; they do not resist.** Your own shields never block your own beam (the source is
  excluded from both sweeps), and a path that starts inside a field ignores it.
- **Once latched the link is physical.** Losing the lock, or the seat standing up, does not drop a
  tow, and **a latched beam ignores EWAR** (jamming affects acquisition only, through the lock). Each
  link's line is re-checked every 5 ticks on a rotating cursor within a **server-wide budget of 8
  walks a tick** (ADR-0002 G7), and a blocked line breaks only after a 10-tick grace. A damage commit
  that removes a held target's latched cell forces a re-check; a destroyed latch re-latches within 2 m
  along the line or breaks `ATTACHMENT_LOST`. The hold cone is 60° (engage 45°) and the break range
  1.1 R, so a link does not flicker at the edge. Links are capped at 8 per ship and 128 per server
  (`LINK_CAP`).

## Decision D9 — Protection is the damage policy; unconfigured allows non-damaging interactions

At engage the configured `ProtectionPolicy` is asked, with the station principal, through
`application/damage/TractorProtectionPolicies.nonDamaging`, as a zero-energy probe. A claim decides
tractors as it decides hits. The one refusal read as permission is `PROTECTION_UNCONFIGURED` — "nobody
has said who may *damage* this ship" — because a tractor damages nothing (the owner's answer to open
question 6). Every other refusal (`CLAIM_DENIED`, `ATTACKER_UNKNOWN`, `CLAIM_UNKNOWN`,
`CLAIMS_FILE_INVALID`) is `TARGET_PROTECTED`. **An active beam is not hostile IFF conduct**: nothing
here reaches `IffAssessor`.

## Decision D10 — Disclosure and alerts

`inspect tractor` names targets and exact forces, so it reads through `PermissionedTractorInspector`
(permissioned, rate-limited, replay-refusing, audited, after `PermissionedLockInspector`).
`TRACTOR_LOST` is raised on the source (WARNING, WEAPONS, 100-tick event, SEATED, subject the
emitter) for any end that is a fault — not a crew release, not a completed push — by `ShipAlertFeed`
as a `TractorLinkHook`. `TRACTOR_HELD` is a condition on the target (CAUTION, WARNING once the
hardest-pulling beam's strain passes half its limit; FLIGHT/WEAPONS/SHIELDS; ANNOUNCED) folded into
ADR-0068's one ship condition through a new `ShipConditionSystem.Sources.tractorHeld` input read from
`TractorSystem.heldStrain`, and **never names the source**. A tractor emitter is fire control's
equipment (`SystemFamily.WEAPONS`) but never core, so losing one is not losing the ship's armament.

**Authority, proven end to end** (`TractorAuthorityTest`, in the scenario harness that composes every
system as the bootstrap does): a Tactical seat under its own lease latches; the Helm seat is refused
`NO_PERMISSION`; a second Tactical seat without the lease `NO_CONTROL_LEASE`; another hull's seat is
`NOT_AUTHENTICATED` naming this ship (the bus refuses before reading ship state, so nothing can be
probed) and `TARGET_UNAVAILABLE` naming its own ship with this ship's emitter; the production
designation binding will not spend another hull's seat's designation (`NO_DESIGNATION`); a
client-origin call is `UNAUTHORIZED_ORIGIN`; and a designated engage is `NO_DESIGNATION` with nothing
designated, `NO_LOCK` while the seat's lock is still acquiring, and latches once it guides.
`TractorPresets` (adapter-fabric) maps a key to the envelope — Hold/Pull/Push at the seat's
designation when it has one, down the axis otherwise — for the T4 console view and `ScriptedCrew`
alike. The T4 page's keys (ADR-0073 D6) go through it, and `TacticalTractorKeysAuthorityTest` repeats
the pressing-seat checks through those keys.

## Decision D11 — The placed emitter (issue #274)

`voidcraft:tractor_emitter` follows ADR-0049 D1's placed-weapon pattern: a plain six-way `FACING`
block (no block entity — the block is provenance, the component is authority) that takes
`getNearestLookingDirection()` un-opposed, and `TractorDiscoveryRules` authors one `tractor/emitter`
whose axis is `BlockFacingAxes.shipLocalAxis(facing)` — the weapon mounts' convention, not the
thrusters' opposed one — with health 100, invalidating `POWER_TOPOLOGY` and `COMPONENT_INDEX`. A
sample with no facing is refused. It is priced as `ship_system` material, drawn in the weapons family
on the schematic and the systems display (`SystemFamily` WEAPONS, never core; not counted by
`isWeapon`), and the orientation dialog names it "Beam reaches toward …". Every placed emitter is
STANDARD; a graded block is one more rule when component classes land.

The three `CombatCue`s (`TRACTOR_ENGAGE`, `TRACTOR_LOOP`, `TRACTOR_BREAK`) are the issue's scope, but
their receiver — the beam packet — is T5's. They are registered, captioned, budgeted and gated now,
with `CombatAudio` already deciding that a crew's release and a completed push do not snap (silent then;
since tractor v2, 2026-12, they play `TRACTOR_RELEASE`), and are recorded on `CombatCue` and in `docs/combat-audio.md` as the one exception to "only cues with a
committed call site are members". T5 adds only the call site — and has, in
[ADR-0073](0073-tractor-beam-presentation.md) (issue #277), so the exception is closed.

`scripts/block-built-tractor-smoke.sh` is the live check (two hand-built hulls, a boresight pull
through the Tactical pipeline, equal and opposite 4b lines, the break). It was written without being
run: dedicated-server runs on the shared build machine are serialised by its coordinator, and none
was run for this change. Until it is, the placement acceptance rests on
`TractorEmitterPlacementIntegrationTest`, which drives the same discovery, the same `TractorSystem`
and `PropulsionSystem.publish` through the fake Ship API and compares a placed emitter with the
fixture-installed one to 1e-9.

## Decision D12 — `scenario tow`, and what building it found (issue #278)

`/voidcraftdev scenario tow` (`TowScenario`) is the end-to-end proof on production systems: a tug with
three placed emitters, two capped reactor cores, thrusters and Helm, Tactical and Engineering consoles;
the Bastion (shields up) to port, a crewed corvette ahead, a dead drone astern. Tactical's tractor keys
go through `ScriptedCrew.tractor` → `TractorPresets` → the station pipeline, and every step waits on
committed state: the port beam is refused `TARGET_SHIELDED`; the forward beam, eased to a tenth of its
strength, latches the corvette and is torn off `OVERSTRAINED` when the corvette runs, raising
`TRACTOR_LOST`; the stern beam holds the drone, reels it to the standoff, holds it through a Helm burn,
and pushes it until `PUSHED_CLEAR`. `TractorScenarioIntegrationTest` runs it to `COMPLETED` and asserts
the three ends by name and in order, again at 0.25x with real-time hull motion (exactly one step per
four server ticks), and shows that unloading and reloading both ships — what a restart does — ends the
link (`SOURCE_LIFECYCLE`), leaves the drone's frame with no tractor wrench, and re-forms nothing.

Two findings, recorded because they are properties of D2, not of the scenario:

- **A full-strength beam is not overstrained by a runner.** Its cap is the lighter hull's mass at the
  Helm stick's 20 m/s² (D2's acceleration limit), so it is at least what the runner's pilot can command,
  and the spring (ω = 1 rad/s on the worst-axis generalised effective mass) asks for more than that only
  at a long stretch: a corvette at full strength leaves by `OUT_OF_RANGE` at 105.6 m. The scenario's
  overstrain therefore uses a light hold (100 ‰), which is also the honest gameplay answer: a runner
  tears off a weak beam, not a strong one. No constant was changed to make it happen.
- **The fake's default inertia made a beam on a long hull almost massless.** `FakeShip`'s default
  tensor is a one-metre cube of the ship's mass; with an emitter seven metres from the centre of mass,
  the worst-axis effective mass fell to a few hundred kilograms and the spring pushed a 60 t hull with a
  few kilonewtons. `FakeShipWorld.inertiaFromBlocks` gives a ship its blocks' tensor, as Valkyrien Skies
  does; `ScenarioHarness.blockInertia` opts in, and only the tractor tests use it, because the other
  scenarios' tests were tuned against the default.

`TractorBudgetTest` holds 64 links across 16 ships (eight tugs at the per-ship cap of eight) on every
system for thirty seconds: every link held throughout, the peak line checks were 8 a tick (the
server-wide budget), latching took 11 ticks for 64 engages, and one observer of all eight tugs would be
sent 2.1 KiB/s on the beam channel (each tug shows its first four beams, the packet's cap). Measured on
the build container (4 CPUs, OpenJDK 17, in-process fake adapter, not asserted): a whole server tick —
every system, not tractors alone — took 1.99 ms at the median and 6.10 ms at p95, and allocated about
1.16 MB at the median with no growth from the first hundred ticks to the last.

The two gate experiments seed a reaction applied with the wrong sign (the spring's momentum test must
fail) and a publisher that ignores the ledger (the published-wrench test must fail); both were run in
place against the seeded source with the targeted Gradle tests and failed as named, then reverted.

## Decision D13 — A load integral along the beam, after the first live tow

**What the live run showed.** `scripts/combat-scenarios-live.sh tow` passed every beat up to the tow
and then timed out in `tow-pull` after 2,400 ticks with the stern beam reading `HOLD ship#2 at 21.6 m,
strain 0.0/20`. `HOLD` there was not a PULL that never arrived. The command path is the one the
in-process run uses — the press is drained `APPLIED` the tick after it is pressed, the held link
changes to PULL on that tick, and the reel runs the commanded length from 22 m to the 12 m standoff in
a hundred ticks and then, as D2's reel always has, becomes a hold there (`TowOnTheGroundTest`, first
case). The reel finished; the Drone never followed.

**Why it never followed.** The spring asks for `μω²·e`, and a pull's error is bounded by the reel's
travel: from 22 m to 12 m, at most 10 m. With the stern emitter seven metres from the Tug's centre of
mass the worst-axis μ is about 41 t, so the most the spring ever asked of the Drone was about
0.41 MN (2.5 m/s² on it) — while the emitter's cap was 1.5 MN. Valkyrien Skies weighs the Drone's 67
stone blocks at 2,500 kg each (167.5 t), and its engine combines the two blocks' friction (`vs_mass`:
stone 0.6, packed ice 0.02) by a rule that was not measured. (This record first said the engine was
PhysX and averaged them. That was not established: ADR-0001 records `KRUNCH_CLASSIC` as the upstream
default backend, ADR-0005's runs used it, and `combat-scenarios-live.sh` configures none, so the live
tow ran on it.) Taken as the mean, 0.31, the pad holds the Drone with about 0.52 MN until something
pulls harder. Nothing did, so it stood still, and the spring, never asking past its cap, never
strained. The conclusion holds for the mean and for the larger of the two, and the one rule under
which the Drone would have slid — the smaller — is ruled out by ADR-0062's Endeavour, which did not
yaw on a blue-ice pad (friction 0) under 33 MN·m. In process, `ScenarioHarness`'s viscous damping (a
stand-in for the pad) lets any force at all move a hull, which is why `TractorScenarioIntegrationTest`
passed the same step.

A proportional hold has a steady error of load / k against any steady load. For a hull resting on
the ground that error exceeds the reel's whole travel, so the defect is D2's, not the scenario's: a
beam rated to drag the Drone could not.

**Decision.** `TractorSpringMath` carries a load integral `z` (metre-seconds) of the error along the
beam's own axis `u_w` from tick to tick, as a winch takes up a load on its line:

```
a      = e · u_w                                   the axial error
z      = 0            if |a| > d and a·z < 0       never pushes a target past its rest point
z     += a·Δt         while |a| > d                Δt one Voidcraft tick
z     ·= exp(−λ·Δt)   while |a| ≤ d                lets go once the target is in place
|μκz| ≤ the force cap                               anti-windup
F_w    = clamp(−(k·e + c·v_rel) − μκz·u_w)
```

κ = 0.2 s⁻³ (0.4 since the correction below), d = 0.25 m, λ = 1 s⁻¹ (`TractorBehaviour`). The integral
takes the whole axial error
outside the deadband, not its excess: with the excess, a grounded target creeping in stopped just
outside the deadband with the beam holding its full friction for ever. It resets when it would push
the target the wrong way, which is what stops a target that broke free from being hunted back and
forth across its rest point. Three things do not change:

- **Across the beam** the hold is still the spring alone, so a held target still sags under gravity
  (no gravity feed-forward, as the owner scoped it), unless the beam itself points up.
- **Strain** is still the spring's own ask past the cap (`Result.overload`, D2): a runner tears a
  light beam off, and a full-strength beam still lets a runner go by range (D12). A load heavier than
  the cap is carried at the cap, and the heat of carrying it — full force trips an emitter in 6.9 s
  (D5) — is what ends it, as `EMITTER_OVERHEATED`.
- **The bare spring** is still `solve(source, target, link, cap, behaviour)`, bit for bit; the golden
  and stability tests of D2 exercise it unchanged.

**Stability** (as first recorded; the correction below replaces it). Along the beam the closed loop is
`s³ + 2ζωr·s² + ω²r·s + κr`, with `r ≤ 1` the
spring's effective mass over the moving body's; Routh–Hurwitz asks `κ < 2ζω³r`. `TractorBehaviour`
refuses `κ ≥ ζω³/2`, which covers `r ≥ 1/4` (a pull at the tip of a long hull), and
`TractorStabilityTest` proves the shipped κ there and at 1, at every cadence, with a physics step of
lag; that two free bodies settle to the deadband with nothing pulling; and that a grounded 10 t
target the bare spring cannot move at all is reeled in and then let go. At 0.1× the integral
accrues per Voidcraft tick, so in real time it is a tenth as strong and only more stable.

**What else the run found: the Tug could not fly.** Weighed as the engine weighs her (326 t), the
Tug's static friction on the pad is about 1.0 MN — what her four 250 kN maneuvering thrusters give.
Past `tow-pull` she could not have started `tow-burn`, let alone with the Drone in tow. That is the
scenario's hull, not the thrusters' rating (ADR-0070), so `TowScenario.tug()` now carries two
2.5 MN main engines astern either side of the stern emitter, on the conduit row that feeds the
thrusters beside them.

**How it is proven.** `TowOnTheGroundTest` flies the whole script through the same crews,
envelopes, station pipeline and tick order on a fake world that differs from
`TractorScenarioIntegrationTest`'s in the three ways the live one does: hulls weighed as the engine
weighs them (`ScenarioHarness.ENGINE_MASSES`), resting on the ground with that friction
(`FakeShipWorld.restOnGround`: the ground bears the weight, holds the attitude, and brakes with
Coulomb friction), and three physics steps per server tick. The ground is the fake's, with the fake's
assumptions, not a measurement of the engine's contact: one coefficient (the mean) for static and
kinetic friction alike, and the attitude held outright — every hull's angular velocity is zeroed every
physics step. With κ = 0 — D2's spring — it fails as
the live run did: `timed out after 2400 ticks ... HOLD ship#2 at 22.0 m (commanded 12.0 m), force
411 of 1500 kN, strain 0.0/20; Tug gunner pressed Tractor pull T1 (seq 5, submitted at tick 429):
drained APPLIED at tick 430`. With D13 it runs to `COMPLETED`: reeled in to 13 m, towed 27.5 m,
pushed clear at 94 m. The corvette tears free at 35 m, as it did live at 36 m.

**Diagnostics.** That failure line is the other half of the change: every `scenario tow` step that
waits on a press now names, on timeout, what became of it (`ScriptedCrew.drainReport`: refused at the
console, refused at submission, accepted with no drain answer yet, or drained with its status and
reason, each with its sequence and tick), and a beam's description gives the commanded length beside
the beam's own and the force beside the cap. `CombatSteps.helmBurn` names its Forward and All Stop
the same way. `COMBAT_SCENARIOS_SERVER_ARGS` passes properties such as
`-Dvoidcraft.bridgeDiagnostics=true` to the live run's server.

**Not yet proven.** The live rerun. The combination rule above is inferred, not measured. If the
engine takes the larger coefficient (0.6), the Drone's grip is about 1.0 MN: the pull still moves it
(the cap is 1.5 MN), but at two thirds of full force the emitter heats by about 3.7 a tick and would
trip `EMITTER_OVERHEATED` about 12 s into a pull that has not yet moved it — a named end, which the
step's failure line would carry.

### D13 correction (2026-09-29, Issue #289's physics review)

An independent review of the load integral as first shipped found it unstable and found every
free-space pull overshooting. Both are fixed, and κ is retuned.

**1. The loop was unstable at a small mobility ratio.** `r` above is not bounded below by a quarter:
along the beam it is `μ·(w_S(u) + w_T(u))`, and a tug whose emitter sits at the end of a long boom, or
a hull the ground holds, puts it far lower (a 10 m conduit boom on a 5³ stone core pulling a 7³ stone
block: r ≈ 0.05). With the gain `μκ` the loop needs `κ < 2ζω³r`; at κ = 0.2 that is `r > 0.1`, and
below it the swing grew every cycle — the reviewer's boom case ended `OVERSTRAINED` 538 s into a hold
the bare spring settles. Nor is `r ≤ 1`: μ is taken over the world axes, so along a diagonal `r` can
exceed one. The gain is now `μκr`, with `r` computed along the beam each tick
(`TractorSpringMath.mobilityRatio`).

**2. Every free-space pull overshot its standoff.** Integrating the bare error took up the reel's
tracking lag (a critically damped spring follows a moving rest point `2ζ/ω · v` behind) and every
approach's own error as if they were loads, and handed them back as extra pull: closest approaches of
11.23, 10.06, 9.00 and 7.05 m at r = 1, 0.396, 0.25 and 0.128 against the bare spring's 12.00, 11.47,
10.73 and 9.34 m. The integral now carries the spring's own impulse along the beam over its stiffness,
`w = ∫(a + τȧ)dt` with `τ = c/k = 2ζ/ω`, and the load it takes up is what that impulse did not buy in
momentum, `z = w + μ_ax·ȧ/k = w + ȧ/(rω²)` (`μ_ax = μ/r`, the pair's effective mass along the beam):
a disturbance observer on `μ_ax·ä = F_spring + F_load + F_other`. With nothing else pushing, `z` does
not move — a reel's lag and a target's approach take up nothing — and a force the target does not
answer with motion (a grounded hull's friction, a runner's engines) is taken up at the rate `κr/ω²`.
The deadband, the leak, the reset that never pushes a target past its rest point, and the anti-windup
cap all act on `z`; `w = z − ȧ/(rω²)` is what a link carries to the next tick. The closest approaches
are now 11.99, 11.47, 10.73 and 9.34 m.

**3. Stability now.** The loop along the beam factors exactly: `(s² + 2ζωr·s + ω²r)(s + κr/ω²)` — the
bare spring's own poles and one real observer pole, stable at every κ and every r in continuous time.
The validator's bound (`κ < ζω³/2`) is kept as the margin the discrete cadence and a hull the ground
holds still spend: such a hull is counted in `r` but does not move, and the observer's momentum term
then misjudges it. With a true mobility `r_p` against the computed `r` the loop stays stable while
`r_p/r > κ/((2ζω + κ/ω²)(ω² + 2ζκr/ω))`, which at the shipped κ is under one sixth at any `r`.

**4. κ = 0.4.** Scaling the gain by `r` makes the take-up `r` times slower along a mobile direction,
and on the Tow scenario's stern beam `r ≈ 0.4` (the stern emitter seven metres from the Tug's centre of
mass sets μ across the beam, not along it). At κ = 0.2 the fake's grounded Drone took about 32 s to
reel in and the stern emitter crossed its 800 damage threshold during the push, lost health and cap,
and the push ended `OVERSTRAINED` short of release. κ is doubled to 0.4: the reel-in takes about 16 s
(it was about 6 s before the correction), the push is a steady 2 m/s against the Drone's friction
instead of the stop-and-lurch the overshoot gave it, and the peak heat is 727 (it was 490). That heat
is the risk this correction adds to the live tow: the push holds the Drone's 0.52 MN — 35 % of the
standard emitter's force, just past the point where it heats faster than it cools — for the whole
37 s reel, and a pad that grips harder than the mean would take the emitter past 800.

**5. The observer integrates the force as applied, starts from nothing, and allows for a held hull.**
Three refinements keep it honest outside the linear case it was derived for.

- *As applied.* `w` advances by `−(F_applied + μκr·z)/k` along the beam, which is the spring's ask
  `a + τȧ` whenever nothing clamps it (`TractorSpringMath.carriedLoad`). When the cap bites, or a one-sided
  tether is slack (ADR-0081), only what was actually applied is taken up; integrating the ask instead read
  the unapplied part as a load and wound the observer up.
- *From nothing.* A link starts from `TractorSpringMath.FRESH_LOAD`, read as `w = −ȧ/(rω²)`, so `z = 0`
  whatever the pair's momentum at the latch. A plain zero read that momentum as a load some other force had
  bought, and pulled against it until it decayed. A change of mode that takes the load along a new axis
  (to or from TOW and DOCK) starts it fresh too.
- *A held hull.* The momentum term assumes both hulls free. When the ground holds one, only the other's
  share of `r` moves, `r_p = ρr`, and the loop `ρ(2r + κr_g)(1 + 2κr_g) > κr_g` (ω = ζ = 1, gain scaled by
  `r_g`) fails at `r_g = r` once `ρ` is under about a tenth: a 1,000 t free carrier on a 20 t grounded craft
  (`ρ ≈ 0.02`) swung about its rest point, ±1.5 m, and never settled. The gain is now scaled by
  `r_g = min(r, (ζω³/κ)·min(r_S, r_T))` (`TractorSpringMath.observerRatio`), which keeps the loop stable with
  a factor of two whichever hull the ground holds, and whole when the pair is evenly matched. A share under
  10⁻⁴ of `r` is a hull too heavy to swing on and is left out, so a beam from something that heavy keeps
  the observer whole. The cost is speed where the source is much the heavier: the take-up is then paced
  by the lighter share.

**How it is proven.** `TractorStabilityTest` runs the observer's loop at r from 1.3 down to 0.01 and
at κ 0.4 and 0.49, at 1×, 0.2× and 0.1× cadence with a physics step of lag, and asserts it settles
and never swings wider than it started; flies the reviewer's boom tug (four sizes) with the shipped
spring, which reels a free block in and holds it without strain; and asserts a free-space pull's peak
overshoot, not only its end state, against the bare spring's at four ratios; and holds a light grounded
hull from a heavy free one (five rows) to a settled pair. `TractorSpringMathTest` pins the step, the
momentum term, the applied-force carry, the fresh start and the held-hull cap. `TowOnTheGroundTest` and `TractorScenarioIntegrationTest` run
unchanged: reeled in to 13.0 m, towed 24.8 m, pushed clear at 94 m; the corvette still tears free at
35 m.

## Amendment, 31 December 2026: a group's beams share its load

Tractor v2's plan (section 3.2) said the beams on one hull share its load. `TractorSystem.solve` prepares every link
(`prepareLink`: its caps, ramped and full), puts the links of one (source, target) pair **and one mode** in a bucket,
and solves each bucket together (`solveGroup`):

- **The group's caps are the sums of its beams' caps**, force and acceleration alike: the spring (or tether, or dock)
  is solved once against `Σ min(cap_i, accelerationCap_i)` with the ramp, and the strain is judged against the sum of
  the full caps. Each beam pulls `share_i = min(cap_i, accelerationCap_i) / Σ` of the result (force, torque, both
  wrenches, the heat it makes, the force a polarized hull resists). N beams therefore pull N times one beam, on a
  light hull too: the 20 m/s² acceleration cap is per beam, as it was before the rule, not per group. It is one
  spring of one beam's stiffness with N beams' strength; its standing load (a DOCK, a sagging HOLD) winds up at one
  beam's rate. `TractorGroupPullTest` compares the pull with 1, 2, 3 and 6 beams on a light (20 t / 50 t) and a
  heavy (2,000 t) pair with the code before the rule; `TractorGroupCapStabilityTest` runs 1 to 6 beams on 1 t to
  100 t hulls at 0.05, 0.25 and 0.5 s steps to rest.
- **Shares follow the ramped caps, strain the full caps**, so a beam still ramping in carries only what it can give
  and never takes pull from the beams already holding. A beam that joins a group already holding (by hand, or
  called) is started where the others are: the same error from rest (the same spring stretch, the same tow slack,
  the same dock rest) and the same load integral, so the group's ask does not fall back to zero when it joins.
  `TractorGroupJoinTest` is the proof, tick by tick: the total never drops under the lead's alone while a helper
  ramps in, by hand or called, and the beams left keep their pull when one is released or trips on heat.
- **A beam that lets go is re-solved out in the same pass.** When a beam faults (out of range, heat, power), or the
  group strains out, the survivors are solved again on the same tick without it, so the ship never has a tick with a
  beam's share missing. When the group is past its limit (any of its beams: each solves its own spring from its own
  cell), **one** beam goes, chosen from all of them in a fixed order: the one with the least full cap (caps within
  1 % are equal), then the one that latched last, then the highest link id. It goes at the group's strain, and the
  others get their anti-cascade grace (10 ticks at half the strain rate, held under the limit) in that same pass.
  Before, all the beams of a group reached the limit together and all snapped on one tick. `TractorGroupCascadeTest`
  runs 2, 3 and 6 beams and unequal strengths: every strain out is at least 10 ticks after the one before, in that
  order.
- **Beams in different modes on one hull do not share.** A HOLD beside a PUSH on the same hull is two buckets: each
  pulls as it would alone (`TractorGroupModesTest`).

Alone, `share = 1` and nothing changes. `TractorGroupShareTest` is the first proof: at 35 m/s one beam tears off and
gives up as before, two that take her on one tick hold her, two at 10 % still give up, and the one left after a beam
goes pulls the whole load. `TractorEmitterClassesIntegrationTest` finds light, standard and capital beams each pulling
the same fraction of their own caps.

An earlier text of this amendment said the group pulled "as one beam with the caps together" and that the stability
was re-proved with shares; the first version applied the acceleration cap to the whole group, so on a light hull N
beams pulled like one (Tractor review, 31 December 2026). That is corrected above.

In the same change three faults in calling help after a snap were fixed, and one rule added. The warm lead was
offered to itself as its own helper; the group ended on the tick its lead snapped, so the call never ran; and a
group with no beam left bound neither hull's view, so it had no aim and found no candidate. The rule: a lead torn
off by strain (`OVERSTRAINED`) calls at least one helper, even when the load is under one beam's headroom, since
one beam has just shown it cannot hold her. `TractorGroupIntegrationTest.helpCalledAfterTheSnapIsNotTheLeadItself`
is the proof.

## Amendment, 1 January 2027: the lead is an emitter that bears, and the seat is told why

The owner's game (ff956e073): aboard the USS Aeternum, at Auto group, he designated an Endeavour about 155 m astern
and pressed Pull. Nothing happened and nothing said why. `requestGroup` chose the group's lead by `leadRank` alone
(phase, heat, key), with no geometry. The Aeternum's lowest-keyed emitter, at model (-53, 33, 9), faces west, so P7
refused it `OUT_OF_ARC` on its own row, and every press chose it again. `AeternumTractorLeadTest` builds her real
hull and fit-out and was red on exactly that: three presses, three `T1 OUT_OF_ARC`.

- **The lead bears on her.** `chooseLead` ranks by `leadRank` only the free emitters that bear on the aim point now
  (in reach and inside the engage cone). It uses `bearing`, the one geometry that `resolveEngage`, a group's
  `candidates` (call for help, standby, rotation, auto catch) and the lead's choice now share. An idle ship has no
  view bound at P3, so the choice reads the pinned view the last bind saw.
- **A blocked lead hands the order on.** A lead refused for where it stands (out of range or arc, its own hull,
  another hull or nothing of her on its line) gives the same order to the next emitter that bears and has not been
  tried. Each emitter is tried at most once, so an order never hops for ever. The order is for the hull it was given
  for: a changed designation ends it, and so do Release and a new order from the same seat. Another seat's order
  stands. When none can bear, the order is refused at P3 by the most useful reason: an emitter that bears but cannot
  go says why, then out of arc, then out of range, then why none works.
- **The seat is told.** A refused order was a `StationFault` at stage 10, which no player sees, or a lamp on one
  row. `orderRefusalOf` keeps, for each seat, the reason its newest order on its designation was refused. That covers
  P3 refusals (a designation with no lock among them), the end of a lead's walk, and a Manual order every emitter
  stood by for. It clears when an order reaches an emitter that takes it, when any beam of her ship latches on that
  hull (whoever ordered it), when the seat gives a new order or designates another hull, and after
  `TractorOrderRefusal.SHOWN_TICKS` (200). Out of range carries the nearest emitter's distance and reach, measured
  when the order was refused. Each refusal told carries a count (`TractorOrderRefusal.count`, one byte that wraps),
  so the same refusal given again is new to the page. `TractorOrderRefusal.Reason` is its own enum because
  `TractorFaultCode`'s five wire bits are full. It rides only on the Operations seat's readiness strip (Tactical
  readiness v8, one byte, or six with a reason), so Tactical's channel stays the same size. The console shows it only
  beside no group or the group on the designation (`TractorConsoleView.refusalIsForPicked`), and with a designation
  no group holds it picks no group, so its keys ask for her. `TractorGroupLeadTest`, `TractorSeatRefusalTest` and
  `TractorConsoleFeedTest` are the proofs.
- **Letting go needs no lock.** Only an engage spends the seat's guiding lock (D8). A Release of the group on her
  takes the hull the seat designates whether or not it holds a lock (`TractorDesignations.designatedHull`); with no
  designation the group key has nothing to let go and is applied, not refused, and a beam on a hull the seat does
  not designate is let go by its own key or Release all, which never ask for one. A Release is never told to the
  seat as a refused order. The console sends a group's Release as the group key only when the group is on the
  designation; a group whose beams hold a hull the seat knows otherwise, or cannot name, is let go beam by beam.
  `TractorSeatRefusalTest`, `TractorAuthorityTest` and `TractorConsoleFeedTest` are the proofs.

Forces, reach, cones, timing, power, heat, protection and consent are unchanged. Manual already sent every emitter in
position, so it did not have this fault.

Whether an order given before the lock is made should wait for the lock, rather than being refused `NO_LOCK`, is a
game rule and was not changed. The seat is now told "No lock on her yet". A call for help or an auto catch whose
emitter's line is blocked still drops that emitter without a word. The auto catch then calls the same first candidate
again a second later, so with two that bear and the first blocked it never catches. That is reported, not changed.

## Consequences and limits

- Valkyrien Skies does not integrate motion with no player connected, so a headless smoke proves the
  published frames (equal and opposite 4b lines), not motion; motion is proven in process by the
  fake's integration and, for a live hull, is T6's `combat-scenarios-live.sh tow`.
- Publication is not atomic across the two ships' frames (both publish in the same P10); the momentum
  error is bounded by ΔF × 1/60 s.
- Gravity: a held target sags g/ω² ≈ 10 m across a level beam; there is no feed-forward (VS owns
  gravity; space has none). D13's load integral acts only along the beam, so a beam pointing up does
  carry its load.
- A static target discards its force; the reaction still applies, so a beam on a pinned station
  pulls the source to it.
- Terrain and entity targets, persistence of links and gravity feed-forward are out of scope.
- The Tactical tractor view (T4, #276) is built on #272's view selector and readiness codec
  ([ADR-0071](0071-phaser-arrays-weapon-banks-and-own-hull-interlock.md)) and recorded in
  [ADR-0073](0073-tractor-beam-presentation.md) D6: `TacticalPage.TRACTOR` after `BANKS`, readiness
  version 3 with two tractor rows per seat, keys `-109..-120`, and a tow row on the Helm. It has not yet
  been drawn by a client. An emitter past T2 has no key on the page and is still operated with
  `/voidcraftdev tractor`. The beam packet, renderer and audio playback (T5) are ADR-0073 D1–D5.
