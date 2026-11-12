# Halcyon flight comparison 2

Owner request, 2026-10-28: the first six controls still do not feel right. Keep that scenario and add
six different mouse-control experiments under the same name with a `2` suffix. Research other
Minecraft aircraft mods and space games, and invent original alternatives. This extends #437/#308
and follow-up PR #541; it does not select a new normal default. Boost remains documentation-only.

## Public references and what they establish

Only public descriptions/manuals/release notes were read. No external implementation or assets are copied.

- [Immersive Vehicles 24.0.0](https://modrinth.com/mod/immersive-vehicles/version/Ykqehe0R)
  documents a C-toggle mouse yoke, Ctrl free camera, and configurable mouse buttons. It does not specify
  controller gains or prove an exact pitch/roll algorithm. Our yoke mapping below is our own choice.
- [Immersive Aircraft](https://modrinth.com/mod/immersive-aircraft) distinguishes single-seat biplanes,
  easy airships, gyrodyne and quadrocopters. Its accessible main page does not establish exact mouse
  steering semantics. Search surfaced newer mouse-steering release notes, but the primary version
  page was inaccessible; do not present those unverified details as fact.
- [X Rebirth official manual, page 10](https://www.egosoft.com/download/x_rebirth/files/X_Rebirth_Manual_English.pdf)
  distinguishes pointer-direction steering and steering while holding a button. This supports making
  engagement/commit behavior an explicit choice, separate from sensitivity.
- [Star Citizen Arena Commander 0.9.2 author release](https://robertsspaceindustries.com/en/comm-link/transmission/14258-Arena-Commander-092-Released)
  documents relative ship-only mouse movement, virtual joystick, look-ahead and independent aiming.
  It also discusses inertia and fine control. This is a historical reference, not a claim about current defaults.
- Earlier [VSW research](valkyrien-flight-research.md) remains applicable; its unavailable gameplay footage
  has not become verified footage through this research.

## Six new experiments

These are implementer-designed choices authorized by the owner's request to create new alternatives.
`/voidcraftdev scenario halcyon-flight-2` spawns six identical production Halcyons, separately from
`halcyon-flight`. `... halcyon-flight-2 board 1..6` uses positions within this second set. Stable chair
style IDs are 7–12 so old chairs keep their meaning. Normal Halcyon remains Direct Mouselook (ID 2).

| Board | Style | Mouse behavior and difference from set 1 |
|---|---|---|
| 1 | Spring Stick | Moving the mouse deflects a virtual stick that returns exponentially to center when released. Unlike retained Mouse Helm, a swipe fades instead of turning forever. |
| 2 | Mouse Yoke | Horizontal mouse rolls, vertical mouse pitches. Left/right arrows provide yaw; Q/E still roll. This changes which physical rotation the mouse controls, without auto-leveling. |
| 3 | Banked Turns | Horizontal mouse requests yaw and a bank into the turn, up to 40 degrees; releasing it levels roll when stabilization is on. Manual Q/E overrides bank correction. Unlike Drone Assist, turn input deliberately requests a nonzero bank. |
| 4 | Mouse Strafe | Mouse right/up requests right/up translation while the nose stays put. Hold the rebindable mouse clutch (grave accent by default) for ordinary pitch/yaw instead. W/S and all existing keyboard thrusters still work. |
| 5 | Flick Steps | A directional mouse gesture queues one 30-degree pitch or yaw turn, then requires a brief idle interval before another. Real thrusters complete the turn. This is quantized gesture control, not continuous target dragging. |
| 6 | Course Cast | Hold mouse clutch and drag a bounded heading preview; the hull does not chase that preview until the clutch is released. Releasing commits the course. Home cancels the target. This separates planning from physical turning. |

All six retain full local thrust, momentum, existing physical limits, V/F4/F12 cameras, Alt free-look,
Ctrl braking, and ordinary chair access/exit. The clutch never takes the weapon mouse buttons. Only
Banked Turns intentionally uses world-up for its explicit roll assist; the other new styles do not.
All comparison assists are local to that seat. A GUI, focus loss, seat change, or Lumen handoff clears
queued previews/gestures so closing a menu cannot commit an old course. The HUD names each behavior
and displays the clutch's actual binding. Original keys and capital mode remain intact.

## Implementation and acceptance

Reuse scenario staging/cleanup and boarding with a selected six-style set; never loop over all enum
values to populate set 1. Expand the chair property without renumbering 1–6. Keep pure bounded input
math in the client module. Frame-based mouse samples and per-tick decay must not change with rendering
FPS; accumulated target angles use raw relative events. Only existing FlightStick requests cross the
wire. No pose/velocity/force injection, altered hull stats, new boost, or vector-thruster shortcuts.

Tests must distinguish all six behaviors with the same input, exercise reset and invalid samples,
confirm exactly six equal hulls in each scenario, and confirm boarding/cleanup isolation. Real Minecraft
runs must record each new mouse response, camera/GUI behavior, braking, exit and server lease. Report
physical/subjective limitations honestly: a mouse controller cannot eliminate the real hull's inertia.
