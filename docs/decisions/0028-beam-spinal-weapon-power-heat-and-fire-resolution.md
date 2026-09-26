# ADR-0028: Beam/spinal weapon power, heat, and the split fire-validate/fire-resolve pipeline

- **Status:** **Proposed** — beam and spinal mounts register as component types drawing
  same-tick transient power exactly like Issue #21's shield emitters; a mount's capacitor,
  heat, and cooldown advance each tick through pure math mirroring `ShieldPowerMath`, with
  sustained overheat queuing budgeted self-damage; a fire request is validated and its
  resource cost committed synchronously from the station pipeline in P3, but the actual
  ray/hit resolution is deferred to a new P7 step that reads the tick's settled frame and
  submits straight into the existing Issue #24 `DamageEngine`, which already sequences shield
  frequency then hull/component consequences. Proved by unit, golden-frame, station-handler,
  and fake-adapter end-to-end tests on every `./gradlew build`.
- **Decision date:** 2026-08-21
- **Owner:** [Issue #25](https://github.com/CrazyMan28/voidcraft-prime/issues/25)
- **Prerequisites:** [ADR-0016](0016-power-generation-storage-allocation.md),
  [ADR-0018](0018-station-sessions-leases-and-the-shared-command-surface.md),
  [ADR-0022](0022-shield-frequency-warfare-and-impact-feedback.md),
  [ADR-0027](0027-authoritative-production-damage-engine.md)
- **Verification harness:** `WeaponPowerHeatMathTest`, `WeaponExtensionCodecTest`,
  `WeaponTypesTest`, `WeaponRaycastGoldenTest`, `WeaponSystemTest`, `WeaponSystemFireTest`,
  `WeaponFireHandlerTest`, `WeaponFireIntegrationTest`, `WeaponBootstrapWiringTest`, and every
  pre-existing power/shield/damage/station suite (proved unchanged) on every `./gradlew build`

## Context

Issue #25's goal is the first weapon whose shots consume real resources and produce real
shield/hull/component outcomes, built entirely on collaborators #16, #22, and #24 already
finished and merged. Three design questions were not answered by any prior ADR: how a weapon
draws power (a new wired node, or an attached load like a thruster or emitter?), when in the
tick a fire command actually resolves its hit (the station pipeline dispatches `ACTION`
commands in P3, well before this tick's frame/power/heat state has settled), and whether a new
ray/voxel intersection needs to be built at all. This ADR records the answers so a later
reader does not have to reverse-engineer them from the diff.

## Decision D1 — A weapon mount is an attached power load, not a wired graph node

`WeaponTypes.BEAM_MOUNT`/`SPINAL_MOUNT` follow ADR-0016 D7's same-tick-transient idiom exactly
as shield emitters do: `WeaponSystem.declareDemand` reserves `WeaponPowerHeatMath.demand(...)`
watts against `PowerAllocationSystem` in P3, and `PowerAllocationSystem.attachedLoads()` gains
a third loop — beside actuators and shield emitters — recognizing both weapon types by physical
adjacency to the ship's generation, not by conduit-routed graph membership. A weapon is a
physically-placed mount players bolt to a hull, not a wired power block; treating it as a
`PowerTypes.CONSUMER` graph node would have forced conduit runs to every turret for no gameplay
reason ADR-0016 or this issue names. `isLoad()`/`defaultPriority()` in the same class recognize
both types too, defaulting weapons to `PowerPriority.HIGH` alongside actuators — a weapon that
silently loses power to a lower-priority consumer mid-fight is exactly the surprise ADR-0016's
priority mechanism exists to make a deliberate crew choice rather than an accident.

## Decision D2 — Fire validation (P3) and fire resolution (P7) are two different methods

The station command pipeline dispatches queued `ACTION` commands — `weapon.request_fire`
included — from `StationTickDriver.ingest`, itself called during `startTick`, tagged
`@CalledIn(P3_INGEST_COMMANDS)`. `DamageTickDriver.submit` is tagged
`@CalledIn(P7_RESOLVE_INTERACTIONS)` and its real call sites (`resolveQueued`/`commitResolved`)
run in `endTick`, after this tick's power/heat/frame state has settled. A single method that
validated a fire request and resolved its hit in the same call, invoked from the station
handler, would therefore resolve the ray against a stale or not-yet-current frame — exactly
the "current frame" language the issue's acceptance criteria insist on.

`WeaponSystem` splits the two: `requestFire` (called from `WeaponFireHandler.apply`, itself
dispatched in P3) validates lease-independent state — component existence/operating state, arc
tolerance, cooldown, capacitor charge, heat — and, on success, commits the shot's resource cost
immediately (an `ACTION` handler is expected to mutate authoritative state synchronously,
exactly like `ReactorScramHandler` does), then queues a `PendingFire` record rather than
resolving anything. `resolveFire`, called once per active ship from `VoidcraftBootstrap.endTick`
immediately before `damageDriver().resolve()` — mirroring `ShieldPowerSystem`'s own P7/P8
`planImpact`/`commitImpact` split — drains that ship's queue, re-reads the ship's current frame
via `ShipStatePort.frameOf`, performs the raycast, and calls `DamageEngine.submit` directly
(a domain-to-domain dependency; `WeaponSystem` cannot depend on the application-layer
`DamageTickDriver`). A miss still costs the shot: resource commitment happens in P3 regardless
of what P7 finds, matching how a real capacitor discharges whether or not the beam connects.

## Decision D3 — `WeaponRaycast` is new; no ray/voxel utility existed to reuse

`ShipLocatorPort`/`ShipBlockPort` expose only point-in-chunk-claim, AABB-vs-ships, and one-cell
sampling — no ray march against a ship's occupied cells exists anywhere in the codebase before
this issue, and `ShieldClassifier`'s own doc comment says plainly "no block is sampled, no mesh
is intersected" for exactly this reason. `WeaponRaycast.cast` walks whole-cell steps from a
ship-local origin along a direction, sampling through `ShipBlockPort.sample` and bounded by the
caller's `maxTravelCells` — no cell is ever sampled beyond that bound, the same discipline every
other bounded Ship API read in this codebase follows. It takes the tick's already-resolved
`ShipFrame` only to convert the final hit into a world point for the `DamageRequest`; the walk
itself is entirely ship-local, so it is correct for a moving or rotating ship without any
special-casing, proved by `WeaponRaycastGoldenTest`'s translated/rotated/moving/large-coordinate
cases mirroring `ShieldClassificationGoldenTest`.

**Amended by [Issue #226](https://github.com/CrazyMan28/voidcraft-prime/issues/226)
(2026-09-26): the walk no longer stops at the firing ship.** As first written, the ship-local walk
above was the *only* walk, so a beam or spinal shot could only ever produce a request against its
own shooter's hull and energy weapons never struck another ship. `resolveFire` now walks twice.
`WeaponRaycast.cast` still walks the shooter's own cells, starting outside the firing mount, so the
shooter's own hull still occludes its own shot. The world segment from the mount to wherever that
walk stopped — the first own-hull cell, or the shot's maximum range — is then swept against every
other ship whose claim it crosses by `ShipSegmentSweep`, the same sweep Issue #108's swept contact
fuse uses (ADR-0055 D4): candidates from `ShipLocatorPort.shipManagingChunkAt` every half metre,
then an exact `SegmentCellWalk` in each candidate's own frame. A foreign cell met on that segment
is nearer than anything the own-hull walk found by construction, so it is the hit. Coordinates
cross between ship frames only through each ship's own `ShipFrame.toModel`/`toWorld`.

A foreign hit is submitted against the **struck** ship: its own bound frame version, a sequence
minted against it (ADR-0055 D5), and an impact anchored at the struck cell's centre for the reason
ADR-0055 D4 gives. Its shields then classify it exactly as they would a torpedo, and the request
reaches `DamageSubmitObserver`, so the struck crew reads the shooter as hostile (ADR-0053). A
struck ship with no frame bound this tick still stops the ray but receives nothing, mirroring the
fuse's identical early exit. The tracer's endpoint stays shooter-local: the struck face, carried
back along the shooter's own segment. `ShipLocatorPort.shipsIntersecting` is deliberately not the
candidate search: the fake adapter answers it from each ship's anchor alone, so a thin ray would
miss a hull it passes straight through. The cost is at most `ceil(range / 0.5) + 1` locator
queries per shot — 513 for a 256-cell spinal — plus one capped walk per candidate. Proved by
`CrossHullBeamIntegrationTest` against the real Ship API fake: identity and half-turned targets,
own-hull occlusion, the tracer endpoint, matched and mistuned target shields, and IFF.

## Decision D4 — Presentation and the dedicated-server/two-client harness are deferred

The issue's acceptance criteria 6 ("beam/impact visuals and audio match authoritative
endpoints...") and the dedicated-server/two-client half of criterion 7 are **not** delivered by
this ADR. No sound/particle registration or client networking of any kind exists anywhere in
this mod yet — building the first one is a substantial, separable unit of work that depends on
the fire pipeline this ADR delivers existing first. Rather than half-build unused packet classes
or an empty presentation hook ahead of that work, this issue ships the complete
server-authoritative pipeline (draw power, accumulate heat, validate a request against every
named constraint, resolve a real ray against a real ship, and produce a real shield/hull
consequence through the unmodified Issue #24 pipeline) and leaves those two criteria for a
follow-up issue, named on the tracking issue itself rather than silently dropped.
