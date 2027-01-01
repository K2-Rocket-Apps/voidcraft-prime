# ADR-0022: Shield frequency warfare, match-curve bypass, and actual-state impact/bridge feedback

- **Status:** **Proposed** — each ADR-0013 region gains a commanded frequency target, a
  deterministic oscillation around it, and a commanded reinforcement level; a data-driven
  step curve turns match distance and reinforcement into a bypass permille; a privileged
  impact stimulus resolves that curve against a region's actual remaining charge, draining it
  and — when the hit overflows what remains — collapsing the region through the same
  mechanism ADR-0021 already defines; Tactical commands both frequency and reinforcement
  through the ADR-0018 station pipeline; role-scoped replication carries a ship's own
  frequency detail and a bounded, energy-free impact projection; and bridge alerts and
  engine-agnostic presentation parameters derive purely from the committed outcome. Proved by
  unit, persistence, station, replication, and benchmark tests on every `./gradlew build`.
- **Decision date:** 2026-08-16
- **Owner:** [Issue #22](https://github.com/CrazyMan28/voidcraft-prime/issues/22)
- **Prerequisites:** [ADR-0013](0013-six-region-shield-classification.md),
  [ADR-0018](0018-station-sessions-leases-and-the-shared-command-surface.md),
  [ADR-0019](0019-bridge-stations-alerts-and-external-view.md),
  [ADR-0021](0021-shield-power-overcharge-collapse.md)
- **Verification harness:** `ShieldFrequencyMathTest`, `ShieldFrequencyBenchmarkTest`,
  `ShieldImpactPresentationTest`, `ShieldStationHandlersTest`, `BridgeAlertSystemTest`,
  `ShieldPersistenceTest`, `ShieldPowerReplicationTest`, `ShieldReplicationTest`, and every
  pre-existing Issue #20/#21 suite (proved unchanged) on every `./gradlew build`

## Context

ADR-0013 left `ShieldRegionState.frequency` an uninterpreted placeholder and ADR-0021 left
`DamageHit.bypassPermille` a stand-in constant, both explicitly deferred to this issue. Issue
#22 needs a defender frequency that actually moves, a Tactical-commanded match curve that
turns "how close is the attacker's frequency" into "how much energy gets through," and a way
for a hit to actually drain a quadrant's charge and fail it — all without the weapon
integration (#24/#25) or sensor discovery (#34/#35) this issue explicitly excludes. What
stands in for those two is exactly what `injectHeat` already stands in for ADR-0021's fault
injection: a privileged, SERVER-origin-only method a test (and later a real weapon system)
calls directly, never a station command or client ingress.

## Decision D1 — Frequency is a fixed 1.0–100.0 GHz range in exact tenths, never a float compare

`ShieldFrequencyTuning.MIN_FREQUENCY_DECI_GHZ` (10) and `MAX_FREQUENCY_DECI_GHZ` (1000) are
the one part of the design range that is architecture, not data — two servers' "1.0 GHz"
must mean the same physical value for cross-crew balance to make sense. Every zone width,
oscillation amplitude/period, bypass value, reinforcement ceiling, and heavy-impact threshold
inside that range is `ShieldFrequencyTuning` data, matching ADR-0021 D3's rule that balance
numbers are never hard-coded. `ShieldRegionState` gains three fields — `targetFrequencyDeciGhz`
(Tactical's command), `modulationPhaseTicks` (an internal oscillation counter), and
`reinforcementPermille` (Tactical's other command) — while `frequency` (double, GHz) keeps its
existing storage slot but now holds the real, currently radiated value instead of an
uninterpreted placeholder. All match-distance and curve arithmetic runs in integer tenths of a
GHz so every boundary is exactly testable; `frequency` stays a double only for schema
continuity with ADR-0013's stored field.

## Decision D2 — Deterministic triangle-wave modulation, composed onto the Issue #21 tick

`ShieldFrequencyMath.step` advances one region's phase and recomputes its radiated frequency
from a stored phase counter — never from wall-clock time or a random draw, matching
ADR-0021 D3's "no randomness anywhere" rule. When the tuned amplitude is zero the phase never
advances and the frequency locks to the clamped target, so a server that leaves oscillation
off reaches a stable state and stops producing per-tick changes, the same "idle quadrant does
not churn" property ADR-0021 D5 established for the power stocks — the shipped default ships
at zero amplitude for exactly this reason. A positive amplitude is a deliberate, tuned
trade-off in the other direction: continuous oscillation is itself the "changing-frequency
match" the issue's acceptance criteria name, so it is expected to keep changing every tick
while enabled, and its replication cost is a documented honest gap below. The step composes as
a second pure function onto `ShieldPowerMath.tick`'s already-conservation-proven result inside
`ShieldPowerSystem.step`, so both stocks and frequency commit through the same one
P5-staged/P8-committed mutation per ship per tick; `ShieldPowerMath.tick` itself, and every one
of its existing conservation tests, is untouched.

## Decision D3 — The match curve is a four-zone step function, not interpolation

`ShieldFrequencyMath.bypassPermille` classifies a match distance into excellent, partial,
poor, or out-of-range against tuned thresholds, then looks up that zone's tuned bypass
permille — a deterministic step function, not a continuous interpolation, so every zone
boundary is a single exact value a test asserts directly rather than a rounding-sensitive
curve. The shipped default targets the issue's "approximately 50% on an excellent match"
language at exactly 500 permille, with partial/poor/out-of-range stepping down to 200/50/0;
none of those four numbers, or the distance thresholds that select among them, is
architecture. Reinforcement subtracts a tuned permille-per-hundred-reinforcement reduction
from whichever zone's base value applied, floored at zero — reinforcement narrows the
effective bypass, it never negates the zone the attacker actually achieved.

## Decision D4 — Impact resolution drains real charge and collapses through the Issue #21 path

`ShieldFrequencyMath.resolveImpact` takes a region's committed state, splits an incoming
stimulus into bypassed and into-shield energy by the curve, then absorbs into-shield energy
against the region's actual remaining charge — never a separate absorb-cap invention. Energy
the remaining charge cannot hold overflows; an enabled, not-yet-collapsed region that
overflows collapses through the exact same fields ADR-0021 D4 already defines (vents
everything, sets `collapsed`, starts `collapseRecoveryTicks`), so there is still only one
collapse mechanism in the codebase, not two. A disabled or already-collapsed region absorbs
nothing — every bit of non-bypassed energy overflows — matching the rule that no quadrant is
granted a defense it does not physically have. The three-way split
(`incoming == bypassed + absorbed + overflow`) is enforced by `ShieldImpactOutcome`'s own
compact constructor, an ADR-0020-style exact identity a test cannot silently weaken. Severity
(`NONE`/`WEAK`/`HEAVY`/`OVERLOAD`/`COLLAPSE`) is derived purely from that committed outcome —
`OVERLOAD` and `COLLAPSE` are structural (overflow occurred; the region newly collapsed),
`WEAK`/`HEAVY` split on a tuned permille-of-nominal-capacity threshold, and `NONE` is a hit
that changed nothing. `ShieldPowerSystem.applyTestImpact` is the privileged, SERVER-origin-only
entry point — no station command, no client ingress — the same posture `injectHeat` already
established for Issue #21 fault injection, and it commits immediately rather than staging,
because it is a discrete event, not a periodic tick.

## Decision D5 — Frequency and reinforcement ride the station pipeline; impact does not

`shield.set_frequency` and `shield.set_reinforcement` are two more SHIELDS-domain,
DESIRED_STATE `CommandTarget.OnRegion` kinds, coalescing independently per region exactly like
`shield.set_overcharge`. Both handlers mirror `ShieldOverchargeHandler` exactly: the pipeline
proves role, lease, rate, and context; the handler's `ShieldPowerSystem` call proves current
state and refuses a CLIENT origin before reading anything. A frequency target outside the
fixed design range, or a reinforcement level above the tuned maximum, is
`ShieldFaultCode.FREQUENCY_LIMIT`; a positive reinforcement command on a disabled, collapsed,
or emitterless region is `QUADRANT_UNAVAILABLE`, matching overcharge's operational-emitter
gate — reinforcing a field with nothing generating it is the same fake-success shape ADR-0021
already refused. Standing reinforcement down to zero is always allowed. Impact resolution
intentionally has **no** station command: the issue's own scope draws the line at frequency
and reinforcement controls, and wiring a real hit is Issues #24/#25's weapon integration.

## Decision D6 — Replication carries a ship's own detail; the enemy's frequency never does

The existing role-scoped `ShieldQuadrantPowerProjection` (SHIELDS/POWER-permitted observers
only, same permission table that admits the commands, per ADR-0021 D8) gains the region's
current frequency, commanded target, and reinforcement — all values about the **observer's
own ship**, which was already the only ship this projection ever names. A new
`ShieldImpactProjection` (region, severity, collapsed, sequence — no energy, no bypass
permille, no attacker frequency) rides the existing owner/ally `ShieldShipProjection` as
`lastImpact`, mirroring `lastHit`'s shape and entitlement exactly; an unauthorized observer's
projection is `omitted()`. `CausalOutcome.ShieldImpact` — the one record that does carry the
attacker's frequency, for after-the-fact diagnosis — is journaled under
`CausalConsumer.TEST`/`DIAGNOSTIC`/`PRESENTATION` the same as every other shield journal entry,
never serialized through a projection: reflection tests over both projection types assert no
record component names an attacker or exact-energy field, so a future edit that tried to add
one would fail a test, not merely a review.

## Decision D7 — Bridge alerts read Issue #21/#22 shield state the same way they read reactors

`AlertSource.SHIELDS` and a `BridgeAlert.region` field extend Issue #19's alert model
(`BridgeAlert` now names exactly one of reactor, network, or region, checked in its compact
constructor). `BridgeAlertSystem` takes an optional `ShieldPowerSystem` and, for any region
whose committed `alarmLevel` is not `NOMINAL`, adds a `SHIELDS`-sourced alert naming that
region and a bounded cause key (`collapse`, `trip`, or the region's `ShieldAlarmCause`) —
still a pure read of already-committed state, never a new authority, matching ADR-0019 D2.
Fixing this surfaced a real defect during review-by-test: the original `view()` returned
`nominal()` outright whenever the reactor system had never been stepped, which would have
silently hidden every shield alert on a ship with shields but no reactor content yet; the fix
makes the reactor and shield reads independent so either can populate `alerts` on its own.
One-shot impact events deliberately do **not** become persistent bridge alerts — an alert
models an ongoing condition the crew must act on, and a resolved hit is a momentary event, not
a condition; `ShieldImpactEvent`/`ShieldFailureEffectHook.onShieldImpact` (a default no-op
addition, so no existing implementer breaks) is that momentary-event surface instead.

## Decision D8 — Presentation parameters are engine-agnostic and derive only from severity

`ShieldImpactPresentation` (`voidcraft-client`, alongside `AccessibilityConfig`) is a pure,
Minecraft-and-VS-free function set: shake magnitude, flash intensity, audio volume, a
namespaced text status key, and exterior ripple radius/collapse-flag, every one a function of
`ShieldImpactSeverity` and the viewer's `AccessibilityConfig` alone. Reduced motion or shake
zeroes shake but not flash or audio; reduced flash dampens a real signal to a steady mid value
rather than silencing it, matching `BridgeAccessibleEffects`'s existing console-border rule; a
text status key exists for every severity including `NONE`, matching
`AccessibilityConfig#textAlternatives`'s "never color alone" default. Wiring these numbers into
an actual Fabric console screen or a Valkyrien-Skies-rendered exterior mesh is a documented
absence below, not a claimed capability — see Honest gaps.

## Rejected options

| Option | Reason rejected |
|---|---|
| A second, separate collapse mechanism for impact-driven failures | ADR-0021 already defines collapse; a hit overwhelming a region's charge is the same failure, not a new one |
| Continuous-frequency sine modulation from wall-clock time | Non-deterministic across replays/tests; ADR-0021's "no randomness, everything explainable" rule extends to presentation-adjacent state too |
| Interpolated (continuous) bypass curve | A step function keeps every zone boundary an exact, independently-computed test value; interpolation trades that for smoothness the issue does not require |
| A station command for privileged test impacts | The issue's own non-goals exclude weapon integration; a command surface with no real caller is the fake-finished-feature AGENTS.md and ADR-0002 D5 forbid |
| Serializing the attacker's frequency or exact impact energy to any client | Issue non-goal: "do not send exact enemy frequency to clients without later sensor entitlement" — enforced by a reflection test, not merely by review |
| Reusing `DamageHit.bypassPermille`/`EnergyAccount` directly from this issue | Both are Issue #23/#24's stand-in surface for a pipeline that does not exist yet; this issue's curve is self-contained and independently callable once #24 lands |
| Shipping oscillation amplitude non-zero by default | Broke ADR-0021 D5's idle-quadrant-does-not-churn test outright; zero-by-default preserves it and an operator opts in |

## Honest gaps

- Weapon integration still does not call `resolveImpact`; `applyTestImpact` is the privileged
  stand-in Issues #24/#25 are expected to replace with a real caller, the same posture
  `injectHeat` has held for Issue #21 since it shipped.
- Sensor-discovered attacker frequency does not exist; `applyTestImpact`'s attacker frequency
  is a caller-supplied test/server value, and Issue #35 is expected to gate real discovery.
- A positive oscillation amplitude causes genuine per-tick region-state churn — the bank
  revision advances every tick a modulating region is live, which the existing
  `ShieldPowerProjector` revision-coalescing does not further reduce. The shipped default ships
  at zero amplitude specifically so this cost is opt-in; a future issue profiling live traffic
  may want a separate low-rate "current frequency band" projection or presentation-side
  rounding if a server enables visible drift at scale.
- ~~No rendered exterior Valkyrien Skies ripple/collapse mesh exists;
  `voidcraft-adapter-vs-client` remains unpopulated.~~ **Closed by
  [ADR-0023](0023-client-shield-impact-presentation.md)**, which populates that module with the
  client-side render transform and the ripple geometry, and adds the localized exterior effect
  this ADR's D8 described but did not draw. The remaining absence is narrower and recorded in
  ADR-0023: nobody has visually verified a ripple, because this repository environment is
  headless.
- ~~No Fabric console screen currently reads `ShieldImpactPresentation`'s output.~~ **Closed by
  [ADR-0023](0023-client-shield-impact-presentation.md)**: the HUD overlay and
  `BridgeViewportScreen` both consume it, and ADR-0023 D7 adds the colour channel this ADR's D8
  left unimplemented.
- Live Valkyrien Skies two-client frequency/reinforcement command contention on a dedicated
  server is a documented absence, the same posture Issues #15–#21 recorded; two-client
  authority is proved at the station-protocol and unit-test layers here.
- Absolute replication/impact-resolution wall-clock budgets remain blocked on the
  unregistered `ref-server`; the benchmark asserts the exact energy identity and an
  instrument-mode ceiling, never a wall-clock budget, matching every prior shield ADR.

## Verification

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
./gradlew :voidcraft-model:test --tests 'dev.voidcraft.model.shield.*'
./gradlew :voidcraft-domain:test --tests 'dev.voidcraft.domain.shield.*'
./gradlew :voidcraft-domain:test --tests 'dev.voidcraft.domain.station.ShieldStationHandlersTest'
./gradlew :voidcraft-domain:test --tests 'dev.voidcraft.domain.bridge.BridgeAlertSystemTest'
./gradlew :voidcraft-persistence:test --tests 'dev.voidcraft.persistence.shield.*'
./gradlew :voidcraft-replication:test --tests 'dev.voidcraft.replication.shield.*'
./gradlew :test --tests 'dev.voidcraft.client.bridge.ShieldImpactPresentationTest'
./gradlew build
./gradlew checkFormat checkArchitectureSources checkArchitectureBytecode verifySelectedPins
./gradlew checkLifecycleEvidence checkForceEvidence
```

## Amendment 1 (2026-12-31) — A face with no emitter and no charge has nothing to break

D4 collapsed every enabled, not-yet-collapsed region a hit overflowed. A face with no emitter is such a
region: it is enabled, not collapsed and, after the first power tick leaks the bank's initial 1.0, has
charge 0. So a torpedo through the one unshielded face of a ship with emitters elsewhere (or through any face
of a ship with none) was a COLLAPSE: the whole bubble drawn shattering, the collapse sound, a recovery
countdown and a RECOVERY edge later, a `SHIELDS_COLLAPSED` alert, and a fire result reporting a collapse.

`ShieldFrequencyMath.nothingToBreak(state)` is true for a face with no emitter and less than one whole unit of
charge. `resolveImpact` leaves such a face's state exactly as it was, reports `collapsedThisImpact = false`
and severity `NONE`, and splits the energy exactly as before (absorbed 0, the same bypass), so the hull is
handed the same joules. `NONE` is never broadcast (D6's oracle rule) and raises no alert, so the hit is no
shield event to the eye or the ear; it is still journalled and still reaches `lastImpact`. A face with
emitters drained to 0 still collapses as D4 says, and an emitterless face that still carries charge still
absorbs it and collapses as before. No tuning, wire or save format changed.
