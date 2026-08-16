# Issue #22 review disposition

Independent review: general-purpose subagent, separate context, isolated worktree,
adversarial brief (re-derive the curve/modulation/identity math by hand rather than
trusting the tests; verify no state-reconstruction call site silently resets a
frequency command; verify no replication path can leak an attacker's frequency or
exact impact energy; verify the zero-amplitude idle-churn invariant; verify the
`BridgeAlertSystem` fix; verify CLIENT-origin refusal is actually reachable; verify
the `build.gradle` sourceSet change is safe). The review agent's own worktree did
not contain the diff (an environment limitation — it only saw the pre-issue-#22
tree), so it read every file named in the brief directly from the shared checkout
by absolute path and traced call sites by hand instead of running `git diff`.

No BLOCKER or MAJOR findings. Two MINOR findings, both fixed and re-verified by
execution.

## Findings and fixes

1. **MINOR** — `ShieldImpactSeverity.NONE`'s javadoc said "a full bypass, or the
   region had nothing left to give," but the second clause is wrong: a region with
   nothing left to absorb still reports `OVERLOAD` when non-bypassed energy
   overflows, never `NONE`. Fixed: the javadoc now states `NONE` only applies when
   zero energy reached the shield, and explicitly cross-references `OVERLOAD` for
   the defenseless-region case a future weapon-integration author would otherwise
   misread.
2. **MINOR** — the CLIENT-origin refusal in `ShieldPowerSystem.setFrequencyTarget`
   and `setReinforcement` was correct by inspection but unreached by any test; the
   station-handler tests always submit `SERVER` origin. Fixed:
   `ShieldPowerSystemTest.frequencyAndReinforcementRefuseClientOrigin` asserts both
   methods refuse `CLIENT` with `UNAUTHORIZED_ORIGIN` and confirms the commanded
   target/reinforcement do not change, mirroring the existing overcharge
   CLIENT-origin test exactly.

## Explicitly checked and found solid (no defect)

- The exact energy identity (`incoming == bypassed + absorbed + overflow`) is
  structurally unbreakable — enforced by direct subtraction and re-asserted by
  `ShieldImpactOutcome`'s own compact constructor.
- Every state-reconstruction call site (`ShieldPowerMath.tick`,
  `ShieldFrequencyMath.step`/`resolveImpact`, both `ShieldSystem.java` sites, all
  three `ShieldCodec` decode branches) correctly threads the three new fields
  through; none silently resets a frequency command.
- The zero-amplitude idle-churn invariant (ADR-0021 D5) holds: a converged region
  returns the same object from `step()`, so no spurious revision bump occurs.
- `ShieldImpactProjection` and `ShieldQuadrantPowerProjection` carry no attacker
  frequency, no exact energy, no bypass permille; `applyTestImpact` has no
  non-test caller.
- The restructured `BridgeAlertSystem.view()` correctly handles reactor-only,
  shield-only, and both-present cases; the regression test reproduces the exact
  scenario the original bug hid (shield content present, reactor system never
  stepped for that ship).
- `BridgeAlert`'s "exactly one of reactor/network/region" invariant is doubly
  enforced and cannot be violated by any caller.
- The `build.gradle` sourceSet change (`test` classpath extended with
  `sourceSets.client.output`) is invisible to `checkArchitectureBytecode`, which
  attributes classes only from `main`/`client`/subproject-`main` outputs, never
  `test`; `voidcraft-client` has no independent subproject, so there is no
  double-test-execution risk either.
- Several hand-computed expected values in `ShieldFrequencyMathTest` were
  independently re-derived by the reviewer and found to match the implementation
  exactly, beyond the arithmetic mistakes already caught and fixed while writing
  the tests.

## Re-verification

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
./gradlew :voidcraft-domain:test --tests dev.voidcraft.domain.shield.ShieldPowerSystemTest
./gradlew build
```
