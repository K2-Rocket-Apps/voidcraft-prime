# Halcyon flight comparison: owner mockup request

The owner requested a playable Minecraft comparison scenario with **six** identical Halcyons:
the four concepts in the supplied prototype description, plus two original styles. Their direct
message explicitly overrides the attachment's four-only instructions. This is an additional
comparison experiment; [Method #2](halcyon-control-contract.md) remains the normal Halcyon default.
Boost remains documentation-only. Continue existing #437/#308 and draft PR #530; do not merge.
Only the already-authorized one code-review agent may be used; implementation stays inline.

## Comparison lineup

| Ship | Style | Distinguishing input behavior |
|---|---|---|
| 1 | Mouse Helm | Captured relative mouse moves a visible virtual stick; its offset commands angular rate until recentered |
| 2 | Direct Mouselook | Existing relative pitch/yaw; no retained cursor turn, no leveling |
| 3 | Drone Assist | Relative pitch/yaw plus roll-level steering when manual roll is released; clearly labelled |
| 4 | Keyboard Helm | Arrow-key pitch/yaw, Q/E roll; mouse does not steer; cursor can stay free |
| 5 | Aim-and-follow | Mouse moves a quaternion heading target; bounded steering turns the actual hull toward it |
| 6 | Acro Drift | Relative mouse applies angular demand with angular and linear damping initially off; countersteer or brake to stop |

Styles 5 and 6 are the implementer's designs, as the owner requested. All six retain WASD/Space/C
translation, Q/E roll, X linear dampeners, existing cameras, weapons, targeting, shields and power.
Use the same 691-block hull, 22 standard real engines, four reactors, mass and server controller.
Different steering requests/assist defaults do not confer different engines or authority.

## Trying the mockup

Start `/voidcraftdev scenario halcyon-flight` in space, then use
`/voidcraftdev scenario halcyon-flight board 1` (replace 1 with 1–6) to stand beside a chair.
Right-click it normally. Hold Backslash to exit before boarding another. Stop returns each boarding
player to their original position and removes the six scenario hulls; it does not replace saved ships.
The commands require the existing developer-command access.

Home recenters the virtual stick or captures a fresh aim heading. Alt free-look and menu/focus/seat
changes also clear retained steering. Keyboard Helm uses rebindable arrows and a free cursor, while
clicks still reach the existing weapon controls. Its Alt key temporarily captures free-look.
X/Z toggle linear/angular assists locally on comparison chairs; Acro begins with both off.
These comparison defaults do not overwrite saved Method #2 preferences. `[`/`]` adjust shared sensitivity.

## Design and boundaries

Use `/voidcraftdev scenario halcyon-flight` to build a spaced three-by-two lineup. Every ship has
its own physical Conn chair. A bounded chair block-state property stores its style, so normal save
and chunk replication preserve independent per-ship selection without a new protocol or global
mode switch. Unconfigured chairs default to Method #2. Number keys keep their existing system pages.
The scenario uses the production Halcyon blueprint/discovery, airlock keepers, resource cleanup and
an idle running step. No scripted attacker interrupts the comparison. Announce numbered ship names
and access instructions, and display the active style while seated.

A small client steering component transforms mouse/key input into the existing bounded FlightStick.
Drone leveling and aim-follow are steering requests based on already-replicated ship orientation;
they never mutate pose, velocity or force. Helm's real rate controller, allocator, power and VS decide
the response. Manual roll overrides drone leveling. Drone leveling has no meaningful world-up roll
reference at vertical pitch, so it must remain finite and avoid a sudden axis flip there. Aim-follow
uses quaternion error, including inversion, with a reset to the current hull attitude at every
focus/GUI/seat/lease boundary. Virtual-stick offsets also clear at those boundaries and Alt recenter.
All normal Method #2 math, legacy capital controls, authority checks and packet/deadman bounds remain.

Alternatives considered: one global mode hotkey would conflict with the requested independent ships
and existing system pages; six separate ship/physics implementations would duplicate production
architecture and invalidate a fair comparison. A replicated setting on each existing chair gives
six comparable ships while reusing the current physical flight path.

## Qualification

- Verify six equal hulls/components and distinct chair settings, with ordinary scenario cleanup.
- Test stick retention/recenter, direct neutral, drone roll recovery/manual override/vertical pose,
  keyboard mouse isolation, quaternion aim capture/convergence and Acro angular coasting.
- Cover focus/GUI/lease/seat switches, old saved chairs, per-ship independence and capital fallback.
- Run real Minecraft on the new scenario, board each actual chair, use its real controls, inspect
  server demand/body response and screenshots, and confirm all six mode labels/physical fits.
- Preserve the ongoing Method #2 two-client qualification and run the complete build on final code.
- Ask the same authorized reviewer to review the added comparison slice when it is concrete.

## Supplied prototype description (verbatim)

I previously worked with ChatGPT to build an interactive HTML spaceflight simulator for Voidcraft Prime. It created **4 different working flight control systems** that I could switch between and actually fly using my mouse and keyboard.

I want you to recreate **those exact 4 control styles inside Minecraft** so I can test them using Hyclone ships in a new scenario. Do not invent additional control styles.

## The 4 flight modes ChatGPT built

### 1. Mouse Helm — Virtual Joystick

- The mouse acts like a virtual flight joystick.
- Moving the cursor away from the center causes the ship to turn.
- The farther the mouse moves from center, the faster the turning.
- Returning the mouse to the center stops the commanded rotation.
- Designed for smooth, controlled movement, particularly larger starships.
- Keyboard controls ship translation and roll independently.

### 2. Direct Mouselook — FPS Spaceflight (MY FAVORITE)

- Mouse movement directly controls ship pitch and yaw.
- Works like FPS mouse aiming, except you're rotating the entire spacecraft.
- Uses relative mouse movement, not cursor position.
- Stop moving the mouse and the ship stops rotating.
- No automatic leveling or artificial world-up direction.
- Supports unrestricted 360-degree rotation and full 6DOF movement.
- Extremely responsive for combat, aiming, and precise maneuvering.
- The HTML prototype used pointer lock to capture mouse movement, with a drag fallback.

**This is the mode I selected for Voidcraft, but I want to compare it against the others in Minecraft.**

### 3. Drone Assist — Stabilized Flight

- Controls feel similar to flying a responsive drone.
- Mouse steering combined with keyboard thrust.
- Automatic roll stabilization makes the ship easier to control.
- Assisted rotation reduces unwanted movement and makes precision flying easier.
- Intended to make flying intuitive without requiring constant manual corrections.
- Still supports movement in all three spatial dimensions.

### 4. Keyboard Helm — Keyboard-Only Steering

- Mouse movement does not control ship rotation.
- Arrow keys control pitch and yaw.
- Q/E control roll.
- WASD, Space, and C handle thrust and strafing.
- Designed for players who prefer keyboard steering or don't want mouse capture.
- Independent movement and rotation, just like the other modes.

## How ChatGPT built the original simulator

The HTML simulator implemented actual interactive flight behavior, not just animations.

Its technical approach included:

- **JavaScript flight simulation** updating ship position, velocity, and orientation every frame.
- **Quaternion rotations** for unrestricted 3D orientation without gimbal lock.
- **Relative mouse input** for Direct Mouselook.
- **Cursor-offset steering** for Mouse Helm.
- **Keyboard-based rotation** for Keyboard Helm.
- **Assisted stabilization** for Drone Assist.
- **Local-space thrust vectors transformed into world space** according to ship orientation.
- **Delta-time-based physics integration** for consistent movement regardless of frame rate.
- **Linear momentum and inertia**, allowing the ship to drift naturally.
- **Toggleable inertial dampeners**, automatically reducing unwanted linear velocity when enabled.
- **Independent translation and rotation**, allowing the ship to face one direction while drifting in another.
- **Cockpit and third-person chase cameras**.
- **Configurable steering sensitivity and engine strength**.
- A small space environment containing rings for testing movement and maneuverability.

The simulator used these common keybinds:

| Key | Action |
|---|---|
| W/S | Forward/reverse thrust |
| A/D | Strafe left/right |
| Space/C | Vertical up/down |
| Q/E | Roll |
| Shift | Boost |
| X | Inertial dampeners |
| V | Cockpit/chase camera |
| 1–4 | Switch flight modes |

The Direct Mouselook prototype used roughly 0.0028 radians per mouse pixel before sensitivity scaling. This is only a reference for the handling feel, not a mandatory Minecraft value.

## What I want in Voidcraft

Create a new flight-testing scenario with **4 identical Hyclone ships, one for each of these four control modes**.

I want to enter each ship's pilot chair and experience its actual flight mode in Minecraft.

All ships should use the same underlying Voidcraft physics, engine capabilities, mass, and flight performance. Only their control behavior should differ.

Mouse capture, keybinds, cameras, inertia, rotation, and translation must function properly. Flight mode selection must remain independent for each test ship.

Reuse the existing Voidcraft architecture and scenario system. Do not replace the physics engine or create fake flight demonstrations.

**Important:** The HTML simulation was a control-feel prototype. Reproduce its handling behavior using Voidcraft's existing real ship physics and server/client architecture rather than copying simplified browser physics directly.

Use the existing draft PR #530 as context for Method 2 and preserve that work.

I want to compare the same four flight systems ChatGPT originally built, under actual Minecraft conditions, before making the final decision.

**Do not create six different modes. Do not substitute your own flight control designs. Recreate these exact four concepts and make them genuinely playable.**

## Second flight comparison

The original `halcyon-flight` remains available. `/voidcraftdev scenario halcyon-flight-2` adds six
more equal Halcyons: Spring Stick, Mouse Yoke, Banked Turns, Mouse Strafe, Flick Steps and Course Cast.
Use `/voidcraftdev scenario halcyon-flight-2 board 1` through `board 6`, then right-click the chair.
Hold Backslash to stand before switching; `... halcyon-flight-2 stop` cleans up the set. The scenario
manager runs one comparison at a time. [Exact behaviors and research](halcyon-flight-comparison-2.md).
These are experiments for the owner's playtest, not a replacement for normal Method #2.
