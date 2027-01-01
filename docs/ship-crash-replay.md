# Checking a crash from both clients

Phase 3 compares a finished solver step with the frames the two clients actually draw. The command below reads a
capture directory offline. It never starts Minecraft, joins a server or opens a world.

```sh
python3 -B scripts/engine_judge.py build/handover/replay
```

For each step, keep every displayed frame from each client. Slow playback can show a step more than once. The first
frame has to show all that step's effects, once each. Even a later frame of the same step has to show the correct
pose, cells, looks and block entities. Both views must be in range of the ram, with stealth off. The judge compares
the events that start effects, so a particle still alive on the next frame does not count again.

For each recording in the view the judge checks the following.

* Positions agree within 1 cm. Rotations agree within 0.05 degrees. A sign flip of a quaternion is harmless.
* Of 256 depth measurements, at least 251 must be within 0.1 block on **each** client. A missing measurement fails.
* Ship ids and the three content hashes agree on every frame. One scene cannot stand in for another.
* Each contact group accounts separately for crushing, tearing and rubbing. Include the work outside the 24 visible
  patches. Use the same tolerance in joules as `CrashPatchBuilderTest`. Each ram must actually spend work between ships.

The command exits 1 on a mismatch. On success it prints the build, run, step count, frame count and probe scores as
JSON. Check the build and run against the launch record. A passing comparison cannot establish where the inputs came
from. Keep the raw files, client logs, run command and footage with the result.

[Trace format and test instructions](../verification/phase3-rig/README.md)

## What has run

The checker has synthetic coverage for a late pose, a missing cell, an early effect, a dropped patch, a wrong ship
and a wrong step. In-game capture, late joins, live shielded rams and the owner's playtest are separate checks. A
fixture passing here gives no result for any of them.
