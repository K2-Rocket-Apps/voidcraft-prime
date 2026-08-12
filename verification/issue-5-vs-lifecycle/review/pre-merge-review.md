# Issue #5 pre-merge code review

Independent review of the highest-risk files, returned after the first merge and
acted on in the follow-up. Read-only; no files were modified by the reviewer.

Its two headline answers were **yes** to both questions it was asked: it found
checks that could not fail, and claims the evidence did not support. Every one
is dispositioned in [`disposition.md`](disposition.md).

## Report, verbatim (abridged to its findings)

### Critical

**C1 — `docs/decisions/0005-...md` states the opposite of the committed evidence, and contradicts its own D4.4**

> "Cutting the fixture in half inside its shipyard claim, and restoring the cut, **changes the connectivity graph** and leaves the ship alone"

All eight `solid-components` / `connectivity` records across both full runs are identical at all four phases (`before-split`, `after-player-break`, `after-split`, `after-merge`): `solidComponentCount: 1`, one root of `size: 49`, `connectedBySolid: "CONNECTED"`. The graph did **not** change. D4.4 says so correctly — "Mass does; the graph did not" — as does `LifecycleEvidenceCheck.java`. O5's headline sentence is the one place that says otherwise, and it is what a reader of an Accepted ADR takes away.

**C2 — `run-vs-lifecycle-smoke.sh` — `pipefail` + SIGPIPE makes the only synchronisation primitive lose matches**

```bash
if tail -n "+$(( from_line + 1 ))" "${file}" 2>/dev/null | grep -qF -- "${pattern}"; then
```

`grep -q` exits at the first match and closes the pipe; `tail` dies of SIGPIPE with 141; under `pipefail` the pipeline status is 141, so the `if` is **false even though the pattern matched**. Confirmed empirically on this VM: 400k-line file, match on line 1 → `MATCH MISSED (pipefail bug), status=141`. It only bites once the tailed region exceeds the pipe buffer (~64 KB) — which is exactly what happens as the Gradle-laden server log grows, so `wait_for_log` gets *less* reliable the longer a run goes. Fails closed (false FAIL, not false PASS), but it makes the harness non-reproducible.

**C3 — `LifecycleEvidenceCheck.java` — `FORCE_HAD_NO_EFFECT` cannot fail once any record carries a non-numeric velocity**

`componentY` returns `NaN` for a missing/non-`Double` component. `Math.max` is NaN-absorbing and `NaN < 0.5` is `false`, so one bad record anywhere after `force-applied` permanently disables the check. Reachable by design: the probe's encoder deliberately writes NaN/Infinity as the **string** `"NaN"` so the observation survives, and `componentY`'s `instanceof Double` test then rejects it. The probe preserves the anomaly; the gate swallows it. `checkMotion` guards against exactly this with an explicit `isNaN` continue — `checkForce` does not.

### Important

**I1 — Nothing in the evidence establishes which physics backend actually ran; O7 and D2 overstate.** The three asserted behaviours are backend-independent. Log signatures are byte-identical across all three backends; no `physicsBackend` confirmation line exists; the gate never reads `requestedBackend`. Physics samples partly rescue Jolt (both Jolt cells peak at 8.216 vs 9.199–9.201 for Classic and PhysX), but **Classic and PhysX are indistinguishable in every recorded number**. D4.6 tells Voidcraft to assert the effective backend; ADR-0005 doesn't apply that rule to its own O7/D2.

**I2 — `exec 9>&- 2>/dev/null` permanently silences the driver's stderr.** `exec` with no command word applies *all* redirections to the current shell. From `stop_server "restart"` onward — the whole restart/reconnect/connectivity half — every bash diagnostic is discarded.

**I3 — Both physics-thread checks silently disable themselves if `serverThread` is absent.** Every comparison is guarded by `serverThread != null`, so deleting that one field makes `PHYSICS_ON_SERVER_THREAD` and `PHYSICS_DRAINED_OFF_SERVER_THREAD` both unfailable. Same for a sample missing `physicsThread`.

**I4 — `NO_RECONNECT_OBSERVED` cannot detect a missing reconnect.** In the real full runs clientB has **three** `client-probe-initialised` records; clientA has two from the restart alone. Delete the entire reconnect phase and clientB still has 2 → check passes. Its test drives launches to 0 — it never probes the 2-vs-3 boundary the check turns on.

**I5 — The connectivity/census "observation" gate accepts failure records.** Labels are built from presence alone; the probe writes `solid-components` with `shipPresent:false`, and `connectivity` with `connectedBySolid:null` + an error field, when things go wrong. All still carry the label.

**I6 — `kill -TERM -"$pgid"` with an unvalidated pgid.** If `process_group_of` ever returns the driver's own pgid, `cleanup` SIGTERMs then SIGKILLs the driver's own process group. Separately, a stray JVM only produces a `WARNING` — the run still exits 0 and the next matrix cell inherits it.

**I7 — Missing-field fail-open in three more checks.** `evidenceWriteFailures` absent → no finding; `number(record,"allShipCount")` is NaN when absent and `NaN < 1.0` is false; `SHIP_COUNT_CHANGED_ON_SPLIT` is guarded by `> 0` on both sides while `checkPhases` looks at a different record type.

**I8 — The gate cannot detect a deleted matrix cell.** `check(root)` accepts any non-empty set of run directories. Delete five of six and it still reports CLEAN. O7/D2 rest on all six cells existing.

### Minor

- `Json` javadoc claims `asLong` makes a lost round-trip "fail loudly"; `9007199254740993` → `9007199254740992.0`, which *is* integral.
- `JsonTest` never tests `asLong`/`asDouble`.
- `Json.asLong` throws an unchecked exception `main` doesn't catch; a non-numeric `shipId` aborts the tool.
- `Evidence`'s "must never leave a half written one" isn't guaranteed: `write(line); write("\n"); flush()` on a `BufferedWriter` tears at the 8 KB boundary. Measured max line across all committed evidence is **1810 chars**, so no practical risk today.
- `SmokeClientProbe` — unguarded `Integer.parseInt`; a malformed coordinate throws out of `onEndClientTick` into Fabric's tick event.
- `LifecycleEvidenceFixture`'s javadoc overstates what the tests assert.
- `MARKER_LOST_ON_RESTART`'s `after.isEmpty()` branch untested.
- `Json` accepts a sign inside `\u` escapes and lets a duplicate key silently overwrite.
- Samples published after the last `END_SERVER_TICK` are never drained.
- A comment says "One second is four client ticks and twenty server ticks"; the code sleeps 3.
- ADR-0005's "Max upward velocity" column is the 2 s game-tick sample. The 60 Hz physics samples give 9.201/9.199/8.216/9.200/9.199/8.216: the two Jolt cells are identical to three decimals and the candidate-vs-conservative spread is pure sampling artefact. "The per-backend differences are visible" is describing the noise, and better data was in hand.

### Assessment

> The gate is real and unusually well built for this kind of harness: 29 finding codes, every one reachable by at least one test, a synthetic fixture derived from real record shapes, and a genuine separation between the script that produces evidence and the tool that judges it. Every numeric claim I could check reproduces exactly from the committed JSONL — O6's full nine-cell tick table, O3's ~16 m/s initial fall, O7's fall-to/force-reached/idle columns, D4.5's 284 assembly and 483 teleport events, and O6's `delta = 0.0167 = 1/60`. The `physicsThread`/`drainedOnThread` separation holds in every sample of every run. The design's failure mode is consistently closed, so nothing I found lets a broken run be reported as passing on *today's* evidence. What it does have is a set of checks that stop being checks under inputs the probe can actually produce, and one ADR observation that says the opposite of its own data.

## Parser review

A separate reviewer probed `Json.java` and `JsonTest.java` in isolation. It
confirmed the two defects already fixed in `cecfb2c` (the depth limit and the
number grammar) were correct and complete, and found two more:

- **`readString` accepted raw unescaped control characters** inside strings.
  RFC 8259 §7 requires them to be escaped.
- **`asLong` silently saturated** for magnitudes past the long range:
  `asLong(1e300)` returned `9223372036854775807` with no exception. Distinct
  from the documented 2^53 precision caveat — this is a wrong,
  sentinel-looking value for an absurd input.

It also noted that `acceptsNestingUpToTheLimit` tested 32 levels rather than the
actual boundary of 64.
