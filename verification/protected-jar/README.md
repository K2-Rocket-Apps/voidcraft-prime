# Protected-jar evidence (Issue #702, ADR-0162)

How the rename-only obfuscated jar is proven to work, run the way a jar is run — not through Gradle's development
`runServer`/`runClient`. See [`docs/obfuscation.md`](../../docs/obfuscation.md) ("Running the protected jar") for
the phases and the last run, and [ADR-0162](../../docs/decisions/0162-rename-only-obfuscation-of-the-distributed-jar.md)
for the decision.

## What is here

| File | What it is |
|---|---|
| `CrewFixtureCheck.java` | Decodes the frozen crew fixtures with both jars (the protected one reached only through the mapping) and compares. Run with the Java source launcher: `java verification/protected-jar/CrewFixtureCheck.java check <plain.jar> <protected.jar> <mapping.txt> <out-dir> <fixture.hex>...` |
| `fixtures/crew-v3-assists.hex` | A schema-3 crew file written by the **unprotected** writer from the frozen V2 fixture (`CrewFixtureCheck write-v3`). The V1 and V2 fixtures are the ones `modules/voidcraft-persistence/src/test/resources` already freezes |

The drivers live in `scripts/`: `protected-jar-live.py` (all phases), `protected-jar-check.py` (the static
checker, run by `./gradlew verifyProtectedJar`) and `check-player-download.py` (Stage 4: whether one jar may be
served to players).

## What this does and does not establish

- It runs the **exact** protected jar: each server has only that jar in `mods/` and the harness asserts its
  SHA-256; each client is Loom's production run with that jar.
- It does **not** run on real hardware or a real GPU. The container renders in software (llvmpipe), so frame
  times are not recorded and the `perf` numbers are this container's, not the R710's. A real-client, real-GPU run
  is still worth doing before a public release; the harness is written so the same phases run there.
- The `perf` phase measures Voidcraft's own whole-tick percentiles (`space stats`), not client frame time.
