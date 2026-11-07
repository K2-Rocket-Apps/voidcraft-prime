# Transporter ship to ship on a dedicated server, with a bystander

`scripts/transporter-ship-to-ship-smoke.sh` is plan section 18.8's live check of a ship-to-ship transport. It runs one
dedicated server and two real development clients under Xvfb, and `scripts/transporter-ship-to-ship-judge.py` decides
it from both clients' logs and the server's. The single-client, integrated-server tour of the same flow is
`verification/transporter-tour/`.

```
scripts/transporter-ship-to-ship-smoke.sh        # needs JDK 17 and Xvfb; run nothing else under Gradle meanwhile
TSTS_TAG=<name> TSTS_DISPLAY_A=:87 TSTS_DISPLAY_B=:86 TSTS_STRAKE_MOVES=0
```

`TransporterMpWitness.java.txt` is copied into the client source tree for one run and taken out again on exit. It is
never part of the mod.

## What it does

1. Player A (`TSOperator`) and player B (`TSBystander`) join a fresh flat world, and A goes to `voidcraft:space`.
2. An Endeavour is spawned beside A, and a Strake off her bow, in front of her search arrays.
3. A stands at the Endeavour's Transporter console and right-clicks it.
4. A presses her SHIPS row once her sensors hold the Strake, then presses LOCK.
5. B, in spectator, watches the Strake from 24 m off her side.
6. The server's console flies the Strake 60 m on her autopilot (`helm <ship> throttle 25`, then `autopilot goto`).
7. In one go, as a player does, A opens each shut shield face with REQUEST WINDOW and presses ENERGIZE SELF. A then
   closes the console six ticks later and steps onto the source pad the console names.
8. Every two ticks for 20 s, each client logs:
   - the ship each player stands in;
   - both ships' positions;
   - how many transports it draws (`TransportEffects.active()`);
   - whether it hides the other player's body (`TransportEffects.hides`).

## What it checks

| Check | From |
|---|---|
| Both players joined the dedicated server | the server log |
| An Endeavour and a Strake were spawned, and A's client holds both | the spawn lines, A's `FIND` line |
| The console opened, her sensors offered the Strake, and A chose her | A's `PRESS` and `PICK` lines |
| LOCK reached LOCKED | A's `VIEW` line |
| REQUEST WINDOW opened every shield face the beam crosses | A's `window` view: its path |
| A ended aboard the Strake, moved exactly once and never sent back | A's samples |
| The Strake was moving while the beam landed | B's samples of her position |
| B's own client drew the transport, hid A's body during the dissolve, then drew A aboard the Strake | B's samples |
| The server counted exactly one transport | `inspect transporter`'s operation line |
| No transporter command was rejected, and no Voidcraft error was logged on the server | the server log |

## Last run (2026-11-07, run 5, 19/19 as judged now)

Run 5 added the bystander projection phase (plan 6.11 item 2). It found and proved a fix for a real bug: the console
dropped a press made just before its screen closed.

- **The bystander.** Client B, standing 2 m from the console, held the projection the server sent for it, drawing the
  Strake while LOCKED.
- **The bug.** Run 4 lost ENERGIZE SELF to `LIFECYCLE_INVALIDATED` under server lag. The pipeline decides presses at
  the next tick's start, after the close had already ended the session.
- **The fix.** Consoles now leave a closed screen's seat on their own next tick, after that drain.
- **Run 5.** The witness closes the console in the same tick as the press, which run 1 showed fails deterministically
  without the fix. The beam was applied once, onto the moving Strake, and the bystander's client drew it.
- **The window check.** It now reads the server (both requests applied, no shield refusal) instead of the client's
  view, which is logged before it refreshes. Run 5 re-judged is 19/19; run 4 is still 12/19, and run 2 still fails it.

## Moving and turning (plan T4, 2026-11-07, moving4, 21/21)

Plan T4 asks for a landing within 0.5 m of the slot, in the destination's own frame, while she moves and turns.
`TSTS_YAW=1` yaws the Strake to starboard for 3 s during the countdown, then lets her coast. The judge then checks
three more things:

- **The turn.** It reads her heading from the server's `inspect flight` either side of the yaw, and requires at
  least 2 degrees.
- **The landing.** It measures the operator's last sample in her shipyard cells against the top of the pad the
  server's operation line names.
- **The speed.** It reports her speed across the arrival, and fails below `TSTS_MIN_SPEED` when that is set.

| Run | Flight | Result |
|---|---|---|
| moving1 | throttle 100, waypoint 400 m, yaw | 19/20 before the turn was measured. She landed 0.20 m from the pad. No sample caught the bystander's hide: it lasts a tick or two, and samples are two ticks apart. The witness now counts hidden ticks on every tick. |
| moving2 | throttle 25, yaw | 20/20 before the turn was measured. She landed 0.06 m from the pad, and the bystander hid her body for 2 ticks. |
| moving3 | throttle 25, yaw | No transport. The server thread waited 60 s in `ServerChunkCache.getChunk` while Valkyrien Skies assembled the Strake, and the watchdog stopped the server (`moving3-watchdog-crash.txt`). The same spawn passed in the seven runs before it. This intermittent stall is open. |
| moving4 | throttle 25, yaw | **21/21** (`moving4-judge.txt`). She turned 4.7 degrees during the charge, and the operator landed 0.15 m from the pad in her own frame. |

**What these hulls reach, against the plan.** Plan T4 asks for 30 and 100 m/s, and yaw rates of 0.5 and 2 rad/s. The
Strake made about 1 m/s across the window at throttle 25 (10.5 m in 20 s), and 0.4 m/s at the arrival in moving4.
At full throttle toward a waypoint 400 m out, she made less than 0.7 m/s by the arrival. Her yaw rate was 0.02
rad/s.

She cannot be brought to the plan's speeds inside the lock's stable range: about 145 m, with her start 122 m out.
At 30 m/s she would leave it within a second. Those speeds are covered only in process (`TransporterMovingShipTest`),
not live. Whether the live acceptance should name the speeds these hulls reach instead is for the owner to decide.

## The seeded double relocation (2026-11-07, 18/19, failing as it must)

`scripts/gate-failure-experiments.sh` seeds a commit that takes out P8's two at-most-once guards: the plan's committed
flag and the per-actor commit marker. The seeded server then relocates the passenger on every tick it still holds the
plan. Run by hand against a seeded copy, the smoke failed on exactly one check: `FAIL the server counted exactly one
transport: transports=28`.

The client's check that A moved exactly once still passed. Every repeat put A on the same pad of the same moving
Strake, so the ship A stood in changed only once. The server's count is what catches a repeat. In process, the same
seed fails `TransporterSameShipIntegrationTest` four times with `exactly once ==> expected: <1> but was: <28>`.

## Earlier pass (2026-11-07, run 3, 18/18)

- **The lock.** It held at 93% over 122 m, on the Strake's pad 1 of 2, and both windows opened.
- **The transport.** The server's stages ran LOCKED → ENERGIZING → DEMATERIALIZING → COMMIT → MATERIALIZING →
  COMPLETING in about 3 s, and it counted `transports=1`.
- **The moving deck.** The Strake flew 22.1 m over the sampled window, and A moved once, from ship 4 to ship 5.
- **The bystander.** B's client drew the transport in 41 samples and hid A's body in one (the dissolve is brief, and
  samples are two ticks apart). It then drew A aboard the Strake.

The two earlier runs failed because of the harness, not the mod. Each fix is in the history:

- **Run 1 (11/18 as re-judged).** The witness closed the console in the same tick as ENERGIZE SELF. The server ended the
  session before it decided the press, and rejected it as `LIFECYCLE_INVALIDATED`.
- **Run 2 (12/18).** The script's round trips put about 4 s between the windows and the press. The 10 s windows closed
  inside the five-second countdown, and ENERGIZE was refused with `SHIELD_BLOCKED_SOURCE`.

## What it does not prove

- **Rendering.** It uses software rendering under Xvfb, so no frame time is judged, and Sodium and Iris are not in the
  run (#616 covers real hardware).
- **The beam in the frames.** B's frames show the Strake from outside; her pad is inside her, in Engineering, so the
  beam cannot be seen in them. The bystander checks rest on what B's client held, not on the frames.
- **The rest of plan 18.8.** It has one passenger, one operator and one transport. It does not cover the second leg to
  a Bastion, the two-passenger transport, or a turn through the Helm.
