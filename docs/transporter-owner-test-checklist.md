# Transporters: what to test on a real machine

This is the list of what to try in a real game, with real sound and a real GPU. Each item has been proven in process,
and many by the live scripts under software rendering in a container (the evidence for each is named). None of them
replaces a person at a real screen. Every script needs JDK 17. The two-client scripts need Xvfb, or two windows on your
desktop. Run nothing else under Gradle while one runs.

## 1. Run the live scripts on your PC

| Script | What it proves | Last result here |
|---|---|---|
| `scripts/transporter-ship-to-ship-smoke.sh` (`TSTS_YAW=1` for a turn) | A beam onto a moving, turning Strake, landing within 0.5 m of her pad; a bystander's client draws it; cues heard in order | 21/21 (moving4); the cue checks are new |
| `scripts/transporter-same-ship-smoke.sh` | The Bastion's pad 1 to pad 4 by the console's keys | 16/16 |
| `scripts/transporter-recall-smoke.sh` | Recall from open space onto a flying ship; refused through shields; home once they fall | 17/17 |
| `scripts/transporter-involuntary-smoke.sh` | Involuntary transport with the warning at least 2.4 s ahead, its tone, and the scrambler abort | 11/14: transport and warning proven; tone and scrambler fixed after, not re-run |
| `scripts/transporter-crash-recovery-smoke.sh` | A kill at each of the journal's five fault points moves nobody twice | 31/31 |
| `verification/transporter-tour/capture.sh` | One client through the whole console workflow | 20/20 |
| `verification/transporter-hologram/capture.sh` (`TRANSPORTER_HOLOGRAM_MODS=<Sodium/Iris jars>`) | The hologram in every mode at 1920x1080 | 16/16 |
| `scripts/transporter-load-measure.sh 4 bastion` | The transporter's own tick cost with idle installations | p95 0.318 ms on an overloaded VM; the budget is 0.1 ms, decided on the reference server |
| `scripts/gate-failure-experiments.sh` (`VOIDCRAFT_LIVE_GATE_EXPERIMENTS=1` for the live half) | A commit that relocates twice is caught | caught in process (28 moves) and live (transports=28) |

## 2. Play it by hand (two players are best)

1. **The console.**
   - Spawn an Endeavour and a Strake in space (`/voidcraftdev ship spawn endeavour`, then `strake`) and open the
     Endeavour's Transporter console.
   - Check the workflow guide (STEP n/5 and Next).
   - Check the SHIPS tab: only ships her sensors hold, and why one can't be chosen.
   - Click a ship on the hologram's ring. Check the smooth zoom when a ship is chosen.
   - Check Physical, Technical and Cutaway (keys 1, 2, 3) and the camera (drag, pan, wheel, R).
   - Check the layout at your GUI scales, with nothing cut off or overlapping.
2. **Ship to ship.**
   - LOCK, then REQUEST WINDOW on each shut face, then ENERGIZE SELF, and step onto the pad.
   - Close the console straight after pressing ENERGIZE SELF: it must still go (that bug is fixed).
   - Watch the other player's view: the dissolve, the body hidden, then drawn on the Strake.
3. **Sound.** Listen for each cue at the right moment: console, target, lock, energize, dematerialize, materialize,
   complete, abort, the cores' hum and charge loops, the involuntary warning, the intruder alert and the inhibitor
   refusal. No live run here has heard them: the container has no audio.
4. **Landing sites and markers.**
   - Beam to a ship with no pad, at a landing site.
   - Check the marker colours (green, amber, red, grey) and a vacuum room's acknowledgement.
5. **Communicator.**
   - Pair one on a core.
   - Recall from open space and from inside a shielded ship.
   - Check DISTRESS, the consents, UNPAIR, the cell recharging in an armory rack, and REVOKE from CREW SIGNALS.
6. **Scans and pattern locks.** Scan a ship your sensors hold deep, then check the LIFE SIGNS tab, the names rule, and
   that a personal scrambler in the off hand lowers a pattern lock.
7. **Involuntary transport.**
   - Turn it on with `involuntary=true` in `config/voidcraft-transporter.properties`.
   - Have the Captain authorize, then TO SPACE and TO BRIG. You must place a brig receiver: no hull has one.
   - Check the red banner and the tone on the target's screen, and that a scrambler switched on stops it.
8. **Boarding, in a match.**
   - Set `boarding.match=OPPOSING_SIDES`, then `/vcmatch start 1 300` with two players.
   - Refused while her shields are up, allowed into a room your side has scanned or visited once a face falls, refused
     with an inhibitor on.
   - Once aboard, her consoles refuse you (`NOT_CREW`).
   - The intruder alert on her side.
9. **Inhibitors.** OFF, HOSTILE ONLY and LOCKDOWN from the Transporter console's INHIBITORS tab, the Defense console
   and Damage Control. Check the wall ripple, and the refusal cue.
10. **Space deployment, stations, beacons.**
    - Suited deployment into space (the SPACE row).
    - The STATIONS tab to a derelict.
    - A transport beacon on a ship and in the world, and EXTRACT from it.
11. **Lumen.** "Beam me to the Strake" and similar orders through `transporter_targets` and `transporter_choose`.
12. **Restart and crash.** Kill the server in the middle of a transport, then check on reboot that nobody is in two
    places and nobody is moved again.
13. **Performance on your GPU.** Run with Sodium and Iris (#616):
    - frame time with the hologram open in each mode, and with the Bastion and the Tempest chosen;
    - the dissolve with shaders on and off.

## 3. Decisions waiting on you

1. **Plan T4's live speeds.** It asks for 30 and 100 m/s, and yaw rates of 0.5 and 2 rad/s. Inside the lock's stable
   range these hulls reach about 1 m/s and 0.02 rad/s. Keep those numbers, or change the live acceptance to what the
   hulls reach?
2. **REQUEST WINDOW.** One press opens one face. Should one press open every face in the path?
3. **The return-fire half of the playtest report.** No server mismatch was found. Is there a case to reproduce?
4. **Communicator recall without a pattern buffer.** Allow it?
5. **#602's widening of the systems-feed entitlement.** Approve it?
6. **The idle load budget (0.1 ms).** If the reference server also misses it, record the miss or optimise?
