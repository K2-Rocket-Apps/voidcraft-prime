# Issue #131 — a hand-placed shield emitter becomes a region's own coverage

The decision record is
[ADR-0047](../../docs/decisions/0047-shield-emitter-block-placement-and-region-association.md).

## What runs on every build

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
./gradlew build
```

which includes, for this issue specifically:

| Suite | Proves |
|---|---|
| `:voidcraft-model:test --tests "*ShieldClassifierPlacementTest"` | the ship-local placement classifier over all six faces on a unit box; the forward-starboard and three-axis-corner ties resolve exactly as `ShieldClassificationGoldenTest`'s hit classifier already resolves them; an interior offset still names the face it leans toward; a far-field position (an un-fitted box) is refused rather than assigned a guess; and `classifyLocalPoint` agrees with `classify` given no incoming or normal vector, proving it is the same arithmetic rather than a second copy |
| `:voidcraft-domain:test --tests "*ShieldDiscoveryRulesTest"` | the block registers on `SHIELD_STATE` and `POWER_TOPOLOGY`; a placed emitter is authored operational, healthy, with no extension; an unfaced sample still authors one, because the type has no orientation to miss; and the registered block id is the one `ProductionMaterialCatalog` already prices |
| `:test --tests "*ShieldBlockRegistrationTest"` | the registered Minecraft id is the id the discovery catalog looks for; the emitter id is the one `ProductionMaterialCatalog` already names; the composition root wires the block, the discovery rule, the component type, *and* the new `registry.addListener(shields)` line region association depends on; `ShieldRegistrations.registerAll` actually registers the block and its item; and the block carries exactly one blockstate variant — no facing, unlike a thruster |
| `:test --tests "*ClientAssetCompletenessTest"` | `voidcraft:shield_emitter` has a resolvable blockstate, block model, item model, every texture the model names, and a lang key |
| `:voidcraft-adapter-fake:test --tests "*ShieldEmitterPlacementIntegrationTest"` | 9 cases: a placed emitter associates to the region its position implies, proved on all six faces; a forward-starboard boundary cell resolves by the documented tie order; placement raises `SHIELD_STATE` and `POWER_TOPOLOGY` on the cell, never a whole-ship invalidation; place, break, and place elsewhere carries authorship, association, and removal correctly, with nothing left behind; power follows adjacency for a placed emitter exactly as it already does for a fixture-installed one, and an isolated placement is unpowered; a hull extension that recentres the fitted field box reassociates an *unmoved* emitter to the region the new box implies — the `ShipFrame`/geometry version-bump interaction ADR-0047 D4 documents; destroying one of two emitters on a region drops its emitter-derived nominal capacity and demand; a block-built emitter and a fixture-installed one on matching trunks are served the same watts and absorb the same energy from the same stimulus; and an unload/reload keeps the same component identity and the same region association |

## Independent review

Two independent review passes, both separate agent contexts with deliberately different briefs.
Both found real issues, both closed and re-verified by execution — see
[`review/review-disposition.md`](review/review-disposition.md) for the full account: a dead
emitter key not being pruned from its region until reload (ADR-0047 D5), and the smoke script
missing its executable bit. The fixture-rig non-regression, tick-ordering, classifier-math, and
bounded-performance risk areas were all independently traced and confirmed sound, by code and by
forced (non-cached) test re-runs.

## What ran against a real dedicated server

`scripts/block-built-shield-smoke.sh` places `voidcraft:shield_emitter` blocks on a real
Valkyrien Skies ship with no `fixture install` anywhere in the run, the same negative-control shape
`scripts/block-built-flight-smoke.sh` uses for Issue #130's thrusters — a run that quietly installed
a fixture would be measuring the fixture rig instead of the placement path. See that script's own
header comment and `block-built-shield-smoke.txt` in this directory for the exact run, what it
proved, and — matching Issue #130's own documented gap — that a fully hand-built hull still has no
watts until [Issue #127](https://github.com/CrazyMan28/voidcraft-prime/issues/127) registers a
placeable generator, so a block-built emitter's recharge cannot be observed end to end yet; the
placement, discovery, region-association, and hit-resolution chain up to that point is what this
run establishes.

## Documented absence, and the missing prerequisite

**A fully hand-built hull has no watts, for the identical reason Issue #130 already documented.**
ADR-0016 attaches an emitter to a power network by adjacency, and the only power blocks registered
today are `voidcraft:power_conduit` and `voidcraft:emergency_cable`, neither of which generates.
[Issue #127](https://github.com/CrazyMan28/voidcraft-prime/issues/127) registers the generator,
storage, consumer, breaker, and reactor core; until it lands, a block-built shield array is
correctly unpowered and its recharge cannot be demonstrated end to end on a hull with no other
power source. `ShieldEmitterPlacementIntegrationTest`'s power-adjacency, oracle, and damage tests
prove the mechanism itself against a domain-level generator, exactly as ADR-0046 already had to for
thrusters.

**No screenshots of the block were taken.** `ClientAssetCompletenessTest` proves the blockstate,
model, and every texture it names resolve, and `scripts/client-smoke.sh` starts a real client with
no missing-asset warning, but neither is a human looking at the block in the world. The
`verification/issue-149-beam-vfx/` harness is the tool for that, and this issue's non-goals rule out
any shield visual-effect work beyond making the block itself render.
