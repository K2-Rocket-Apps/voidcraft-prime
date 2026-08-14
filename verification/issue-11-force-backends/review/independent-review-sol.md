# Independent review A — GPT-5.6 Sol (physics / vacuous-pass / mapping)

Issued against the Issue #11 working tree before the post-review probe and
gate fixes. Brief: physics math, wrench mapping, cadence/units, and whether
tests can pass vacuously. Harness scripts were out of scope except where they
caused a false physics claim.

## BLOCKER (at review time)

1. Mapping comparison used unsigned `|ω|` peaks, so `diagnosticAgrees`' sign
   check was vacuous, and the wrench window started with diagnostic spin still
   on the body.
2. CoM change recorded `Wrench.fromForceAt` arithmetic after a trim and never
   reapplied the force.
3. The evidence gate accepted a fabricated no-force run: units with only
   `ratio:1`, translate with `|v|=0`, off-centre with `expectedTorqueY=0`,
   diagnostic with only `agreesWithWrench:true`, CoM with only a shift.
4. `sleep-wake` never observed sleep. Documented; the issue lists a sleeping
   ship as a required experiment.
5. `|ω|` growth cannot see yaw that turns leftover spin around.

## SHOULD-FIX (at review time)

- Off-centre relied on leftover motion rather than growth.
- Cadence gate admitted 40 Hz / 50 Hz / 90 Hz.
- Jolt's 0.744 ratio is an observation; damping is not isolated.

## Attacks that did not work

Inverse rotation, `r × F` sign, `fromForceAt` composition, diagnostic overlay
without duplicating horizontal force, explicit CoM on `applyModelForce`,
two-zero diagnostic against `diagnosticAgrees` itself, 1000× units mismatch,
inertia-about-which-point overclaim in the ADR.

The implementing tree closed (1)–(3) and (5) and the cadence SHOULD-FIX by
execution: signed yaw, idle-with-lift between diagnostic windows, post-trim
reapply, gate recomputes mapping from numeric fields, translate requires
motion and `signedYawDelta`, CoM requires a torque change and live yaw,
cadence tightened to the 60 Hz band. Sleep remains a documented absence
(never-slept on this fixture); inventing a wake is now a gate failure.
