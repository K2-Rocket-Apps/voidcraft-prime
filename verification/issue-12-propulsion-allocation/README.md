# Issue #12 — placement-aware propulsion and bounded control allocation

This issue's evidence is executable on every build rather than archived from a
live run, the same shape Issues #14 and #20 used. The decision record is
[ADR-0014](../../docs/decisions/0014-placement-aware-propulsion-and-control-allocation.md).

## What runs on every build

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
./gradlew build
```

which includes, for this issue specifically:

| Suite | Proves |
|---|---|
| `:voidcraft-model:test --tests "dev.voidcraft.model.propulsion.*"` | golden solver fixtures (symmetric, asymmetric, underactuated, saturated, damaged, depowered, changing centre of mass), feasibility reduction with every exclusion reason reachable, the alignment cone from both sides, `F = m·a` / `τ = I·α` goldens that a transposed tensor fails, a 250-case property suite (box bounds, per-actuator limit compliance, exact residual accounting, never-worse-than-idle, bit-identical determinism), and instrument-mode benchmarks at 24/120/400 actuators under a saturating demand |
| `:voidcraft-domain:test --tests "dev.voidcraft.domain.propulsion.*"` | codec round-trips and refusals; the system against the real registry — dirty-driven caching, generation turnover on damage/removal/reorientation and never on a demand write-back, client-origin refusal, demand commit thresholds, bounded journaling |
| `:voidcraft-diagnostics:test --tests "dev.voidcraft.diagnostics.propulsion.*"` | requested-versus-achievable explanation with named exclusions, bounded per-actuator lines |
| `:voidcraft-adapter-fake:test --tests "dev.voidcraft.adapter.fake.PropulsionIntegrationTest"` | the whole loop to observed motion: demanded acceleration → feasibility → allocation → one published frame → integrated velocity; asymmetric damage yaws the ship; reorientation reverses authority; a moved centre of mass changes the split |

## Documented absence

No live Valkyrien Skies dedicated-server motion run happened in this change.
The Issue #11 harness ([`verification/issue-11-force-backends`](../issue-11-force-backends/README.md))
remains the tool; its 64-actuator composition timing already measured the batch
this issue relies on, and ADR-0014 D2 names the `τ = I·α` experiment the next
live run should add to falsify the tensor reference point. Issue #13's helm
slice is the natural vehicle.

## Review

Independent review records and their disposition live in
[`review/`](review/review-disposition.md).
