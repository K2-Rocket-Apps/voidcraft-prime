# Standard / Endeavour crew console capture

The witness operates a real development client joined to the dedicated verification server. It uses the crosshair on both installed consoles, activates their actual buttons and reads the fleet report delivered to that player's open menu. The first run starts with a freshly commissioned Standard and no open work orders.

1. Build the development client and obtain its named Java runtime classpath (including the compiled Voidcraft client, common classes and Fabric networking). Write that path-separated classpath on one line in a file.
2. Before starting the recording client, run `python3 scripts/repair_drone_ui.py --client-dir <disposable-game-directory> --classpath-file <classpath-file>` under JDK 17. This puts the optional witness jar in that client's mods directory. Start a development client with that game directory and `--quickPlayMultiplayer 127.0.0.1:<port>` when the verification server starts.
3. Run the server harness with `python3 scripts/repair-drone-live.py --ship endeavour --port <port> --observer <player-name> --ui --client-dir <disposable-game-directory> --client-log <client-log-file> --display :<X-display>`. The game directory and the log must be those of the joined client. The optional display argument records the continuous console visit through ffmpeg. The harness controls this disposable world's attendee and then proceeds to the exterior repair cycle.

The first two frames show the installed Endeavour roof and the cradle from inside. The console sequence captures the fleet overview, manual dispatch, the server's refusal to launch without a task, the open work board, physical cargo and bay locker, the Captain's MSD, and the acknowledgement of an emergency recall. It restores the dispatch setting after exercising it. PNGs are saved after the actual feedback reaches the client. The server harness prints each capture path under `build/reports/runtime/repair-drone/`. A missing control, wrong console, missing acknowledgement, partial PNG or absent recording fails the run.

The launch refusal is deliberately exercised before damage. This sequence tests receipt of the Captain's order with the drone still aboard. Flight, moving-target work, recovery and multiplayer synchronization require their separate live witnesses.

For a separate manual repair run, pass a normal server damage operation as the optional `manual_damage` callback to `repair_drone_ui.capture`. The callback runs after the operator has disabled auto dispatch. The witness then selects the real work order, captures its material requirements and applied assignment, and waits for the server to reach repair and post-commit verification.

### Recording the game audio

For a headless observer, set `soundCategory_master:1.0` and `soundCategory_block:1.0` in its disposable `options.txt`. To keep incidental music out of the recording, set `soundCategory_music:0.0`. Write an OpenAL Soft configuration such as the following, choosing a fresh absolute file path on disk.

```ini
[general]
drivers=wave
frequency=48000
channels=stereo
sample-type=int16
[wave]
file=/tmp/endeavour-client-mix.wav
```

Start the recording **client** with `ALSOFT_DRIVERS=wave` and `ALSOFT_CONF=<absolute-path-to-configuration>` in its environment. Its log should report `OpenAL initialized on device Wave File Writer`. Pass `--audio-wave /tmp/endeavour-client-mix.wav` alongside `--display` to the server harness. The recorder matches the live sample position to the first X11 frame timestamp, then muxes the matching segment as 48 kHz stereo AAC. The WAVE file grows throughout the client session at about 11 MiB per minute.

## Recorded crew interaction

The [work-order recording](crew/work-order.mp4) shows the Damage Control operator switching to manual dispatch, receiving the server's refusal to launch without a task, viewing physical cargo and selecting hull-seal order 4. The first assignment requested cargo for the empty locker and reported missing material. The [manual repair recording](crew/manual-repair.mp4) begins with the operator's second assignment. The server accepted it, the drone loaded one plate and entered preflight with Auto off. The work board cleared as the repair committed. The source now keeps a supplied manual assignment pending while cargo transfers into the locker. The [server and client observations](crew/manual-console.log) identify the recorded revision's sequence.

The [Captain's recording](crew/captain-msd.mp4) shows the MSD's drone count, opens the selected fleet and receives the server's emergency-recall acknowledgement. [Daylight](crew/straydog-daylight.png) and [midnight](crew/straydog-darkness.png) use the same camera position and settings in the installed cradle. Its interior lighting keeps the hull visible at both times.
