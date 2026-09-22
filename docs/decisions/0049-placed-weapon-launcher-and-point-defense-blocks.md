# ADR-0049: Placed weapon, launcher, and point-defense blocks — forward axis is the facing, and the magazine-association gap

- **Status:** **Proposed** — `WeaponDiscoveryRules`, `LauncherDiscoveryRules`, and
  `PointDefenseDiscoveryRules` register five new placeable blocks (`voidcraft:beam_mount`,
  `spinal_mount`, `launcher_mount`, `launcher_magazine`, `pointdefense_mount`), wired into
  `VoidcraftBootstrap` exactly as ADR-0046 wired the thruster rules and ADR-0048 wired the shield
  emitter rule. A mount's ship-local forward axis is its block facing directly — unlike a
  thruster's opposed thrust axis — because a weapon, launcher, or point-defense mount's facing
  already *is* the direction it aims, fires, or engages along. A magazine cannot know a real
  launcher's `ComponentKey` at discovery time, so it is authored unassociated and a new
  `LauncherMagazineAssociationSystem` assigns it the nearest operational launcher on its own ship,
  reacting to placement/removal exactly as `ShieldSystem` reconciles region association. Proved by
  discovery-rule unit tests, block-registration parity tests, and fake-adapter placement
  integration tests (facing parity, refusal, rotation, breaking, power adjacency, persistence
  across reload, an oracle comparison against the fixture-installed equivalent, a real fire/engage
  through the unmodified production pipeline, and the magazine-association rule including its
  negative case) on every `./gradlew build`.
- **Decision date:** 2026-09-22
- **Owner:** [Issue #132](https://github.com/CrazyMan28/voidcraft-prime/issues/132)
- **Prerequisites:** [ADR-0027](0027-authoritative-production-damage-engine.md),
  [ADR-0028](0028-beam-spinal-weapon-power-heat-and-fire-resolution.md),
  [ADR-0029](0029-beam-fire-presentation-and-combat-verification-harness.md),
  [ADR-0036](0036-guided-weapons-lock-contract-and-point-defense.md),
  [ADR-0046](0046-placed-thruster-orientation-and-discovery-refusal.md),
  [ADR-0048](0048-shield-emitter-block-placement-and-region-association.md)
- **Verification harness:** `WeaponDiscoveryRulesTest`, `LauncherDiscoveryRulesTest`,
  `PointDefenseDiscoveryRulesTest`, `MagazineExtensionCodecTest`, `WeaponPlacementIntegrationTest`,
  `LauncherPlacementIntegrationTest`, `PointDefensePlacementIntegrationTest`,
  `ClientAssetCompletenessTest`, and every pre-existing weapon/launcher/point-defense/power suite
  (proved unchanged) on every `./gradlew build`

## Context

ADR-0028, ADR-0029, and ADR-0036 built the whole weapon, launcher, and point-defense simulation —
power/heat, fire validation and resolution, guided flight, and interception — entirely on
`fixture install`-authored components. `WeaponTypes`, `LauncherTypes`, and `PointDefenseTypes`
registered five component types and no block for any of them. ADR-0010 D1 always intended a later
gameplay issue to register each block's discovery rule together with the type it implements —
ADR-0046 was that issue for propulsion, ADR-0048 for shields — and this is that issue for combat.

## Decision D1 — A mount's forward axis is the facing itself, not its opposite

`ThrusterDiscoveryRules.thrustAxisOf` negates: a nozzle's facing is where exhaust leaves, and the
force on the hull is the opposite. A weapon, launcher, or point-defense mount has no equivalent
"reaction" relationship to negate. `WeaponKind.SPINAL`'s own javadoc says a spinal weapon "must
fire along the mount's placed forward axis exactly" — the placed axis *is* the aim direction.
`LauncherSystem.requestLaunch` checks a requested aim direction's angle against
`record.placement().forward()`'s own arc tolerance the same way `WeaponSystem` does, and
`PointDefenseSystem.engageMount` reads `record.placement().forwardInWorld(frame)` as the axis its
`fieldOfFireMilliDegrees` cone is centred on. All three therefore use `BlockFacingAxes.shipLocalAxis`
directly — the un-opposed half of the same named conversion boundary ADR-0046 established — rather
than `opposedShipLocalAxis`. `WeaponMountBlock`/`LauncherMountBlock`/`PointDefenseMountBlock` place
with `context.getNearestLookingDirection()` (not `.getOpposite()`, unlike `ThrusterBlock`), so a
mount aims where its placer was looking: standing inside a hull and aiming through a gap in the
plating points the barrel out through that gap.

## Decision D2 — Spinal extent: a single-cell component, no multi-block run

The issue asked this class to "confirm how the merged code expresses a spinal weapon's extent and
make the block authoring match it — a multi-block run, a single mount with a declared length, or
whatever is actually there." **There is neither.** `WeaponKind` has exactly two values, `BEAM` and
`SPINAL`; `WeaponExtension` carries `(typeId, kind, frequencyDeciGhz, state)` and no length or
extent field of any kind; `WeaponTuning.spinalDefaults()` sets `arcToleranceMilliDegrees` to zero
— a firing-arc tolerance, not a physical run length — which is what actually gives a spinal mount
its "fixed axis" behaviour: `WeaponSystem.requestFire` refuses any aim direction that is not
exactly the mount's placed forward axis. `WeaponRaycast`'s own `case SPINAL ->
WeaponTuning.spinalDefaults()` does no cone or alignment math distinct from a beam mount's. A
spinal mount is therefore a single-cell component authored by the same `WeaponDiscoveryRules`
function a beam mount is, differing only in `WeaponKind` and requiring zero arc tolerance to fire
at all — there is no "run" to model, and inventing multi-block geometry here would be new ground
with no precedent anywhere in the merged simulation code, which this issue's non-goals ("no changes
to fire resolution... ADR-0028... merged") rule out.

## Decision D3 — A magazine is authored unassociated; `LauncherMagazineAssociationSystem` assigns it

`MagazineExtension.feedsLauncher()` was a bare `ComponentKey` before this issue: a required,
non-optional link to the launcher a magazine feeds. `LauncherSystem.magazineFeeding` treats it as
already-decided data — a linear scan for a magazine whose `feedsLauncher` equals the launcher in
question — and never computes adjacency or compartment membership itself. Nothing in ADR-0036
names a mechanism for how that link gets set; every existing caller (`LauncherSystemTest`,
`LauncherFireIntegrationTest`, `DevFixtureRig`) sets it by hand, because a fixture rig author
already knows which launcher a magazine belongs to.

A placed magazine's discovery rule does not. `ComponentDiscoveryRule` is a pure function of one
`BlockSample` with no access to a ship's other components — the same limitation
`ShieldDiscoveryRules`' own javadoc documents for region association ("it cannot classify a
position into a region... `ShieldSystem` does that itself, reacting to `ComponentListener` events
— see ADR-0048"). Authoring a magazine that always names some arbitrary real launcher's key would
risk silently misfeeding a nearby unrelated launcher; authoring one against a fabricated key that
happens not to collide with a real component would leave a required field lying about being
associated at all.

This issue changes `feedsLauncher` to `Optional<ComponentKey>` — a pattern already used throughout
this codebase for "may not be known yet" component references (`ComponentFault.component`,
`TopologyInvalidation.component`, `ComponentRegistry.byRegion`'s own cursor). `MagazineExtensionCodec`
persists `Optional.empty()` as the sentinel long `0`, which is safe because `ComponentKey` itself
refuses zero. `LauncherDiscoveryRules`' magazine rule authors every placed magazine loaded and
`feedsLauncher = Optional.empty()`.

**The association rule itself, since nothing in the merged code answers it:**
`LauncherMagazineAssociationSystem` implements `ComponentListener` exactly as `ShieldSystem` does,
marking a ship's magazines dirty when a *physically discovered* launcher mount or magazine is
registered, removed, or changes owning ship (an explicitly/fixture-registered one is ignored,
mirroring `ShieldSystem.markIfPhysicalEmitter` — a fixture rig's deliberate wiring must not be
silently overridden). `reconcile(ShipHandle, TickStamp)`, called once per ship per tick from the
same P6 pass `LauncherSystem.solve` runs in, clears that dirty bit: every magazine on a dirty ship
whose `feedsLauncher` is empty or names a launcher that no longer exists or is not
OPERATIONAL/DEGRADED is assigned the **nearest OPERATIONAL/DEGRADED launcher mount on the same
ship, by ship-local cell distance, ties broken by the lower cell in x, then y, then z order**. A
magazine already feeding a live, operational launcher is left alone even if a nearer one now
exists, so a deliberate future rewiring command is never silently undone by placing one more
launcher nearby. A ship with no operational launcher leaves every magazine unassociated —
`LauncherSystem.requestLaunch` already refuses a launch with no magazine feeding it, so an
unassociated magazine simply cannot supply ammunition, which is the negative case the issue's
required tests name and `LauncherPlacementIntegrationTest.magazineWithNoLauncherStaysUnassociated`
proves. `LauncherPlacementIntegrationTest.breakingTheFedLauncherReassociates` proves the
reassignment case; `magazinePicksTheNearerLauncher` proves the tie-break is not "first placed".

This is a genuine design decision this issue makes, not a rule read off merged code — named here,
as the issue's own required documentation, rather than silently invented.

## Decision D4 — New block ids; `ProductionMaterialCatalog` prices them uniformly

Unlike `voidcraft:thruster` or `voidcraft:shield_emitter`, no prior issue priced a weapon,
launcher, or point-defense block — `ProductionMaterialCatalog` named no such path before this
issue. Five new ids are minted: `beam_mount`, `spinal_mount`, `launcher_mount`,
`launcher_magazine`, `pointdefense_mount`, all priced under the same shared `ship_system` material
profile every other component block already uses. A magazine that cooks off when destroyed was
considered — `voidcraft:volatile_ordnance` exists as a precedent shape — and rejected: it is
hand-registered only for `minecraft:tnt` with its own real `SecondaryBlast` payload, nothing in the
merged launcher/magazine domain code models a magazine taking or dealing secondary damage, and
this issue's non-goals put fire-resolution and damage-admission changes explicitly out of scope.

## Decision D5 — Uniform defaults, stated explicitly, matching D5 of ADR-0046

A freshly placed mount authors uniform ratings, exactly as ADR-0046 D5 chose for thrusters and
`PowerDiscoveryRules` chose for watts: per-block rating variation is later content. A beam or
spinal mount starts at `WeaponDiscoveryRules.DEFAULT_FREQUENCY_DECI_GHZ` — the exact midpoint of
the shared shield-frequency design range (1.0..100.0 GHz), so a freshly placed mount starts neither
trivially easy nor trivially hard to match against a shield tuned anywhere in the band. A launcher
mount and magazine both default to `MunitionKind.TORPEDO`, matching `DevFixtureRig`'s own fixture
default so a block-built rig is directly comparable to the oracle. A point-defense mount authors
`PointDefenseState.initial()` unchanged (`PointDefenseMode.AUTO`, cold, off cooldown) — nothing
about placement changes that default.

## What this does not decide

- **No change to fire resolution, damage admission, guidance, lock quality, point-defense
  engagement, or protection policy.** ADR-0027, ADR-0028, ADR-0029, and ADR-0036 stay as accepted.
  `WeaponPlacementIntegrationTest.blockBuiltBeamFiresThroughTheRealPipelineAndDamagesTheTarget`
  fires a block-built mount through the unmodified `WeaponSystem`/`DamageEngine` chain rather than
  re-deriving any of it.
- **No client tracer/beam or point-defense presentation changes.** ADR-0029/ADR-0043 already own
  presentation; this issue only makes the underlying component placeable.
- **No live dedicated-server/two-client combat harness.** ADR-0029's own harness
  (`verification/issue-25-weapon-combat`) already proves live fire against a fixture-installed rig;
  this issue's block-placement path is proved by the fake-adapter integration tests above rather
  than a second live harness, in the same proportion Issue #130/#131 proved their own placement
  paths without one.
- **No station/command mechanism for a player to explicitly rewire a magazine's launcher.**
  `LauncherMagazineAssociationSystem`'s nearest-launcher rule is the only association mechanism
  this issue adds; a manual override command, if wanted, is later content this decision does not
  preclude (the "already-associated magazines are left alone" rule exists precisely so such a
  command's choice would not be silently undone by the automatic reconciler).
- **No ammunition crafting, resupply, or economy**, matching the issue's own non-goals.
