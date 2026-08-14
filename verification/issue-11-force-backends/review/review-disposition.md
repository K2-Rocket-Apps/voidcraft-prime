# Issue #11 review disposition

Two independent reviewers, different briefs, different model families.

| Review | Brief | Agent |
|---|---|---|
| A | Physics math, wrench mapping, cadence/units, vacuous passes | GPT-5.6 Sol |
| B | Harness honesty, evidence gate, adapter boundary, documented absences | Grok |

A review that found nothing would not have counted. These two found disjoint
blockers and overlapping ones. Every executable finding was fixed and
re-verified by unit tests, `./gradlew checkForceEvidence`, and a fresh
three-backend dedicated-server matrix (2026-08-14T04:03Z–04:22Z).

## Blockers

| ID | Source | Finding | Disposition |
|---|---|---|---|
| A1 / B1 | both | Diagnostic mapping used unsigned \|ω\|; gate trusted `agreesWithWrench` | **Fixed.** Probe records `signedYawPeak`; idle-with-lift between windows; gate recomputes `peaksAgree` from numeric fields. Live signed ω_y Classic 2.36 vs 3.28, same sign, factor-of-two. |
| A2 / B-S2 | both | CoM change was arithmetic only | **Fixed.** `TRIM_APPLY` reapplies the same force at the same point. Gate requires torque change and live yaw. Live peakAngularAfter 6.95–9.09, sign +. |
| A3 | Sol | Gate accepted a fabricated no-force run | **Fixed.** Units require commanded force and mass; translate requires \|v\|>1 and `signedYawDelta`; off-centre requires non-zero expected torque, growth, and sign; diagnostic requires peaks. Tests pin each hole. |
| B2 | Grok | `woke=true` while `wasSleeping=false` passed | **Fixed.** `SLEEP_WAKE_INVENTED`. Fixture matches live never-slept. |
| A4 | Sol | Sleeping-ship experiment never slept | **Documented, not faked.** Issue AC is "documented per backend". Live `wasSleeping:false, woke:false` on all three. Inventing a wake is now a finding. Remaining gap: VS 2.4.11 `isSleeping` never went true on this fixture. |
| A5 | Sol | \|ω\| growth hides opposing yaw | **Fixed.** `signedYawDelta` is required. Live through-CoM Δω_y is ~0 while leftover \|ω\| is 0.25–0.43 (lift leftover is not ship-Y yaw). |

## Should-fix

| ID | Finding | Disposition |
|---|---|---|
| A-cadence / Sol | Gate admitted 40 Hz | **Fixed.** phys/server 2.5–3.5, delta 0.014–0.018 s. |
| B-S1 | Absences were names | **Fixed.** Require `documented`; reject `unloaded`/`split` success flags; `split-absent` is recorded after the trim. |
| B-S3 | Diagnostic overlay on every ship | **Fixed.** `-Dvoidcraft.force.diagnostic=true`; `armDiagnosticForceAt` throws without it. |
| B-S4 | README units header inverted; VISION said "proved" | **Fixed.** Header is implied/commanded. D-020 does not claim the roadmap box. |
| B-S5 | Backend is a config label | **Accepted limitation.** ADR-0005 already said the config value is not a pipeline proof. Numbers still differ across the three runs. |
| B-S6 | Weak fields | **Fixed** timing ≥ 64, invalid NaN+Infinity, kinematics all-finite, off-centre growth, `angularSign==0` is disagreement. |
| A-Jolt | 0.744 not proven to be damping | **Documented.** Scale of the force API is established; the 26 % deficit is observed, not causally isolated. |

## Re-verification commands

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
./gradlew :voidcraft-model:test --tests 'dev.voidcraft.model.physics.*'
./gradlew :voidcraft-build-tools:test --tests 'dev.voidcraft.buildtools.smoke.ForceEvidence*'
./gradlew checkForceEvidence
./gradlew build
```

Live matrix: `verification/issue-11-force-backends/scripts/run-force-matrix.sh`
(exit 0, 2026-08-14T04:21:56Z). `checkForceEvidence` CLEAN against the new
JSONL.

Issue #11's roadmap box in `VISION.md` is checked with this merge. Issue #12 stays unchecked.
