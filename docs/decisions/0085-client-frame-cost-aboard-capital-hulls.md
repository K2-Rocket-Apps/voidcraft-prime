# ADR-0085: Client frame cost aboard capital hulls

- **Status:** **Accepted**
- **Decision date:** 2026-09-29
- **Owning issue:** #279 (the USS Cosco), under #269
- **Related:** ADR-0083 D1 (the bounded hull-camera pass), ADR-0069 (the Cosco's size), ADR-0082
  (her Valkyrien Skies aerodynamics).
- **Verification:**
  - `ShipAnimateTickBudgetTest` (4 tests).
  - `CoscoBlockEntityBudgetTest`, which prints her block-entity census.
  - `scripts/client-smoke.sh` and `scripts/dedicated-server-smoke.sh`: both PASS with the mixin in place.
  - The live runs in `verification/cosco-lag/`; see Consequences.

## Context

The owner flew the USS Cosco (1.18 million blocks) on a Windows laptop with a GPU. Three problems:

- Walking toward a bridge console about 10 blocks away dropped the client from about 300 fps to 9 for
  a second.
- It was worse while she flew.
- The integrated server logged "Can't keep up" several seconds behind.

`verification/cosco-lag/` reproduces the owner's walk and flight in a real development client with its
integrated server. It records every frame's duration and a Java Flight Recording of the client. It also
takes a census of both levels' block-entity ticker lists (`verification/ticker-audit/` is the same
census on its own).

Four costs showed up on the client's render thread aboard her:

1. **Valkyrien Skies' per-ship ambient-particle pass.** About a third of the render thread at her
   Tactical console was in `ClientLevel.animateTickVS`. Valkyrien Skies 2.4.11 applies vanilla's
   sampling rate (668 per 32³ and 668 per 16³) to boxes of ±32 and ±16 blocks. Those boxes are 64 and
   32 blocks wide, so a player whose surroundings lie inside a hull is sampled at eight times vanilla's
   rate: about 10,700 chunk lookups and block reads a tick. A hull turned off the world axes maps the
   player's box onto a larger shipyard box, up to about five times the volume.
2. **Her furniture.** The census counted 4,530 `minecraft:chest` tickers in the client level, one per
   chest, each running its lid animation every tick. Each chest is also drawn by a block-entity renderer
   every frame within 64 blocks. The server level held 368 `minecraft:brewing_stand` tickers.
3. **The hull-camera pass.** It re-renders the whole level for the main viewscreen, every frame within
   16 m. On this VM it took 80–120 ms a pass, and two panels could each take one in the same frame. That
   is ADR-0083 D1's subject.
4. **Vanilla's own ambient-particle pass** (`ClientLevel.doAnimateTick`, 1,334 samples a tick). It is
   unchanged and is not ours to change.

**One recording misled.** It attributed samples under `ClientLevel` calls to `ServerChunkCache.getChunk`
and `ServerLevel.areEntitiesLoaded`, as if the render thread read the integrated server's chunk maps.
Two checks show it did not:
- The census found every client ticker bound to a client chunk.
- `TickerAudit` found the client level's biome and chunk sources to be the client's own.

Without `-XX:+DebugNonSafepoints`, a flight recording attributes a sample to the nearest safepoint's
debug information. That information can name the wrong branch of a call the JIT inlined for two
receiver types, as `Level.getChunk` is for client and server levels. The probe now starts the game JVM
with that flag.

## Decision

**D1. Valkyrien Skies' per-ship particle pass takes at most vanilla's sample count.**
- `ShipAnimateTickBudget` caps each pass at 668 samples. A ship that overlaps the player's surroundings
  less than that is sampled exactly as before.
- `ClientLevelShipAnimateTickMixin` applies the cap. It is the Valkyrien Skies client adapter's first
  mixin, with its own client-only config, `voidcraft.vs.client.mixins.json`.
  - It has priority 1500, so it applies after Valkyrien Skies' own `MixinClientLevel`, which adds
    `animateTickVS`.
  - It shadows that method and injects at its head. An over-budget pass is cancelled and run again at
    the capped density; a re-entry flag lets the second call through.
- Nothing outside the adapter names a Valkyrien Skies method, and the architecture gates pass.
- Ship blocks emit their ambient particles at vanilla's rate and no faster.

**D2. A generated hull carries no vanilla block that ticks or has a block-entity renderer.**
- The Cosco generator furnishes her with blocks that have neither:
  - barrels in place of chests; a barrel is still a container, so stores and workshops can be stocked;
  - flower pots in place of brewing stands;
  - a note block in place of the jukebox;
  - cartography tables in place of most lecterns.
- `CoscoBlockEntityBudgetTest` bootstraps vanilla's registries and holds her to that. For every block
  the generator emits, it asks whether the block is an `EntityBlock` and whether `getTicker` answers on a
  client-side or a server-side level.
  - Voidcraft's own block entities are capped by type.
  - The test checks its probe first: a chest ticks on the client only, a brewing stand on the server only,
    a barrel on neither.
- Her census is now 9,165 block entities, of which 8,894 are barrels, with 0 vanilla tickers on either
  side.

**D3. The hull-camera pass is bounded by time and by frame.** This is ADR-0083 D1, recorded there.
- At most one pass a frame.
- At most 20 passes a second within 16 m and 8 beyond.
- Halved while a pass's p95 is over 4 ms, down to 2 Hz.

## Consequences

**Measured on the VM.** 4 CPU cores, no GPU (Mesa llvmpipe under Xvfb), 1280×720, render distance 12,
the client heap 7 GB, both machine-wide build slots held so no other build ran.

| Phase (`CoscoLagProbe`) | Before (502f33a): fps / p50 ms | After (20fad0e): fps / p50 ms |
|---|---|---|
| Standing at the turbolift, 20 m from Tactical | 1.77 / 482 | 1.95 / 427 |
| Walking to the Tactical console | 2.18 / 448 | 2.47 / 401 |
| Standing at the console | 2.07 / 481 | 2.50 / 391 |
| Walking back to the console | 3.29 / 301 | 4.10 / 221 |
| Flying ahead, player at the console | 3.10 / 313 | 3.69 / 258 |
| Standing in a corridor far from both bridges | 6.55 / 145 | 5.42 / 180 |
| Flying astern, player in the corridor | 6.84 / 142 | 5.71 / 176 |

- **What the table covers.** "After" includes D1 and ADR-0083 D1, but not D2, whose generator change
  landed later. The two runs were a separate build and boot of her each.
- **At and near the bridge:** fps rose 15–25%.
- **In the corridor:** the two runs differ in the other direction by about as much. The probe cannot
  separate that from run-to-run variation here, because llvmpipe's software rendering is most of every
  frame on this machine.
- **The server tick:** its average was about 20 ms in both runs once nothing else ran on the machine.
- **A first "before" run is not the baseline.** It showed 0.3–0.7 fps and 100–460 ms server ticks.
  The agents' builds were competing with it for the CPU, so it is not used.

**Not measured: the owner's GPU.** On a machine that renders a frame in a few milliseconds, a pass
every frame (80–120 ms here on the CPU) or 10,700 samples a tick is a far larger share of the frame than
on llvmpipe, where the whole frame is hundreds of milliseconds. The owner's laptop is the measurement
that decides it:
- read F3's frame time at the Tactical console;
- then run with `-Dvoidcraft.viewscreen.pass=off` for the A/B.

**Other limits.**
- The mixin names a method that Valkyrien Skies adds, so a Valkyrien Skies update that renames or
  removes `animateTickVS` fails the client at start, because the config requires its injection. The
  client smoke test catches that.
- D2 constrains the Cosco generator. A player who builds four thousand chests into a hull gets
  vanilla's cost for them; nothing here stops that.
