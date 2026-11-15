# Shield persistence and Windows replacement failures

[Issue #491](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/491) owns the
Minecraft 1.20.1 / Fabric / Windows shield-save crash fix, targeting `develop`.

## What failed

`FileShieldStore` staged every save to the fixed `ship-<key>.dat.tmp` name, then
called `Files.move(ATOMIC_MOVE, REPLACE_EXISTING)`. A denied move became an
`UncheckedIOException`. `ShieldPersister.saveDirty` let it escape and stopped
before acknowledging the batch or attempting later ships. Both the server tick
and shutdown called that throwing method without an I/O failure boundary.
The tick therefore crashed on an otherwise recoverable filesystem error.

The implementation had no save/read/delete synchronization and no retry policy.
Two writers for the same ship could truncate the same temp file. Distinct ships
already had distinct filenames, and the production tick and shutdown callers
run on the game thread: this investigation did **not** establish that concurrent
production saves caused the reported denial.

The original `Files.write` and `Files.readAllBytes` helpers close their handles,
and the directory enumeration is in try-with-resources. No leaked shield stream
was found. The codec uses in-memory byte streams, a CRC frame and schemas 1–5;
neither the codec nor its migrations needed a change.

An existing destination alone is not the Windows bug. In OpenJDK 17's Windows
provider, the atomic path uses `MoveFileEx` with `MOVEFILE_REPLACE_EXISTING`.
Java's general API makes atomic replacement provider-specific, but removing
`ATOMIC_MOVE` is unsafe here: the Windows non-atomic path deletes an existing
destination before attempting the move. See the
[OpenJDK implementation](https://github.com/openjdk/jdk17u/blob/master/src/java.base/windows/classes/sun/nio/fs/WindowsFileCopy.java)
and [Java 17 Files.move contract](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/nio/file/Files.html#move(java.nio.file.Path,java.nio.file.Path,java.nio.file.CopyOption...)).

A destination opened without delete sharing, a source temp held by another
process, a read-only destination, or insufficient directory/delete permissions
can deny replacement on Windows. Antivirus, backup and sync tools are possible
external handle owners, not identified culprits. No process-handle trace or ACL
capture from the original crashing session was provided, so its exact external
trigger remains unconfirmed. Real Windows handle and read-only-file regressions
cover these conditions separately from deterministic simulated access denial.

## Save and retry policy

- Each write creates a unique sibling staging file, writes the entire encoded
  snapshot through a `FileChannel`, forces the bytes and closes the channel
  before atomic replacement. The destination is never truncated or deleted to
  work around a failed write. Unsupported atomic replacement fails safely and
  visibly, retaining the prior committed file.
- Reads, writes and explicit retirement deletes use a fixed set of 64 JVM-wide
  path-lock stripes, shared across store instances. Normalized absolute paths
  and case-folded hashes account for ordinary Windows path aliases. Minecraft
  still owns the world/session lock; this is not cross-process or symlink-alias
  synchronization for two servers writing the same world.
- Only the staging file owned by this invocation is cleaned up. Legacy or
  unrelated temps are ignored by load. If Windows also denies staging cleanup,
  that failure is attached to the original exception and the orphan is left in
  place. Later writes use fresh names; no broad stale-file deletion is attempted.
- The game-thread persister acknowledges each successfully committed snapshot
  independently, using `ShieldSystem`'s existing revision fence. A changed bank
  or failed bank remains dirty. Retirement is acknowledged only after deletion
  succeeds. One ship's failure does not abort the others.
- The tick entry point catches only `UncheckedIOException`, reporting the ship,
  operation and full cause/path through the bootstrap logger. It attempts at
  most 64 pending entries per call with a round-robin cursor. Each failed ship
  waits 20, 40, 80, 160, 320, then 600 calls between attempts. The delay remains
  capped at 600, so recovery is still attempted and persistent errors remain
  visible (approximately every 30 seconds per failing ship at 20 TPS, plus any
  budget delay). Each failed attempt is logged; there is no sleeping retry loop.
- Shutdown bypasses the tick budget and cooldown, attempts each pending operation
  once and reports failures while allowing subsequent shutdown persistence to
  run. Unwritten state remains pending in memory until the process exits; a
  permanently unwritable disk cannot preserve newer state across exit.

`ShieldPersister` and `ShieldSystem` remain game-thread owned. This fix adds no
worker thread or asynchronous world mutation. Dirty snapshot capture and normal
file I/O remain synchronous as before; the attempt budget does not bound disk
latency or eliminate the existing O(dirty banks) snapshot-list capture. No
performance improvement or complete asynchronous-persistence compliance is claimed.

## Regression verification

On Windows/JDK 17, run:

```powershell
.\gradlew.bat :voidcraft-persistence:test --tests 'dev.voidcraft.persistence.shield.*' checkArchitectureSources --console=plain
.\gradlew.bat :test --tests dev.voidcraft.bootstrap.scenario.ShipSpawnShieldPersistenceTest --console=plain
.\gradlew.bat build --console=plain
```

The dedicated-server/client scripts in `CONTRIBUTING.md` retain their Linux/Xvfb
requirements; these commands do not claim that a real Minecraft client ran.
`FileShieldStoreWindowsTest` uses a separate PowerShell/.NET process to hold real
Windows file handles, avoiding undeclared non-standard JDK APIs.

`FileShieldStoreAtomicTest` covers existing-destination replacement, concurrent
store instances, unique staging, denied/unsupported/disk-error replacement with
byte-for-byte destination preservation, and independent multi-ship reload.
`ShieldSaveFailureTest` covers per-ship isolation, current-state recovery,
revision fencing, retirement retry, capped backoff, immediate shutdown attempts,
and budget/fairness/recovery under a 130-bank directory-wide denial.
`ShipSpawnShieldPersistenceTest` builds two Endeavours through the shipped spawn
service over the fake Ship API, denies one bank, saves the other, then recovers
and reloads both into a fresh shield system using the existing component
registry. This proves the spawn-to-persistence chain in process, not a restart
of Valkyrien Skies or Minecraft. Live process evidence is reported separately in
the PR; missing runtime checks must not be described as passed.
