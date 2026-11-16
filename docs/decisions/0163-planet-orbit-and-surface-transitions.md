# ADR-0163: Planet, orbit and surface transitions (staged prototype)

- Status: Accepted for Issue #39's prototype; the contract #40 and #41 build on.
- Date: 2026-11-15.
- Owning issue: [#39](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/39).
- Implementing PR: targeting `develop`; reintegrates the recovered core from PR #706.
- Supersedes the recovered, never-merged ADR-0150 draft
  ([`verification/issue-39-handoff/recovered.patch`](../../verification/issue-39-handoff/recovered.patch) on PR #706).
- Amends ADR-0002 D4 by one lifecycle edge (`DISCOVERED -> RECONCILING`). Keeps the Ship API boundary (ADR-0002 D1).

## Context

Version one needs believable space objects and a recoverable path from space to orbit, atmosphere, a surface world
and back. It does not need spherical voxel terrain. ADR-0126 draws Earth as a rotating cube with a 145 km
half-extent and a 5.8 km atmosphere, and Sol's compressed orbit (SolSeed) moves Earth's centre through
`voidcraft:space` at about 7.8 km/s. The space dimension is 1,024 m tall (ADR-0113). The Overworld already holds
players' builds. Valkyrien Skies 2.4.11's only cross-dimension ship move is its `vs teleport` command, which is
neither incremental nor atomic with Minecraft's or Voidcraft's own saves.

## Decision

### D1. Representation: a surface world per planet, mapped by six face charts

A planet keeps its stable celestial identity (`CelestialKey`); a versioned **planet binding** (`PlanetBinding`)
adds the surface dimension, the drawn half-extent `R`, the atmosphere thickness, six face charts and a mapping
revision. Earth's surface is the existing Overworld. Its six faces map to six distinct `2R`-wide Overworld regions at
one block per surface metre, laid out in the cube texture's 3-by-2 order (`+X, -X, +Y` / `-Y, +Z, -Z`) with 64 m
gutters, the home `+Y` chart centred on the world spawn snapped to a chunk boundary when the binding is first made.
The binding is frozen in `<world>/voidcraft/planets/bindings.dat`: changing a texture, a spawn or a data pack never
moves a saved landing site. No terrain, border or build is generated, cleared or moved. Another planet gets its own
surface dimension under the same contract; the prototype binds only Earth.

Rejected: physical cube terrain in the space dimension (does not fit the build band, cannot rotate as blocks,
disconnects existing Overworld builds); a per-arrival surface instance (contradictory shared geography, ownership and
reconnect problems); one dimension per region (regions are bands of one approach, not worlds). See "Options compared".

### D2. Frames and units

Every position names its frame: global space (`voidcraft:space` world metres), the body frame at a tick (centre,
proper orthonormal rotation, linear and angular velocity, from the existing registry clock: position from
`CelestialRegistry.worldPositionOf`, velocity from the analytic orbit derivative, never from differencing
metre-rounded positions, spin and tilt from the body's look), a face chart `(face, u, v, height)`, the destination
Minecraft world, and ship-local (model) space. Units are metres, seconds, m/s and rad/s at the boundaries; ticks are
converted at the adapters. A body point `b` maps to face `argmax |b_i|` (stable X, then Y, then Z tie order) and chart
coordinates `R·b/m` with `m = max|b_i|`; height is `m - R` (Chebyshev, not spherical). Its inverse is exact. A
chart pose materialises in the surface world at `chartCentre(face) + (u, 64 + h, v)`, so chart axes are world axes
there. Face bases are proper rotations; texture flips are presentation only. `PlanetTransformsTest` holds the golden
cases: every face and shared edge and corner, inverse pose and velocity, determinant +1, the projection Jacobian on
velocities (never on hull dimensions), the orbital phase at a later tick, and coordinates near x = z = 29,999,000.

### D3. Regions of one approach

Upper orbit, low orbit, atmosphere and surface are server-authored height bands of one approach, not dimensions:
for Earth, upper orbit 23,200–46,400 m, low orbit 5,800–23,200 m, atmosphere 512–5,800 m, surface below 512 m, with
128 m hysteresis leaving every band. An airless binding has no atmosphere band. Crossing into upper orbit (46,400 m)
**captures** the hull; climbing past 46,528 m **releases** it. In space the bands are classified by
`PlanetApproach.advance` against the body frame, swept between samples so a fast hull or a moving body cannot skip a
band; on the surface leg by `PlanetApproach.surfaceRegion` from chart height. Region changes are fed back to the crew
from committed state (the action bar). Touchdown is terrain contact under ordinary Valkyrien Skies physics, never a
height threshold.

### D4. The transfer happens at capture and release

A hull cannot be flown to a face moving at 7.8 km/s, so the dimension change happens once at **capture** (space to
the surface world, arriving at `64 + h` metres above the chart) and once at **release** (back to space, at the body's
pose at the release tick). Between them the hull flies ordinary physics in the surface world, relative to the planet.
Capture and release apply an explicit, separate **assistance policy**: the pilot's own velocity is carried into the
chart through the face basis, and the body's orbital and spin carry is neither added nor subtracted
(`captureAssisted` / `releaseAssisted`, refusing a second capture). The pure coordinate transforms (`toSurface` /
`toSpace`) add or remove carry exactly once and are not used for this policy. A target is
`(body, mapping revision, face, u, v)`, never a random point, and release uses the current orbital phase, not the
departure position. Hull blocks, inventory counts and dimensions are never scaled.

### D5. The transfer contract

One `PlanetTransferCoordinator` owns every transfer on the server thread, over engine-neutral ports
(`PlanetTransferPorts`) that `PlanetRuntime` supplies from the live world:

| Stage (durable) | What runs | If interrupted |
|---|---|---|
| allocation | a durable, increasing request sequence is acknowledged before it is used | an unused allocation is a harmless gap |
| `ADMITTED`, `PREPARING` | bounded hull census (128 cells/tick), crew roster, destination check, census chunk tickets (one new chunk a tick, at most 64) | source owns the ship; recovery proves it and releases only this request's tickets |
| `FENCED`, `CHECKPOINTING` | the lifecycle fence (`RECONCILING`, new epoch; stale commands, jobs and physics frames refused) and verification digests of components, power graph and every container in the hull | as above |
| `INTENT_DURABLE`, `INVOKING` | acknowledged before the one native move; the crew must still be aboard and the destination still clear | the move may or may not have happened: always observe, never retry blindly |
| `RECONCILING` | an independent census of both dimensions' shipyard cells, the engine's claimed dimension, and the digests | prove source, prove destination, or quarantine |
| `DESTINATION_READY` | crew placed by UUID; offline crew owed a placement on rejoin; a flushed save of the touched levels (destination first, source last) and the players; resume through the transfer's own rebuilt-index gate | before that save the disk may hold either side (chunk unloads write on their own: a kill after the move was proved `DESTINATION` live); an interrupted save leaves the hull in both worlds, never in neither, and recovery quarantines it |
| `TERMINAL` | a receipt keyed by request identity and fingerprint | a retry returns the recorded result |
| `QUARANTINED` | players disconnected, logins refused, the hull kept fenced, no file deleted or rewritten, then the server stops | the pre-launch guard refuses the world until an operator resolves it; a duplicate left by an interrupted save is safe only because nothing can open it |

Minecraft, Valkyrien Skies and Voidcraft stores are not one atomic database and nothing here claims otherwise.
Recovery reconciles independently durable facts. Voidcraft's domain state is keyed by the stable `ShipKey`,
independently of dimension, so a move neither copies nor rewrites it; the digests prove it unchanged rather than
restore it. Cargo stays in its own containers and players keep their single entity: nothing is redeemable twice.

The engine adapter keeps one native operation behind `ShipTransferPort` (`VsShipTransfer`): it refuses a hull over
512 blocks, more than four occupied shipyard columns, a non-unit scale or a constrained ship before any engine call,
fences the lifecycle, and repairs Valkyrien Skies 2.4.11's zero-velocity body creation once for the armed move only
(`VsTransferReload`). A world with an unresolved transfer opens normally: the composition root's promotion gate keeps
that ship from activating until the coordinator has fenced it and proved its owner, and it fails closed (the ship the
journal names is read at boot on its own, and stays fenced if the runtime or its journal is unavailable). After a
restart Valkyrien Skies loads a ship only near a player or while her own chunks hold tickets, so recovery reads her
saved pose and extent from VS's own save, read-only (`VsSavedTransfer`), tickets exactly those chunks, and fences the
DISCOVERED hull (`ShipTransferPort.handleOf`); the recovery fence waits for that load without a deadline. An unreadable or newer-schema
journal, or a quarantine, keeps the world closed before its save is touched (`PlanetPreLaunch`,
`LevelStorageSourceMixin`).

### D6. Staged, not seamless

The native move makes each crossing client change dimension, and the client shows Minecraft's dimension-change
screen while the destination loads. This prototype is **staged** and says so. A continuous handoff would need a second
client world prepared while the first stays usable, tagged packet routing and a frame-boundary swap; that is #41's
production handoff, not this issue's. The constraints #41 inherits:

- Server ownership and client readiness are separate: no client acknowledgement may decide inventory, hits or physics.
- A preview or held frame is read-only presentation, bounded in lifetime and memory, invalidated on reconnect, cancel,
  resource reload, stale epoch or a quarantine, and never shown as a success the server has not committed.
- Observers left behind see the hull removed exactly once; observers at the destination see it added only at a valid
  epoch. A distant glyph of a hull in the other world is a projection of committed state, never a collidable copy.
- The visual cube (ADR-0126) and the surface world are related by D1's mapping but are not one voxel-continuous body;
  a later spherical or seamless technique can replace the representation behind `PlanetBinding`, `PlanetTransforms`
  and `ShipTransferPort` without changing the journal or the recovery contract.

The prototype's visual proxies are ADR-0126's drawn cube and atmosphere in space and the action-bar region feedback;
no final planet art (#40) is part of it.

### D7. Bounded work and its limits

One transfer at a time; a hull of at most 512 blocks in four occupied columns and 16 passengers; 128 census cells and
one new single-chunk ticket a tick, 64 tickets in all (recovery adds the hull's own columns and her saved position);
1,200 ticks for the pre-admission survey; a manifest bundle of at most 1 MiB; 1,200 ticks for any stage and a
10 s storage deadline. The native move and the flushed save are opaque blocking calls: they are measured, not called
incremental, and capital hulls are refused rather than moved. The destination check never clears terrain: a surface
destination below the build height and a space destination overlapping the space build band are refused before
mutation (the obstruction walk they would need is #41's). Seated players and non-player entities aboard are refused by
name. Admission is developer-only (`/voidcraftdev planet ...`, `-Dvoidcraft.devCommands=true`, permission 4);
recovery of an unresolved transfer always runs.

## Options compared

| Concern | Surface world + face charts (chosen) | Cube terrain in space | Per-arrival instance |
|---|---|---|---|
| VS lifecycle and precision | one qualified dimension move per crossing; ships stay near world origin scales on the surface | no crossing, but bodies at 1.5 Mm and 7.8 km/s | one move per crossing, plus instance creation |
| Multi-deck ship state | `ShipKey`-keyed domain state untouched; digests prove it | untouched | untouched, but instance teardown must not retire it |
| Entities and crew | UUID roster, placement, owed placement on rejoin | none needed | as chosen, plus instance ownership |
| Chunks | ordinary Overworld chunks; bounded census tickets | planet-size storage in a 1,024 m band | fresh instance chunks every arrival |
| Rendering | ADR-0126 cube in space, ordinary terrain below; staged crossing | rotating terrain impossible as blocks | as chosen |
| Saves | Minecraft, VS and Voidcraft stores reconciled, never assumed atomic | one store | instance saves and cleanup |
| Reconnect | durable crew record and pre-launch guard | n/a | instance lookup on login |
| Failure | journal, observe-before-decide, quarantine | n/a | as chosen, plus orphaned instances |
| Future evolution | representation replaceable behind binding/transforms/port | locks the representation | conflicts with persistent shared surfaces |

## Evidence

Unit: `PlanetTransformsTest`, `PlanetApproachTest`, `PlanetTransferCoordinatorTest`, `PlanetRecoveryTest`,
`PlanetJournalTest`, `PlanetBindingStoreTest`, `PlanetRecoveryGuardTest`, `VsShipTransferTest`,
`VsTransferCommandTest`, `VsTransferConstraintsTest`, `VsTransferReloadTest`, `VsDimensionLifecycleTest`,
`ShipLifecycleStateTest`. Live: `scripts/planet-transition-smoke.py` judged by `scripts/planet-transition-judge.py`;
results, measurements and hardware are in
[`verification/issue-39-planets/runtime/README.md`](../../verification/issue-39-planets/runtime/README.md).

## Consequences

- #40 builds planet visuals and categories on `PlanetBinding` without touching the transfer contract.
- #41 replaces the staged crossing with a continuous handoff and owns flight to a moving body, the obstruction walk
  below the build height and in the space band, and non-player passengers.
- A quarantined world needs an operator: no automatic unquarantine exists.
