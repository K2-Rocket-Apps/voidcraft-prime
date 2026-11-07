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
