# Issue #8 — Ship identity survives a server restart

Evidence for Issue #8's core acceptance criterion: "Stable Voidcraft IDs
survive unload/reload, save/restart, and client reconnect."

## What runs, and when

The pure identity persistence logic — the byte codec, the schema-version
refusal, the migration-chain mechanism, the atomic file store, and the
`ShipIdentityRegistry` resolution algorithm — is unit tested inside
`voidcraft-persistence` and runs on **every build**:

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
./gradlew build                              # compilation and every unit test, including
                                              # ShipIdentityCodecTest, ShipIdentityRegistryTest,
                                              # FileShipIdentityStoreTest, ShipIdentitySnapshotTest,
                                              # and the seeded property/fuzz tests
                                              # ShipIdentityCodecFuzzTest, ShipIdentityRegistryFuzzTest
bash scripts/gate-failure-experiments.sh     # all 15 gates still fail on a seeded defect
```

What a unit test structurally cannot prove is the one thing this issue is
actually for: that killing the JVM and starting a new one against the same
world save resolves the same `ShipKey`. That needs a real dedicated server, a
real client using the ship assembler, and a real process restart, so it lives
here as a separate Gradle build, the same pattern Issue #5 and Issue #7 used.

| File | What it records |
|---|---|
| [`evidence/gate-failure-experiments.txt`](evidence/gate-failure-experiments.txt) | all 15 gates, including this issue's own, failing on their seeded defects |
| [`evidence/identity-restart/evidence-server.jsonl`](evidence/identity-restart/evidence-server.jsonl) | the adapter's own record: two boots, one restart, three identity-status observations |
| [`evidence/identity-restart/evidence-clientA.jsonl`](evidence/identity-restart/evidence-clientA.jsonl), [`evidence-clientB.jsonl`](evidence/identity-restart/evidence-clientB.jsonl) | each client's own record |
| [`evidence/identity-restart/run-environment.txt`](evidence/identity-restart/run-environment.txt) | host, JDK, and the driver's own K1/K2 comparison |
| [`evidence/identity-restart/driver.log`](evidence/identity-restart/driver.log) | the full scenario narrative |
| [`evidence/identity-restart/server.log.gz`](evidence/identity-restart/server.log.gz), [`client-a.log.gz`](evidence/identity-restart/client-a.log.gz), [`client-b.log.gz`](evidence/identity-restart/client-b.log.gz) | full process logs |

## The scenario

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
bash scripts/run-identity-restart.sh          # about six minutes
./gradlew verifyRootPinsMatch                 # its pins are the root build's
```

It compiles the repository's own module sources — `voidcraft-model`,
`voidcraft-contract`, `voidcraft-domain`, `voidcraft-persistence`, and
`voidcraft-adapter-vs` — rather than a copy of them, exactly like Issue #7's
harness, plus `voidcraft-persistence`, which that harness did not need because
`VsShipAdapter` did not depend on it before this issue.

1. Boots a headless dedicated server with the real adapter attached.
2. Joins one real client under `xvfb`, builds a small stone platform, and has
   the client use the ship assembler on it — the only supported way to create
   a ship (ADR-0001, confirmed against a running server by ADR-0005).
3. Reads back the `ShipKey` the adapter minted, through `/vcidentity status`
   and the existing `ShipDirectory.activeShips()` port — no new Ship API was
   added for this harness.
4. Cleanly stops the server with the console `stop` command and waits for the
   process to actually exit, which is what fires `SERVER_STOPPING` and, through
   it, `VsShipAdapter.flushForShutdown()`.
5. Restarts the **same** server process against the **same** `run/server`
   world save.
6. Reads the `ShipKey` back again once the adapter rediscovers the ship.
7. Asserts the two values are equal, in the script itself, and fails loudly if
   they are not.
8. Joins a second client after the restart, to demonstrate reconnect and late
   join against the rehydrated ship, and confirms the ship's identity is still
   unchanged with it connected.

## Result: ShipKey 1 survived the restart

The actual run committed here, on one four-vCPU cloud host, JDK 17.0.19:

| Phase | Tick | ShipKey |
|---|---:|---|
| Ship discovered and activated (first boot) | 1870 | **1** |
| Server stopped cleanly | 1932 | — |
| *(server restarted, same world save)* | | |
| Ship rediscovered and reactivated (restart) | 18 | **1** |
| Second client joined, re-checked | 1582 | **1** |
| Server stopped cleanly | 1646 | — |

`run-environment.txt` records the driver's own comparison:
`preRestartShipKey=1`, `postRestartShipKey=1`,
`identitySurvivedRestart=true`. Total wall-clock time for the whole scenario:
4 minutes 51 seconds. Zero ticks threw on either boot
(`tickFailures=0`), and both `server-stopping` records report
`writeFailures=0`.

**The ship was rediscovered and reactivated by tick 18 of the restart** — well
under a second after `VsShipAdapter.attachTo` ran — which is Valkyrien Skies
rehydrating its own persisted ship data (ADR-0005 O2) and the adapter's
`ShipIdentityRegistry` resolving that engine id straight back to `ShipKey(1)`
from the file `FileShipIdentityStore` wrote during the shutdown flush, rather
than minting a new one. Before this issue, the same scenario would have
produced `ShipKey(1)` on the first boot and `ShipKey(1)` again on the restart
too — but only because `nextKeyValue` always resets to 1, which is exactly the
coincidence Issue #7's own inherited-work note named: "a restart mints new
keys **by design**". A two-ship fixture would have exposed it immediately;
this harness's single-ship fixture cannot distinguish "the mapping was
persisted" from "the counter reset and got lucky" by key value alone, which is
why `ShipIdentityRegistryTest` (unit-tested, not this live run) is what
actually proves the resolution algorithm reuses a *stored* key rather than
reminting — see `resolvesPersistedEngineIdToItsStoredKey` and
`newlyMintedKeyNeverCollidesWithPersisted`. What this live run adds on top,
and what only a live run can: that the on-disk file the adapter reads after a
real JVM restart is the one `flushForShutdown` actually wrote, inside a real
world save directory, through a real `ServerLifecycleEvents.SERVER_STOPPING`
hook — not a construction the adapter never saw persisted at all.

## What is still not proven

| Claim | Status |
|---|---|
| Ship identity across a same-session unload while the server keeps running | not run — ADR-0005 found Valkyrien Skies 2.4.11 keeps a server ship in `loadedShips` even with every player far away and even with no players connected at all, so there is no server-side trigger to exercise this against on the qualified release. ADR-0007 left the identical claim "not run" for the same reason. What the async `enqueuePersistenceWrite`/`drainPersistenceCompletions` path does when a ship genuinely leaves `ACTIVE` mid-session is exercised only by reasoning about the code, not by this harness |
| Split or merge changing which `ShipKey` a structure resolves to | not run, and not runnable on the qualified release — ADR-0005 O5 found Valkyrien Skies 2.4.11 emits no split or merge event at all: cutting the fixture in half changes its mass and nothing else, and the engine's own connectivity graph keeps reporting the ship as it was at assembly. There is no live signal to test `LifecycleReason.IDENTITY_CHANGE_HINT` against. `VsShipAdapter`'s `RECONCILING`-deadline sweep (`sweepStaleRecords`, `RECONCILIATION_DEADLINE_EXPIRED`) is real production code implementing Issue #8's non-goal — "do not guess unsupported split/merge ownership; fail safely" — but nothing in this repository can drive a real ship into `RECONCILING` yet, so the sweep itself is unexercised by any test, live or unit |
| The retention-window sweep retiring a long-`SUSPENDED` ship | not run — the window is six hours of continuous uptime (`RETENTION_WINDOW_TICKS`), deliberately far longer than any harness here runs |
| A corrupt or future-schema identity file recovered at boot | not run live — `FileShipIdentityStoreTest.loadingCorruptFileFailsLoudly` and `ShipIdentityCodecTest`'s version-refusal tests prove the codec and store refuse correctly; `VsShipAdapter.loadIdentitySnapshot`'s catch-and-log-and-continue behavior around that refusal has no live-boot proof here |
| Two-client agreement on ship position after a restart, in the sense Issue #7's harness checked | not run — this harness's second client demonstrates reconnect and late join (it sees the ship, at the correct identity), not position agreement, which is a different claim Issue #7 already established for the non-restart case |
| The P7 admission-cursor field surviving a restart with a non-default value | not run — nothing in the repository advances the cursor yet (it is reserved by ADR-0002/ADR-0003 for a later issue), so every run of this harness carries it through as `0`. The field itself round-trips through `ShipIdentityCodecTest`'s ordinary snapshot tests, which do not special-case it as zero |
| A rediscovered `QUIESCING` ship being briefly unavailable until its persistence write drains | not run — this harness's one ship never quiesces before shutdown, so the async write-and-drain path this issue makes real is never actually exercised here. See ADR-0008 Decision D3 for what a code review pass found about this window's bound |

None of these is a hole in what this record approves. Each is either owned by
a named issue, needs an engine behavior that does not exist on the qualified
Valkyrien Skies release, or needs a fixture this scenario deliberately does
not build.

## The evidence is judged, not trusted

`./gradlew checkIdentityPersistenceEvidence` re-judges what is committed here
on every build. It requires, in order: the adapter attached, the ship
active with a readable `ShipKey` before a `server-stopping` record, a second
`adapter-attached` after it, the ship active again afterwards, and — the one
finding this whole harness exists to be able to produce —
`IDENTITY_NOT_STABLE_ACROSS_RESTART` if the two `ShipKey` values ever
disagree. That comparison is made against every qualifying `identity-status`
record in each phase, not only the last one, so a key that flickered mid-phase
and happened to end on the right value still fails as
`SHIP_KEY_CHANGED_WITHIN_PHASE` — a check that only looked at the final
observation would have missed exactly that case. It also requires every
`server-stopping` record to report zero evidence write failures
(`EVIDENCE_WRITE_FAILED` otherwise, including when the field is missing
entirely — a silently incomplete evidence file is not treated as a clean one).
`IdentityPersistenceEvidenceCheckTest` has a test that makes every one of
those findings fire, including the two that a code review pass added after
the first version of this harness only checked the final observation and
never checked for a lost write at all.
