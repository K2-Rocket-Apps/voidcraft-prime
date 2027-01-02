# Transporter beam look: implementation plan

**Goal:** the transporter's beam as a volume of light that lights the room, takes the body apart and builds it again,
with the server's timing unchanged. Issue #1114.

**Architecture:** `TransportEffects` keeps the events, the clock, the cues and the hide, and answers
`scenes(camera, partialTick)`: a list of `TransportScene`, one a transport. The package `…client.transporter.look` draws
scenes into `LightLayer`, as `…client.tractor.look` draws tractor beams. What is drawn today moves to
`PlainTransportBeam` and is the fallback.

**Spec:** issue #1114; master plan sections 14.2 to 14.8.

## Global constraints

- Minecraft 1.20.1, Java 17, GLSL 150. Core shaders register only through `CoreShaders`.
- The sequence is 60 ticks with the commit at 32. No rule changes.
- The passenger is hidden from tick 31 to 33 and never drawn in two places.
- `ClientShips.engine().renderShipToWorld` is the only way from a deck to the world; the camera is subtracted in `double`.
- At most 1.0 ms a frame (p95) for one transport, 3.0 ms for four. Nothing is drawn or copied with none.
- Every accessibility and Transporter setting keeps its meaning.
- No `--write-locks`, `--refresh-dependencies` or `--write-verification-metadata`.

## Who owns what

Two lanes work at once in two worktrees. **Neither edits the other's files.**

| Lane L, logic and tests (Opus 5.5) | Lane V, look (Opus 5.6) |
|---|---|
| `voidcraft-model`, `voidcraft-application`, `voidcraft-adapter-fabric` | `…client/transporter/look/**` |
| `TransportEffects`, `PlainTransportBeam` (new), `BeamDeck` (new), `TransporterBeamParticle` | `DissolveBufferSource`, `DissolveRenderTypes`, `DissolveShaders` |
| `TransportEffectTimeline` and its test, `VoidcraftClientBootstrap` | `shaders/core/transporter_*` |
| docs and the ADR amendment | `TransporterEquipmentRenderer` (the cone only), `verification/transporter-beam/**` |

`TransportScene` is the contract. Either lane may ask for a change to it; neither makes one alone.

## Lane L

### L1: the cycle event names the deck (wire version 4)

`TransportCycleEvent.Leg(UUID passenger, Optional<End> from, Optional<End> to)` with
`End(WorldPoint at, Optional<Deck> deck)` and `Deck(long ship, double x, double y, double z)`: the engine's ship id, as
every other packet names a ship, and the feet in the coordinates `renderShipToWorld` takes. `at` stays, for a client
without that ship. Raise `MAX_BYTES` to what 16 legs with both decks need. Decoding refuses a bad version, a number that
is not finite, and too many bytes. `seenFrom` still sends a viewer only the ends near them. The broadcaster fills the deck for a
ship anchor and leaves it out for a world anchor.

Tests: round trip with and without decks; 16 full legs fit; refusals; a viewer near one end is told neither the other's
place nor its ship; a moving ship's `at` follows her.

### L2: the timeline by fractions, and aborts

- `sourceColumn`, `destinationColumn`, `vignette` and `flash` take a `double` tick. At whole ticks they keep today's values.
- An abort never brightens anything. New: `cutShare(double since)`: 1 at 0, falling smoothly to 0 at 12 ticks. The source
  column after an abort is its strength at the cut times this, and `sourceRing` and `ribbons` likewise.
- `dissolve(tick, committed, cut, since)`: after an abort it starts from what it was at the cut and falls to 0 by 12 ticks.

Tests: for every cut from 0 to 31 and every quarter tick after it, column, ring, ribbons and dissolve never rise and end
at 0 (this fails today for cuts from 13); no step over 0.12 between quarter ticks; the whole-tick table is unchanged.

### L3: scenes

`public static List<TransportScene> scenes(Vec3 camera, float partialTick)` in `TransportEffects`: the nearest 16
transports and at most 24 stands. An end with a deck is placed through `renderShipToWorld` this frame, its `up` turned
with her; a ship hidden from the player (`hides`) has no stand; without the ship, `at` and the world's up, smoothed
between updates. `BeamDeck` looks overhead once a tick: up to 7 cells above the feet in the level's stored blocks, an
emitter facing down gives its lens (the cell's top less the plate), otherwise the first block with collision, otherwise 7.

`Dissolve` becomes `(double progress, boolean leaving, float seed, float[] edge, Vector3f up, TransportScene scene)`, and
`dissolveOf` answers for the whole time a passenger is in a transport, also where `progress` is 0, so that light can
gather on them first. `hides` is unchanged.

`TransportEffects.register` calls `TransporterLook.registerAll()`. `PlainTransportBeam` holds today's column, ribbons, rings,
disc, HUD and particles, drawn only while `TransporterLook.loaded()` is false, with a budget of 64 particles for each
passenger and the cap of 512 kept.

Tests: pure parts without GL (overhead search over a fake column; smoothing; the scene of an abort, a commit, a late
join); the architecture and boundary gates.

### L4: docs

`docs/transporters.md` (what it looks like), ADR-0152 Amendment 29, `CHANGELOG`/README counts only if a gate asks.

## Lane V

### V1: preview rig

`verification/transporter-beam/`: `TransporterBeamRig.java.txt`, put in for a run and taken out after it. It builds a
dark room with a pad and an emitter, stands a passenger there, and feeds `TransportScene`s at chosen ticks. Pictures from
three sides and from first person. Shaders are loaded again without a restart.

### V2: the beam and its light

`TransporterShaders`, `TransportFilm` (pure: what is drawn at each tick, for a running, a committed and an aborted
transport), `ColumnPainter`, `transporter_column`, `transporter_mote`, `transporter_shine`. The film's curves have tests.

### V3: the body

The sweep measured along `up` from the feet with the camera's turn undone; the outline's light before the dissolve; a
white-hot edge; the silhouette that forms before the body does. The same through the hands.

### V4: transfer, first person, emergency and involuntary

The thread, the ring over the deck, the shimmer from inside, amber waves, torn strands; every setting.

## Together

Merge L into the branch; run the rig through real events; a moving, tilted ship; space and day; four at once; the
settings; the fallback; the GPU cost. `./gradlew build`. Opus 5.5 reviews the whole branch and everything it finds is fixed.

## Review focus

- A late joiner first hears of a transport at tick 40: no thread, ring or flash is replayed.
- An abort and a new ENERGIZE on the same pad within a second: two scenes at one place, neither jumps.
- A passenger who logs out, or whose ship unloads, part way: nothing is left in the air.
- A viewscreen (`RenderPass.secondary()`): drawn in it, no per-frame state changed by it.
- The game paused or the server lagging: the clock holds and does not run past the commit.
