# Transporter same-ship transport on a dedicated server

`scripts/transporter-same-ship-smoke.sh` is plan T3 item 8's live same-ship transport. It runs a dedicated server and
one real development client under Xvfb, and `scripts/transporter-same-ship-judge.py` decides it from the server's log
and the client's.

```
scripts/transporter-same-ship-smoke.sh       # needs JDK 17 and Xvfb; run nothing else under Gradle meanwhile
TSS_TAG=<name> TSS_DISPLAY=:84
```

`TransporterSameShipWitness.java.txt` is copied into the client source tree for one run and taken out again on exit.
It is never part of the mod.

## What it does

1. **The setup.** The player joins a fresh flat world, goes to `voidcraft:space` and spawns the Bastion beside them.
2. **The cells.** Every cell the witness is given comes from the server's own output. Her pads are read from
   `inspect transporter`, and the Transporter console from the server's console-binding lines (the one nearest her
   first pad, in the D4 transporter room).
3. **The console.** The player stands at the console's operator cell and right-clicks it. The console's own keys then
   choose pad 1 as the source and pad 4 as the destination (SOURCE and DESTINATION, one press a second).
4. **The transport.** The player presses LOCK, then ENERGIZE SELF, closes the console six ticks later, and steps onto
   pad 1.
5. **The samples.** Every two ticks for 20 s, the client logs which of the console's pads the player stands on, in
   the Bastion's own frame.

## What it checks

| Check | From |
|---|---|
| The player joined, and the Bastion was spawned | the server log |
| The client holds her, and her console was found | the witness's `FIND` line, the binding lines |
| Right-clicking the console opened it | a key press that reached `TransporterConsoleMenu` |
| The keys chose pad 1 to pad 4, of her four pads | the witness's `PADS` line |
| LOCK reached LOCKED | the witness's `VIEW` line |
| The player stood on pad 1 and ended on pad 4, arrived once, never sent back | the samples |
| The server counted exactly one transport, with no fault | `inspect transporter`'s operation line |
| No transporter command was rejected, and no Voidcraft error was logged | the server log |

## Last run (2026-11-07, run 3, 16/16)

Every check passed; `run3-judge.txt` is the judge's output.

- The keys reached pad 1 to pad 4 in three presses.
- The lock read 1000 (100%).
- The player stood on pad 1, then on pad 4, and nowhere else.
- The server counted `transports=1`, with no fault and nothing rejected.

`captures/after.jpg` is the client's frame after the transport. It shows the console's in-world projection, from
where the player stood.

Runs 1 and 2 failed because of the harness, not the mod:

- **Run 1.** It moved the player once (`transports=1`), but from pad 4 to pad 2. The witness compared the script's
  1-based pads with the view's 0-based ones, and pressed faster than the view could follow. A `pkill` that matched
  nothing also ended the script before the judge ran.
- **Run 2.** It opened nothing. The witness looked for the ship whose client-side box held the console's cell, and
  none did.

## What it does not prove

- **The Bastion's client-side box.** The client held her box as 8 by 2 by 8 blocks, around a corner of her
  shipyard, not her whole hull. The witness therefore takes the ship whose box lies nearest the console. It found her
  (`TSS-SHIP` lines), and her transform put the player on the right pads. Why VS's client box is so small for a hull
  this size was not looked into here.
- **Anyone else on the pad, an occupied destination, or a refusal.** Those are `TransporterSameShipIntegrationTest`,
  in process.
- **Rendering.** It uses software rendering under Xvfb, so no frame time is judged (#616 covers real hardware).
