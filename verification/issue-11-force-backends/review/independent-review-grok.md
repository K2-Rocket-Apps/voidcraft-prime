# Independent review B — Grok (harness honesty / evidence gate / adapter boundary)

Issued against the Issue #11 working tree before the post-review probe and
gate fixes. Brief: harness honesty, evidence gate, adapter boundary,
documented absences, client observation timing. Physics `r × F` was not
re-derived except where the harness or gate lied about it.

## BLOCKER (at review time)

1. Diagnostic mapping: live suite passed unsigned `|ω|`; the gate trusted
   `agreesWithWrench` and did not recompute from peaks.
2. `sleep-wake` accepted `wasSleeping:false, woke:true`.

## SHOULD-FIX (at review time)

- `unload-absent` / `split-absent` were names, not observations; the gate did
  not read `documented`.
- CoM change was arithmetic, not post-trim live yaw.
- `armDiagnosticForceAt` was a production overlay on every ship with no
  property guard.
- README units header inverted implied/commanded.
- Backend identity is a config label (ADR-0005 already said so).
- `kinematicsFinite` was any-sample; invalid was NaN only; `angularSign==0`
  agreed; timing required `actuatorCount >= 1` not 64.

## Attacks that did not work

Probe VS-internal imports, `verifyNoInternalApiImports` scan, diagnostic
replacing the wrench, diagnostic as a Ship API port, `checkForceEvidence` not
on `check`, missing backend/experiment names, `CLIENT_SUPPLIED_FORCE` holes,
experiment 16, truncated JSONL, `fresh_copy` excludes, post-suite client
requirement, omitted absences, fixture shape, thrusters/Helm/canonical
backend, Issue #12 checked, inertia/sleep/unload overclaim in the ADR body.

The implementing tree closed both blockers and the listed SHOULD-FIX items
that are executable: the gate recomputes signed mapping, rejects an invented
wake, requires `documented` and rejects a claimed unload/split success,
requires a post-trim live yaw, guards the diagnostic behind
`-Dvoidcraft.force.diagnostic=true`, tightens timing to 64 actuators, records
NaN and infinity, and uses all-finite kinematics. Backend identity remains a
config label; a VS API that names the running pipeline is still missing.
Sleep was not observed and is recorded as never-slept, not as a wake.
