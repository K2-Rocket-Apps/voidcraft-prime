# Issue #414, Phase A: the evidence behind ADR-0111

Nothing here is part of the mod, and nothing here is built by Gradle. These are the small throwaway experiments that
Phase A of Issue #414 ran before writing [ADR-0111](../../docs/decisions/0111-production-vessel-spawning-from-content.md)
and its plan, so that the design's claims about the engine and about the repository's hulls were measured and not
assumed. Phase B's own live proof, `scripts/vessel-spawn-smoke.sh`, is recorded beside these under [`phase-b/`](phase-b/README.md).

| File | What it is |
|---|---|
| `VesselTemplateExperiment.java.txt`, `run-experiment.sh`, `experiment-output.txt` | A template format (schema 1: a palette and ordered `set`, `fill` and `remove` operations) written and read back, against the repository's own hulls. `run-experiment.sh` compiles the experiment into a scratch directory against the classes `./gradlew classes` built and runs it (JDK 17). The output file is its last run. |
| `survey_skiff.json` | The hand-written worked example, 299 blocks. Phase B ships it, byte for byte, as `voidcraft:survey_skiff`. |
| `slug-persistence-experiment.sh`, `slug-experiment-output.txt` | A live run on a dedicated server with no client: does a slug somebody set survive a graceful restart and a `kill -KILL`, and do `ShipKey`s? |
| `space-assembly-experiment.sh`, `space-assembly-output.txt` | A live run: can a plate be assembled in the middle of the void of `voidcraft:space`, and does the ship stay where it was made? |

## What they establish

- **A hull is a deterministic function.** Six of the repository's hulls (escape pod, shuttle, target drone, warship, tender,
  Endeavour) were built twice; each gave the same canonical hash both times.
- **A hull can be stored as data and read back exactly.** All six round-tripped through the schema-1 format to the same
  cell-and-facing map. Sizes: the escape pod 46 blocks in 1,015 bytes, the target drone 917 blocks in 7,885, the tender 1,722
  in 5,855, the Endeavour 2,356 blocks in 469 operations and 26,591 bytes (3,411 gzipped).
- **The bow turn is right.** The quarter turn, computed from a rotation matrix, equals `Blueprint.turned` for all four
  facings and `HangarCraft.turnedBowToward` for all four bows, on two hulls.
- **The format's refusals are named.** Thirteen malformed inputs each produce one line saying why.
- **The worked example is a valid template.** It parses to 299 blocks (284 `hull_plating`, 5 `light_strip`, 3
  `viewport_panel`, 2 `power_conduit`, 2 `pressure_door`, one each of `helm_console`, `main_engine`, `power_generator`),
  bounds x -3..3, y 0..5, z -7..6, and re-encodes to itself.
- **A slug that was set survives a graceful restart and a hard kill after a save.** A rename by the old name then fails
  with `Ship not found`, so the check can fail.
- **`ShipKey`s were stable across the graceful restart, and across the kill for two ships never written.** This does not show
  the hazard of ADR-0008's late write is impossible: the engine rediscovers ships in ascending id order, which re-mints
  the same numbers.
- **A plate assembles in the void and stays.** `ship spawnfixture` in `voidcraft:space` at `(150000, 128, 400)` gave an
  active ship whose plate centre was at `(150000.5, 128.5, 400.5)` to within 3e-8 m, identity rotation, and the same
  position twenty seconds later.

## What they do not establish

- That a hand-written hull works aboard: that its helm console binds and its engine is fed. Phase B's live run.
- That a slug set through `ServerShip.setSlug` itself, rather than the engine's own `/vs rename`, persists. Phase B's live run
  sets and re-reads one that way.
- That a ship's key survives every crash. See ADR-0111 fact 5.
- Anything about a client: no client was connected to any of these runs.

## Three versions of the live script that measured the wrong thing

Kept in the record because the next reader will be tempted by the same shortcuts.

1. `ship spawn drone` was the first spawner tried, because it names its ship. It cannot answer the question: `ShipSpawnService`
   releases everything a spawn held when the server stops, including deleting the ship, so a restart finds none.
2. An engine-id parse picked up the `7` of `7x7` as well, so the rename it built was malformed and silently did nothing.
3. A version that deleted a ship before the kill. A ship leaving `ACTIVE` is what writes the identity file (ADR-0008 D3), so it
   could not have measured a stale one.
