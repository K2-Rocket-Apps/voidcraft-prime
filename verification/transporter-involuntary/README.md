# Transporter involuntary transport on a dedicated server

`scripts/transporter-involuntary-smoke.sh` is plan T12's live involuntary transport (ADR-0156 D5). It runs one
dedicated server and two real development clients under Xvfb, and `scripts/transporter-involuntary-judge.py` decides
it from the target's client log and the server's. The server's rules are turned on for the run only:
`run/config/voidcraft-transporter.properties` gets `involuntary=true`, and the file is put back as it was on exit.

```
scripts/transporter-involuntary-smoke.sh   # needs JDK 17 and Xvfb; run nothing else under Gradle meanwhile
```

## What it does

1. **The players.** A crews the Endeavour at her Transporter console, so her sensors have an observer. B, in a sealed
   suit, stands beside the Strake's aft Engineering console, at her stern, about 105 m out: inside half the LIGHT
   core's 256 m range.
2. **The lock.** The Endeavour scans the Strake until A's picture holds her at DEEP. Every face of both ships is then
   stood down by renewed transport windows, so the scan sees B and keeps a fresh track. The Endeavour holds a
   pattern lock on B, her Captain authorizes, and INVOLUNTARY TO SPACE is pressed.
3. **The second attempt.** After B's immunity and the core's cooldown, B is put back, holding a personal scrambler in
   the off hand. The client switches it on the moment the next warning arrives.

## Last run (2026-11-07, run 5, 11/14; `run5-judge.txt`)

Proven live:

- **The chain.** The DEEP scan, a fresh track (aged 1 to 8 ticks), and a level-4 pattern lock (held 401 ticks,
  quality 0.94) all held.
- **The transport.** The server ran LOCKED → ENERGIZING → DEMATERIALIZING → COMMIT → MATERIALIZING → COMPLETING.
- **The warning.** B's client showed the warning banner 3,195 ms before the commit, and B left the Strake 3,095 ms
  after it, on B's own clock. The floor is 2.4 s.

Not proven, each for a harness reason since fixed (run 6 was stopped by the owner before it finished):

- **The warning tone.** No cue was logged: the clients under Xvfb fail to open an OpenAL device, so their sound engine
  never started. The two-client smokes now set `ALSOFT_DRIVERS=null`, openal-soft's null output.
- **The scrambler abort.** The scrambler was switched on in the main hand, and `ScramblerItem.active` reads the off
  hand alone. The script now puts it there.

## Runs 1 to 4

- **Run 1 and run 2: NO_SCAN.** The Strake operated the transporter, but her arrays face forward, away from the
  Endeavour, so she never held her at DEEP. The roles were reversed.
- **Run 2: AUTHORIZATION_REQUIRED.** This one was a **real bug**: the dev grammar refused `transporter <ship> authorize`
  with no argument, and `lock`, `energize`, `abort`, `release` and `stats` the same way. Fixed in `DevCommands`.
- **Runs 3 and 4: PATTERN_LOCK_REQUIRED.** The pattern lock was dropped. A face back up for one sweep loses the
  track, and a lost track drops the lock. Hits raced the faces' recharge; windows hold them down.
