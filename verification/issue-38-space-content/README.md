# Issue #38: space content evidence

Evidence for all four slices of [Issue #38](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/38) and
[ADR-0109](../../docs/decisions/0109-space-content-framework.md): the data-driven space content, projected to a
real client (slice 1, `pr1/`), made real as blocks (slice 2, `pr2/`) and, in slice 3, discovered player by player and
pushing weightless players, with vessels tracked in the sky, proved with **two real clients** (`pr3/`, at the end of this
file). The operator's guide is [`docs/space-content.md`](../../docs/space-content.md).

## What is here

| Path | What it is |
|---|---|
| `SpaceContentWitness.java.txt` | The temporary client harness. It reports the sky the client **actually holds** and what its framebuffer **actually shows**. It is a `.java.txt` so no build tool picks it up, and the script copies it in for a run and restores the tree afterwards. |
| `../../scripts/space-content-smoke.sh` | The run. It boots a dedicated server and one real client under Xvfb, and a Python judge prints PASS or FAIL for every assertion. |
| `pr1/summary.txt` | The verdict of the committed run: 25 of 25 assertions. |
| `pr1/far.png`, `sun.png`, `rim.png`, `inside.png` | What the client drew at each stop. |
| `pr1/evidence-lines.txt` | The harness, content and diagnostic lines the verdict was read from. |

Re-run it with `SPACE_CONTENT_EVIDENCE=1 scripts/space-content-smoke.sh` (JDK 17, Xvfb).

## What the run shows

1. A real dedicated server boots the default pack: one type, nine regions, nine distributions and one curated
   rock, `refused=0`, generation 1.
2. A real client teleported into `voidcraft:space` holds exactly the sky the geometry predicts:
   - **far**, 10 km out: the Sun, planets and the Cradle as one dust entry of angular radius **0.29147 rad**
     (the prediction is `atan(3000 / 10000) = 0.29146`), and no individual rock;
   - **rim**, 600 m outside the disc: the dust entry (0.69481 rad) **and** individual rocks;
   - **inside**: the dust entry gone and the rocks in its place.
3. The server and the client agree **exactly** on which rocks the observer is told: 52 on the server, 52 on the
   client, no difference either way.
4. The framebuffer is not the End's violet skybox: it has thousands of bright pixels, four shots that differ from
   each other, and looking at the Sun adds thousands more (its disc and corona).
5. A restart on the same world changes nothing: the same counts, generation and fingerprint, the same 52 rocks at
   the same distances and levels of detail, and a byte-identical `space-objects.dat`.

## What it looks like

Looked at by the author, not asserted:

- `far.png`: a starfield and, on the horizon, the Cradle as a thin bright band: a 3 km disc seen edge-on from the
  slab's own plane, about 17 degrees either side of its centre.
- `sun.png`: the Sun as a clean yellow-white disc with a soft corona.
- `rim.png`: the dust band across the whole horizon with lit rock discs beside it.
- `inside.png`: a few large rocks shaded as lit spheres, bright on the side toward the Sun.

**One thing a reader should know.** The dust is a perfectly thin sheet, while the rocks fill the slab's 384 m
thickness, so in `rim.png` the rocks scatter above and below the band. The wire carries no region radius or
distance (that is the point of it), so the client cannot derive a thickness. It is a limitation of this slice and
is listed in `docs/space-content.md`.

## What it does not show

- **Frame times.** The client runs under Xvfb with Mesa's software rasteriser, so a frame time from it means
  nothing for a player's hardware and none is recorded. Slice 4 measured on the reference server and a real GPU (`pr4/`).
- **That it is convincing.** That is a judgement, and the four screenshots are what to judge it by.
- **Sodium, Iris or shader packs.** Only vanilla Fast and Fancy are covered here; the Sodium and Iris matrix is
  in `pr4/matrix/` (slice 4, ADR-0109 D14).
- **Anything built or simulated, in slice 1's run.** An asteroid is a direction and a size there. Slice 2's run
  (below) builds them; the ion current and vessels are slice 3.
- **The default pack's coordinates are not reachable on foot.** The Cradle Field is 150 km out for the reasons in
  ADR-0109 D3, so this run reaches it by a dev teleport.
- **Different worlds place rocks differently.** Each fresh world draws its own seed (58, 64, 61 and 52 rocks in the
  baseline of four runs), and identity is asserted *within* a world, across a restart.

---

# Slice 2: objects made real (`pr2/`)

`scripts/space-realization-smoke.sh` (with `SPACE_REALIZATION_EVIDENCE=1`) is the run, `SpaceRealizationWitness.java.txt`
its temporary client harness (the same `.java.txt` arrangement as slice 1's) and `scripts/space-realization-judge.py` the
judge: **70 of 70 assertions** in three stages on one machine, a dedicated server and one real client under Xvfb.

| Path | What it is |
|---|---|
| `pr2/summary.txt` | The verdict, one PASS line per assertion with the evidence it was read from. |
| `pr2/station-near.png`, `station-close.png`, `station-above.png`, `rock-near.png`, `wreck-near.png` | What the client drew at each stop. |
| `pr2/station-restart.png` | The station after a server restart, from a new client session. |
| `pr2/evidence-lines.txt` | The harness, server and diagnostic lines the verdict was read from. |

## What the run shows

**Stage A, a fresh world.** A client in spectator is teleported (`tp`, no ship) around the Cradle:

1. With nobody in the dimension nothing is held and no record exists.
2. Approaching, in turn, the station (radius 40, 9,016 blocks), the landmark rock (radius 24, 23,520 blocks) and the
   wreck (radius 22, 2,871 blocks): each is `ACTIVE` with the cause `PLAYER_RANGE` and `realized`;
   `/voidcraftdev space objects verify` finds **every block of the blueprint** in the world; the client is told
   **`SIMULATED`** for it; the client's own scene builder, fed the sky the client actually holds, **draws no glyph** for
   it and would draw one for an ordinary object; and **the same block counts reach the client's own level** (9,016 blocks
   round the station, 23,520 round the rock, 2,871 and **two chests** round the wreck).
3. Both of the wreck's chests hold items (read with `data get block`), and the client's level holds the chests.
4. 230 m from the station's edge, beyond the 160 m the client can see, the station is `ACTIVE` with the cause
   `HYSTERESIS`, its position is **readable** (so its chunk is loaded), the server's own count says all 36 of its chunks
   are resident, and `if loaded` is *false* there: the chunk is held at full status **without ticking**, which is what a
   level-33 ticket does and what only the renewed tickets can explain.
5. Retreating 3 km, the station is `RELEASING` with the cause `GRACE`, is gone after **10 seconds**, its chunk is
   **no longer loaded** a few seconds later (the tickets lapsed), and the client is told the station at its ordinary
   level of detail again: the glyph is back.
6. With `limits.max_active_objects` set to 1 and a reload, an object a player is at stays `ACTIVE` while a second demand
   is `DEFERRED` with `CAP_DEFERRED`, warned **once**; when the player moves to the second, the first (held by hysteresis
   alone) is evicted with `CAP_EVICTED` and the second is admitted.
7. A player standing **inside** the second object (teleported into its cells) is not built into: it is `ACTIVATING` with
   `OCCUPIED`, not realized, the cell they stand in is still air in the middle of an otherwise built rock, the wait is
   logged once; when they step beside it, it finishes.
8. A block a real client breaks in the rock (`startDestroyBlock` as a creative player) marks the rock `modified`.
9. The placer's busiest tick wrote **exactly 2,048 blocks**, its budget, and never more.
10. After the server stops, `space-objects.dat` is schema 2 with a record for every object built, the station and wreck
   realized and untouched, the rock realized and modified.

**Stage B, the same world restarted, the client back.** The records are exactly the ones the first run ended with and
nothing is held. The client first stands **inside the station's ring**, where the keep-out round a player overlaps the
ring's walls (blocks already built): the station's check finishes at once, it is `ACTIVE` and realized with no
`OCCUPIED` event, and the client is told `SIMULATED` with the player standing in it. The station and the wreck are **verified, not built again** (`RESTORED_FROM_SAVE`) and hold exactly the
blocks they did; the rock the client broke a block of is checked for chunks a crash lost and nothing is refilled (**one block still
missing**); **the restart wrote no block at all**; the client is told `SIMULATED` for the station again; and
`space-objects.dat` is **byte for byte** what it was.

**Stage C, no client.** A world whose `space-objects.dat` is garbage and one whose file is from a newer schema (99, with a
valid checksum): each file is left **byte for byte**, procedural placement is off, the log says the file was left in
place, and the curated objects continue.

## What it looks like

Looked at by the author, not asserted (every picture is dim: `voidcraft:space` has no ambient light, so an object is
lit only by its own light blocks and the lightmap's own floor):

- `station-near.png` (120 m from the edge): a flat ring seen side-on with a mast above and below it, the ring's lit
  windows a row of green panes, and the grey rocks of the Cradle's distant glyphs around it.
- `station-close.png` (30 m): the ring's windows read as separate lit panes with a ribbed rim above and below, and the
  mast's docking collar at its top.
- `station-above.png` (150 m above): a wheel: the ring, its spokes, a hub and the mast end-on.
- `rock-near.png`: a lumpy dark block rock, mottled with lighter tuff, with the planets' glyphs beside it; the rock's own
  glyph is gone.
- `wreck-near.png`: the same kind of structure, ragged: the lit windows are gone, and dark and reddish patches mark the
  plates that are burnt or missing.
- `station-restart.png`: the station after the restart, identical to `station-near.png`.

## What it does not show

- **Frame times.** The client runs under Xvfb with Mesa's software rasteriser, so a frame time from it means nothing for
  a player's hardware and none is recorded. Slice 4's measurements are in `pr4/`.
- **A hull trigger.** A hull cannot be spawned in production; `HULL_RANGE` is proved by in-process tests only.
- **Two clients.** One client; the two-player behaviour is an in-process test.
- **That it is convincing.** That is a judgement; the screenshots are what to judge it by. They are dark, and a station
  is a ring, spokes and a hub that a player will read as a station only from a distance; the interior was not
  looked at.
- **A client whose render distance is below the activation range.** It sees neither glyph nor blocks in the band
  between (ADR-0109 gaps).
- **A crash.** The restart is a clean one; the crash behaviour is the verification pass's unit tests.

---

# Slice 3: discovery, the ion current and vessels, with two real clients (`pr3/`)

`scripts/space-discovery-smoke.sh` (with `SPACE_DISCOVERY_EVIDENCE=1`) is the run, `SpaceDiscoveryWitness.java.txt` its
temporary client harness (the same `.java.txt` arrangement as slices 1 and 2) and `scripts/space-discovery-judge.py` the
judge: **88 of 88 assertions** (80 from slice 3 and 8 for the slice 4 `fly` phase: a hull under its own engines crosses the naked-eye range both ways and holds a rock by itself) in three stages on one machine, a dedicated server and **two real clients under two Xvfb
displays** (`:97` and `:95`), on a fresh flat world with a fixed level seed. The harness reports what each client
*actually received and holds*: it polls the receive counter every client tick and counts a sky it could not have seen
(`missed`), so "client B never held the key" is a statement about every sky B was sent.

| Path | What it is |
|---|---|
| `pr3/summary.txt` | The verdict, one PASS line per assertion with the evidence it was read from. |
| `pr3/a_s1_before.png`, `b_s1_before.png` | A and B 400 m from the Cradle's ion current, before anyone has entered it. |
| `pr3/a_s2_inside.png` | A inside the field. |
| `pr3/a_s3_glow.png`, `b_s3_noglow.png`, `a_s3_glow_hud.png` | A and B, 600 m out, looking the same way: A has discovered the field and B has not. |
| `pr3/a_s4_field.png`, `b_s4_box.png` | A at the field's rim after being pushed across it, and B in its glass box of water. |
| `pr3/a_s6_aboard.png`, `a_s6_vessel_far.png` | A inside the fixture ship's volume, and A 19,980 m away looking at it. |
| `pr3/a_s7_reconnected.png`, `a_sb1_restart.png`, `b_sb1_undiscovered.png` | A after a reconnect, A after a server restart, and C (a new player) after the restart. |
| `pr3/evidence-lines.txt` | The harness, server and diagnostic lines the verdict was read from. |

## What the run shows

**Stage A, a fresh world, A and B.**

1. *Discovery.* Both stand in spectator 400 m from the field's centre: neither client was sent the anomaly (five skies
   each, none skipped), the server has no discovery, and `space objects near` lists it as `hidden`. A steps into the field:
   **the server logs the discovery on the same tick as the teleport** (tick 1697) and **A's client holds it one tick
   later** (1698), as `SIMULATED` because it is inside; **B's client has never held it**, after skies it did receive.
   `space discoveries` counts one, A's. 600 m out, A's client holds the glow (`NEAR_FIELD`) and B's holds nothing, and
   the framebuffers agree: **75,987 violet pixels in A's, none in B's**, looking the same way.
2. *The push.* A, in survival in a full suit with a full tank, is put at rest in the field's centre (clear air, nothing else
   within 140 m) and the server's own `Pos` and game tick are read every second for 15 s, after 8 s of settling. A quadratic
   fit along the direction `space objects inspect` printed gives **0.3000 m/s^2** (20% allowed), 0.020 m across it and
   nothing vertical; health stays 20; **the server never rewound anyone** in the whole stage; a control, A weightless
   outside the field for the same 15 s, moved **0.0000 m**. B, put in a glass box of water 40 m from the centre in the same
   moment, **discovers the field on the tick of the teleport** and is not pushed (**0.000 m**).
3. *Vessels.* A real Valkyrien Skies ship (the fixture plate) is built in space and the operator-declared vessel is bound to
   it (`bound ... to ship#1`; again is harmless; an undeclared vessel is refused). Both clients, 19,980 m away, hold it
   (`IMPOSTOR`); A moved to 20,040 m **loses it** while B keeps it; **A inside the ship's volume is never sent it** in any
   sky since stepping in, and B is; unbound, it leaves B's sky and returns when rebound.
4. *Reconnect.* A's client is stopped and started again with the same name: its new session was told the anomaly it
   discovered in the first usable sky it was sent after joining (and holds it), and B's client is exactly as it was.

**Stage B, the same world restarted, A and a new player C.** The boot line says `2 discoveries, 1 vessel bindings`, the
same as stage A ended with. A is told the anomaly in the first usable sky it is sent (the second it receives: the first is the omission for the dimension it joined in), which the witness records and the judge checks; **C, who never discovered anything, is told nothing**
until it enters the field, where the server records it on the tick of the teleport (a third discovery, the earlier two
kept). The bound ship resolves again once it is loaded and A, 19,980 m away, is told it.

**Stage C, no client.** A corrupt `space-objects.dat`, one from schema 4 (newer than this build reads) and a hand-built
**schema 2** file with one object state: the corrupt and the newer file are left **byte for byte** with procedural placement
off and the curated anomaly still listed; the schema 2 file is read as one record with no discoveries and no bindings,
`space activity` reports `records=1/65536`, and **nothing is written** (the file is byte for byte what it was).

## Live mutations

Each changed one thing in the server and ran the relevant phases; the judge must fail.

| Mutation | Phases | Result |
|---|---|---|
| The anomaly told to every observer (`if (false)` for the discovery check) | discovery | **Killed**: 7 assertions fail, among them "B's client never held it" and the framebuffer comparison. |
| The push doubled | push | **Killed**: the fit reads 0.40 m/s^2 against 0.3 (A leaves the 96 m field part-way). |
| A swimmer counted as weightless (the `inWater` clause removed) | push | **Survived**: B is still not pushed, because B stands on the box's glass floor, so the hook sees contact and the drift check is not tracking. B's box therefore proves "a player held by something is not pushed", not the water clause on its own; that clause is ADR-0107's and was not changed. |
| The push applied before the drift check instead of after | push | **Survived**: all 24 assertions pass. The order is a convention of this record and not a requirement of the as-built design (the check is told about the push through the line, not the impulse). The ADR says so. |

## What it looks like

Looked at by the author, not asserted:

- `a_s3_glow.png`: a soft violet disc with a bright, smooth corona ring around it, centred in the frame, with the Cradle's
  rocks seen through it. It is findable against the stars without being a body. `b_s3_noglow.png`, the same view from B, has
  nothing there.
- `a_s2_inside.png`: inside the field the client draws no glyph (the world is what shows it) and the sky is stars and rocks.
- `a_s4_field.png`: at the field's edge after being pushed across it: the disc's edge and the glow fill the left of the frame.
- `b_s4_box.png`: B in the glass box, looking out through the panes at the rocks, with a layer of water at the bottom.
- `a_s6_aboard.png`: the plate's top surface from within, and the Sun. `a_s6_vessel_far.png`: the vessel is a single 2 by 2
  pixel point at the centre of the frame, in the hull's colour (`#C9D3DE`); it is a point because it is 10 m across at 20 km.
- `a_s7_reconnected.png` and `a_sb1_restart.png`: the same glow as before, from 300 m. `b_sb1_undiscovered.png`: C sees none.

## What it does not show

- **Frame times.** The clients run under Xvfb with Mesa's software rasteriser, so a frame time from it means nothing for a
  player's hardware and none is recorded.
- **That it is convincing.** That is a judgement; the screenshots are what to judge it by.
- **The pulse.** A still image cannot show a slow opacity swing; the factor is tested in `SkySceneTest`.
- **A hull pushed.** It is not built (ADR-0109 gaps). Vessels the server builds came with Issue #414 (`scripts/vessel-spawn-smoke.sh`); this run's
  fixture ship is a plate made by a dev command and bound by hand.
- **A real deck.** A one-block plate has no deck to stand above: the Ship API's own "aboard" rule asks whether a player is inside a
  ship's volume, so A is put inside the plate's.
- **The renderer matrix.** Only the vanilla renderer: Sodium, Iris and a shader pack are in `pr4/matrix/` (slice 4).
- **Two clients on the same server at once beyond two.** The byte bound for a crowd is an in-process test.

---

# Slice 4: measurements (`pr4/`)

The benchmark, the reference-server runs and the renderer matrix are described in `pr4/README.md`: what each measured, on which machine,
by which command, and what it does not show. The earlier three live proofs were re-run on slice 4's final code (25 of 25, 73 of 73
and 88 of 88 here), and their evidence above was refreshed by those runs; `scripts/vessel-spawn-smoke.sh` was re-run too (44 of 44, its log not committed: Issue #414's evidence stands).
