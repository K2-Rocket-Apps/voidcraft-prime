# Issue #130 — a hand-placed thruster becomes a commandable actuator

The decision record is
[ADR-0046](../../docs/decisions/0046-placed-thruster-orientation-and-discovery-refusal.md).

## What runs on every build

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
./gradlew build
```

which includes, for this issue specifically:

| Suite | Proves |
|---|---|
| `:voidcraft-model:test --tests "*BlockFacingAxesTest"` | the block-facing to ship-local-axis boundary over all six facings: unit length, six distinct axes, `opposite` is an involution pairing them into three axes, an exact round trip, refusal of an off-axis vector, and the neighbour step |
| `:voidcraft-domain:test --tests "*ThrusterDiscoveryRulesTest"` | both blocks register on `PROPULSION_STATE` and `POWER_TOPOLOGY`; thrust opposes the nozzle across all six facings; the six facings produce six *different* axes, so the rule cannot be ignoring the facing; parity with `DevFixtureRig`'s own `FORWARD`/`AFT`/`UP`/`STARBOARD` convention; the authored extension a player actually gets; a main engine's cone is about the axis it pushes along and admits forward but not backward; **a sample with no facing is refused** |
| `:test --tests "*VsBlockFacingParityTest"` | the Minecraft `Direction` mapping against Minecraft's own `getStepX/Y/Z` and `getOpposite` rather than a hand-written table, total and injective over all six, and a placed thruster's authored thrust as exactly the negated face normal |
| `:test --tests "*ThrusterBlockRegistrationTest"` | the registered Minecraft id is the id the discovery catalog looks for; the maneuvering id is the one `ProductionMaterialCatalog` already prices; the composition root wires the blocks, the rule *and* the component types; `registerAll` registers both; the blocks carry the six-way `FACING`; every facing has a blockstate variant |
| `:test --tests "*ClientAssetCompletenessTest"` | both new ids have a resolvable blockstate, block model, item model, every texture the model names, and a lang key |
| `:voidcraft-adapter-fake:test --tests "*ThrusterPlacementIntegrationTest"` | 15 cases: placement authors an oriented actuator with provenance; the raised invalidation names the cell and not the whole ship; rotation re-authors with a new key and leaves nothing behind; breaking removes and re-solves; a facing-less block is refused and a lost facing retracts the actuator; a block-built bank allocates identically to the fixture-installed equivalent; asymmetric loss changes the envelope, the residual and the torque; power follows adjacency; a fresh placement is `POWER_STARVED`; a main engine is `ALIGNMENT_EXCLUDED` off its cone; actuators survive an unload/reload; a twelve-block bank is incremental; two same-tick placements converge on one deterministic set; one actuator frame per ship per tick |

## What ran against a real dedicated server and a real Valkyrien Skies ship

```bash
scripts/dedicated-server-smoke.sh        # PASS
scripts/block-built-flight-smoke.sh      # PASS — summary in this directory
scripts/client-smoke.sh                  # PASS
```

`block-built-flight-smoke.sh` is the one runtime smoke that never installs a fixture, and it
asserts that it did not: a run that quietly installed one would be measuring the fixture rig
instead of the placement path. [`block-built-flight-smoke.txt`](block-built-flight-smoke.txt) is
the run's own summary. The load-bearing lines are the server's own inspector output, reproduced
here from the run log:

```
component#1 voidcraft:thruster/maneuvering ... at=(-28669952,129,12290047) forward=(0.0,0.0,1.0)  thruster:max=250000N  state=ENABLED power=0.00 demand=0.000 aligned=false
component#2 voidcraft:thruster/maneuvering ... at=(-28669952,129,12290049) forward=(0.0,0.0,-1.0) thruster:max=250000N  state=ENABLED power=0.00 demand=0.000 aligned=false
component#3 voidcraft:thruster/main_engine ... at=(-28669952,129,12290051) forward=(0.0,0.0,1.0)  thruster:max=2500000N state=ENABLED power=0.00 demand=0.000 aligned=true
component#5 voidcraft:thruster/maneuvering ... at=(-28669951,129,12290049) forward=(0.0,1.0,0.0)  thruster:max=250000N  state=ENABLED power=0.00 demand=0.000 aligned=false
```

Those four came from `/setblock ... voidcraft:thruster[facing=north]`, `[facing=south]`,
`voidcraft:main_engine[facing=north]` and `[facing=down]` respectively, at the ship's own shipyard
coordinates twenty-eight million blocks from where the hull is rendered. A nozzle facing north is
`-Z`, and the authored force is `+Z`.

## Documented absence, and the missing prerequisite

**No motion was observed, and none could be.** Valkyrien Skies does not integrate a ship's rigid
body on a server with no player connected — measured and written up at length in
`scripts/helm-flight-smoke.sh`, where a hull at 2.45 MN of thrust reported exactly 0.0000 m/s for
twenty-four seconds and did not fall under gravity either. Every run in this repository that ever
measured motion had clients attached. This run therefore asserts the chain up to the point the
engine takes the wrench, and stops there.

**No screenshots of the directional models were taken.** Issue #130 asks for them and this change
does not supply them. `ClientAssetCompletenessTest` proves each block's blockstate,
model and every texture the model names resolve — it does not parse the blockstate, so the
per-facing half is `ThrusterBlockRegistrationTest`, which asserts all six variants are declared
*and* that each carries the rotation that puts the nozzle on the face it names. And
`scripts/client-smoke.sh` starts a real client with no missing-asset warning. But none of that is
a human looking at a nozzle. The
`verification/issue-149-beam-vfx/` harness is the tool for it.

**A fully hand-built hull has no watts, and that is a missing prerequisite rather than a defect
here.** ADR-0016 attaches an actuator to a power network by adjacency, and the only power blocks
registered today are `voidcraft:power_conduit` and `voidcraft:emergency_cable` — neither generates
anything. [Issue #127](https://github.com/CrazyMan28/voidcraft-prime/issues/127) registers the
generator, storage, consumer, breaker and reactor core. So the achieved wrench in the run above is
correctly zero and every placed actuator is correctly `POWER_STARVED`, which this run asserts by
name rather than working around. Issue #130's "a hull built from placed blocks flies" criterion is
met as far as the actuators and the command chain go, and is blocked on #127 for the watts.
