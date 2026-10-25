# Valkyrien Space War public-reference research

Researched 2026-10-22. Original summaries only. No mod binaries, source, decompilation, or game assets inspected or copied; only public descriptions, release notes, and published gameplay screenshots. No VSW material is included as a game asset.

## Verified from primary documentation

Sources: [official Modrinth description](https://modrinth.com/mod/valkyrien-space-war), corroborated by [official CurseForge description](https://www.curseforge.com/minecraft/mc-mods/valkyrien-space-war). Public metadata is also available at [Modrinth project API](https://api.modrinth.com/v2/project/valkyrien-space-war).

- The flight computer exposes tuning parameters for ship handling.
- Its survival-mode thruster controller allocates nozzle angles and thrust automatically from player commands. The author describes a cascaded, constrained MIMO optimization system.
- Vector thrusters have configurable mounting angles, angular limits, maximum-thrust limits, and a manual override.
- These statements establish intended architecture, not exact equations, gains, controller frequencies, bindings, or pilot-input semantics.

Source: [0.6.13 release notes, 2025-09-16](https://modrinth.com/mod/valkyrien-space-war/version/0.6.13), independently mirrored on [CurseForge](https://www.curseforge.com/minecraft/mc-mods/valkyrien-space-war/files/7002093).

| Control / setting | Explicit documented behavior |
| --- | --- |
| Hold ALT, after control enabled | Releases mouse capture for free camera rotation. |
| Release ALT | Resets camera. |
| Shift + right-click Control Seat | Opens seat settings GUI. |
| Reset-camera setting | Optional camera reset when sitting down. |
| Configured camera angle | Applied when sitting or resetting; author gives pitch -30 degrees as an FPV example. |
| Auto Level in spaceship/starship mode | Attempts pitch=0 and roll=0, preserves current yaw, then switches itself off after leveling. Physical/default key is unspecified. |
| Airship mode | Automatically maintains level; includes its own tuning page. |
| Third-person camera | Skips structures connected through constraints to reduce obstruction by the ship. Exact camera-switch binding unspecified. |

Do not generalize the one-shot Auto Level feature into a claim that every mode always levels pitch/roll.

Source: [0.6.18 release notes, 2025-11-03](https://modrinth.com/mod/valkyrien-space-war/version/0.6.18).

- A separate “Fake Thrusters” type applies force at the center of mass by default; its thrust magnitude and flame size are configurable. This is distinct from asserting how ordinary vector thrusters apply forces.

Source: [0.6.15 release notes](https://modrinth.com/mod/valkyrien-space-war/version/0.6.15).

- Flight computer gains a built-in touchscreen.

## Public screenshot observations

The [official gallery](https://modrinth.com/mod/valkyrien-space-war/gallery) contains an author-published cockpit image with a central crosshair, rotated pitch ladder, and energy bars. It supports cockpit-attached attitude presentation, but a still cannot verify mouse mapping or damping behavior. The thruster-monitor screenshot shows a per-thruster list with differing horizontal status bars. Do not infer units or a particular control algorithm from the bars.

The gallery images were inspected as research references only; they are not included in the mod.

## Primary video: access blocker and timestamp status

Primary reference: [shao's video](https://www.youtube.com/watch?v=Vg0fsDRmbBE), officially embedded by the Modrinth description.

The public search result for the uploader’s video description lists chapter pointers: [1:32 thruster algorithm](https://www.youtube.com/watch?v=Vg0fsDRmbBE&t=92s), [4:32 Control System](https://www.youtube.com/watch?v=Vg0fsDRmbBE&t=272s), [5:38 flight demo](https://www.youtube.com/watch?v=Vg0fsDRmbBE&t=338s), [6:51 HUD](https://www.youtube.com/watch?v=Vg0fsDRmbBE&t=411s). These are navigation pointers, **not footage observations verified in this research**.

No timestamp-specific behavior could be verified: web fetch of YouTube was throttled; direct YouTube/yt-dlp access received proxy HTTP 403. The public youtube-nocookie embed HTML was accessible, but its normal player endpoint returned `PLAYABILITY_ERROR_CODE_EMBEDDER_IDENTITY_DENIED` (152-18). No authentication bypass attempted. No browser tool was available after tool discovery. The uploader's Bilibili video [BV1YjYLzYELw](https://www.bilibili.com/video/BV1YjYLzYELw/) also returned HTTP 412. TubeAlfred calls were not retried because the connector reported zero credits.

## Unknown; do not advertise as VSW defaults

- Exact movement, thrust, roll, brake, flight-enable, stabilization-toggle, or camera-switch keys.
- Whether mouse steering is raw-delta angular rate, virtual joystick deflection, or orientation-target control; axis mapping/inversion, centering, deadzone and sensitivity.
- Whether neutral input damps angular velocity, maintains attitude, brakes linear motion, or preserves drift in each flight mode.
- Mode names or semantics beyond documented spaceship/starship and airship behavior; exact numerical tuning values.
- Third-person camera orbit/zoom details and HUD symbol semantics.

## Implication for an original Halcyon fighter

An original pilot-intent → tunable stabilization/control → available-thrust allocation design is consistent with the public reference. This is design inference, not evidence of VSW internals. Choose and document Halcyon's own bindings, mouse target semantics, braking/drift behavior, camera controls, and physical limits. Do not claim matching VSW feel or bindings until actual footage or gameplay has been inspected.
