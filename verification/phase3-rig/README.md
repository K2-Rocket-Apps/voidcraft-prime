# Phase 3 crash evidence

Read [Checking a crash from both clients](../../docs/ship-crash-replay.md) for the acceptance limits.
Run the checker tests with `./gradlew testEngineJudge` or directly with Python.

```sh
python3 -B -m unittest discover -s scripts -p test_engine_judge.py -v
```

The tests build short, synthetic traces in temporary directories. This directory contains no Minecraft result yet.

## Check the two jars before starting Minecraft

Build each jar from the same clean commit. Supply the regular jar first and the own jar second.

```sh
./gradlew remapJar -Pvoidcraft.engine=old
./gradlew remapJar -Pvoidcraft.engine=own
python3 -B scripts/engine_rig.py packages build/libs/voidcraft-prime-0.1.0.jar build/libs/voidcraft-prime-own-0.1.0.jar
```

The script reads the full commit id from HEAD by default. Use `--commit` with a full revision for an archived
pair. Build numbers vary. Every compiled class must have identical bytes. The player and server world guards
must be registered on the right sides. The only dependency change is the engine, with the five old mixin
configurations absent from the own jar. This command opens no world. `./gradlew testEngineRig` runs its fixtures.

## Capture contract

Use one directory per run. Keep one UTF-8 JSON object per line in each trace. Keys must be unique and all numbers
finite. The plan is a separate JSON file written before playback, so a truncated capture fails even if all the
traces end together.

* `run.json` has a unique `run`, the full 40-digit git `commit`, `clients` (two distinct names), inclusive
  `firstStep` and `lastStep`, and `scenes` mapping each replay name to its starting list of persistent ship ids.
  Use lowercase hexadecimal for ids (32 digits), commits and hashes. Use letters, digits, underscores or hyphens
  for run, scene and client names (1 to 64 characters).
* `solver.jsonl` has one row per finished step in order. Each row repeats `run`, `commit`, source game `tick`,
  absolute `step` and `scenes`. Multiple steps can share one tick. All recordings in a view share the same step.
* Each `<client>/drawn.jsonl` row names the same source tick and step as the data being drawn. Include `run`,
  `commit`, `scenes`, `client` and the consecutive render `frame` number. Record one row for each frame, including
  repeats. Capture rendered poses and visible section data at frame submission. Reading the received network
  packet alone would miss a late swap.

Each scene has its own `step` and `ships` map. Key that map by ship id. Each ship has a `step`, a `pose`
`[x,y,z,qx,qy,qz,qw]` in world metres with a unit quaternion, and three SHA-256 digests named `cells`, `looks`
and `blockEntities`. Use the same coordinate order and canonical bytes on both sides. Report the depth of each
scheduled probe in blocks under `depth`, keyed by the decimal probe number. Schedule each number from 0 to 255
exactly once across all ships and steps of a scene. Use an empty object between measurements and on repeat frames.
A client must sample each probe for the same ship and step as the server.

## Impact evidence

Each solver scene also has a `groups` map by leader ship id. Include even the groups with no visible patches.

* `members` lists the ships, including the leader, in this group alone.
* `ledger` has `crushed`, `torn` and `rubbed` joules taken independently from the solver's three spending lines.
  Preserve these values at the original solve. Format 4 keeps the three totals with the contact group.
  Earlier recordings lack them. Re-adding those to manufacture a reference would conceal a loss.
* Each of the `patches` carries `shipA`, optional `shipB`, `sectionA`, `cellA`, `step`, the same three work fields
  and `cellsLost`. The judge compares all additional serialized patch fields too. Use consistent JSON types in
  both traces. `leftOut` has the same three work fields, `cellsLost` and the omitted `count`.

A drawn scene has `effects` instead of groups. List the actual patch events fired, with the same values as the
solver. Order is free. Repetition, omission or a change to a field fails. An empty list records a quiet frame.
See [the short fixtures](../../scripts/test_engine_judge.py) for an executable example with two replays.
