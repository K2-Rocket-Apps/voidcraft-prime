# Issue #127 — the four remaining power blocks and the reactor core, placeable by hand

The decision record is
[ADR-0047](../../docs/decisions/0047-placed-power-blocks-and-the-reactor-core.md), which also
corrects a prediction [ADR-0046](../../docs/decisions/0046-placed-thruster-orientation-and-discovery-refusal.md)
made about this issue before it was implemented.

## What runs on every build

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
./gradlew build
```

which includes, for this issue specifically:

| Suite | Proves |
|---|---|
| `:voidcraft-domain:test --tests "*PowerDiscoveryRulesTest"` | all seven power block rules (conduit, emergency cable, breaker, generator, storage, consumer, and the new `reactor_core`) register on `POWER_TOPOLOGY`; a freshly placed breaker is closed; each block's declared capacity is the one a player actually gets; `reactor_core` authors the same `power/generator` type `power_generator` does, at `DEFAULT_REACTOR_CAPACITY` (1024 W) — pinned against `ReactorTuning.defaults().warpCoreThresholdWatts()` rather than a copied literal, so a future tuning change that raises the threshold fails loudly; no power rule refuses an unoriented sample, because none of the seven reads facing |
| `test --tests "*PowerBlockRegistrationTest"` (`voidcraft-bootstrap`) | the registered Minecraft id and the `BlockTypeId` the discovery pass looks for agree, for all five newly registered blocks; every one is priced through `ProductionMaterialCatalog` as `ship_system`; placing each authors the expected component; the composition root wires `PowerRegistrations.registerAll()` alongside the already-wired `PowerTypes`/`PowerDiscoveryRules` registration; `registerAll` actually registers all five blocks and the breaker's block entity type; the breaker's blockstate carries both an `open=true` and an `open=false` variant |
| `test --tests "*ClientAssetCompletenessTest"` | all five new ids have a resolvable blockstate, block model, item model, every texture the model names, and a lang key |
| `test --tests "*DevFixtureRigTest"` | `fixture install` now also refuses on a hull that already has a placed power component (mirroring the existing placed-actuator guard), so it cannot double-count generation, storage, and demand beside a hand-built trunk |
| `:voidcraft-adapter-fake:test --tests "*PowerBlockPlacementIntegrationTest"` | placing each of the five blocks authors a component with the extension a player actually gets, including `reactor_core`'s higher declared capacity; breaking one removes exactly its own component; placement raises `POWER_TOPOLOGY` naming its own cell, never a whole-ship rescan; a placed `reactor_core` is adopted under the warp-core `ReactorTuning` profile while a placed `power_generator` in the same run is adopted under the auxiliary profile — the two blocks are not indistinguishable; a block-built trunk (`reactor_core`, conduit, breaker, storage, consumer) reaches the identical allocator outcome (generation, consumption, conservation) as the same rig fixture-installed at the same cells; a full trunk survives unload/reload with its declared capacities intact |

`PowerDiscoveryRules`, `PowerTypes.registerInto`, and the composition-root wiring for both were
already in place since Issue #15 — `PowerBlockPlacementIntegrationTest`'s sibling suites
(`PowerNetworkIntegrationTest`, `PowerAllocationIntegrationTest`, `ReactorThermalIntegrationTest`)
already proved the conduit/breaker/generator/consumer path end to end through the fake adapter, so
this issue's own tests are scoped to what changed: the five newly *registered* blocks, `storage`'s
own placement path (never exercised by placement before), and `reactor_core`.

## What ran against a real dedicated server and a real Valkyrien Skies ship

```bash
scripts/dedicated-server-smoke.sh        # PASS
scripts/power-block-flight-smoke.sh      # PASS — summary in this directory
scripts/client-smoke.sh                  # PASS — no missing-asset warnings
```

`power-block-flight-smoke.sh` is the one runtime smoke that never installs a fixture, and it
asserts that it did not: a run that quietly installed one would be measuring the fixture rig
instead of the placement path — the same discipline `block-built-flight-smoke.sh` (Issue #130) set
for propulsion. [`power-block-flight-smoke.txt`](power-block-flight-smoke.txt) is the run's own
summary. The load-bearing lines are the server's own inspector output, reproduced here from the run
log (ship-local shipyard coordinates, tens of millions of blocks from where the hull renders):

```
component#1 voidcraft:power/generator ... from=voidcraft:reactor_core@(-28669952,129,12290047) power:power/generator declared=1024 link=16 closed=true
component#3 voidcraft:power/breaker   ... from=voidcraft:power_breaker@(-28669952,129,12290049) power:power/breaker declared=0 link=16 closed=true
component#5 voidcraft:power/storage   ... from=voidcraft:power_storage@(-28669952,129,12290051) power:power/storage declared=32 link=16 closed=true
component#7 voidcraft:power/consumer  ... from=voidcraft:power_consumer@(-28669952,129,12290053) power:power/consumer declared=8 link=16 closed=true
component#9 voidcraft:thruster/maneuvering ... thruster:max=250000N state=ENABLED power=1.00 demand=0.000 aligned=false

power: networks=1 isolated=0 topologyVersion=16 ownershipValid=true dirty=false
power-net#1:nodes=8:conduits=4:breakers=1:gen=1024:store=32:demand=8:bottleneck=16:alloc=g80/c16/ch0/dch0/u64

power-node#1 mode=RUNNING ceiling=80W requested=80W utilized=16W heat=0(+16/-16/-0) coolant=8000 coolingDamage=0? alarm=NOMINAL cause=NONE
```

(`coolingDamage=0?`: `ReactorInspector`'s own format string prints a per-mille sign there, but the
captured log's own encoding wrote a literal `?` in its place — quoted here exactly as the run's log
file recorded it rather than corrected, since this README's evidence is the log, not the source.)

A trunk of `reactor_core`, four conduits, a breaker, storage, and a consumer, built entirely from
`/setblock`, formed exactly one eight-node network whose declared generation (1024 W), storage
(32 watt-ticks), and demand (8 W) are the sum of the placed blocks' own defaults. The placed
thruster beside it went from `power=0.00`/`excluded=POWER_STARVED` — its state under Issue #130's
own run, which never placed a power block — to `power=1.00`, fed by watts a player generated. The
reactor core is a real, ramping `ReactorThermalSystem` reactor: `mode=RUNNING`, a ceiling that
tracked its `AUTO` target (last utilized plus headroom, per ADR-0017 D1, not the full 1024 W
declared capacity — an idle reactor idles down rather than venting heat forever), real heat and
coolant, `alarm=NOMINAL`.

Opening the placed breaker with `/voidcraftdev power breaker` split the network into three —
the generator's side, the breaker itself with both incident edges disabled, and the
storage/consumer/thruster side — exactly the three-way split `PowerNetworkIntegrationTest` already
proves on a plain conduit-breaker-conduit line built from `fixture install`:

```
power: networks=3 isolated=0 topologyVersion=18 ownershipValid=true dirty=false
```

and the thruster on the far side reported `excluded=POWER_STARVED` again — a placed breaker gates
its physical links exactly as a fixture-installed one does. Closing it restored `networks=1` and
`power=1.00`. Breaking the storage block afterward removed exactly its own component (`live=9` to
`live=8`, `component#5` gone) and left the reactor core, breaker, and consumer's components
untouched.

## Documented absences, named rather than worked around

**No motion was observed, and none could be**, for the same reason `block-built-flight-smoke.sh`
gives: Valkyrien Skies does not integrate a ship's rigid body on a server with no player connected.
This run is about whether the trunk feeds the actuator, not about whether the hull then moves.

**No screenshot of the breaker's open/closed blockstate was taken.** `ClientAssetCompletenessTest`
proves both variants' blockstate, model, and every texture the model names resolve, and
`PowerBlockRegistrationTest` proves the blockstate declares both variants; neither renders a frame.
`scripts/client-smoke.sh` starts a real client with no missing-asset warning. But none of that is a
human watching the block open and shut. A screenshot harness in the shape of
`verification/issue-149-beam-vfx/` is the tool for that, and this issue does not add one.

**Placement authority is a documented absence, not a policy invented here.** See ADR-0047 Decision
D3: ADR-0026 answers which ship owns an already-placed block, not who may place one on a ship they
do not own. Issue #130 registered two placeable blocks under the same silence; this issue repeats
that posture rather than inventing a policy a second time.
