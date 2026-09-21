# ADR-0036: Guided weapons, the lock/guidance contract, and point defense

- **Status:** **Proposed** — launchers and magazines register as component types drawing
  same-tick transient power exactly like Issue #25's beam/spinal mounts and Issue #21's shield
  emitters; a launch is validated and its ammunition/heat/cooldown cost committed synchronously
  in P3 (mirroring `WeaponSystem`'s split), while the actual projectile is a pure domain object
  ticked in P7 by a new `ProjectileSystem` — guided by an explicit `LockQualityProvider` port
  rather than raw enemy state — and detonates into the unmodified Issue #24 `DamageEngine`. Point
  defense resolves interception directly against an incoming projectile with a deterministic,
  replay-safe chance roll, never modeling an interceptor round of its own. Presentation is a
  periodic snapshot stream plus one-shot causal events, mirroring the ADR-0022/0023 shield-impact
  pipeline's transport and client-receiver halves; its renderer was deliberately deferred here and
  built by Issue #153, which also put munition identity on the causal payload. Proved by
  unit, golden-math, station-handler, client-decode, and fake-adapter end-to-end tests on every
  `./gradlew build` (the whole-repo suite stands at 1983 tests, 0 failures, of which this issue
  contributes 162 new `@Test` methods across 36 new files — an earlier revision of this line said
  "154 tests", which was the `voidcraft-adapter-fake` module's own figure, not the repository's),
  plus a live dedicated-server fixture-rig smoke test for the new component types (Task 18).
- **Decision date:** 2026-08-22
- **Owner:** [Issue #26](https://github.com/CrazyMan28/voidcraft-prime/issues/26)
- **Prerequisites:** [ADR-0002](0002-boundaries-authority-tick-thread-model.md),
  [ADR-0016](0016-power-generation-storage-allocation.md),
  [ADR-0022](0022-shield-frequency-warfare-and-impact-feedback.md),
  [ADR-0023](0023-client-shield-impact-presentation.md),
  [ADR-0027](0027-authoritative-production-damage-engine.md),
  [ADR-0028](0028-beam-spinal-weapon-power-heat-and-fire-resolution.md),
  [ADR-0029](0029-beam-fire-presentation-and-combat-verification-harness.md)
- **Verification harness:** `ProjectileMotionMathTest`, `ProjectileStateTest`, `LockQualityTest`,
  `LauncherPowerHeatMathTest`, `MagazineStateTest`, `PointDefenseEngagementMathTest`,
  `ProjectileSpatialIndexTest`, `ProjectileRegistryTest`, `DefaultLockQualityProviderTest`,
  `ScriptedLockQualityProviderTest`, `LauncherSystemTest`, `ProjectileSystemTest`,
  `PointDefenseSystemTest`, `LauncherExtensionCodecTest`, `MagazineExtensionCodecTest`,
  `PointDefenseExtensionCodecTest`, `ProjectileSnapshotPacketTest`, `ProjectileEventPacketTest`,
  `GuidedWeaponsBootstrapWiringTest`, `GuidedWeaponsTickPipelineWiringTest`,
  `LauncherFireIntegrationTest`, `GuidedProjectileIntegrationTest`, `PointDefenseIntegrationTest`,
  `LauncherPersistenceIntegrationTest`, `PointDefensePersistenceIntegrationTest`,
  `ProjectileLifecycleEdgeCaseTest`, `LauncherThreatTest`, `ProjectilePayloadThreatTest`,
  `ProjectileDensityBenchmarkTest`, `PointDefenseDensityBenchmarkTest`, `ProjectileTracksTest`,
  `ProjectileClientStateTest`, and every pre-existing
  power/shield/damage/station suite (proved unchanged) on every `./gradlew build`; a live
  `/voidcraftdev fixture install` smoke test in
  [`verification/issue-26-guided-weapons-point-defense`](../../verification/issue-26-guided-weapons-point-defense/README.md);
  real client screenshots of the Issue #153 renderer, near/far/culled/side-by-side and disappearing
  on every terminal event, in
  [`verification/issue-153-projectile-vfx`](../../verification/issue-153-projectile-vfx/README.md)

## Context

Issue #26 is the first munition whose flight is simulated rather than resolved on the same tick
it is fired, and the first weapon whose targeting depends on an explicit, injectable quality
signal rather than the firer reading target state directly. It builds entirely on collaborators
already merged: #16 (power), #22/#23 (shield frequency and its client presentation pipeline), and
#24/#25 (the damage engine and the beam/spinal fire-validate/fire-resolve split). Five design
questions recur across this issue's eighteen tasks and are recorded here so a later reader does
not have to reverse-engineer them from eighteen commits' worth of diff.

## Decision 1 — A projectile is a domain-simulated world-space object, never a Fabric `Entity`

`ProjectileState` (`voidcraft-model`) and the `ProjectileRegistry`/`ProjectileSystem` that own its
lifecycle (`voidcraft-domain`) never import a Minecraft or Fabric type — the same "no Minecraft
types in domain" rule ADR-0002 already enforces for every other authoritative system in this
codebase. `ProjectileSystem.tick` is called once per loaded dimension per tick (projectiles are
world-space and dimension-scoped, not ship-scoped, unlike `WeaponSystem`), advancing guidance,
motion integration (`ProjectileMotionMath.integrate`), range/fuse checks, and ship-volume collision
entirely in plain Java. A vanilla `Entity` would have meant fighting Minecraft's own entity
tracking, chunk-loading, and physics for something this codebase already has a bounded, tested
alternative to (`ShipBlockPort.sample`), and would have put Minecraft types directly in the one
module ADR-0002 forbids them from.

Presentation mirrors the ADR-0022/0023 shield-impact pipeline exactly rather than entity tracking:
`ProjectileEffectHook` (domain interface, default no-op methods: `onLaunch`, `onImpact`, `onMiss`,
`onIntercept`, `onSnapshot`) is notified from `ProjectileSystem`/`LauncherSystem`/`PointDefenseSystem`
on commit; `ProjectileBroadcastHook` (`voidcraft-bootstrap`) converts each event to plain values and
calls `ProjectileBroadcast` (`voidcraft-adapter-fabric`), which sends one of two packets. A
one-shot **event** (`ProjectileEventPacket`, `CHANNEL="voidcraft:projectile_event"`, `ENCODED_BYTES
= 33`: a visual id, an event-kind ordinal, and three world-space doubles) covers launch, impact,
miss, and intercept — moments, sent once. A repeating **snapshot** (`ProjectileSnapshotPacket`,
`CHANNEL="voidcraft:projectile_snapshot"`, `ENCODED_BYTES = 44`: a visual id, three world-space
doubles, three velocity floats) covers in-flight trajectory, sent every `ProjectileSystem
.SNAPSHOT_INTERVAL_TICKS` (4) ticks per live round rather than every tick, bounding network cost
against this issue's own density acceptance criterion. Both payloads carry only a `ProjectileKey`
visual id — unlike `ShipKey`, never documented as a forbidden client-facing value — and neither
declares `target`, `ownerShip`, `sourceLauncher`, `lastQuality`, or `shipKey`; `ProjectilePayloadThreatTest`
proves this by reflection rather than by comment. A `MunitionKind` field was carried on the
snapshot payload through Task 15 and removed in Task 16's fix round once review found a munition's
family never changes over one flight and therefore belongs only on the one-shot `ProjectileLaunchEvent`
a client already receives first — the periodic stream shrank by one byte rather than solving a
problem (a live `ProjectileState` reverse-lookup) that did not need solving.

**Both halves of that mirror are wired; only the renderer is deferred.** `ProjectileBroadcast` gates
every send on `ServerPlayNetworking.canSend(player, CHANNEL)`, which Fabric answers true for only
after a client has declared a receiver on that channel — so a server-only presentation chain is not
a partially-built feature, it is an inert one, and a whole-branch review found exactly that state
here. `ProjectileClientNetworking.registerAll()` (`voidcraft-adapter-fabric-client`) is therefore
called from `VoidcraftClientBootstrap` beside `ShieldImpactClientNetworking.registerAll()`; it
registers both channels, decodes each payload defensively (an event-kind ordinal a client does not
recognise is dropped, never thrown out of the network thread), and hands it to
`ProjectileClientState`, which holds a bounded `ProjectileTracks` (`voidcraft-client`): each live
round's two most recent authoritative world position/velocity samples keyed by its visual id, each
stamped with the client tick it arrived on, capped at 256 with least-recently-updated eviction,
plus a 64-entry ring of recent causal moments. A flight-ending event pins the round exactly to the
committed position and then drops its track; join and disconnect clear the whole store, exactly as
`ShieldImpactClientState.reset` does. `ProjectileClientStateTest` proves this across the real
encoder/decoder pair; `ProjectileTracksTest` proves the bounds.

Issue #152 added the presentation policy a renderer draws from, in the same engine-agnostic type.
Snapshots land every `SNAPSHOT_INTERVAL_TICKS` (mirrored client-side as
`ProjectileTracks.EXPECTED_CADENCE_TICKS`, pinned to the domain constant by
`ProjectileSnapshotCadenceWiringTest` in `voidcraft-bootstrap`), so a round drawn raw would hop
200 ms at a time. `ProjectileTracks.sample` instead draws a round one cadence behind its latest
sample, interpolating from the previous sample to the latest over exactly that cadence; past the
expected next arrival it extrapolates along the latest velocity for at most
`MAX_EXTRAPOLATION_TICKS` (two cadences), then holds, and `HOLD_TICKS` later the track is stale and
`expire` — called from the client tick — drops it, so a round that left interest mid-flight stops,
holds for a second, and vanishes rather than being drawn frozen for ever. Whatever the round was
being drawn at when a new sample arrives becomes a correction absorbed over
`CORRECTION_WINDOW_TICKS`; when the round had been drawn further along than the new segment reaches
(a snapshot more than one cadence late), the window stretches — up to `MAX_CORRECTION_TICKS` — so
the round holds still until the truth catches up instead of flying backwards. Early, late, and
direction-changing arrivals therefore converge smoothly; an out-of-order sample is ignored; a lone
sample (a round entering interest mid-flight) is drawn from velocity extrapolation until a second
arrives; a sample landing after the round was already held drops the now-meaningless previous
sample and resumes from the new one; a disagreement wider than `SNAP_CORRECTION_CADENCES` cadences
of travel (a lag-spike burst) snaps rather than sliding many times faster than the round; and a
committed event's position always wins. The client still simulates nothing — no collision, fusing,
guidance, or intercept decision exists on this side — and the store stays at two samples per track
with O(1) sampling into a caller-owned `ProjectilePose`; the allocation-free per-frame path for the
renderer is `forEachTrack` with `Track.sample`.

Issue #153 built the renderer this decision had named as deferred, and closed the one gap that made
it impossible: `ProjectileEventPacket` carried no munition kind, so a client could not tell a torpedo
from any other round by construction. The causal payload now carries a `MunitionKind` ordinal — one
byte, on the one-shot moment, leaving the high-frequency snapshot payload untouched — decoded as
defensively as every other ordinal here: an ordinal a client cannot read drops the round's
*identity*, never the round, because the position it arrived with is authoritative either way.
`ProjectileTracks.Track` holds that ordinal for the life of the flight, learned once from the launch
(parked, bounded, until the first snapshot creates the track, because the staggered cadence means the
launch almost always lands first) and dropped with the track on a terminal event and on `reset`, so
a re-minted visual id can never inherit a family. A *parked* identity — one whose round has no track
yet — is deliberately not aged out by `expire`, which prunes tracks only: there is no arrival to
measure its staleness against, a visual id never repeats within a server's lifetime, so a snapshot
arriving under it later is the same round and its family is still true, and the two cases where an id
genuinely may be re-used (a reconnect, and ids re-minted while this client was away) both run through
`clear`. The `MAX_TRACKS` cap is what bounds a parked identity nobody ever snapshots, and
`ProjectileTracksTest` pins that lifetime rather than leaving it to a comment. A round whose launch this client never
heard — one that joined or came into interest mid-flight — is drawn as `MunitionVisualStyle`'s
default family rather than not drawn.

`ProjectileRenderer` (`voidcraft-adapter-fabric-client`) then follows `WeaponBeamRenderer`'s exact
shape: geometry resolved before any buffer begins, `AFTER_TRANSLUCENT`, depth writes off, additive
blending because an engine glow is emitted light. A round is two crossed quads along its own heading
plus a camera-facing engine glow, scaled by a fixed per-family table (`MunitionVisualStyle`), so no
per-round mesh is ever built; the heading is `ProjectilePose`'s, which is the authoritative velocity
interpolated, never a client guess. Level of detail is `ProjectileBodyDetail`: past a family's own
threshold only the glow draws, and past `ProjectileBroadcast.INTEREST_RADIUS_METRES` nothing does,
that being the radius inside which a client was told about the round at all. The per-frame worst case
is `ProjectileTracks.MAX_TRACKS × MunitionVisualStyle.QUADS_PER_ROUND`, derived from the cap rather
than stated beside it and pinned by `ProjectileRendererTest`, so the cost follows live tracks and
never rounds fired. The client still decides nothing: no collision, fusing, guidance, or intercept
exists on this side, `voidcraft-client` still names no Minecraft type, and the renderer draws only
what `ProjectileClientState.tracks()` was told.

What remains **not** built, named here rather than left to be discovered: exhaust trails, a launch
flash, and impact explosions, which Issue #153 puts out of scope as separate issues, and any
projectile HUD. A "point-defense round" is also not a drawable object and was never one — point
defense resolves interception directly against an incoming projectile (Decision 3) and never models
an interceptor round of its own, so the visual distinction Issue #153 asks for is between the
`MunitionKind` families a launcher actually fires.

PR #180 left Issue #153 open for two things review cannot settle: real client evidence, and a call
only the repository owner could make. Both are now resolved. `verification/issue-153-projectile-vfx/`
holds real client screenshots — a torpedo and a missile each near (full detail) and past their own
`lodGlowOnlyMetres` threshold (glow only), both families in one frame at close range and again past
their thresholds, a round past `ProjectileBroadcast.INTEREST_RADIUS_METRES` drawing nothing against a
still-visible horizon, and a launch/screenshot/terminal-event/screenshot pair for impact, miss, and
intercept each — taken by `ProjectilePreview`, a temporary client-tick harness mirroring
`BeamPreview`'s shape exactly (world-space, so it needs no Valkyrien Skies fixture ship), run under
Xvfb software rendering. Its README states exactly what the captures prove and do not. And the
repository owner confirmed, on Issue #153, that the "visually distinguishable" criterion is satisfied
by the distinction that actually exists — the `MunitionKind` families a launcher fires — rather than
by a point-defense round ADR-0036 Decision 3 establishes was never going to be drawable.

## Decision 2 — `LockQualityProvider` is an explicit port; point defense does not use it at all

Guided projectiles never read a target's raw state directly. `LockQualityProvider.query(observer,
target, tick) -> LockQualityView` (`voidcraft-domain`) is the sole channel `ProjectileSystem`
consumes for steering input; `DefaultLockQualityProvider` is the production heuristic (currently
range/occlusion-derived, per its own javadoc) and `ScriptedLockQualityProvider`
(`voidcraft-adapter-fake`) is a privileged test double that lets a test dictate exact quality
sequences without faking sensor discovery. This is deliberately **not** real sensors: `LockQuality`'s
own javadoc names Issue #34 as "the seam Issue #34's real sensors/EWAR will drive without an API
change" — the port shape is the contract this issue commits to; what feeds it is intentionally out
of scope.

Point defense's own engagement, by contrast, **has no `LockQualityProvider` dependency at all**.
`PointDefenseSystem.engage` passes `LockQuality.FULL` unconditionally into
`PointDefenseEngagementMath.resolveIntercept`, making `PointDefenseTuning.baseInterceptChancePermille`
the sole determinant of hit chance — a direct engagement against a visible incoming threat is not
a guided munition tracking a designated target over many ticks, so the lock/guidance contract that
exists specifically to keep steering input authoritative and replay-safe has nothing to gate here.
This asymmetry is intentional, not an oversight the review missed: guided projectiles need a
degrading-quality signal because they steer over time against a target that can evade or break
lock; a point-defense shot is one immediate roll against a target already inside the mount's own
engagement envelope.

## Decision 3 — Point defense intercepts the incoming projectile directly; no interceptor round exists

`PointDefenseSystem.engage` removes the target `ProjectileState` straight from the shared
`ProjectileRegistry` on a hit — it does not spawn, track, or tick an interceptor projectile of its
own. This matches the issue's own non-goal against "every warhead"/"perfect homing" complexity: a
second simulated projectile family would double `ProjectileSystem`'s tick surface, need its own
guidance and fuse rules, and buy nothing this issue's acceptance criteria ask for beyond a
resolved hit/miss outcome. The roll itself is deterministic and replay-safe by construction:
`PointDefenseEngagementMath.resolveIntercept` constructs a fresh `java.util.Random(seed)` for the
one call rather than drawing from a shared mutable field (whose result would depend on how many
prior draws happened first), and `PointDefenseSystem.deterministicSeed` mixes the ship, tick, and
mount identities so the same trio always reproduces the same outcome — never `System.nanoTime()`
or `Math.random()`. Guided-projectile lead prediction uses a comparable, separately-bounded
approach: `ProjectileSystem.leadPredictedPoint` clamps the extrapolation horizon to `MAX_LEAD_TICKS
= 40` (about as far ahead as this issue's own munitions already fly at full speed) rather than
letting `distance / closingSpeed` grow without bound against a very distant or slow-closing
target, and explicitly converts `ShipKinematics`'s per-second velocity unit into the tick-scale
`leadTicks` uses before applying it — a unit mismatch an earlier draft of this issue's own brief
got wrong, caught and fixed during Task 9's implementation rather than shipped.

## Decision 4 — `PowerAllocationSystem.attachedLoads` gained two more hand-written capability blocks

Launcher mounts and point-defense mounts each declare same-tick transient demand and are
recognized in `PowerAllocationSystem.attachedLoads`/`isLoad`/`defaultPriority` by a dedicated
`byCapability(ship, LauncherTypes.LAUNCHER_CAPABILITY)` / `byCapability(ship,
PointDefenseTypes.CAPABILITY)` loop apiece — the same hard-coded, per-capability idiom actuators,
shield emitters, and beam/spinal weapon mounts already use, both defaulting to `PowerPriority.HIGH`
alongside actuators and weapons. No generic load-registration refactor was attempted; the method
now carries five near-identical loops rather than one data-driven one, and that duplication is a
named, open opportunity for a future issue rather than a silent debt.

The two blocks did not land in the task order this plan originally assumed. Task 11
(`PointDefenseSystem`) needed `engage()`'s power gate to actually observe delivered watts and
proactively added `PointDefenseTypes.MOUNT` support to all three methods to make its own tests
pass — a scope encroachment onto what was planned as Task 13's job. Task 13's brief was rewritten
before dispatch to implement **only** the launcher half, reading `PowerAllocationSystem`'s real
current state rather than trusting a stale before/after sketch; re-adding the point-defense loop
would have double-counted power demand in the allocator's solve, since nothing there deduplicates
by component key. The end state — exactly one `PointDefenseTypes.CAPABILITY` loop and one
`LauncherTypes.LAUNCHER_CAPABILITY` loop, independently confirmed by Task 13's own review — matches
what this decision describes; only the task that authored which half arrived in a different order
than first planned.

## Decision 5 — Components persist; in-flight projectiles do not survive a restart

Launcher mounts, magazines, and point-defense mounts are disk-durable through the existing
`ComponentExtensionCodec`/persistence pipeline, exactly like every other registered component type
— `LauncherPersistenceIntegrationTest`/`PointDefensePersistenceIntegrationTest` (Task 14) prove the
round-trip through the real save/reload path once `LauncherTypes`/`PointDefenseTypes` are
registered into the composition root's catalog beside `WeaponTypes`. In-flight projectiles are
not given new disk durability across a full server restart: they are live simulation state, safely
cleaned up on ship unload/retirement (`ProjectileSystem.onLifecycleTransition`, gated on
`ShipLifecycleState.RETIRED` specifically — a ship merely leaving `ACTIVE` temporarily, such as
`RECONCILING`, does not orphan an in-flight round, because a launched projectile is an independent
object that does not need its launcher to still be loaded), target loss, dimension change, and
disconnect. That cleanup is only real because `VoidcraftBootstrap.startRuntime` actually registers
`ProjectileSystem` with `ships.lifecycle().addLifecycleListener`, beside the damage engine's own
registration — a whole-branch review found that one line missing, which made this paragraph a claim
about a method production never invoked, and `GuidedWeaponsBootstrapWiringTest
.compositionRootRegistersProjectileSystemForLifecycleCleanup` now fails if it is removed again. The issue's required-tests section treats "persistence" (the launch/ammunition
transaction) and "lifecycle cleanup" (unload/disconnect safety) as two different acceptance
bullets, and no existing precedent in this codebase — not even `DamageEngine`'s own queued-damage
durability — gives disk durability to anything this transient. If a future issue decides a
projectile's exact mid-flight position must survive a JVM restart, this decision is reversible
without touching any other part of this design: a new `ProjectileState` codec plus a world-load/
save hook, added on top, not a rework of anything above.

## Decision 6 — A magazine's reload countdown treats a bare-zero differently before and after its first shot

`MagazineState.tickReload` cannot be told, from `reloadTicksRemaining == 0` alone, whether a
countdown just completed (restore a round now) or never started (this magazine was last topped up
by `initial()`, which also leaves the field at zero). Treating every bare zero as "complete" would
have let the very first round consumed from a full magazine regenerate for free on the very next
tick, while every later round correctly waited the full `reloadTicksPerRound` — an asymmetry
nothing in this issue's plan intended, and one Task 6's own regression test now pins against.
`tickReload` instead treats `reloadTicksRemaining == 0` while below capacity as "no countdown
started yet": that call begins a fresh `reloadTicksPerRound`-tick countdown (counting the current
tick as the first) rather than completing one, so restoring one round always costs exactly
`reloadTicksPerRound` calls to this method, with no extra state field. The implementer found this
boundary case and fixed it during Task 6, independently of this plan's original text.

`tickReload` is driven from `LauncherSystem.solve` — the same P6 pass that advances a launcher's
heat and cooldown — for every OPERATIONAL/DEGRADED magazine on the ship, committing through
`components.update` exactly like the launcher loop beside it, and skipping the update entirely when
the state is unchanged so an idle full magazine does not churn its revision or its persistence dirty
flag every tick. That call site was missing until the final whole-branch review: `tickReload` had
been written, unit-tested, and reasoned about above while nothing in production called it, which made
ammunition one-way — a torpedo magazine yielded exactly four rounds for a ship's entire lifetime and
the persisted `reloadTicksRemaining` could only ever be zero. A DESTROYED or INOPERATIVE magazine is
excluded, matching exactly the operating states `requestLaunch` will draw a round from, so a wrecked
magazine cannot quietly refill itself either.

## Consequences

- `VoidcraftBootstrap.startTick`/`endTick` now also runs, in order:
  `launchers().declareDemand`/`pointDefense`'s own demand declaration in P3; `launchers().solve`
  (launcher heat/cooldown *and* magazine reload) / `pointDefense().solve` in P6;
  `launchers().resolveLaunches` in P7; one dimension-scoped `projectiles().tick()` per loaded
  dimension (not per ship); then a per-ship `pointDefense().engage()` pass, which must run after the
  projectile tick so positions are current this tick — `GuidedWeaponsTickPipelineWiringTest` pins
  this ordering. `startRuntime` also registers `ProjectileSystem` as a `ShipLifecycleListener`.
- A point-defense mount never engages a round its own ship launched. `LauncherSystem` spawns a round
  at its launcher's own world position, on the firing ship's hull and therefore inside that ship's
  own mounts' engagement range, so the owner filter in `PointDefenseSystem.engageMount` is what stops
  a ship shooting down its own torpedoes as they leave the tube. It is applied before the minimal
  `ProjectileThreatView` is built, so that view keeps carrying no owner field and a nearer friendly
  round can never crowd a real threat out of nearest-target selection.
- `PointDefenseTuning`'s arc field is named `fieldOfFireMilliDegrees`, not `arcToleranceMilliDegrees`
  as `LauncherTuning`/`WeaponTuning` name theirs. The two are genuinely different quantities: a
  launcher's is an *aim tolerance*, the most a commanded aim direction may differ from the mount's
  forward axis; a point-defense mount is never aimed by anyone and never turns, so its value is a
  static *field of fire* the threat's own bearing must fall inside. Sharing one name invited reading
  one as the other, which is how the shipped default came to be 15 degrees — a cone covering about
  1.7% of the sphere, leaving a mount nearly blind. It is now 75 degrees, and every point-defense
  test that used to place its threat exactly on the mount's axis is joined by one that does not.
- The `/voidcraftdev` fixture rig (Task 18) now also registers a launcher mount, its magazine, and
  a point-defense mount for live manual/scripted inspection, deliberately unconnected to the power
  trunk — see `verification/issue-26-guided-weapons-point-defense/README.md` for what that leaves
  proven versus not, including a live dedicated-server run and a pre-existing, unrelated gap it
  surfaced in the fixture rig's own `smoke run` command (`shield resolves and commits a synthetic
  impact`, confirmed to predate this issue by a control run against the unmodified rig).
- Sensor/EWAR/spoofing, mines, client-side spawn/steer/hit/intercept, and a live two-client
  network-capture verification harness remain out of scope, named here rather than silently
  dropped — see the coverage-map self-check in Task 18's own report for the full accounting.
