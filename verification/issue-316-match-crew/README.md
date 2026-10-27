# Issue #316 live evidence: seats, boarding, kits and their return

`python3 scripts/match-crew-smoke.py --java <jdk-17>/bin/java` was run on 2026-10-27 on the Proxmox development VM
(software rendering under Xvfb), after `./gradlew build` and one `runClient` start to write the Loom arg file. It
starts a production dedicated server (no `-Dvoidcraft.devCommands`) and two real, non-operator clients, each on an
Xvfb display of its own, and decides every assertion from the server's own output. `report.txt` is that run's report
(37 PASS, 0 FAIL); `server-match-lines.txt` is the match's own log lines from it.

What it established, live:

- `/vcmatch start 1 300` at the console put each client on a different ship, 1.12 m from that ship's Helm console in
  `voidcraft:space` (they started in the overworld), in Adventure, holding the seat's kit and none of their own items,
  with their own inventory stored on disk.
- A real key press (`1` then `Q`) dropped an ordinary diamond before the match and after it (the control: 5 diamonds
  became 4), and dropped no kit item during it. Before every key press the client typed a chat line the server
  received, so a press is only counted once the client provably takes keys.
- `kill CrewB` spilled no kit item, and the respawn was boarded again at the console and held the kit again.
- A non-operator client typing `/crew role captain` was moved to the Captain's console (1.12 m).
- `/vcmatch abort` gave each back Survival, their own items with no kit item, and the exact place they stood
  (0.00 m), deleted the stored inventories, and the reset left nothing.

What it does not show, and where that is shown instead:

- A repair by a crew member in Adventure. `MatchCrewIntegrationTest.crewRepairTheirOwnShipWithTheirKitAndNeverTheEnemys`
  repairs a destroyed conduit through the production `RepairSystem` with the crew rule and a kit-paid inventory, and
  is refused for the enemy; the Adventure click path (`AdventureRepairUse`) was not driven by a real client here.
- NPC crew in unheld seats: not built (#336).
- Fixes from the independent review that this run does not drive: a participant dead at the reset getting their
  inventory on respawn, the container and item-frame guards, the tagged repair refunds, and the persisted return place
  after a server stop. The in-process tests cover the runtime's half (whole kit after a respawn, no refill on a seat
  change); the Fabric halves were built and compiled but not exercised by a real client.

The server was run with `max-tick-time=-1`. On this VM staging a match takes server ticks of up to 9 s (the Endeavour's
plate assembly), and on an earlier attempt vanilla's watchdog stopped the server during the countdown after it fell
60 s behind its schedule, with the server thread still alive. Staging's tick cost is #473's; the scripts that measure
heavy hulls on this VM set the same property.
