# Issue #23 — Authoritative damage pipeline

Owner: [Issue #23](https://github.com/CrazyMan28/voidcraft-prime/issues/23)
Record: [ADR-0019](../../docs/decisions/0019-authoritative-damage-pipeline.md)

This directory holds the verification notes for the Issue #23 prototype. The
executable evidence is the unit, golden, burst, lifecycle, threat, replication,
inspector, and visit-count tests on every `./gradlew build`. There is no live
dedicated-server weapon probe: production weapons are Issue #25 / #26, and
Valkyrien Skies 2.4.11 still emits no identity-level split (ADR-0005).

## Commands

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
./gradlew :voidcraft-model:test --tests dev.voidcraft.model.damage.* \
  :voidcraft-domain:test --tests dev.voidcraft.domain.damage.* \
  :voidcraft-replication:test --tests dev.voidcraft.replication.damage.* \
  :voidcraft-diagnostics:test --tests dev.voidcraft.diagnostics.damage.*
./gradlew checkFormat checkArchitectureSources checkArchitectureBytecode
```

## What the prototype demonstrates

- Integer energy conservation through shield, armor, toughness, leftover, and
  stopped terms.
- Data-driven materials on thin, thick, sloped, layered, edge, and corner
  geometries.
- Bounded ray and Euclidean-ball occupancy with documented tie-breaks.
- First-plan-over-budget admission and later `BUDGET_DEFERRED` re-resolve.
- Unload, non-resident chunk, save interruption, duplicate sequence,
  protection, cross-owner, and rollback.
- Voidcraft-owned `CONNECTED` / `DISCONNECTED` / `INCONCLUSIVE` observation
  that never mints a `ShipKey`.
- CLIENT origin and claimed-cell refusal before any hull read.
- Aggregate-only owner/ally projection; unauthorized observers see nothing.

## Documented absences

- Live dedicated-server projectile and VS identity-level split. The split
  policy is a safe deferral plus Issue #10 migration when successor evidence
  already exists.
- Production weapons, final damage engine, atmosphere, fire, repair, and a
  balanced material table.
