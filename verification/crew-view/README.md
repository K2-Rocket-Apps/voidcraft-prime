# Crew view of an occupied chair: live acceptance

`scripts/crew-view-smoke.sh` is the live check of [ADR-0127](../../docs/decisions/0127-seat-hologram-rig-and-display-classes.md)
Amendment 2 (master plan Phase 2b). It runs a real dedicated server with **two** real development clients under Xvfb:

- `Pilot` sits in a Conn seat;
- `Crew` stands 1.4 m in front of it and turns to face him.

`scripts/crew-view-judge.py` then decides each assertion, PASS or FAIL.

```
scripts/crew-view-smoke.sh     # JDK 17 and Xvfb; about fifteen minutes
```

The run writes these to `build/reports/crew-view/`:

- `server.log`
- `client-pilot.log` and `client-crew.log`
- `state.txt`: each client's "done" lines, beat by beat
- `summary.txt`
- two frames from Crew's client

## What it decides

| Phase | What happens | Judged from |
|---|---|---|
| Halcyon | `scenario solo`. Pilot sits in her Conn seat; Crew is put on her deck in front of it. She has **no screen**. | **Server:** no `voidcraft/tactical-picture` readers line ever names her: a chair narrows an entitlement and never opens one. **Crew's client:** `voidcraft/crew-rig` draws the Pilot's chair with "own picture none" and "crew status none", so no values are drawn. |
| Endeavour | `ship spawn endeavour`, 6 km away. A Conn seat is set with `/setblock` behind her Captain's console; Pilot sits in it and Crew stands in front. Her main viewscreen is live. | **Server:** the readers line names Crew "through a chair", and never the seated Pilot. **Crew's client:** draws the chair from its own manned picture, and holds her crew status (Amendment 3: "crew status held"). |

Both lines are logged at INFO under `-Dvoidcraft.bridgeDiagnostics=true`, and only when what they report changes.

**The clients' hands.** Both act through `CrewHand.java.txt`, the solo shuttle's pilot harness with two more actions:
- `placeconn` sets the seat behind the Captain's console;
- `lookchair` faces the seated occupant.

It is copied into the client tree for the run and taken out again. Each client reads its own control file in its own
game directory.

## What it does not prove

- **That the own-ship glass draws the crew status.** The client's line reports that the status is held, not what was
  painted. `CrewStatusOwnShipTest` (`OwnShip.fed()`) is the check that the glass no longer reads NO FEED with one.
- **The match rule** (only her crew are sent the status in a match). It is covered in process by
  `CrewStatusCoordinatorTest`; no match is run here.
- **Crew-only chairs.** Not built.
- **A capital hull, a crowded bridge, frame time.** Software rendering.
- **That the chair adds a reader nobody else would have.** On the Endeavour's bridge, Crew is within 48 m of the live
  viewscreen too, so Crew reads her picture either way. What the run shows is the chair rule's own line naming Crew
  through the chair and never the seated Pilot, and the client drawing from that picture.
- **Readable sheets from in front.** The sheets are drawn to be read from the seat. A crewmate standing in front of the
  chair sees them from behind, mirrored. See `frames/crew-view-endeavour.png`.

## Last run

2026-10-14, on this container, with ADR-0127 Amendment 3's crew status: **15 of 15 assertions passed.**

- **Halcyon:** Crew's client held no crew status for her.
- **Endeavour:** Crew's client logged "own picture manned, 0 contacts, crew status held".

## Run before: Amendment 2 only

2026-10-14, on this container, run 2: **13 of 13 assertions passed.**

- **Halcyon:** Crew's client drew the chair with "own picture none", and no readers line named her.
- **Endeavour:** the server logged
  `tactical picture readers: {Pilot=ship#3, Crew=ship#3}, through a chair: [Crew]`, with the actor ids in the log.
  Crew's client logged "own picture manned, 0 contacts". The drone was spawned, but no contact was held when the line
  was written.

**Run 1 found two harness faults, both fixed:**
- **A `find` that succeeded on a retry repeated every tick**, and starved the second client. The same latent fault in
  the solo shuttle's harness is fixed on its branch.
- **A sit clicked before an overloaded server had settled the boarding teleport** did not seat the player. Two
  software-rendered clients and the server on four cores ran up to 461 ticks behind. `sit` now clicks again, up to
  three times: run 2's first sit took two clicks.

The judge's first patterns did not match the server's ship keys (`ship#3`) or the client's chair position. They
were fixed against run 2's kept logs before the verdicts above.
