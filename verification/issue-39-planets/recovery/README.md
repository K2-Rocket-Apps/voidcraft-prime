# Issue #39 recovery qualification in progress

## Early startup guard

Run, with Java 17 on PATH and no concurrent Gradle work:

```text
python scripts/planet-boot-guard-probe.py --prepare
python scripts/planet-boot-guard-probe.py
```

The probe creates its own save and port under `build/planet-boot-guard`. Its temporary mod
initializer exercises the two actual Minecraft save-access factories against corrupt journals;
it does not substitute the production guard. Generated metadata and witness classes are restored
in `finally`. The production pre-launch entry point and required mixin remain installed.

Four server boots run with `voidcraft.devCommands=false`. A resolved selected journal boots and
stops cleanly despite corrupt journals in a different world and the process working directory.
The two direct factory attempts refuse without creating a lock. Corrupt, newer-schema and
quarantined selected journals then refuse startup. The probe hashes every file in the selected
save before and after each refused boot, including its existing lock and native engine data.

Run `1792549216350172000` passed all nine assertions on Windows with Java 17.0.20.1+1.
Logs, whole-save hash lists, judge output and the exact witness/runner copies are in
[`evidence/boot-guard`](evidence/boot-guard/metadata.json). This is startup-exclusion evidence only.
Cold ownership qualification, scoped checkpoints, passenger guards, automatic recovery and the
Linux kill/restart matrix remain pending; Task 6 is not complete.

Focused unit/architecture verification:

```text
./gradlew :test --tests '*PlanetWorldAccessTest' --tests '*PlanetRecoveryGuardTest' checkFormat checkArchitectureSources checkArchitectureBytecode --no-watch-fs --console=plain
```

Eleven tests passed. They include all active journal stages with either `storagePending` value,
unreadable paths, unsupported/corrupt journals, selected-world isolation, one-time guard
installation and refusal propagation. The architecture checks passed; no module permission changed.

## Native saved-format reader

`evidence/native-saved-format/vs_ship_data.dat` is the exact 2,091-byte native file from the Task 5
successful adapter run, `1792432664`. Its digest and provenance are in the adjacent metadata.
`VsSavedTransferTest` reads it through the production cold reader, checks identity 6 in space
with a 512-cell extent and identities 4 and 5 in the Overworld, and verifies unchanged bytes.
The other cases cover supported absence, missing/unreadable data, wrong adapter versions,
duplicate identities and fields, fractional IDs, invalid bounds/rotation/scale, truncated/trailing
JSON, nesting limits and excessive expanded payloads.

```text
./gradlew :test --tests '*VsSavedTransferTest' :voidcraft-domain:test --tests '*ShipApiSurfaceTest' checkFormat checkArchitectureSources checkArchitectureBytecode --no-watch-fs --console=plain
```

Six reader tests and twelve Ship API surface tests passed, together with both architecture checks.
This qualifies read-only saved-format inspection; the reader is not yet composed into automatic
startup recovery and does not establish saved terrain or inventory ownership.
