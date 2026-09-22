# ADR-0051: Helm console instrument redesign — speed, attitude, thrust, and named propulsion problems

- **Status:** **Proposed**. It extends the existing Helm `ContainerData` wire in place (no new
  packet, codec, or channel), reads attitude off this client's own existing Valkyrien Skies render
  transform, reads control authority off the existing `voidcraft:bridge_readout` channel's
  `ControlLeaseProjection`, and rebuilds the Helm screen around a pure presentation layer. There is
  no new `StationCommandKind`. Proved by presentation, panel-literal, lang-key, and domain-model
  tests on every `./gradlew build`, plus `scripts/helm-flight-smoke.sh`.
- **Decision date:** 2026-09-22
- **Owner:** [Issue #166](https://github.com/CrazyMan28/voidcraft-prime/issues/166)
- **Prerequisites:** [ADR-0015](0015-server-authoritative-helm-assists-and-replication.md),
  [ADR-0018](0018-station-sessions-leases-and-the-shared-command-surface.md),
  [ADR-0019](0019-bridge-stations-alerts-and-external-view.md),
  [ADR-0045](0045-bridge-readout-channel-and-role-scoped-console-disclosure.md),
  [ADR-0050](0050-tactical-console-information-design-and-readiness-channel.md)

## Context

Before this issue, `HelmConsoleScreen` showed a velocity triple, a combined feasible/excluded
actuator count, a degraded-actuator count, and a status word already drawn from ten distinct
`HelmStatus` translation keys. The simulation already knows far more than that: `PropulsionSolution`
computes a requested wrench and an achieved wrench every tick, not only their difference;
`ActuatorFeasibility.exclusions()` names *why* each excluded actuator was excluded, not only how
many; and `KinematicsSample.orientation` records the ship's own pose every accepted physics frame.
None of it reached the console. `POWER_STARVED` and `ALLOCATOR_FAILED` already read as different
words — the real gap was never that they "looked the same", as Issue #148's earlier translation-key
migration had already removed every hardcoded string from this screen — the gap was that a pilot
could not see *which actuators*, could not see *how much thrust was actually delivered* against what
was asked, and had no attitude instrument at all.

## Decision D1 — Extend the existing `ContainerData` wire; no new channel

Issue #110/ADR-0045 drew a hard line between the physical console's own `ContainerData` sync (this
seat's open menu, ADR-0019's discrete-preset design) and the `voidcraft:bridge_readout` channel
(role-scoped, per observer, for detail no fixed-width `int` array can carry). Helm's physical
console has always been the first kind, and every new field this issue adds — requested force
components, the achieved-thrust ratio, an assists bitmask, six named exclusion counts, and the
allocator's own fault code — is an `int`, exactly as velocity already was (quantized ×100 for
centimetres per second). There is no variable-length list and no per-actuator identity to carry
(an actuator's `ComponentKey` has no display name anywhere in the propulsion model, so a
per-actuator row was never on the table — only a tally by named reason, `ActuatorExclusionSummary`,
which the allocator's own reduction order already gives for free). Extending the array in place,
the same move ADR-0050 Decision D2 made for Tactical's own shields, is therefore the correct
answer, not a compromise: a new bespoke channel would duplicate a codec for data that already fits
twelve more `int` slots.

The issue's own Work section asks for both `ActuatorExclusionReason` and `PropulsionFaultCode` in
player-readable terms. `HelmSystem.snapshotOf` already discarded the specific
`PropulsionFaultCode` the moment `propulsion.lastSolveFault` reported one, collapsing every cause
(`SHIP_UNKNOWN`, `EPOCH_SUPERSEDED`, `PHYSICS_VIEW_UNAVAILABLE`, `UNAUTHORIZED_ORIGIN`) into the
single `HelmStatus.ALLOCATOR_FAILED` word — an early draft of this issue left it there, on the
premise that these are infrastructure faults rather than flight ones. That premise does not survive
the issue's own Verification section, which asks for "a test per ... `PropulsionFaultCode` proving
each has a distinct player-readable presentation" — so `ControlAuthoritySnapshot` gains
`allocatorFault` (`Optional<PropulsionFaultCode>`, present exactly when the early-return branch in
`snapshotOf` set it this tick), a new `HELM_IDX_ALLOCATOR_FAULT` wire slot (the same
ordinal-plus-one encoding a `0` reads as none), and the status row shows it in parentheses
(`voidcraft.helm.status_with_reason`) whenever present.

`HelmStatus`, `AllocationOutcome`, and `ActuatorExclusionReason` are otherwise untouched — no enum
constant is renamed, which is what keeps `scripts/helm-flight-smoke.sh`'s literal
log-line assertions (a separate dev-command formatter, not this console) passing unmodified.

`ControlAuthoritySnapshot` gains `requested`, `achieved` (both `Wrench`), `exclusions`
(`ActuatorExclusionSummary`, tallied from `ActuatorFeasibility.exclusions()` by
`ActuatorExclusionReason`), and `allocatorFault` (`Optional<PropulsionFaultCode>`).
`HelmSystem.snapshotOf` populates them from the same `PropulsionSolution` it already reads for
`residual`; `materiallyChanged` gains the same coarse 1 N / 1 N·m threshold `residual` already used
— but compares the *vector difference*, not the difference of magnitudes, a correction an
independent review caught: a full-deflection stick reversed to the opposite axis at the same
magnitude (Forward to Back) is a material change a magnitude-only comparison misses entirely, and
`requested`/`achieved` exist specifically so the console can show *which way* thrust is pushing —
a stale direction on an unchanged-looking magnitude is exactly the failure this guards against. A
sub-newton jitter in any direction still does not itself dirty the snapshot, matching ADR-0015
Decision D5's "coarse-grained, not exact-equality" rule for the `durable-delta` replication class
this snapshot travels on.

`BridgeStatusSourceImpl.helmStatus` writes twelve new `HELM_IDX_*` slots (`HELM_STATUS_SIZE` grows
from 11 to 23, which widens `STATUS_SIZE` — the one array every console role's menu syncs — for
every role, not only Helm's; `ConsoleStatusWidthTest` already asserts this stays a subset relation
rather than an exact size, so no other console's writer needed to change).

## Decision D2 — Attitude comes from this client's own render transform, not a new server field

Issue #166's own performance constraint names this explicitly: attitude costs no new per-tick
server work. `KinematicsSample.orientation` is real and already replicated — but not to this
console, and not as a new cost: Valkyrien Skies already renders every ship's blocks from a
frame-interpolated `ClientShip.getRenderTransform()`, the exact transform `ShieldFieldRenderer`,
`WeaponBeamRenderer`, and five other client features already read via
`VsClientShipTransforms.renderShipToWorld`. `ShipAttitude.fromShipToWorld(Matrix4dc)` decomposes
that transform into heading, pitch, and roll entirely client-side, in `voidcraft-client` (pure
JOML, no Minecraft or Valkyrien Skies type in its signature, matching
`VsClientShipTransforms`'s own `VS_IN_PUBLIC_SIGNATURE` discipline) — it is read fresh every frame
the console is open, never written back, and never touches the network. This is "authoritative" in
the sense ADR-0015 Decision D6 already established for kinematics presentation: the source of truth
is the server's physics, carried to the client by Valkyrien Skies' own synchronization and
interpolation, and Helm's instrument only reads what is already there.

Roll is measured as the bank away from the "wings level" reference for the current heading and
pitch — the standard flight-instrument construction — rather than a single Euler-angle
decomposition of the transform, which would disagree with itself depending on an arbitrarily chosen
rotation order once pitch approaches vertical. `ShipAttitudeTest` (`voidcraft-client`) is the
presentation-derivation test this construction earns.

## Decision D3 — Control authority reads the existing per-observer station-lease projection

"Who holds the stick, and what happens if you take it" is not new data to invent: `BridgeReadoutProjection.control`
is a `ControlLeaseProjection` — `held`, an already-resolved `holderName`, `sharing`, and
`remainingTicks` — computed for whichever station role the observer is seated at, already
per-observer and already flowing to every physical console's screen class that has asked for it
(`TacticalConsoleScreen`, `CaptainConsoleScreen`). `HelmConsoleScreen` now asks for it too, the same
way: `BridgeReadoutClientState.readout(shipId).filter(available).map(BridgeReadoutProjection::control)`.
No new wire field, no new entitlement rule — Helm's own `ControlAuthorityProjection.tokenHeld`
boolean is left exactly as ADR-0015 Decision D2 declared it (a live token id and its holder are
deliberately not projected there; a display name never had to be, since the answer already exists
on a channel this screen simply had not read before).

A player name is not translatable content, so it cannot travel through `ConsoleText` (whose
compact constructor accepts only another `ConsoleText` or a `Number`, precisely to keep a raw
English word from reaching a console through an argument). `HelmConsoleView.control` therefore
carries the raw `ControlLeaseProjection` through to the render layer, which builds the
`voidcraft.helm.control.held_by` component directly with the resolved name as a `Component`
argument — the one place in this redesign a string reaches a `Component.translatable` call that is
not itself a lang key, and it is a deliberate, narrow exception, not a hole in the rule.

## Decision D4 — The presentation split, and one shared type promoted

`dev.voidcraft.client.helm.HelmConsolePresentation` is the pure derivation (no Minecraft import):
one `viewOf` entry point, plus small testable statics for the status word and its severity, the
dominant-axis direction of a ship-local vector (reused for both velocity and requested thrust), the
named-exclusion-reason rows, and the ship-alert word. `HelmConsoleView` is the finished record.
`HelmConsolePanel` (in `voidcraft-adapter-fabric-client`) is the layout/drawing decision, against a
three-method `Surface` interface (`panel`, `text`, `rect`) a test can fake without a client;
`HelmConsoleSurface` is the thin `GuiGraphics` adapter nothing tests. This is the same three-file
split Issue #162 established for Tactical, sized to Helm's own shape: ten fixed content rows,
never a table, so there is no `Section`/`Line`/`Cell` machinery to carry over — only the one value
type that machinery depended on and that carries no Tactical-specific meaning at all,
`ConsoleText`, which moves from `dev.voidcraft.client.tactical` to `dev.voidcraft.client.bridge`
beside `ConsolePalette` and `ConsoleState`, its actual home now that a second console needs it. The
sealed `Known`/`Unknown` explicit-unknown wrapper (`TacticalReading`) is not promoted alongside it:
Helm has exactly two fields that are genuinely independent of its own status array (attitude,
control authority), both already modelled as `Optional`, and the codebase's own established rule —
stated on `ConsoleAccent`'s own javadoc — is that a console's local concern moves to shared ground
when it is *next redesigned*, not pre-emptively.

`ConsoleAccent.HELM` replaces the two colour constants `HelmConsoleScreen` declared locally, the
same accent value, so the console's colour identity does not shift under a player who already knows
it. The commanded/achieved thrust gap draws as a bar via the three-primitive `Surface`, banded by
the **gap** (`1000 − achieved permille`) against warning/critical thresholds, not by the achieved
fraction directly — a metric where *higher is better* needs its severity read from how far it is
short, not from its own raw value, which is why this bar's banding is not a second call to
`ConsoleChrome.bar`'s own severity-by-fill-level convention (built for metrics like heat, where
higher already means worse).

## Decision D5 — Declared absent

- **Per-actuator identity.** `ActuatorDescriptor` carries no display name for any actuator; showing
  one would mean inventing a name-resolution step this domain does not have. The console shows a
  count per named reason instead.
- **Rotational (torque) commanded-vs-achieved.** The issue's acceptance criterion names *thrust*;
  the wire and the gap bar carry the force wrench only. `HelmStatus.SATURATED`/`INFEASIBLE` already
  cover a rotation-only maneuver going wrong; a torque-specific gap is not built here.
- **A target or navigation ship-relative indicator.** `StationPermissions.standard()` grants Helm
  `FLIGHT` and `NAVIGATION`, never `SENSORS`; nothing on a Helm-entitled path carries target or
  contact data today (`HelmIntent.headingTarget`/`velocityTarget` are the nearest concept, and
  neither is projected anywhere yet). The issue is explicit that leaving this space blank is the
  right answer rather than reaching into Tactical's or Science's projection, so this redesign
  leaves it out entirely rather than adding a placeholder row with nothing to show.
- **A take-control button or flow.** `StationPermissions.mayTakeOver` and the station-lease
  protocol's takeover entitlement already exist; this console has never had a UI affordance for
  requesting or taking control, and this issue does not add one — only the display of who currently
  holds it.

## Consequences

- A future Helm feature that needs genuinely new per-observer data (a maneuver-readiness row naming
  *why a specific preset would be refused*, the Helm analogue of Tactical's
  `WeaponMountReadiness.blocking`) has the `ScienceReportPacket`/`TacticalReadinessPacket` pattern
  to follow, exactly as this issue's own text anticipated — this redesign did not need it, because
  every field it adds already fits an `int`.
- Growing `HELM_STATUS_SIZE` grows `STATUS_SIZE` for every bridge console role. A future field on
  any role's status array should budget against this shared ceiling, not only its own.
- `ConsoleText` living beside `ConsolePalette` rather than under `client.tactical` is the shape a
  third console's own explicit-unknown or text-key needs should extend, not duplicate again.

## Verification

- `HelmConsolePresentationTest`, `ShipAttitudeTest` (`voidcraft-client`): the derivation from raw
  readings to the view, and from a render transform to heading/pitch/roll, including every
  `HelmStatus` member, every `ActuatorExclusionReason`, and every `PropulsionFaultCode` producing a
  distinct presentation.
- `HelmLangKeysTest` (`voidcraft-client`): every key the presentation layer can construct from an
  enum resolves in `en_us.json`.
- `ConsoleScreenLiteralsTest` (`voidcraft-adapter-fabric-client`): `HelmConsoleScreen`,
  `HelmConsolePanel`, `HelmConsoleSurface`, and `HelmConsolePresentation` carry no hardcoded
  player-visible literal.
- `ControlAuthoritySnapshotTest`/`HelmSystemTest` (`voidcraft-domain`,`voidcraft-model`): the new
  snapshot fields populate from a real `PropulsionSolution` and participate in
  `materiallyChanged`'s coarse threshold.
- `HelmManeuversTest`, `DevHelmManeuverParityTest`: unchanged, still pinning all ten buttons.
- `scripts/helm-flight-smoke.sh`: unchanged, still passes — it never touches the console screen.
- Manual: screenshots at rest, at speed, while saturated, while power-starved, and with degraded
  actuators, in `verification/issue-166-helm-console/`.
