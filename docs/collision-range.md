# Collision test range (issue #659, A6)

This developer range measures real Valkyrien Skies motion on a dedicated server. It adds no damage, contact detector,
physics correction, or player feature. A1 (#644, ADR-0166) measured what the pinned engine reports about contacts
with it; A2 owns production witnesses. #599 remains open, so this tool makes no capital-readiness claim.

## Commands

Enable the normal developer suite and use permission level 4. All coordinates, velocities (m/s), and angular
velocities (rad/s) are on world axes. A launch normalises orientation to world axes using the same supported VS
teleport command that the existing test-ship turn seam uses. No VS type leaves its adapter.

```
/voidcraftdev collide fixture <stone|bedrock|step|ramp|wall|overhang|thin|water> <x> <y> <z>
/voidcraftdev collide hull <hull_plate|belt_armor|capital_hull_plate|capital_armor|slag|canopy_glass|structural_rib> <x> <y> <z>
/voidcraftdev collide status
/voidcraftdev collide where <ship>
/voidcraftdev collide record <1..10000 ticks>
/voidcraftdev collide drop <ship> <height above range pad> [vy]
/voidcraftdev collide ram <ship> <target-ship> <speed> [offset x y z] [spin wx wy wz]
/voidcraftdev collide ram <ship> <x> <y> <z> <speed> [offset x y z] [spin wx wy wz]
/voidcraftdev collide graze <ship> <target-ship> <speed> <angle-deg>
/voidcraftdev collide target <ship> <stationary|away|toward|opposing|spin|raise> <value>
/voidcraftdev collide rest <ship>
/voidcraftdev collide carve <ship> <1-10000> <front|side>
/voidcraftdev collide stop
/voidcraftdev collide reset
```

Use the ship# reported by `status`, once discovery has completed. Numeric ship targets and coordinate triples are
distinct forms; malformed, repeated, trailing, non-finite and out-of-bound arguments are refused before mutation.
Speed is bounded to 1,000 m/s, spin components to ±10 rad/s, offsets to ±256 m and drop height to 256 m. These are
tool resource limits, not promises about what the engine can detect. Graze rotates the aim direction horizontally
by 0–90 degrees. Moving targets use +Z for away and −Z for toward. Opposing also moves along −Z but
turns the target 180 degrees so its bow faces the rammer. Raise stages a ship 0–256 metres higher at rest.
Spin is about world Y. Rest only observes:
it does not pin the body, zero its velocity or prevent a collision from changing it.

`record` sets the next case's duration (default 400 game ticks). A launch/rest starts one recorder, limited to two
bodies. Stop/reset abort an unfinished case, which the acceptance judge refuses as incomplete. Drop requires a
range-owned solid pad under the ship, sets her lowest cell to the requested height above its surface and releases
her with `vy` (default zero). Supplied ships' blocks are never changed, except by `carve` (Issue #666, B8): it removes
up to the given number of a ship's occupied cells, outermost layer first, from her +z face (`front`) or her +x side
(`side`), without drops, and is accepted while a case records, which logs a `carve` row at that tick. The uniform material plates are 7×7×1,
assembled through the existing test assembler; capital *material* on this plate is not a capital-sized hull.

Fixtures require empty world cells. Pads are 33×33; a step adds one layer to its forward half, the 45° ramp rises
one block per forward metre, the wall is three blocks thick, the thin wall one, the overhang has a roof and one
supporting wall, and the pool has a solid bottom and sides. Use `execute in voidcraft:space run ...` for space
fixtures. Water in zero gravity is a fixture observation, not a claim about water physics. Reset restores only
unchanged range terrain or cells already back to their original state, deletes only ships the range created,
and releases only chunk tickets the range acquired. Changed foreign blocks are retained and reported as incomplete
cleanup, with the ledger retained for a retry.

## Evidence and limits

Reports are under `build/reports/runtime/collision-range/`. Each JSONL file begins with schema, command, speed,
dimension, duration and body ids; physics rows retain the raw immutable pose, velocities, spin, mass, source game
tick, per-body step, common physics callback step, monotonic elapsed nanoseconds, and transformed hull bounds.
Schema 2 timestamps each physics observation when published, before game-thread draining; the end row retains
elapsed nanoseconds from before selection began. Block rows retain a whole-hull
count/digest and the selected struck face's region digest every game tick. Resting whole-hull digests are cached
and invalidated by bounded structure-change regions; the face read is at most 729 cells. No whole hull is scanned
every tick. Initial census is limited to 1,000,000 extent cells; oversized cases are refused explicitly.

The physics queue and writer queue each hold at most 8,192 records. Reports are limited to 160,000 rows, 128 MiB
each and 64 per server lifecycle. Overflow, stale incarnations, missing data and I/O errors cannot produce a passing
recording. The writer drains off the game thread and publishes its `.jsonl` name only after closing; unfinished
files keep `.partial`. Recorder tick time is reported as mean/max nanoseconds; it runs only during a case.
Keep raw JSONL/logs with the judge output and environment JSON (commit, seed 659, Java, host and backend config).
These timings are from the machine named in that JSON, not reference-server budgets.

Schema 3 (#644, A1, [ADR-0166](decisions/0166-engine-contact-feasibility.md)) adds `contact` rows: what Valkyrien
Skies' own `@VsBeta` collision events reported for the recorded bodies, copied on the physics thread
(`VsNativeContacts`) and written raw: phase (`start`/`persist`/`end`), the common physics step, capture time, the
engine's dimension id, both bodies (`ship#N`, or `engine#<id>` for a body Voidcraft does not track, such as the
ground), the engine's point count and up to 16 points (position, normal, separation, relative velocity). The three
listeners exist only while a case records. The queue holds 8,192 events; `contactsDropped` on the end row counts
refusals and the judge fails a schema 3 recording that lost any. On the default backend (`KRUNCH_CLASSIC`) the
engine reports no contacts at all, so these rows are evidence, not a witness: the judge's proxy below is unchanged.

Before a production witness (A2), **contact is a labelled proxy**, not an invented native witness: hull bounds come within four metres
of the target's surface and the next measured normal velocity drops by at least 20%. The speed comparison uses
the measured pre-response velocity magnitude, with tolerance `max(0.75 m/s, 10% commanded)`. Moving ship targets
use their observed surface at the same common callback step, with at most 5 cm transverse separation: the real
45° fixture responds with about 1.2 cm between the hull bounds, before interpenetration. This range reports a miss/tunnel or missing contact
as failure; it never fabricates an impact or smooths a violent launch.

The judge requires consecutive per-body physics steps and coverage at both ends of the game-tick recording.
Game and physics clocks are independent: vanilla catch-up can advance 45 game ticks between adjacent physics
steps without a corresponding wall-clock pause. Schema 2 requires monotonic coverage within one real second at
either end and no gap longer than two real seconds. Missing, negative, non-increasing or after-end timestamps fail.
Schema 1 retains its conservative 20/40-game-tick limits; old failures are never retroactively reinterpreted.
The 10,000-tick rest case additionally requires unchanged whole-hull count/digest and low measured velocity.
Misses compare both bodies at the same common callback, including multiple physics steps inside one game tick.
A partial first/last callback is compared against the nearest peer with conservative linear/angular-motion padding;
unmatched interior callbacks fail.

## Running it

Run nothing else under Gradle while any smoke is running. Java 17 is required.

```
scripts/collision-range-smoke.sh
COLLISION_REPEATS=1 scripts/collision-range-smoke.sh drop miss speed5 speed10 speed30 speed100 commands
scripts/gate-failure-experiments.sh --collision-only
python3 scripts/test_collision_range_judge.py
```

The default runs drop, 10,000-tick rest, miss, 5/10/30/100/300 m/s and all-command coverage three times, prints PASS/FAIL
per assertion and reports the measured speed variance/spread. Each run uses a fresh world, a random loopback port
and preserves the existing server config/properties/EULA bytes. The minimal offline protocol participant only
keeps a player connected for VS physics activation; it produces no evidence and judges nothing.

`COLLISION_CLIENT=1` additionally starts one real development client under a free Xvfb display from :101 upward,
uses it only as a spectator camera, and retains PNG framebuffers. It requires Xvfb and Pillow. No test here uses
the occupied :89–:100 displays. Existing `scripts/client-smoke.sh` separately verifies client startup.
With `COLLISION_VIDEO=1` as well, the camera stands side-on to each case and the whole run is filmed to
`crashes-<tag>.mp4` (frames grabbed with Pillow and encoded by a system ffmpeg, or the one the `imageio-ffmpeg`
package ships). CI's `collision-video` job (Actions -> CI -> Run workflow, `collision_video`) runs exactly that on the
shared runner and keeps the video as an artifact.

### B4 ground-crash damage cases (#651)

Naming any `b4-*` case writes `gate.shipTerrainDamage=true` and a calibration (1 EU per kJ) into the run's
`config/voidcraft-collision.properties`. That file is restored on exit, and every ground case in the same run can
then damage.

Each case drops a range hull onto a pad in the overworld. The case reads `/voidcraftdev collision stats` before
and after the drop, and its row records the slices committed, the joules and the cells crushed.
`b4-drop-stone-1` must crush nothing. The others (`b4-drop-stone-10`, `-40`, `-80`, `b4-drop-dirt-40`) must
crush at least one cell. The camera films the pad from the side.

### Real hulls (#651, #669)

`collide shields <ship> off|on` stands a ship's whole shield down, or raises it, through the shield system's own ON/OFF
control (a server-origin `setEnabled`, as Tactical's key does). A real hull's bubble takes a crash while any face is up
(`DamageEngine.contactDefenseUp`), so these cases stand it down first; C5 (#672) is the shield-against-body case.
`drop` on a ship with no range pad under her anchor column falls back to the world's own ground there (the
motion-blocking heightmap of a loaded chunk).

`b4-hull-endeavour-40` and `b4-hull-strake-40` spawn the ship in the overworld with `ship spawn`, stand her shields
down, and drop her 20 m onto the ground at 40 m/s; they are judged as the B4 cases are (cells crushed and a slice
committed). `c2-hull-endeavour-10`, `-30` and `-100` spawn an Endeavour and a Strake 200 m apart in `voidcraft:space`,
stand both shields down, and ram the Endeavour into the Strake at rest; they are judged as `c2-ram-plate-40` is (both
hulls commit work). Each case ends with `ship despawn all`.

### B8 mass feedback cases (#666)

`b8-coast-strake`, `b8-coast-endeavour` (spawned in `voidcraft:space` and set coasting at 5 m/s) and
`b8-contact-strake`, `b8-contact-endeavour` (spawned resting on the overworld ground) each record 300 ticks while the
driver carves 1 and 100 cells from the bow and then 5,000 from the side. `python3
scripts/collision-mass-feedback-analyze.py build/reports/runtime/collision-range/feasibility-<tag>.json` prints the
table: the engine's mass and the body's speed, momentum and spin either side of the step where its mass changed, and
the residual motion of a fixed block opposite both cuts, including rotational velocity. Endeavour carries a
5,000-block sacrificial side load because the stock hull is smaller than the requested cut. Incomplete recordings,
partial removals and missing mass changes before the next carve fail the judge. Run `b4-bedrock-strake-80`
separately to check repeated two-unit commits, the pulse budget and rebound speed. See the
[measurements](../verification/collision-mass-feedback/README.md) and [ADR-0179](decisions/0179-collision-mass-feedback.md).

### A1 feasibility cases (#644)

```
COLLISION_REPEATS=1 scripts/collision-range-smoke.sh a1-ground a1-slide a1-wall a1-thin a1-overworld-wall a1-ships \
    a1-ship-speed a1-blocks a1-unloaded a1-endeavour a1-strake
COLLISION_BACKEND=KRUNCH_JOLT COLLISION_REPEATS=1 scripts/collision-range-smoke.sh a1-ships ...
COLLISION_WORLD_RESIDENCY=false COLLISION_REPEATS=1 scripts/collision-range-smoke.sh a1-unloaded
python3 scripts/collision-feasibility-analyze.py build/reports/runtime/collision-range/feasibility-<tag>.json
python3 scripts/collision-feasibility-analyze.py --compare <manifest-a.json> <manifest-b.json>
```

`a1-*` cases are measurements, not acceptance: they are not passed to the judge. Each recording is listed, as it
completes, in `feasibility-<tag>.json` beside the server log. `COLLISION_BACKEND` runs on another of the pinned
engine's backends (`KRUNCH_CLASSIC`, `KRUNCH_PHYSX`, `KRUNCH_JOLT`) by rewriting `run/config/valkyrienskies/
vs-core-server.toml` for the run and restoring it; `COLLISION_WORLD_RESIDENCY=false` boots with Voidcraft's own
world-chunk tickets (ADR-0030) off, so a hull can reach terrain nobody holds loaded. `collide status` also prints
each range hull's shipyard box, which `a1-blocks` uses to remove blocks from a hull in flight with a vanilla `fill`;
`collide where <ship>` prints any ship's world anchor (read only), which the hull dives aim from.
`a1-ship-speed-waited` waits 6 s after both hulls are active before the ram: inside the engine's 5 s load freeze a
struck hull is held (ADR-0166 F9).
The committed evidence and what it shows are in
[`verification/collision-feasibility/`](../verification/collision-feasibility/README.md).

The seeded gate makes a disposable source copy, halves the actual launch velocity without changing the command,
runs the real speed10 smoke and requires the judge to fail specifically on measured speed. The ordinary gate
experiment suite runs the judge's negative tests; `VOIDCRAFT_LIVE_GATE_EXPERIMENTS=1` also runs this live source
mutation. It never adds a fault flag or fake success path to production code.

### A2 collision witness cases (#645)

Run on the pinned Classic backend with `scripts/collision-range-smoke.sh a2-wall a2-ships a2-thin a2-ground
a2-timescale`. The speed cases let each hull leave the five-second load freeze before launch. The harness sets
the collision cap to 300 m/s for these cases and restores the operator's file on exit. It retains the raw physics
rows and writes `collisionWitness` and `witnessStats` rows from the server's production tracker. It checks the
contact plane and world normal for the wall and the stationary target, the step and frame provenance, refusal
above the supported speeds, absence of new impacts at rest, and refusal on a ring overrun at timescale 0.1.

The witness rows name the sweep and response steps independently. A configuration value records the backend
requested at launch. Use the saved server log and environment file to audit that setting. `witnessStats` records
candidate work, processing time and ring occupancy as bounded per-tick aggregates.

### Endeavour impact measurements

See [the reproduction commands and measurements](../verification/endeavour-collisions/README.md).
The range refreshes its census after a committed damage transaction, including edits silent to structure
listeners. A recorded CONTACT produces a `crush` row for each committed participant with spent joules,
area, pressure, scan and mutation counts, affected components and their health changes. `bowDepth` counts
layers from the original local +Z limit and is meaningful only for bow-first runs. A fresh field or
remnant can keep a cell non-air after the hull block there was destroyed.

### Progressive Endeavour acceptance

Run the dedicated server cases on separate disposable worlds. Each group owns the Gradle outputs.

```bash
COLLISION_REPEATS=1 scripts/collision-range-smoke.sh endeavour-offset-100 endeavour-pair-{2,5,10,30,50,100,200,300}
COLLISION_REPEATS=1 scripts/collision-range-smoke.sh endeavour-wall-{2,5,10,30,50,100,200,300}
COLLISION_REPEATS=1 scripts/collision-range-smoke.sh endeavour-mountain-100
```

The offset case sends the rammer one metre above a stationary opposed Endeavour. Wall cases use
a thick stone target in space. Cliff cases use stone in gravity. Mountain cases generate a normal
overworld, locate jagged peaks and survey a rising approach. No blocks are placed in the mountain.
Report the witnessed normal speed, including changes from gravity and drag. The inspector accepts
an explicit episode ID so that a later soft touch cannot silently replace the primary solve.

The analyzer accepts historical traces in measurement mode. The range also passes `--acceptance`
to check actual progression, subsystem strikes, the response ceiling, balanced per-cell work and
safe settling. Every `timing` row measures elapsed tick work through the bootstrap end callback,
including recording overhead. The final tick closes the report before this callback can write its
timing. The dedicated camera is a real game client. The protocol participant keeps physics active.
See [results and qualifications](../verification/progressive-collisions/README.md).
