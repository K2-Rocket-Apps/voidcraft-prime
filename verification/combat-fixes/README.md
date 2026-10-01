# Combat fixes: live check (ADR-0090, with ADR-0087's ENGAGE ALL)

`capture.sh` runs a real development client with its integrated server under Xvfb, films the whole run with
ffmpeg, and plays the owner's session as a player through `CombatFixesTour` (`CombatFixesTour.java.txt`,
copied into the client source tree for the run and taken out again).

```
JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64 verification/combat-fixes/capture.sh [out-dir]
```

It raises Valkyrien Skies' ship load distances to 640/720 m for the run (she is 523 m long) and puts the
config back, gives the client a 7 GB heap (`COMBAT_FIXES_HEAP`), and passes
`-Dvoidcraft.bridgeDiagnostics=true`, so the server logs every fire result at INFO.

## What it does

1. **Build and start the fleet.** It runs `scenario fleet ship cosco 3`. Once she is staged, it runs
   `scenario fleet start`, lets the corvettes fire at her for 30 s, and reads `scenario fleet status`.
2. **Fight from her Tactical console.** The console is found by its block beside the player. The tour:
   - presses Next Target until a corvette is designated, and holds until the lock is made;
   - steps the view selector to Banks;
   - presses FIRE ALL, PHASERS and TORPEDOES on the Banks page, then the main page's FIRE ALL key (104).
3. **ENGAGE ALL.** It leaves the console and runs `engage <her> on`. It films the fight as a spectator from
   three positions: beside her bow, close to her bow's skin where the corvette ahead's fire meets her
   shield, and overhead. It reads `inspect combat`, then runs `engage off`.
4. **An Endeavour beside her.** Back aboard her, it runs `ship spawn endeavour`. It opens the spawned
   Endeavour's Captain console, logs which ship the display draws, and moves the real mouse onto a
   component mark on the hologram.

## What it checks

`capture.sh` decides every check from the server's own replies and `voidcraft/fire-result` salvo lines.
The harness's `FIXTOUR beat` markers split the log into beats.

| Owner's report | Check |
|---|---|
| Corvettes hit their own shields / each other (B5, B6) | Under the corvettes' fire alone, her shields take hits and every corvette's shield stays at 100%. |
| With a lock nothing fires (B1) | FIRE ALL with a lock fires at least two mounts. |
| Strips all round, and part of her fires (B2, B8) | FIRE ALL fires phaser strips and hits. |
| One press fires everything, torpedoes included (B3) | FIRE ALL's salvo counts the tubes. PHASERS fires strips, TORPEDOES launches. No press is refused as "too many commands". |
| Torpedoes do nothing (B10) | A torpedo's fire result is a shield or hull hit, and nothing is a dud. |
| ENGAGE ALL | It takes her and fires volleys. |
| The Endeavour's Captain panel shows the Cosco (B4) | The display draws the Endeavour's ship id, not the Cosco's. The log also says whether the Endeavour stood inside the Cosco's world box. |
| Hover on the hologram (B9) | The mark under the mouse names a component. |
| No shield animation on her (B7) | Judged from the `09-her-shield-*` frames and the film, not by a script. |

## Last run

Not run yet.
