# Moving Endeavour acceptance, issue #734

[PR #735](https://github.com/K2-Rocket-Apps/voidcraft-prime/pull/735) targets `develop`.
The fixture is the original `endeavour` production hull in `voidcraft:space`, with all 13 installed consoles,
including both Engineering stations. These runs use Minecraft 1.20.1, Java 17.0.20.1, a real Windows client
and a separate dedicated server. The singleplayer run uses the real integrated server. Hardware is a
Ryzen 7 8845HS and RTX 4070 Laptop GPU. These are functional checks, without a performance claim.

## Reproduction

Run no other Gradle operation in the same checkout while a client harness is installed. Use an isolated
checkout. The runner restores the exact bootstrap bytes and removes temporary Java sources in `finally`.
It records checkout HEAD, the injected driver hash, and separate server/client logs under
`build/reports/runtime/moving-endeavour/<tag>/`.

```text
python scripts/moving-endeavour-smoke.py --tag final-matrix --actions --speeds "50 100 35 0"
python scripts/moving-endeavour-smoke.py --tag final-low --actions --speeds "0 35"
python scripts/moving-endeavour-smoke.py --tag final-walking --route-only --speeds "0 35 50 100"
python scripts/moving-endeavour-smoke.py --tag singleplayer-35-fixed --actions --integrated --speeds "35"
python scripts/moving-endeavour-smoke.py --repo <develop-checkout> --tag baseline-matrix --actions --with-route --speeds "50 100 35 0"
```

The actions driver turns the first-person view and presses the ordinary use key. It supplies no hit result.
Server assertions check the predetermined ship cell and Survival inventory after every placement. The
client separately records the actual crosshair, VS cached target, neighboring cells, stack and measured speed.
Five clicks target a top face and five a side face, restoring the destination between clicks.

The operator-only staging helper calls the production ship-local placement notification used by transit.
Staging, fixture commands, protective effects and Creative console tours are setup. They are not counted
as walking, right-click placement or console effects. Placement uses Survival and ordinary server rules.
The corrected placement fixture uses benign plating and air, preserving the hull's power conduits.

Console routes use movement keys for approach and departure. Each correct screen must survive 140 ticks,
exercise a real control, then refuse a distant click. Engineering, Science and Defense changes are checked
against authoritative menu/readout data and restored. Both Engineering stations also receive an out-of-range
command while their menu remains open, which must leave the reactor target unchanged. Damage Control is
read-only when no inhibitor control is installed; its data screen is verified without inventing a mutation.

The walking loop uses the same clear deck square and yaw at each speed. W, S, A and D each run for eight
movement ticks, with twelve settling ticks. It crosses block seams in all four directions. Each leg is
compared with the stationary route within 0.05 m. The loop must return within 0.05 m with zero reboardings
and zero correction packets. The turn must have measured speed and nonzero measured yaw rate. Separate
walk-off, removed-floor and removed-generator controls must release the player.

On Windows the runner adds the exact locked Linux epoll artifact through an untracked init script. The
artifact remains checksum-verified, and Netty uses the host transport. No dependency lock is disabled.
Linux needs a running display such as Xvfb for the real client.

## Recorded results

The strongest initial matched before/after placement comparison is in
[`evidence/placement-50/summary.md`](evidence/placement-50/summary.md): baseline `11c92ade3` placed 7/10
correctly at 53.007 m/s, and candidate `011c87daa` placed 10/10 at 53.274 m/s, with identical driver hashes.
Two baseline misses were found one cell away. A third consumed an item with the destination unknown.
That candidate's full tour failed, as the record states. It led to further fixes and qualification below.

| Fixed-build test | Measured speed | Exact placements / inventory | Consoles | Verdict |
| --- | ---: | --- | --- | --- |
| Dedicated, nominal 50 | 53.540 m/s | 10/10 and 10/10 | 13/13 | Action phase passed |
| Dedicated, nominal 100 | 104.355 m/s | 10/10 and 10/10 | 12/13 | Computer station refusal under investigation |
| Dedicated, stationary | pending | pending | pending | Running |
| Dedicated, nominal 35 | pending | pending | pending | Running |
| Singleplayer, nominal 35 | 39.156 m/s | 10/10 and 10/10 | 13/13 | PASS |

The first dedicated launch recorded its 50 and 100 action phases, then hit the harness's 120-second
braking deadline before reaching 35 m/s. Its completed phases remain evidence; that launch is not reported
as a complete passing matrix. The deadline is now 900 seconds. The remaining cases run in `final-low`.
The first connection of `final-low` timed out before any action started; an ordinary client reconnect worked.

The independent walking run passed at 0.012, 38.956, 52.185 and 103.311 m/s. All four legs matched the
stationary reference to the six decimal places recorded. Return drift was 0.000181 m, with no release,
reboarding or correction. The measured moving turn reached heading -55.9 degrees at 38.755 m/s with yaw
rate 0.1152 rad/s. See [`evidence/walking/acceptance.json`](evidence/walking/acceptance.json).

Singleplayer on production commit `f33cb594d` passed the full tour, renewal, denied Engineering commands,
walk-off, floor removal and generator removal. Its measured turn reached heading -56.7 degrees at
38.954 m/s, yaw rate 0.1175 rad/s. See
[`evidence/singleplayer-35/acceptance.json`](evidence/singleplayer-35/acceptance.json).

The initial walking-only route did not reproduce the owner's intermittent walking release. A subsequent
candidate run did reproduce `NO_DECK` after a 739 ms stall while using a world-derived position at 53 m/s.
[`evidence/stall-before-grace/`](evidence/stall-before-grace/) retains the paired traces and commit. The
bounded missing-report grace addresses that fallback. The footprint edge regression also failed before the
support change and passed afterwards. The historical November 18 Bastion incident is not claimed reproduced.

## Automated verification

The following focused command passed 69 tests, with zero failures or skips:

```text
.\gradlew.bat :test --tests "*CrewGravity*Test" --tests "*CrewHoldDecisionTest" --tests "*CrewInteractionPosesTest" --tests "*VsPlayerInteractionPoseTest" --tests "*VsBlockCollisionShapesTest" --tests "*ObfuscationInventoryTest" --init-script build/windows-runtime.gradle --console=plain
```

The nine inward module tasks also passed, with 6,507 test executions and zero failures:

```text
.\gradlew.bat :voidcraft-model:test :voidcraft-contract:test :voidcraft-domain:test :voidcraft-application:test :voidcraft-adapter-fake:test :voidcraft-persistence:test :voidcraft-replication:test :voidcraft-diagnostics:test :voidcraft-build-tools:test --init-script build/windows-runtime.gradle --console=plain
```

All six gates passed after normalizing the Windows checkout's tracked UTF-8 text to LF:

```text
.\gradlew.bat checkFormat verifySelectedPins checkArchitectureSources checkArchitectureBytecode checkLifecycleEvidence checkForceEvidence --init-script build/windows-runtime.gradle --console=plain
```

The full build is also being run with `--continue` to retain all failures. Earlier attempts exposed unchanged
Windows limitations in asset generation, symlink privileges, Unix zip modes and POSIX credential-store tests.
Full build and CI status must be reported separately from the focused and real-client results. The independent
review found a correction-recovery defect, which was fixed and re-executed. The singleplayer run also exposed
render scope crossing into the server thread; its cross-thread regression failed before the `ThreadLocal` fix
and passed afterwards, followed by the passing real singleplayer run.
