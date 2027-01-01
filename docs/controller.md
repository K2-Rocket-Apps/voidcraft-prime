# Playing Voidcraft with a controller

Use a pad recognised by GLFW. Start with both sticks centred and the triggers released. The first input switches the controls and prompts. A keyboard or mouse action switches them back. Release the controls after reconnecting, changing screens or switching seats.

Open **Voidcraft → Controls → Controller settings**, or press View on the pause menu or wrist display. Settings are saved under `config/voidcraft-controller/<profile UUID>.properties`. Rebinding swaps two actions so a control stays available. The Tactical wheel and fire actions share the menu traversal bindings. Use the right stick to adjust a slider. A rumble strength of zero disables device output.

## Defaults

These labels use Xbox positions. The bottom face button is Cross on PlayStation and B on Switch. Layout changes the labels. The stick presets switch the physical axes.

| Context | Controls |
| --- | --- |
| On foot | Left stick moves, right stick looks. LT uses an item or enters a station, RT attacks. A jumps, B sneaks, X drops, Y opens inventory. Bumpers cycle the hotbar, LS sprints, RS changes camera. D-pad up opens chat, right swaps hands, down picks a block. Menu pauses. |
| Wrist display | View or D-pad left opens the guide. Select Ship Lab to inspect the hull underfoot. View cycles the physical, technical and cutaway views. Rotate with the right stick and zoom with the triggers. |
| Menus and stations | Move with the D-pad or left stick. A activates the highlighted control. B backs out. X uses the alternate action. Use the bumpers to step through controls outside Tactical. Hold A where the screen asks for a hold. |
| Text | Select a field or press LS. A types, X erases, Y shifts, B returns and Menu sends Enter. |
| Holograms | Right stick rotates and triggers zoom. Press RS to aim at a specific block, then move with the left stick and press A. Hold A to drag. B returns to focus navigation. |
| Tactical | Y opens Tablet and Menu opens Orders. The first controller visit lets each player choose Hold or Cruise. Hold LB and point the left stick for targets, torpedoes, Fleet and camera shortcuts. RB uses the current fire or hold command. In focus mode, hold X and press A on a gun to inspect individual mounts. |
| Command chair and Conn | Left stick pitches and yaws. Right stick strafes and rolls, or looks when configured. RT thrusts forward, LT reverses. Cruise integrates trigger pressure and retains the setting after release. RB climbs, LB descends. B stops, LS requests full forward thrust within the server throttle limit. |
| Seat combat | A fires the selected group, X requests torpedoes, Y selects the next target, RS changes chase view. D-pad up opens the drive panel, right requests shields on, down selects Systems, left opens Orders. Hold View and point for targeting and power. While the wheel is open, tap LB or RB to lower or raise the ship’s throttle limit in 10% steps. To stand, open Orders, point down and confirm with A. |
| Orders pages | Press D-pad left again to cycle Orders, Panels, Crew and Shield focus. Point the left stick, then press A to confirm or B to cancel. On any Orders page, hold RS for one second to give up control or tap RS to request it back. |
| Panels | Switch between Flight, Combat, Power, Sensors and Systems, change the exterior camera or its angle, or switch pilot mode. |
| Crew | Request Helm, Tactical, Engineering or Science, or return all claimed stations. Fighter pilots can also toggle stabilization and damping or recenter. |
| Shield focus | Select a shield face to raise its priority. The two zoom controls adjust the fighter chase view. |
| Helm console | Focus each 5% step on the throttle bar or a power pip and press A to set it. In VIEW the sticks and triggers select the same discrete manoeuvres as the keyboard shortcuts. A stops, Y returns to the panel and B leaves. For simultaneous analog axes use a chair. |
| Drive panel | Menu toggles the existing camera when it is available. LB and RB change angle, B returns to the bridge. |

Station actions use the same live controls and server validation as the keyboard and mouse. A control that opens a detail view still requires a second selection to issue the order. No new network channels or simulation state are added. The server sets red alert from ship events. The pad does not manufacture an alert or extra thrust.

## Output and compatibility

The game remains on Java 17. The output module links system calls with the final Foreign Function API when running on Java 22 or later. On Java 17 it uses the LWJGL call bridge already shipped by Minecraft. The input layer does not require native feedback. Device access can be refused by the operating system or another application. The backend skips ambiguous or unsupported hardware.

## Verification

Run `./gradlew :test --tests '*gamepad.*'` for the controller contracts. On Windows run `./verification/tactical-holo/playtest.ps1 -ControllerTour -Width 1280 -Height 720` for the isolated integrated-server tour. It creates a new Endeavour world, opens real stations and uses scripted samples after GLFW decoding. It places a Conn seat on the demo bridge, supplies window focus for the hidden flight test and checks lease and neutralisation. Screenshots and logs remain in its fresh run directory.

For physical acceptance, use `./verification/tactical-holo/playtest.ps1` without switches. Check reconnect while holding thrust, switch to keyboard and back, use a control from each station, and confirm rumble stops on pause and unplug. Check the lights and motors on each transport separately. A scripted run cannot verify those devices.
