# Halcyon playtest revision

**Superseded clarification:** the owner selected Method #2, full 6DOF and no auto-leveling on
2026-10-26. Read [the control contract](../../halcyon-control-contract.md); historical pending
questions below are resolved by it. Boost is documentation-only and new subagents need owner approval.

The owner tested the first Halcyon fighter build and reported that high-DPI mouse steering feels too
slow and does not follow the mouse naturally. They requested a new exterior-camera hologram while
seated in FLIGHT, selectable feed angles, and a keyboard toggle to move the main view outside the
ship while retaining the holograms. Work continues in follow-up PR #530; no automatic merge.

## Confirmed scope

- Keep the existing chair and the authoritative seat/Helm/allocator/VS force path.
- Improve mouse response and physical turning; a sensitivity multiplier alone cannot remove the
  current standard-gain limit of 0.4 / 1.2 rad/s (about 19 degrees/s) under angular damping.
- Full loops and inverted flight must remain possible. The owner is testing again before choosing
  whether neutral should hold inverted attitude or return upright. Do not infer that preference.
- Add an unobstructed exterior FPV main-camera mode, with ship-relative forward/up through inversion,
  and retain the chair's holographic flight information. Camera movement never relocates the rider.
- Add a selectable exterior camera image to the chair's flight holograms. It is a local visual view,
  not a sensor contact, physical component or new source of server information.
- Keep capital controls and all existing focus, lease, deadman, seat-exit and multiplayer safeguards.

## Approaches and implementation decisions

Reuse the existing virtual seated camera and the viewscreen secondary-render scheduler. A new camera
entity would duplicate the mounting path; an independent render loop would bypass the existing shared
pool and budgets. Both are rejected on architectural grounds. Keep new camera state local, rebindable,
and reset it with seat lifecycle state. Do not introduce a menu that pauses flight to change camera view.

The exterior FPV eye uses the hull extent and chair-facing axis with clearance, then the existing
collision adapter. Track requested and resolved modes separately so fallback to the chair is coherent.
Keep virtual-camera ownership true for gravity/VS hooks while allowing the existing hologram HUD in
FPV. A secondary pass must not recursively submit feeds or overwrite the main frame's HUD state.

Handling changes will be measured against the production Halcyon's mass, inertia, discovered thrusters
and available power. Keep gains server-owned and capital defaults unchanged. Any stored intent shape
change requires bounded readers for both existing crew schemas; no silent format-pin update.

## Evidence and remaining decision

Baseline r7 at production commit 4ebe36af passes 108 real dedicated-server/two-client assertions after
the catch-up mouse fix and witness-placement correction. Evidence is retained under
verification/halcyon-fighter-flight/evidence/baseline-r7. It proves functional behavior, not that the
owner finds the handling enjoyable. The revised controls require another live run, including a full
loop, inverted input/neutral behavior, camera switching and feed changes while thrusting.

The neutral/inversion behavior and the owner's next description of the mouse mismatch remain pending.
Camera work and measuring the current physical response can proceed independently.
