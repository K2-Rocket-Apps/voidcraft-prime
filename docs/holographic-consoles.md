# Holographic bridge consoles

Every bridge console is drawn as projected light: Helm, Tactical, Science, Engineering, Damage Control, the
Captain's Master Systems Display, the external viewport, the main viewscreen console and its full view, and
the hangar, turbolift and scenario-picker panels. The look is a cool-cyan hologram over dark glass, like a
heads-up display. It is **not** LCARS.

The visual language is one class, `HoloChrome` (in `voidcraft-adapter-fabric-client`, package `...client.bridge`).
Each console draws through it, mostly by way of `ConsoleChrome`, so a console that already called
`ConsoleChrome.panel`, `ConsoleChrome.bar` or `ConsoleChrome.text(HEADING, ...)` got the new look without
changing that call.

| Piece | What it draws | Used by |
|---|---|---|
| `HoloChrome.panel` | Tinted glass with chamfered corners, light thrown outside the frame, a faint 12 px grid, scanlines, a header band that fades out under the title, a scan sweep running down the glass, a chamfered frame with bright corner brackets, ticks along the bottom edge and a rail on each side. An `opaque` variant is for the Captain's display, which covers most of the screen. | every console, through `ConsoleChrome.panel` |
| `HoloChrome.card` | A darker card inside a panel: a thin chamfered frame, bright corner ticks and an optional label tab. | Damage Control's sections and tiles, Science's two sections, the Captain's mode card, the scenario picker's cards |
| `HoloChrome.bar` | A segmented light bar: dim cells for the track, lit cells for the fill, a glow line over the lit part and a hot cap where it ends. | `ConsoleChrome.bar`, Helm's bars (`HelmConsolePanel.Surface.bar`), Damage Control's severity gauges |
| `HoloChrome.ring` | A ring gauge drawn as light (additive): a track, the filled arc from twelve o'clock, ticks every tenth and a hot cap. | Engineering's heat and coolant |
| `HoloChrome.pip` | One lit or dark power pip. | Helm's power distribution (`HelmConsolePanel.Surface.pip`) |
| `HoloChrome.key` | A console key: glass that brightens on hover or focus, cut top-left and bottom-right corners, a lit edge, and a grey, unlit key when it cannot be pressed. | `HoloButton` and `ConsoleButton`, so every console key |
| `HoloChrome.pill` | A status tag whose colour carries its state. | Engineering's alarm, network and ship-condition lines |
| `HoloChrome.glowText` | Text with a soft halo of its own colour. | every console heading, through `ConsoleChrome.text(HEADING, ...)` |
| `HoloChrome.radar` | A small radar glyph with a turning beam. It is dressing and shows no data. | Science's header |

`HoloButton` is a vanilla `Button` drawn by `HoloChrome.key`, keyboard included. `ConsoleButton`, the key that
sends a command to the ship, extends it and is still closed to Space and Enter. Each takes an optional accent
hue (`.accent(0xRRGGBB)`). The console palette (`ConsolePalette`) moved to the same cyan family; a state colour
(nominal, warning, critical, selected and the rest) still comes from `ConsolePalette.stateArgb` and the viewer's
colour-safe setting, as before.

## What each console gained beyond the shared look

- **Damage Control** is a dashboard: four count tiles (open tasks, hull breaches, doors that have acted, intact
  equipment that is offline) lit in their state's colour while they are not zero, then a card each for the tasks,
  breaches, doors and offline equipment. Each task carries its severity as a gauge beside it (banded at 34 % and
  67 %). It is wider (340 px) and shows seven task rows rather than eight.
- **Engineering** shows the reactor's heat and coolant as ring gauges with their percentage in the middle (heat
  banded by severity, with the colour-safe cue word beside its name), its output and target as read-outs beside
  them, and its alarm, network and ship condition as lit status pills.
- **Science** has its arrays and its contacts on two cards, and a radar glyph in its header.

- **Operations** ([ADR-0119](decisions/0119-operations-console.md)) is the tractor beams' own console, in amber,
  with its own physical monitor. **Tactical** lost its Tractor page and its one view selector: its pages (Combat,
  Plot, Banks) are tabs at the right end of the alert band, chosen with a click or the number keys 1 to 3.

## Accessibility

- **Reduced motion** stops the scan sweep and the radar beam. Nothing in the look flashes. The critical-alert
  frame pulse is the one it always was (`BridgeAccessibleEffects`) and still holds steady for reduced flash.
- **Colour-safe** viewers keep every non-colour cue they had: a bar or ring not reading nominal names its state
  in words beside its label, and every count tile carries its name.
- No reading moved off its translation key; `ConsoleScreenLiteralsTest` still holds the same files to that rule.

## Live check

`verification/holo-consoles/capture.sh` runs a real development client under Xvfb and films it. It types
`/voidcraftdev space go`, then `/voidcraftdev ship spawn endeavour` out in `voidcraft:space`, photographs her,
opens every bridge console (and photographs each with the pointer over its first key), cuts two holes in her hull
with `/fill` so Damage Control, Engineering and the Captain's display have work, and flies her forward from the
Helm. See its README for the checks and the runs.

## Adding a console with a target table

Start with [Tactical](tactical-console.md) and the [playtest guide](../verification/tactical-holo/PLAYTEST.md).
The Fabric client code lives in `dev.voidcraft.adapter.fabric.client.bridge`.

1. Define the station role, lease and command handlers first. Test a denied observer and a revoked
   lease. Use the station's own readout. The Tactical contact list belongs to its observer.
2. Gather the current readout once per frame. See `TacticalHoloScreen.gather` and `TacticalHoloFrame`
   for the separation between input state, disclosed facts and render state. Clear selection when
   the contact or seat changes. Preserve an unavailable reading as unavailable.
3. Compute boxes with `HoloLayout.of` using the window dimensions and GUI scale. Place a model in
   `hero()`, controls in `beside()` and common actions in `commands()`. Use each box for drawing
   and hit testing. Keep a single command path for the mouse and keyboard. `TargetDesk` shows how
   to attach an action, an enabled flag and a selected flag to the same key.
4. Draw the glass and line work with `HoloPen` and `HoloDraw`. Restore normal alpha blending before
   drawing text or overlays. Test on a light background and a dark one. An opaque black panel can
   hide a working 3D view even when the server reports a lock.
5. For custom effects, `BridgePrograms` loads `bridge_<name>` from
   `assets/voidcraft/shaders/core`. Supply the JSON, vertex shader and fragment shader together.
   The Tactical binding supplies the table geometry and time in `Desk`, and pixel scale and motion
   settings in `Style`. Its frame type is Tactical-specific. For another station, factor shared
   drawing inputs out of that binding and keep the station's data separate. Preserve the vanilla
   position/colour fallback. Test reduced motion, resource reload and a missing program.
6. Put player-facing strings under the station's language prefix. Exercise the smallest supported
   window, keyboard focus, overlapping controls and leaving the seat. Verify the command on the
   server and inspect the captured frame. A highlighted control alone cannot establish success.
