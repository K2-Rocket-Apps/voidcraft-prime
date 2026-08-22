# ADR-0029: Beam fire presentation and the dedicated-server/two-client combat verification harness

- **Status:** **Proposed** — a new `WeaponFireEvent`/`WeaponFireEffectHook` pair mirrors ADR-0023's
  `ShieldFailureEffectHook` exactly, carrying only a shot's origin/endpoint/hit-or-miss geometry;
  `WeaponSystem.resolveFire` fires it every attempt, hit or miss, independent of whatever the
  `DamageRequest` submission does. A new `WeaponFirePacket` (adapter-fabric) and
  `WeaponFireClientNetworking`/`WeaponBeamRenderer` (adapter-fabric-client) render the tracer and
  play the discharge sound. Impact severity/quadrant/absorption/penetration is **not** re-built:
  a beam-sourced hit already resolves through the unmodified `DamageEngine` → `ShieldPowerSystem`
  → `ShieldImpactEvent` → `ShieldImpactBroadcastHook` → `ShieldImpactPacket` chain ADR-0022/0023
  shipped, proved here by a new end-to-end test rather than new production code. A new
  `verification/issue-25-weapon-combat` directory adds the dedicated-server/two-client,
  fault, and combat-rate budget harness Issue #25's acceptance criteria named and ADR-0028
  deferred, in the same live-Gradle-harness shape Issues #5/#7/#8/#11 established. Legitimate fire,
  unauthorized-fire refusal, the combat-rate sequence, and disconnect/reconnect are proved by
  execution: `WeaponFireEventTest` and the other unit suites listed below on every build, and a live
  dedicated-server run under
  [`verification/issue-25-weapon-combat`](../../verification/issue-25-weapon-combat/README.md). That
  live run found and fixed two real defects D5's own harness design did not anticipate — an
  unfitted shield field box, and a raycast impact point with no margin against round-trip precision
  loss at shipyard-scale coordinates — and surfaced one still-open, disclosed finding
  (`REGION_NOT_RESIDENT` at the `WEAPON_PROJECTILE` stage, blocking a live-observed block
  destruction) that a unit test's small, near-origin fixtures could never have reached. See the
  harness README's "Two real bugs this harness found" and "What is still not proven" sections.
- **Decision date:** 2026-08-22
- **Owner:** [Issue #25](https://github.com/CrazyMan28/voidcraft-prime/issues/25)
- **Prerequisites:** [ADR-0022](0022-shield-frequency-warfare-and-impact-feedback.md),
  [ADR-0023](0023-client-shield-impact-presentation.md),
  [ADR-0028](0028-beam-spinal-weapon-power-heat-and-fire-resolution.md)
- **Verification harness:** `WeaponFireEventTest`, `WeaponFireBroadcastHookTest`,
  `WeaponFirePacketTest`, `WeaponFireClientNetworkingTest`, `WeaponBeamRendererTest`,
  `WeaponShieldImpactIntegrationTest` (new, proves the unmodified shield chain still fires for a
  beam-sourced hit), and every pre-existing weapon/shield/damage suite (proved unchanged) on every
  `./gradlew build`; `verification/issue-25-weapon-combat/scripts/run-weapon-combat-verification.sh`
  plus its `checkWeaponCombatEvidence` build-tools gate, run manually/on-demand exactly as the
  Issue #5/#7/#8/#11 harnesses already are.

## Context

ADR-0028 Decision D4 deferred two of Issue #25's acceptance criteria — criterion 6 ("beam/impact
visuals and audio match authoritative endpoints, quadrant, absorption/penetration, and severity")
and the dedicated-server/two-client half of criterion 7 — stating flatly that "no sound/particle
registration or client networking of any kind exists anywhere in this mod yet." That statement was
wrong the moment it was written: `767eb7e` and `12d5397`, both ancestors of ADR-0028's own merge
commit `0560434`, had already shipped a complete server-authoritative shield-impact presentation
pipeline for Issue #22/#23 — a domain event, a composition-root broadcast hook, a `FriendlyByteBuf`
packet, a client receiver, and world-render/HUD/sound consumption. Re-reading criterion 6's
vocabulary — "quadrant," "absorption/penetration," "severity" — against `ShieldImpactEvent`'s own
fields (`region`, `absorbedEnergy`, `bypassPermille`, `severity`) makes plain that criterion is
about that existing chain, not a new one. What genuinely does not exist is a beam's *own* geometry
event: `ShieldImpactEvent` only fires once a hit reaches shield resolution and knows nothing about
where the shot came from or how far it travelled before it got there (or, on a miss, that it was
fired at all). This ADR closes that specific, narrower gap, and separately builds the live
two-client harness ADR-0028 accurately reported as genuinely absent.

## Decision D1 — `WeaponFireEvent` carries shot geometry only, fired every attempt

`WeaponFireEvent` (ship, weapon, originModel, endpointModel, hit, kind, tick, sequence) is emitted
from `WeaponSystem.resolveFire` immediately after the raycast, before (and regardless of) whether
a `DamageRequest` is submitted. A miss still needs a terminal point to draw a tracer to: rather than
changing `WeaponRaycast.cast`'s `Optional<Hit>` contract (every existing caller depends on empty
meaning "no `DamageRequest`"), `WeaponSystem` computes the miss endpoint with the same normalized-
direction arithmetic `WeaponRaycast` already uses for a hit's `enteredAt` —
`originModel.plus(direction.scaled(maxRangeCells))` — so a miss's tracer is exactly as long as the
shot's own range, not a guess. `WeaponFireEffectHook` (domain interface, default no-op `onWeaponFire`
method so it can be added to the existing `ShieldFailureEffectHook` call sites without breaking
them, or a standalone `Optional<WeaponFireEffectHook>` field on `WeaponSystem` mirroring
`ShieldPowerSystem`'s own — implementer's choice, whichever reads cleaner against the current
`WeaponSystem` constructor) is invoked directly from `resolveFire`, catching and counting exceptions
the same way `ShieldPowerSystem.notifyImpact` does, so a broken presentation hook degrades
observability, never authority.

## Decision D2 — `WeaponFireBroadcastHook`/`WeaponFirePacket` mirror the shield-impact transport exactly

`WeaponFireBroadcastHook` (voidcraft-bootstrap) implements the new hook interface, converts the
domain event into plain values (ship's VS engine id via `VsShipAdapter`, world-space origin/endpoint
via the ship's current `ShipFrame`), and hands them to `WeaponFirePacket`
(voidcraft-adapter-fabric) — a new `CHANNEL` (`voidcraft:weapon_fire`), a fixed `ENCODED_BYTES`
asserted by a test exactly like `ShieldImpactPacket.ENCODED_BYTES`, sent via the same
`server.getPlayerList()` + interest-sphere + `ServerPlayNetworking.canSend` pattern
`ShieldImpactBroadcast.broadcast` already implements (reuse that method's radius constant and
dimension-scoping logic rather than re-deriving it). The payload carries engine id, weapon kind
ordinal (beam/spinal — different tracer thickness/color), hit flag, and origin/endpoint model-space
coordinates; it deliberately omits frequency, energy, and `ShipKey` for the same disclosure reason
`ShieldImpactPacket` already documents. Registered at the same `VoidcraftBootstrap` composition
root, beside `ShieldImpactBroadcastHook`.

## Decision D3 — Client renders a tracer and plays a discharge sound; impact severity stays untouched

`WeaponFireClientNetworking` (voidcraft-adapter-fabric-client) registers a
`ClientPlayNetworking.registerGlobalReceiver` exactly like `ShieldImpactClientNetworking`, decoding
defensively (an unrecognized weapon-kind ordinal renders nothing rather than throwing on the network
thread) and dispatching onto the client thread via `client.execute`. A new `WeaponBeamRenderer`
hooks `WorldRenderEvents.AFTER_TRANSLUCENT` the same way `ShieldFieldRenderer` does, drawing a short-
lived camera-relative quad strip from the transformed origin to the transformed endpoint (a line/
tracer, not `ShieldFieldRenderer`'s ripple annulus — different geometry, same `BufferBuilder`/
`Tesselator` technique and the same client-owned tick clock `ShieldImpactClientState`/
`ClientTickEvents.END_CLIENT_TICK` already provides for fade-out timing). Discharge/impact-miss
audio plays via `client.level.playLocalSound(...)` at the endpoint, mirroring
`ShieldImpactClientNetworking.announce`'s call exactly. **No new code renders impact severity,
quadrant, or absorption/penetration** — those already reach the client through the unmodified
`ShieldImpactEvent` chain whenever a beam-sourced `DamageRequest` reaches shield resolution, which
`WeaponSystem.resolveFire` already produces via the exact same `damage.submit(...)` every other
`DamageOrigin.SERVER` request uses. `WeaponShieldImpactIntegrationTest` is a new end-to-end test —
fire a beam at a shielded ship through the fake adapter, assert a `ShieldImpactEvent` commits with
the beam's `causeRef` — proving that claim rather than asserting it in a comment.

## Decision D4 — Hull-only (no-shield) impact presentation stays a documented absence

A hit that never reaches shield resolution — no shield bank on the target, or the hit bypasses to
`DamageIngress` paths `ShieldImpactBroadcastHook` doesn't broadcast for — produces no client-visible
impact effect beyond the beam tracer itself. `DamageEngine` has no failure/consequence hook at all
today (unlike `ShieldPowerSystem`'s `ShieldFailureEffectHook`); building one is general hull-damage
presentation work with no beam-specific content, matching the same "fires and sparks are a later
issue" posture `ShieldImpactBroadcastHook`'s own `onShieldFailure` doc comment already states for
non-collapse consequences. This is the same documented-absence pattern Issues #12, #13, #18, #19,
and #22 each already recorded for a live-multiplayer or presentation claim rather than silently
narrowing scope — named here, not dropped.

## Decision D5 — The combat verification harness follows the Issue #5/#7/#8/#11 live-Gradle shape, not Issue #3's pure-JVM shape

`verification/issue-3-scale-and-budgets` is a pure-JVM budget/spec harness that has "never run
Minecraft, Fabric, or Valkyrien Skies" by its own README — it cannot alone prove a *live*
dedicated-server/two-client claim, and no `weapon`/`combat` tier exists in its budget spec today.
`verification/issue-25-weapon-combat` instead follows the full shape Issues #5/#7/#8/#11 already
established: its own Loom `build.gradle` (`runServer`/`runClientA`/`runClientB`), its own locked
`gradlew`/`gradle.lockfile`, a dev-only probe mod (`src/probe/java`, `src/probe/clientJava`, never
packaged) extending the existing `voidcraftdev` command family (`ship spawnfixture`, station
binding, per `dev-ship-spawn-smoke.sh`/`station-binding-smoke.sh`) with a weapon-equipped fixture
and a station-lease-respecting fire command, a `scripts/run-weapon-combat-verification.sh` driver
using the established FIFO-stdin/`xvfb-run`/control-file mechanism, and `evidence/<label>/` JSONL
output. Required phases, mirroring `run-vs-lifecycle-smoke.sh`'s own phase list and Issue #25's
required-tests section 8: sustained fire at a declared combat-rate budget (shots/sec bounded by the
weapon's own cooldown, tick timing measured and gated the way `RegressionGate` gates Issue #3's own
metrics, adapted to a live-server single-sample assertion since there is no baseline corpus here),
an unauthorized-fire fault case (Client B fires without holding the weapon console's station lease
— must be rejected, not merely ignored), a stale-frame/replay fault case, and a disconnect/
reconnect phase during active combat. Pass/fail is a new `WeaponCombatEvidenceCheck`
(build-tools, unit-tested like `LifecycleEvidenceCheck`) wired to a `checkWeaponCombatEvidence`
Gradle task the root `./gradlew build` runs on every build against whatever evidence is committed —
not run live in CI, exactly like the four harnesses it mirrors, since `dedicated-server-smoke.sh`
remains the only live-Minecraft script CI actually executes today. `scripts/gate-failure-
experiments.sh` gains one new seeded-failure experiment for this gate, matching the obligation the
Issue #5 review disposition already recorded for any new evidence checker.
