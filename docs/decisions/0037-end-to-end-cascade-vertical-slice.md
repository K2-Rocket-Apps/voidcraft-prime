# ADR-0037: The end-to-end cascade, and what a vertical slice is allowed to assume

> **Amended by [ADR-0062](0062-ship-handedness-port-is-plus-x.md) (2026-09-27):** ship-local `+X` is
> port and `-X` starboard, the right-handed reading of a bow at `+Z`. Where this record names a
> side, face or flank, it uses the earlier convention that called `+X` starboard.

- **Status:** **Accepted** (2026-09-25) — Issue #31's live half now runs too:
  `scripts/torpedo-cascade-smoke.sh` fires a real torpedo through the Tactical station pipeline on
  a real dedicated server at the same hull, restarts it twice, and restarts it again in the middle
  of a second cascade ([ADR-0055](0055-live-fire-server-seats-and-the-cascade-rig.md)). The
  repository owner approved the relative vertical-slice budgets D10 records; the absolute half is
  [Issue #234](https://github.com/CrazyMan28/voidcraft-prime/issues/234). What follows is the
  record as it stood before that, amended in place where it changed. Issue #31's scripted torpedo cascade, its seven variants, its
  determinism, disclosure, reload, and reconnect cases, its client-presentation capture, and its
  instrument-mode, per-phase, graph-work, atmosphere-active-set, physics-command, per-client byte,
  and allocation measurements all run in the normal Gradle test graph. Absolute ADR-0003 tick and
  bandwidth percentiles remain blocked because no `ref-server` is registered, and no live Minecraft
  client process takes part; D7 records exactly what that leaves unproven. Issue #121 replaced the
  last outcome-deciding stand-in in the fixture — the guided round now steers by a lock the boat's
  own crew earned through the production sensor, solution, and lock chain — and D9 records what
  composing it found.
- **Decision date:** 2026-08-25
- **Owner:** [Issue #31](https://github.com/CrazyMan28/voidcraft-prime/issues/31)
- **Prerequisites:** [ADR-0002](0002-boundaries-authority-tick-thread-model.md),
  [ADR-0003](0003-scale-tiers-budgets-fixtures-replication-profiling.md),
  [ADR-0013](0013-six-region-shield-classification.md),
  [ADR-0014](0014-placement-aware-propulsion-and-control-allocation.md),
  [ADR-0027](0027-authoritative-production-damage-engine.md),
  [ADR-0033](0033-production-compartment-topology-wiring.md),
  [ADR-0034](0034-compartment-atmosphere-pressure-oxygen-and-life-support.md),
  [ADR-0035](0035-decompression-effects-and-powered-automatic-bulkheads.md), and
  [ADR-0036](0036-guided-weapons-lock-contract-and-point-defense.md)

## Context

Every subsystem in the chain had been proved against its own fixtures. None of them had been proved
against each other on the production path, and a chain of individually-correct links is exactly the
shape of system that passes every test and does nothing when assembled. Issue #31 exists to remove
that doubt, and its own non-goals name the failure it is most at risk of: a scenario tuned so
narrowly that broken topology or authority behaviour still passes.

This record is about what that scenario is allowed to assume, because the assumptions are where a
vertical slice quietly stops being one.

## Decision D1 — Every substituted collaborator is named, and none of them computes an outcome

The acceptance run composes the shipped launcher, projectile, shield, damage, discovery,
compartment, gas, decompression, power, reactor, propulsion, Helm, sensor, targeting, lock, and
bridge-alert systems against the real Ship API fake, stepped in ADR-0002's phase order.

**This decision's own rule was broken twice by the fixture that states it, and both breaches were
found by review rather than by the suite.** An independent Codex review of the merged cascade found
that `CascadeHarness` handed `DamageEngine` a `ProtectionPolicy.ALLOW_ALL` and `ProjectileSystem` a
provider that answered `LockQuality.FULL` for every query, while `VoidcraftBootstrap` composed
`KnowledgeLockQualityProvider` and — at the time of that review — the fail-closed
`DamageProtectionPolicies.productionDefault()`, which Issue #120 has since replaced with
`DamageProtectionPolicies.configured`. Each decided an
outcome — whether the server authorised the hit at all, and how far the round was allowed to turn —
and neither appeared in the list below. Issue #120 replaced the first. Issue #121 replaced the
second and added `CascadeCompositionTest`.

The fix is the smaller half of the record. **A list of stand-ins maintained by hand drifts silently,
because nothing fails when an entry goes missing**, which is how both of these survived a merge, a
follow-up issue, and three rounds of independent review. What makes the rule enforceable is a case
that asks the composed collaborator to do the one thing its lookalike cannot: refuse. The production
lock provider answers `NONE` for a hull nobody has detected, and the configured policy refuses a
hull claimed by somebody the attacker is not. `CascadeCompositionTest` puts the lock question to the
production provider and to the seeded lookalike side by side, on the same world and the same tick;
the protection half is asserted through the cascade itself rather than against a lookalike, because
an allow-all policy is caught by the run committing where it should not.

**There are six stand-ins, and two fixture-authored ratings that are not stand-ins, and all eight
are enumerated rather than counted loosely.** An earlier revision of this record said "four",
reached by bundling two of them together, and then "five" while two unlisted ones were live; the
count is the point of the section, so here is the list, with the two that are arguments rather than
substitutions marked as such:

1. `DecompressionEntityPort` — the Minecraft entity index and world-space velocity application
   ADR-0035 D2 places behind the adapter boundary, and the "external presentation capture tooling"
   Issue #31's non-goals permit. This is the simulation half's only substitution.
2. The Valkyrien Skies engine id, which `VsShipAdapter` mints and a fake-backed harness has no
   engine to ask; the ship's own `ShipKey` value stands in.
3. The Ship API proximity port, which answers `WITHIN` for every station query, so no seat is
   refused for being out of arm's reach of its console.
4. The P9 delivery loop — `DecompressionReplicationHook.FabricSink` and `DecompressionStateSend`.
5. The P8 delivery loop — `ShieldImpactBroadcast.broadcast`'s player loop, whose dimension test and
   `withinInterest` sphere the stand-in applies but whose `canSend` check it cannot.
6. The torpedo boat's tactical seat, registered into the knowledge ledger directly rather than
   reconciled out of an open station session by `SensorObserverSync`. The boat is a server-automation
   hull with no console to sit at, so there is no session for that reconciliation to read. It is an
   identity and not an outcome: what the seat is told is decided by the sweep against
   `StationPermissions.standard()`, and every number the round is guided by — the contact, its
   confidence, the firing solution, the lock's progress and its delivered quality — is computed
   downstream of it by production code. The same absence also means the station command pipeline is
   bypassed on the way in: `acquireTorpedoLock` calls `TargetSolutionService.solve` and
   `TargetDesignationRegistry.designate` directly, which is exactly what `TargetSelectionHandler`
   does with an admitted command, but without the admission stages around it.
7. Two declared capacities the fixture authors, because no placed block declares them:
   `widenDiscoveredConduits` raises a discovered conduit's link rating, and `upratePlant` raises the
   torpedo boat's discovered generator from `PowerDiscoveryRules.DEFAULT_GENERATION_CAPACITY` to
   warp-core class. Neither records nor routes, so neither is a stand-in under the rule above — but
   both are load-bearing, and `upratePlant` especially so: without it the boat's plant scrams, the
   array goes silent, the contact decays and guidance falls to `NONE`. They are ratings on real
   components rather than substitutes for them, and they are listed here because the difference is
   an argument rather than something a reader should have to reconstruct.

The rule below governs the six stand-ins, and it is the rule that matters: a stand-in records or
routes, and decides nothing.

The substitute records; it does not simulate. The force law, the caps, the category rules, and the
direction of the effect all remain in production code, and the test asserts the decisions the
authoritative solve made rather than a re-derivation of them. A stand-in that computed any part of
the outcome would make the assertion circular, which is the specific way this kind of harness fails.

## Decision D2 — A vertical slice asserts transitions, not end states

Most of Issue #31's criteria are about something changing: a version that advanced, a served share
that fell, a compartment that stopped being sealed, a door that moved. `CascadeRun` therefore
records the authoritative state on both sides of the shot and asserts the difference.

This is not a stylistic preference. A test that reads only the end state cannot distinguish a
working cascade from a fixture that was already in that state — a conduit that was never powered, a
compartment that was never sealed, an allocator that never met the demand. Three of this issue's own
fixture bugs presented exactly that way and were caught only because a "before" was recorded:
a deck silently partitioned by a power run, a starboard half split by a distribution branch, and an
undamaged ship whose allocator already reported `INFEASIBLE` because two thrusters above the centre
of mass cannot answer a forward stick.

## Decision D3 — The ship's geometry is load-bearing and is asserted separately

`CascadeFixtureTest` pins what the hull must derive before any cascade assertion means anything:
seven compartments, Deck 6 split in two by a closed blast door, no compartment open to vacuum, both
halves pressurised, the critical conduit and both life-support units authored by discovery, and both
thrusters served their declared watts.

Two consequences of the geometry are recorded because they are not obvious and the scenario depends
on them:

- **The frame anchor is the firing bearing.** A guided round steers at its target's
  `ShipFrame.worldAnchor` — production code, not a test knob — so the anchor decides which bearing a
  torpedo runs in on. An issue whose subject is a Deck 6 port hit has to anchor the ship on Deck 6,
  and a variant that needs a different bearing changes the anchor rather than the aim.
- **A blast reaches through a one-cell deck floor.** The detonation opens Deck 5's flank as well as
  Deck 6's, so the breach is a single connector cluster touching both rooms and the larger,
  slower-venting Deck 5 is its high-pressure endpoint. Suction acts on the high side, so the crew
  assertion stages someone on each side and asserts which one moves.

## Decision D4 — Variants remove one link each, and the honest limit of each is stated

The seven variants Issue #31 requires are the same shot against a ship changed in exactly one way.
Two of them carry a stated limit rather than a stronger claim:

- The frequency-matched round is **not** asserted to vent the compartment. Half its energy still
  went into the region, so it opens the flank without cutting deep enough to reach vacuum. Claiming
  the full cascade there would be claiming that frequency matching makes a shield weightless, and
  the committed energy ledger does not say that.
- The shield variants build their ship to a heavier emitter rather than wiring twenty-one of the
  shipped ones. A single emitter holds 96 watt-ticks and can never absorb a 2 000 warhead; what
  differs is the ship, not the shield code, and the recharge law, the frequency maths, and the
  impact resolution are all the shipped ones.

## Decision D5 — Two shipped defects are recorded, not worked around

The slice surfaced two behaviours of production code. Neither is fixed here, because Issue #31's
scope is the integration gate and its instruction is to file follow-up defects rather than weaken
it. Both are recorded here and both are filed, so the next contributor neither rediscovers them nor
has to guess whether anyone acted on them:

1. **`ProjectileSystem` tests the contact fuse against the round's end-of-tick position only.** A
   torpedo at its 8 m/tick cruise steps clean over a hull three metres thick without ever sampling a
   solid cell. The scenario stands its launch platform off by exactly the distance a round of that
   tuning travels before its fuse arms — derived from `ProjectileTuning`, so it moves with the
   tuning — rather than thickening the hull until the problem stops being visible. A swept
   segment test is the real fix. Filed as Issue #108.

   **Fixed** by Issue #108 ([ADR-0055](0055-live-fire-server-seats-and-the-cascade-rig.md) D4): an
   armed round's whole tick path is walked cell by cell and it detonates at the first solid cell in
   path order. The derived stand-off stays, because it is still the shortest shot the shipped tuning
   allows, but it no longer works around anything.
2. **`ShieldFieldGeometry.standard()` misclassifies any ship not centred on model `(0, 0, 0)`.** The
   default box is about the model origin; a hull whose coordinates are entirely positive normalises
   against a box it is not centred in, and a port-flank hit classifies `DORSAL`.
   `DevFixtureRig.fitShieldField` fits the box for the developer fixture and nothing fits it for a
   ship built any other way — the same defect Issue #25's live run found on a real hull. The fitting
   arithmetic wants to move out of the dev command suite and into whatever creates a shield bank.
   Filed as Issue #109.

   **Fixed.** The fitting arithmetic is now `ShieldFieldGeometry.fittedTo(BlockRegion, base)`, the
   single implementation `DevFixtureRig.fitShieldField` and `CascadeHarness.fitShieldField` each
   carried a private copy of; both methods are deleted. `ShieldSystem` fits a bank's box to the
   ship's own hull the moment a block port and a real extent both exist — on first creation, and
   again whenever `ShipBlockPort.addStructureListener` reports the hull's extent changed, so a ship
   that loses its bow does not keep classifying against the box it had when it was longer. A ship
   with no block port wired (most unit fixtures) keeps `standard()` exactly as before. No caller has
   to remember to fit one any more.

## Decision D6 — The client half rides the production hooks, and the wire lives in the transport module

A projection nobody encodes, sends, decodes, or turns into a cue is a claim about the server, not
about feedback. The slice therefore carries six connected clients through the two phases the
dedicated server uses — `ShieldFailureEffectHook` at P8 and `DecompressionReplicationCoordinator` at
P9 — into the shipped codecs and the shipped client stores.

Two consequences are load-bearing and are recorded rather than left in the test:

- **The entitlement rule moved out of the composition root.** "Which seated crew member may be told
  a compartment is venting" was expressible only inside a class needing a live `MinecraftServer`.
  It is now `DecompressionEntitlements`, a pure function of the station sessions and who is online,
  which both the dedicated-server hook and the cascade call. A rule the acceptance run restates is
  a rule the acceptance run does not test.
- **The encoding cannot live beside the cascade.** ADR-0002 forbids `voidcraft-bootstrap` the
  `net.minecraft.network` package outright, and `checkArchitectureSources` refused the first draft
  of this rig for exactly that. The codec bridge sits in the test tree of
  `voidcraft-adapter-fabric` — the module that owns both `DecompressionStatePacket` and
  `ShieldImpactPacket` — and returns `byte[]`. It defines no format: every method delegates to the
  shipped packet, so a field added to one changes the measured byte counts without the bridge
  changing.

One thing this decision did **not** cover, when it was written, was the two surfaces that had no
wire at all. Helm's and Engineering's console readouts reach a client through vanilla
`ContainerData`, so the slice asserts them against `BridgeStatusSourceImpl`, the shipped encoder
that fills those arrays — and that is still where the *console arrays* are asserted, because that is
still how a console block syncs. The role-scoped half beside them is no longer in that position:
[Issue #110](https://github.com/CrazyMan28/voidcraft-prime/issues/110) gave the alert list, each
station's own detail and the crew roster the `voidcraft:bridge_readout` channel
([ADR-0045](0045-bridge-readout-channel-and-role-scoped-console-disclosure.md)), so the slice now
decodes them from bytes, and replays that stream through the shipped client store where the reading
is one a store can hold.

The role table decides the outcome, and the outcome is worth stating because it is not the one the
issue's prose implies. `StationPermissions.standard()` grants `voidcraft:engineering` the POWER
domain only, so **Engineering receives no compartment interior** — that disclosure belongs to
`voidcraft:damage_control`. Issue #31 asks for Helm and Engineering to receive role-scoped state;
this is what role-scoped turns out to mean, and the slice asserts it rather than working around it.

## Decision D7 — What this slice does not certify

Recorded as a decision rather than a caveat, so a later record cannot cite this one for more than it
proved:

- **The live dedicated-server run exists now** (Issue #107, ADR-0055). It drives the same hull
  through a real server, from the Tactical pipeline to the vented room, and asserts it from
  `inspect` output; it has no client process, so everything in the next item still holds for it.
- **No live Minecraft client process.** Sessions, entitlement, encoding, decoding, and the client
  stores are the shipped ones, and late join, disconnect, reconnect, and an unauthorized observer are
  exercised through them — in one JVM, against the fake Ship API backend. What that leaves unproven
  is named exactly: Fabric's channel registration and its `canSend` refusal, the real
  `ClientPlayConnectionEvents` firing order, the custom-payload envelope the byte counts exclude,
  and anything a GPU does.
- **One of criterion 6's surfaces has no Voidcraft wire, and it is no longer the alert list.**
  ~~Two of criterion 6's surfaces have no wire at all.~~ Issue #110 discharged the sharper half of
  this gap and [ADR-0045](0045-bridge-readout-channel-and-role-scoped-console-disclosure.md) records
  how. The bridge alert list, Helm's and Engineering's station detail and the crew roster now travel
  on `voidcraft:bridge_readout` through the same change-only coordinator shape as the decompression
  channel, and this slice asserts them at a client's decoded bytes rather than at a projector's
  return value. Its own bounded-work claim is weaker than the decompression channel's in one named
  way: the bridge tail is measured and printed rather than asserted to be zero, because this run's
  ship-wide alert level legitimately moves twenty ticks before the end. ADR-0045 D5 records it. What remains asserted at an encoder is the *console arrays* themselves: a physical
  console is a screen fed from vanilla `ContainerData`, so `BridgeStatusSourceImpl` is where that
  path is read, and it carries no role scoping because in production the console block is the
  scoping. No screen draws the new readout yet either — that consumer is Issue #135.
- **No rendered frame or played sample.** Flash intensity, alarm volume, status key, and colour are
  captured from the shipped presentation code, driven by bytes off the shipped codec. A screenshot
  and an audio buffer are not, because `voidcraft-adapter-vs-client` is still unpopulated and a
  rendered exterior effect remains the documented absence Issue #22 recorded.
- **No absolute budget verdict.** ADR-0003 D6 reserves those for a registered `ref-server`, which
  remains unregistered. Bytes per client are now counted rather than estimated, and are checked
  against the ceilings the packets declare for themselves — a contract claim, not a budget verdict.
- **Every measurement criterion 8 and section 9 name is taken; three of them are host figures, not
  verdicts.** Allocation completed criterion 8's six nouns: a settled ship allocates roughly
  35-38 KB per tick, its rate does not grow across windows two thousand ticks apart, a breached ship
  runs about 1.26-1.31x an intact one's rate, and one client delivery costs about 1 026 bytes to
  decode. Section 9's four remaining items are Decision D8. What none of them establishes is an
  absolute budget: `ref-server` is unregistered, so "P5 is half the tick" says which phase to profile
  first and says nothing about whether it fits.
- **Section 9's list is taken a second way, across the whole flight.**
  `CascadeBudgetBenchmarkTest.capturesEveryRemainingSectionNineMeasurement` profiles every one of the
  240 six-client flight ticks through `CascadeHarness.profileStep`, which composes the tick through
  `FlightTickDriver` and a fake physics step so that P0 and P1 do real work instead of reporting
  zeros; it therefore has all eleven `TickPhase` columns rather than D8's nine, and it measures
  P3-to-fake-physics latency on that step's own read. It reports the same 188 compartment and 52
  power topology visits for the cascade, and the same gas active-set peak of three compartments and
  two connections, that D8 records. Those figures are instrument-mode observations on this host too,
  not absolute budget verdicts, for the same unregistered `ref-server` reason.
- **Superseded for the live run:** `scripts/torpedo-cascade-smoke.sh` restarts a real server twice
  after the cascade and once more in the middle of a second one, stopped while Deck 6 starboard is
  still venting through the door the second round destroyed; the next boot finishes that venting,
  keeps both breaches exactly once, and loses nothing. Doing it found a shipped defect — every hit
  after a restart was refused as a replay — fixed in ADR-0055 D5. The paragraph below stays true of
  the in-process case it describes.
- **The reload case is a reload, not a restart.** `CascadeAuthorityTest` writes the gas records out
  after the 240-tick run has finished and reinstalls them into the same live fake world. That proves
  the persistence round trip is idempotent and that nothing is applied twice. It does not restart a
  process, and it does not save at a queued-damage or queued-topology boundary, which is what
  section 8 asks for and what an interrupted mutation would actually exercise. A Codex review of the
  merged work found this described as more than it is; it is recorded here rather than left implied.
- **An allocation rate is not a leak check.** It catches work that grows; it does not catch
  retention, because a leak that appends one object per tick at a constant rate has a flat
  allocation rate and an unbounded heap. Retained heap is not measured here.
- **Two measured ratios are left open.** A single breach published 46 compartment topology versions
  against 3 power graph versions for 45 breach cells — close to one version per breach cell. And the
  decompression channel sends one packet per entitled client per tick for as long as a compartment
  is venting, because the projected pressure gradient is a double that genuinely changes every tick;
  145 of 242 ticks carried traffic. Both are bounded and both converge — the channel is silent forty
  ticks after the ship settles — so this issue cannot call either a failure, but both are the kind of
  ratio that matters at fleet scale and Issue #48's profiling campaign should look at them.

## Decision D8 — Section 9's four remaining measurements, and which of them are assertions

Issue #31's performance section asks for more than its acceptance criterion does. Four of its named
measurements had none: per-phase tick percentiles, graph work, the atmosphere active set, and
physics command latency. They are taken in `CascadeProfileBenchmarkTest`, and the decision recorded
here is *which of them are claims the suite can enforce* rather than figures it can only print.

**Two are enforced, because they restate an architectural rule rather than a budget.**

- **Graph work is the "never add an all-block-per-tick scan" invariant as a number.** A settled,
  undamaged ship consumes zero graph visits across 400 ticks, and a ship that has finished venting
  returns to zero. The breach's own 188 compartment and 52 power visits land on two flight ticks of
  240. A per-tick scan would show a floor that never reaches zero, and no timing threshold is needed
  to see it. The window is scoped to the flight deliberately: the 516 visits before it are the
  torpedo boat's index build, because the harness registers both topology systems as lifecycle
  listeners for every ship. Totalling the whole trace, as the first revision did, reported those as
  the breach's and overstated it by nearly four times.
- **Physics command latency is ADR-0002 expectation C5 as a number, asserted against P10's payload
  rather than its stamp.** `ActuatorFrame.sourceTick` is the tick argument `PropulsionSystem.publish`
  was handed, so checking it against the tick the harness passed to `step` compares a value with
  itself and would pass even if P10 published `Wrench.ZERO` for a ship P6 had solved. What is checked
  instead is that the frame carries the wrench P6 solved and P8 committed for that tick and advances
  the frame version by exactly one. A held stick reaches the bridge on the tick it was submitted. The
  nanosecond span is P3's accepted intent to P10's published frame — about 94% of the tick it rides
  in, because the tick *is* the pipeline. It is not a queueing delay and must not be read as one.

**Two are reported, because without a registered `ref-server` there is nothing to judge them
against.** The breakdown shows P5 — generation, routing, allocation, heat — taking a little under
half the tick, and P5 with P6 taking about two-thirds to three-quarters of it; an independent review
on a second container put P5 outside the range three runs on the first one produced, which is what a
nine-way split of a 40-60 microsecond tick is worth. The atmosphere active set peaks at two
connections across three compartments and settles on a floor of one.

**The breakdown's coverage is a structural claim, not a timing one.** The spans are contiguous, so
deleting a phase boundary moves its time into the phase before rather than out of the total, and the
summed figure is unchanged — comparing the sum against the whole tick cannot detect an unwrapped
phase, though the first revision of this work claimed it could. What detects it is asserting that
every phase was *opened* once per tick, with a second check that the charged nanoseconds cover at
least 99% of the profiled window to catch work running outside every span. Both are exact and
neither depends on the host's clock. The summed p50 runs 93-95% of the whole-tick p50, and that gap
is arithmetic — medians do not add — rather than anything unmeasured.

That floor is the finding worth carrying forward. **A breached ship never returns to an empty awake
set, and a test asserting that it did would be asserting a bug.**
`CompartmentAtmosphereSystem.movedGas` keeps a vacuum connection awake while its room still holds
gas, and life support keeps feeding a compartment that is open to space, so the connection is awake
because it is still working. The property that matters is that the floor is a constant bounded by
the ship's apertures rather than by the 45 cells the warhead removed, and that is what is asserted.

**This profiler's phase division is the harness's nine, not `TickPhase`'s eleven.** `CascadeHarness.step`
reconciles no lifecycle transitions in a phase of its own, ingests no physics results, and persists
nothing, so naming P0, P1, and P9's save half here would have reported columns of zeros as though
they had been measured. `CascadeHarness.profileStep` is the other composition — it drives P0 and P1
through `FlightTickDriver` and a fake physics step, so it names all eleven and its P0 and P1 columns
carry work rather than zeros. P8 is one phase although the harness commits
twice — the commits, then the classification of the cells they dirtied — because both are P8 work
and splitting them would invent a phase the architecture does not have.

## Decision D9 — The acceptance gate exercises the decisions production makes, and proves it

Issue #121, after an independent Codex review found the two unlisted stand-ins D1 now records.

**The lock is composed, not simulated.** `CascadeHarness` builds `KnowledgeLedger`, `SensorSuiteIndex`,
`SensorSweep`, `TargetSolutionService`, `TargetDesignationRegistry`, `LockRegistry`, `LockSystem`,
and `KnowledgeLockQualityProvider` with the tunings `VoidcraftBootstrap` composes, and drives them at
the phase it drives them: P7, after P5 has settled every array's power and every shield bank and P6
has bound their frames, before anything resolves a launch or steers a round. The torpedo boat carries
its own survey array on
its own generator and conduit, so `SensorPowerPort.ofAllocation` has real delivered watts to read,
and the boat's own tactical seat earns the shot through detection, a firing solution the production
service resolves, a designation into the registry `TargetSelectionHandler` writes to, and
acquisition against `LockTuning.DEFAULT`.

**The geometry had been hiding the substitution, and that is the part worth recording.** The canonical
run stands the boat on the exact bearing of the aim cell, which the record has always said was
deliberate — a round that coasts still flies a straight line into the flank. The consequence nobody
had drawn is that *guidance decided nothing in the canonical shot*: with the turn budget scaled by
quality, a round at `LockQuality.NONE` cannot turn, and a round that need not turn arrives anyway. A
constant-quality stand-in and the production provider therefore produced the identical impact cell,
which is exactly why sixty-one cases and three rounds of review did not notice one had been
substituted for the other.

So the entitlement case is fired from off the bearing, displaced by
`CascadeHarness.clearOfFieldOffsetMetres` — derived from the hull the fixture built and the standoff
`fitShieldField` fitted, rather than chosen, so it keeps meaning "outside the field" when a deck is
added. A crewed boat's round turns onto the hull; the identical shot from a boat with nobody at its
console flies past and commits nothing. The canonical run keeps its bearing and its assertions, and
now also earns its lock before firing.

**And composing it found a defect in shipped sensor code, recorded rather than worked around.**
(Fixed since, by #174 — see the closing note below. This paragraph describes the defect as it
stood.) `SensorSweep.estimateOf` quantised a believed position with `Math.floor` rather than by
rounding, so every belief was short on every axis at once — biased toward the world origin rather than
displaced in a direction that carries no information. At this stand-off the quantum is 1.59 m and
the boat, holding a full-confidence analysis, believes a hull at `(2000, 80, 2000)` is at
`(1998.67, 79.50, 1998.67)`. The round it guides lands one cell aft of one guided by the truth, so
the blast that used to be centred on `IMPACT_ARMOUR_CELL` is now centred one cell aft of it. Every
assertion about the chain still holds — the warhead's blast radius is four cells — and **two**
existing cases moved, not the one a draft of this record claimed. `TRUNK_TOP_CELL` survived the old
footprint and does not survive this one, and two cases named it: the alternate-route variant
asserted the aft run shared its network, and `TorpedoCascadeIntegrationTest` asserted the aft run
did *not*. The second is the one worth recording, because it stayed green: `networkOf` answers empty
for a destroyed cell, so `assertNotEquals(empty, aft)` passed because one side had been blown up
rather than because the graph had split — the same green for the opposite reason, and invisible to
anything but a reader. Review found it. Both now name Deck 1's generation, five decks below any
blast, and both assert that each side is on a network before comparing them, so an absence can no
longer stand in for a split. Filed as #174, the way D5 files #108 and #109; it compounds with #108, whose
point-sampled fuse is the reason the boat stands 159 m off and the quantum is 1.59 m at all.

**#174 is closed, and the footprint moved back.** Both quantisers on that path — the sweep's own
and `TruthReduction`'s coarser disclosure grid, which nobody had looked at — now take the nearest
grid line rather than the one below it. The boat believes a hull at `(2000, 80, 2000)` is at
`(2000.260, 79.502, 2000.260)` where it believed `(1998.669, 79.502, 1998.669)`, and the blast is
centred on `IMPACT_ARMOUR_CELL` again. No cascade geometry was touched: the two cases above still
name Deck 1's generation, which is the right thing to assert wherever the blast lands, and all 67
cases are green on either quantiser. ADR-0031 Decision D3 states the guarantees;
[`verification/issue-174-sensor-reduction-bias`](../../verification/issue-174-sensor-reduction-bias/README.md)
has the measurements.

**And composing it found a second defect, this time in the fixture's own boat.** The harness stepped
the boat's reactor in P5 but committed thermal for the target only, where production's P8 loop
commits it for every active ship. `ReactorThermalSystem.step` clears its queued trips and damage at
the top of each call, so everything the boat queued was discarded unexecuted. What it was queueing
was unprotected-overload damage: `OverloadMath.networkRating` is `conduitCount * 32`, the boat's
three conduits rated its run at 96 W, and its survey array draws 180, so the boat's own trunk was
permanently overloaded on every tick of every cascade run. The plant had never been made adequate —
`upratePlant` raises what the generator may produce and says nothing about what the trunk may carry
— and the consequence was being dropped rather than met. Both halves are fixed: the commit is
restored, and the boat's run is six conduits rather than three, which rates it at 192 W. Review
found this by adding the missing commit and watching D8's bounded-work assertion go red, which is
the sharpest available demonstration that the assertion is load-bearing.

**The gate asserts the refusal, not the type.** `CascadeCompositionTest` asks the composed provider
and the removed lookalike the same question about the same hull on the same tick and asserts they
disagree; asks the configured policy to refuse a hull claimed by somebody else, through the same
server claim file
a live operator reloads; and takes the boat's generator out of the world to show the sweep is reading
delivered watts rather than assuming every array runs. A type check would pass the moment somebody
writes a second lookalike. These do not — and the lock question is put to the provider instance
`ProjectileSystem` was constructed with rather than to a second reference that happens to agree with
it, because a draft read the harness's own field and review showed that reinstating the stand-in in
the constructor left four of the five cases green. Seeded today: the constant-quality stand-in fails
four of five, and an allow-all policy fails the protection case.

## Decision D10 — The approved vertical-slice budgets are the relative ones the gate enforces

Acceptance criterion 8 asks for measurements that "satisfy approved vertical-slice budgets", and
ADR-0003 D6 reserves absolute budgets for a registered `ref-server` that does not exist. On
2026-09-25 the repository owner approved, as Issue #31's vertical-slice budgets, the relative and
structural budgets this gate already asserts on every build, and moved the absolute half to
[Issue #234](https://github.com/CrazyMan28/voidcraft-prime/issues/234):

| Budget | Asserted by |
|---|---|
| A settled ship does zero compartment and zero power graph work, and returns to zero after a breach | `CascadeProfileBenchmarkTest` (graph work) |
| The cascade converges in under 64 ticks, and a settled ship's topology and power versions do not drift over 200 idle ticks | `CascadeBudgetBenchmarkTest` |
| Peak power topology visits in any tick stay within the tier-S sync-visit budget | `CascadeBudgetBenchmarkTest` |
| A Helm command reaches the physics bridge on the tick it was submitted: every frame carries the wrench committed for its own tick, and no frame is read older than its source tick | `CascadeProfileBenchmarkTest` (same-tick wrench), `CascadeBudgetBenchmarkTest` (frame age 0) |
| No packet exceeds the ceiling its own contract declares; the channels go silent when the ship stops changing; bytes scale with entitlement and an observer gets one impact packet | `CascadeNetworkBudgetTest` |
| All six bridge roles crewed at once stay inside ADR-0003's per-observer tick ceiling | `CascadeNetworkBudgetTest` |
| A settled ship's allocation rate does not grow (ratio < 2.0 over 2 000 ticks); a vented ship stays within 2.0x an intact one; one client delivery allocates on the scale of its packet | `CascadeAllocationBenchmarkTest` |

These are verdicts, not host figures: each one fails the build when it stops holding. The phase
timings stay instrument-mode observations until Issue #234 has a host to judge them on.

**Two records in this file had drifted before this issue touched it, corrected here rather than
quietly.** Measured on the unmodified base commit `e0920af`, the canonical breach is 25 cells, 26
topology versions and 1 power version, and 107 compartment and 54 power graph visits — not the 45 /
46 / 3 and 188 / 52 D7 and D8 quote. Issues #134 (stronger plating) and #174 (rounding) moved the
footprint after those figures were written. ADR-0055's changes leave all five unchanged.
