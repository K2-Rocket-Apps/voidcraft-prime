# Ships drawn with columns missing in multiplayer: live evidence

The live check for [ADR-0146](../../docs/decisions/0146-every-player-sent-the-same-ship-data-delta.md): **two real
development clients** under Xvfb replaying the 2026-10-31 report, in which one player saw spawned ships with whole
16×16 columns of hull missing while the other saw them whole.

```bash
scripts/multiplayer-ship-columns-smoke.sh
```

```bash
SHIP_COLUMNS_HOST=dedicated scripts/multiplayer-ship-columns-smoke.sh
```

```bash
SHIP_COLUMNS_TAG=before SHIP_COLUMNS_WITHOUT_FIX=1 scripts/multiplayer-ship-columns-smoke.sh
```

By default client A opens its own world and publishes it to LAN, as the report's host did, and client B joins it;
`SHIP_COLUMNS_HOST=dedicated` uses a dedicated server instead. Reports go to `build/reports/runtime/ship-columns-<tag>/`
(the judge's verdict in `judge.txt`, each client's frames in `screenshots/`). A run needs about 6 GB of free memory and
roughly 7 minutes. Do not run other Gradle work meanwhile, and do not edit the script while it runs (bash reads it as
it goes): the harness compiles its witnesses into the build outputs the server and clients run from.

## What the harness installs and removes

The `.java.txt` files here are copied into the source tree for a run, with one line in each bootstrap and two entries
in `voidcraft.mixins.json`; the integrated mode also uses
[`../multiplayer-ship-sync/ShipSyncHostWitness.java.txt`](../multiplayer-ship-sync/ShipSyncHostWitness.java.txt) to
publish A's world and run the console lines on it. All of it is removed on exit, and the three edited files are
restored byte for byte from copies taken first. None of it is ever part of the mod. A run killed with `SIGKILL` skips the
cleanup: restore the copies in the report directory (`*.before`) and delete the copied witnesses.

| File | Side | Logs or does |
|---|---|---|
| `ShipColumnsCensus.java.txt` | both | one census of one ship from one side's own level: her active chunk columns (what Valkyrien Skies' renderer walks), her non-air blocks and a digest of their positions and states, the solid columns that are not active ("hidden"), her shipyard and world boxes |
| `ShipColumnsServerWitness.java.txt` | server | `SHIPCOLS-SERVER`: the census of every ship once a second, and her columns whenever they change |
| `ShipColumnsClientWitness.java.txt` | client | `SHIPCOLS-CLIENT`: the same census from the client's own level once a second (on the host, also whether its ship shares the integrated server's object: it never did). On request it turns to a world point taken from the server's census and saves its own framebuffer (`SHIPCOLS-SHOT`) |
| `ShipColumnsCreateWitnessMixin.java.txt` | server | `SHIPCOLS-CREATE`: every ship create sent, to whom, with the active columns it carried |
| `ShipColumnsDeltaWitnessMixin.java.txt` | server | `SHIPCOLS-DELTA`: in VS's network pass (`Et.i()`), each player's buffer in pass order: how many ships were diffed into it, its bytes and a CRC32 of its contents; every pass whose buffers differ, and every 100th |

## Scenario

Players `ColumnsHost` (A) and `ColumnsGuest` (B) in creative on a flat world. For each of three spawns both players
are first put on fresh ground (400 m apart from spawn to spawn) and left there 25 s, so the chunks the spawn's arena
survey reads are loaded and it picks its nearest ring (it refuses unloaded chunks and moves out to 96 m, then 320 m,
where a hull is beyond VS's 128 m load distance and is created whole later); the arena is then beside them, as in the
report. B spawns an Endeavour, A a USS Strake, B a second Strake. Fifteen seconds after each is built the harness
marks `SHIPCOLS-CHECK ship<id>` and both clients photograph her from about 80 m off her long side, all before the
players move on: a player who leaves a ship's range (VS's 196 m unload distance) and returns is sent her whole in a
fresh create, which is how the defect hides in play and how the first version of this harness hid it in its photos.

## Assertions

For each ship and each client, at that ship's check:
- the client's active columns are exactly the server's;
- no solid column the client holds is left undrawn;
- the client's shipyard box is the server's.

Over the whole run:
- three ships were spawned, and each client saved a frame of each;
- each client's first create of each ship carried fewer columns than she ended with: she was created before she
  grew, so only deltas could bring the rest (a run whose creates all arrived complete would test nothing);
- the delta witness saw VS's pass send ship deltas, compared buffer contents, and in every logged pass players diffed
  for the same number of ships were sent the same bytes (length and CRC32);
- the server or host stopped cleanly, and no wait timed out.

## Results

Recorded on 2026-10-31 in this container: 4 cores, 15 GB, OpenJDK 17, Mesa software rendering, loopback network.

Four runs of the harness as committed, on the fix as committed (each run is about 7 minutes; the without-fix runs set
`SHIP_COLUMNS_WITHOUT_FIX=1`). Every ship in every run was created for both clients while she was still the 12-column
plate, so every run exercised the defect. Verdicts and witness traces are in [`evidence/`](evidence/), the frames in
[`photos/`](photos/), checksums in `SHA256SUMS`.

| Run | Verdict | The guest (second in VS's pass) at each ship's check | Delta witness |
|---|---|---|---|
| LAN-hosted, without the fix | 25/31 | Endeavour 12 of 20 columns; Strakes 12 of 42 (10 of 22 and 4 of 6 solid columns held but not drawn) | the pass each hull grew in: host 797 bytes (Endeavour) and 2,203 (each Strake), guest 13 (her 8-byte id and a 5-byte patch of nothing) |
| **LAN-hosted, with the fix** | **31/31** | every ship's columns, undrawn count (0) and shipyard box equal the server's | every logged pass: identical length and CRC32 |
| Dedicated server, without the fix | 25/31 | Endeavour 12 of 20; Strakes 12 of 42 (10 of 22 solid columns undrawn, both) | the same: host 797 and 2,203 bytes, guest 13 |
| **Dedicated server, with the fix** | **31/31** | every ship equal to the server | identical length and CRC32 |

The host's client matched the server in every run, with and without the fix: it is the first player of VS's pass
here. In the report it was the other way round; which player is first is VS's choice.

The frames are the guest's and the host's view of the same Strake from the same point, a few seconds after she was
built, without and with the fix (`photos/integrated-*-ship9-*.jpg`, `ship10-*`): without the fix the guest's hull ends
flat at chunk boundaries at both ends, where the host's continues; with it both are whole.

The integrated runs' block census at the checks was still streaming (for example 2,269 of a Strake's 10,784 blocks on
both clients at once); it is printed as `NOTE` and not judged.

## How the root cause was found (and what did not hold)

1. The first run's delta witness hooked `ER.h()` in the standalone core artifact on the build classpath, the obvious
   home of the pass, and never fired, while clients were plainly receiving deltas (the host's Endeavour went from the
   create's 12 columns to 20, the guest's stayed at 12). A whole-method wrap with a first-call log line also never
   fired: `ER.h()` does not run in a live server.
2. A search of the classes the Valkyrien Skies mod jar ships (not the standalone core) found the only other encoder
   site: `Et.i()`, the server ship world's tick, with `ER.h()` and `Fs.a()` inlined into it. The witness on that pass
   showed, in the same tick and for the same ship, 797 bytes to the first player and 13 to the second.
3. A second guess was also ruled out: the integrated host's client never shared the server's ship objects
   (`sharedActiveSet=false` on every census), and the dedicated-server runs reproduce the defect with no host client.

Each client's block count and digest of each ship against the server's is printed, not judged: blocks are still
streaming to the clients at a ship's check (see also "Not this defect").

## Not this defect

In every run, with and without the fix, both clients have held the same blocks as each other, but each Strake
measured 30 blocks short of the server (10,754 of 10,784) at the checks of the first harness version, and the same
on both clients. It does not depend on which player one is, so it is not a per-player desync; it is recorded here and
left for its own investigation rather than folded into ADR-0146.
