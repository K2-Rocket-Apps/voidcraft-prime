# Far hulls: seeing a ship kilometres away

Issue #999, under the LOD epic #997 and #1048's Phase 6. Decision record:
[ADR-0182](decisions/0182-far-hulls-and-served-distant-ground.md).

Valkyrien Skies sends a client a ship only inside its ship load distance. Beyond that, the server sends each player a
coarse outside shape and a pose for every ship that player could see, and the client draws it until Valkyrien Skies
has her again. It works in space and in every surface dimension, singleplayer and on a dedicated server.

## Settings

**Voidcraft → Graphics → Distant Ships → Ship Visual Distance**: Off, 4, 8, 16, 32 (default) or 48 km. Saved in
`config/voidcraft-ship-lod.properties` (`distanceKm`). The line under it says how many hulls are known and how many
are drawn from afar, or the one reason none are (off, shader pack, not in a world, a server without the channels,
or the pass stopped after an error).

The server's switches are `config/voidcraft-far-hulls.properties`. A missing file means the defaults; an unreadable
one means the defaults and a warning; a bad value is reported by name and its default applies.

| Key | Default | Meaning |
| --- | ---: | --- |
| `enabled` | `true` | serve far hulls at all |
| `maxRangeMetres` | 48000 | the farthest any hull is sent (ceiling 200,000) |
| `sizeFactor` | 200 | range = radius × this, so a hull spans about 2 px at 1080p |
| `minRangeMetres` | 1000 | the least range of any hull |
| `maxPerPlayer` | 64 | hulls a player is sent at once, the largest-looking first |
| `playerBytesPerTick` | 8192 | shape bytes one player is sent in a tick |
| `totalBytesPerTick` | 65536 | shape bytes all players are sent in a tick |

## Who is sent what

Plain sight, not sensors (ADR-0182 decision 1): a ship's outside shell at three levels of coarseness, her pose and
velocity, nothing else. A ship cloaked or camouflaged from that player is never sent and is withdrawn as she becomes
hidden. Every active ship's stealth is read once a second, players looking or not, and her saved shape is stamped
with it (restamped, or deleted when none is held), so a ship that cloaks and then goes dormant is not served from a
shape saved in plain sight. A ship in another dimension, out of range, retired, untracked or of an incarnation the
client has not been told of is not sent. Motion is sent more often near (10 Hz at 500 m) than far (0.5 Hz at
10 km), and early when she departs from what the client would extrapolate. A jump or warp is flagged so the client
snaps instead of sliding.

A shape's colours are sampled, not voted (ADR-0182 decision 8). Every block has a fixed key, a hash of its ship-local
position; a cell takes the colour of its block with the least key, so it is lit with a chance equal to the lit share
of its blocks, the same on every scan and whatever order the sections are read in. A coarser cell keeps the least key
of the children an eye outside could see (solid, beside the outside at that level) and is lit when that child is;
otherwise it takes their commonest hull colour. So the share of her outside that glows stays about the same at every
level: rows of small windows become scattered lit cells, an engine's solid glowing strip stays lit, and lamps behind
the plating do not light a coarse cell over them. A grid costs 3 bytes a cell, at most 6,291,456 bytes, for each of
the two hulls scanned at once.

A level a shape lacks (a capital hull's finest can be over the quad cap) is answered with the nearest one held, once
a revision for each player: the client asks again every five seconds while it lacks it, and is not sent the same
substitute each time.

The shapes come only from sections already resident for other reasons. A dormant ship (her chunks unloaded) is drawn
from the shape saved the last time she was scanned (`<world>/voidcraft/far-hulls/hull-<id>.bin`), at rest. At most 64
dormant shapes are held: once a second the dormant hulls within someone's reach are ranked by how large they look from
the nearest player (radius over distance), the ones held are kept while in reach unless one looks more than twice as
large as the smallest held, at most 8 new files are read a second, and every other held shape is let go
(`FarHullDormantPick`). A hull whose file is missing is left out for 30 s.

A ship away in warp (from the snap until she is placed, and while recovery cannot yet say where she is) and every hull
in the subspace corridor's sector are sent to nobody, and a player in the sector is sent none: the ships in transit,
20 km apart, do not see each other. Her spin-up is still seen from afar. The client draws no far hull and no distant
ground with its camera in the corridor (`WarpCorridorView`), and never takes over a ship while her warp render motion
runs (`VsWarpRenderMotion.moving`): the motion holds her where she was after her jump, or hides her, and a far copy at
her last pose would be drawn beside it.

One exception ([ADR-0187](decisions/0187-slipstream-chase.md) D12): the crews of a slipstream break-in are sent the
ships it shows them (`FarHullSight.shownInBreach`): the chaser's crew the host and his mates, and theirs her, from the
locked tear (from `CLOSING` for a crew told it) until 200 ticks after the tear. They go on `voidcraft:far_hull_breach`,
whatever the player's distance setting, at no place, each level pushed coarsest first inside the same byte budgets,
and stealth withholds them as it withholds every far hull. The client keeps them apart (`FarHullClient.breachStore`),
so the far pass never draws them; the break-in's picture draws them where it puts them, with `BreachHulls`.

A warp's move gives each ship a new incarnation, and a shape made of the old one says nothing of her now: a ship
demanded with another incarnation than her shape's is scanned again at once (`FarHullShapes.demand` with her epoch),
in the corridor, whether or not anybody saw her in ordinary sight. Before this (the 30 Dec 2026 live test) a ship
scanned in ordinary sight before her warp was never scanned again, and nothing of a break-in was sent. The server
logs each step once, at `INFO`, with the ticks before the tear: `FAR-HULL-BREACH shape` (how many ticks her shape took
from the corridor's demand), `sending` (a player is sent a ship's incarnation and revision), `whole` (all her levels
have gone to that player) and `deaf` (the player's client does not listen on `far_hull_breach`; everything goes again
once it does).

A break-in's ships are also sent as their real outside blocks (ADR-0182 Amendment 2), to the same crews, on
`voidcraft:far_hull_blocks`, after all their levels and inside the same budgets: her outside shell and one block more
behind glass, as block states by section, never her inside, a block entity or a name. Read from resident sections only
(16 a tick, on the worker thread), and only for a hull of at most 65,536 shell blocks and 4,194,304 cells in her box
(the Tempest fits, the Cosco does not). The client holds them by id and incarnation (`FarHullClient.breachBlocks`) and
draws her far hull until they are complete. The server logs `FAR-HULL-BLOCKS built` (or `too large`, with why),
`sending`, `whole` and `deaf`, with the ticks before the tear.

A ship that warps while this client holds only her far hull is not left standing until the stream drops her
(`FarHullWarp`, `FarHullWarps`). The warp's outside picture finds her far hull where the event says she is, by place:
the hull whose extent holds the point, which is her anchor. A point no far hull's extent holds is a ship this client
holds no far hull of (one too small to be sent at that range), and is never given to the neighbour whose radius it is
within; nor does an arrival awaited there hide that neighbour. It starts her motion through
`FarHullWarp.start`, which gives the same motion to Valkyrien Skies for an engine copy of her and to the far pass for
its own. The far pass draws her with `WarpRenderMatrix.toWorld`, the transform `VsWarpRenderMotion` gives the engine
(the same pivot, order and stretch along her bow), and fits its range and projection to her moved, stretched hull.

- **Departure.** While a motion that holds through her jump runs, she is drawn where she was: through the stream's
  `GONE` at her snap, a pose that jumps to her corridor or destination, and the store's expiry; for at most 12 s after
  the store let her go, and no motion longer than 45 s. When it ends she is let go at once, and one that ended hidden
  is not drawn again from the stream's last word of her there. Her shape is kept (16 at most, 10 minutes) for her
  return, so where she arrives she can be drawn with her first update rather than after her shape is sent again.
- **Arrival.** The server tells the ARRIVE event as it moves her, and sends her far hull only once she has settled
  (a ship arriving is away in warp), so the event comes first. A hull where an arrival is looked for, or one that
  jumped into view (`ARRIVED`), is not drawn at rest until her arrival's motion starts: at most 0.5 s after the
  picture stopped looking for her, or 1 s after she jumped into view.
- **Handover.** Exactly one draws her: Valkyrien Skies, given the same motion, once it holds 90% of her; else the far
  pass, which then keeps Valkyrien Skies' partial copy away. Decided once a client tick, and the far pass takes her at
  once in a frame where the engine has let her go. While the far pass draws nothing (a shader pack, a failure, the warp
  corridor) Valkyrien Skies' copy is all there is of her: it is given her motion and never kept away.
- **Her light.** The warp's light round a ship past 95% of the view's far plane is drawn by the far pass, in its
  range and over its depth (`FarHullPass.beyondFar`, `FarHullWarpLook`); for a far hull it moves, that is decided by
  her place at rest and her radius (`FarHullWarp.nearest`), as her hull's range is, never by the event's radius, so the
  two are always in one range. When the far pass will not draw it, or its look has failed, the warp draws all of it
  itself; a failure of the look never turns far hulls off.
- **Stealth.** A ship her stealth field hides from this player is never found, moved or held; one that cloaks in her
  spin-up goes from the picture.

A hello within a second of the last is held and the last one answered when the second is up, so a client cannot make
the server resend everything every tick.

## Who draws her

Exactly one owner per ship in the main view: Valkyrien Skies once it holds 90% of her chunk columns for 0.3 s, the
far pass while it does not, nobody when neither has her. While the far pass owns her, Valkyrien Skies' partial copy
is hidden. Viewscreens and other secondary passes draw far hulls too, each at the level its own picture calls for. A hull beyond 95% of the view's far plane is drawn
behind the world with a projection fitted to her, so she is not clipped.

The renderer is behind `FarHullRenderer` (`FarHullPass.use`). `LitFarHullRenderer` is the one in use: a side to the sun
and a side in shade, plating that shows as she comes closer, a glint along the metal, windows and engines that hold
their own light, and in air the haze of the distance. `PlainFarHullRenderer`, flat-shaded by face, draws while its
shader is not loaded. In space the ships near by are lit by the space sunlight pass, which fades out between 448 and
640 m; the far renderer takes over across the same distance (`FarHullRenderer.Lighting`), and lights nothing where that
pass does not run, so that a ship keeps her look as she is handed over.

At most 40,000 quads of mesh go up to the GPU in one frame, over both depth ranges and every view drawn in it; a
level that does not fit waits, drawn meanwhile at a coarser level already held. A level uploaded while the far shader is
not loaded goes up plain only; once the shader comes or goes on a resource reload, each mesh of the wrong form goes up
again inside the same budget. The GPU bytes `/voidcraftfar` shows are those the meshes hold at that moment.

## Commands

- `/voidcraftfar` (client, no permission): the setting, the store (`breach=` counts a break-in's ships), and one line a
  hull: her owner (near, far or
  none), the level drawn, the levels held, their bytes, and the age of her last update.
- `/voidcraftfar distance <km>` sets the ship visual distance.
- `/voidcraftfar terrain` prints the distant-ground pass's source and counters ([distant terrain](distant-terrain.md)).
- `/voidcraftdev farhull` (developer flag, level 4): the server's view: range rule, viewers, bytes sent, and one line
  a ship (active or dormant, revision, the quads and bytes of each level, how many players are sent her, stealthed),
  and a `break-in` line for each player sent a break-in's ships (how many, and the levels queued).
- `/voidcraftdev farhull gallery [space]` spawns an Endeavour at 1 km, a Tempest at 3 km, an Endeavour at 4 km, the
  Cosco at 8 km and a Tempest at 10 km in front of you, in this dimension or with `space` only in `voidcraft:space`.
  Each waits until its ground is there to build on, and gives up after ten minutes. The Cosco and both Tempests are
  held on their drydock clamps until the first thrust is published for them (see "Limits"). Once every ship has stood
  or failed, the server log says so in one line, `far-ship gallery: done, 5 of 5 stand`. A ship that does not stand
  is named after it with what the spawn said, for example `done, 4 of 5 stand; failed: tempest at 10000 m (spawned ship
  10 (USS Tempest) failed: ...)`. A live script should wait for that line, not for a fixed time.
- `/voidcraftdev terrain` prints the distant-ground server's counters.

## Limits

- No occlusion: a hull behind a planet or a mountain is still drawn.
- Off under a shader pack. Under Sodium, Valkyrien Skies' partial copy is hidden through the same path as a cloak.
- A hull larger than the far plane is drawn with the near projection, so parts of her may be clipped.
- A dormant ship never scanned while active has no saved shape and is not drawn.
- The Cosco's scan grid is 128 cells a side: her 520 m hull is drawn in 5 m cells.
- A cell's share of glow counts every solid block in it, lamps inside the hull included: only at the coarser levels
  are children no eye outside could see left out. A 5-block surface cell of the Cosco with a lamp behind its plating
  is lit with that lamp's share of its blocks.
- A hull of more than 63 colours folds the extra ones into the nearest held colour, and which colour is held first
  depends on the order her sections are read in.
- On 2026-12-28 a Cosco spawned by the gallery on the flat Overworld and let go freely onto her drydock, beside four
  other ships on a server that kept falling behind, left it upwards at several hundred metres a second within a second
  of her release (the planet sweep's height lines: above 640 m within about a second, above 5,900 m 14 s later, down
  again 95 s after, then bouncing). That is the engine's motion on the server, not the far-hull stream's: the release
  is the sandbox's code, unchanged by this work, and nothing Voidcraft applies to her comes near it. The cause inside the
  engine is not proven. `ship spawn cosco` therefore holds her on the Tempest's drydock clamps, over pylons that stop
  four blocks short of her plating; `scenario sandbox ship cosco` still lets her go as before.
- On 2026-12-28 the gallery's fifth ship, a Tempest built right after the Cosco, failed at `uss-tempest-assemble`
  after 600 ticks, twice: her shipyard had not loaded. Minecraft makes a chunk forced in the background whole on the
  server thread, one chunk's step at a time, and a server behind its schedule (four ships standing, a loaded machine)
  runs those steps at about one a tick, 9 a second as measured. That is not far-hull code. Builds now give the chunk
  system up to 4 ms of each tick for what they wait on, waiting within it for each step to arrive, and the assembly
  wait fails only after 600 ticks in which no more of her shipyard loaded
  ([ADR-0097](decisions/0097-capital-fleet-arenas-hold-their-ground-and-their-ship.md) Amendment 1). On a headless
  server her arena then loaded in 1.3 s where it had taken 29.5 s.
- The gallery builds the Cosco, which wants the 4 GB heap `capitalScenarioTest` uses; a smaller server may run out.
- Interest is planned every two ticks over every player and ship; its cost is unmeasured.
- After a dimension change, motion already in flight from the old dimension can draw a hull there for up to 6 s.
- Two hulls either side of the 64-a-player cap can swap from one plan to the next (no hysteresis).
- A saved shape of a ship deleted by something other than Voidcraft (Valkyrien Skies' own `/vs delete`) is left on
  disk; it is small and never drawn, as her engine id is no longer dormant.
- The live gallery of 2026-12-28 ran on Windows with one client; nothing here has been measured or checked with two
  clients.
