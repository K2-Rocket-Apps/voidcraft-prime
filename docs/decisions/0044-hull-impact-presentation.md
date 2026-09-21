# ADR-0044: Hull impact presentation — a narrow committed event, not a `DamageShipProjection` wire path

- **Status:** **Accepted** — the presentation Issue #158 specified: a committed hull hit reaches
  clients as one located spark/debris burst per hit, on a channel of its own, broadcast broadly like
  `ShieldImpactPacket` but carrying only coarse, visually-inferable detail; a seat holding
  `CommandDomain.DAMAGE_CONTROL` on the struck ship additionally receives the struck system's type.
  No aggregate ship health value exists anywhere in this change. Proved by model, replication,
  packet, broadcast, bootstrap-hook, and client-effect-store unit tests on every `./gradlew build`,
  and by a real client-driven manual verification pass — see *What was verified* below.
- **Decision date:** 2026-09-21
- **Owner:** [Issue #158](https://github.com/CrazyMan28/voidcraft-prime/issues/158)
- **Prerequisites:** [ADR-0002](0002-boundaries-authority-tick-thread-model.md),
  [ADR-0023](0023-client-shield-impact-presentation.md),
  [ADR-0029](0029-beam-fire-presentation-and-combat-verification-harness.md)
- **Verification harness:** `HullImpactFeedbackTuningTest`, `HullImpactProjectorTest`,
  `HullImpactPacketTest`, `HullImpactBroadcastTest`, `HullImpactBroadcastHookTest`,
  `HullImpactEffectsTest`, `HullImpactSparkBudgetTest`, on every `./gradlew build`; real client
  screenshots in [`verification/issue-158-hull-impact-vfx/`](../../verification/issue-158-hull-impact-vfx/README.md)

## Context

Issues #23/#24 landed hull damage as simulation: `DamagePipeline` resolves and commits real block
and component destruction, and `DamageProjector`/`DamageShipProjection` exist as an
observer-gated aggregate ledger (incoming/residual energy, mutation units, partition) — but with no
wire path and no client consumer. Destroyed blocks render for free through Minecraft's own chunk
sync; nothing else does. A hull hit was, and remains after this change, the only committed combat
outcome in Voidcraft with no located client effect.

This ADR closes that gap and changes nothing in `DamagePipeline` or `DamageShipProjection` — Issue
#158's own scope forbids touching damage resolution, and every value this feature draws was already
committed before any of this code runs.

## Decision D1 — A narrow committed event, not an extension of `DamageShipProjection`'s wire path

Issue #158 offered two shapes: give `DamageShipProjection` a wire path on the same pattern the other
channels use, or publish a narrow committed event if that shape fits presentation better. It does,
for one structural reason: `DamageShipProjection` is a per-ship aggregate ledger and has no position
field at all, because an aggregate has none. "A hull hit produces a visible, located effect at the
real impact position" needs a position a single hit has and an aggregate cannot.

`HullImpactProjector.summarize` (`voidcraft-replication/damage`) reads
`DamagePipeline#lastCommit()` — the same read `DamageProjector` already performs — and reduces it to
`HullImpactSummary`: the ship, the committing sequence, the *first* cell the plan actually dirtied
(never a bounding-box centroid, which could land on a cell nothing destroyed), that cell's face
region, the plan's mutation units and residual energy, and — when the plan struck one — the
most-damaged component's type. A plan that dirtied no cell (fully absorbed before reaching the hull)
summarizes to nothing: presentation must never draw damage that did not happen.

**Why polling `lastCommit()` rather than a synchronous event callback**, unlike shields'
`ShieldImpactEvent`: `ShieldSystem` is presentation-adjacent domain code Issue #158 is free to touch.
`DamagePipeline` is not — it is explicitly out of scope. `HullImpactBroadcastHook.publish` polls once
per active ship per tick, exactly where `DamageProjector` would be polled, and turns that poll into
an event by tracking the last sequence it has already broadcast per ship: a commit is sent exactly
once, the tick it is first observed. The accepted limitation this inherits from `lastCommit()`
itself: if two hits commit for the same ship in one tick, only the later is ever visible to any
reader of `lastCommit()`, `DamageProjector` included. That is a pre-existing property of already-merged
Issue #23/#24 infrastructure, not something this feature changes or could fix without touching the
pipeline.

## Decision D2 — Region is classified in ship-local space, reusing the shield field-box math without its world-frame round trip

"Which side took it" reuses `ShieldRegion` (the six-face ship-axis enum) and
`ShieldFieldGeometry.fittedTo` (the same hull-extent-fitting arithmetic `ShieldPreview`'s own
harness already reuses for an unrelated purpose) rather than inventing a second face model. Both are
general ship geometry that happen to live in the shield package; duplicating either was rejected as
needless restatement of tested arithmetic Issue #109 already produced.

`ShieldClassifier.classify` was not reused directly: its one public entry point takes a `WorldPoint`
and a `ShipFrame` and converts world to model space internally, because shield impacts arrive in
world space. A hull impact's struck cell is *already* ship-local — going out to world space and back
would add a live-frame dependency this computation does not need. `HullImpactProjector.dominantFace`
is the ~15-line, independently unit-tested equivalent for a value that starts ship-local: it picks
the region whose `outwardAxis()` the normalized offset agrees with most, which is mathematically the
same dominant-axis rule for an axis-aligned unit vector.

## Decision D3 — Two payloads, decided at the composition root, never at the renderer

Issue #158's architecture section is explicit: "an enemy must not learn a ship's damage state by
watching its sparks any more precisely than they could by looking at it," and
"`DamageProjector` already returns `omitted()` for an unauthorized observer... whatever channel
this adds must preserve that." Both hold, for two different kinds of detail:

- **The visual burst** (position, region, a coarse 0..255 intensity byte) is broadcast to every
  player within `HullImpactBroadcast.INTEREST_RADIUS_METRES` — the same 192 m bound
  `ShieldImpactBroadcast` uses — with **no relation check**, the same choice Issue #22 made for
  shield ripples. This is deliberate, not an oversight: blocks visibly disappearing is already
  observable by anyone nearby, and a coarse magnitude-scaled spark teaches an onlooker nothing more
  precise than what their own eyes already show. No exact energy, no mutation-unit count, and no
  attacker identity ride here, matching `ShieldImpactPacket`'s own "what is deliberately absent"
  discipline.
- **The system name** is privileged tactical detail an onlooker could not infer by looking, so it
  never rides the broadly-broadcast payload at all. `HullImpactBroadcastHook.send` builds a second
  payload — identical in every other field — and `HullImpactBroadcast.broadcast` sends it only to a
  player for whom `damageControlEntitled` holds: an open station session on the struck ship whose
  role is granted `CommandDomain.DAMAGE_CONTROL`. `HullImpactBroadcastHookTest` proves the visual
  payload can never carry a system regardless of what the summary knows — the acceptance criterion
  is enforced at the type/method level, not trusted to a call site.
- The station readout formats this exactly where it is drawn: `ScienceHud` gained one more optional
  line, the same pattern Issue #156 used to add the point-defense line, reading `HullImpactClientState`
  the way every other line reads `ScienceClientState` — nothing computed, only formatted. A system's
  display name is its raw type path, not a translation key: `ComponentTypeId` is an open,
  ever-growing registry ("Thrusters, conduits, emitters, and weapons each arrive with the issue that
  implements them"), not a closed enum a lang file could exhaustively cover.

## Decision D4 — The client effect store keys by struck cell, not by region, and needs no coalesce window

`ShieldImpactEffects` coalesces by `(ship, region)` because a shield region can be hit again while
its charge is still draining — sustained fire on one face must fold into one continuously-aging
effect or it strobes. A struck hull cell cannot be hit again: once destroyed it is air. `HullImpactEffects`
therefore keys by `(ship, BlockCell)` and needs no coalesce window at all; every entry already
corresponds to newly-real destruction by construction, which is what keeps the store honest against
"the presentation never draws damage that did not happen."

Caps are enforced the same way `ShieldImpactEffects` enforces them — per-ship then global, both
oldest-first eviction — with shipped defaults of 8 effects per ship and 32 total
(`HullImpactFeedbackTuning.defaults()`). `HullImpactEffectsTest#saturationNeverExceedsCaps` drives
three ships under sustained fire for 500 ticks and asserts the measured peak actually reaches the
total cap, the same discipline `ShieldImpactRenderBenchmarkTest` uses to prove a cap is real rather
than theoretical.

Rendering itself spawns vanilla Minecraft particles (`ParticleTypes.ELECTRIC_SPARK` for sparks,
`ParticleTypes.SMOKE` for debris) as one bounded one-shot burst per accepted, kept effect, metered
through `HullImpactSparkBudget` — a per-impact and per-tick particle cap mirroring
`WeaponImpactSparkBudget`'s own proven two-cap policy. This was chosen over a custom per-frame
render pass (the shape `ShieldFieldRenderer` uses for ripple bands) because vanilla particles already
carry their own lifetime and physics; a one-shot burst at a flash's timescale needs no custom
geometry, and staying off the per-frame render budget entirely is a stronger performance property
than a bounded per-frame cost would be.

## Decision D5 — Fire/scorch presentation and a new combat sound are both deliberately out of this change

Issue #158's acceptance criteria state "Fire and scorch presentation, **if included**, reads
committed Issue #32 hazard state" — conditional wording, not a hard requirement. No hazard
replication/projector exists anywhere in the repository today (confirmed by search): building one
would mean a second full projector/packet/broadcast/hook/client-store chain, which is a
substantial feature in its own right, not a presentation detail of this one. Rather than inventing a
shortcut that reads no real hazard state — exactly what the issue's own goal text forbids — this
change ships the impact burst and the station readout without fire/scorch, leaving it for a
follow-up once hazard replication exists.

Similarly, no new `CombatCue` was added. `ClientAssetCompletenessTest` requires every registered cue
to carry a real sound event, a `sounds.json` entry, a subtitle, and valid mono Ogg audio; authoring
new audio content is outside what this issue's acceptance criteria ask for (they name visual and
textual feedback only), so the burst is silent by design rather than wired to a placeholder cue.

Neither omission touches "one torpedo hit is one coherent sequence" from the issue's Dependencies
section: the existing weapon/beam impact flash (`WeaponTracerStyle`) is the projectile's own
termination flash, deliberately distinct from this hull-damage spark (per ADR-0043 D2, reusing that
flag "would draw a hull strike where there is none"). Full timing coordination between the two would
mean touching projectile presentation's own sequencing, which is out of this issue's scope; the two
effects currently coexist without conflicting, and closer sequencing is left as documented follow-up
rather than claimed here.

## What was verified

**Every gate passed clean, including the ones this sandbox first believed it could not run.** The
apparent `org.lwjgl:*:3.3.1` vs `3.3.2` lock conflict recorded in an earlier draft of this ADR was not
a repository defect: Fabric Loom's library processor keys the LWJGL version it force-resolves off the
*Gradle daemon's own JVM*, not the project's toolchain, and this sandbox's `JAVA_HOME` had been
pointing at a JDK 19+ install. Pointing `JAVA_HOME` at the repository's own Java 17 toolchain (zero
file changes, no lockfile touched) resolved cleanly and let every gate in the baseline table run:
`./gradlew build`, `checkFormat`, `checkArchitectureSources`, `checkArchitectureBytecode`,
`verifySelectedPins`, `checkLifecycleEvidence`, `checkForceEvidence`, the full test suite across every
module including `voidcraft-adapter-fabric`/`voidcraft-adapter-fabric-client`/`voidcraft-bootstrap`,
`scripts/dedicated-server-smoke.sh`, and `scripts/client-smoke.sh`.

**The issue's "Manual: screenshots of a penetrating hit and a clip of a ship taking sustained fire"
item was produced**, against a real development client, a real assembled Valkyrien Skies fixture
ship, and the real `HullImpactEffects`/`HullImpactSparkBudget`/`HullImpactRenderer`/`ScienceHud`
code — see [`verification/issue-158-hull-impact-vfx/`](../../verification/issue-158-hull-impact-vfx/README.md)
for the captured frames, what they prove, and what they do not. That process found and fixed two real
defects no unit test had caught: `ScienceHud.render()` returning before it ever checked for a pending
hull-impact readout (so Damage Control's line would never draw without an unrelated live sensor
contact), and the verification harness's own two-ship camera step handing a raw shipyard-space
coordinate straight to a world-space `/tp` command. Both are documented in that directory's README
alongside the screenshots that surfaced them.
