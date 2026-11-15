# Halcyon fighter flight (ADR-0140)

Run `scripts/halcyon-fighter-flight-smoke.sh` with JDK 17, Xvfb, libX11 and libXtst.
Reserve the shared Gradle slot for the complete run. It uses two real development
clients on separate Xvfb displays (`:92` pilot, `:91` witness), software rendering,
and a dedicated server in a fresh `voidcraft-halcyon-fighter-flight` world.
Each game has a 1 GiB heap; the runtime Gradle launchers have 512 MiB. Clients
are capped at 15 FPS with one llvmpipe worker so three games fit the 8 GiB,
two-CPU verification container. These limits are harness settings only.
`FIGHTER_FLIGHT_OUT`, `FIGHTER_PILOT_DISPLAY` and `FIGHTER_WITNESS_DISPLAY` override
the report directory and displays. The usual development `run/server.properties`
and EULA files are written, as in the other repository smokes.

The temporary `FighterPilot.java.txt` is copied into the client adapter only for
the run. The initializer's exact original bytes are restored on exit. It boards
the production Halcyon seat by the normal right-click path, records camera and
ship transforms after rendering, and takes screenshots. Fighter keyboard input
uses XTest OS events, so GLFW's physical-key polling receives actual key state.
No force, angular velocity, linear velocity or ship pose is injected.

Mouse coverage has two explicitly distinct inputs. XTest relative motion covers
the operating-system mouse path with Minecraft raw mouse input disabled for this
XTest run. Precise `Entity.turn` calls, labelled
`boundary-mouse` in the log, exercise the production player-turn mixin at known
values after Minecraft's sensitivity processing. They do not establish anything
about raw-input hardware or Minecraft's sensitivity calculation.
The OS mouse beat records XTest acceptance, X pointer positions, Minecraft mouse capture and the GLFW
cursor mode. It runs near the start, so an input failure is visible before the remaining flight beats.

`judge.py` reads the server's flight inspections and retained client render
observations. Missing evidence fails. It checks all six translation directions,
roll and mouse pitch/yaw in both directions, physical response and physics-frame
application, centered releases, free-look/menu/focus neutrality, actual rendered
camera quaternion agreement, physical braking, lease release/retake, powered and
dead-plant exits, first-person seat/free-look reset, UI-equivalent H rebinding,
vanilla W movement and E inventory after exit, and a second client's view of the
moving hull and seated pilot. The final mode beats hold W across fighter-to-capital
selection, require neutral until release, then verify a fresh W still pitches in
capital mode. Observation labels end before the following action begins.
A separate labelled protocol probe sends one fighter packet and then a typed Lumen
`autopilot_order {"mode":"hold"}` request. After the old ten-tick deadline, the
server must still report HOLD. This verifies command handoff, uses no external
model, and is distinct from the physical-key movement measurements.
Both clients connect over TCP; the witness never receives a flight lease.

Coverage revision 2 also checks the actual retained chair camera image, F4 exterior FPV with HUD and
the rider still mounted, each F12 camera position while W remains held, FPV free-look, a physical
full pitch loop through inversion, rotational braking after release, and F4's return to the chair.
The local image has no bridge viewer key: diagnostics read its own completed pose. Each angle gets
a separate acceleration/braking window rather than an unbounded continuous burn across all five.

`evidence/baseline-r7/` retains the earlier 108/108 passing baseline, including real OS mouse movement.
It predates the revised handling and exterior camera coverage. Reproduce its judgement with
`python3 verification/halcyon-fighter-flight/judge.py verification/halcyon-fighter-flight/evidence/baseline-r7`.
It must not be presented as qualification of coverage revision 2.

Reports go to `build/reports/halcyon-fighter-flight/`: `server.log`, `pilot.log`,
`witness.log`, compilation and Xvfb logs, `evidence.json`, and `summary.txt`.
Screenshots are copied to the report's `screenshots/Pilot/` and `screenshots/Witness/`
directories and remain in each client's game directory as well.
The run measures behavior under software rendering; it does not claim reference
hardware performance, physical mouse hardware coverage, or external footage.

Coverage revision 3 follows the owner's Mode #2 contract: C-down, X dampeners (including very short
physical taps), Ctrl brake and Backslash exit. It checks diagonal motion, turning while coasting,
linear damping restoration, Shift held beyond the server sneak deadline without ejecting the pilot,
and mouse release for GUIs. Before the flight it uses the Conn's actual target/weapon/shield/power
keys, including OS left/right mouse clicks, and checks the server's lock, fire results and power pips.
The dead-plant destruction includes all four current reactors plus storage.

Coverage revision 4 adds a labelled keyboard-boundary regression: open a GUI, press/release X and
close it before the next flight tick. This must not queue a dampener toggle. This probe is explicitly
not an OS-keyboard test; the separate XTest checks still cover physical input. Re-entry after walking
and inventory use requires the real server mount, with at most three ordinary chair uses and every
result retained. A predicted client `SUCCESS` alone never qualifies as a successful re-entry.
Another labelled press/release boundary probe exercises F10 from capital mode, ensuring that a
brief profile-switch press survives even when fighter control is currently inactive.
