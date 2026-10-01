# The owner's fight: the USS Cosco against an Endeavour, both on ENGAGE ALL

`capture.sh` films a whole fight from a real development client with its integrated server. Every command in it
is one the owner can type:

1. `/voidcraftdev scenario sandbox ship cosco` builds the USS Cosco (and the sandbox's target drone).
2. `/voidcraftdev ship spawn endeavour <x> <y> <z>` builds an Endeavour 160 m north of her, bow on.
   - The Endeavour's search array sees 120° either side of her bow.
   - One built facing away never sees the ship she is to fight.
3. `/voidcraftdev engage <endeavour> on all` and `/voidcraftdev engage <cosco> on all` put both on ENGAGE ALL
   with WEAPONS FREE rules: every contact that is not friendly may be fought.
4. Each ship flies ORBIT round the other and fires every energy mount at every hostile it holds. Torpedoes are
   salvoed on a good lock (ADR-0087, ADR-0093).
5. The camera follows the Endeavour from behind and beside her, looking past her at the Cosco.
   - It takes a frame every ten seconds or so (the client's pace), up to 60.
   - Every third frame it sends `inspect combat`, `inspect shield`, `inspect condition`, `scenario status` and
     `inspect flight` for both ships.
   - It stops when the Endeavour's ship is gone, when the Cosco's engagement reads COMPLETE, or after 60 frames.

It checks:

- **Setup:** both ships were built, and both were put on ENGAGE ALL.
- **For each ship**, from the server's own replies:
  - she flew ORBIT;
  - she targeted the other;
  - she fired energy volleys;
  - she pressed torpedo salvos.
- **Outcome:**
  - the Cosco's shields took hits (the owner's N1): `inspect shield` names a last hit on her;
  - the Cosco's fire struck the Endeavour's shields;
  - the Endeavour was destroyed, or at least damaged.

`DUEL_COSCO_ENGAGES=0` leaves the Cosco's guns cold. The run then shows only what the Endeavour's own fire does to
the Cosco's shields, and skips the checks on the Cosco's fire.

`DUEL_SIDE=bow` spawns the Endeavour 160 m dead ahead of the Cosco's bow instead of off her stern. That is the
owner's report from her bridge: "with the Endeavour in the forward camera, my weapons don't fire in front".

- An Endeavour is always built bow +Z, so there she faces away and cannot see the Cosco.
- Only the Cosco engages.
- Checked: the Cosco's forward fire strikes her.
- **Evidence:** the fight was photographed and filmed.

```
verification/duel/capture.sh [out-dir]   # needs JDK 17, Xvfb, ffmpeg; 7 GB client heap
```

## Last run

2026-09-30, at `e7b24c1` (ADR-0095 D1–D8), with the harness as it is here except the `inspect flight` lines:
**14/17**. The fight was filmed (13 min 51 s at 12 fps) and photographed (62 frames).

What happened, from the server's own replies:

- **The Cosco won in seconds.** The Endeavour was spawned 415 m from her and chose her as a target at tick 3505.
  - Her first presses were refused `TARGET_UNAVAILABLE` while her lock formed.
  - By tick 3645, seven seconds later, the Cosco's phasers had destroyed her only beam and her only launcher
    (`0 energy mounts, 0 launchers`).
  - By tick 3714 her sensors had lost the Cosco (`STALE`), and her engagement read COMPLETE.
  - She fired 14 volleys and 3 torpedo salvos in that time. None reached the Cosco: her beam reaches 128 m.
- **The Cosco's fire.** Each press answered `PHASER FIRED=17 NOT_BEARING=50 OWN_HULL=19 OUT_OF_RANGE=8`.
  - Her fire collapsed every one of the Endeavour's shield faces to 0.
  - It left the Endeavour CRITICAL with 226 causes, which settled at 210.
- **The checks that failed:**
  - **"The Endeavour flew ORBIT":** she was disarmed before she got the chance.
  - **"The Endeavour targeted the other ship":** her only report that named a target came after her sensors had
    already lost the Cosco.
  - **"The Cosco's shields took the Endeavour's hits (N1)":** she never came within reach.
- **The Cosco's range held at 415 m** for twelve minutes, with her autopilot on `ORBIT EN_ROUTE`. That is what a
  circle round the Endeavour holds, so the range alone does not say whether she moved. The `inspect flight` lines
  were added after this run, and the bow run below shows her flying ORBIT live.
- **The fight did not end.** The Cosco kept firing at a wreck her sensors still held, so the run stopped at 60
  frames.

`DUEL_COSCO_ENGAGES=0` is how the owner's N1, the Endeavour's hits on the Cosco's shields, is shown live.

### Bow run

2026-09-30, at `45560db` plus the spawn fix, with `DUEL_SIDE=bow DUEL_FRAMES=24`: **12/12**. The fight was filmed
(5 min 3 s) and photographed (26 frames).

- **Where she was.** The Endeavour was built at cell (3, -59, 778), 210 m ahead of the Cosco's stem.
- **What she fired at.** The Cosco's ENGAGE ALL chose the target drone, 90 m off her bow, first, and then the
  Endeavour.
- **Her fire.** Each phaser press answered `FIRED=22 NOT_BEARING=55 COOLING=1 OWN_HULL=11 OUT_OF_RANGE=6`.
  Over 261 s she fired 515 energy volleys and made 126 torpedo salvo presses.
- **What it did to the Endeavour.** Her shields were struck, `lastHit` on her AFT face. She went CRITICAL with
  201 causes.
- **Photographed.** Frame 24 shows a phaser volley lighting her shield, and blocks knocked off her hull.
- **The Cosco flew.** `inspect flight` read her lifting from y = 45 to 62. She then flew ORBIT at 13 m/s, turning
  her heading from 134° through 162°, -146°, -100° and -59° to 34°, with her autopilot TRACKING within 5 m of the
  circle.
- **The Endeavour did not fight.** She was spawned facing away, so she could not see the Cosco, and was not
  engaged.
