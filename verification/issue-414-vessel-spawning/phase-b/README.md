# Issue #414, Phase B: the live proof of production vessel spawning

`scripts/vessel-spawn-smoke.sh` on a real dedicated server (Voidcraft with Valkyrien Skies 2.4.11, Minecraft 1.20.1) with one real
development client under Xvfb (software rendering: this proves correctness and never frame time). Ten server boots on one world,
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
killed 0.15 s after its SPAWNING line. 7 recovery: the second vessel is built once, two ships exist, the first is untouched. 8 a
second hard stop: both keep their ship numbers. 9 five malformed declarations beside the two good ones: each refused by name
(`no_such`: the template file is missing; `ghost_block`: `UNKNOWN_BLOCK`; `in_the_slab`: `NOT_IN_SLAB`, "the hull spans y 5000 to
5005"; `on_top`: `SITE_OVERLAPS_CONTENT`; `dup_hull`: the template file has a duplicate key), the server up, the good vessels
untouched. 10 a real client: the despawn is refused with the player aboard, succeeds after he steps off, the ledger says REMOVED,
the framebuffer no longer holds the hull, and the restart builds nothing.

**The screenshots, looked at.** `with-hull.png`: a 1280 x 720 frame of space from 40 m off the hull's stern. In the middle, about
95 x 75 pixels of dark teal lattice (the skiff's hull plating, seen end on) with a small orange glow where its helm console
stands, and a pale halo of the Sun round it; the Sun's own bright disc is hidden behind the hull. Round it, a field of stars
and a handful of dark rocks (the Cradle's belt), one reddish rock at the right edge. `without-hull.png`: the same view after the
despawn: the lattice is gone, and the Sun's bright disc (about 45 pixels across) with its corona stands where the hull was. The
oracle reads the difference in lit pixels (5,876 with the hull, 8,542 without, identical between two frames of one view) and not
a judgement of how the hull looks.

**What this does not show.** Frame times; a hull above the patrol class; a client riding the vessel under thrust; the despawn of a
ship whose label an operator changed (a unit test). The world saves each cost about half a second on this machine's small
world (`vessel ... the world was saved in 507 ms` in the `build` log).
