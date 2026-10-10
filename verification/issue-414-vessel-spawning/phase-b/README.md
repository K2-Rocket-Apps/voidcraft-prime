# Issue #414, Phase B: the live proof of production vessel spawning

`scripts/vessel-spawn-smoke.sh` on a real dedicated server (Voidcraft with Valkyrien Skies 2.4.11, Minecraft 1.20.1) with one real
development client under Xvfb (software rendering: this proves correctness and never frame time). Ten phases on one world (eleven server boots: the sixth and seventh end in `kill -KILL`),
judged by `scripts/vessel-spawn-oracle.py`: **42 of 42 assertions pass**. Re-run with
`VESSEL_SMOKE_EVIDENCE=1 scripts/vessel-spawn-smoke.sh` (about ten minutes).

| File | What it is |
|---|---|
| `summary.txt` | The oracle's verdict, one `PASS` or `FAIL` line per assertion with the evidence it read, then the totals |
| `vessel-spawn-smoke-<boot>.log` | The vessel, space-content and `space vessels` lines of each boot's server log (the whole log is not kept), in the order the boots ran: `baseline`, `build`, `restart`, `modify`, `restart-modified`, `kill`, `recover`, `after-second-kill`, `malformed`, `client`, `after-despawn` |
| `screenshots/with-hull.png`, `screenshots/without-hull.png` | What the real client's framebuffer held 40 m off the hull's stern, looking at its middle, before and after a despawn |

**The boots.** 1 baseline: nothing declared with a spawn, and nothing the content places near the site. 2 build: SPAWNING, then
STANDING with a ship number; the ship stands within 10 m of `at`, holds the template's 299 blocks and the plate's 49, and is the only
ship. 3 graceful restart: the same ship number; nothing built; the ledger byte for byte. 4 a hit (`damage inject`, three of them on
the roof) takes 11 blocks out (348 to 337). 5 restart: 337 blocks, nothing rebuilt. 6 a second vessel is declared and the process is
killed with `kill -KILL` 0.15 s (the configured delay) after its SPAWNING line: the exit status of that boot is 1, not 0, and the
summary says `KILLED_kill`. 7 recovery: nothing had been assembled yet, so the log shows the vessel built again from the site
phase (`test ship assembled ... ship 25`) and not an adoption (adoption of a ship the kill left behind is the unit tests': the crash
harness kills before every effect of a build); one ship per vessel stands, the first untouched. The boot then ends with a **second
hard stop**: no `save-all`, no `stop`, the process killed the moment the status answer is out (`KILLED_recover`, exit status 1),
with the second ship made since the identity mapping was last written. 8 after that second hard stop both vessels keep the ship
numbers they had (ship#1 and ship#2). 9 five malformed declarations beside the two good ones: each refused by name
(`no_such`: the template file is missing; `ghost_block`: `UNKNOWN_BLOCK`; `in_the_slab`: `NOT_IN_SLAB`, "the hull spans y 5000 to
5005"; `on_top`: `SITE_OVERLAPS_CONTENT`; `dup_hull`: the template file has a duplicate key), the server up, the good vessels
untouched. 10 a real client: the despawn is refused with the player aboard, succeeds after he steps off, the ledger says REMOVED,
the framebuffer no longer holds the hull, and the restart builds nothing.

**The screenshots, looked at.** `with-hull.png`: a 1280 x 720 frame of space from 40 m off the hull's stern. In the middle, about
95 x 75 pixels of dark teal lattice (the skiff's hull plating, seen end on) with a small orange glow where its helm console
stands, and a pale halo of the Sun round it; the Sun's own bright disc is hidden behind the hull. Round it, a field of stars
and a handful of dark rocks (the Cradle's belt), one reddish rock at the right edge. `without-hull.png`: the same view after the
despawn: the lattice is gone, and the Sun's bright disc (about 42 pixels across) with its corona stands where the hull was. The
oracle reads the difference in lit pixels (5,867 with the hull, 8,545 without, identical between two frames of one view) and not
a judgement of how the hull looks.

**What this does not show.** Frame times; a hull above the patrol class; a client riding the vessel under thrust; the despawn of a
ship whose label an operator changed (a unit test). The world saves each cost 0.3 to 0.4 s on this machine's small
world (`vessel ... the world was saved in 306 ms` in the `build` log, 401 ms in `recover`).
