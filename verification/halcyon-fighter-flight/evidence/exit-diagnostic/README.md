# Re-entry regression: failing observation

Run at `fd7ddc5c`, before the dismount sneak-state correction in `b277a527`:

```sh
FIGHTER_FLIGHT_USE_PROBE=1 FIGHTER_FLIGHT_DIAG_EXIT=1 scripts/halcyon-fighter-flight-smoke.sh
```

This short run uses a dedicated server and two actual clients, exits with physical Backslash,
walks with W, opens vanilla inventory, and uses the same chair normally again. It is diagnostic,
not the full flight qualification. The server exits cleanly; re-entry is the failing observation.

The initial use has `sneaking=false`; re-entry has `sneaking=true`. Both have no pending teleport,
squared distance 2.21, interaction permission, a live non-spectator player and no existing passenger.
The actual client opens `OrientationScreen` instead of mounting. No probe changes these predicates.
The correction sends vanilla's ordinary sneak action matching the normal key once after fighter
exit, accounting for the separate mounted input and unmounted sneak cache. Subsequent live results
are recorded in the main verification document.
