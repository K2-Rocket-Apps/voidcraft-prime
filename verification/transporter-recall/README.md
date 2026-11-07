# Transporter recall on a dedicated server, with a bystander

`scripts/transporter-recall-smoke.sh` is plan T9's live recall (section 9.4). It runs one dedicated server and two
real development clients under Xvfb, and `scripts/transporter-recall-judge.py` decides it from both clients' logs and
the server's. It reuses the ship-to-ship rig's witness
(`verification/transporter-ship-to-ship/TransporterMpWitness.java.txt`), which is copied in for the run and taken out
again on exit.

```
scripts/transporter-recall-smoke.sh      # needs JDK 17 and Xvfb; run nothing else under Gradle meanwhile
TSTS_TAG=<name> TSTS_DISPLAY_A=:87 TSTS_DISPLAY_B=:86
```

## What it does

Crew member A pairs a communicator, then recalls three times. B, standing on the Endeavour's deck beside her pad, is
the bystander. Each recall is the command the communicator's overlay and its recall key send.

1. **Pairing.** An Endeavour and a Strake are spawned in `voidcraft:space`. A is given a communicator and pairs it by
   right-clicking the Endeavour's transporter core.
2. **Recall from open space.** A goes out into open space, 30 m above the Endeavour, standing on one block of glass.
   Her autopilot flies her 60 m. The crew opens a transport window in her dorsal face, as Tactical's REQUEST WINDOW
   does (a dev grant in place of a seat), and A recalls at once.
3. **Recall from the shielded Strake.** A stands inside the Strake, on her second pad, and recalls. Her shields stand
   between A and home.
4. **Recall once the Strake's shields are down.** The script waits out the Endeavour core's cooldown. A hit along each
   world axis then collapses every one of the Strake's faces. The Endeavour opens windows in her forward and port
   faces (the Strake lies off both), and A recalls at once.

## What it checks

| Check | From |
|---|---|
| Pairing worked | the right-click's result, the communicator status the server sent |
| From open space, the recall was offered and brought A home, and the server committed it | the status line, A's samples, the server's stage lines between that recall's mark and the next |
| The Endeavour was flying meanwhile | B's samples of her position |
| Aboard the Strake, the status named her shields (`SHIELD_BLOCKED_SOURCE`); the server began no sequence; A stayed | the status line, the stage lines, A's samples |
| With every Strake face down, her shields no longer refused it; the recall brought A home, and the server committed it | the status line, the shield lines, the stage lines, A's samples |
| The refused recall spent no charge, and each recall that went spent one | the status lines' charges |
| The Endeavour's installation counted exactly two transports | `inspect transporter` |
| No transporter command was rejected, and no Voidcraft error was logged | the server log |

## Last run (2026-11-07, run 6, 17/17)

Every check passed; `run6-judge.txt` is the judge's output. `after.jpg` is B's frame afterwards, with A back on the
Endeavour's pad beside the console's projection.

- **From open space.** The Endeavour flew 35.6 m while she took A home. The server committed the recall with no
  fault.
- **From the shielded Strake.** The recall was refused: the status named the Strake's shields, no sequence began, no
  charge was spent, and A stayed aboard her.
- **With the Strake's faces down.** All six collapsed, and the refusal moved to the Endeavour's side
  (`SHIELD_BLOCKED_DESTINATION`) until her windows opened. Then the recall came home.
- **The count.** The cell went from 20 charges to 18. The installation counted `transports=2`.

### Runs 1 to 5

Every earlier failure was the harness's, and each fix is in the history:

1. **Run 1.** The judge's pairing pattern broke on a position with spaces in it. The rules then refused the recall
   from open space, because the Endeavour's own dorsal face stood in the way and no window was opened.
2. **Run 2.** The dorsal window was opened too early. It closed during DEMATERIALIZING, and the transport aborted with
   `SHIELD_RESTORED`, moving nobody. That attempt started the core's cooldown, so the last recall never began.
3. **Run 3.** The cooldown wait gave up, because `inspect transporter` printed the tick the cooldown ended, not the
   ticks left. That was a **real bug**, fixed in `TransportOperations.viewsOf` with a regression check in
   `TransporterSameShipIntegrationTest`.
4. **Run 4.** The Strake also lay off the Endeavour's port side, and the Strake's faces had recharged before the last
   recall.
5. **Run 5.** It scored 14/16, but its recall from open space had been `ACTOR_INTERRUPTED`. The creative player fell
   onto the hull during the charge, and the judge, reading only which hull the client stood in, counted the fall.
   The judge now also requires the server's own commit for each recall, and the crew member stands on a block.

## What it does not prove (and is not claimed)

- **A hostile ship.** Plan T9 names a shielded hostile ship. Here the Strake is a friendly one; the refusal is her
  shields' path rule, which reads the same faces. No match sides are set up.
- **Which face the beam crosses.** That is not read: every Strake face is hit, and both Endeavour faces it might enter
  by are windowed.
- **The overlay's buttons and the recall key.** The recall is sent as the command they send; their screen is not
  pressed.
- **Rendering.** It uses software rendering under Xvfb (#616 covers real hardware).
