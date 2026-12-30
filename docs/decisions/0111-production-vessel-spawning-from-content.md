# ADR-0111: Production vessel spawning from content: a template, a place, a ledger and a label

- **Status:** **Accepted.** Phase B of Issue #414 built it, after slice 3 of Issue #38 and Issue #415 had merged, and
  reconciled this record with what they built. [As built](#as-built-phase-b) lists every place the text below was
  superseded by the build; the decisions themselves stand. The values marked **Ruling: GAMEPLAY-VALUE** stay proposed until
  the human owner rules on them.
- **Decision date:** 2026-10-06
- **Owner:** [Issue #414](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/414)
- **Prerequisites:** [ADR-0002](0002-boundaries-authority-tick-thread-model.md),
  [ADR-0003](0003-scale-tiers-budgets-fixtures-replication-profiling.md),
  [ADR-0005](0005-vs-runtime-lifecycle-and-backend-support-policy.md),
  [ADR-0006](0006-ship-api-coordinate-lifecycle-and-error-model.md),
  [ADR-0008](0008-ship-identity-persistence-and-migration.md),
  [ADR-0024](0024-developer-test-ship-creation.md),
  [ADR-0025](0025-space-dimension-sectors-celestial-registry-and-transitions.md),
  [ADR-0030](0030-ship-shipyard-chunk-residency-keep-alive.md),
  [ADR-0058](0058-one-command-combat-scenarios.md),
  [ADR-0109](0109-space-content-framework.md) (D2, D6, D7, D11, D12, D13)
- **Owner rulings this record encodes:** none yet. ADR-0109 D11 ruled that a vessel is a tracked reference to a ship
  that already exists and that spawning one in production is a follow-up. Everything below is this record's proposal.
  The choices that decide how the game plays, as opposed to how it is built, are marked
  **Ruling: GAMEPLAY-VALUE** and collected in [Rulings for the owner](#rulings-for-the-owner).

## Context

ADR-0109 gave the sky a way to show a vessel and gave a sensor a way to find one, by tracking a ship that exists.
Nothing makes one exist. Issue #414 asks for the other half: a server or an operator declares a vessel in content and
a ship appears in `voidcraft:space`, owned and tracked correctly, found again after a restart and not duplicated.

Eleven facts about this repository decide the design more than the issue text does. Each was read in the code, and
facts 3, 5, 6 and 7 were also measured (see [Verification](#verification)).

1. **Nothing can create a ship through an API.** `ShipLifecyclePort`'s Javadoc says so in as many words ("a Ship API
   that offered `createShip` would be offering something no adapter can implement"), ADR-0001 audited Valkyrien Skies
   2.4.11 and found no create, assemble or delete method, and ADR-0005 O1 saw a ship exist only because something
   right-clicked `valkyrienskies:ship_assembler`, which takes the 7x7 square around the clicked block and nothing else.
2. **One route exists, and only the developer suite uses it.** `VsTestShipFixture` builds a 7x7 stone plate and drives
   the assembler item server-side (ADR-0024). It is wired into `VoidcraftBootstrap` inside the developer-commands
   block, and its callers are `ship spawnfixture`, `ship spawn` and the scenario framework. Production has no path.
3. **"A ship template" already exists, as Java.** `Blueprint` is a map of cell to block-and-facing, relative to the
   assembled plate's centre (`y = 0` is the plate layer, `+Z` is the bow, `+X` is port, ADR-0062), and `HullSource` is
   its streamed form. `ScenarioBuild.ship` and `streamedShip` assemble a plate, wait for discovery, and commit the hull
   through `ShipBlockPort.commit`. Every hull is code (`EndeavourHull`, `TenderHull`, `ScenarioHulls`, `CoscoHull`),
   and there is no data format. **They are deterministic functions**: the throwaway experiment built six of them twice
   and got the same canonical hash each time.
4. **A ship's identity arrives after the ship does.** `spawnPlate` returns an engine id. Voidcraft mints the `ShipKey`
   later, on a reconciliation tick, when it discovers the ship (ADR-0024 D4).
5. **The identity mapping is written late.** ADR-0008 D3 and D4: the `ShipKey` to engine-id file is written when a ship
   leaves `ACTIVE`, which the qualified release rarely does (ADR-0005 O4), and at a graceful shutdown. After a hard stop,
   ships made since are re-minted from the file's older counter, so a stored key could in principle name another ship;
   ADR-0105 says the same of a corrupt file. **Measured, and milder than the text:** a graceful restart kept `ship#1`,
   and a `kill -KILL` after two more ships were made kept both of their keys, `ship#2` and `ship#3`, though neither had
   been written. Ship ids only grow and the engine reports ships in that order, so re-minting reproduces the numbers.
   A key can change only if something breaks that order. It was not seen, and it is not ruled out.
6. **A ship's slug is persisted by the engine**, and ADR-0005 O2 measured the engine's own slug surviving a restart.
   `VsTestShipFixture.name` sets one through the public `ServerShip.setSlug` (charset `[a-z0-9-]`, 1 to 64 characters),
   by engine id, with no `ShipKey` needed. **Measured:** a slug set with the engine's own `/vs rename`, which writes the
   same field, survived a graceful restart and, after `save-all flush`, a `kill -KILL`; and a selector by the old name
   then answered `Ship not found`, so the check can fail and its silence means something. Phase B's live proof re-reads
   a slug set through `VsTestShipFixture.name` itself.
7. **`voidcraft:space` has no gravity** (ADR-0025 D9), so a plate assembled in the void stays where it was made.
   **Measured:** `ship spawnfixture` through `execute in voidcraft:space` assembled a plate at `(150000, 128, 400)` in the
   middle of the void, Voidcraft discovered it as `ship#1`, and its frame put the plate's centre at
   `(150000.50000002608, 128.5000000000002, 400.4999999869615)` (the block's centre to within 3e-8 m, identity rotation, scale
   1), unchanged to every printed digit twenty seconds later.
8. **A loaded ship keeps itself resident.** `VsShipAdapter` renews a ticket on her shipyard region with a nine-chunk
   margin (ADR-0030 D2) and, since ADR-0030's amendments, on every shipyard chunk and the world footprint the physics
   needs. A ship the server has loaded needs no one near her, and ADR-0005 O4 measured one loaded again after a restart
   with nobody connected.
9. **Structure may be committed in P8** (ADR-0006 D5), and `ShipBlockPort.commit` is declared `@CalledIn(P8_COMMIT)`.
   The scenario framework commits hulls from a P3 script step (ADR-0058), which this record does not copy.
10. **A block id the game does not have becomes air without a word.** `VsShipAdapter`'s commit resolves a type with
    `BuiltInRegistries.BLOCK.get(...)`, which answers the registry's default for an unknown id, and that default is air.
    A template naming a block from a mod that is not installed would build a hull full of holes and report success.
11. **Per-ship durable state is keyed by `ShipKey`**: components, damage, power, atmosphere, repairs, and the operator's
    damage claims (`damage-claims.txt`, `ship.12=<uuid>`). All of it is already durable and already follows a ship that a
    player boards, damages, tows or flies away. The only thing a vessel adds is the content-to-ship link.

## Scope

In: what a content-declared vessel is and where it is stored; how a declaration names a place; spawning through the
Ship API and the Ship ID lifecycle; idempotence across restarts and crashes; the rules for a boarded, damaged, taken,
flown-away or destroyed vessel; despawn; refusals and fault codes; the pack schema and the operator guide;
diagnostics; the live proof.

Out, per the issue and ADR-0109: tracking, projecting and per-player filtering of a vessel (slice 3); sensor-range
detection; crew, patrol and enemy behaviour; hulls above the patrol class (ADR-0003's 25,000 blocks), whose setup
costs the server minutes (ADR-0089); a taller dimension (Issue #415); moving an existing ship between sectors.

## Decision D1: A content vessel is a ship built from a stored template

The issue's three candidates, against the facts above.

| Candidate | Verdict |
|---|---|
| **A saved template** (blocks as data) | **Chosen.** An operator or a distribution can write one without Java; it can be size-capped, validated before anything is built, versioned by a schema number and a fingerprint, and read back to the same cells. The experiment round-tripped six real hulls through it exactly. |
| A procedural hull (a Java generator) | Rejected as the content source. Every repository hull is code an operator cannot author, and the large ones cost the server minutes. A later `kind` of template could name a generator, and nothing here prevents it. |
| A reference to a curated ship | This is not a spawn. It is what slice 3 builds: a vessel entry with no `spawn` binds to a ship that exists. This record adds the `spawn` half to the same entry. |

**A vessel is a ship built from a template and then left alone.** After it is built, content never rebuilds, repairs,
moves or reverts it (D7). The framework keeps only a ledger entry that says it was made (D6).

## Decision D2: The template is a strict, versioned JSON file, relative to the plate

- **Where it lives.** A template has a key, `namespace:path` with `path` in `[a-z0-9_]+(/[a-z0-9_]+)*`, so a key cannot
  name a parent directory. The operator's copy is `<world>/voidcraft/vessels/<namespace>/<path>.json` and wins; the
  jar's copy is `data/<namespace>/space/vessels/<path>.json`. A template is read only if a declaration names it, so an
  unused file costs nothing. Voidcraft ships one, `voidcraft:survey_skiff`, which is the worked example in the guide.
- **Format, schema 1.** One object with `schema` (must be 1), `id` (must equal the key it is filed under), an
  optional `title`, a `palette` of 1 to 64 named block states (`block`, and an optional `facing` of `north`, `south`,
  `east`, `west`, `up` or `down`), and `ops`, 1 to 4,096 operations applied in order, a later one replacing an earlier
  one at the same cell, exactly as `Blueprint` does: `set` (`at`, `with`), `fill` (`from`, `to`, `with`) and `remove`
  (`from`, `to`). Air in the palette is refused: emptying a cell is `remove`. A `remove` that covers a plate cell and is
  not undone by a later `set` or `fill` survives as a **plate removal**, which the build commits as a `RemoveBlock`; a
  `remove` of any other cell only undoes an earlier operation, because every cell off the plate is air in a ship that has
  just been assembled.
  The reader is the repository's own `StrictJson`, so a duplicate key, a fraction, an exponent and nesting past 16 are
  refused as they are everywhere else in space content.
- **Bounds.** Every coordinate is relative to the plate's centre block, with `|x|` and `|z|` at most 64 and `y` from -32
  to 127. One operation may cover at most `max_vessel_blocks` cells and the operations together at most 100,000, so no
  `fill` can be made to cost a million cells before the cap is checked. The finished template places at most
  `max_vessel_blocks` blocks (D10).
  **Why 64.** When this was decided the adapter kept every chunk within nine of a loaded ship's bound resident (ADR-0030
  D2), so a hull within 64 cells of the plate was always inside that margin and needed no ticket of its own after
  assembly. It also bounds the spawn-time site check to about a hundred chunks. ADR-0030's fifth amendment cut that
  margin to two chunks, and the spawner now holds its template's footprint resident while it commits
  (`ShipBlockPort.holdResident`, every tick of `BUILDING`); 64 still bounds the site check, and the hold's reach of 128
  cells is twice it.
- **The plate stays.** The 49 stone blocks of the assembled plate are part of every ship, as they are part of every hull
  in the repository (the drone's keel is the plate). A template that does not want a plate cell says `remove`.
- **A template holds blocks and nothing else.** `Blueprint`'s own rule: "Nothing in a blueprint is a component."
  Discovery authors every console, conduit, reactor and engine from the blocks, as it would for a hull a player built.
  There are no block entities, inventories or NBT, no initial power and no crew.
- **Orientation is a bow direction.** A declaration's `facing` is where the template's `+Z` points in the world,
  `north`, `east`, `south` or `west`, `south` by default. The turn is applied to the template's cells and facings before
  anything is committed. The ship itself is assembled with the engine's identity rotation: there is no teleport or
  rotation API to call and none is needed. The experiment checked the turn, computed from a rotation matrix, against
  `Blueprint.turned` and `HangarCraft.turnedBowToward` for all four directions on two hulls.
- **Identity of a template.** A template's fingerprint is the first 64 bits of the SHA-256 of its cells in canonical
  order (`y`, `z`, `x`) with each cell's block and facing. It does not depend on how the file was written (boxes, sets
  or order), so reformatting a template never reads as a change.
- **Size.** The experiment's encoder, which merges cells into boxes greedily, wrote the Endeavour (2,356
  blocks) in 469 operations and 26,591 bytes (3,411 gzipped, which is what a jar entry costs), the escape pod in 1,015
  bytes and the tender in 5,855. A 25,000-block template is well inside the 1 MiB file cap.

## Decision D3: A declaration names a template, a place, a facing and a revision

The pack and the operator file gain one array. An entry is a vessel entry in slice 3's sense with a `spawn` object; an
entry without one is slice 3's tracked reference to a ship that already exists.

```json
{"vessels": [{"id": "voidcraft:cradle_skiff", "spawn": {
    "template": "voidcraft:survey_skiff", "at": [150000, 128, 400], "facing": "west", "revision": 1}}]}
```

- **`at` is the world block coordinate of the plate's centre.** The ship appears there: the template's cell `(0, 0, 0)`
  is the block at `at`. Placement is checked against content at admission, and against the world at spawn (D5), so a
  refusal here never reaches the world:
  - inside the sector envelope (`OUTSIDE_ENVELOPE`), and the template's cells, turned, inside the world's band with its
    4 m margin (`NOT_IN_SLAB`). The band is the pinned generation's (Issue #415's `SlabBand`), so a generation 1 world
    admits what it always did and a generation 2 world the 1,024 m column;
  - clear of every curated block-built object within the vessel's turned volume plus 8 m, and of every other vessel's
    (`SITE_OVERLAPS_CONTENT`). A hull is a rigid body in the world: one spawned inside an asteroid would be shoved out of
    it, so the catalog refuses the declaration instead;
  - clear of the **procedural** objects the world's seed places, which a catalog cannot know: it is admitted without them.
    When the catalog is taken, the runtime asks the planner (`ObjectPlanner.blockBuiltReaching`) whether a planned
    block-built object reaches the hull and its margin, and a vessel with no ship yet that one reaches is **not built**,
    with the cause `SITE_OVERLAPS_PLANNED` named once at `WARN`. It is a deferral, not a refusal: a reload that changes
    the density, or a different revision, asks again, and a vessel that already stands is untouched.
- **A vessel is not confined to the slab, but its spawn is.** ADR-0109 D7 says vessels are not block-form content and are
  not confined to the 384 m slab, which is true of a ship in flight. A spawn is different: the assembler builds the plate
  from world blocks at `at`, and a ship's shipyard cells keep the heights they were made at (the experiment's frame has
  `modelAnchor.y` equal to `worldAnchor.y`, 128.5), so the hull must be buildable in the dimension's column. After that the
  ship goes where a player takes her. Nothing a declaration stores is a height the dimension could outgrow.
- **`revision` is the declaration's generation** (1 to 9,999, default 1), and the ledger key is `(id, revision)`. This is
  ADR-0109 D2's rule for authored objects: durable state attaches to the whole identity, so changing which ship a key
  means is a deliberate act, a new revision, never a silent consequence of an edit. It is unrelated to the world's
  placement generation, which governs procedural objects only.
- **The dimension is `voidcraft:space`**, fixed.

## Decision D4: One new port, beside the Ship API and not in it

ADR-0006 left `createShip` out of the Ship API because no adapter could implement it. One now can, by driving the
assembler item, so what is missing is a port for the engine-specific part, and it does not belong among the seven
ports ADR-0006 approved: the Ship API stays exactly what it was, and `ShipApiSurfaceTest` is untouched.

`dev.voidcraft.domain.vessel.ShipConstructionPort` (the domain module, so the fake adapter can implement it), on the
server thread, naming no engine type:

| Method | Contract |
|---|---|
| `SiteReport inspectSite(dimension, volume, plateFootprint)` | Whether the chunks are resident, whether any block stands in the turned hull volume, whether any ship's bounds or any entity reaches into it plus 8 m. Never loads a chunk; answers `NOT_RESIDENT` instead. |
| `AssembledPlate assemble(dimension, plateCentre, label)` | Builds the 7x7 plate, drives the assembler, **sets the label in the same call and the same tick**, and returns the engine id. A refusal (`ShipConstructionException`) puts the world back where the fixture can, and names the reason. At most one ship is created. |
| `Optional<ShipKey> shipOf(plate)` | The ship's key once discovery has promoted it, through `handleForEngineId`, not a scan. |
| `Labelled shipsLabelled(label)` | The current keys of every ship carrying the label, and how many carry it that Voidcraft has not discovered yet. |
| `boolean crewAboard(ship)` | Whether any player is aboard, by the same membership rule station proximity uses. |
| `boolean delete(ship)` | Deletes through Valkyrien Skies' own `/vs delete`, by engine id, as `VsTestShipFixture.delete` does. |

Nothing writes Valkyrien Skies state directly. `VsShipConstruction` (the live adapter, over `VsTestShipFixture`'s
unchanged route) and the fake world both implement it. The scenario framework keeps calling `VsTestShipFixture` as it
does today, so the engine knowledge stays in that one class and neither caller learns more of it than the other.

**The fake's behaviour** mirrors the engine's observable contract and nothing more: `assemble` adds a plate ship with
a fresh far model region (as `FakeScenarioStage.spawnPlate` does), records its label, and leaves discovery to the next
`reconcileLifecycle`; `shipsLabelled` counts a ship the fake has not yet reconciled as undiscovered; and
`crash(keepUnsavedShips, remintKeys)` models a hard stop: ships created since the last save either survive or vanish, and
the keys of the ships that survive either stay or are all minted again. That one method is what lets the crash harness in
D6 run in a unit test.

**ADR-0024 is amended, not overturned.** Its D2 accepted the assembler *item* as a new category of Valkyrien Skies
dependency for developer testing; production now takes the same dependency, so a release that renames the item or
widens its footprint produces the same named refusal and the same warning, now in a server's log. Its D3 footprint
check and D5 refusals carry over unchanged.

## Decision D5: Spawning is eager, one at a time, budgeted, and resident only as long as it must be

**Eager at boot (Ruling: GAMEPLAY-VALUE).** A vessel that is declared and absent from the ledger is built once the world
has settled, whether or not anyone is near. ADR-0109 D11 makes a vessel visible to the naked eye within 20 km, so it
must exist before a player is anywhere near; and Voidcraft cannot unload a ship (ADR-0005 O4), so building on approach
would only move the work to the worst moment. The price is a permanent footprint per vessel (D10 caps the number).

The build is a pipeline, one vessel at a time, and the phases are in memory. Only three facts are persisted (D6).

```
INTENT written and durable -> site: ticket, resident, clear -> assemble + label (one tick) -> discovered
  -> frame says "at the declared place" -> commit sections (P8, budgeted) -> arrived
  -> STANDING written and durable -> bound to the tracked vessel
```

- **Where in the tick.** Everything but the block commits runs in P3 beside the scenario framework's step (after the
  drain, reading last tick's committed state). The commits run in P8, beside the repair and damage commits, so that
  ADR-0006 D5 holds for a vessel as it does for a hull under fire. Discovery sees them as the next tick's structure events.
- **Budget.** At most `vessel_blocks_per_tick` mutations a tick (default 2,048, ceiling 4,096, the numbers slice 2 chose
  for realization), in plans **cut to that size** (a plan is never larger than the budget, nor than 4,096) from whole
  16-cell sections in keel-up order, a section larger than a plan cut across plans in the same order; a tick commits
  plans only while the next one fits. A reload that lowers the budget applies from the next build. A
  plan that finds its region not resident waits, and a build that makes no progress for 600 ticks is abandoned and named
  (`BUILD_STALLED`). Idle, the spawner costs one map lookup per declared vessel every 200 ticks and nothing per tick.
  **Realization (world blocks, P3) and vessels (a ship's shipyard, P8) are different phases against different sinks, so
  they keep separate budgets with the same default**; sharing one counter would couple unrelated work. Slice 4 measured
  realization (about 2.5 µs a block); it did not separate the spawner's own cost per block (ADR-0109, "Slice 4 as built").
- **Residency.** Slice 2's timed region ticket holds the plate's chunks and the site-check chunks while the build waits
  in the site phase, and only then: it is the one piece of slice 2's machinery a vessel needs. Slice 2's block placer
  writes world blocks and is not used, because a hull is committed into a shipyard through the Ship API. After assembly the
  ship keeps herself resident (fact 8), which D2's 64-cell bound makes sufficient.
- **One at a time, with a pause.** At most one vessel builds at once, and attempts are at least 20 ticks apart, so a
  server declaring eight vessels builds them in order over seconds, never in one tick.
- **Startup grace.** For 200 ticks after boot (the engine rehydrated the ADR-0008 run's ship by tick 18) the spawner
  decides nothing that depends on whether a ship exists. A first build waits it out too (as built): no ship
  of the vessel can exist, but the site check cannot see a ship the engine has not loaded yet, and building beside one
  would be wrong.
- **Failure.** Before assembly a failure builds nothing and waits. After assembly it deletes the ship, which carries
  the label and has been shown to nobody, and tries again later, at most three times a run; then `GAVE_UP` with the
  cause until the next boot or reload. **A ship with crew aboard is never deleted** by an abort: the build keeps waiting
  and the cause is `STUCK`, named, for the operator. **Only a ship this build made is ever deleted**: an adopted one
  (D6) was there before, and an abort leaves it as it is.
- **A new ship waits for room.** `max_spawned_vessels` bounds the declarations at admission, and at build time the
  ledger's standing ships of **every revision** (a replaced declaration's old ship stays resident for ever) are counted
  too: a new ship is not begun while that many stand (`RESIDENT_CAP`), an adopted one, which is not new, is. Removing an
  old ship (D8) makes room.
- **Interiors.** The atmosphere system's arrival hold brackets the build (as `streamedShip` does), so rooms are given
  air only once the ship is whole.

## Decision D6: A ledger says what was decided; a label finds the ship; the key follows

Idempotence needs two different facts, and they come from different places.

**What was decided cannot be derived from the world.** If a vessel is destroyed, absence of a ship must not make the
framework build another (D7). So there is a ledger, `<world>/voidcraft/space-vessels.dat`: a sibling of
`space-objects.dat` with its own checksum and schema 1, holding at most 1,024 records of
`(key, revision, state, specFingerprint, stateTick)`. States are `SPAWNING`, `STANDING` and `REMOVED`, written by
ordinal and append-only. `specFingerprint` hashes the template's fingerprint, `at` and `facing`.

**Why not `space-objects.dat`.** ADR-0109 D8 planned vessel bindings in its schema 3. This needs more than a binding,
and needs it written *before* the world is changed. That file is rewritten whole and grows to megabytes with object
state; this one is about 42 bytes a record (101 bytes for two, measured), at most about 160 KiB at its 1,024-record cap
with the longest keys, and is written three times in a vessel's life. A separate file also needs no
migration from slice 2 or slice 3 and cannot be damaged by either's: `space-objects.dat` stays at whatever schema slices 2
and 3 give it, and this file is schema 1, new, so there is nothing to migrate. A later schema appends fields and ships
with a real migration and its test, as ADR-0109 D8 requires of every schema, and a newer schema than the build reads is
refused, never guessed at. Slice 3's binding stays in its file, as the
tracking record, and is made again from the label at every boot (below), so the two cannot disagree for long.

**The write-ahead rule.** `SPAWNING` is written, and confirmed durable, before the plate is placed. Writes go through
a single writer thread like every other Voidcraft store (ADR-0003 D7, ADR-0008 D3), and the spawner waits for the
completion on the game thread rather than blocking the tick.

**What identifies the ship is a label**, `vessel-<path, at most 36 characters>-r<revision>-<8 hex of the key's hash>`,
within the slug charset and length. `assemble` sets it in the same call as the assembly, so no tick, and no crash that
leaves a world to restore, can see a vessel's ship without it. The label is **not** the ship's identity: every
operation still addresses the ship by `ShipKey` through the Ship API. It is a recovery tag the engine saves with the
ship, and the ledger decides what to do with what the tag finds. This is the same status the scenario framework's slug
already has ("so an operator can find it with the engine's own tools").

**The ledger records no `ShipKey`**, so a key re-minted after a crash cannot make it wrong. At every boot, and after
every reload, the spawner resolves each vessel's key by label and gives it to slice 3's binding, which is idempotent.

Recovery, after the startup grace and once `shipsLabelled` reports no undiscovered ship:

| Ledger | Evidence | Action |
|---|---|---|
| none | no ship carries the label | Build it, if it is declared, admitted and there is room. |
| none | a ship carries the label | `UNRESOLVED(LABEL_WITHOUT_RECORD)`. **Nothing is built.** The ledger was lost or restored from before the build, and a ship that carries the label is the vessel wherever it has been flown. |
| none or any | a labelled ship Voidcraft has not discovered | Waits, and says `LABEL_UNDISCOVERED` once the grace is over. |
| `SPAWNING` | no ship carries the label | Nothing was kept. Build again from the site phase (the intent is already durable). |
| `SPAWNING` | one ship carries it | Adopt it and re-commit the whole template, **only when** nobody is aboard, the declaration still says what the intent recorded (the same fingerprint) and the plate is where the declaration says (the same check a new ship gets). Otherwise `UNRESOLVED(ADOPT_REFUSED)`: the ship is left exactly as it is, nothing is committed to it and it is never deleted. Re-committing identical blocks onto a ship nobody has used is idempotent; onto one people have used, or one that has moved, it would not be. |
| `SPAWNING` | several | `LABEL_AMBIGUOUS`; no action; named. |
| `STANDING` | one ship | Bind it. |
| `STANDING` | none, or several | `UNRESOLVED(NO_SHIP_WITH_LABEL)` or `UNRESOLVED(LABEL_AMBIGUOUS)`. **No action, ever.** Absence is not evidence of destruction: a renamed ship, a lost save and a destroyed one look alike. |
| `REMOVED` | any | None. Nothing is reported, even for a ship that still carries the label. |

**Keys.** A `ShipKey` is as stable as ADR-0008's mapping makes it: stable across a graceful restart, and, in the one
hard-kill run, across a kill (fact 5). The ledger stores none, so a key that did change could not make a vessel wrong;
the label finds the ship and slice 3's binding is made again from it. State keyed by the old key (a damage claim, a
component record) would not follow a changed key, which is true of every ship and is not this record's to fix. **A flush
barrier was designed and is not built**: it would have asked the adapter to write the identity file before `STANDING` and
waited for it, at the price of a new method on the one adapter with no unit tests, to close a window the experiment could
not open. The live proof compares the key before and after a hard kill (assertion 6), and if it ever differs, the barrier
is the fix, described in Rejected options.

**The world is saved before `STANDING` (as built).** A ledger that says `STANDING` must mean the engine has the ship, or a hard
stop between the ledger's write and the engine's autosave would leave a vessel the ledger knows and the world lost, which the
rules above never rebuild. So the spawner calls a `WorldSaver` once the ship is whole and before it writes `STANDING`; the
server's saver is `save-all flush` (every level, flushed). A save that fails is logged and retried 20 ticks later, and the
ledger still says `SPAWNING` meanwhile, so a crash in the gap adopts the labelled ship or builds again, which is the safe side.
The save is not forced over `save-off` (an operator's backup is not written over: the vessel waits, saying why), and the
ledger's STANDING write is retried once a second and said once if it keeps failing. The cost is one world save per vessel
built, on the game thread: the pause an operator's `save-all flush` makes, once for each ship ever built, measured in
Verification. The crash harness (`VesselSpawnerCrashTest`) asserts that a vessel the ledger says
stands has a ship at every crash point, and a mutation that removes the call fails it.

**Honest limit of the pair.** A vessel that is later destroyed, renamed, or lost with a corrupt save still reads
`UNRESOLVED` and is never rebuilt: it is the price of the rule that absence is not evidence.

## Decision D7: What a player can do to a vessel, and what content does about it

A vessel is a ship. Every durable thing a player does to it is already durable, because per-ship state is keyed by
`ShipKey` and the blocks are the engine's (fact 11). The rules below are what content *refrains* from.

| A player... | The framework... |
|---|---|
| boards it, sits at a console, claims it with a damage claim, hangs a tractor on it | does nothing. The record does not change. |
| damages it, mines it, adds blocks, refits it | does nothing. **It never rebuilds, repairs or reverts a standing vessel**, on a restart, a reload or a template change. |
| takes it: flies it, tows it, docks it | does nothing. The binding follows the ship, and slice 3 tracks the ship where it is, not where it was spawned. **`at` is a place of origin, not a home.** |
| destroys it, or an operator deletes it | **never builds another automatically.** It reads `UNRESOLVED` and the log names why. To replace it an operator raises the declaration's `revision`: a new key, a new ledger entry, a new ship, and the old record stays as history. |
| renames it | the label no longer finds it: `UNRESOLVED(NO_SHIP_WITH_LABEL)`. The ship is untouched and is still the player's. |

**When content changes** (the generation rule). Durable state never attaches to a different object:
- editing a declaration's template, place or facing while a ship stands is `DRIFTED`: the fingerprint no longer matches
  the ledger's. It is reported once per boot and changes nothing. Raise the revision to replace the ship.
- removing the declaration is `UNDECLARED`: the ship stays, is no longer tracked as content, and keeps its record. Putting
  the declaration back, with the same revision, finds the ship again.
- a template file changed by an upgrade is `DRIFTED` for every vessel built from the old one, and used as-is for new ones.

**Ruling: GAMEPLAY-VALUE, a vessel is unowned.** It is claimed by nobody, so the unclaimed-ship policy
(`-Dvoidcraft.damage.unclaimed`, default `open`) decides who may shoot it. An operator who wants it protected claims its
current key in `damage-claims.txt`; `space vessels status` prints the key. Content declares no owner, because the claims
file is the operator's and is keyed by a `ShipKey` nobody can know before the spawn.

**Ruling: GAMEPLAY-VALUE, a vessel is cold and dark.** It is exactly what Voidcraft's discovery, atmosphere and power
derive from the blocks. The spawner starts no reactor, seats no one and presses nothing, unlike the scenario
framework's setup engineers. Powering a vessel is the player's work, which is what makes a derelict one.

## Decision D8: Despawn is the operator's, explicit and refused while anyone is aboard

Content never despawns anything: not on a removed declaration, not on a destroyed hull, not on an idle one. There is no
garbage collection, because ADR-0109 D7's "modified" bit was for a later issue to build a GC on, and this one does not.

`/voidcraftdev space vessels despawn <key> [<revision>]` deletes the ship through `ShipConstructionPort.delete`, writes
`REMOVED` (after the delete succeeds), and unbinds it. The revision defaults to the declared one; naming another removes
the ship of a replaced declaration, which would otherwise stay for ever and count against the cap (D5). It **refuses with
`VESSEL_OCCUPIED` while any player is aboard** and with `VESSEL_NOT_RESOLVED` when the label finds more than one ship, so
a wrong or re-minted key cannot delete another ship: it deletes only a ship that carries the vessel's label. When the
label finds **no** ship (it was destroyed, or removed with the engine's own tools) there is nothing to delete, and the
record is closed (`REMOVED`) so that it stops counting. It does not need `force`: an operator who wants a crewed ship
gone has `/vs delete`. A declaration is not changed, so the next boot reads `REMOVED` and builds nothing; to bring the
vessel back, raise its revision.

## Decision D9: A refused entry is refused whole, named, and never takes the server down

Slice 1's three layers, extended; each refusal names a reason and lands with the code that emits it.

| Layer | What | Reasons |
|---|---|---|
| Template file | refused whole, the declarations that name it dropped and named | not valid JSON, over 1 MiB, an unknown key, a duplicate key, a fraction, `schema` not 1, `id` not the key, a palette entry unused or undeclared, air in the palette, a bad facing, a cell outside the bounds, an operation over the cap, no block left, too many blocks. The experiment's decoder produced thirteen of these, each with a one-line reason. |
| Declaration (parser) | dropped and named, the rest applies | a key with no colon, a revision outside 1 to 9,999, a facing that is not horizontal, a template that cannot be read, a repeated id (the first is kept) |
| Catalog admission | refused and named, the rest applies | `NOT_IN_SLAB`, `OUTSIDE_ENVELOPE`, `DUPLICATE_KEY`, `KEY_NOT_REPLICABLE`, `REGISTRY_FULL` (over `max_spawned_vessels`, or slice 3's `max_vessels` for all declared), and three that this issue adds: `VESSEL_TOO_LARGE` (more than `max_vessel_blocks`), `UNKNOWN_BLOCK` (a block the game does not have, which would otherwise build as air, fact 10) and `SITE_OVERLAPS_CONTENT` |
| Runtime | in memory, named, retried | `STARTUP_GRACE`, `SITE_OCCUPIED`, `CHUNKS_NOT_RESIDENT`, `BUDGET_BACKLOG`, `ENGINE_REFUSED`, `BUILD_STALLED`, `LEDGER_UNAVAILABLE`, `OTHER_VESSEL_BUILDING`, `LABEL_AMBIGUOUS`, `NO_SHIP_WITH_LABEL`, `STUCK`, `GAVE_UP`, `BIND_REFUSED` (the ship stands and slice 3's binding refused it; tried again every 200 ticks), `SITE_OVERLAPS_PLANNED` (D3), `ADOPT_REFUSED`, `LABEL_WITHOUT_RECORD`, `LABEL_UNDISCOVERED` (D6), `RESIDENT_CAP` (D5) and `WORLD_NOT_SAVED` (D6: the ship is whole and the save failed or is turned off) |

**An unreadable ledger disables spawning for the run and nothing else.** Without it a spawn could not be idempotent, so
none is attempted; the file is never overwritten (as ADR-0109 D8 does for the pin); the status says why; space and the
vessels already standing carry on. A write failure at `SPAWNING` stops that vessel at the site phase and retries.

Fault codes are appended to `SpaceFaultCode` (written by ordinal) in the task that emits each, and the by-name pin
`SectorLayoutTest` keeps is updated with it. No code is added for a reason nothing produces: a template that cannot be
read is a parser drop, so there is no `UNKNOWN_TEMPLATE`. (A catalog that is handed a declaration whose template it was not
given, which the files layer never does, still refuses it as `UNKNOWN_TYPE`, so that a catalog built by other means cannot hold a
vessel it cannot build.)

## Decision D10: Caps (slice 4 measured the vessel count and lowered it)

Operational caps in `limits`, with defaults and hard ceilings, in the slice-1 style (a value past its ceiling falls back
to its default with a warning). **They were provisional until slice 4 measured them against the Issue #38 budgets**, as the
issue requires; it measured the count of standing vessels, which it lowered (the table), and **did not measure**
`max_vessel_blocks` or `vessel_blocks_per_tick`, which stay as set here.

| `limits` key | Default | Ceiling | Why |
|---|---|---|---|
| `max_spawned_vessels` | **4** | **8** | Bounds the declarations with a `spawn` and, at build time, the ships the ledger holds as standing of every revision (D5). (`max_vessels`, slice 3's 32 with ceiling 256, still bounds every declared vessel, tracked or built.) **Slice 4 measured it and lowered it from 8 and 32** ([ADR-0109](0109-space-content-framework.md), "Slice 4 as built"): this record guessed that each standing vessel keeps about nine world chunks and as many shipyard chunks, so that 32 hulls were about 580 chunks. **Each standing ship holds 2,775 chunks loaded and costs about 3 ms of every tick on the reference server, whatever its size** (8 hulls of 23,040 blocks cost what 8 skiffs of 299 do), so 32 of them held 91,000 chunks and a tick of 89 ms at p50 (11 TPS), and 12 already broke ADR-0003's whole-server targets. 8 holds p50 31 ms and p95 36 ms; 4 holds 18 and 21 ms. |
| `max_vessel_blocks` | 25,000 | 25,000 | ADR-0003 D2's `ship-patrol`. A larger hull is a capital build (ADR-0069, ADR-0089) and its own issue. |
| `vessel_blocks_per_tick` | 2,048 | 4,096 | Slice 2's realization default and ceiling. A 25,000-block hull is built in about 13 to 15 ticks at the default (plans are cut at section boundaries). |

Fixed, not configurable: one vessel building at a time; attempts at least 20 ticks apart; a 200-tick startup grace; three
attempts per vessel per run; a 600-tick stall watchdog; template half-extent 64, `y` from -32 to 127, 4,096 operations;
1,024 ledger records. **Ruling: GAMEPLAY-VALUE** for the first three and the template bounds, because they decide how
many ships a server can hold and how big they can be.

## Decision D11: Diagnostics

`/voidcraftdev space vessels status` prints, per declared vessel and per ledger record, its key, revision, state and
cause, the resolved `ship#`, the world position (the live one, not `at`), the block count, and the counters (built,
building, deferred and why, whether the ledger is usable and why not). `space objects inspect <key>` answers for a vessel
key with the same record. `space vessels despawn <key>` is D8. Every state change logs one line at `INFO`
(`vessel <key> r<n> SPAWNING|STANDING|REMOVED`, with the ship), and a deferral logs at `WARN` once per change of cause.
All sit behind `-Dvoidcraft.devCommands=true` and permission level 4, as ADR-0109 D3 put reload.

## Decision D12: The issue's invariants, and where each is enforced

| Invariant | Mechanism |
|---|---|
| Ship API only; no VS types outside the adapter; no second source of truth for a ship's identity | Every operation after assembly addresses a `ShipKey` through `ShipDirectory`, `ShipStatePort` and `ShipBlockPort`. VS appears only in `VsShipConstruction`, behind the architecture gates. The label is a recovery tag, never an address, and the ledger records no key. |
| Server authority: a client can never request, place or move a vessel | There is no client channel (`SpaceChannelsAreClientboundOnlyTest` still passes, and an added serverbound channel would fail it). Spawn is decided from the ledger and the catalog; the commands are permission level 4. |
| Durable state never attaches to a different object | The ledger key is `(id, revision)`; edits are `DRIFTED`; a re-minted key cannot matter because no key is stored; despawn deletes only a ship that carries the label. |
| No per-tick whole-world work; spawning is budgeted like realization | D5: O(declared vessels) every 200 ticks, one build at a time, a per-tick mutation cap, a site check once per attempt. |

## As built (Phase B)

Where the build differs from the text above. Every difference is listed here, none changes a ruling the record asks the owner for,
and the unit tests and the live proof pin each.

1. **The port count is two, not one** (D4, D6). `ShipConstructionPort` is as written. `WorldSaver` (`dev.voidcraft.domain.vessel`, one
   method, `save()`) is new: the spawner calls it between "the ship is whole" and "write `STANDING`" (D6, the save barrier). It is
   not part of the construction port because saving the world is not specific to ships.
2. **A first build waits out the startup grace** (D5): the reconciler's table has `STARTUP_GRACE` for a vessel with no ledger record,
   because the site check cannot see a ship the engine has not loaded yet.
3. **Procedural objects at the site are a runtime deferral** (D3), `SITE_OVERLAPS_PLANNED`, and not a catalog refusal: the catalog
   does not know the world's seed. `ContentCatalog.site(key)` gives the volume and `ObjectPlanner.blockBuiltReaching` the answer.
4. **The limit is `max_spawned_vessels`** (D10), 4 with ceiling 8 (8 and 32 when this record was accepted; slice 4 of Issue #38 measured the cost of a standing ship and lowered them), beside slice 3's `max_vessels` (32, ceiling 256), which still
   counts every declared vessel; a spawn vessel counts against both.
5. **The band is the world's** (D3): `NOT_IN_SLAB` reads `ContentCatalog.band()`, so Issue #415's taller dimension widens what a
   generation 2 world admits (a vessel at y 400 is admitted there and refused in generation 1; `VesselCatalogTest.theBandIsTheWorlds`).
6. **`space objects inspect <key>` answers for a vessel key as slice 3 built it** (the binding and the pose), not with the ledger
   state; the ledger state is in `space vessels status` (D11). One summary line carries the counters as written.
7. **Slice 2 needed no guard added** (the honest gaps): its `KeepOut` already keeps 64 m round every hull's anchor free of blocks.
8. **The scenario framework is untouched**: `ShipConstructionPort` is a second caller of `VsTestShipFixture`'s route, not a replacement.
   `inspectSite` takes the hull volume and no plate footprint (the plate is the engine's to place, and the parameter was
   never read).
9. **Adoption is guarded** (D6): a ship carrying the label of an interrupted build is adopted only with nobody aboard, the
   declaration unchanged since the intent, and the plate where it says; otherwise `ADOPT_REFUSED`, and an adopted ship is
   never deleted. The first version re-committed the template onto whatever carried the label.
10. **The block budget is enforced** (D5): plans are cut to the budget. The first version packed plans of 4,096 whatever the
    setting, so a lower `vessel_blocks_per_tick` did nothing.
11. **Three more guards the first version lacked** (D6, D5): a missing ledger no longer builds a second ship
    (`LABEL_WITHOUT_RECORD`), the STANDING write backs off and says so, and the standing-ships cap counts every revision
    (`RESIDENT_CAP`), with `despawn <key> <revision>` and a closed record to make room.
12. **The world save no longer overrides `save-off`**; it still waits for the region writes on the game thread (Honest gaps). A
    world that cannot be saved (`save-off`, or a failing save) leaves the ship whole and the ledger at `SPAWNING`, names
    `WORLD_NOT_SAVED` in `space vessels status` and tries again every second.
13. **A vessel's start-up failure leaves space running**, and a refused binding is retried.

## Rejected options

- **Spawn lazily, when a player is near.** Breaks 20 km visibility (D5) and cannot be undone, since no ship unloads.
- **Rebuild a vessel from its template on restart, to repair it.** Destroys a player's work and any modification.
- **Respawn a destroyed vessel automatically.** Undoes what a player did, and is an exploit (destroy it, restart, loot it).
- **Store the content-to-ship link only as a `ShipKey`.** Fact 5: after a hard stop it can name another ship.
- **Store the engine's ship id in the ledger.** A second identity record outside the identity store, which the issue forbids.
- **Tag the ship with a `ShipMarkerAttachment`.** ADR-0005 O2 shows it survives a restart, and it is invisible to players. It
  needs a Jackson registration and a serializer, and shares storage with upstream. Kept as the documented fallback if the live
  proof finds that a slug does not survive.
- **Write the intent into `space-objects.dat`.** See D6: a synchronous rewrite of a large file, or a durability window.
- **Flush the identity file before writing `STANDING`.** `ShipIdentityDurability.flush(Runnable)`, a new method on
  `VsShipAdapter` that submits the snapshot it already builds to the writer it already has and queues the completion for
  the next reconcile. Sound, small, and not built, because fact 5's measurement shows keys surviving a kill and nothing
  here depends on a key surviving. It becomes the fix if the live proof sees a key change.
- **Vanilla structure NBT as the template.** Binary, needs Minecraft's `StructureTemplate` outside a platform module, and has no
  strict validation or size cap. Nothing in the repository's own hulls is NBT.
- **A procedural hull as the content source, or a registry of Java hulls named by id.** D1.
- **Put `createShip` in the Ship API.** ADR-0006 D1 and the lifecycle port's Javadoc; a separate port keeps the approved surface intact.
- **One shared per-tick budget with slice 2's realization.** Different phase, different sink (D5).
- **Block entities, inventories or initial power in a template.** The blueprint has none; discovery derives the components, and
  a derelict is cold. A later schema may add them.

## Honest gaps

- **Whether a slug Voidcraft set survives a restart is measured on one build** (see Verification). The recovery rests on it.
  A ship renamed by anyone is not found by label and reads `UNRESOLVED`.
- **A ship the engine loses after `STANDING` is never rebuilt.** The world is saved before `STANDING` is written (D6, as
  built), so a hard stop can no longer cause it; a corrupt or restored-from-backup save can, and reads `UNRESOLVED`. The
  alternative is rebuilding on absence, which D7 forbids.
- **A `ShipKey` can in principle change across a hard stop** (fact 5). A vessel is found again by its label and its binding is
  made again, but per-ship state keyed by the old key would not follow. That holds for every ship, and nothing measured shows
  it happening.
- **Capital-class vessels are not supported** (25,000 blocks). **Interiors are cold**; a vessel has no crew, no power, no cargo.
- **`at` and `facing` are the only placement.** A quarter turn about the vertical, at rest; no pitch, roll or initial velocity.
- **A later density raise could put world blocks into a spawned vessel's volume.** The check against procedural objects
  runs when the catalog is taken, and only for a vessel with no ship yet (D3). Slice 2's placer keeps a cube of 64 m round every
  hull's anchor free of its own blocks (`KeepOut`, `HULL_KEEP_OUT_METRES`), which covers the template's 64-cell half-extent
  from the plate's centre, so a rock that is planned there later is not built into the ship. (This replaces the plan to add a
  `shipsIntersecting` guard to the realizer: the guard already existed.)
- **Block commits from P8 for a ship still being assembled are proved on one build.** The scenario framework commits from P3
  and had never needed P8's discipline; the live proof (Verification) is the first evidence, with one real server.
- **The world save before `STANDING` pauses the game thread**, for as long as a `save-all flush` of this world takes, once
  for each ship built. On a world with a lot of loaded region data that is seconds. The alternative that does not pause
  (waiting for the engine's own autosave, and for a hook that says it finished) delays `STANDING`, and so the vessel's
  binding, by up to five minutes and needs a mixin; it was not built. The pause is measured in Verification.
- **A ledger lost with its ships standing** reads `LABEL_WITHOUT_RECORD` and nothing is built, but `despawn` needs a record to
  work from: the ship is removed with `/vs delete` and the vessel's revision is raised.
- **Despawn needs the developer flag**, like every space operation today. A production verb is a follow-up if the owner wants one.
- **The standing cost of a vessel was unmeasured when this record was accepted**; slice 4 measured it (2,775 chunks and about 3
  ms of every tick a ship) and lowered the cap (D10). Build time per block is still unmeasured.
- **The experiment did not show that a hand-written hull works aboard.** The worked example parses, round-trips and builds
  299 blocks in the decoder; that its helm console binds and its engine is fed is Phase B's live run.

## Rulings for the owner

Each is a defensible default, listed for review, with what it costs to change.

| Ruling | Value | Why | Cost if wrong |
|---|---|---|---|
| Vessels spawn eagerly at boot | on | 20 km visibility needs the ship to exist; no ship unloads | A lazy mode would need a ship-removal path the engine lacks |
| A destroyed or lost vessel is never respawned automatically | never | respawning undoes player action and is exploitable | An operator raises `revision`; a future `respawn` policy is one field |
| A vessel is unowned, and open to fire unless claimed | unclaimed | the claims file is keyed by a key nobody knows before the spawn | A `protected: true` flag would claim it for the server through scoped claims |
| A vessel is cold and dark | no power, no crew | a derelict, and no AI crew is in scope | An optional `state` in a later schema |
| `at` is a place of origin | content never moves a built vessel | takes and tows must stick | None: moving a ship has no engine API |
| A boarded, damaged, refitted or taken vessel is left alone | content never rebuilds, repairs or reverts it, on a restart, a reload or an upgrade | what players did must stay; the engine and the per-ship stores already keep it | A repair-on-restart option would be new, and would destroy work |
| An edited declaration is `DRIFTED` and changes nothing; a removed one is `UNDECLARED` and the ship stays | reported, never acted on | durable state must not attach to a different object | A `reconcile: replace` policy per entry, if wanted |
| A renamed vessel reads `UNRESOLVED` | the ship is the player's | the label is a recovery tag, not an address | An attachment-based tag (Rejected options) |
| The default pack declares no vessel | none, and ships `survey_skiff` as a template | a ship should not appear in every world unasked | One JSON element in the default pack |
| `max_spawned_vessels` 4 (ceiling 8), `max_vessel_blocks` 25,000, `vessel_blocks_per_tick` 2,048 | the first **measured in slice 4 and lowered**; the other two **not measured**, as set | D10 | Config, no code |
| Template half-extent 64, `y` -32 to 127, plate stays | fixed | D2 | A schema 2 |
| Despawn refuses while anyone is aboard, with no `force` | refuse | `/vs delete` exists for the rest | One flag |

## Verification

**Phase A, run now**, committed under `verification/issue-414-vessel-spawning/`:

- `run-experiment.sh` compiles `VesselTemplateExperiment.java.txt` into a scratch directory against the repository's compiled
  classes and runs it. `experiment-output.txt` is the last run. It established, with the repository's own hulls: determinism
  (six hulls built twice, equal hashes), an exact round trip through the template format (six hulls, all identical), the
  sizes quoted in D2, the quarter turn and the bow turn agreeing with `Blueprint.turned` and `HangarCraft.turnedBowToward`
  in all four directions on two hulls, thirteen named refusals, and that the worked example `survey_skiff.json` parses
  to 299 blocks and re-encodes to itself.
- `slug-persistence-experiment.sh` and `space-assembly-experiment.sh` are live runs on a real dedicated server with no
  client. The first makes three plate ships with `ship spawnfixture`, names two with the engine's `/vs rename`, saves, stops
  gracefully once and `kill -KILL`s the whole process group once, and after each boot asks which `ShipKey`s exist and
  whether a rename by the old slug still finds a ship. The second assembles a plate in the void of `voidcraft:space` and
  reads its frame twice, twenty seconds apart. Their output is `slug-experiment-output.txt` and `space-assembly-output.txt`;
  the first is the fourth and last version of the script, after three that measured nothing or the wrong thing (below).

**Phase B**, all in `./gradlew build` unless stated, which is green with 8,110 tests and no failures (7,963 on `main`):
`VesselTemplateTest`, `VesselLabelTest`, `VesselLedgerTypesTest`, `ContentRecordsTest` (the new limits and records),
`VesselCatalogTest` (every refusal in D9, and the band: a vessel at y 400 is refused in generation 1 and admitted in generation 2,
each edge exact), `ObjectPlannerTest.Sites` (the planned rock that reaches a hull), `VesselTemplateFilesTest` and
`SpaceContentFilesTest` (the file and declaration refusals, path traversal, the smallest long as a coordinate, the jar resource),
`VesselLedgerCodecTest` (a golden hex), `FileVesselLedgerStoreTest` (an oversize file, a corrupt one), `AsyncVesselLedgerTest`,
`ShipConstructionPortContractTest` (run against the fake), `VesselBuildPlanTest` (plans cut to the budget), `VesselReconcilerTest` (D6's
whole table), `VesselSpawnerTest` (the order of effects; sites; restarts; lost ships; generations; aborts; despawn; adoption with
crew aboard, an edited declaration or a ship elsewhere; a lost ledger; a failing STANDING write; a refused binding; the standing
cap; an old revision) and `VesselSpawnerCrashTest` (a kill before every effect of a whole build, with the engine keeping or losing
the unsaved ships and the keys kept or re-minted: exactly one ship and a ledger that progresses at every point, and a second
restart that changes nothing), and `SpaceDevCommandsTest` (`status`, `despawn <key> [revision]`).
`scripts/vessel-spawn-smoke.sh` is the live proof with one real client: **42 of 42 assertions**, recorded under
`verification/issue-414-vessel-spawning/phase-b/` (its README describes each screenshot): the vessel appears once at its declared
place holding the template's 299 blocks and the plate's 49; a graceful restart builds nothing and leaves the ledger byte for
byte; a hit takes 11 blocks out and a restart leaves them out; a `kill -KILL` the moment a second vessel's intent is written ends
with two ships, one each, and the first untouched; the keys survive that second hard stop; five malformed declarations (an
unknown template, a block the game does not have, a template file with a duplicate key, a hull outside the band, a hull on the
first vessel) are each refused by name beside two good ones; and a real client sees the hull in front of the Sun and, after a
despawn that is refused with a player aboard, no hull and a restart that builds nothing.

### Measured

| Question | Result |
|---|---|
| Does a slug that was set survive a graceful restart? (fact 6) | **Yes.** Ship A was renamed `vessel-probe-a` in boot 1; in boot 2 `vs rename @v[slug=vessel-probe-a] vessel-probe-a2` found it (no `Ship not found`). |
| ... and a `kill -KILL` after `save-all flush`? | **Yes.** In boot 3, after the kill, renames by `vessel-probe-a2` (A) and `vessel-probe-c` (C, named in boot 2 and never stopped gracefully) both found their ships; a rename by `vessel-probe-a`, the name A no longer had, printed `Ship not found`, so a miss is visible. |
| Is a `ShipKey` stable across a graceful restart? | **Yes.** `ship#1` before and after. |
| ... across a hard kill, for ships made since the last write? (fact 5) | **Yes in this run:** `ship#2` and `ship#3`, made in boot 2 and never written, were `ship#2` and `ship#3` in boot 3. This does not show the hazard cannot happen: re-minting in ascending engine-id order (4, 9, 10) reproduces the numbers. |
| Can a plate be assembled in the void, and does the ship stay? (fact 7) | **Yes**, see fact 7. |
| What does the world save before `STANDING` cost the game thread? (D6) | **306 ms and 401 ms** for the two ships built in the live run, on a fresh world with one dimension of void and a flat overworld, on a development laptop; the log line is `vessel <key> r<n> the world was saved in <ms> ms`. It grows with the world's loaded region data. |
| Does a ship keep the label across a hard kill in this build, and does the ledger agree with the world? (D6) | **Yes**: `scripts/vessel-spawn-smoke.sh` phases 6 to 8: killed the moment a second vessel's intent was written, the restart built it once (the kill came before the ship existed, so the recovery was a new build and not an adoption; adoption is proved by the unit tests, not by this run), the first vessel kept its ship number and the hit's block count, and a second hard stop (`kill -KILL` after the second vessel stood, with no save, exit status 1) changed nothing: both kept their ship numbers. |
| Do block commits from P8 work for a ship still being assembled? (D5) | **Yes**: the live run commits the template's 299 blocks through `ShipBlockPort.commit` from P8 and discovery sees them as structure events (348 blocks counted afterwards). One engine build, one machine. |

Three things the experiments did not do. They did not set a slug through `ServerShip.setSlug` itself, only through the
engine's command that writes the same field. They did not open the window ADR-0008 describes: the first version of the
live script also deleted a ship before the kill, and a ship leaving `ACTIVE` is what writes the identity file, so it
measured nothing about a stale one; the version committed does not delete. And the very first attempt, with
`ship spawn drone`, measured nothing at all: that command deletes its ships when the server stops (`ShipSpawnService`
releases everything a spawn held), so nothing was left to find. Each is recorded so the next reader does not repeat it.
