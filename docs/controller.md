# Playing Voidcraft with a controller

Use a pad recognised by GLFW. Start with both sticks centred and the triggers released. The first input switches the controls and prompts. A keyboard press, or a mouse that is really moved, switches them back; a nudged desk does not.

The view and the menu cursor move in every drawn frame, not in the 20 game ticks a second. What was pressed between two ticks is never lost. What the game does in its ticks, such as jumping, firing and flying, is still decided once a tick, so a pad gives no more than a keyboard does.

Open **Voidcraft → Controls → Controller settings**, press View on the pause menu or wrist display, or pick Controller on a wheel. Settings are saved under `config/voidcraft-controller/<profile UUID>.properties`. The five pages are:

| Page | Holds |
| --- | --- |
| Buttons | Every binding, by place. Pointing at a row lights that button on the picture. A new binding swaps two actions, so a control stays available. |
| Sticks | Dead zone, rim, strength, curve, inversion and source of each axis, next to both sticks as they are now and as the game takes them. |
| Camera | Degrees a second across and up, smoothing, the faster turn at a full push, inversion, and what the right stick does in a seat. |
| Feel | Button pictures, rumble, cursor speed, throttle, sneak, stick presets and a reset. |
| Wheel | What each of the 24 places of the command wheel holds: any key of the game or of a mod, or the pad's own commands. |

Use the right stick to adjust a slider. A rumble strength of zero disables device output.

## Defaults

These labels use Xbox positions. The bottom face button is Cross on PlayStation and B on Switch. Layout changes the pictures, which are characters of the game's font (U+E900 on, a row of 17 for each layout), so every prompt shows the real button.

| Context | Controls |
| --- | --- |
| On foot | Left stick moves, right stick looks. A click of LS runs until the stick is let go. LT uses an item or enters a station, RT attacks. A jumps, B sneaks. X drops one, held it drops the stack. Y opens inventory. Bumpers cycle the hotbar and repeat while held. RS changes camera. D-pad up opens chat, right swaps hands, down picks a block, left opens the command wheel. View opens the wrist display, Menu pauses. |
| Command wheel | Hold D-pad left, point the right stick, let go. The left stick goes on walking. A tap keeps the wheel open: A chooses, B closes. Bumpers turn its pages. Push to talk stays down until the next button. |
| Wrist display | What every button does here, by the player's own bindings, and Ship Lab to inspect the hull underfoot. Bumpers change the page. Rotate the hull with the right stick and zoom with the triggers. |
| Menus and stations | The left stick moves a cursor that slows down over controls, the D-pad jumps from control to control. A selects, B backs out, X is the other click. Bumpers change tabs and pages, triggers the pages inside them. The right stick scrolls, turns holograms and slides sliders. Hold A where the screen asks for a hold. |
| Inventory | Y moves a stack at once. Bumpers change the creative tabs. |
| Text | Select a field or press LS. A types, X erases, Y is a space, LS shifts, RT shows signs, the bumpers move in the text, Menu sends Enter, B closes the keyboard. |
| Holograms | Right stick rotates and triggers zoom. Press RS to aim at a specific block, then press A. Hold A to drag. |
| Tactical | Y opens Tablet and Menu opens Orders. The first controller visit lets each player choose Hold or Cruise. Hold LB and point a stick for targets, torpedoes, Fleet and camera shortcuts. RB uses the current fire or hold command. |
| Command chair and Conn | Left stick pitches and yaws. Right stick strafes and rolls, or looks when configured. RT thrusts forward, LT reverses. Cruise integrates trigger pressure and retains the setting after release. RB climbs, LB descends. B stops, LS requests full forward thrust within the server throttle limit. |
| Seat combat | A fires the selected group, X requests torpedoes, Y selects the next target, RS changes chase view. D-pad up opens the drive panel, right requests shields on, down selects Systems, left opens Orders. Hold View and point for targeting and power. While the wheel is open, tap LB or RB to lower or raise the ship’s throttle limit in 10% steps. To stand, open Orders, point down and confirm with A. |
| Orders pages | Press D-pad left again to cycle Orders, Panels, Crew, Shield focus and the pages of the command wheel. Point a stick, then press A to confirm or B to cancel. On any Orders page, hold RS for one second to give up control or tap RS to request it back. |
| Panels | Switch between Flight, Combat, Power, Sensors and Systems, change the exterior camera or its angle, or switch pilot mode. |
| Crew | Request Helm, Tactical, Engineering or Science, or return all claimed stations. Fighter pilots can also toggle stabilization and damping or recenter. |
| Shield focus | Select a shield face to raise its priority. The two zoom controls adjust the fighter chase view. |
| Helm console | Put the cursor on the throttle bar or a power pip and press A to set it. In VIEW the sticks and triggers select the same discrete manoeuvres as the keyboard shortcuts. A stops, Y returns to the panel and B leaves. For simultaneous analog axes use a chair. |
| Drive panel | Menu toggles the existing camera when it is available. LB and RB change angle, B returns to the bridge. |

Station actions use the same live controls and server validation as the keyboard and mouse. A control that opens a detail view still requires a second selection to issue the order. No new network channels or simulation state are added. The server sets red alert from ship events. The pad does not manufacture an alert or extra thrust.

## Look

The wheels, cursor, frames, panels, the picture of the pad and the stick view are drawn by their own shaders, `pad_*.fsh` under `assets/voidcraft/shaders/core`, one quad each. The pictures of buttons and icons come from `scripts/render-pad-icons.py`. Where a shader cannot be loaded, plain plates are drawn instead.

## Output and compatibility

The game remains on Java 17. The output module links system calls with the final Foreign Function API when running on Java 22 or later. On Java 17 it uses the LWJGL call bridge already shipped by Minecraft. The input layer does not require native feedback. Device access can be refused by the operating system or another application. The backend skips ambiguous or unsupported hardware.

## Verification

Run `./gradlew :test --tests '*gamepad.*'` for the controller contracts. On Windows run `./verification/tactical-holo/playtest.ps1 -ControllerTour -Width 1280 -Height 720` for the isolated integrated-server tour. It creates a new Endeavour world, opens real stations and uses scripted samples after GLFW decoding. It places a Conn seat on the demo bridge, supplies window focus for the hidden flight test and checks lease and neutralisation. Screenshots and logs remain in its fresh run directory.

For physical acceptance, use `./verification/tactical-holo/playtest.ps1` without switches. Check reconnect while holding thrust, switch to keyboard and back, use a control from each station, and confirm rumble stops on pause and unplug. Check the lights and motors on each transport separately. A scripted run cannot verify those devices.
