# Owner control contract: single-pilot Direct Mouselook

Owner decision, 2026-10-26 (America/Chicago). This is the current requirement for Halcyon and
Voidcraft's single-pilot flight option. It supersedes the pending inverted-neutral choice in the
2026-10-25 playtest design: **Mode #2 is selected, with full 6DOF and no auto-leveling.**
Implement under existing #437 (controls/solo operation), #308 (cameras) and PR #530 targeting
`develop`. #283 retains throttle/assists; #439–#441 retain vector-thruster prerequisites. Do not
create duplicate issues or merge automatically. Preserve the separate capital/multi-crew mode.

Owner clarification in the same session: **mention boost, but do not build it now. No further
subagents unless the owner is asked first.** Implement Method #2 on the existing single-player
Halcyon. Shift is reserved for the future option; this revision adds no boost action or afterburner.

The subsequent [six-ship flight comparison request](halcyon-flight-comparison.md) adds a separate
scenario for trying the four supplied control concepts and two original alternatives. It does not
replace Method #2 as the normal default. The owner explicitly approved one code-review agent.

The owner's complete specification follows, preserved as requirements rather than a completion claim.

## Owner specification

I tested several single-player spaceship control systems, including Valkyrien Space War and a custom HTML flight simulator. I've decided **Mode #2 — Direct Mouselook with full 6DOF movement** is what I want for Voidcraft Prime's single-pilot ships.

**Goal:** Make it possible for one player to naturally fly and operate an entire ship from a single pilot chair, with responsive mouse steering, keyboard thrusters, and practical keybinds for ship systems. It should feel like controlling a real spacecraft, not fighting awkward controls or switching between stations constantly.

### 1. Direct Mouselook — the control system I chose

- Mouse movement directly rotates the ship's pitch and yaw, like an FPS camera.
- Moving the mouse right turns the ship right. Moving it up pitches the ship up.
- When the mouse stops moving, the ship stops rotating immediately. No continuous turning based on cursor position.
- Mouse sensitivity is configurable.
- The ship can rotate freely in all directions, including upside down, without artificial auto-leveling.
- Mouse capture should work reliably while piloting, and release normally when opening GUIs or leaving the chair.

### 2. Keyboard flight controls

- **W/S:** Forward and reverse thrust.
- **A/D:** Left and right strafing thrusters.
- **Space/C:** Vertical thrust up and down.
- **Q/E:** Roll left and right.
- **Shift:** Boost, when supported by the ship.
- **X:** Toggle inertial dampeners.
- **V:** Switch between cockpit and third-person chase cameras.

Make controls configurable where appropriate, and integrate with existing keybinds instead of creating conflicts.

### 3. Space physics and handling

I want genuine six-degree-of-freedom spacecraft handling.

- Movement and rotation are independent. I should be able to face an enemy while drifting sideways.
- Thrusters accelerate the ship in its local direction, transformed into world-space movement.
- With inertial dampeners OFF, the ship preserves momentum and coasts naturally without continuously applying thrust.
- With dampeners ON, the ship automatically counteracts unwanted linear drift.
- No automatic roll leveling or artificial world-up direction.
- Rotation should be precise and responsive, while translation still has momentum.
- Maintain realistic acceleration, speed, engine power, mass, and other existing Voidcraft physics constraints. Don't replace the existing physics engine with simplified arcade physics.

### 4. How the HTML prototype implemented Mode #2

My custom flight simulator used:

- Browser pointer lock to capture relative mouse movement, with a mouse-drag fallback.
- Mouse movement deltas applied directly to pitch and yaw, rather than using the cursor's screen position.
- Quaternion-based rotations to allow unrestricted orientation without gimbal lock.
- Frame-rate-independent thrust integration using velocity and delta time.
- Ship-local thrust vectors rotated into world space.
- Velocity damping when inertial dampeners were enabled.
- Independent roll input using Q/E.
- Cockpit and third-person chase views.

The prototype uses approximately 0.0028 radians per mouse pixel before sensitivity scaling, but that's a reference behavior, not a mandatory Minecraft tuning value. Adapt it to Voidcraft's existing ship architecture.

### 5. Full single-pilot operation

This is important: one player should be able to operate a single-pilot ship effectively from one chair.

Integrate the new flight controls with existing ship functionality, including accessible weapons, targeting, shields, and other relevant systems. Design practical keybinds or shortcuts so I can use these without constantly leaving the pilot chair.

Reuse existing systems, permissions, and physical ship capabilities. Do not create duplicate functionality or bypass normal ship restrictions.

Keep multi-crew ships and their existing station controls working.

### 6. Implementation and testing

Inspect the existing Voidcraft Prime flight, spatial ship physics, helm input, camera, and station systems before changing anything.

Implement Direct Mouselook as the single-pilot flight control option, using existing architecture wherever possible.

Test mouse input, unrestricted pitch/yaw/roll, all six translation directions, diagonal movement, inertia, dampeners, camera switching, GUI focus, chair entry/exit, and multiplayer synchronization.

The final result should feel responsive, natural, and enjoyable during actual Minecraft gameplay, not just work mathematically.

**Don't just copy the HTML prototype's simplified simulation. Recreate its control feel properly within Voidcraft's real ship physics and existing systems.**

## Additional confirmed camera requirements

The preceding owner playtest also requested a new exterior-camera hologram while seated in FLIGHT,
with selectable viewpoints, and a keyboard toggle for an unobstructed exterior FPV main view that
keeps the holograms visible. Retain these alongside V cockpit/chase and Alt free-look. F4 and F12
are the current rebindable choices for FPV and camera angle; they are implementation choices, not
new mandatory owner defaults.

## Architecture and implementation interpretation

- Keep seat/session/lease/permission checks, server Helm, the existing propulsion allocator and VS.
  Real installed thrusters must produce every movement and braking force. Never set ship pose or
  velocity to make direct mouse steering appear to work.
- Relative mouse deltas request rotation only while moving; never retain cursor displacement as a
  turning command. Neutral mouse immediately requests zero angular rate. Finite real torque must
  still brake existing angular momentum; instantaneous physical stopping would contradict the
  owner's explicit mass/inertia/engine constraints. Document and measure the stopping response.
- Minecraft already supplies relative captured mouse input and applies its mouse options. Reuse
  that boundary; do not embed the browser pointer-lock implementation or its simplified simulation.
- Rotation damping and linear inertial dampeners are separate. X changes linear drift compensation;
  it must not introduce roll leveling or disable direct mouse stopping. Preserve a clearly named
  optional angular-assist control only if it remains explicit and defaults to responsive stopping.
- Shift must not unexpectedly eject a pilot. Give fighter chair exit its own rebindable hold action,
  display its actual binding even with the plant dead, and retain safe capital/vanilla exit behavior.
- No existing ship afterburner/boost capability was found in the inspected flight pipeline. Engine
  power pips are already available but are not an afterburner. Do not invent extra force or silently
  change the player's power distribution to pretend Shift boost exists. Boost is explicitly deferred
  by the owner: documentation only, with no boost key handler or placeholder capability in this PR.
- Keep existing Conn weapons, target selection, shield focus, power pips, throttle and Lumen access
  available while flying. Do not create a parallel station system or grant unavailable equipment.

## Verification and handoff

The authoritative result record is [flight verification](halcyon-flight-verification.md), not this
requirements document. Test the actual Halcyon, including high-DPI/fast-swipe behavior where hardware
is available, diagonal/local-axis thrust, drift while turning, X dampeners, held roll and full loops,
V/F4/F12/Alt, GUI capture, Shift without dismount, the dedicated exit key with power dead, ordinary
walking afterward, and a second client's view plus rejected unauthorized inputs.

Use the updated Halcyon physical fit for final qualification. Existing saved ships get code changes
but keep placed engines/reactors; a fresh spawn or manual refit is required for the new fit. Record
real limitations, incomplete independent review and unverified VSW footage. A passing automated run
does not establish that the owner finds the feel enjoyable. Keep #437/#308 open for their remaining
capital/Cosco acceptance and do not relabel earlier runs as tests of later changes.
