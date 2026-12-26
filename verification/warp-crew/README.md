# The crew stay aboard after warp (ADR-0171 Amendment 3)

`verification/warp-crew/capture.sh` runs a dedicated server with one real development client under Xvfb (display
`:81`). The client's player stands in survival on the Endeavour's bridge for two warps:

- Sol to Alpha Centauri, arriving at the default 120 m/s.
- Back toward Sol, ordered ABORT mid-transit (an emergency drop-out).

After each drop-out, the server records the player's position (`data get entity`) and the hull's (`inspect flight`
line 9) at 1, 5 and 15 s. `judge.py` decides PASS or FAIL per assertion. Run nothing else under Gradle meanwhile.

## Runs on 2026-11-22

1. **Hull delivered at rest, nothing else changed.** The drop-out passed (7.4 m from her anchor throughout). The
   arrival failed: at +1 s the player was 85 km back along the lane, and came right by itself by +5 s.
2. **Server watch added.** The arrival failed badly: the player was flung 12,000 km to the world border. The watch
   never fired, because its first-try timestamp overflowed. This run found the client cause (Amendment 3): the
   held player's tick step was kept as velocity when her client transform jumped.
3. **Client step cap and the watch's overflow fixed** (`results/`). All passed. The watch put the player back once,
   on the way into the corridor (`WARP-REPLACE ... 7890896 m ... put back aboard (1/5)`). At 1, 5 and 15 s after
   both the arrival and the drop-out, the player stood 7.4 m from her anchor and did not move against her.

## Stepping off a ship that is about to warp (ADR-0171 Amendment 7)

`python3 verification/warp-crew/leave.py <name>` runs a dedicated server with **two** real clients under Xvfb (displays
`:87` and `:88`, `--displays` to change them). WarpStay never leaves the Endeavour's bridge. WarpLeave is put:

1. 60 m off her beam while the field charges, then back aboard, then off again in the 3 s spin-up. It must watch her
   leave from outside.
2. back aboard and in a boat on her deck for a second warp, from which it must be stood up and go with her, and off
   again in transit once the server's 200-tick placement watch has run out (Amendment 3: until then it puts back anyone
   it finds off her).
3. back aboard for a third warp. In its transit the ship is deleted (`/vs delete`), which must end the tunnel for both
   players and put them out on her lane.

After each step both clients log what they are drawing of the warp (the witness's `warp` verb: the stretch, the tunnel,
the flash, the strip) and save a picture. `leave_judge.py` decides PASS or FAIL per assertion from those lines, the
server's `WARP-CREW-LEFT`, `WARP-ROSTER` and `WARP-OVERBOARD` lines, and the clients' `WARP-CLIENT` lines. It says
nothing about how the pictures look. Logs, pictures and `summary.txt` go to `build/reports/warp-leave/<name>/`.

It compiles with the witness in, records Loom's launches with `verification/issue-791-warp-hull/launch.init.gradle`,
takes the witness out again and starts the three JVMs without Gradle (about 1.25 GB of heap for the server and 1 GB for
each client). Run no other Gradle work in this checkout until it ends: the JVMs run from its build outputs.

Runs, 2026-12-22, software rendering on a machine shared with other work. The last two passed every check; the first three
stopped before the end, because the script did not wait for something it depended on. The boat and the third warp were
added after `run4`, with the fixes that followed its review:

1. `run1`: the first warp passed: off while charging and off in the spin-up, the server told WarpLeave in the second it
   moved them, the client drew no stretch, tunnel, flash or strip, and it was sent the departure as seen from outside.
   The script then waited for a cooldown that had already ended.
2. `run2`: the first warp passed again. In the second, 11 s of wall time was fewer than 200 server ticks on the loaded
   machine, so the watch put WarpLeave back aboard (`WARP-REPLACE ... 60 m ... put back aboard (1/5)`), as Amendment 3
   means it to. The script now counts the server's ticks.
3. `run3`: WarpLeave's client was still behind its "Loading terrain" screen when the script began. The server told it it
   had left, and within the second that it was aboard again, because by then the server did have it aboard: WarpStay's
   picture shows its body back on the same spot, turned to the teleport's heading. What undid the teleport was not
   found. The script now waits for both loading screens, and stops with that reason if the server does not have the
   player where the teleport put them.
4. `run4`: ALL PASS, 25 checks. In transit the server told WarpLeave 2 s after it stepped out, which is the overboard
   grace, and its client drew no tunnel and no strip while WarpStay's stayed in the tunnel.
5. `fixcheck`: ALL PASS, 38 checks. WarpLeave entered the second warp in a boat: the server stood it up
   (`WARP-STOOD-UP`), her bubble took two players and the boat, and its client drew the tunnel. In the third, `/vs delete`
   was followed within the second by `WARP-LOST` and `seen=GONE action=QUARANTINE`; both players and the boat were put
   out on her lane (`WARP-STRANDED`), and both clients were told once and drew nothing more of the warp.
6. 2026-12-26, with the warp effect "Boreshot" and distant terrain in (`062ddc29b`): stopped at the first step off, as
   `run3` did, though both clients were past their loading screens. The server told WarpLeave it had left, had it back
   at the old spot on the bridge within 26 ticks, and told it so. Just before, the server had stood still for 0.6 s.
   Nothing after that step was checked. The likely cause, read in the sources and not proven: a player on a deck sends
   Valkyrien Skies' `PacketPlayerShipMotion` every tick, and its handler puts the server's copy of the player at that
   point of the ship without asking whether a teleport is still unanswered, as Minecraft does for its own movement
   packets. One that was on its way when the teleport came puts the player back, and the field takes hold of them there.

Not run live: a player in another ship's seat inside her bubble, two ships close enough for their bubbles to overlap, a
slow connection, a server stall longer than 2.7 s, and the pause menu (a dedicated server does not pause). Those are held
by `WarpCrewTest`, `WarpAudienceTest`, `WarpLeavingTest` and `WarpClockTest` only.

The logs and pictures are not committed. In `run2` WarpLeave was told it had left a second time, one tick after being
teleported back aboard: the server had it at the old place for that tick. It was told it was aboard again within the
second.
