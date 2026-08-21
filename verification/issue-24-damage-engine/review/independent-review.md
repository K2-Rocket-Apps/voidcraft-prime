# Issue #24 independent review and disposition

- **Review date:** 2026-08-20
- **Reviewer:** separate GPT-5.6 Terra agent context
- **Review type:** independent same-family review; no cross-model review was
  requested by the repository owner
- **Edits by reviewer:** none

The reviewer inspected the complete Issue #24 working tree against the issue
contract, ADR-0020, ADR-0027, and the repository working agreement. It found
five defects. The implementing context fixed every finding and reran the named
regressions; this was not a no-findings approval.

## Findings and dispositions

| Priority | Finding | Disposition and executable evidence |
|---|---|---|
| P0 | The live bootstrap composed `ProtectionPolicy.ALLOW_ALL`, bypassing every production protection decision. | `DamageProtectionPolicies.productionDefault()` now returns a fail-closed `PROTECTION_UNCONFIGURED` policy owned by the application layer, and `VoidcraftBootstrap` composes it. `DamageProtectionPoliciesTest` pins the denial; the existing protected-hit integration proves that a denial changes no hull state. |
| P1 | Hull/component/integrity committed before the shield systems, so a later shield failure could leave a partial P8 outcome. | `ShieldSystem` and `ShieldPowerSystem` now expose opaque reversible, unpublished P8 transactions. `DamageEngine` applies those first, commits hull/component/integrity, rolls the shield tokens back on any later refusal or exception, and publishes shield causal/presentation feedback only after the full core commit. `DamageEngineIntegrationTest.interruptedP8RestoresTheShipApiBatchAndFreshResolutionCommitsOnce` injects a component-boundary failure after both shield transactions and proves exact shield bank, hit view, impact view, block, component, queue, and retry recovery. |
| P1 | A provisional block commit notified structure listeners before a later listener/component failure could restore it, leaking phantom topology work. | `ShipBlockPort.commitWithoutStructureNotification` is the narrow enclosing-transaction primitive implemented by both production adapters and the scenario fake. `LiveDamageHull` uses it for forward and inverse block batches; `DamageEngine` alone publishes the exact typed invalidation after composite success. The rollback integration asserts zero structure notifications, invalidations, and causal facts after the injected failure, then exactly one successful consequence after retry. |
| P1 | Sparse integrity admission had no cap even though persistence refuses more than 1,000,000 entries. | `DamageRuntimeConfig.maxIntegrityEntriesPerShip` is validated against `DamageStateSnapshot.MAX_INTEGRITY_ENTRIES`; `DamageState` checks the atomic final footprint before mutation and snapshot install; `DamagePipeline` returns terminal `STATE_CAPACITY` before staging. `DamageStateTest` proves capacity, capacity-plus-one refusal without mutation, same-plan removal credit, and the explicit pipeline fault. |
| P2 | `VISION.md` claimed completion and completed review before the issue was merged or the pending review had been disposed. | The claims remained local and unpublished while the review was pending. They were corrected to describe the actual fail-closed and composite-transaction design only after all five fixes and the executed disposition run; they land atomically with the implementation on `main`. |

## Executed disposition run

Using Eclipse Temurin 17.0.20+8 on Windows 11:

```text
gradlew.bat :voidcraft-domain:test \
  --tests dev.voidcraft.domain.damage.DamageStateTest \
  :voidcraft-adapter-fake:test \
  --tests dev.voidcraft.adapter.fake.DamageEngineIntegrationTest \
  :voidcraft-application:test \
  --tests dev.voidcraft.application.damage.DamageProtectionPoliciesTest \
  --rerun-tasks
```

Result: `BUILD SUCCESSFUL` in 1m 37s; all 17 selected tasks executed rather
than being accepted from Gradle's up-to-date cache. Broader module, architecture,
pin, lifecycle, force-evidence, and environment-qualified release results are
recorded in the parent verification README.

After the disposition run, causal-feedback publication was also made
non-authoritative: a journal or presentation failure after the physical commit
is counted and traced as degraded feedback, never rolled back or replayed as a
second physical hit. The lifecycle and live-composition regressions were forced
again (`BUILD SUCCESSFUL` in 1m 45s; 13 tasks executed), followed by the complete
forced module suite and repository gates recorded in the parent README.
