# Issue #5 pre-merge review

What was reviewed, by what, and what it found. Written before the pull request
was opened.

## Adversarial probes run against the change

These are the checks that found something. Each is reproducible.

### P1 — Is any check in the evidence gate unfalsifiable?

`LifecycleEvidenceCheck` is only worth having if every finding it can report is
one a real defect could produce. That was verified mechanically rather than
asserted: every `new Finding(run, "CODE")` in the checker was matched against
the codes the tests assert on.

```bash
python3 - <<'PY'
import re, pathlib
main = pathlib.Path("build-tools/src/main/java/dev/voidcraft/buildtools/smoke/"
                    "LifecycleEvidenceCheck.java").read_text(encoding="utf-8")
codes = sorted(set(re.findall(r'new Finding\(\s*\w+,\s*"([A-Z_]+)"', main)))
tests = "".join(p.read_text(encoding="utf-8") for p in
                pathlib.Path("build-tools/src/test/java/dev/voidcraft/buildtools/smoke").glob("*.java"))
asserted = set(re.findall(r'\.contains\("([A-Z_]+)"\)', tests))
print([c for c in codes if c not in asserted] or "none untested")
PY
```

Result: `none untested`. Thirty finding codes, each with a test that makes the
checker produce it.

### P2 — Does the evidence parser survive input it should reject?

The parser was probed directly instead of being trusted to match its own tests.
Two real defects:

- **Deeply nested input raised `StackOverflowError`.** That is an `Error`, so
  `readRecords`' `catch (MalformedJsonException)` did not catch it: one
  malformed line in a committed evidence file would have killed the build rather
  than being reported as an unreadable record. Fixed with a nesting limit of 64,
  and a test that feeds it twenty thousand levels.
- **The number scanner accepted `01`, `1.`, and `+5`,** because it handed the
  literal to `Double.valueOf`. None of those is JSON and nothing writes them.
  Fixed by validating against the JSON number grammar, with a test for each and
  a test for every numeric shape `Double.toString` actually produces.

The class note on `asLong` was also corrected: it catches a non-integral value
but cannot catch a ship id above 2^53, because such a value is already rounded
by the time the parser sees it. The old wording claimed a guarantee the code
does not provide.

Both fixes are in commit `cecfb2c`.

### P3 — Does the probe's boundary gate actually reject an internal import?

ADR-0001 forbids the probe from touching Valkyrien Skies internals. A forbidden
import was seeded and the gate run:

```bash
cd verification/issue-5-vs-lifecycle
cat > src/probe/java/dev/voidcraft/verification/issue5/SeededInternalImport.java <<'JAVA'
package dev.voidcraft.verification.issue5;

import org.valkyrienskies.core.impl.config.PhysicsConfig;

final class SeededInternalImport {
    PhysicsConfig held;
}
JAVA
./gradlew :conservative:verifyNoInternalApiImports
```

Result: the gate failed and named the file and line —
`Issue #5 probe contains forbidden VS implementation imports: .../SeededInternalImport.java:3: org.valkyrienskies.core.impl`.
The seeded file was removed.

### P4 — Does the new build gate bite?

`scripts/gate-failure-experiments.sh` gained a ninth experiment: drop the
shutdown records from one committed run, so the evidence still looks complete
but no longer says the server ever stopped cleanly.

Result, re-run after the parser change: 9/9, including
`ok   lifecycle-evidence: exited 1 citing 'NO_CLEAN_SHUTDOWN'`. The archived
transcript is [`../evidence/gate-failure-experiments.txt`](../evidence/gate-failure-experiments.txt).

### P5 — Does the evidence support what ADR-0005 claims?

Every cell was re-read independently of the checker:

```bash
python3 - <<'PY'
import glob, json, os
root = "verification/issue-5-vs-lifecycle/evidence"
for cell in sorted(d for d in glob.glob(root + "/*")
                   if os.path.isfile(os.path.join(d, "run-environment.txt"))):
    recs = [json.loads(l) for l in open(cell + "/evidence-server.jsonl", encoding="utf-8")]
    starts = [r for r in recs if r["event"] == "server-started"]
    phys = [r for r in recs if r["event"] == "physics-sample"]
    print(os.path.basename(cell),
          "starts", len(starts),
          "stops", sum(1 for r in recs if r["event"] == "server-stopped"),
          "ships", {s["shipId"] for r in recs if r["event"] == "ship-world"
                    for s in (r.get("ships") or [])},
          "physThreads", {r["physicsThread"] for r in phys},
          "drained", {r["drainedOnThread"] for r in phys})
PY
```

Result, all six cells: two starts, two stops, one ship id (`3`), physics on
`Physics thread`, drained on `Server thread`. That is exactly what O2 and O3
claim.

## Whole-repository verification

| Command | Result |
|---|---|
| `./gradlew build` | green, including `checkFormat`, both architecture gates, `verifySelectedPins`, `verifyClientOnlyPackaging`, the coverage floor, and `checkLifecycleEvidence` |
| `scripts/dedicated-server-smoke.sh` | PASS |
| `scripts/client-smoke.sh 60` | PASS |
| `scripts/gate-failure-experiments.sh` | PASS, 9/9 |
| `scripts/fresh-clone-build.sh` | PASS — a real clone at `efbb47b` built green from an empty Gradle home in 605 s |
| `verification/issue-5-vs-lifecycle` `./gradlew verifyMatrix` | green, and green again from an empty `GRADLE_USER_HOME` in 2m38s, so the committed lockfiles and verification metadata are self-sufficient |

## Reviewer subagents

Six independent reviewers were dispatched. Three returned, after PR #54 had
already merged: [`cross-model-audit.md`](cross-model-audit.md) and
[`pre-merge-review.md`](pre-merge-review.md) hold their reports verbatim, and
[`disposition.md`](disposition.md) records what happened to every finding and
which reviewers produced nothing.

Between them they found three critical defects the probes above did not: an
ADR observation that stated the opposite of its own evidence, a
`pipefail`-and-SIGPIPE bug that made the driver's only synchronisation primitive
lose matches as a log grew, and a NaN path that could silently disable the force
check. The probes in this file and the reviews were complementary rather than
redundant, and the reviews were the more valuable half.
