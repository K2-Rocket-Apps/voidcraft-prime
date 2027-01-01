# ADR-0182 — Far hulls in plain sight, and distant ground served by the server

Status: proposed with the code for issues #999, #1002 and #1048 (Phase 6, world and fleet rendering). Built and
unit tested; not yet judged with real clients (see Verification). Builds on ADR-0002 (module boundaries),
ADR-0031 (per-observer sensor knowledge), ADR-0109 (space content and sky glyphs), ADR-0134 (hull silhouettes),
ADR-0148 (hull defense and cloaking) and the terrain milestone #998 ([`docs/distant-terrain.md`](../distant-terrain.md)).

## Context

Valkyrien Skies sends a client a ship only inside its ship load distance (a few hundred metres by default). A
capital hull 1 km long therefore vanished from the sky at about the distance her bow should still fill the view,
in space and in the Overworld. The terrain pass drew distant ground only in a singleplayer Overworld, from the
client's own copy of the save and generator; on a dedicated server, in another dimension or in a flat world, it drew
nothing.

## Decision

1. **Plain sight is not sensor disclosure.** ADR-0031 decides what a crew *knows* about a contact: class, lock,
   systems, interior. It is per observer, decays and is earned by scans. A far hull answers a different question:
   what an unaided eye *could see* of a lit hull of a given size at a given distance. The server sends a player only
   a ship's outside shape, at a coarse level, and her pose. It sends no identity beyond an opaque id, no class, no
   system, no interior cell (the shape is the exterior shell of a flood fill from outside, ADR-0134's rule) and
   nothing a scan would reveal. So it does not go through ADR-0031's knowledge store and earns no knowledge in it.
   Being far-drawn grants no lock, target or contact.
2. **What hides a hull still hides it.** A ship hidden from a player by ADR-0148's cloak or camouflage
   (`hiddenFromPlayer`) is never sent, and is withdrawn (`HIDDEN`) the tick she becomes hidden. A dormant hull
   whose saved shape was taken while stealthed is never sent. A ship whose lifecycle is anything but ACTIVE or
   SUSPENDED with a held transform, or whose incarnation changed, is not sent (fail closed).
3. **Range scales with size and is capped by the operator.** A ship's range is
   `clamp(radius × 200, 1,000 m, min(server cap, client's own distance))`, where `radius` is half her extent's
   diagonal: at that distance she spans about two pixels at 1080p and 70°. The server cap is
   `maxRangeMetres` in `config/voidcraft-far-hulls.properties` (default 48,000 m). At most 64 hulls a player, chosen
   by apparent size. Inside half the ship load distance Valkyrien Skies always has her, so the far stream stops.
4. **Visuals create no residency.** Shapes are scanned only from sections already resident for other reasons, on
   demand, in a bounded number of sections a tick, and abandoned when a section is not resident. No chunk ticket,
   force load or ship load is ever taken for a far hull. A dormant hull is served from her last saved shape
   (`<world>/voidcraft/far-hulls/`), or not at all.
5. **The client asks for one owner per ship and view.** Exactly one of Valkyrien Skies (NEAR), the far pass (FAR)
   or nobody draws a ship in the main view. NEAR wins once VS holds 90% of her chunk columns for 0.3 s. Until then the far
   pass draws her and hides VS's partial copy, through the same chunk-list hook ADR-0148 uses to hide a cloaked hull.
   Viewscreens and other secondary passes draw far hulls too (amended 2026-12-29: the owner wants massive ships seen
   from everywhere they are in sight, the main viewer included), each at the level its own picture calls for and with
   the main view's owner: a ship Valkyrien Skies holds is never also drawn as a far hull in a secondary view. A jump,
   warp, dimension change, reconnect or retirement ends the far copy (`GONE` with its reason). A ship away in warp
   (from the snap until she is placed, or while recovery cannot say where she is) and every hull in the subspace
   corridor's sector are sent to nobody, a player in the sector is sent none, and the client draws neither far hulls
   nor distant ground with its camera there (ADR-0171 D2).
   A warp seen from outside is still played on a far hull (amended 2026-12-29): a watcher 2 to 16 km off is told of
   her warp events but holds no engine ship, so the client finds her far hull where an event says she is and moves it
   with the same render motion, and the same transform, as an engine ship (`FarHullWarp`, `WarpRenderMatrix`). A
   departure holds her drawn where she was through the stream's `GONE`, her jump and the store's expiry until it
   ends; a hull that jumped into view or stands where an arrival is awaited is not drawn at rest until her arrival
   plays (at most 1 s, or 0.5 s after the arrival stops waiting); her shape is kept from her departure for her return.
   She is handed between the far pass and Valkyrien Skies in mid-motion, and her stealth field ends all of it.
6. **Distant ground is the server's to serve.** On a server, the client asks for 512-block pages at 16, 32 or 64 m
   spacing (`voidcraft:terrain_*`, version 1, opt-in by a hello). The server reads loaded chunks, then saved full
   chunks of the current data version, then a flat world's layers, and marks every other column unknown. It runs the
   noise generator for an unknown column only if `ungenerated=generator` is set in
   `config/voidcraft-terrain-server.properties`. It never sends the seed. It refuses space and the End (no ground to the horizon), a
   dimension with a ceiling (the Nether) and the operator's switch off, and the client's graphics page says which in one line.
   Requests are bounded by the hello's radius (capped by `maxRadiusChunks`, default 256) plus 32 chunks around the
   player, so the shipyard, at millions of blocks, is never readable. Block changes are sent as invalidations to
   viewers whose radius covers them, once a second.
7. **Channels are versioned and opt-in.** Every far-hull and terrain message begins with a version byte and is
   decoded strictly; a client that never says hello is sent nothing; a server without the channels leaves the
   client's local paths as they were.
8. **A cell's colour is a sample of its blocks, so the glow keeps its share at every level** (amended 2026-12-28).
   The first rule let a lit block win its grid cell and a lit child win its coarse cell, level after level; the live
   gallery drew the Cosco, a hull of many small windows, almost all window-blue from several kilometres. Now every
   block has a fixed 16-bit key, a hash of its ship-local position, and a cell takes the colour of its block with the
   least key: lit with a chance equal to the lit share of its blocks, deterministic, the same whatever order sections
   are read in and on every rescan, and changed by a changed block only in the cell holding it. A coarse cell keeps the
   least key among the children an eye outside could see (solid and beside the outside at that level; all children
   when none is) and is lit when that child is, else takes their commonest unlit colour. The palette is numbered in
   order of value when the grid is sealed. The grid gains 2 bytes a cell (3 in all, at most 6,291,456 bytes a hull,
   two hulls at once). Saved shapes are version 2; version 1 files, meshed by the old rule, are ignored and the hull
   is scanned again. Rejected: per-cell counts of solid and lit blocks with a threshold hashed from the cell (4 more
   bytes a cell, and a lit colour still had to be chosen); counting only blocks an eye outside could see at L0 (that
   needs a flood fill at block resolution, which the grid exists to avoid).

## Consequences and limits

- No occlusion. A hull behind a planet or a mountain is still sent and drawn: the server has no line-of-sight test
  for it. This discloses a pose and an outside shape, at a range proportional to size, and nothing else.
- Hidden is decided when the stream is planned (every two ticks). A hull cloaking mid-tick is withdrawn the next
  plan, not the same tick.
- The far pass is off under a shader pack; a hull straddling the far plane is drawn in both
  depth ranges (amended 2027-01-01: in the near one alone she lost every part past it).
- Interest is O(players × ships) every two ticks; measured cost is not yet known.
- The terrain server's chunk reads and the far-hull scans are bounded but unmeasured on the R710 and on a real GPU.
- A dormant hull that was never seen while active has no saved shape and is not drawn.
- At L0 a cell's sample counts every solid block in it, lamps behind the plating included; above 63 colours the
  nearest-colour fold depends on section order.
- The gallery's Cosco is held on the drydock clamps (ADR-0110 D9, Issue #340) until the first thrust is published for
  her. Let go freely on the Overworld among four other ships on a server that kept falling behind, she left her drydock
  upwards at several hundred metres a second (2026-12-28). That was the engine's motion on the server; its cause is not
  proven and is reported to the owner. `scenario sandbox ship cosco` is unchanged.
- The gallery logs `far-ship gallery: done, N of M stand` once every ship has stood or failed, and names each that
  failed. The same run's fifth ship, a Tempest built right after the Cosco, failed because her shipyard had not
  loaded within 600 ticks on a server behind its schedule, which runs a background chunk's last steps at about one a
  tick. That fault was in the scenario build's chunk loading, not in this decision's code, and is fixed by ADR-0097
  Amendment 1.

## Amendment 2 (2026-12-30): a break-in's hulls are sent as their real outside blocks

Counting decision 8's change of 2026-12-28 as the first. In the live test of 30 Dec 2026 the other ship of a slipstream
break-in ([ADR-0187](0187-slipstream-chase.md) D12) was drawn as her far hull, one colour a cell, until the tear. The
owner wants her as detailed as a ship near by. So, for the break-in only:

1. **Who.** Exactly the crews already sent that breach hull (`FarHullSight.shownInBreach`), for as long as they are.
   Decision 1's disclosure is unchanged: a ship cloaked or camouflaged from that player (decision 2) is never sent
   her blocks, and a hull that hides half way is withdrawn with her far hull and her blocks are sent no further.
2. **What.** Her outside shell (ADR-0134's exterior flood fill from outside her bounds) and, behind a see-through block
   (air-like, invisible or not occluding: glass, panes, bars), one block more. As block states, properties included
   (a stair's facing and half), from a palette, by ship-local 16-cubed section. No block entity data, no inventories,
   no names, nothing further inside her.
3. **Reading.** `HullBlockShells` reads only sections already resident, at most 16 a tick and two hulls at once, takes
   no chunk ticket, and builds and encodes on the far-hull worker thread. A ship is read again at most every 100 ticks
   while demanded and her structure changed, and forgotten 1,200 ticks after the last demand.
4. **Caps, then the far hull.** Extent at most 4,194,304 cells, at most 65,536 shell blocks, at most 1,024 states in
   the palette, at most 1 MiB encoded. The Tempest (256 by 60 by 200, 58,641 exterior cells) fits; the Cosco (padded
   extent 22,230,600 cells, 219,014 exterior cells) does not, and is drawn as her far hull, as before. The extent cap
   bounds one hull at 1,024 sections (8 MiB of section arrays on the client at worst, 16 hulls held at most), and the
   encoded cap her sending at 128 ticks (6.4 s) at the default 8,192 bytes a tick per player, before other far-hull
   traffic.
5. **Sending.** On `voidcraft:far_hull_blocks` (`FarHullBlocksWire`, version 1, strict: a version byte, deflated
   bodies of at most 16,384 bytes, at most 256 pieces a revision). Her blocks are queued for a player only after
   every one of her far-hull levels, and drain inside the same per-player and total byte budgets. A client that does
   not listen on the channel is marked deaf to blocks and keeps its far hulls; a server without it sends none, and the
   client draws the far hull.
6. **Client.** `FarHullBlockStore` (pure) holds at most 16 hulls by id and incarnation and drops one with the breach
   store's hull; `FarHullClient.breachBlocks(id)` hands out `BreachHullBlocks`: bounds, `at(x, y, z)` in ship-local
   cells (air where none), the sections that came, a version that moves as more arrives, and `complete()`. Until
   complete the far hull is drawn.
7. **Not turned on:** the same stream for ships merely near. The server takes it per hull and the client store is not
   tied to the break-in, so it could be; nothing asks for it.

Timing, from `FarHullBreachBlocksTest` (fake server, a Resolution-sized hull of 1,841 shell blocks in 4 sections):
read in 2 ticks, 254 bytes in 2 pieces, whole 2 ticks after `CLOSING`, 338 ticks before the tear. The Tempest is an
estimate, not measured: about 832 sections at 16 a tick (52 ticks) and 150 to 300 kB at 8,192 bytes a tick (20 to 40
ticks), so 4 to 5 s against the default chase's 17 s from `CLOSING` to the tear. The meshing and drawing are not part
of this amendment.

## Rejected

- **Sending sensor contacts as far hulls.** It would make sight depend on a scan and leak what the crew knows to
  what the eye sees, the inverse of ADR-0031's model.
- **Loading the far ship.** A ticket per distant hull would multiply residency by the number of players looking.
- **Sending the seed.** The client could then generate any column, including ones the operator had kept hidden.
- **A sky glyph (ADR-0109) for every far ship.** A glyph is a direction and a size, not a silhouette.

## Verification

Unit tests, all red without the code they test: `FarHullMesherTest`, `FarHullGridTest`, `FarHullStreamTest`,
`FarHullWireTest`, `FarHullShapesTest`, `FarHullFileStoreTest` (with the Windows `AccessDeniedException` path),
`FarHullConfigTest`, `FarHullGalleryTest`, `FarHullMotionTest`, `FarHullLevelsTest`, `FarHullOwnershipTest`,
`FarHullStoreTest`, `FarHullLitShareTest` (decision 8), `ShipLodSettingsTest`, `VsClientNearHullsTest`,
`TerrainPageWireTest`, `TerrainPageBuilderTest`, `TerrainPageMaterialsTest`, `RemoteTerrainPagesTest` and
`RemoteTerrainServiceConfigTest`; Amendment 2's `HullBlockShellBuilderTest`, `HullBlockShellsTest`,
`FarHullBlocksWireTest`, `FarHullBlockStoreTest`, `FarHullBreachBlocksTest` and `BreachHullBlocksTest`, each run red,
then green, on Windows. Three sets were run red, then green, on Windows: decision 8's tests, the gallery's
clamp test (`ShipSpawnServiceTest.aSpawnedCoscoIsHeldOnHerDrydockClampsAsTheTempestIs`) and the gallery's three tests of
its done line in `FarHullGalleryTest`. The others were not run again for them. No two-client run has been made.
`/voidcraftdev farhull gallery [space]` is the planned live check (Cosco, Tempest and Endeavours at 1 to 10 km).
