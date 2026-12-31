# Tactical playtest on Windows

Run from the repository root with a Java 17 JDK. Keep this Gradle invocation separate from other builds.

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\verification\tactical-holo\playtest.ps1
```

The launcher creates a fresh `run/tactical-<id>/` with its own options, single-player world and screenshots.
The extra Fabric client entrypoint runs only on this launcher's classpath. The normal bootstrap, worlds and
screenshots stay intact. The console prints the directory before starting Minecraft. Look for
`TACTICALTEST READY` in its `logs/latest.log` or open `tactical-ready.txt` there.

Wait for the seated view. The launcher right-clicks the Endeavour's Tactical console and selects the
disclosed contact near Strake's berth. If it cannot earn DEEP and LOCKED there, it switches to the forward
gunship. The handover requires a server-reported DEEP solution and matching LOCKED contact.
The fleet remains staged so you can look around. Screenshots come from Minecraft.
At handover the launcher centers the interactive window on the primary monitor,
requests focus and logs its position. Smoke launches skip this step.
If setup fails, look for `TACTICALTEST FAILED` and the preceding phase in the client log.

To exercise whole-ship Disable, set `VOIDCRAFT_TACTICAL_RANGE`,
`VOIDCRAFT_TACTICAL_ENDURANCE` and `VOIDCRAFT_TACTICAL_DISABLE` to `1` for a
`-Smoke` launch. The test clicks SHIP, waits for a confirmed non-destructive
whole-ship solution, then presses Space once. After 80 ticks the test operator
presses Space again every 40 ticks for up to 9,600 ticks, stopping on a
confirmed loss of combat capability. Each press requests at most one bank
salvo. The test fails if it sees more distinct replies than presses.
The normal client has no repeat timer. Check the focus and sustain lines in the
log for the selected cell, actual hits and stop reason. Leave framebuffer capture
off for this long test unless you intend to record only the first 3,600 frames.
After the stop the tour captures MAP, GUNS, SHIELDS, CAMERA and FLEET before returning to TARGET.

Set `VOIDCRAFT_TACTICAL_WAVES` to `1` in a separate smoke launch to spend
70 client ticks each on GUNS and SHIELDS before surveying Strake. Read
`TACTICALTEST wave=` for the newest ship-local bearing, timestamp and count.
Compare `incoming-guns.png` and `incoming-shields.png`. A hit that spans both
pages must keep the same timestamp. The ship keeps turning during these
extra seven seconds, so exclude this option from the usual six-page tour.
The post-Disable tour logs impact bearings on both pages as well.

For a repeatable CAMERA comparison, also set `VOIDCRAFT_TACTICAL_CAMERA_DRAG` to
`1` for the Disable run. The harness captures `camera-auto.png` after 16 ticks
on CAMERA and drags from (410, 414) to (506, 414) in a 1600 by 900 viewport.
Repeat the drag in the demo. Compare both views after about 1.5 seconds using
`disabled-5.png`. The shot log includes the requested yaw and pitch in radians.
The client still limits the optical viewpoint to its own ship's chase orbit.

For the interactive INFO check use the default 1600 by 900 viewport with
`VOIDCRAFT_TACTICAL_RANGE` and `VOIDCRAFT_TACTICAL_INFO` both set to `1`.
Launch without `-Smoke`. Once the escort is locked the harness clicks the
Tactical readout bar at (61, 384), then INFO at (49, 740), the close key
at (850, 167) and the cut slider at (954, 432). After a five pixel drag
downwards it clicks VIEW at (220, 740), verifies the restored cut and
unfolds the readout. Compare `folded.png`, `info.png`, `early-cut.png`
and `restored-view.png` with the same sequence in the bridge demo.

Use both clocks in the folded readout log when comparing the hologram.
`buildMs` times the turn from the pick. `tableMs` times the ship's
vertical motion from the first Tactical draw. Wait to click the demo
contact until its simulation time matches `(tableMs - buildMs) / 1000`
modulo the hover period of `2 * pi / 0.8` seconds. Then take each demo
frame at the corresponding `buildMs` after the click. Compare yaw,
pitch and lift before assessing the cut. Use `info-closed.png` as the
last uncut control. `slice` reports the eased fraction at draw time.

Each area only lights up if the current report has a matching subsystem
marker. Its clock is the age of the observation containing that position.
The sensor channel does not include a separate timestamp for each area.

The smoke recorder queues three pixel buffers. Each timing row belongs to
the rendered frame submitted at that moment. The harness writes the oldest
frame first, restores the previous pack binding and drains the remaining
frames on completion. At 1600 by 900 check that the raw file has 5,760,000
bytes for each data row of `frames.tsv`. Compare the last FLEET sample
against the final page screenshot before removing the raw capture.

Set `VOIDCRAFT_TACTICAL_CARD` to `1` during the Disable smoke test to expand
and collapse the contact card. Click at (176, 202) in the 1600 by 900 demo
around four seconds into the volley. Click again about two seconds later.
Compare `assessment-open.png` and `assessment-closed.png` and align the movies
on the first frame where the plus changes to a minus and back. The card can
show different damage because the two engagements resolve independently.

The smoke log records changes to Strake's sensor tier, source, age limit
and shield fields as `TACTICALTEST reading=`. Add the server age and the
number of client ticks held. Beyond 40 ticks the desk must clear the
facing mark and switch state, even if a bank still appears in the report.
Check that the row below the charge bar stays put. A confirmed impact
can identify the last hit separately from the missing facing.

For draw timings, set `VOIDCRAFT_TACTICAL_TIMING` to `1` and
`VOIDCRAFT_TACTICAL_CAPTURE` to `0` before launching. The harness writes
`render-times.tsv` in the run directory at the end of the tour. Compare elapsed
time between consecutive screen draws within the same phase and page. This
measures client frame intervals, including stalls. It does not measure server TPS.
Enabling capture adds framebuffer readback and disk I/O to the measurement.

The same run also writes `frame-cost.tsv`. Join its zero-based frame number
to the data rows of `render-times.tsv`, which cover every draw. Video samples
have their own numbering. `drawNanos` measures the screen render callbacks.
`captureNanos` measures the following flush and sample call, including any
readback and write for an earlier frame. To explain a long interval ending
at draw N, compare the draw time for N and the capture time for N minus one.
The remainder includes the engine, tick work and time waiting for presentation.
These are elapsed CPU-side intervals. GPU work can finish asynchronously.

In the reveal phase, `pickNanos` is elapsed time from the contact pick to
the end of each screen draw. Match that to the demo's pointer event and
record the demo's draw time alongside it. Yaw and pitch use radians. Zoom
is the focal length divided by the table's base focal length. Resolution
is the longest side of the disclosed grid, or zero during projector warmup.
Blank projection fields mean there was no measured reveal camera that frame.

The standard POWER tour uses one Space press and checks for a real firing
reply with no second salvo. The separate ENGAGE step checks the game's
automatic engagement command and its HOLD control.

To compare the same camera turn as the demo, set
`$env:VOIDCRAFT_TACTICAL_ORBIT = "1"` for a POWER `-Smoke` run. Immediately
after the locked screenshot the launcher drags from (880, 210) to (600, 258)
at 1600 by 900, releases in the same tick and captures `observer.png` after
27 ticks. Coordinates scale with the viewport. Check that the table settles,
the ship does not continue turning and YOU appears on the reported shield
sector if it is horizontal and inside the table margins. Leave this option
unset for the unrotated tour.

For a comparison with an intact target, use
`$env:VOIDCRAFT_TACTICAL_EARLY_CUT = "1"` instead of the orbit option.
The POWER smoke run drags CUT down, restores it and then selects POWER.
Check `early-cut.png` and `early-restored.png` before comparing the later
`07-cut.png` and `08-restored.png` after the volley. The amber glow should
follow exposed blocks. A disclosed raised shield should remain visible
while the hull is open. A disabled target may already have lost its shield.

For a short live-fire run that closes the game automatically, use the command below. Width and height also work
in interactive mode.

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\verification\tactical-holo\playtest.ps1 -Smoke -Width 1280 -Height 720
```

For the five-contact formation set `$env:VOIDCRAFT_TACTICAL_RANGE = "1"` in the launching shell.
The scenario is `tactical-range`. The flagship has a forward-facing supercapital phaser on each
side mount. Strake crosses their firing lanes about 350 m ahead.
The gunship sits off the port beam to keep the firing lane and the scan clear.
Strake's pilot orders lateral thrust on first impact and brakes after the crossing. Escort has a
working search array and an outside Tactical console. The outer cruiser uses Horizon's four-deck
hull about 718 m to starboard. The second corvette sits off the starboard quarter, inside the
forward search cone. Use `/voidcraftdev scenario tactical-range start` to start the staged battle manually.

The single-seat range launcher selects the two distant returns before Strake. It waits for the
current observer's permitted hull on each return, then moves on even if no shape was disclosed.
Check the `TACTICALTEST chart=` lines at lock and on FLEET. A resolution of zero means the client
could not show a shell. No designations are made on behalf of a second crew member.
Recordings log focus changes and confirmed combat loss in seconds from their first frame.

### Two-player FLEET check

Use a free local port above 1023. In the first PowerShell window set the following variables and run the
smoke launcher. Wait for `FLEETTEST listening on loopback` in that run's log.

```powershell
$env:VOIDCRAFT_TACTICAL_RANGE = "1"
$env:VOIDCRAFT_TACTICAL_PORT = "57135"
$env:VOIDCRAFT_TACTICAL_PAIR = "host"
.\verification\tactical-holo\playtest.ps1 -Smoke -Width 1280 -Height 720
```

In a second shell repeat those commands with `"wing"` in place of `"host"`. Use the same port.
This test uses offline development accounts on a disposable integrated server bound to 127.0.0.1.
Run it only on a trusted workstation. The first client commissions FleetWing on Escort by UUID.
Both players must open real Tactical seats. Look for `fleet-invite.png` and `fleet-focus.png` in
the second client's screenshots and `fleet-confirmed.png` in both. The wing leaves the link after five
seconds. Both desks must keep their own designation and capture `fleet-unlinked.png` before quitting.
Use a new shell without those environment variables for a single-client test.

### Single-player live fire

Smoke starts the battle and waits for a deep scan of Strake. It changes contact and reacquires Strake.
Each `build-<frame>-<ms>.png` shows elapsed assembly time, including up to 250 ms of selection latency
once the scanned mesh arrives. Check the camera swing, ring, staggered blocks, scan plane and shield
closure against the demo. The range run keeps Strake selected for the fight. The closer engagement
uses the forward gunship.

It waits for DEEP and LOCKED, clicks the POWER group in SYSTEM, waits for the server to acknowledge
POWER, and presses Space. A pass requires a server salvo with at least one mount fired and four nonempty
Minecraft screenshots, followed by captures of MAP, GUNS, SHIELDS, CAMERA and FLEET named
`page-2.png` through `page-6.png`. The smoke client hides its window before creating the world.
The readiness file includes both fired and hit counts. A shot can miss.

## Board and fight

The Endeavour faces USS Strake and three hostile corvettes. The scenario builds the real Strake blueprint
with its six reactors at the sandbox power cap. Strake is a stationary target off the starboard bow.
The console can only show details in the observer's sensor report.
Corvette 1 lies straight ahead, 70 m off the bow aim point.
The torpedo boat lies 150 m off the starboard bow and the third gunship 58 m off the port beam. The hostile
Capital is a capital-grade Endeavour refit. Its pilot starts a cross-range patrol and Science activates its
decoy launcher on battle start. The smaller Escort is on your team. Decoy returns depend on actual sensing.

Your ship has a search array, survey array, fire-control array and structural scanner. One upgraded reactor
covers the extra 490 W. Both torpedo magazines feed the forward launcher. The standard shield bank charges
before boarding. Operations has a light tractor, and the transporter alcove has a pad and an emitter.

| Control | Action |
|---|---|
| 1 to 6 | Target, map, guns, shields, camera, fleet |
| T / R | Designate next contact / release |
| POWER tab | Choose the power group on a sufficiently scanned target |
| Shift+4 | Select the power group from Target |
| Space / G | Fire bearing banks / torpedo salvo |
| E | Toggle Engage All |
| H then CLASSIC | Open the previous Tactical screen |
| J / O | Open the local page selector or order list |
| F / I / Y | Full view, camera or return to TARGET |
| Esc | Close the current panel or leave the console and release the seat |

To start hostile fire in an interactive run, press Esc and enter
`/voidcraftdev scenario tactical-range start` for the five-contact formation or
`/voidcraftdev scenario tactical start` for the close engagement.
Right-click the same console on the forward right of the bridge and select a contact. A newly acquired seat
may need its own scan and lock. In the close engagement, use the forward gunship for beams.
A close shot can reach the hull before a torpedo arms, so use the farther torpedo boat for guided rounds.

## Operator commands

These commands need development commands enabled and operator permission. Substitute the decimal ship ID
from scenario status for `<ship>`. An observer's contact number and a ship ID are different identifiers.
Leaving Tactical can retire its observer. Use another operator for a live inspection of a seated player.

| Command | What to check |
|---|---|
| `/voidcraftdev scenario tactical` | Stage a fresh engagement in an empty arena |
| `/voidcraftdev scenario tactical status` | Check stage, setup progress, ships and crew |
| `/voidcraftdev scenario tactical start` | Start the patrol, decoys and incoming fire |
| `/voidcraftdev scenario tactical stop` | Remove the ships and pads and release the crew, sides and claims |
| `/voidcraftdev ship list` | Resolve live ship IDs |
| `/voidcraftdev inspect sensors <ship>` | Read array classes, modes and supply |
| `/voidcraftdev inspect survey <ship>` | Read the space survey log, which is separate from contact analysis |
| `/voidcraftdev inspect scan <ship>` | Check scan tier, observed tier and held ticks for each live seat contact |
| `/voidcraftdev inspect targetset <ship>` | Check live designation, groups, explicit parts, network version and tracks |
| `/voidcraftdev inspect lock <ship>` | Check lock state, quality and cause |
| `/voidcraftdev inspect combat <ship>` | Read engagement phase, orders and leases |
| `/voidcraftdev inspect station <ship>` | Find station ownership and control state |
| `/voidcraftdev inspect power <ship>` | Check load, supply and isolation |
| `/voidcraftdev inspect component <ship>` | Find component IDs before testing damage or power interruption |
| `/voidcraftdev power breaker <ship> <component> false` | Open a breaker. Repeat with `true` to close it |
| `/voidcraftdev inspect shield <ship>` | Compare charged faces with faces hit in combat |
| `/voidcraftdev inspect tractor <ship>` | Check emitter reach and beam state |
| `/voidcraftdev inspect transporter <ship>` | Check installation and beam readiness |

To reset in the same world, stop the scenario, wait for cleanup and run `/voidcraftdev scenario tactical`
again. Right-click Tactical after boarding. The launcher's automation runs only once. Rerun the launcher
to start over in a fresh world.

## Checks to try by hand

* Cycle off Corvette 1. Compare a shallow contact with the fully scanned forward hull. Check whether
  choosing POWER is refused when the new contact lacks disclosed parts.
* Pick a part and switch targets. Check that the earlier selection cannot fire against the new hull.
  Leave the console and re-enter to check the lease and designation.
* Start the battle and follow the moving Capital. Watch for a lost or degraded lock and for newly
  discovered parts. Compare the current selection and the next bank result.
* Check Escort identification before considering any engagement. Observe what the server refuses.
* Open a breaker feeding a sensor, verify the actual loss of supply, and restore it. Keep the shield,
  damage and targeting readouts visible when comparing the effects.

## Bridge Tactical verification on December 29, 2026

The staged fleet previously lost lock about every 410 ticks. The sweep now accepts fresh DEEP
observations even when their position estimate is less precise than the previous one. The scenario regression
holds the same bearing through another 450 ticks. On the rebuilt console at `194f6a45f`, the server
logged acquisition at 01:54:02 and no loss through 01:55:05 in the staged fleet.

Four combat runs reached DEEP and LOCKED, selected POWER through the screen and fired twice with
one hit each. The last run on `1d2425d0c` recorded quality 1000. The page tour kept the designation
and lock across all six screens. The client captured the rendered game, including the live camera.
The GUNS capture can catch the shield still closing during the entrance animation.

For a visual check, place the demo and game captures next to each other at 1600 by 900. Compare
TARGET after a deep scan, then MAP, GUNS, SHIELDS, CAMERA and FLEET in order. Also compare POWER
before firing. The demo navigation above the console belongs to the web page. Keep the private
demo and the comparison images local.

The camera shows the actual test range. Contacts use the identity, hull and system data disclosed
to the seat. A missing reading stays unknown. This early run predates the two-crew FLEET controls.
The comparison does not establish identical
timing or audio, multiplayer behavior or the performance of a capital ship.

## Earlier Tactical verification before the rebuild

All three runs used Minecraft 1.20.1 with Fabric in separate development directories. The smoke runs
started combat and closed automatically. The interactive run left the player in the staged fleet.

| Code | Input | Server result | Visual check |
|---|---|---|---|
| `12a54b6a5` | T, Space | DEEP, quality 1000, LOCKED, two fired, two hits | Failed. Black overlay obscured the display. |
| `747fa0190` | T, POWER, Space | DEEP, quality 1000, LOCKED, POWER acknowledged, two fired, one hit | Hull, network markers and controls visible after restoring alpha blending. |
| `8eab0d040` | T, then hand over | Ship 6, contact 1, DEEP, quality 1000, LOCKED, five contacts | Six tabs, ten scanned parts, six charged faces and the hull visible on TARGET. |

The reported shot counts belong to the earlier smoke runs. The last run stopped automating input at
lock so the player could choose the first shot. The expanded power member list still needs a hands-on
check. The three runs do not cover multiplayer, all six pages in use, sustained combat, shader packs,
large-ship performance or completion of a whole-ship order. Keep those checks open.

For reproduction, use the launch commands at the top of this guide. Check the server values in
`tactical-ready.txt`, then view `02-locked.png` and, in smoke mode, `03-power.png` and `04-salvo.png`.
The generated directories and screenshots stay local.
