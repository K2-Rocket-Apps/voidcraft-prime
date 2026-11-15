# Issue #39 planet transitions handoff

This draft preserves work recovered after the original checkout was deleted. Issue #39 is still open.
The user stopped implementation and requested a handoff into `develop`.

## Recovery status

- The recorded branch was `codex/issue-39-planets-transitions`. Its last confirmed commit was
  `210f76320`, following checkpoint coordinator commit `a517ba94f`. The original branch, commit
  objects, and checkout were unavailable in the local Git copies and GitHub refs checked.
- [recovered.patch](../verification/issue-39-handoff/recovered.patch) reconstructs source, tests, design
  notes, and experiment harnesses from saved session patches and selected recorded file copies. It is
  relative to historical `develop` commit `b0984ccfa`. Use a disposable checkout of that revision
  when inspecting it. This is a partial reconstruction and has no current build or integration result.
  The patch is stored as an artifact so it does not enable any of the prototype in `develop`.
- [Replay gaps](../verification/issue-39-handoff/replay-gaps.md) lists known patch operations that could
  not be replayed. The original commit history, exact final working tree, ignored progress/scratch files,
  complete Gradle and live logs, generated classes, screenshots, disposable worlds, and binary evidence
  fixtures were not recovered by this handoff. Some historical docs or tests in the patch reference
  missing evidence files. There is no byte-for-byte comparison against the deleted checkout.
- The historical decision record eventually used ADR number 0150. Treat it as a record of the prototype
  branch and check numbering and links against current `develop` before reintegrating.

## Approved implementation plan

The [complete ten-task plan](superpowers/plans/2026-10-15-planet-transitions.md) matches the owner's
attachment byte for byte. Its checklist preserves the original planning snapshot. The progress
record in this handoff is current as of the checkout deletion. The plan links to the standalone
[approved design specification](superpowers/specs/2026-10-15-planet-transitions-design.md).

## Approved design

The intended experience is uninterrupted flight from space to terrain, with visual continuity tested
before accepting a visible transition. A player can descend anywhere on any of the six cube faces
and return by a consistent mapped path. Earth uses six distinct 290,000-block-wide regions in the
existing Overworld, with the home face anchored to frozen spawn. Other planets have separate surface
bindings. Near a planet, the system compensates for orbital motion and spin so the pilot flies relative
to the body. Final terrain art (#40) and production altitude handoff (#41) are separate work.

## What existed before deletion

| Plan area | Work and evidence on the original branch |
| --- | --- |
| 1. Feasibility | Compared dimension, region, and instance approaches. Ran real-client presentation experiments with moving hulls and two clients. Documented the candidate handoff and its limitations. This was experiment code. |
| 2. Geometry | Added six face charts, stable addresses, planet and surface bindings, exact frame transforms, approach and exit policies, and linear/angular motion conversion with large-coordinate tests. |
| 3. Persistence | Added versioned planet bindings and a bounded, acknowledged transfer journal with immutable manifests, request fingerprints, receipt compaction, replay refusal, and unresolved records retained through restart. |
| 4. Coordinator | Added the engine-neutral transfer state machine and failure tests for fencing, durable intent, a single native invocation, independent source/destination evidence, quarantine, and terminal receipts. |
| 5. Ship API | Added bounded Valkyrien Skies inspection, lifecycle fencing, one native move, constraint refusal, and scoped restoration of authored velocities when the native body reloads. Added a bounded read-only reader of saved VS identity and bounds. |
| 6. Checkpoints | Implemented identity, components, power graph and allocation, shields, combat status, and reactor checkpoints, their save fences, original-bundle validation and the bounded coordinator. Added a pre-launch gate for the selected save. Task 6 was still in progress. |

The checkpoint coordinator used one allowance of 128 records per tick, owned immutable worker
inputs, validated the original bundle before writes, and rechecked completed captures and actual
identity fencing before it returned ready. Late completion did not clear an expired storage job.
Release checked every outstanding job before dropping any fence. These components did not yet
demonstrate full-world recovery or a playable transition.

## Historical verification

These results apply to the original checkout and named slices. The reconstruction has not been
compiled or put through live tests. The first four Gradle rows used Java 17 on Windows with
`--no-watch-fs --console=plain`.

| Command on original branch | Observed result |
| --- | --- |
| `./gradlew build --no-watch-fs --console=plain` | Passed at merge commit `fcea7e0` (develop `ebc412ad2`). 9,914 tests, zero failures or errors, ten existing skips. Run took 14m30s. |
| `./gradlew :voidcraft-domain:test --tests '*Component*' :voidcraft-persistence:test :test --tests '*Planet*Checkpoint*' --tests '*VsIdentityCheckpoint*' checkFormat checkArchitectureSources checkArchitectureBytecode` | Passed. 58 domain, 384 persistence, and 59 root tests, with zero failures, errors, or skips. |
| `./gradlew :test --tests '*Planet*Checkpoint*' --tests '*VsIdentityCheckpoint*' --tests '*PersonalSightTest' --tests '*PersonalWeaponPoseTest' --tests '*PhaserHoldTest' checkFormat checkArchitectureSources checkArchitectureBytecode` | Passed on the original branch after integrating `b0984ccfa`. 81 root tests, with zero failures, errors, or skips. |
| `./gradlew :test --tests '*PlanetCheckpointsTest' --tests '*VsIdentityCheckpoint*' --tests '*PlanetCheckpointTest' --tests '*PlanetPowerCheckpointTest' --tests '*PlanetShieldCheckpointTest' --tests '*PlanetCombatCheckpointTest' --tests '*PlanetReactorCheckpointTest' checkFormat checkArchitectureSources checkArchitectureBytecode` | Passed. 61 root tests, with zero failures, errors, or skips. |
| `./gradlew :test --tests '*PlanetCheckpointTest' --tests '*PlanetCheckpointsTest' --tests '*VsIdentityCheckpoint*' checkFormat checkArchitectureSources checkArchitectureBytecode --no-watch-fs --console=plain` | Passed after correcting component checkpoint timer start. 28 root tests, with zero failures, errors, or skips. The new regression had failed before the fix. |

The original work also ran the following dedicated experiments. The recovered patch contains their
harnesses and the text of the witness READMEs where available.

- `scripts/planet-handoff-probe.py` and `scripts/planet-handoff-judge.py` exercised the moving-hull
  presentation with two real clients, and recorded the available paths and failure cases.
- `scripts/planet-transfer-adapter-probe.py` passed nine native transfer assertions. The witness
  recorded one 185.8312 ms native call, a 512-block ship and 13 diamonds arriving once, and both
  velocities surviving the reload. Disabling the reload hook reproduced the two velocity failures.
- `scripts/planet-boot-guard-probe.py` passed nine startup guard assertions with developer commands
  disabled. Invalid selected saves were refused with their files unchanged. This demonstrated
  startup exclusion. Automatic recovery of active records was still pending.

## Work remaining when implementation stopped

- Finish admission for unsupported nonempty gameplay state and pending intents before mutation.
  Connect the checkpoint coordinator to the actual runtime and finish live state restoration,
  destination identity durability, and scoped native saves.
- Implement bounded chunk preparation and disk ownership proof for the actual hull, cargo and
  passengers. Finish interaction and entity fences, seat placement, logout and reconnect handling,
  and automatic source/destination recovery when evidence is conclusive. Preserve ambiguous
  saves and enforce quarantine. The saved-world region reader was investigated but not implemented.
- Wire planet approach, exit and simulation frames into normal flight in Task 7. Implement the
  bounded client preview, observer updates, and handoff protocol in Task 8.
- Run the powered multi-deck ship round trip with two real clients, cargo, all six faces, failure
  and restart cases, and tick, network and save measurements in Task 9.
- Reintegrate against current `develop`, repair the identified replay gaps, restore fixtures or
  regenerate evidence, run full verification, and obtain the final independent review in Task 10.
  The completed work did not include that review, a merge, or a deployment.
