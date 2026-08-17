# Issue #22 — the presentation half: client shield impact renderer and bridge feedback

Owner: [Issue #22](https://github.com/CrazyMan28/voidcraft-prime/issues/22).
Decision record: [ADR-0023](../../docs/decisions/0023-client-shield-impact-presentation.md).
Prior half: [ADR-0022](../../docs/decisions/0022-shield-frequency-warfare-and-impact-feedback.md)
and [`../issue-22-shield-frequency`](../issue-22-shield-frequency/README.md).

ADR-0022 delivered the authority and recorded two absences: no rendered exterior effect, and no
Fabric surface consuming `ShieldImpactPresentation`. This change closes both. It adds no
simulation, no authority rule, and no balance number — every value it renders is read from an
already-committed outcome.

## What landed

- **Ship-local anchoring** (`ShieldImpactSurface`, `ShieldSurfaceAnchor`) — a committed impact's
  model-space point is projected onto the struck region's face of the *same* `ShieldFieldGeometry`
  the classifier selected with, clamped into that face, and carried on `ShieldImpactEvent` and
  `ShieldImpactProjection`. That is the entire public-contract extension, and Issue #22's own
  acceptance criteria ask for it twice.
- **No representable bubble** — `ShieldRippleSpec` names one region and one face anchor;
  `ShieldRippleGeometry` can only emit a flat annulus built from that face's two tangents;
  `ShieldSurfaceAnchor` and `ShieldFeedbackTuning` refuse a radius cap that could reach the face's
  own half-extent.
- **The renderer** — `voidcraft-adapter-vs-client` is populated for the first time with the client
  render-transform lookup and the ship-local-to-world geometry; the blaze3d draw calls sit in
  `voidcraft-adapter-fabric-client`, so no `module-rules.txt` `permit` line was needed.
- **One bounded event channel** — `voidcraft:shield_impact`, exactly 47 bytes, sent once to players
  within 192 m in the struck ship's dimension. No attacker or defender frequency, no energy, no
  bypass permille, no `ShipKey`.
- **Bounded client work** — one effect per `(ship, region)`, severity-raising coalescing that does
  not restart the ripple, per-ship and total caps, and a client-owned tick clock so a frozen world
  still expires effects.
- **The colour accessibility path** — `ShieldImpactPalette` and `AlertPalette`, with an Okabe–Ito
  colour-safe ramp that separates by luminance as well as hue; the Issue #19 console border now
  pulses in the viewer's own colour rather than a hard-coded red.
- **Bridge, window, viewscreen** — HUD edge flash, bounded deterministic HUD shake, an always-present
  text status, a positional impact sound, and the same status on `BridgeViewportScreen`.
- **`/voidcraftdev shield hit`** now resolves energy as well as classifying, so one command visibly
  exercises the whole path; `fixture install` refits the shield field box to the ship's real block
  extent through the existing `ShieldCommands.setGeometry`.

## Live runs performed

Both of this repository's runtime smokes were run against this change and passed; their captured
summaries are in [`evidence/`](evidence/). They are machine-written run output, so they are
excluded from the formatter gate for the same reason every prior issue's evidence is.

| Run | What it proves here |
|---|---|
| `scripts/dedicated-server-smoke.sh` | the headless dedicated server loads the common entry point with the new impact hook and transport composed, saves, and shuts down cleanly, with no client-only class on its classpath — the split this feature's client/server division depends on |
| `scripts/client-smoke.sh` (Xvfb, software rendering) | the client entry point runs with the new networking receiver, world-render hook, and HUD overlay all registered; the OpenGL context and startup resource reload complete; no render-thread exception and no Voidcraft class fails to load |

## Honest absences

Recorded in full in ADR-0023's "Honest gaps". The two that matter most:

1. **No live two-client verification, and no visual verification of a ripple.** The two smokes
   above are the ceiling of what this environment can drive: they boot a server and a client and
   assert clean startup and shutdown, but nothing here can join a world, assemble a Valkyrien
   Skies ship, run `/voidcraftdev shield hit`, and look at the result — that needs a driven GUI
   and a real display, and this host has neither (the client runs under Xvfb with llvmpipe and no
   audio device). So the coordinate maths, the bounds, the wire format, the caps, and the
   accessibility decisions are proved by tests, and nobody has *seen* a ripple. This is the same
   posture Issues #12–#22 recorded for their own live runs, and it is the largest gap in this
   change.
2. **World-camera shake does not exist.** HUD, console, and viewscreen surfaces shake; the player's
   view does not, because moving it in 1.20.1 needs a `Camera` mixin and there is no display here to
   verify one against.

Also unchanged from ADR-0022: weapon integration still does not call the resolver, and
sensor-discovered attacker frequency (Issue #35) still does not exist.

## Commands

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
./gradlew :voidcraft-model:test --tests 'dev.voidcraft.model.shield.*'
./gradlew :voidcraft-domain:test --tests 'dev.voidcraft.domain.shield.*' \
  --tests 'dev.voidcraft.domain.station.ShieldStationHandlersTest'
./gradlew :voidcraft-replication:test --tests 'dev.voidcraft.replication.shield.*'
./gradlew test --tests 'dev.voidcraft.client.*' --tests 'dev.voidcraft.adapter.vs.client.*' \
  --tests 'dev.voidcraft.adapter.fabric.shield.*'
./gradlew build
./gradlew checkFormat checkArchitectureSources checkArchitectureBytecode verifySelectedPins
```

## New and extended suites

| Suite | Proves |
|---|---|
| `ShieldImpactSurfaceTest` | face planes, right-handed bases, clamping, and a radius cap strictly inside every face on every box shape |
| `ShieldRippleGeometryTest` | positions transform as positions and directions as directions; the band stays flat, closed, correctly sized, and local to its face on a ship translated tens of thousands of metres and rotated on three axes; and camera-relative coordinates survive the renderer's `float` cast a million blocks from the origin, where absolute ones do not |
| `ShieldImpactRenderBenchmarkTest` | per-frame vertex work is a constant of the caps and reaches that ceiling under 64 ships at ten impacts each per tick |
| `ShieldImpactEffectsTest` | lifetime, coalescing without restart, monotonic severity and a collapse flag that is never walked back, the newer impact's position winning, per-ship and total caps with oldest-first eviction proved where nothing can expire instead, reconnect clear, accessibility damping including reduced motion holding the ripple at final radius, and a `NONE` outcome storing nothing at all |
| `ShieldImpactBroadcastPolicyTest` | a fully bypassed impact is never put on the wire, and every drawable severity is |
| `ShieldImpactPaletteTest` | distinct colours, a genuinely different colour-safe ramp, luminance separation of the urgent steps, alpha floor, alert ramp |
| `ShieldImpactPacketTest` | exact 47-byte cost, burst throughput, exact round-trip including far-from-origin shipyard coordinates, quiet refusal of unknown ordinals, and structural inability to name a frequency/energy/bypass/ship key |
| `ShieldPowerSystemTest` (extended) | the committed event carries the server's own anchor; a wild impact point is clamped, not trusted; a point-less impact anchors at the face centre |
| `ShieldStationHandlersTest` (extended) | three different shield kinds in one tick do not supersede each other; same kind on two regions does not coalesce; a mid-tick lease transfer refuses the stale holder; a disconnect keeps commanded state and the reconnect must re-acquire |
| `ShieldPowerReplicationTest` (extended) | the projection carries the server's clamped anchor and a cap that cannot describe a ship-enclosing field, and stays a fixed-size row of primitives, enums, and one `ModelPoint` |
