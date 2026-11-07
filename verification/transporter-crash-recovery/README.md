# Transporter crash recovery on a dedicated server

`scripts/transporter-crash-recovery-smoke.sh` is plan section 19.6's live check of the transport journal (ADR-0153).
It runs a dedicated server with one real development client under Xvfb, and
`scripts/transporter-crash-recovery-judge.py` decides it from the server and client logs. The in-process half is
`TransportRecoveryTest`.

```
scripts/transporter-crash-recovery-smoke.sh      # needs JDK 17 and Xvfb; run nothing else under Gradle meanwhile
TCR_POINTS="AFTER_COMMITTED" TCR_TAG=<name> TCR_DISPLAY=:85
```

It borrows the ship-to-ship run's witness (`verification/transporter-ship-to-ship/TransporterMpWitness.java.txt`),
copied into the client source tree for the run and taken out again on exit.

## What it does, at each fault point

The fault points are the journal's five: `BEFORE_INTENT_ACK`, `AFTER_INTENT_ACK`, `BEFORE_RELOCATE`,
`AFTER_RELOCATE_BEFORE_COMMITTED` and `AFTER_COMMITTED`.

1. **The crash boot.** A fresh world and a server with `-Dvoidcraft.devCommands=true` and
   `-Dvoidcraft.transporter.faultPause=<point>`. At that point the server logs `TRANSPORTER_FAULT_POINT <point>` and
   sleeps 5 s.
2. **The setup.** An Endeavour and a Strake are spawned in `voidcraft:space`. The client chooses the Strake at the
   Endeavour's Transporter console from her sensors, and presses LOCK.
3. **The record.** The passenger is given 7 diamonds and a compass, the world is saved (`save-all flush`), and the
   inventory is read (`data get entity`).
4. **The kill.** The client presses REQUEST WINDOW on each shut face and ENERGIZE SELF, and steps onto the source pad.
   The script `kill -KILL`s the server the moment it logs the point.
5. **The reboot.** The same world boots again without the pause. The passenger rejoins, and the server reads the
   inventory, `list`s the players, and the client samples where the passenger stands.

## What it checks, per point

| Check | From |
|---|---|
| The point was reached and the server killed there | the crash log's `TRANSPORTER_FAULT_POINT`, the script's `KILLED` line |
| The reboot's journal settled the operation and moved nobody | `Transport journal: settled … on boot; nobody was moved` (before the acknowledgement: settled whatever it found) |
| The passenger rejoined, and is the only player | the reboot's join line and `list` reply |
| The passenger is at the source or aboard the Strake, never both | the client's samples after the reboot, against the source position before the crash |
| The passenger's inventory is what it was | the two `data get entity` replies |
| Every point ran | the script's `KILLED` lines |

## Last run (2026-11-07, run 2, 31/31)

Every point passed, and `run2-judge.txt` is the judge's output. At every point:

- the server was killed where it said it was;
- the reboot found the operation in the journal and settled it, moving nobody;
- one player rejoined, aboard the Endeavour 2.0 m from where they stood before the crash, and not on the Strake;
- the inventory (7 diamonds and a compass) was what it was.

| Point | Settled as |
|---|---|
| `BEFORE_INTENT_ACK` | `RECOVERED_UNCERTAIN` |
| `AFTER_INTENT_ACK` | `RECOVERED_UNCERTAIN` |
| `BEFORE_RELOCATE` | `RECOVERED_UNCERTAIN` |
| `AFTER_RELOCATE_BEFORE_COMMITTED` | `RECOVERED_UNCERTAIN` |
| `AFTER_COMMITTED` | `RECOVERED_COMMITTED` |

At `AFTER_COMMITTED` the journal had the commit, and the passenger is still found at the source: the kill came before
an autosave, so the world on disk held them where the last save put them (see below).

Run 1 was a harness failure. Each point's client kept running after its boot: the process group the script recorded
held only the Gradle wrapper, and it was recorded inside a pipeline's subshell. Three clients of about 3 GB each ran
the container out of memory, and the memory cgroup killed the third point's reboot server before it finished booting.
Its first two points had passed 7/7. The script now finds each client by its game directory and waits for it to exit
before the next boot.

## What it does not prove

- **A relocation that reached the disk.** The kill comes within 5 s of the point, before an autosave. So the world on
  disk always holds the passenger where the last save put them, at the source, and the journal never moves anyone
  again on boot. A crash after an autosave that wrote the passenger at the destination is not exercised here.
- **More than one passenger, or a remote target.** It has one passenger, one ship-to-ship transport, and one point
  per boot.
- **The seeded defect.** `scripts/gate-failure-experiments.sh` seeds a commit that relocates twice. In process, the
  same-ship test's "exactly once" must fail. Live, with `VOIDCRAFT_LIVE_GATE_EXPERIMENTS=1`, the ship-to-ship judge
  must fail on the server's count of transports.
