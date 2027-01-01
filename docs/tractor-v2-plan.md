# Tractor beam v2: the plan

Status: approved by the owner on 30 December 2026 before it was written ("I'm pre-okaying it"). Where a question below
is marked as the owner's, the recommended answer stands until he says otherwise.

It has two halves. The first is the logic, planned and built by Opus 5.5. The second is the picture and the sound,
planned and built by Opus 5.6. The specification both follow is `TRACTOR_LOGIC.md` of the handoff; where that and the
master plan differ, the specification wins. Where the two halves differ, the logic half wins.

## Tractor beam v2: the logic half of the plan

Written by Opus 5.5 on 2026-12-30 against `develop` 0e26635ac (checkout `voidcraft-tractor`, branch `claude/tractor-v2`,
nothing changed in it). Opus 5.6 writes the picture half (models, shaders, sounds, camera moves, how the console
looks) and joins both into `docs/tractor-v2-plan.md`. Where this half says "Opus 5.6 draws it", the logic here only
says what data it gets.

### For the owner: the short version

**What changes for a player.** A tractor emitter stops being a switch. It has to open up (boot) and charge before it
fires: 3 seconds on a standard emitter, from cold. After a beam snaps the emitter stays warm for 5 seconds and can
grab the same ship again at once. You can arm emitters before a fight so they only need the 1.2 s charge. Several
emitters on one ship work as a team (a "group") for each target. The ship picks which ones to use and how many,
calls in help when the target pulls hard, and brings all the beams back on the same tick after a snap. It also swaps
out hot emitters so nothing trips. That team moment is what the Tow line film shows.

**The movie.** `/voidcraftdev scenario tractor towline` (or `pushoff`, `bringin`) builds the real Cosco and the real
Strake (or Halcyon) and plays the story with the real tractor rules. The Strake's engine relights, the beam snaps, both
beams come back together. Press `=` and the camera shows it shot by shot, as the warp movie does today. The
camera follows what the game actually did, so if the beam snaps half a second early the shots move with it.

**What I need you to decide.** Five questions, each with my recommendation (section 8.2):

1. In the film, emitter 2 stays closed until the snap. The written rule says a spare emitter should always wait
   open. I recommend opening a spare only when the target can fight back, which matches the film.
2. In the films the reel-in, the push and the docking run 3 to 6 times faster than the game does. I recommend the
   movie runs at the game's real speed. It gets longer, about 80 s instead of 69 s for Tow line.
3. The Cosco dropping out of warp in the movie. I recommend this is a look only for now, so the warp drive is not
   run. A real warp of the Cosco is slow and has an open bug.
4. Pressing `=` when nothing is happening. I recommend a small picker (Tow line, Push off, Bringing her in) for
   operators when developer commands are on. Everyone else gets "nothing to watch".
5. Auto catch on someone else's ship. I recommend v1 catches only your own ships. Asking another crew for consent
   needs its own screen.

Your six earlier defaults (READY yes, 1.8 + 1.2 s, warm 5 s with one per 10 s, auto re-latch on except PUSH, trip
lockout 300, draws 5/25/25%) are used as written. Each is one line in `TractorTuning`.

**What this costs.** Every engage gets slower, so the existing Tow, Capture and Fleet scenarios and about 25 test
classes need updating. That work is planned (section 10). Nothing is built until you OK this plan.

---

### 0. What is there today, in one table

| Thing | Today (develop 0e26635ac) | File |
|---|---|---|
| Engage | P3 stores a `Pending`; P7 walks the line and latches the **same tick** (or next if the 8 walks a tick are spent); force ramps 20 ticks | `TractorSystem.requestMode` / `resolveEngage` / `commit` |
| Per-emitter state | `EmitterState` (pending, linkId, heat, tripped, demand/served, lastFault); an idle cold emitter holds **no** state | `TractorSystem.EmitterState` |
| Trip lockout | Trip at 900, refuses until heat < **600** (the spec says there is none; there is) | `TractorPowerHeatMath.tripped` |
| Power | `40 + 200·s·(0.5+0.5·L/R)` W × class multiplier, reserved per tick only while engaged/engaging | `TractorPowerHeatMath.demandWatts`, `PowerAllocationSystem` (tractor loop ~line 799) |
| Several beams on one target | Each link is its own spring with its own load integral, so two beams give twice the stiffness and twice the cap | `TractorSystem.solveLink` |
| Link caps | 8 per ship, 128 per server; 64 emitters per master order | `TractorBehaviour.DEFAULT`, `TractorSystem.MAXIMUM_EMITTERS_PER_ORDER` |
| Persisted | strength, heat (quantised 10), tripped, tow length (schema 2); **links never persist** | `TractorEmitterExtension`, `TractorEmitterExtensionCodec` |
| Wire | `voidcraft:tractor_beam`, unversioned, ≤ **4** beams/ship, 59 B/beam; Operations readiness rows ≤ **6** (readiness codec v5) | `TractorBeamPacket`, `TractorBeamStyle.MAX_BEAMS_PER_SHIP`, `TacticalReadinessProjection.MAXIMUM_TRACTORS` |
| Who engages | Only station commands: `tractor.set_mode`, `tractor.set_mode_all`, `tractor.select_target`/`release_target`, `set_strength`, `set_length`. Callers: Operations (`OperationsMasterButtons`), Tactical (`TacticalTractorButtons`), `TractorPresets`, Lumen (`ConsoleTools` tractor tools, emitter 1..8), automation (`AutomationActionKind.TRACTOR_RELEASE`), dev commands (`DevStationCommands`), scenarios (Tow, Capture via `ScriptedCrew`) | as named |
| The `=` key | `WarpCamera` registers it: outside view of a **live** warp with the Movie's shots (`WarpShots`), `0`/`-` change angle; "nothing to watch" otherwise. The "warp movie" is `WarpScenario` (`scenario warp|transwarp|riptide [watch] [n]`) + that camera | `WarpCamera`, `WarpCameraKeeper`, `WarpScenario` |
| The Cosco's emitters | Four **standard** (1.5 MN, 96 m): two at the saucer bow (±32, facing forward — exactly the film's E1/E2 at x −31.5/+32.5), two beside the stern bay (facing astern). No dock point registered | `LayoutExterior.heavyMounts`, `bayTractors`, `docs/uss-cosco.md` |
| The real Strake | 10,729 t (the film uses 1.6 kt), 8 main engines × 2.5 MN = 20 MN | `docs/uss-strake.md`, `StrakeHull.mainEngines` |

Baseline, run before planning (section 9 has the command): 8 tractor classes, **77 tests, 0 failures**.

---

### 1. The per-emitter state machine

#### 1.1 Where it lives (pure first, like the warp)

The warp's pattern is followed exactly: a **pure** machine (record + facts in, record + effects out, no clock, no
engine), with the system doing the I/O.

| New / changed | Module, class | What |
|---|---|---|
| new | `voidcraft-model` `tractor/TractorEmitterPhase` | `OFFLINE, COLD, BOOTING, READY, CHARGING, LATCHING, HOLDING, WARM, CLOSING, TRIPPED, NO_POWER` (11 values, 4 bits on the wire) |
| new | `voidcraft-model` `tractor/TractorCycleTiming` | per-grade record: `bootTicks, chargeTicks, quickTicks, closingTicks, reachTicks` |
| changed | `voidcraft-model` `tractor/TractorTuning` | static `*_CYCLE` constants per grade + `TractorCycleTiming cycle()`; static `TractorTuning.V2` record of shared numbers (below). The record's canonical constructor is **not** changed, so its five `new TractorTuning(...)` sites stay |
| new | `voidcraft-model` `tractor/TractorEmitterRecord` | immutable: `phase, phaseStartTick, phaseTicks, quick, target (Optional<ShipKey>), mode, armed, warmTarget, warmMode, warmUntilTick, lastWarmReLatchTick, lastAutoReLatchTick, lastOverstrain (ShipKey,tick), cantHoldTarget, heat, syncHold` |
| new | `voidcraft-domain` `tractor/TractorEmitterMachine` | `Step command(TractorEmitterRecord r, TractorEmitterOrder o, TractorEmitterFacts f, long tick)`, `Step tick(TractorEmitterRecord r, TractorEmitterFacts f, long tick)`, `Step linkEnded(TractorEmitterRecord r, TractorFaultCode code, TractorEmitterFacts f, long tick)`; `record Step(TractorEmitterRecord record, List<TractorEmitterEffect> effects)` |
| new | `voidcraft-domain` `tractor/TractorEmitterFacts` | the tick's facts: `operating` (component state or absent), `switchedOff`, `servedPermille`, `aim` (`AimCheck`: inCone, inRange, sightTick, sightClear), `shipHoldsTarget`, `targetLostWithin5s`, `forceFraction`, `group` (lead/standby/called role, `syncGo`), `settings` (stayArmed, autoReLatch) |
| new | `voidcraft-domain` `tractor/TractorEmitterEffect` | sealed: `Fire(target, mode, warm)`, `EndLink(code)`, `Event(TractorGroupEvent.Kind)`, `Draw(int permilleOfFull)` |
| changed | `TractorSystem.EmitterState` | gains `TractorEmitterRecord machine`; `Pending` becomes the *order* handed to `command` |

Shared numbers in `TractorTuning.V2` (each one line; **(o)** = owner to confirm):

| Name | Default | |
|---|---|---|
| `warmTicks` | 100 (5 s) **(o)** | warm window |
| `warmReLatchEveryTicks` | 200 (10 s) **(o)** | one warm re-latch per emitter per 10 s |
| `quickWindowTicks` | 100 | "lost in the last 5 s" for quick start |
| `tripResetHeat` | 300 **(o)** | TRIPPED → COLD |
| `drawPermille` | COLD 50, BOOTING 500, READY 250, CHARGING 1000, WARM 250, CLOSING 250, TRIPPED 0, NO_POWER 0, OFFLINE 0 **(o)** | of `demandWatts(tuning, 1000, range)`: standard 12/120/60/240/60/60 W |
| `chargingHeatPerTick` | 5 | READY and WARM: heat held, no cooling |
| `autoReLatchModes` | HOLD, PULL, TOW, DOCK **(o)** | not PUSH |
| `cantHoldTicks` | 200 | second strain-out inside 10 s |
| `syncWaitTicks` | 20 (1 s), counted **from when help was called** (see 8.1 a) | |
| `groupCallStrain` | 10 of 20 | |
| `groupHeadroom` | 0.80 | ask ≤ 80% of combined cap |
| `maxLinksPerTarget` | 6 | |
| `standbysPerGroup` | 1 | |
| `standbyStaggerTicks` | 3 (0.15 s) | |
| `rotateHeat` | 600; `rotateOverlapTicks` 20 | |
| `antiCascadeTicks` | 10; `antiCascadeStrainFactor` 0.5 | |
| `aimCacheTicks` | 5 | standby cone/range/sight cache |

Grade table (ticks): LIGHT boot 24, charge 16, quick 14 · STANDARD 36/24/20 · CAPITAL 48/32/26 · SUPERCAPITAL 60/40/32 ·
STRATEGIC 72/48/40. `closingTicks` 24 for all. `reachTicks` 8 for all (see 8.1 o).

#### 1.2 Where each step happens in the tick

Today's phases are kept; nothing new runs off the game thread.

| Phase | Today | v2 adds |
|---|---|---|
| **P3** | station handlers store orders; `declareDemand`; `bind` | orders go to `TractorEmitterMachine.command` (validation only, staged); `declareDemand` reserves `drawPermille[phase] × full − standby` per *tracked* emitter. HOLDING/LATCHING keep today's formula |
| **P5** | power allocation | `PowerAllocationSystem`'s tractor loop becomes a **continuous attached load**: every operational emitter attaches `TractorTypes.standbyWatts(record)` (COLD 5%) + its transient, like sensors and hull cameras already do. An idle COLD emitter still holds **no** `EmitterState` (the scale rule) |
| **P6** | `solve`: springs, strain, heat, POWER_LOST staging | (1) links solved with the group's **share** (2.4); (2) `TractorGroupBook.plan(tick)`: one update per group; (3) `advanceEmitters(tick)`: `machine.tick` for each tracked emitter: phase timers, heat by phase, power fault, trip. Breaks and fires are **staged** |
| **P7** | `resolve`: pending engages + line re-checks within 8 walks/tick | walks in this order: forced (damage) re-checks → **acquisition** walks for new engages (boresight finds the hull here) → **fire-due** sight checks whose cache is older than 5 ticks → standby sight refresh → held-link rotation. A fire never needs a walk on its own tick: it uses a sight check ≤ 5 ticks old |
| **P8** | `commit`: latches, breaks, heat writeback, hooks, journal | `Fire` effects become links. A group's sync latch is applied as **one** batch in this P8, so every called member has the same `latchedAt` tick. Then ends, transitions, writeback, link hooks, **group hooks**, journal |

#### 1.3 Every transition of the spec's table, and where it is decided

| From → To | Trigger | Decided in | Notes |
|---|---|---|---|
| OFFLINE → COLD | operational again, switched on, power back | P6 `tick` | OFFLINE for an untracked emitter is **derived at read time** (component INOPERATIVE/DESTROYED, `switchedOff`, or standby served 0) |
| COLD → BOOTING | engage order or Arm | P3 `command` (P7 acquisition must succeed first for an engage) | the acquisition walk names the target; shield/protection refusals stay **instant**, as `TowScenario`'s "port beam REFUSED TARGET_SHIELDED" needs |
| BOOTING → CHARGING / READY | `bootTicks` done; target or Arm only | P6 | |
| READY → CHARGING | engage | P3 | charge = `chargeTicks`, or `quickTicks` when the ship holds/just lost the target (8.1 c) |
| CHARGING → LATCHING | charge done, `aim` ok (cone, range, sight ≤ 5 ticks), group says go | P6 stages `Fire`, P8 latches | with a group: held at full charge (`syncHold`) until the group says go |
| CHARGING → READY / CLOSING | OUT_OF_ARC, OUT_OF_RANGE, LINE_OCCLUDED, cancel; charge lost | P6/P7 | READY if armed or Stay armed, else **CLOSING** (8.1 b) |
| LATCHING → HOLDING | `reachTicks` + 20-tick ramp done | P6 | link exists from the fire tick; the force ramp starts after the beam reaches (`reachTicks`) |
| HOLDING → HOLDING | mode change | P3 | no charge, as today's `changeMode` |
| HOLDING → WARM | OVERSTRAINED, OUT_OF_ARC, OUT_OF_RANGE, LINE_OCCLUDED, ATTACHMENT_LOST, PUSHED_CLEAR, crew release | P8 `linkEnded` | `warmTarget` and `warmMode` remembered |
| HOLDING → TRIPPED | heat ≥ 900 | P6 | link ends EMITTER_OVERHEATED, no warm window |
| HOLDING → NO_POWER | under 25% for 20 ticks | P6 | link ends POWER_LOST, no warm window |
| WARM → LATCHING | same target, inside the window, warm re-latch allowed | P3 (crew) / P6 (auto) | strain reset to 0, heat carried |
| WARM → CHARGING (quick) | other target; or a 2nd re-latch inside 10 s | P3 | |
| WARM → READY / CLOSING | window over | P6 | READY if Stay armed |
| CLOSING → COLD | `closingTicks` | P6 | an engage while closing → BOOTING with progress `1 − closingProgress` |
| TRIPPED → COLD | heat ≤ 300 | P6 | |
| NO_POWER → COLD | standby served ≥ 25% for 20 ticks | P6 | NO_POWER declares the standby probe so served can be measured (8.1 t) |
| any → OFFLINE | destroyed, disabled, switched off | `onComponentEvent` / P3 | ends the link as today |

#### 1.4 Saved and restored

* `TractorEmitterExtension` schema **3** = schema 2 + one `int flags`: bit 0 `stayArmed`, bits 1–2 `autoReLatch`
  (DEFAULT / ON / OFF; DEFAULT means "by mode"), bit 3 `switchedOff`. `TractorEmitterExtensionCodec` reads 1, 2 and
  3 and writes 3; v1/v2 read as flags 0 (defaults).
* Phases are **not** saved, as links are not today: a restart releases every beam (ADR-0072). On load an emitter is
  COLD. If it was tripped with heat ≥ 300 it is TRIPPED, and if switched off it is OFFLINE. Armed, READY and WARM
  are lost, the same way a restart retires locks.
* **Old saves.** A save tripped with heat in 300–599 is still tripped and now cools on to 300. A save tripped below
  300 loads untripped, which is looser than today's 600 by design. Both cases are tested.
* Ship-level settings (auto level, auto-catch list) go in `TractorShipSettingsStore` at
  `<world>/voidcraft/tractor/ship-<key>.dat`, written the way `ShipAutomationStore` writes (Windows-safe directory
  force, per the owner's OS rule). There is a Windows test for it.

#### 1.5 Every present caller that expects an engage to latch at once

| Caller | Today | v2 |
|---|---|---|
| `TowScenario` | waits for the link, HOLD timeout 200 ticks | 60-tick cold start fits; the shield refusal is still instant (acquisition walk). Beat text unchanged |
| `CaptureScenario` (capital beam catches a *running* corvette) | instant latch | a 4 s capital cold start would lose her. The capturer **arms in setup** (READY), so only the 1.6 s charge is left. `CaptureScenarioIntegrationTest` updated |
| `scenario fleet`, ENGAGE ALL, crew framework | do not tractor (checked) | none |
| Operations master keys `tractor.set_mode_all` | every emitter in position latches | at **Manual** the same as today, through the machine. At **Auto group** (the new default) it becomes the group engage on the seat's designation |
| Lumen `tractor_mode` | per emitter, T1..T8 | unchanged, plus 1..12; with no emitter its `mode` choice is a group key (section 6) |
| Automation `TRACTOR_RELEASE` | `set_mode_all RELEASE` | = Release all: groups dissolve, every emitter goes WARM then closes |
| Docking (`HangarService`, ADR-0076 recover) | DOCK latch then lead | the DOCK cold start adds 3 s to a recovery; `HangarServiceTest` timing updated |
| TOW (`TractorTetherMath`) | per link | unchanged per link; the share applies (2.4) |
| Dev `tractor` commands, `block-built-tractor-smoke.sh` | assert latch next tick | the smoke waits on `inspect tractor` phase HOLDING; times printed |
| ~25 test classes (list in 9.3) | assume instant latch | `TractorWorld.engageAndHold(...)` helper advances the cold start and **asserts** its length, so each old test also checks the new timing |

---

### 2. Warm re-latch, quick start, auto re-latch, auto assist, "Can't hold her"

| Rule | Implementation (in `TractorEmitterMachine` unless named) |
|---|---|
| **Warm re-latch** | `command(ENGAGE same target)` or auto, phase WARM, `tick < warmUntil`, `tick − lastWarmReLatch ≥ 200`: → LATCHING at once, strain 0, heat kept. A second one inside 10 s → CHARGING with `quick = true` |
| **No warm window** | `linkEnded` with POWER_LOST → NO_POWER; EMITTER_OVERHEATED → TRIPPED; EMITTER_OFFLINE/DESTROYED → OFFLINE; a different target clears `warmTarget` |
| **Quick start** | charge length = `quickTicks` when `facts.shipHoldsTarget` (any link of this ship on it) or `facts.targetLostWithin5s` (`TractorSystem` keeps a small per-ship `lostAt` map: target → tick, pruned after 100 ticks). From COLD it is one `quickTicks` CHARGING phase (no separate BOOTING). The client opens the model in the first 0.9 s, as the film does |
| **Auto re-latch** | effective switch = stored ON/OFF, or DEFAULT → `mode ∈ autoReLatchModes`. Fires only after the emitter's **own** link ended as OVERSTRAINED, OUT_OF_ARC, OUT_OF_RANGE, LINE_OCCLUDED or ATTACHMENT_LOST, still WARM, target back in cone and range (cached aim, then a sight walk), target not shielded, protected or gone. Limit: one per 10 s per emitter (`lastAutoReLatchTick`) |
| **Who does it** | at **Manual**, the emitter itself. At **Auto group**, the group does it (section 3): the warm lead waits for the called helpers and they all fire together. If the group can call nobody, the lead re-latches at once |
| **Auto assist** (Manual) | when an auto re-latch fires, `TractorSystem.assist(...)` picks **one** other emitter on the ship (COLD/READY/WARM, aim ok, in no other group, best by the group ranking) and gives it a quick-start engage. `TractorViews.Emitter.assistedBy` names it ("T2 came in") |
| **Can't hold her** | `lastOverstrain` per (emitter, target). A second OVERSTRAINED inside 200 ticks sets `cantHoldTarget`: auto re-latch is off for that target until the crew engages it by hand. In a group it is the **group** flag: no more call-ins or re-latches, members close, the group row says "Can't hold her" and the event is `RELEASE` with reason `CANT_HOLD` |

---

### 3. Tractor groups, for any number of emitters

#### 3.1 Classes

| Class (domain `tractor/`) | Signature / job |
|---|---|
| `TractorAutoLevel` (model) | `MANUAL, AUTO_GROUP, AUTO_CATCH`; default AUTO_GROUP |
| `TractorGroup` | one per (source ship, target ship): `id (short)`, `mode`, `lead`, `linked`, `standbys`, `called`, `callTick`, `syncDeadline`, `antiCascadeUntil`, `rotation (hot, incoming, overlapUntil)`, `cantHold`, `needNewtons`, `capNewtons` |
| `TractorGroupBook` | owns groups; `plan(long tick)` once per tick per group; `orders()` → machine orders for its members; `views(ShipKey)` |
| `TractorGroupPlanner` (pure, unit-tested) | `List<Candidate> rank(List<Candidate>)`, `int linkedCount(double need, double[] capsRanked, double headroom, int max)`, `double[] shares(double[] caps)` |
| `TractorTargetThrustPort` | `double thrustNewtons(ShipKey)`: the target's last published actuator thrust, server-only (never replicated). It reads `PropulsionSystem`'s published frame through a port, so tractor code still names no VS type |
| `TractorAutoCatch` | per ship list `(ShipKey, mode)`; checks each listed ship that is loaded, at most 1 per tick per ship |

There is always a group per held target, even at **Manual**, so load sharing and strain are always correct. Only the
automatic actions (picking, call-in, rotation, sync) depend on the level.

#### 3.2 Picking, counting, sharing

* **Eligible:** not OFFLINE/TRIPPED/NO_POWER, aim ok (45° engage cone, range, sight), not in another group.
  Cone and range are maths; sight is the budgeted walk, cached for 5 ticks for standbys.
* **Rank:** WARM on this target → READY → COLD, then the shortest distance to the target, then the lowest heat, then
  component key (stable).
* **Need:** `max(Σ unclamped ask of the group's links this tick, thrustNewtons(target))`. Before any link exists the
  need is 0, so only the lead goes.
* **Linked count:** the smallest n with `need ≤ 0.8 × Σ_{top n} cap_i` (cap_i = `forceCap` with strength, served,
  health and falloff), clamped to `[1, min(eligible, 6)]`.
* **Share** (built 31 December 2026, ADR-0072's amendment): the links of one (source, target, mode) are solved once
  against the group's caps, `Σ min(cap_i, accelerationCap_i)` (ramped) for the force and `Σ fullCap_i` for the
  strain, through overloads of `TractorSpringMath.solve`, `TractorTetherMath.solve` and `TractorDockMath.solve` that
  take the acceleration cap; each link pulls `share_i = min(cap_i, accelerationCap_i) / Σ` of the result. The shares
  add to 1 and the caps add up, so the group pulls like one beam of N beams' strength, with one beam's stiffness:
  before, two beams doubled the stiffness. Stability is proved by `TractorGroupCapStabilityTest` (1 to 6 beams, 1 t to
  100 t, 0.05 to 0.5 s steps), the pull by `TractorGroupPullTest` against the code before the rule.
* **Strain per link** is the group's: `overload = ask / Σ fullCap − 1`, the same for every link. A joining link is
  aligned with the holding ones (same error, same load integral). When a link breaks the others are re-solved
  without it in the **same** pass; when the group strains out one link goes (least full cap, then latest latch, then
  highest id) and the rest get the anti-cascade grace in that pass.

#### 3.3 One starts, breaks, then all lock together

1. The order (target + mode) creates the group. The lead alone boots and charges if n = 1.
2. **Standbys:** with a free emitter, 1 standby boots in the background (stagger 3 ticks per standby) and waits in
   READY. *Owner question 1:* I recommend booting the standby only when the target can fight, meaning thrust > 0
   or ask ≥ 50% of the linked cap. That keeps the film exact. The spec's "always" is one switch away.
3. **Call-in:** at strain ≥ 10 on any link, or when `need > 0.8 × linked cap`, the group calls as many as the new
   n needs (READY standbys first). Called emitters start a charge together; the ship holds the target, so each is a
   quick charge.
4. **Lead snaps first:** WARM, `syncHold`. It does **not** re-latch on its own while helpers are coming.
5. **Sync latch:** every called member that finishes its charge is held at full charge (100% draw, +5 heat a tick)
   until all are due, then the group stages `Fire` for all of them and P8 latches them as one batch on **one tick**
   (`SYNC_LATCH`). The wait is capped at 20 ticks after the *last member was called*, and never runs past the warm
   lead's window. At the cap, the due ones fire and the rest fire when they are due (no sync).
6. **Heat rotation:** a linked member past 600 with an eligible standby → the standby quick-charges and latches →
   both hold 20 ticks (the share is split over both) → the hot one is released as `HANDOVER` → WARM, then it cools
   while closing.
7. **No cascade:** when a link breaks, the group's other links get `antiCascadeStrainFactor` 0.5 on their strain
   gain for 10 ticks.
8. **Limits:** ≤ 6 links per target. `maxLinksPerShip` goes **8 → 12** and stays per-ship, so 10 emitters on 3
   targets fit. `maxLinksServer` stays 128.
9. **Manual:** the crew engages emitters one by one (`tractor.set_mode`). Nothing automatic happens except auto
   re-latch and assist.
10. **Auto catch:** the crew lists ships with a mode (DOCK for shuttles, PULL for pods). At AUTO_CATCH, a listed
    ship that is in cone and range, not shielded, protected or gone, and passes consent gets a group engage. The
    consent check is new, `TractorCatchConsent.allowed(source, target)`. v1 allows only a ship of the **same owner
    or crew** (ADR-0160 record), or a scenario ship of the same scenario. Every other ship is refused as
    `CATCH_CONSENT`, a new `TractorFaultCode` value (*owner question 5*). It never catches a ship that is not on the
    list.

---

### 4. Power and heat per state (standard 240 W full)

| Phase | Draw | Heat per tick | Who declares |
|---|---|---|---|
| OFFLINE | 0 | −3 | — |
| COLD | 12 W (5%) | −3 | continuous attached load in `PowerAllocationSystem` (no state) |
| BOOTING | 120 W | −3 | `declareDemand` (transient 108 + standby 12) |
| READY | 60 W | held | " |
| CHARGING (and held at full charge) | 240 W | +5 | " |
| LATCHING / HOLDING | today's formula | +10 × force fraction − cooling; cooling 3, rising from 3 at 600 heat to just under 6 at 800, 3 again from 800 (31 December: an ordinary load settles below 800) | " |
| WARM | 60 W | held | " |
| CLOSING | 60 W | −3 | " |
| TRIPPED | 0 | −3, locked until 300 | — |
| NO_POWER | 0 (standby probe only) | −3 | — |

Other grades scale by `powerMultiplierPermille`, as today. Under 25% served for 20 ticks in BOOTING/READY/CHARGING/
WARM → NO_POWER, the same POWER_LOST rule as today. Damage past 800 heat stays as today (one health point a tick,
committed in P8).

---

### 5. The wire

| Channel / codec | Content | Size | Version |
|---|---|---|---|
| **new** `voidcraft:tractor_emitters` (`contract/tractor/TractorEmitterStateCodec`, `adapter/fabric/tractor/TractorPackets`) | per source ship: `engineId long`, `rosterRevision short`, then **2 bytes per emitter in slot order, for every emitter**. Byte 0: phase (4 bits) + `quick`, `strainAmber`, `assist`, `group-lead` flags. Byte 1: remaining ticks ÷ 2 for timed phases (≤ 510 ticks), otherwise heat ÷ 4. The client works out the progress from the phase, its length and the remaining ticks, so the bar is smooth without a packet every tick | 11 + 2N B | 1 |
| **new** `voidcraft:tractor_roster` | when a ship's emitter set changes or a player first sees her: per emitter its cell (3 shorts), facing, grade | 8 B/emitter | 1 |
| `voidcraft:tractor_beam` | now **versioned** (leading byte 2), `MAX_BEAMS_PER_SHIP` 4 → **12**, +1 byte `groupId` per beam (59 → 60 B), so the client can merge far beams into one per group (merging is drawing work for Opus 5.6) | 10 + 60N B | 2 |
| **new** `voidcraft:tractor_group_event` (`contract/tractor/TractorGroupEventCodec`) | `kind` (BOOT_START, CHARGE_START, LATCH, STRAIN_WARNING, SNAP, SYNC_LATCH, HANDOVER, TRIP, RELEASE), `sourceEngineId`, `targetEngineId`, `groupId`, `serverTick` (int), `leadSlot`, `memberMask` (long), `calledMask` (long), `mode`, `strainPermille`, `heat`, `durationTicks` (boot or charge length, so the camera knows when the beam will fire), `reason` (fault code / CANT_HOLD) | 42 B | 1 |
| Operations readiness (`TacticalReadinessCodec` **v6**) | tractor rows ≤ **12**, each + `phase, progress, flags (armed, stayArmed, autoReLatch, cantHold, quick), role, groupId, heat (int)`; plus ≤ 6 `TractorGroupReadiness` rows (section 6) and the ship's auto level and catch list | | 6 |

* **When it is sent.** The emitter state goes out when any emitter's byte 0 changes or its heat byte moves by 8 or
  more, at most once a tick per ship, and only for ships with a tracked emitter. Group events go out as they are
  committed in P8, through the beam coordinator's P10.
* **Who gets it.** The same audience as `tractor_beam` (`TractorBeamBroadcast`, players near the ends). A test
  checks that a cloaked ship's emitters do not reach an outside player (ADR-0148).
* **No positions on the wire.** Events carry no positions. The camera builds every shot from the client's own ships
  (engine ids → VS client ships), the roster cells and the beam packet's attachment.
* **Budget.** 10 emitters is 31 B per change. `TractorBeamBandwidthTest` gets a v2 case for 12 beams plus the
  state and events, checked against ADR-0003's limits.

---

### 6. The Tractor console (the Operations console)

The "Tractor console" is today's Operations console (`StationRoles.OPERATIONS`, `voidcraft:operations_console`,
ADR-0119). The Captain's console and its claims (K/N/M/.) are **not touched**. A review check confirms no diff under
the Captain/MSD classes.

#### 6.1 Commands (all `CommandDomain.TRACTOR`; Operations and Tactical hold it, ADR-0119 D2)

| Kind | Disposition | Target | Payload | Does |
|---|---|---|---|---|
| `tractor.set_mode` (kept) | DESIRED_STATE | emitter | `TractorModePayload` | Manual engage, or mode change on a held link |
| `tractor.set_mode_all` (kept) | DESIRED_STATE | NONE | `TractorModePayload` | RELEASE = **Release all**. Engage = today's master order at Manual, the group engage at Auto |
| **`tractor.group`** | DESIRED_STATE | NONE | `TractorGroupPayload(mode incl. RELEASE, aim)` | Engage (mode) / Release for the seat's designated target's group |
| **`tractor.set_switch`** | **ACTION** (two different switches on one emitter in one tick must not coalesce) | emitter or NONE (= all) | `TractorSwitchPayload(TractorEmitterSwitch which, boolean on)`; `which` ∈ ARM, STAY_ARMED, AUTO_RELATCH, POWER | Arm/Disarm, Stay armed, Auto re-latch, switch off (OFFLINE) |
| **`tractor.set_auto_level`** | DESIRED_STATE | NONE | `TractorAutoLevelPayload(TractorAutoLevel)` | Manual / Auto group / Auto catch |
| **`tractor.auto_catch`** | ACTION | NONE | `TractorAutoCatchPayload(contactToken, Optional<TractorMode>)` | add (mode) / remove (empty) |
| `select_target`, `release_target`, `set_strength`, `set_length` | kept | | | |

* Handlers live in `domain/station/`: `TractorGroupHandler`, `TractorSwitchHandler`, `TractorAutoLevelHandler`,
  `TractorAutoCatchHandler`. They are registered in `VoidcraftBootstrap` beside the four existing tractor handlers.
* **Station rules.** The seat's lease, its claims, ADR-0160 ownership permissions and the protection policy decide,
  as for today's kinds. Only `TractorCommandOrigin.SERVER` is honoured. A seat designates from its own contact list
  (ADR-0119 D3). Auto catch takes a contact token, so a crew can only list a ship its own sensors show.
* **Lumen** (owner's rule): no new tool. As built (31 December) the group keys are choices of `tractor_mode`'s `mode`,
  as the survey branch folded MARK into `sensor_mode`, because a tool of their own put the joined catalog over its
  bound: with no `emitter`, hold/pull/push/tow/dock engage the group on the designation and release lets it go;
  release_all; arm, stay_armed, auto_relatch and power (with `on`, on one emitter or all); manual, auto_group and
  auto_catch; catch_hold ... catch_dock (with `contact_token`) and uncatch (with `slot`). Every key presses the
  matching console key through `ConsoleActionTool`. `tractor_mode`'s emitter range goes to 1..12, and the tractor
  status read shows phases and groups. `LumenSystemToolsTest` has a case for it.
* The master plan's action card also has **Fly there, Get in position, Line up to dock**. These are Helm orders. If
  a station-to-station order kind exists when this is built, the card sends it. If not, those three are left out and
  named as a gap. The Tractor card's Hold, Pull, Push, Tow and Dock map to `tractor.group`.

#### 6.2 Page data (Opus 5.6 draws it)

`TractorConsolePage` is built client-side from readiness v6. Per **group** row: target (contact token + class
glyph), mode, linked/total, force kN against need kN, worst strain /20, hottest heat, status word (`UNDER CAP`,
`CAN'T HOLD HER`, `SYNC 0.4 s`), and member icons. Per **emitter** tile: `T#`, grade, phase word, progress 0..1,
seconds left, heat, strain, role (LEAD/LINKED/STANDBY/CALLED/—), mode, the three switches, last fault word and
`assistedBy`. Ship strip: auto level, catch list. Words are exactly the spec's: `COLD`, `BOOTING 62%`, `READY`,
`CHARGING 0.8 s`, `QUICK START`, `LATCHING`, `HOLDING · TOW`, `STRAIN 14/20`, `WARM 3.4 s`, `TRIPPED · cooling`,
`NO POWER`, `OFFLINE`, `AUTO RE-LATCH`, `Can't hold her`, `T2 came in`. The map, deep view and second click (action
card) follow the shared station rules. Each seat keeps its own view and pick (client-side, per station), as Tactical
does.

---

### 7. The `=` key movie

#### 7.1 Which scenario drives it

**`TractorFilmScenario`** (`bootstrap/scenario/`) is registered as `/voidcraftdev scenario tractor <towline|pushoff|
bringin> [watch]`. Its variants work like the warp's (warp/transwarp/riptide), and `watch` places the player outside
as `scenario warp watch` does. It is built like `WarpScenario`: the scenario gives a crew's orders through station
commands from `ScriptedCrew` server seats, and the production systems decide what happens. It builds the **Cosco**
(`ShipSpawnService`, the sandbox's own build) in `voidcraft:space`. The Strake comes from `StrakeHull` and the
Halcyon from `ship spawn halcyon`. A Cosco already standing from an earlier take is reused, because she takes
minutes to build.

The film clock **F** starts when every ship stands and the player is placed. From then on the scenario gives orders
at film times (ticks = seconds × 20). The game decides when things happen, and the camera follows the events.

#### 7.2 Tow line, tick by tick (film times from `tb-film.js`)

| Film s | Tick | Film beat | What the scenario does / what the game does |
|---|---|---|---|
| setup | — | — | Strake built 47 m off the Cosco's port bow emitter, engines dead. Her own RCS gives a short yaw burst so she tumbles (film `W0` 0.17 rad/s); real thrusters, before F |
| 0–6.6 | 0–132 | *adrift* | nothing; Cosco hidden by the arrival look (7.6) |
| 7.0 | 140 | drop out | the Cosco's arrival is a **render-only** look (MovieOutside's net catch), *owner question 3*. She has stood there all along |
| 12.9 | 258 | beep, lock | Operations seat `tractor.select_target` Strake; Tactical seat starts the lock (ADR-0040) |
| 15.0 | 300 | locked | step waits for the lock |
| 17.05 | 341 | engage | `tractor.group HOLD`, Auto group. Ranking: both emitters COLD, E1 nearer → **lead**. Strake dead → no standby (owner question 1). `BOOT_START` |
| 18.85 | 377 | | `CHARGE_START` (boot 36 ticks) |
| 20.05 | 401 | fire | `LATCH` (charge 24). Film `T1` = 20.05 exactly |
| 20.47 | 409 | latch | beam reaches (`reachTicks` 8), force ramp to 429 (film `T1 + .42`) |
| 24.6–31 | | hold | beam damps her spin (angular damping, as today) |
| 30.3 | 606 | cough | Strake Helm seat: stick forward pulses at throttle 4% (606–620) |
| 30.95 | 619 | burn | stick forward at **throttle 12.5% = 2.5 MN** (8 × 2.5 MN mains). If the Cosco's emitters ever become capital, the scenario sets the throttle to 5/3 of one beam's cap instead, so one beam still loses and two still win |
| ~32.35 | ~647 | strain 10 | `STRAIN_WARNING` → the group calls E2: COLD, ship holds the target → **quick start 20 ticks**, `CHARGE_START` |
| ~32.6 | ~652 | snap | `SNAP` (OVERSTRAINED), lead WARM, syncHold |
| ~33.35 | ~667 | both fire | `SYNC_LATCH`: E1 warm (no charge) and E2 on **one tick**. The film's 33.8 used help started after the snap; with the strain-10 call it comes ≈ 0.45 s sooner, and the camera follows the event |
| 35–36.1 | 700–722 | sputter | Strake stick released with sputter pulses, engine off |
| 39.7 / 42.2 | | heat 600 / 800 | real heat. No standby is free, so no rotation. The film peaks at 864; if the real hull trips, that shows up in the red test (9.2 #11) and is reported, not hidden |
| 46.2 | 924 | PULL | `tractor.group PULL`: mode change, no charge. Reel 47 → 12 m at 2 m/s = **350 ticks** (film shows 7 s, 6× faster, *owner question 2*). At 12 m the link turns HOLD (today's rule) |
| +350 | ~1274 | TOW | Cosco Helm seat: TOW order, then reverse at low throttle, about 92 m (film `towD`) |
| ~+250 | | release | `tractor.group RELEASE` → `RELEASE`, both WARM 100, CLOSING 24, COLD |
| +4 s | | end | scenario ends; the player is told how to play again |

**Push off** (`tb-modes.js`, END 34): setup engages HOLD and reels to the 12 m standoff before F. At F+156 (7.8 s)
it beeps. At F+180 (9.0) it orders `tractor.group PUSH`. The push reels 12 → 86.4 m at 2 m/s, **744 ticks** (the film
shows 11.6 s). `PUSHED_CLEAR` leaves her **WARM** and auto re-latch stays off for PUSH, so the beam does not grab her
back. She drifts, end.

**Bringing her in** (END 32): the Halcyon drifts in with her engine out. At F+112 (5.6 s) the scenario orders
`tractor.group DOCK`. The emitter is cold: BOOT 36 + CHARGE 24 → fire at F+172 (8.6 s, the film's `T1` exactly),
then LATCH. The beam leads her at 1 m/s and turns her ≤ 0.15 rad/s to DOCKED (0.5 m, 3°, 0.2 m/s). The film's dock
is at the bow, but **the real Cosco has no dock point and her bay is at the stern**, beside her stern emitters. The
scenario registers a dock point for the Cosco's stern bay (a `HangarSite` declared for the Cosco) and uses the stern
emitters. The shots are re-anchored to those emitters (8.1 j).

#### 7.3 How the camera stays true to the game

The client director (`adapter/fabric/client/tractor/TractorFilm`, with the shot maths ported by Opus 5.6) holds the
film's shot list (`adrift, arrive, bridge, charge, fire, hold, surge, alarm, second, braid, dies, reel, tow,
release, end`). Each shot is **anchored to an event** instead of a clock time:

| Shot | Anchor (+ film offset) |
|---|---|
| bridge | lock start (`select_target` beat, sent as a scenario cue) |
| charge | `BOOT_START` + 0.45 s |
| fire | `LATCH` (fire) |
| hold | `LATCH` + 4.48 s |
| surge | first plume of the target's mains after `LATCH` (the client already gets plumes) |
| alarm | `SNAP` + 0.35 s |
| second | `SYNC_LATCH` |
| braid | `SYNC_LATCH` + 1.7 s |
| dies | the target's mains go out |
| reel / tow | beam mode PULL / TOW (from the beam packet), **progress-keyed** (length fraction, distance towed) so a slower real reel stretches the shot instead of cutting it |
| release, end | `RELEASE`, + 4 s |

A shot runs its film length or until the next anchor arrives. Captions show the **game's** numbers (real MN, real
seconds), so the film's "Planned for the game, not in it yet" captions go.

#### 7.4 Start, skip, pick

* **`=`** stays registered in `WarpCamera`, so key binding and settings are unchanged. Two changes in
  `WarpCamera.toggle()`, about six lines in total: (1) if a `TractorCamera` is on, `=` closes it. (2) Where it would
  say "nothing to watch", it first asks `TractorCamera.openIfWatchable()`. **A warp that can be watched always
  wins.** When a warp becomes watchable while the tractor camera is on, the tractor camera closes itself and the
  player gets the warp's toast.
* **Watchable** means a tractor group event in the last 10 s whose source or target is the player's ship, or a
  tractor film run. *Owner question 4:* with nothing to watch, an operator with developer commands on gets
  `TractorFilmPicker` (Tow line / Push off / Bringing her in), which sends the scenario command. Everyone else gets
  the warp's "nothing to watch" message.
* **Angles:** `0` and `-` (the warp's previous/next bindings) step through the film's views: film cut, side, front,
  above, behind, bridge, both emitters, E1, E2.
* **Skip:** `=` closes it, as does a hurt or stepping off (`WarpCameraKeeper`'s rules, reused). Input is gated with
  `WarpInputGate` while watching. Letterbox and settings are the warp's.
* **Live-play cinematic (3j) picking, the logic part:** `TractorCinematicPicker` (pure, client) maps each event to a
  shot. Priority: SNAP > SYNC_LATCH > TRIP > STRAIN_WARNING > LATCH > HANDOVER > CHARGE_START > BOOT_START > RELEASE.
  One shot at a time per player. A higher event cuts in after at least 1 s of the current shot. Only one lower event
  is queued, and it is dropped once it is 2 s stale. The picker never takes the view of a seated HELM, CONN or
  TACTICAL player: picture in picture on the Main Viewer and the Tractor console only, unless that player turned
  full screen on. Any key skips, a settings switch turns it off, and nothing plays unless the player's own ship is
  the source or target or both ships are loaded and within 512 m. Replays are a client ring buffer of the last
  events and 10 Hz poses. Your own ship's replays are available at once. Other ships follow the sensor-replay
  7-minute rule.

---

### 8. Contradictions and holes

#### 8.1 Settled here (my answer, no decision needed)

| # | Problem | Answer |
|---|---|---|
| a | The film section lets the lead re-latch at once with one helper following; the group section makes the lead wait for the sync latch. The film itself shows both beams firing together | **Auto group:** the lead waits and all fire on one tick. **Manual, or a group that can call nobody:** immediate warm re-latch + one assist. The spec's "up to 1 s" is counted from when the help was **called**. Counted from the snap it would be too short when the snap comes with no warning, because a 20-tick quick start then lands on tick 21 |
| b | A cold lead that never was READY loses its charge: the table says "→ COLD", but the emitter is open | → CLOSING (1.2 s), then COLD. → READY only if armed or Stay armed |
| c | READY charge (1.2 s) is slower than a COLD quick start (1 s) | the quick rule applies to READY too: when the ship holds or just lost the target, the charge is `quickTicks` |
| d | "Boots at double speed and charges in one go: 1 s" | one 20-tick CHARGING(quick) phase; the client opens the model in its first 0.9 s, as the film's `DUR=.9` |
| e | What a Cosco emitter's grade does to the film's 1.5 MN | today the Cosco has **standard** emitters, so 1.5 MN is true. If `CoscoBlocks.Block.TRACTOR_EMITTER` becomes capital (12 MN), the scenario sets the Strake's throttle to 5/3 of one beam's cap, so one loses and two win |
| f | "Caps one target at 6" against a TOW that needs more | never a 7th: the group holds with 6, shows `UNDER CAP` with need against cap, and strain may break it. That is the fair limit the spec wants. `maxLinksPerShip` 8 → 12 so 2 × 6 fit |
| g | A ship with one emitter | a group of one: no standby, no sync; warm auto re-latch at once under its switch; "Can't hold her" after a second strain-out |
| h | The film's Strake is 1.6 kt; the real one is 10,729 t | beats come from events, so the camera follows the real timing. The red test records the real snap time, heat peak and margin. A trip, if it happens, is a reported result, not something tuned away |
| i | The films' reels run 6× (tow, dock) and 3.2× (push) faster | → owner question 2 |
| j | The film docks at the bow; the Cosco's bay and the emitters that face it are at the stern; no dock point is registered | register a stern-bay dock point for the Cosco and use the stern emitters; shots re-anchored |
| k | The spec says "today there is no lockout after a trip" | there is one, to 600 (`TractorPowerHeatMath.tripped`). v2 changes it to 300 |
| l | "240 W full": today's demand depends on strength and length | the percentages are of `demandWatts(tuning, 1000, range)` per grade |
| m | "COLD sips power" against the rule that an idle emitter holds no state | the COLD draw is a continuous attached load in `PowerAllocationSystem` (as for sensors). COLD and OFFLINE are derived when read |
| n | A boresight engage has no target until the line is walked, but CHARGING needs a target in the cone | the acquisition walk at engage time names the target (and refuses shield and protection at once). The fire uses a sight check ≤ 5 ticks old |
| o | In the films the beam takes 0.42 s to reach the hull and the force starts then | `reachTicks` 8 inside LATCHING, then today's 20-tick ramp. 0 restores today's behaviour |
| p | NO_POWER draws 0, but "power back above 25% for 20 ticks" has to be measured | NO_POWER declares the COLD standby as a probe and measures served against it |
| q | OFFLINE ("no power line") against NO_POWER (fault in use) | OFFLINE: component down, switched off, or standby served 0 while COLD. NO_POWER: the POWER_LOST rule while active |
| r | MAX_BEAMS 12, link cap 8, readiness rows 6, Lumen emitters 1..8 | all raised to 12 |
| s | "Or her thrust rises past what it can carry" | `TractorTargetThrustPort` (server only, never replicated, never shown to the target's enemies except as the group's need on the source's own console) |
| t | Auto catch's "a ship they've just towed" | after a TOW release the console offers "Add to Auto catch". The crew's click adds it; nothing is added automatically |
| u | Members held at full charge waiting for a sync | they draw 100% and heat +5 a tick, so waiting has a cost |
| v | Auto assist ("exactly one") against the group's "as many as needed" | assist is the Manual rule; groups size themselves |

#### 8.2 Choices only the owner can make (my recommendation first)

1. **Standby emitter.** *Recommend:* boot a READY standby only when the target can fight (thrust on, or ask ≥
   50% of the linked cap). Spec as written: always. Film: E2 stays closed, which matches the recommendation.
2. **Movie speed.** *Recommend:* the game's real speed, with the reel, push and dock shots stretched by progress.
   Tow line ≈ 80 s instead of 69 s, Push off ≈ 60 s instead of 34 s, Bringing her in ≈ 85 s instead of 32 s at the
   film's 60 m start. A 20 m start would bring it near 35 s. The game can slow time but not speed it up, so a 6×
   reel cannot be real.
3. **The Cosco's warp arrival.** *Recommend:* a render-only look for now (the warp movie's net catch on the real
   hull). A real Cosco warp is slow and touches the open `claude/cosco-warp-hang` work.
4. **`=` with nothing to watch.** *Recommend:* a picker for operators with developer commands on; a message for
   everyone else.
5. **Auto catch consent.** *Recommend:* v1 only catches same-owner or same-crew ships (and same-scenario ships).
   Asking another crew needs its own screen and comes later.

---

### 9. Tests (red first, then green)

Where they run: **unit** = pure JUnit in model/domain/contract; **fake** = `voidcraft-adapter-fake` in-process with
real systems; **scenario** = bootstrap `ScenarioHarness` in-process (the project's "in-game" harness: production
systems on the fake adapter; there is no Fabric GameTest here); **client** = client-module JUnit; **capital** =
`capitalScenarioTest` (4 GB, tagged); **live** = scripts at the end, only when the owner says so.

#### 9.1 The spec's list

| # | Test (class.method) | Proves | Where |
|---|---|---|---|
| 1 | `TractorEmitterMachineTest.coldStartTakesBootThenChargeByGrade` | 40/60/80/100/120 ticks, BOOTING then CHARGING | unit |
| 1b | `TractorColdStartIntegrationTest.standardEmitterLatchesSixtyTicksAfterThePress` | the same through `requestMode`, power and P7 | fake |
| 2 | `TractorEmitterMachineTest.chargeIsLostWhenTheTargetLeavesConeRangeOrSight` + `TractorChargeIntegrationTest.targetMovedOutOfTheConeMidChargeCancels` | OUT_OF_ARC / OUT_OF_RANGE / LINE_OCCLUDED / cancel → READY if armed else CLOSING; no latch | unit + fake |
| 3 | `TractorWarmIntegrationTest.strainBreakLeavesWarmAndTheSameTargetReLatchesNextTickWithoutCharge` / `...aDifferentTargetTakesTheQuickStart` | WARM after OVERSTRAINED; same target latched 1 tick later; another target 20 ticks | fake |
| 4 | `TractorWarmIntegrationTest.noWarmWindowAfterPowerLostOrATrip` | POWER_LOST → NO_POWER, overheat → TRIPPED, both need a full cold start after | fake |
| 5 | `TractorAutoReLatchTest.firesOnlyForTheFiveReasons`, `.atMostOncePerTenSeconds`, `.secondStrainOutSaysCantHoldHer` | each code in and out of the list; limit; the view's `cantHold` word | unit + fake |
| 6 | `TractorAutoAssistTest.bringsInExactlyOneOtherEmitterOnAQuickStart` | one assist, 20 ticks, named in the view | fake |
| 7 | `TractorEmitterMachineTest.aTripLocksUntilHeatIsThreeHundred` | TRIPPED refuses until 300, then COLD | unit |
| 8 | `TractorEmitterDrawTest.eachPhaseDrawsItsShare` + `PowerAllocationSystemTractorStandbyTest.coldEmitterIsAContinuousLoad` | 12/120/60/240/60/60/0 W; READY/WARM hold heat; no `EmitterState` for an idle COLD emitter | unit + domain |
| 9 | `TractorEmitterBroadcastTest.everyEmitterStateReachesTwoPlayers` | two players near the ship each get every emitter's 2 bytes (10 emitters, 0 beams) | scenario (captured sends); the real second-client check is in 9.4 |

#### 9.2 BUILD_PROMPT section 4, and the risky parts

| # | Test | Proves | Where |
|---|---|---|---|
| 10 | `TractorCameraKeyTest.equalsOpensAndClosesTheTractorCamera`, `.aWarpAlwaysWinsTheKey`, `.angleKeysStepTheViews` | key routing; `WarpCameraKeeperTest` and `WarpCameraCloserTest` stay green | client |
| 11 | `TractorFilmScenarioIntegrationTest.towLineBeatsComeFromTheMachine` (capital) | on the real Cosco + Strake: BOOT_START@F+341, CHARGE_START@F+377, LATCH@F+401, STRAIN_WARNING before SNAP, SYNC_LATCH with both slots on one tick, RELEASE; records the snap time and heat peak | capital |
| 11b | `TractorFilmScriptTest.towLineOnATwoEmitterHull` | the same beat order on a small fake hull with the same emitter layout, on every build | scenario |
| 11c | `.pushOffLetsGoAndDoesNotGrabBack`, `.bringingHerInDocksAtTheSternBay` | the other two variants | capital / scenario |
| 12 | `TractorGroupPlannerTest.linkedCountIsTheSmallestThatKeepsTheAskUnderEightyPercent`; `TractorGroupSizingIntegrationTest.tenEmittersOneHeavyTarget` | min 1, max eligible, max 6, ranking order | unit + fake |
| 13 | `TractorHeatRotationTest.aHotLinkHandsOverWithATwentyTickOverlap` | both hold exactly 20 ticks; HANDOVER; the hot one goes WARM | fake |
| 14 | `TractorNoCascadeTest.oneSnapDoesNotTearTheRestOff` | half-rate strain for 10 ticks; a load that tears beams one by one without it only breaks one with it | fake |
| 15 | `TractorSyncLatchTest.calledMembersLatchOnOneTick`, `.evenWithTheLineBudgetSpent`, `.waitIsCappedAndTheRestFollow` | same `latchedAt`; cached sight; cap behaviour | fake |
| 16 | `TractorGroupBudgetTest.tenEmittersThreeTargets` | 2,000 ticks: walks ≤ 8 a tick, group updates = 3 a tick, machine steps ≤ tracked emitters, no growth in tracked state; **time per tick** p50/p95/p99 of the tractor phases recorded, and the best round's p99 printed against a 2 ms ceiling as MET or NOT MET, asserted only with `VOIDCRAFT_TRACTOR_BUDGET=1` (a shared CI runner's wall time is not the code's). The real limit is set from the first measured run and the R710, not guessed | scenario |
| 17 | `TractorPacketsTest.twoBytesPerEmitterOnChangeOnly`, `.twelveBeams`, `.unknownVersionsAreDropped` | wire sizes and versions | unit (adapter-fabric) |
| 18 | `TractorGroupEventCodecTest.allNineKindsRoundTrip` | codec | unit (contract) |
| 19 | `TractorCinematicPickerTest.rightShotPerEvent`, `.neverForThePilotOrGunnerByDefault`, `.oneAtATime`, `.anyKeySkips`, `.offSwitch`, `.notForFightsOutOfSight` | picker rules | client |
| 20 | `TractorEmitterExtensionCodecTest.readsSchemaOneTwoAndThree`, `.oldTripBetweenThreeAndSixHundredStillLocks` | migration | unit |
| 21 | `TractorGroupCapStabilityTest` (1 to 6 links, HOLD and TOW) + `TractorGroupPullTest` (fake) | the group pulls N times one beam and stays stable | unit |
| 22 | `TractorShipSettingsStoreWindowsTest` | the store tolerates Windows' `AccessDeniedException` on a directory force | unit (persistence) |
| 23 | `LumenSystemToolsTest.tractorGroupToolPressesTheConsoleKeys` | the Lumen tool; catalog stays under `MAX_TOOLS` | adapter-fabric |
| 24 | `TractorCatchConsentTest.onlyOwnShipsAreCaught` | consent and protection rules | fake |
| 25 | `TractorGroupHandlerTest`, `TractorSwitchHandlerTest` | station rules: lease, claims, ownership, client origin refused | domain |

#### 9.3 Existing tests that go red first and are then fixed

`TractorFakeShipIntegrationTest`, `TractorTowDockIntegrationTest`, `TractorFaultTest` (29), `TractorMasterOrderTest`,
`TractorLineCheckBudgetTest`, `TractorPublishedWrenchTest`, `TractorEmitterClassesIntegrationTest`,
`TractorEmitterPlacementIntegrationTest`, `TractorLineOfFireTest`, `TractorScenarioIntegrationTest`,
`CaptureScenarioIntegrationTest`, `TowCastIntegrationTest`, `CaptureCastIntegrationTest`, `TractorBudgetTest`,
`TractorAuthorityTest`, `TacticalTractorKeysAuthorityTest`, `TractorBeamBandwidthTest`, `TractorBeamPacketTest`,
`TractorBeamCoordinatorTest`, `TractorBeamProjectorTest`, `TractorReadinessRowsTest`, `TacticalTractorPanelTest`,
`TractorSeatRowsTest`, `PermissionedTractorInspectorTest`, `HangarServiceTest`, `TractorEmitterExtensionCodecTest`,
`TractorPowerHeatMathTest` (lockout 600 → 300). Each is made to assert the new timing, not just to wait longer.

#### 9.4 Live, at the end, only with the owner's say-so

* `scripts/tractor-v2-smoke.sh`, judged by `scripts/tractor-v2-judge.py`. Headless dedicated server, **no client**.
  It spawns two hulls, engages, and decides PASS/FAIL per assertion from `inspect tractor`'s phase timeline and the
  group events.
* BUILD_PROMPT section 5's real-client run (Cosco and target, the Tow line for real, Push, Dock, a trip, a power
  cut, 10 emitters on 3 targets) **opens Minecraft**, so it waits for the owner.

#### 9.5 How tests are run

All runs go through `bash gw.sh <tasks> --tests <exact class> ...` in the
foreground, batched. The baseline for this plan was:

```
gw.sh :voidcraft-model:test :voidcraft-adapter-fake:test :test \
  --tests dev.voidcraft.model.tractor.TractorSpringMathTest --tests dev.voidcraft.model.tractor.TractorPowerHeatMathTest \
  --tests dev.voidcraft.adapter.fake.TractorFakeShipIntegrationTest --tests dev.voidcraft.adapter.fake.TractorTowDockIntegrationTest \
  --tests dev.voidcraft.adapter.fake.TractorFaultTest --tests dev.voidcraft.bootstrap.scenario.TractorScenarioIntegrationTest \
  --tests dev.voidcraft.bootstrap.scenario.TractorBudgetTest --tests dev.voidcraft.bootstrap.tractor.TractorBeamBandwidthTest
```

Result: `exit 0`, `BUILD SUCCESSFUL in 4m 35s`. The result files say SpringMath 22, PowerHeatMath 9, FakeShip 5,
TowDock 5, Fault 29, ScenarioIntegration 3, Budget 1, Bandwidth 3: 77 tests, 0 failures, 0 errors.

---

### 10. Order of work, clashes, risks

#### 10.1 Steps (each one green on its own)

| Step | Work | Green when |
|---|---|---|
| S1 | `TractorEmitterPhase`, `TractorCycleTiming`, `TractorTuning.V2` constants | unit |
| S2 | `TractorEmitterMachine` + record/facts/effects, **not wired** | tests 1, 2, 5, 7 (unit parts) |
| S3 | extension schema 3 + codec | test 20 |
| S4 | wire the machine into `TractorSystem` (single emitter, Manual), draws via `PowerAllocationSystem`, heat by phase, lockout 300, `reachTicks`; fix every test in 9.3; Capture scenario arms in setup | 1b, 2–4, 8 + all of 9.3 |
| S5 | warm/auto re-latch, assist, Can't hold her, `lostAt` | 3–6 |
| S6 | `TractorGroupBook`, planner, shares in the three solvers, sync latch, standby, rotation, no cascade, link cap 12, Auto group default | 12–16, 21 |
| S7 | Auto catch, consent, `TractorShipSettingsStore` | 22, 24 |
| S8 | the four new command kinds, handlers, payloads, readiness v6, `TractorConsolePage` data, Lumen tool, dev commands, `inspect tractor` groups | 23, 25 |
| S9 | wire: emitter state + roster channels, beam packet v2, group events; broadcast hook | 9, 17, 18 + bandwidth |
| S10 | `TractorFilmScenario` (three variants), the Cosco stern dock point | 11, 11b, 11c |
| S11 | client: `TractorCamera`, the six `WarpCamera` lines, director anchors, picker logic (Opus 5.6 adds the look) | 10, 19 |
| S12 | ADR-0191 (or the next free number; it amends 0072, 0073, 0081, 0119), `docs/tractor-beams.md`, `docs/dev-commands.md`, AGENTS.md pointer, README counts | `./gradlew build` |
| S13 | live, per 9.4 | judge exits 0 |

#### 10.2 Clashes with branches not merged yet

Checked with `git diff --stat $(git merge-base origin/develop <b>) <b>`. The local `develop` ref is stale
(cccf5c932, Dec 23); `origin/develop` = this checkout.

| Branch (ahead) | Touches what we touch | Size there | What we do |
|---|---|---|---|
| `claude/warp-chase` (79), `warp-chase-look` (85), `chase-staging` (108), `next-game` (111) | `WarpCamera`, `WarpClient`, `VoidcraftBootstrap`, `StationCommandKinds`, `ConsoleTools`, `BridgeStationBlockEntity`, `DevStationCommands`/`DevCommandGatewayImpl`, `ScenarioBuild`, `ShipSpawnService`, `en_us.json`, `sounds.json` | WarpCamera +21 to +62, Bootstrap +160 to +191, kinds +20 | `WarpCamera` change kept to ~6 lines and done last (S11); kinds and lang/sound keys inserted beside the existing tractor entries, not at the end of the files; rebase on whichever merges first |
| `claude/warp-scanner` (31) | same files (WarpCamera +2, Bootstrap +103, kinds +11) | small | same |
| `claude/big-ship-lag` (19) | `VoidcraftBootstrap` +31, `ScenarioBuild` +87, `ShipSpawnService`, `BridgeStatusSourceImpl` | | the film scenario uses `ShipSpawnService`/`ScenarioBuild` as they are; rebase if its API moves |
| `claude/cosco-warp-hang` (13), `ambush-raider-power`, `thruster-light-off` | `WarpClient` +7, `CaptureScenario` +2 | | the Capture setup edit (arm) touches the same file; small |
| `claude/warp-poc` (5) | `WarpCamera` +3, a `KeyMappingWarpViewMixin` | | key handling: re-check after it lands |

None of them touches `TractorSystem`, the tractor model, `PowerAllocationSystem` or the Operations console.

#### 10.3 Risks

1. **Every engage is slower.** Scenario timeouts, harness scripts and players' habits all change. Most of the work
   is S4's test sweep.
2. **Shares change multi-beam physics.** Before, two beams were twice as stiff; a group is now one beam's
   stiffness with N beams' strength. Stability is proved (test 21).
   Hand-tuned scenarios may need new numbers.
3. **The real Strake is 6.7× heavier than the film's.** The strain and heat timings will differ, and she may trip.
   Test 11 reports the measured numbers rather than tuning them away.
4. **COLD draws on every ship.** 12 W per standard emitter, always (Cosco 48 W). A small hull with a weak plant
   could brown out. This is checked in `EndeavourBatteryScenarioTest`'s budget.
5. **The line-check budget during sync latches** is solved by the ≤ 5-tick sight cache (test 15).
6. **The Cosco's build time** makes a cold movie start take minutes. A standing Cosco is reused; the capital test is
   tagged so `build` stays fast.
7. **Windows.** The new store follows the existing pattern and has a Windows test. The run on a Windows machine
   itself needs the owner.
8. **Six of the warp branches are open in the same files.** The edits are kept small and placed beside existing
   code, and the branch rebases before the PR.

---

## Part two: the picture, the sound, the console and the movie

Reference: `docs/tractor-handoff/` on `claude/tractor-handoff-dec30` (read in place, never merged). "Film" is
`weapons-fx/tb-film.js` and `tb-modes.js`; "page" is `emitter3d/em.js`. Every effect below reads the state,
progress and group events that part one sends. Nothing on screen has a clock of its own that the server
doesn't back.

### P1. The Graviton emitter

**The mesh.** The GLB holds six parts: `E_body` 10,228 triangles, `E_upper` 2,340, `E_fore` 3,832, `E_tip` 2,600,
`E_core` 2,208, `E_disk` 180. One emitter draws the arm parts four times: **47,704 triangles**. It has no
pictures, only nine materials (navy paint, dark steel, satin steel, field light, warning light, hose rubber,
black mirror, disk light, chrome).

- `tools/tractor/bake_emitter.py` turns the GLB into one small binary resource (positions, normals, material
  number) plus a material table. A test bakes again and compares, so the resource can't drift from the GLB.
- Three levels: full inside 24 m, a second from the same Blender script with one-segment bevels to 96 m, and
  beyond that the plain block model. Blender 4.5 and 5.3 are installed here; the baked results are committed, so
  nobody else needs Blender.
- Drawn from one vertex buffer per part with a matrix each, not rebuilt every frame.

**The block.** `TractorEmitterBlock` is a plain block today. It gets a block entity for drawing only: the block
stays provenance and the component stays authority. Existing worlds and ships must gain the block entity on load;
that is a test. The page's "up" is the block's `FACING`, all six ways.

**The motion: a port of `emitterE`, number for number,** in one class with no Minecraft in it
(`GravitonPose.of(state, progress, strain, heat, seconds)` gives each part's matrix and light):

| State | What moves |
|---|---|
| OFFLINE, COLD | arms folded over the mass, lights off |
| BOOTING (`dep` 0 to 1) | body lights 0 to .25; arms swing up .15 to .55; bubble .4 to .8, flickering until .82; ring .55 to .9; core rises .6 to 1 |
| READY | open, ring slow (1.2), lens low (.25) |
| CHARGING | ring 3 to 17, bubble trembles, motes fall in on spirals, one ripple a beat, lightning more and more often |
| LATCHING, HOLDING | lens full, ring 5, lightning now and then |
| Strain | field turns amber, bubble wobbles, ring tilts and shakes |
| WARM | as READY, with the lens glowing low |
| CLOSING | the boot run backwards |
| TRIPPED | red, the bubble pops (`e^-9t`), arms kick outward, one shock wave |
| NO_POWER | lights stutter, arms sag, bubble shrinks |

Tests hold the pose against numbers taken from the page itself at 40 moments, so "to a T" is checked, not judged.

**Skins.** `EmitterSkin` = mesh + pose + field. Graviton is the only one built. Aegis (blades and seed) and Array
(dish and cells) fit the same three slots; a test proves a second, dummy skin loads.

### P2. Shaders (ours, from scratch, GLSL 150)

| Shader | From the page | In Minecraft |
|---|---|---|
| `tractor_beam` | `P.beam`: 26 steps through the volume, sheath, core, three strands, rings, amber by strain | drawn on a cone round the beam, so only its own pixels cost; stops at the depth picture |
| `tractor_mote` | `P.mote`: 900 a beam | one instanced buffer; fewer with Particles on Decreased or Minimal |
| `tractor_grip` | grip part of `P.ship`: seams light, a wave runs over the hull | drawn on her real outside faces round the grip, made off the game's thread |
| `tractor_glow` | `P.spr`: glow, streak, ring, flare, wave, smoke | shock ring, sparks, snap burst, charge motes |
| `tractor_field` | the Warp bubble's fresnel wall | its own file; the warp shaders are not touched |
| `tractor_metal` | `P.mesh`: metal and paint with a star highlight | also takes Minecraft's block light |
| `tractor_bend` | shimmer in `P.comp` | only while a beam is close |

- **The snap** uses the beam shader twice, as the film does: torn in the middle, each half whipping back to its
  own end in 0.55 s, with 40 sparks and a ring.
- **Several beams:** each is drawn as itself up close, bending toward its neighbours so three or more braid. Far
  off, a group is one merged beam. The film's shader stops at two; ours takes twelve because each has its own cone.
- **Cost, to be measured on his RTX 4070 at 2560×1380 before I call it done:** two beams filling the view 1.5 ms or
  less; twelve in view 3 ms or less; an emitter 0.1 ms or less. Steps drop from 26 to 12 with distance.
- **Shader packs:** the project has no Iris or Sodium today. If our shaders can't load or a pack takes over, the
  beam falls back to today's ribbon and the emitter to its block model. Never an invisible beam.
- **Colour-safe mode** keeps its own blue, and strain also shows as wobble, not only as colour.

### P3. Sound

The page makes every sound from code. A script runs that same code once per cue and saves `.ogg` files, so they are
the page's own sounds. IDs: `tractor_boot`, `_charge`, `_charge_quick`, `_fire`, `_latch`, `_hum`, `_strain`,
`_snap`, `_trip`, `_power_down`, `_close`, `_release`, `_push`, `_reel`, `_dock_clamp`. Each has a subtitle, is
heard to 48 m, and is louder on the ship's own bridge. One hum per group, never one per beam, so ten emitters
don't stack. The three old tractor sounds are replaced. No music, in the `=` movie either (the owner, 30 Dec): sound effects only.

### P4. The Tractor console

The station rules: a map of all ships, one click opens that ship's deep view, a second click opens the action card.

```
+ TRACTOR ----------------------------------- [ MANUAL | AUTO GROUP | AUTO CATCH ] +
|  map of all ships              | STRAKE · TOW · 46 m            CAN'T HOLD HER   |
|      ·  Halcyon                | Force   2.5 of 3.0 MN  [=========  ]            |
|   (o)===== Strake              | Strain  14 / 20        [=======    ]            |
|   you                          | Heat    610  warning   [======     ]            |
|                                | (E1) HOLD  (E2) HOLD  (E3) READY  (E4) COLD     |
|--------------------------------+-------------------------------------------------|
|  picture: live cinematic       | HOLD  PULL  PUSH  TOW  DOCK      [ RELEASE ]    |
|  [replay]  [full screen]       | ARM  DISARM  STAY ARMED  AUTO RE-LATCH          |
+--------------------------------------------------------------- [ RELEASE ALL ] --+
```

- Each emitter icon is a small top view of the Graviton: folded, opening, ring filling, lit, amber, red, dark. The
  state word sits beside it, so it never depends on colour alone.
- Hover shows the exact line from the spec ("CHARGING 0.8 s", "WARM 3.4 s", "TRIPPED · cooling").
- Fits at GUI scale 2 to 4; text is never cut. Previews go to him before it is wired.
- The Captain's console is not touched.

### P5. The live cinematic

**Picking.** Each group event asks for one shot:

| Event | Shot | Weight | Length |
|---|---|---|---|
| SNAP | outside, slowed for the viewer only | 9 | 2.0 s |
| SYNC_LATCH | behind the emitters as all fire | 8 | 2.5 s |
| TRIP | close on the emitter | 7 | 2.0 s |
| STRAIN_WARNING | side, the beam goes amber | 6 | 2.5 s, held while strain rises |
| LATCH | wide, the beam lands | 5 | 3.0 s |
| HANDOVER | along the beams (braid) | 4 | 2.5 s |
| CHARGE_START, BOOT_START | close on the lead | 3 | until it fires |
| RELEASE | wide tow | 2 | 3.0 s |

- **Queue:** one at a time per player. A heavier event cuts in, but never before the running shot has had 1 s. A
  lighter one waits up to 1.5 s, then is dropped: late is worse than missing. The same shot can't come twice in 8 s.
- **Where:** a small picture on the Main Viewer and the Tractor console. Full screen only if the player turned it
  on, and **never for a player in a pilot's or gunner's seat** unless they chose it themselves.
- **Slow motion** plays back the last second the client already saw. The world and the server never slow.
- Any key skips. A setting turns it off. Nothing plays for a fight your ship can't see.
- **Replay:** the client keeps the last 60 s of group states and hull poses for the ships it can see.
- **Cost:** a second view of the world is the dearest part. The picture is 480×270 at 20 Hz, and only when someone
  has that screen in sight. It uses the viewscreen's existing world picture (ADR-0065).

### P6. The movie on the = key

**One key, no clash.** At warp or going to warp, `=` is the warp camera, as today. Otherwise, if your ship holds or
is held by a tractor, or one of the three movie scenes stands, `=` is the tractor movie. If neither, it says so in
one line. `0` and `-` keep the same jobs. While it plays, no key moves the ship; skip and hint work as in warp.

**The scenes:** `/voidcraftdev scenario tractor towline`, `pushoff`, `bringin`. Each builds the real ships, then waits;
`=` starts it from the first shot. Next and back step through the three. Pressing `=` in a normal tow, with no scene,
films that tow with the same shots.

**Shots hang on events, not on a clock.** Each starts when the server reports its beat and holds until the next.

#### Tow line

| # | Film shot | Starts when | Camera |
|---|---|---|---|
| 1 | adrift | scene starts | long, off her quarter, creeping in |
| 2 | arrive | Cosco's arrival | wide arc round her with the net |
| 3 | bridge | arrival settles | real bridge, lock brackets |
| 4 | charge | BOOT_START | close on emitter 1, swinging in |
| 5 | fire | LATCH | side on, both ends in frame |
| 6 | hold | 4 s after | round her stern as the spin dies |
| 7 | surge | her engine relights | side, wide |
| 8 | alarm | SNAP | bridge, red light |
| 9 | second | SYNC_LATCH | over emitter 2 |
| 10 | braid | 2 s after | along both beams |
| 11 | dies | her engine stops | close on her stern |
| 12 | reel | PULL begins | long side |
| 13 | tow | TOW begins | high, ahead of both |
| 14 | release | RELEASE | between them |
| 15 | end | 4 s after | wide |

**Push off:** 7 shots (hold, order, pushing, past 48 m, PUSHED_CLEAR, drifting on, end).
**Bringing her in:** 6 shots (coming home, charge, latched, dock port, DOCKED, end).
Each also keeps the film's fixed views: side, front, above, behind, bridge, emitter 1, emitter 2, both, dock.

The film's title, captions, letterbox and readout are kept, except "Planned for the game, not in it yet", which
stops being true.

**Reused:** the camera keeper, input gate, letterbox and hint. They get a small shared seam so warp behaves exactly
as before, proved by warp's own tests. `WarpShots` and the warp shaders are not edited.

### P7. What can't be exact, and why

1. **Time.** The film speeds up the reel six times, the push about three and the docking six. The game's real
   speeds are 2 m/s and 1 m/s, and the movie runs on the real rules. So the reel starts under the shot before it
   and the camera cuts across the dull middle. The movie is longer than 69 s, and nobody's ship moves faster than it can.
2. **Emitter size.** In the film the Graviton is 4 blocks wide. In the game an emitter is one block. See question 1.
3. **Warp arrival.** She can't really drop out of warp 47 m from another ship. She is placed there first, unseen,
   and the arrival picture plays over her: the same net and trail the warp movie uses.
4. **The sky.** The game's own stars and planets, not the film's painted ones.
5. **The bridge.** The Cosco's real bridge and real consoles, not the film's small set.
6. **Damage.** Her burns and sparks come from real damaged blocks, so they sit where the hits land.
7. **Picture finish.** Blur, shimmer and glow are ours; the film's grain and lens ghosts play only in the `=` movie.
8. **The warm lead.** The film shows emitter 1 grabbing at once with one helper; the logic page makes it wait up to
   1 s so all fire together. The logic page wins, as he said.

### P8. Picture tests (red first)

Pose against page numbers for every state · bake matches the GLB · six facings · an old ship gains the block entity
· every shader loads and declares its blend · beam stops at a hull in front of it · beam hidden end never shows
through · twelve beams within the frame budget · fallback when shaders fail · one hum per group · every sound has a
subtitle · shot picked for each event · heavier cuts in only after 1 s · late shots dropped · never for a pilot or
gunner by default · any key skips · the switch turns it off · `=` goes to warp at warp and to the tractor otherwise ·
each movie beat needs its server event · keys don't move the ship while it plays · warp camera tests unchanged ·
console text fits at every GUI scale.

Then live: the three films side by side with the page, the same moments, screenshot against screenshot.

### P9. Order

1. Bake, pose and emitter in the world. 2. Beam, motes, field, metal. 3. Grip, snap, shock ring, strain.
4. Sounds. 5. Console. 6. Movie. 7. Live cinematic and replay. 8. Side by side, cost, fixes.

Steps 1 to 4 need only part one's state packet, so they can start beside the server work. He can look after step 3.

### P10. Questions for him (default if he doesn't mind)

1. **How big should the emitter look?** Default: a standard one is 4 blocks wide like the film when the hull round it
   is flat and free, and shrinks to fit when it isn't. It still takes one block. Light 2, capital 5, supercapital 6,
   strategic 7.
2. **Replace the three old tractor sounds with the page's?** Default: yes.
3. **Film music in the `=` movie?** Answered 30 Dec: no music, only the sound effects, all of them copied.
