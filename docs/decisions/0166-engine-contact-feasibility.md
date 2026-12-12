# ADR-0166: What the pinned engine reports about contacts, and the collision witness A2 builds

- Status: Accepted as the research verdict of A1. The owner answered D-02 on 2026-11-17 with this record's
  recommendation (option 2; the register's D-02 row and ADR-0161 Amendment 1).
- Date: 2026-11-17.
- Owning issue: [#644](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/644) (collision epic #643, code A1).
- Implementing PR: targeting `develop`.
- Evidence: [`verification/collision-feasibility/`](../../verification/collision-feasibility/README.md). Every measured
  number below is in its `analysis.txt`, `compare.txt` or `census.txt`, printed by
  `python3 scripts/collision-feasibility-analyze.py` from the raw recordings committed beside them.
- Review: an independent same-family review (a separate agent context, AGENTS.md's bar) found eleven evidence defects
  and six code defects in the first draft; they were fixed, the confounded cases re-run (recordings 13 to 15), and the
  outputs regenerated. No cross-model review was asked for.
- Precedents: ADR-0001 (the pinned stack and its backends), ADR-0005 (runtime lifecycle and backend policy),
  ADR-0006/ADR-0011 (physics-thread observations and force delivery), ADR-0030 (world residency), ADR-0059 (the
  developer timescale), ADR-0161 (the owner's collision decisions), ADR-0164 (the hull surface index, A8).
- Builds on: the A6 collision range (#659, `docs/collision-range.md`), which this issue extends instead of adding a
  second harness.
- Blocks: A2 #645 (the witness) and A4 #647's backend assumptions; all damage-from-contact work.

## Context

Before any damage code exists, the collision epic needs to know what the pinned engine (Valkyrien Skies 2.4.11,
vs-core `1.1.0+cf208d8b56`, Krunch `1.0.0+69647b99c1`) tells a mod about contacts: whether it reports contact
points, normals and impulses, when, on which thread and backend, how reliably, and what the engine does to bodies in
the situations a crash system must handle. The issue asks for real data, not an imagined API. Its addendum lists
eight questions; each is answered below with the measurement behind it.

**Fixtures.** The A6 range's 7×7×1 `hull_plate` plates (49,000 kg: the engine's mass for 49 blocks), its 33×33 stone
pad, 3-block `wall` and 1-block `thin` wall, and the Endeavour (2,502,800 kg) and the USS Strake (10,977,500 kg)
from `/voidcraftdev ship spawn`. Range launches set a velocity with the supported `/vs teleport` (orientation
normalised to world axes); the powered cases fly through Voidcraft's own Helm. Superflat world, seed 659, one
dedicated server and one protocol-only participant that keeps physics active and judges nothing.

**Environment.** One container: 4-core Intel Xeon @ 2.10 GHz, OpenJDK 17.0.21, a 3.34 GiB heap. Physics at 60 Hz with
the engine's defaults (`physicsTicksPerGameTick = 3`, `physicsSubSteps = 20`, `krunchIterations = 1`,
`maxDePenetrationSpeed = 10.0`, `shipLoadFreezeSeconds = 5.0`; each run's own config is in its `environment-*.json`).
Not the R710: no timing here is a reference-server budget. 206 recordings over 15 server boots: 98 on
`KRUNCH_CLASSIC` (the default; eight boots), 64 on `KRUNCH_JOLT` (four), 44 on `KRUNCH_PHYSX` (three).

## Findings

### F1. The capability matrix

Read from the pinned jars (hashes and excerpts in `verification/collision-feasibility/api/`), then confirmed live.

| Capability | Where | Visibility | Thread | Units / timestamp | Status |
|---|---|---|---|---|---|
| Collision start / persist / end events | `VsCoreApi.getCollisionStartEvent()`, `getCollisionPersistEvent()`, `getCollisionEndEvent()` (`ListenableEvent<CollisionEvent>`) | public, `@VsBeta` (`@ApiStatus.Experimental`: "may be changed or removed without warning") | physics (`@PhysTickOnly`) | none: no step, tick or time on the event | **silent on Classic; F2, F3** |
| Bodies of a contact | `CollisionEvent.getShipIdA()`, `getShipIdB()` (`long`), `getDimensionId()`, `getPhysLevel()` | public, `@VsBeta` | physics | engine body ids; the ground is a body that is not a ship | Jolt, PhysX |
| Contact points | `CollisionEvent.getContactPoints()`: `ContactPoint.getPosition()`, `getNormal()` (`Vector3dc`), `getSeparation()` (`float`, negative is penetration), `getVelocity()` (relative velocity of A minus B at the point) | public, `@VsBeta` | physics | world metres; m/s | Jolt, PhysX, with different meanings (F3) |
| **Contact impulse or force** | — | **does not exist** in the api, internal or impl jars (the engine's own point record, `HU`, holds a phase and the same four fields) | — | — | **unavailable on every backend** |
| Body pose, linear and angular velocity, mass, inertia | `PhysShip` in `PhysTickEvent`, already read by `VsShipAdapter` (ADR-0006) | public | physics | world m, m/s, rad/s, kg; per-body `physTickIndex`; delta 1/60 s | **available** |
| Disabling collision between two bodies | `PhysLevel.enableCollisionBetween`, `disableCollisionBetween` | public | physics | — | available, not exercised |
| Setting a body's velocity | `/vs teleport … (vx vy vz) (wx wy wz)`, the A6 range's seam | supported command | game | m/s, rad/s | available, **with F9's caveat** |
| Applying force and torque | `PhysShip.applyModelForce` and friends (ADR-0011) | public | physics | N, N·m | available; a stiff contact-like force is not measured (F9) |
| Backend | `vs-core-server.toml` `physicsBackend`: `KRUNCH_CLASSIC` (default), `KRUNCH_PHYSX`, `KRUNCH_JOLT` | config file; the enum is internal (ADR-0001) | — | — | all three run |

Dispatch, from the obfuscated core's bytecode (`api/dispatch.javap.txt`): each physics step runs the native solve,
copies the native contact pairs into three maps keyed by `(shipIdA, shipIdB)` (one event per pair, step and phase; a
later pair with the same key overwrites), emits START, END and PERSIST in that order, then syncs to the game. An event
is emitted only when its point list is non-empty, and a point the engine tags `UNKNOWN` is logged and dropped.

### F2. Krunch Classic, the default, reports no contacts at all

On `KRUNCH_CLASSIC` the three events never fired, for any pair, in any of 98 recordings over eight boots
(`contactsUnselected = 0`: not even for bodies outside the recording), through every ground, wall, ship-ship, rest,
slide, graze, spin, high-speed, Endeavour and Strake case. The bodies demonstrably collided (F5 to F7). **On the
backend every server runs today, the public contact API is silent** (question 1).

### F3. Jolt and PhysX report contacts, differently, and never their end

| | `KRUNCH_JOLT` (64 recordings) | `KRUNCH_PHYSX` (44 recordings) |
|---|---|---|
| Events seen | 1,458 START, 21,010 PERSIST, **0 END** | 70 START, 15,967 PERSIST, **0 END** |
| Points per event | always exactly 1, a flat 7×7 face on the pad included (see below) | up to 25 |
| Separation at first report | **positive** (speculative): 0.005 m at 5 m/s up to 0.83 m at 300 m/s into a wall, 1.235 m in one ground hit; range −0.302 to +1.235 m | small and positive at low speed (+0.0049 m into a wall at 10 and 30 m/s), negative (penetration) from 100 m/s (−0.995 m); range −1.25 to +0.02 m |
| Relative velocity | **pre-solve**: 18.347 m/s reported head-on against 9.185 + 9.162 measured before | **post-solve**: −2.946 m/s reported into a wall against +9.999 before and −2.959 after |
| Normal | unit, from B toward A | unit, from B toward A |
| Ground | body `engine#3`, as A | body `engine#3`, as B |
| Which ship is A | not stable: the same graze reported A and B swapped on two boots, normal and velocity flipped with them | — |
| Resting | a PERSIST every step for a hull resting on the ground (the Endeavour 529 in 529 steps, the plate 3,578 in 3,578); two plates touching in space sent a START and a PERSIST for the same pair in the same step 247 times | most steps, not all (the Strake 377 of 460, the plate 3,518 of 3,594) |
| Near miss (1.000 m apart, 10 m/s) | no event | no event |

END never arrived on either backend. The dispatch drops an event with no points, which would explain it if the
engine reports an ending contact without points; that is not verified. Likewise Jolt's single point may be the
dispatch's own doing: if Jolt reports each manifold point as its own pair entry, the map keyed by the pair keeps only
the last (F1). Either way, what a mod receives from Jolt is one point. The field that matters most for a crash, the
closing speed, means a different thing on each backend, and there is no impulse on either.

### F4. Timing: which step a contact and a body state belong to

`PhysTickEvent` fires at the start of every physics step, once per loaded level (four here, so Voidcraft's common
callback counter advances by 4 per step and a body's own `physTickIndex` by 1). On both reporting backends every
contact event of a step arrived after that step's start-of-step body states and before the next step's, by the
counter and by capture time, in every recording (`event between steps N and N+4 (captured True in order)`). So a
contact is bracketed by two observable body states, and the later one is the first to show the response. Game ticks
and physics steps are separate clocks (A6 schema 2): three steps per tick only while the server keeps up.

### F5. Impulse can be derived from the body states either side of a step (question 2)

Pre- and post-step linear and angular velocity, mass and inertia are all observable on the physics thread. For two
free bodies in space the derived impulses balance: momentum was unchanged across the response in every Classic and
PhysX ship-ship case below 1,000 m/s (14,700,000 kg·m/s before and after at 300 m/s on Classic, 1,470,000 at 30 m/s on
PhysX), and the impulse on A is m·Δv (505,020 N·s head-on at 20 m/s closing; 8,606,170 N·s at 300 m/s, Classic). On
Jolt momentum drifts with its damping (1,389,021 → 1,353,599 kg·m/s over 30 steps at 30 m/s) and, above its speed
cap, is removed at launch, before any contact (F7). A derived impulse is the step's change of momentum **minus every other impulse in it**:
gravity, Voidcraft's own wrench (known: it is ours), and the engine's drag, buoyancy and damping (not reported). Rotation needs Δ(Iω) about the centre of mass; the spinning
ram shows 1.0 rad/s gained by the struck body.

### F6. Restitution (question 3)

From the body's velocity normal to the surface on the step before and the step after the first response (the same
method for walls and hulls; `analysis.txt` also prints the hull pairs half a second later, where a rotating contact
has gone on longer). One run per cell; a cell repeated on another boot can differ in the second decimal (F12):

| Case | Classic | Jolt | PhysX |
|---|---|---|---|
| plate → 3-block wall, space, commanded 5 / 10 / 30 m/s | 0.025 / 0.017 / 0.025 | 0.300 / 0.300 / 0.300 (it arrived at 2.80 / 7.79 / 27.78 m/s: damping) | erased / 0.296 / 0.296 |
| the same at 100 / 300 m/s | 0.075 / 0.063 | 0.300 / 0.300 | 0.300 / erased |
| plate → plate, space, head-on, 10 m/s each | 0.031 | 0.305 | target's launch erased |
| plate → free plate, space, 30 / 100 / 300 m/s (`-waited`) | 0.031 / 0.122 / 0.200 | 0.305 / 0.308 / 0.300 | 0.297 / 0.297 / 0.206 (0.028 half a second on) |
| plate dropped 10 m / 30 m on the stone pad | 0.128 / 0.111 (0.089 on another boot) | 0.290 / 0.296 | fell through (F10) |
| short run-up into the wall, overworld vs space, 10 / 30 m/s | 0.131 vs 0.019 / 0.107 vs 0.021 | 0.289 vs 0.300 / 0.295 vs 0.300 (trial boot; erased on the full boot) | erased vs erased / erased vs 0.294 |

"Erased" is F9's lost launch: nothing reached the wall. Every run's `valkyrienskies-server.toml` sets
`defaultBlockElasticity = 0.3`: Jolt and PhysX apply it, and Classic does not. Classic is close to perfectly inelastic
against terrain in space and slightly elastic under gravity (question 8); the falling plate arrives tilted and
turning, so part of that difference is geometry, not gravity alone.

### F7. The measured speed envelope (question 4)

A 49,000 kg plate, face-on; one run per cell per backend. The hull rows are the `-waited` runs (recordings 13 to 15),
with both hulls past the load freeze: in the first runs the struck plate was still held by it (F9) at 1,000 m/s on
every backend and at 300 m/s on Jolt, so the first runs' hull cells are not quoted.

| Target | Backend | ≤ 30 m/s | 100 m/s | 300 m/s | 1,000 m/s |
|---|---|---|---|---|---|
| 3-block wall | Classic | stops, ≤ 5 mm in | stops 1.0 m in, rebounds | stops 1.0 m in, rebounds | **embedded** 6.0 m in a 3 m wall, stuck |
| | Jolt | stops, ≤ 0.28 m in | stops 0.49 m in | stops 0.83 m in | launch erased |
| | PhysX | stops, ≤ 1 mm in | stops 1.0 m in | launch erased | **embedded** 8.3 m, spinning 25 rad/s |
| 1-block wall | Classic | stops, 5 mm in | **embedded** 1.0 m, stuck | **embedded** 1.0 m, stuck | **tunnels**: passes through, 1,000 → 814 m/s |
| | Jolt | stops, 0.28 m in | stops 0.49 m in | stops 0.83 m in | launch erased |
| | PhysX | launch erased | **embedded** 1.67 m, stuck | **embedded** 1.65 m, stuck | launch erased |
| free plate | Classic | stops | 0.33 m overlap, rebounds | 1.29 m overlap, rebounds, spins 2 rad/s | **fuses**: 5.3 m overlap, both move on together (momentum kept) |
| | Jolt | stops | rebounds | rebounds | capped at 499.6 m/s on launch (F9: momentum 49.0 → 24.5 million kg·m/s before any contact), then rebounds (24.5 → 23.9 million across the contact) |
| | PhysX | stops | 0.33 m overlap, rebounds | 5.0 m overlap, spins 8 rad/s | **both stop dead**: momentum 49.0 million → 0 kg·m/s |

The tested maximum is 1,000 m/s, the range's own bound; nothing faster was tried. A 1,000 m/s hull moves 16.7 m per
step. At 1,000 m/s the result is wrong on every backend: embedded, fused, tunnelled, capped, or momentum destroyed;
between 300 and 1,000 m/s nothing was measured against a target.

### F8. Blocks removed from a moving body (question 5)

On Classic, a plate flying at 10 m/s in space lost 14 of its 49 blocks to a vanilla `fill` in its shipyard. On the
next step its mass was 35,000 kg and its velocity unchanged (10.0000 m/s): the engine keeps velocity, not momentum,
when mass leaves a body (490,000 → 350,000 kg·m/s). The strip was the plate's two edge columns, off its centre of mass;
spin stayed zero, as it should for a body that was only translating. The rest stayed one connected body, so no split
was exercised. (On Jolt the same launch was erased, F9, and the case measured nothing.)

### F9. Setting velocity, and what each backend does with it (question 6)

- **The load freeze.** The engine holds a newly loaded ship still for `shipLoadFreezeSeconds` (5 s). A velocity set
  inside that window is **kept but not applied on Classic** (the pose stayed put for at least ten steps while 10 and
  1,000 m/s were reported; the 10 m/s plate began to move within the second), and **erased on Jolt and PhysX** (zero
  on the next step, never moved).
  Launched after a 6 s wait, all three kept 10 m/s. A struck body inside the freeze can be held too: in the first
  hull runs the target did not move at 1,000 m/s on any backend (0.84 m on Classic) or at 300 m/s on Jolt, while at
  100 m/s, and at 300 m/s on Classic and PhysX, it did; so F6 and F7 quote the `-waited` runs. This, not speed, explains every "erased" cell above: the range
  launches as soon as a hull is active, and the two newer backends lost 13 launches in their full runs (6 on Jolt, 7
  on PhysX), besides
  the deliberate probes and two target ships whose own launch was lost.
- **Jolt caps and damps.** A launch at 600, 800 or 1,000 m/s read 499.584 m/s one step later; 10 m/s decayed to
  9.512 m/s in one second and 400 to 391.1. Classic and PhysX kept every speed exactly.
- **Out of loaded terrain.** At 400 m/s and above, on Classic and PhysX, the plate stopped advancing 160 to 233 m from
  its launch within the first second (Classic still reporting the launch velocity, PhysX reporting zero), consistent
  with F12's freeze at unloaded terrain; Jolt moved 493 m in the same second. Not investigated further.
- **Force.** The adapter applies a wrench every physics step (ADR-0011's committed force evidence), and the powered
  cases flew through it. **Whether a stiff, contact-like repulsion (a shield bubble pushing a hull, D-04) is stable was
  not measured**; it is C5 #672 stage 1's measurement, and D-04's answer depends on it.

### F10. #599, #300 and #513 (question 7)

- **#599 (Strake-and-larger launch on ground contact) was not reproduced.** The Strake (on all three backends) and
  the Endeavour (Classic and Jolt) were driven into the superflat ground at 10 and 30 m/s, in dives and near-level
  runs, and flown by the Helm up, down into the ground, held against it and along it. Peak speed never exceeded the
  commanded speed. The first dives aimed from the spawn site rather than the hull, so their angles varied (Endeavour
  47.7° and 66.5 to 72.4°; Strake 26.7° and 34.9 to 35.9°, but 85.7° for Jolt's 30 m/s dive); recording 13 repeats
  both hulls on Classic at 30.3° with the fixed driver. The largest upward speed after an impact was 8.8 m/s, from
  that near-vertical Jolt dive (0.29 of its 29.9 m/s vertical speed: Jolt's configured elasticity); at 30.3° on
  Classic it was 3.3 m/s (Endeavour) and 2.0 m/s (Strake). Not reproducing it is not evidence it is gone: no crew were
  aboard, the hulls started
  axis-aligned, and the range did not reach the owner's conditions. **#599 stays open with its cause unknown, and is a
  hard block on releasing damage-on-contact** (D5).
- **A resting support was lost, with uncommanded spin, on two backends.** On Classic's first boot a plate dropped
  10 m face-on onto the flat pad came off it at 1.89 rad/s and 0.95 m/s sideways from a perfectly symmetric impact,
  rotated its edge through the 1-block pad and fell 141 m to the ground; dropped again from 30 m it passed straight
  through the same pad at 21 m/s with no response. On PhysX, the plate bounced, gained 0.77 rad/s on its second
  touch, rotated through the pad and fell, and the 30 m drop fell through too. Six Classic drops on two later boots
  (one with the drop first after boot, as on the first) and both Jolt drops rested exactly on the pad. The cause is
  not known. It is the same class of event as #599, an uncommanded velocity from ground contact, at plate scale, and
  its traces are kept (`recordings/04-classic-first-boot`, `recordings/09-physx`). A witness never assumes a support
  holds (D3:
  `SUPPORT_LOST`, `UNEXPLAINED_RESPONSE`).
- **#300 (resting above the ground).** In every clean drop and slide the plate settled with its lowest blocks on the
  pad to within 0.0061 m (0.0000 on Classic), and the Endeavour and Strake rested without drift. No engine collision
  margin shows at plate scale, so #300's gap is more likely Voidcraft's own control (weight support, hover); #300
  confirms it.
- **#513 (crew left behind at ~200 m/s)** is a crew-carrying problem. No player rode a hull here; it is linked, not
  investigated.

### F11. Overworld and space (question 8)

Contact behaves the same in both dimensions apart from gravity's part in the approach and the rebound (F6), and the
ground is the same `engine#3` body in both. No capital hull was run: the Tempest's extent exceeds the range's
1,000,000-cell census, so whether ADR-0082's disabled aerodynamics change contact is untested.

### F12. Negative and edge cases

- **Near miss**: 1.000 m apart at 10 m/s: no response and no event on any backend.
- **Teleport**: no event at any launch step on any backend; a teleport is not reported as a contact.
- **Resting**: 1,200 ticks on the pad: at most 0.00006 m/s on Classic, 0.00000 on Jolt; F3 gives the PERSIST rates.
- **Unloaded terrain**: with Voidcraft's world residency off (`COLLISION_WORLD_RESIDENCY=false`), a plate flown at
  30 m/s into chunks nobody held was **frozen in mid-air** for the rest of the recording (20 s): its pose did not move
  while its reported velocity stayed 27 m/s. With residency on (as shipped), and with residency off plus a `forceload`
  of the landing area, the same flight landed normally. A frozen body is not moving, and nothing may be derived from
  its velocity (D3 `BODY_FROZEN`).
- **Load freeze**: F9; a body inside it reports a velocity it does not have (Classic) or loses it (Jolt, PhysX).
- **Stale incarnation, duplicate steps**: the range refuses a recording whose ship incarnation changes and requires
  consecutive per-body steps (A6); none failed. The dispatch emits at most one event per pair, phase and step, but one
  pair
  can have a START and a PERSIST in the same step (F3), so a consumer must not count events as contacts.
- **Repeatability**: 12 of the 35 cases compared across two boots (`compare.txt`) gave identical measured lines: the
  four Classic wall cases, the spin, graze and near-miss ship cases, the Endeavour and Strake rests and the
  Endeavour's 10 m/s dive, and Jolt's near miss. The others differed, mostly in the third decimal or by millimetres,
  but not always: the 30 m drop's restitution was 0.111 on one boot and 0.089 on another, and the Endeavour's 30 m/s
  near-level run peaked at 0.682 and 0.949 m/s upward. They differ where a case starts from the state the previous one
  left (the chained hull and ground cases) or where a ship's own launch falls inside the load freeze. The single values
  in F6 and F7 carry that spread.
- **Assembly**: the range records a hull only after discovery, so a contact during assembly was not observed.

### F13. Cost of the instrumentation

The engine-contact recorder copies each event on the physics thread into plain values and offers it to a bounded
queue; it exists only while a range case records. No event was refused in any recording (`contactsDropped = 0`).
The range's game-thread work per tick (draining, writing, the block census) had a median per-recording mean of 0.353
to 0.363 ms on the three backends; its worst single tick was 86.9 ms (a Classic head-on case). Only the maximum is
recorded, so what that tick spent it on is not known. The most contact rows written per game tick, averaged over a
recording, was 4.0 (Jolt, the Endeavour's 30 m/s run along the ground). All from `census.txt`.

## Decision

### D1. The A2 witness is built from Voidcraft's own body states and its own swept geometry

Engine contact events are not a foundation: silent on the default backend (F2), never carrying an impulse (F1),
beta API, never reporting an end, and meaning different things by "relative velocity" and "separation" on the two
backends that do report (F3). A2 builds an immutable witness from what every backend provides: the bracketing pre- and
post-step body states (F4, F5) and a swept test of hull geometry through the hull surface index (ADR-0164, A8). Where a
backend reports engine contacts, a matching one may raise a witness's confidence; it never creates one and is never
required.

### D2. The collision witness schema (A2's minimum)

One immutable record per contact episode step, built off the physics thread from copied values:

| Field | Meaning |
|---|---|
| `episode` | stable pair or terrain key and episode sequence (A4 owns the episode rules) |
| `bodyA`, `bodyB` | `ShipHandle` with epoch, or `TERRAIN(dimension)`; never an engine id outside the adapter; ordered canonically by Voidcraft, never by the engine (F3: its order is not stable) |
| `dimension` | both bodies' dimension; a cross-dimension pair is refused |
| `stepBefore`, `stepAfter` | each body's `physTickIndex` either side of the response, and the common callback counter |
| `capturedNanos` | monotonic capture time of both states |
| `poseBefore/After`, `linearBefore/After`, `angularBefore/After` | each body's world pose and velocities, as observed |
| `mass`, `inertia` | each body's mass and inertia (about the centre of mass, model axes, ADR-0014) at `stepBefore` |
| `normal` | unit vector **from B toward A** in world axes (the engine's convention, F3), with its source: `SWEEP`, `ENGINE` or `BOTH` |
| `contactPoint` | world point, and each body's ship-local cell through the hull surface index, with its source |
| `closingSpeed` | −(v_A − v_B)·n at the point, from `stepBefore` (never an engine "relative velocity": F3) |
| `derivedImpulse` | each body's Δp over the step minus Voidcraft's applied wrench and gravity, and the residual between the two bodies' impulses |
| `separation` | from geometry; the engine's value only as corroboration, with its backend |
| `backend` | `KRUNCH_CLASSIC`, `KRUNCH_PHYSX` or `KRUNCH_JOLT`, and the engine version |
| `confidence` | `MEASURED` (sweep and response agree), `CORROBORATED` (and an engine contact agrees), or a refusal from D3 |

### D3. Refusals: when no witness is made

A witness is refused by name and counted, never guessed:

| Refusal | When |
|---|---|
| `OUT_OF_ENVELOPE` | closing speed above the supported envelope (D4) |
| `NO_RESPONSE` | a sweep says contact, but neither body's velocity changed beyond the step's known impulses |
| `UNEXPLAINED_RESPONSE` | a body's velocity changed with no geometry in reach, or a symmetric contact produced spin (F10): logged as an anomaly, never paid as a crash |
| `SUPPORT_LOST` | a resting body passes through a support it rested on (F10) |
| `BODY_FROZEN` | a pose unchanged while the reported velocity is not zero: unloaded terrain or the load freeze (F9, F12) |
| `LOAD_FREEZE` | either body inside the engine's `shipLoadFreezeSeconds` after loading |
| `STALE_INCARNATION` | either body's epoch changed between the two states |
| `STEP_GAP` | the two states are not consecutive steps of that body |
| `TELEPORTED` | a range or command teleport, assembly or rehydration in the window |
| `UNLOADED` | geometry in the swept volume not resident (A8 `UNKNOWN`/`STALE`) |
| `CROSS_DIMENSION` | the bodies are in different dimensions |
| `TIMESCALE_SKIPPED` | the Voidcraft tick that consumes the witness was skipped by ADR-0059: the witness waits, it is not dropped |

### D4. The supported envelope (D-03: promise only what is measured)

Detection is supported up to a **closing speed of 300 m/s** against a 3-block terrain wall or another hull on
Classic, the default and the only backend with no lost launch; against a 1-block wall, to **30 m/s**. Above those the
engine itself embeds, fuses, tunnels or destroys momentum (F7), so the witness refuses (`OUT_OF_ENVELOPE`) and no
damage is derived. The same numbers bound Jolt and PhysX, which add their own failures (F7, F9). This matches
`caps.max_impact_speed`'s 300 m/s ceiling (ADR-0161, `docs/collisions.md`); F3 #688 extends the matrix to other hull
sizes and targets, and nothing above 1,000 m/s has been tried.

### D5. Hard blocks on damage-on-contact

Damage derived from contacts is not released while #599 is open with an unknown cause, or while F10's support loss
and uncommanded spin are unexplained: each is a physical-looking event with no physical cause, and either would deal
damage that no crash caused. Every `CollisionGate` stays off (ADR-0161); this record adds no gate.

### D6. Backend policy

The default stays `KRUNCH_CLASSIC` (ADR-0001/0005 are unchanged). Moving a server to Jolt for its contact events would
trade them for a 500 m/s speed cap that discards momentum, damping in vacuum, and lost launches inside the load
freeze; PhysX has the lost launches and destroys all momentum in a 1,000 m/s collision. (Both apply the configured
`defaultBlockElasticity` of 0.3 that Classic ignores; that is a tuning difference, not a defect.) Neither is
recommended as the witness's source.

### D7. The instrumentation contract

The engine-contact recorder (`VsNativeContacts`) is developer-only. Its three listeners are registered for one
collision-range case and removed when it ends, so a release server registers nothing and logs nothing. On the physics
thread it copies each event into plain values at once, filters to the recorded bodies, and offers the copy to one
bounded queue (8,192 events, 16 points each, the engine's real point count kept). Refusals are counted, fail the
judge on acceptance recordings, and make the analyzer exit non-zero on A1 recordings. Engine ids are mapped to ship
handles and the engine's dimension string to a `DimensionKey` on the game thread, and no Valkyrien Skies type leaves
the adapter. A body Voidcraft does not track (the ground) is written as `engine#<id>`: that label is developer
evidence only, and nothing in gameplay or A2's witness reads it.
`VsNativeContactsContractTest` pins F1's API shape, including that a contact point carries no impulse and that the
events are `@VsBeta`, so an upgrade that changes either fails a test and reopens this record.

## Recommendation for D-02 (adopted by the owner, 2026-11-17)

**Our own sweep, verified by the measured body response, with engine contacts as optional corroboration**: the plan's
"controlled custom sweep" on the default backend, and its "hybrid" only where a backend reports contacts. "Trustworthy
engine contacts" is not available on Classic and carries no impulse anywhere.

- False positives: a sweep alone would call a near miss a contact; requiring a measured response (`NO_RESPONSE`)
  removes that, and the near miss here produced neither. An unexplained velocity change or spin is reported as an
  anomaly, never paid as a crash (`UNEXPLAINED_RESPONSE`).
- False negatives: above the envelope the engine itself loses or corrupts the contact (tunnel, fuse, embed), and the
  witness refuses rather than guesses; a ship passing through a wall at 1,000 m/s takes no damage until F3 measures
  more.
- Cost: the sweep reads only cells the hull surface index already holds near the swept box (ADR-0164: 2.8 to 5.9 ms
  worst tick on the capital hulls), and only for pairs whose boxes approach; the body states are already read every
  step (ADR-0006). No whole-hull or all-ship work per step.

## Consequences

- A2 #645 can start: the owner answered D-02 with this recommendation. Its witness takes D2's fields and D3's refusals.
- A4 #647 must not assume an engine contact stream, an impulse, an END event, a stable body order, or one event per
  pair per step.
- C5 #672 must measure a contact-like force (F9) before D-04 is built on.
- B8 #666 inherits F8: removing blocks keeps velocity and drops momentum.
- #599 gains a plate-scale reproduction of an uncommanded response at ground contact (F10) to start from.
- Range recordings are schema 3; the judge still decides contact by the A6 proxy.
- A Valkyrien Skies upgrade must re-run the A1 cases and `VsNativeContactsContractTest`.
