# ADR-0024: Creating a Valkyrien Skies ship for developer testing

- **Status:** Accepted
- **Decision date:** 2026-08-17
- **Owner:** the pull request that introduced `/voidcraftdev ship spawnfixture`
- **Verification:** [`scripts/dev-ship-spawn-smoke.sh`](../../scripts/dev-ship-spawn-smoke.sh),
  `VsTestShipPlanTest`, `VsTestShipPlanDirectionParityTest`, `DevShipsTest`

## Context

The `/voidcraftdev` suite ([`docs/dev-commands.md`](../dev-commands.md)) exercises every implemented
Voidcraft system against a real hull. It had no way to produce a hull. In a fresh world `ship list`
correctly reported `no active ships` and every other command had nothing to operate on, so the
documented manual walkthrough began with a step the suite could not perform and a developer could not
perform either without first obtaining a Valkyrien Skies item by hand.

[ADR-0005](0005-vs-runtime-lifecycle-and-backend-support-policy.md) observation O1 recorded that
Valkyrien Skies 2.4.11 "has no assembly, disassembly, create, or delete method" in its public API.
That was written against 2.4.11 and remains the governing fact; this record does not overturn it. It
was nevertheless re-checked against the resolved artifacts rather than carried forward on trust,
because "the ADR says so" is not evidence about a jar:

| Surface | What it actually exposes |
|---|---|
| `org.valkyrienskies.mod.api.VsApi` | ship lookup, `getServerShipWorld`, `isChunkInShipyard`, three events |
| `org.valkyrienskies.mod.api.ValkyrienSkies` | lookup, coordinate conversion, distance helpers |
| `org.valkyrienskies.core.api.VsCoreApi` | events, attachment registration, transform/kinematics factories |
| `org.valkyrienskies.core.api.world.ServerShipWorld` | queries, aerodynamics, connectivity augmentations |

None of them creates a ship. The code that does is
`org.valkyrienskies.mod.common.assembly.ShipAssembler`, which reaches
`VsiServerShipWorld.createNewShipAtBlock` in `org.valkyrienskies.core.internal`. **Both of those
packages are forbidden to every module, including the adapters**, by
[ADR-0002](0002-boundaries-authority-tick-thread-model.md)'s `VS_IMPLEMENTATION_PACKAGE` rules, and
both boundary gates enforce it.

## Decision

### D1 — The command drives the assembler item, server-side, and names no implementation type

`VsTestShipFixture` builds a deterministic 7×7×1 stone plate, looks
`valkyrienskies:ship_assembler` up in `BuiltInRegistries.ITEM`, and calls Minecraft's own
`Item#useOn` against the plate's centre block. The engine's item implementation performs the
assembly. This is ADR-0005's "the only supported way" — a right-click with that item — performed by
the server rather than by a hand.

Rejected alternatives:

- **Call `ShipAssembler.assembleToShip` directly.** Forbidden by ADR-0002 and caught by both gates.
- **Call it by reflected class name.** This would pass the gates while defeating them, which is worse
  than failing: a rule whose enforcement can be routed around by a string is not a rule.
- **Ship no command and document the manual route.** The status quo, and the reason the suite was
  unusable from a fresh world.

### D2 — This is a new category of Valkyrien Skies dependency, and it is written down

Honesty requires stating what D1 does *not* achieve. Invoking a registered item's `useOn` does
ultimately execute code in `org.valkyrienskies.mod.common`. No module names that package, no gate
fails, and no VS type crosses a public signature — but the *effect* is a call into implementation
code that the bytecode gate cannot follow. The distinction Voidcraft is drawing is between the two
things the rule protects:

- **A class is not a contract.** `ShipAssembler`'s name, package, signature, and behaviour are
  upstream's private business, and depending on them makes Voidcraft's build a hostage to an internal
  refactor.
- **An item is.** `valkyrienskies:ship_assembler` is user-facing content with a documented behaviour
  that upstream's own recipes, creative tabs, and players already depend on. It survives internal
  refactors, and its absence is a runtime lookup miss with a clear message rather than a
  `NoClassDefFoundError`.

That is a real difference, and it is also not the same as an API guarantee. This record exists so the
dependency is a decision on the record rather than a claim in a class comment, per AGENTS.md's rule
that VS-shaped exceptions "require an architecture decision and targeted tests".

### D3 — What is *not* covered by D2's argument, and what is done about it

Two couplings survive that the registry id does not protect, and both are handled by checking the
world rather than by asserting a belief:

1. **The footprint.** `ShipAssemblerItem` iterates hard-coded `-3..3` bounds. Nothing in a registry
   id or an API signature pins that, and a widened footprint would silently absorb a developer's
   surrounding terrain into the ship while the command reported success. So after every assembly the
   command counts what the engine actually emptied and compares the ring of cells just outside the
   plan. A mismatch is logged at error level and carried into the reply as a `WARNING`; the reported
   block count is the observed one, never `PLATE_BLOCK_COUNT`.
2. **`UseOnContext`'s five-argument constructor** is `protected` in vanilla Minecraft 1.20.1 and
   `public` on this classpath only because Fabric API's `fabric-transitive-access-wideners-v1` widens
   it. Voidcraft already requires Fabric API, and the coupling fails loudly — a compile error, or an
   `IllegalAccessError` at runtime — so it is recorded rather than removed. The alternative public
   constructor requires a non-null `Player`, which the console form of the command does not have.

### D4 — Discovery is not bypassed, and the reply says so

Nothing in the spawn path mints a `ShipHandle`, writes into `VsShipAdapter`'s maps, or moves a
lifecycle state. The plate becomes an engine ship; `VsShipAdapter.reconcileLifecycle()` finds it on a
later tick through `getLoadedShips()` and promotes it under the same `DISCOVERED → ACTIVE` gate as a
hand-assembled ship. The command therefore reports a Valkyrien Skies ship id and explicitly tells the
developer to run `ship list` for the Voidcraft one, because at the moment it returns there is no
Voidcraft identity to report and inventing one is precisely what this decision forbids.

The set-difference over `getAllShips()` that identifies the new ship reads the *all* set rather than
the *loaded* set deliberately: a freshly assembled ship is registered synchronously but its shipyard
chunks load over the following seconds, so the loaded set would report a false "nothing was created"
and trigger a rollback over cells the engine had already emptied.

### D5 — The command refuses rather than damaging a world

Refusals, all applied before any block is placed: the site must be inside the buildable height; no
chunk it touches may be shipyard space; no entity may be standing in it; and every cell of the
footprint plus its headroom must already be air or replaceable. A failed assembly restores every
captured layer bottom-up — unless a ship was already created, in which case the plate is left as the
engine has it and the refusal names the ship ids for `/vs delete`, because rolling back over consumed
cells would undo nothing and hide the orphan.

`Error` is caught alongside `RuntimeException` around the assembly, and that is not defensive
padding: `assembleToShipFull` reports one of its two documented failures by throwing
`AssertionError("Couldn't move blocks")`, which no handler between here and `MinecraftServer` catches.
Verified in the 2.4.11 bytecode. A `VirtualMachineError` is re-thrown after the rollback attempt
rather than dressed up as a command refusal.

## Consequences

- A fresh, ordinary Minecraft world can run the whole `/voidcraftdev` flow.
- Voidcraft now depends on one Valkyrien Skies registry id and on that item's behaviour. A release
  that renames the item produces a named refusal; one that changes the footprint produces a warning
  on every spawn. Neither is silent, which is the property this record is really buying.
- `docs/dev-commands.md` is the operational documentation; this record is the rationale.
- Nothing here changes production gameplay. The command tree does not exist without
  `-Dvoidcraft.devCommands=true` and permission level 4.

## Amendment: production takes the same dependency (Issue #414, 2026-10-10)

[ADR-0111](0111-production-vessel-spawning-from-content.md) spawns a ship in production, from content, by the route this
record accepted for developer testing. Four things change, and nothing else here does:

- **D2 now covers production.** The assembler item's registry id and its behaviour are a dependency of a server that declares a
  vessel with a `spawn`, not only of the developer suite. A release that renames the item or widens its footprint produces the
  same named refusal (`ENGINE_REFUSED`, in `space vessels status` and the log) and the same warning, now in a server's log, and
  the vessel waits; nothing already built is touched.
- **The fixture is reached through a port.** `ShipConstructionPort` (`dev.voidcraft.domain.vessel`, beside the Ship API and not
  in it, so [ADR-0006](0006-ship-api-coordinate-lifecycle-and-error-model.md)'s seven ports are unchanged) is implemented by
  `VsShipConstruction` over `VsTestShipFixture`'s unchanged route, and by a fake world that models a hard stop. The scenario
  framework still calls the fixture directly.
- **The plate carries a label.** `assemble` sets the ship's slug (`vessel-<path>-r<revision>-<hash>`) in the same call as the
  assembly, so no tick can see a spawned ship without it; the label is a recovery tag the engine saves with the ship, never the
  ship's identity (D4 stands: a `ShipKey` is minted by discovery as for any ship).
- **D3's footprint check and D5's refusals carry over unchanged**, and the spawner adds its own site check (chunks resident, no
  block, ship or entity in the hull's volume plus 8 m) before it assembles anything.

The command still needs `-Dvoidcraft.devCommands=true` to *despawn* a vessel; spawning one does not, because it is content.

## Rollback

Delete `VsTestShipFixture`, `VsTestShipPlan`, `VsTestShipSpawn`, `VsTestShipSpawnException`,
`DevShipSpawner`, the `spawnfixture` command node, the two gateway methods, and
`scripts/dev-ship-spawn-smoke.sh`. Nothing else depends on them; the suite returns to requiring a
hand-assembled hull.

## Re-verification

```bash
./gradlew build
scripts/dev-ship-spawn-smoke.sh
```

The second boots a headless dedicated server on a fresh superflat world, asserts it starts with no
ships, spawns a fixture from the console, and asserts an **ACTIVE** Voidcraft ship afterwards — which
only ordinary discovery can produce.
