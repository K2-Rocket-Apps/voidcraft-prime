# ADR-0063: Shield balance, field interception, impact localization and combat presentation

> **Renumbered.** This record was written as ADR-0060, and the commits that built it cite it that
> way ("ADR-0060 D13"). It became ADR-0063 when [ADR-0060](0060-client-presentation-pipeline.md),
> the client presentation pipeline (#265), reached `main` first under the same number.

> **Amended by [ADR-0062](0062-ship-handedness-port-is-plus-x.md) (2026-09-27):** ship-local `+X` is
> port and `-X` starboard, the right-handed reading of a bow at `+Z`. Where this record names a
> side, face or flank, it uses the earlier convention that called `+X` starboard.

- **Status:** **Accepted**
- **Decision date:** 2026-09-27
- **Owning request:** the repository owner's direct bug report — screenshots of shield ripples far
  from the hit, shields that collapsed on the first hit, a red-then-green patch that never went
  away, a clipped Engineering console, and a request for a shield stress test, a physical console
  ship and a crewless sandbox; and, for D13, the owner's request for blue shields by default with
  green available and the colour changeable from a console. There is no separate GitHub issue.
- **Amends:** [ADR-0021](0021-shield-power-overcharge-collapse.md)'s default balance
  (`ShieldTuning.defaults()`), keeping its original by name; [ADR-0022](0022-shield-frequency-warfare-and-impact-feedback.md)'s
  default shield frequency; [ADR-0023](0023-client-shield-impact-presentation.md)'s anchor and effect
  lifetimes, and **supersedes its D2** ("a ship-enclosing bubble is unrepresentable") with D10;
  [ADR-0043](0043-point-defense-engagement-presentation.md) D5's beam row (48 → 84 quads);
  [ADR-0058](0058-one-command-combat-scenarios.md) by adding three scenarios, a per-scenario arena
  guard and a per-scenario size; and, by D13, [ADR-0047](0047-tactical-science-captain-damage-control-consoles.md)'s
  `TacticalStationProjection` (a colour) and [ADR-0050](0050-tactical-console-information-design-and-readiness-channel.md)'s
  Tactical console (a title-row control that submits a new command kind).
- **Developer guide:** [`docs/quick-combat-scenarios.md`](../quick-combat-scenarios.md) ("Shield
  stress", "Sandbox — the Endeavour", "Fleet action"); [`docs/dev-commands.md`](../dev-commands.md)
  ("Shield balance profiles", "Flying the Endeavour by hand"); [`docs/tactical-console.md`](../tactical-console.md)
  (the shield colour control, D13).
- **Verification:** `ShieldStressScenarioIntegrationTest`, `SandboxScenarioIntegrationTest`,
  `CrossHullBeamIntegrationTest` (field interception, both ways), `ShieldBubbleShapeTest`,
  `ShieldBubbleGeometryTest`, `ShieldBubbleTextureTest`, `ShieldImpactRenderBenchmarkTest`,
  `ShieldImpactSurfaceTest`, `ShieldImpactEffectsTest`, `ShieldStrikeMemoryTest`,
  `WeaponTracerGeometryTest`, `WeaponTracerStyleTest`, `EngineeringConsoleLayoutTest`,
  `ConsoleRowFlowTest`, `FleetScenarioIntegrationTest`, `FleetGeometryCorvetteTest`, every build;
  for D13, `ShieldColourTest`, `ShieldPowerSystemTest`, `ShieldSystemTest`, `ShieldStationHandlersTest`,
  `ShieldPersistenceTest`, `TacticalScienceDamageControlProjectorsTest`, `BridgeReadoutCoordinatorTest`,
  `BridgeReadoutPacketTest`, `ShieldImpactPacketTest`, `ShieldImpactBroadcastPolicyTest`,
  `ShieldImpactPaletteTest`, `ShieldImpactEffectsTest`, `ShieldColourControlTest`,
  `TacticalConsolePanelTest`, `TacticalShieldColourButtonTest` and
  `ShieldColourScenarioIntegrationTest`, every build;
  `verification/shield-bubble/` (real client screenshots and a video of the drone's real beams on
  the Endeavour's bubble) and `verification/sandbox-tour/` (every console, opened and pressed in a
  real client).

## Context

Five things were wrong, each visible in the owner's screenshots, and each had a cause in code rather
than in taste.

1. **Every hit collapsed a face.** Issue #21 chose 96 watt-ticks per emitter before any weapon
   existed; Issues #25 and #26 then tuned weapons against armour (250 a beam shot, 2000 a torpedo,
   4000 a spinal shot) and nothing went back to the shields. A face never absorbed a second hit.
2. **Half of every hit skipped the field.** Fresh shields radiated 50.0 GHz and every default weapon
   fires at 50.5 GHz, inside the "excellent match" band, so every untuned hit on every untuned shield
   bypassed 500 permille while the face was up.
3. **Ripples appeared at the wrong place.** The anchor projected the hit onto the field box's face and
   clamped it to a margin, so a hit near an edge or on a long hull drew its ripple somewhere else;
   collapse and recovery were drawn at the face centre, not where the face gave way.
4. **The red-then-green patch lingered.** A collapsed or overloaded effect was held until the next
   event for that region. An event the viewer missed — out of range, or the ship deleted — meant it
   stayed for the session.
5. **A charged face let a beam through.** A shot found its target only by walking into a solid
   cell, and the shield was weighed where that cell was. A beam whose line ran down a crater an
   earlier shot had cut met no cell, so no shield was ever asked. The shield-stress scenario below
   found this.

## Decision D1 — A face absorbs real weapons, and sustained fire drains it

`ShieldTuning.defaults()` is now 1000 watt-ticks and 4 W recharge per emitter; every other value is
Issue #21's. Issue #21's balance stays, by name, as `ShieldTuning.issue21Reference()`.

| Face | Capacity | Recharge | Against a beam (≈6.25 W sustained) | Against one launcher (20 W) |
|---|---:|---:|---|---|
| 1 emitter | 1000 | 4 W | drains; collapses after ~6–8 hits | collapses on the first round |
| 2 emitters | 2000 | 8 W | holds | absorbs one round, collapses on the second |
| 3 emitters | 3000 | 12 W | holds | absorbs two rounds, collapses on the third |

8 W per emitter was tried first. It let a three-emitter face refill fully between torpedoes, so a
lone launcher could never bring it down (the ambush's second raider absorbed six rounds at full
charge); 4 W makes sustained fire matter.

A server picks a profile with `-Dvoidcraft.shieldTuning=standard|issue21` (`VoidcraftBootstrap`
logs which; an unknown name warns and falls back to `standard`). Issue #31's canonical cascade was
designed against a one-emitter face that a torpedo defeats outright, so `CascadeHarness`,
`scripts/torpedo-cascade-smoke.sh` and `scripts/combat-scenario-smoke.sh` name `issue21` explicitly
rather than depending on the default.

## Decision D2 — A fresh shield radiates 25 GHz

`ShieldRegionState.DEFAULT_FREQUENCY_GHZ` is 25.0, a quarter of the way up the band, so an untuned
weapon is out of an untuned shield's match range and bypasses nothing. A crew earns a bypass by
tuning toward the other ship, which is what Issue #22's match curve exists to reward.

## Decision D3 — A shot meets a charged face where its path enters the field

`WeaponSystem.resolveFire` asks `ShipSegmentSweep.firstField` for the first shield field its path
enters, through a `ShieldFieldLookup` port (`ShieldSystem.fieldLookup()` in production). When the
face it enters is **holding** — it has an emitter, is enabled, is not collapsed and carries charge —
and the entry comes before any block the path strikes, the damage request is anchored half a metre
inside the field on the path. The shield absorbs first; whatever it cannot hold walks on from there
into the hull, because the damage pipeline's ray walk already skips empty cells. The tracer is drawn
to the field. When the face is down the shot behaves exactly as before: it strikes whatever block its
line really meets, which may be another ship beyond a clear line through this one.

The region is classified by the same `ShieldClassifier` the damage path uses. A path that starts
inside a field (point blank) finds that ship by its blocks. The unpowered one-unit placeholder every
bank starts with is not a field. D10 moved the surface a shot meets from the field box to the
bubble around it; everything else here stands.

## Decision D4 — Impacts are drawn where they landed

`ShieldImpactSurface.anchor` keeps the struck point, stands it 0.75 m out from the hull along the
face normal, clamps it only far enough to keep a 0.75 m margin inside the face, and shrinks the
ripple's cap to fit rather than moving the ripple. `ShieldImpactBroadcastHook` remembers the last
struck point per ship and region (`ShieldStrikeMemory`, 256 ships, least-recently-struck evicted), so
a collapse or recovery is drawn where the face gave way; a region with no emitter broadcasts no
recovery.

## Decision D5 — A held effect ends even when its ending event is missed

A collapsed or overloaded effect is held at most `ShieldImpactEffects.HELD_MAX_TICKS` (300) after the
last event for its region — a collapse recovers after ten seconds unless still overheated, so fifteen
seconds without word means the word was missed. An absorbed hit replaces a stale collapse on its
region; a hit on a strained face resumes the strain. Effects for a ship the client can no longer see
are dropped after a 40-tick grace, and every effect is cleared when the client level changes or the
player disconnects. The replicated ship-alert HUD still says whether a face is down.

## Decision D6 — Shields and beams read like the reference art, within a stated budget

Shields: first drawn as a lit section of blue hex lattice on the struck face with rings spreading
from a white-hot centre. The owner rejected that look ("you did not get what I meant by shields")
with Star Trek references, and D10 replaced it; the spark burst (electric sparks with crits, 16 a
tick, 32 held, halved with reduced flash) stays.

Beams: a white-hot core, a feathered glow and a wide feathered halo, a muzzle flash and an impact
flash — seven quads a tracer where there were four. The live cap stays at 12 tracers, so the worst
case is 84 quads, up from 48; ADR-0043 D5's table and `PointDefenseTracerStyleTest` record the new
figure. Beam sparks are capped at 20 an impact and one in three is lava.

## Decision D7 — Consoles are laid out from their text, and the HUD stays out of them

`EngineeringConsoleLayout` flows the reactor keys by their measured label widths into rows that fit
the panel, and gives the shield-allocation rows their own column, so no label is clipped and no row
falls off screen at any GUI scale the panel fits. `ShipAlertHud` and `ScienceHud` draw nothing while a
console screen is open (`ConsoleScreens.isConsole`).

## Decision D8 — `scenario shield-stress`: a pass is proof hull damage only came through a downed face

A stone-cored, belt-armoured target (one emitter port, two starboard, one each forward, aft,
dorsal) and two beam gunboats laid on its broadsides fire three-beam volleys for two minutes. Shot
lines come from the shield system's own numbers — absorbed energy, collapse, charge against
capacity — which `ScenarioDamageLedger` now records as a shield effect hook, alongside cells
damaged. A watch fails the run if any cell is damaged while every face is up. The target's core is
solid because a hollow hull let one breaching beam bore through both walls and leave a clear line
(that is how D3's bug was found); its broadside lines are offset so neither gunboat's crater opens
a line for the other.

## Decision D9 — `scenario sandbox`: a real ship, nobody aboard, the lock kept for you

`EndeavourHull` is a 2,392-block ship with every console role on one bridge (plus a second
Engineering console aft), a 7 × 3 main viewscreen fed by a nose hull camera, a working airlock, life
support, a warp core, storage behind a breaker, a beam turret, a launcher, both arrays, point
defense, six thrusters and four engines, all conduit-fed and all discovered from blocks.

- **Her shape is an exterior pass over the rooms, not a rebuild.** `EndeavourHull.exterior` runs
  after every room and fitting is placed; it only fills empty cells and only clears plain plating
  or decorative ribs on the edges it names, so no console, door, conduit or mount moves. The bridge
  section is a saucer (an ellipse 24 × 20 m) whose top is the bridge's own roof, with a raised crown,
  a dome, a lit window band round its rim and impulse glow on its trailing edge; the engineering
  hull behind it has its long edges and stern corners cut back; and two 21 m nacelles ride level
  with the saucer on swept pylons. It kept the saucer clear of the nose turret's firing line (a
  ship's own hull stops its own shots) and of the hull camera's view. It added 455 blocks, all
  Voidcraft plating bar the bussard collectors' glass, so the Helm's demanded thrust rose from
  41.2 MN to about 49 MN with the engines' output unchanged; on the sandbox's ice pad she covers
  about half the ground she did in the tour's forward hold, because the pad's friction takes a larger
  share of a smaller acceleration. She still flies.
- **Her side consoles now face the aisle.** Science, Damage Control, Engineering and the viewport
  were placed facing east or west and came out facing the bow, and her hull camera faced aft into
  her own bridge; both were the horizontal-facing bug ADR-0046 D7's correction records.

- **Nobody aboard.** A setup engineer caps the four warp cores at 450 W each (#241) through
  Engineering and stands down (`ScriptedCrew.release`) before the run starts. Every console is then free.
- **Not guarded.** `ScenarioDefinition.guardsArena()` defaults to true; the sandbox returns false.
- **The lock is kept.** A pressure door has no handle by design (`AtmosphereDoorBlock`), so a monitor
  reads where the player stands (`ScenarioStage.observerPosition`, which records nothing) and
  requests `airlock.request_cycle` as they walk up to the outer door, step into the lock, or walk up
  to the inner door from inside. It never moves the player (#247 still holds: nothing teleports).
- **Only the player damages.** Scoped claims name the player's own actor for both ships, so their
  console shots commit and `/voidcraftdev fire` from the drone at the Endeavour gives damage control
  real work; no scripted seat can.
- A shielded target drone stands on the beam turret's line, 90 m off the bow.
- **Four cores, not two.** With two (900 W), a launcher and point defense each drawing 400 W while
  charging took nearly all of it; the emitters sat at 3–4 % and the hull camera, and so the main
  viewscreen, read UNPOWERED on a live client. `SandboxScenarioIntegrationTest` now requires every
  face at full charge and the camera served.

## Decision D10 — The shield is a bubble around the ship, and shots meet it there

The owner asked for the shield of their reference art: a glowing ellipsoid around the whole ship,
where a hit lights part of it — further round for a heavier hit, never all the way — with a flash
where the shot met it, and a collapse flickers the whole bubble in and out, then fades. ADR-0023 D2
had made a bubble unrepresentable, because the model has six independent regions and a bubble
would hide which one was hit. This decision supersedes D2 and keeps its reason:

- **One shape on both sides.** `ShieldBubbleShape` (model layer) is the ellipsoid: the field box's
  half-extents scaled evenly until the hull's bounding-box corners are inside
  (`sqrt(sum((h_i/H_i)^2))`, at most `sqrt(3)`). The server's `ShipSegmentSweep.firstField` meets
  a shot where it enters that ellipsoid (`segmentSpan`), not the box, and strikes half a metre inside
  it; the client fits the same record to the same block extent to draw it. So the beam is drawn to
  the bubble and the bubble glows where the beam stopped. Region classification is unchanged: the
  same box classifier, at the strike point.
- **Region fidelity kept.** The bubble is only ever lit by a committed per-region event and never
  drawn on its own. An impact starts at the point the shot met the bubble
  (`ShieldBubbleShape.impactPoint`: the committed anchor carried back out along its face's normal,
  exact except where the face clamped the anchor near a corner) and spreads a fraction of the way
  round set by severity (0.10 to 0.40, a collapse's front 0.55) over 12 ticks, fading over 26. A collapse flickers the whole
  bubble in and out for three seconds — beats of two to eight ticks, so the flicker survives any
  frame rate — and burns brightest over the face that fell. A recovery re-forms it from that face, and a
  strained face breathes a dim glow over itself (`ShieldBubbleSpec.Kind`). The alert HUD still names
  the face.
- **The look.** A cube-sphere grid of 10 × 10 cells a face (600 quads at most) carries a periodic
  tile of mottled cloud and fine veins (`scripts/render-shield-bubble-texture.py`, 128 × 128,
  repeating). The bubble is brighter seen edge on, and it swells and sinks by 3 % of its smallest
  radius as a front passes. It is green, `0x5CF08A` (sky blue `0x56B4E9` for colour-safe viewers).
  **D13 amends this: the colour is now the ship's crew setting, blue by default.**
  The field itself is kept **thin and transparent**: an impact lights the field around it only to
  its severity's peak (0.35 to 1.0 of a low ceiling). The point of impact burns separately and far
  brighter, as a **hot spot** (`ShieldBubbleSpec.hotSpot`, 0.5 to 1.0) within 45 % of the impact's
  reach, in the hit's severity colour. The owner chose this after comparing two captures: the first
  (thin), and a second where the whole field was brightened ("a solid glowing dome"). A
  camera-facing halo and a white-hot core (`ShieldBubbleGeometry.flares`) mark the point of
  impact too; they flash and fade faster than the glow, timed by the effect store's existing core
  layer.
- **The ground does not slice it.** A ship parked on a scenario's ice pad has the lower part of her
  bubble below the surface, and the ground cut it off flat, a glowing puddle round her skids (the
  owner's catch). `ShieldFieldRenderer.groundUnder` probes straight down from five points of her
  keel, at most twelve blocks each, for the first block with a collision shape, and
  `ShieldBubbleGeometry` fades the shell and the flares out over the 1.4 m above that ground
  (smoothstep from 0.2 m), so the bubble dissolves just above the pad instead of meeting it. At most
  sixty block reads a ship a frame. A ship with open air under her keel for the whole depth draws the
  whole bubble (`NO_GROUND`).
- **The face patches are gone.** `ShieldRippleGeometry` and its test were removed; nothing draws a
  flat patch. `ShieldImpactEffects` still keeps one entry per region with the same lifetimes, caps
  and coalescing; its `ShieldRippleSpec` now feeds the flare and the strain.
- **Budget.** At most six bubbles a frame, nearest first (`ShieldFieldRenderer.MAX_BUBBLES_PER_FRAME`).
  Each is one draw and a flare draw: 14,688 vertices at most a frame (`ShieldImpactRenderBenchmarkTest`).
  Building the worst case (six live events on one ship, one of them a collapse) took p50 0.24 ms,
  p99 0.64 ms, max 3.0 ms over 400 builds after 100 warm-up ticks, in `ShieldImpactRenderBenchmarkTest`
  on this session's 4-vCPU cloud container. The unit sphere is laid out once, and a vertex outside
  an event's reach is skipped before any trigonometry. That halved an earlier build, measured at
  p50 0.57 ms in the same harness.

## Decision D11 — `scenario fleet [count]`: a scenario may take a size

The owner asked for their ship against "like 5 other ships, or I get to choose in the command".
`ScenarioDefinition.size()` lets a scenario declare one number a starter may type after its name
(`ScenarioSize`: what it counts, its range, its default). `ScenarioManager` checks it against that
range and refuses it for a scenario that declares none, and the run reads it as
`ScenarioContext.size()`. `/voidcraftdev scenario <name> <count>` passes it; three numbers are
still a console position.

`FleetScenario` (1 to 8 corvettes, default 5) builds the sandbox's crewless *Endeavour* — the
setup is shared, `SandboxScenario.endeavour` — and corvettes laid on her from ahead, both beams,
astern and her quarters. A fixed mount aims with its hull and Tactical fires the primary mount along
its own axis, so the corvette ahead meets her nose to nose and the rest need her to turn.
`Blueprint.turned` faces a hull any quarter, and `FleetGeometry.corvetteLayout` places the turret
on the line to its aim cell. A corvette's power runs down its centre line at the turret's height
(`ScenarioHulls.corvette`), so a beam down its axis or across its middle cuts it. It is out when
its turret is destroyed, or when it has spent its charge and the allocation serves it 0 W for three
scores in a row (`PowerShedReason.ISOLATED` when the line is cut). Scripted gunners press Fire in
turn and do nothing else; they are not enemy AI.

## Decision D12 — The enemy hulls are industrial, and their dressing changes nothing the fight reads

The owner asked for the enemies to be the *Endeavour*'s opposite: chunky and uneven, exposed
machinery and conduit, green-lit sections, heavy armour and weapons sunk into it, built on their
brick proportions rather than smoothed. `IndustrialDressing` does it over the corvette, the
gunboats, the raider, the Bastion and the target drone, with three rules that keep every scenario's
outcome where it was (`EnemyHullDressingTest`, and every scenario's in-process engagement):

- **It only adds to empty cells a hull has not reserved**, and it is never a component or a
  conduit: weapon ports are dispensers, conduit runs are grating, the green light is froglight and
  viewport panelling. Each hull reserves its mounts' lines of fire (a ship's own hull stops its own
  shots); the corvette also reserves its trunk's height outside both side walls and its centre
  line astern, so a beam across the cabin or up the stern still meets the trunk through one wall;
  the drone reserves everything forward of its shielded face. The corvette's pad grew by three
  cells either side and one aft to stand under its machinery.
- **The raider's centre of mass does not move.** Its guided rounds steer at it and its plant is
  laid on it. Masses differ by engine (Valkyrien Skies weighs stone at 2.5 times plating; the
  in-process world weighs every block the same), so the raider is dressed only in pairs reflected
  through the plant's centre, of the same block: the dressing's own centre is the plant, so it can
  only pull the ship's centre toward it. The first draft dressed the roof in pairs mirrored along
  the wall only, passed its own Valkyrien Skies mass check, and lifted the in-process centroid off
  the plant, so the dogfight's torpedoes stopped finding it; that is why the rule is stated this way.
- **Faces are re-skinned, not rebuilt.** A roof or back face of plain plating becomes a dark panel
  grid with grated seams and green panels, swapped only for other Voidcraft hull blocks, which both
  engines weigh as plating. The raider's back changes only above its plant.

## Decision D13 — Shield colour is a crew setting, blue by default

The owner asked: "Make my shields blue by default, and enable green — more iconic Star Trek — and
also allow us to change shield colour in the console." D10 had fixed the bubble at the reference
art's green as a client constant, so no crew could choose and no two ships could differ.

- **Per ship, held by the server.** `ShieldColour` (model layer: `BLUE`, `GREEN`, `AMBER`, `VIOLET`)
  is a field of the ship's `ShieldBankSnapshot`, not a viewer preference. A viewer preference would
  let one ship look blue to one player and green to the next; a colour on the bank is one fact that
  every viewer is shown. It is the ship's appearance as its crew present it, so the crew set it, the
  server keeps it, and the ship keeps it across restarts. Nothing that classifies, absorbs or
  collapses reads it: it is presentation the crew command, not a simulation input.
- **Commanded from Tactical, through the pipeline.** `voidcraft:shield.set_colour` is a SHIELDS-domain
  desired-state kind whose target is `CommandTarget.NONE` — the ship itself, because it has one
  bubble — and whose payload is `ShieldColourPayload(colour)`. `ShieldColourHandler` applies it as a
  SERVER-origin command to `ShieldPowerSystem.setColour`, which refuses a CLIENT origin before
  reading state exactly as the frequency and overcharge commands do, and that calls
  `ShieldSystem.setColour`, a revision-checked bank write that marks the bank dirty. Role, lease and
  rate are the pipeline's, so under the standard table only a Tactical seat may change it; two colours
  queued in one tick coalesce and the newer wins. The handler is registered in `VoidcraftBootstrap`,
  the scenario and cascade harnesses, and every bench that builds a bus from the registered kinds.
- **The console control.** The Tactical console's title row ends in a button reading
  `Shields: BLUE ▸` (`TacticalConsolePanel.shieldColourSlot()`, 114 × 12 at the right end of the
  title row; the ship's condition, which shares the row, is cut short before it). It shows the colour
  this seat's own bridge readout reports — `TacticalStationProjection.colour`, one byte after the
  region rows, present exactly when the seat is sent SHIELDS detail — and a press asks for the next
  colour (`ShieldColour.next()`: blue, green, amber, violet, blue). The press is a vanilla menu button,
  id 70 + the colour's wire id (vanilla sends the id as one signed byte), and the server builds the
  envelope, as for every console button. One id per colour rather than one "next" id makes a press an
  explicit desired state and means the server reads nothing to work out what a press meant. Until a
  readout has reported a colour the button reads `Shields: UNKNOWN ▸` and does nothing, because a
  "next" colour after an unreported one would be a guess sent as a command. It stays live in the plot
  view, which does not cover the title row, and hides with the panel in the overlay view.
- **An impact carries it.** Each committed `ShieldImpactEvent` carries the struck bank's colour at
  commit. `ShieldImpactBroadcastHook` writes it into `ShieldImpactPacket` as one byte
  (`ENCODED_BYTES` 48 → 49); a collapse, recovery or strain edge, which is not an impact, carries the
  bank's committed colour when it is published. It rides the event rather than a colour channel of its
  own because the bubble is only ever drawn for an event (D10's region-fidelity rule): the event is
  where a viewer needs the colour, a viewer who arrives late learns it with the first hit they see, no
  per-ship state stream is added, and there is no second channel whose ordering against impacts could
  disagree with them. `ShieldImpactEffects` keeps the colour of each ship's newest event and draws
  that ship's whole bubble in it, so a crew that recolours mid-fight is seen in the new colour from
  the next hit on, over every face, rather than as a bubble in two colours. It forgets the colour with
  the ship's last effect, so the store stays bounded by its existing caps. A colour id the client
  does not know draws the impact in the default colour rather than dropping a real impact.
- **Persistence, schema version 4.** `ShieldCodec` appends the colour's wire id after the regions.
  Version 1 to 3 files load as `BLUE`, the same migration shape versions 2 and 3 used; a version-4
  file naming an id this build does not know is refused as corrupt rather than guessed. The wire id
  is fixed per constant (`BLUE` 0, `GREEN` 1, `AMBER` 2, `VIOLET` 3) and never the Java ordinal, so
  reordering the enum cannot turn a saved blue shield amber.
- **The palettes.** Severity colours at the point of a hit are unchanged; only the field is the
  crew's colour.

  | Colour | Default | Colour-safe (Okabe–Ito) |
  |---|---|---|
  | `BLUE` (every ship's default) | `0x4DA6FF` | `0x56B4E9` sky blue |
  | `GREEN` (D10's green) | `0x5CF08A` | `0x009E73` bluish green |
  | `AMBER` | `0xFFB347` | `0xE69F00` orange |
  | `VIOLET` | `0xB57CFF` | `0xCC79A7` reddish purple |

  A viewer with the colour-safe palette on sees a ship's chosen colour through the Okabe–Ito set:
  four hues chosen to stay distinct under the common colour-vision deficiencies. They are not
  separated by lightness — sky blue, orange and reddish purple measure 158, 162 and 151 in Rec. 601
  luma, within seven percent of each other, and only bluish green (106) is darker — so the four stay
  apart by hue class, not brightness. That is enough because the colour carries no
  meaning a player has to read: it says whose crew chose what, and every hit's severity is still drawn
  in its own colour where it landed, with its text status.
- **What it costs.** One byte per impact packet; one byte per Tactical readout that carries SHIELDS
  detail, sent only when the readout changes (a colour change alone republishes it). The widest legal
  bridge readout now measures 11 207 bytes against its 12 288-byte ceiling (`BridgeReadoutPacketTest`).
  No new channel, no per-tick work, and no new client state beyond one colour per ship with a live
  effect.

## Consequences and known limitations

- **Torpedoes do not use D3.** A round meets a ship at its swept contact fuse, as before. Detonating a
  round at the bubble would move every torpedo impact out and change Issue #31's canonical
  cascade; that is a separate decision. The bubble still lights where the round's committed anchor
  points, so a torpedo's glow is on the bubble while its blast is at the hull.
- **The bubble is generous for a sparse hull.** It encloses the hull's bounding box, so a hull
  that does not fill its box (a saucer and nacelles) has empty space inside its bubble. A beam
  meeting the bubble there strikes half a metre in and walks the empty cells to the hull; a beam's
  128 cells are ample.
- **Very long hulls.** A field query grows its search by 48 m, which finds the bubble of any hull up to
  about 120 m long. A longer hull's bubble tip is met only where the path also comes within 48 m of
  its bounding box; elsewhere the shot strikes the hull by its blocks and is weighed there, as
  before D10.
- **Texture seams.** The tile repeats across each cube face, but faces meet at different
  orientations, so the cloud pattern has faint seams along the cube's edges.
- **Interior hits classify by where the shot came from**, as they always did (`CLASSIFY_BY_INCOMING`):
  a beam that entered through the port face and strikes the inside of the starboard wall is charged to
  the port face.
- **The field is classified as a box** even though it is met as a bubble: which face a strike
  counts against is decided by the strike point's dominant axis, as it always was.
- **A face that recovers under fire goes straight back down**: it returns nearly empty and recharges
  at 4 W per emitter. That is the balance working; `shield-stress` shows it.
- **The sandbox drone is inside torpedo arming range** (about 153 m). Back the Endeavour off first.
  Valkyrien Skies sends ships to a client only within 128 m.
- **Fixed mounts aim with the hull.** Once the Endeavour has moved, the drone is on her turret's line
  only if her pilot puts it there.
- **An amber bubble is close to two severity colours.** `AMBER`'s bubble sits near the default
  `HEAVY` hit colour (`0xFFB300`), and its colour-safe bubble is the colour-safe `OVERLOAD` colour
  (`0xE69F00`) exactly. On an amber bubble those hits read by brightness — the hot spot burns far
  brighter than the thin field — and by their text status, not by hue. The owner's palette was kept.
- **A green bubble's recovery has no colour of its own for colour-safe viewers.** The colour-safe
  `GREEN` bubble (`0x009E73`) is exactly the colour-safe recovery colour (`RECOVERY_SAFE`), so on a
  green ship a face coming back up reads by its flash and its text status, not by a change of hue.
  The palettes were kept.
- **The button mapping is tested without a level.** Each Tactical colour key's envelope body is
  decided by `TacticalShieldColourButtons`, which `TacticalShieldColourButtonTest` checks id by id
  (70..73 each to its own colour, every other id a menu can send to none); the block entity only
  wraps it with the session, sequence and station. `ShieldColourScenarioIntegrationTest` drives the
  same envelope through the production gateway on the Endeavour, from the colour command to the
  published impact and its decoded packet.
- **The bubble's new colours were photographed in the fleet battle.** `verification/fleet-battle/`
  shows her bubble blue by default, the Tactical control pressed to green, and the corvettes' next
  hits lighting it green; `verification/shield-bubble/`'s captures predate D13 and show D10's green.
  The Tactical console's captures were retaken with the control
  (`verification/issue-162-tactical-console/`).
- **Only a SHIELDS seat can change the setting.** Tactical's readout carries it with the control;
  the Captain's systems display (ADR-0061) also carries it on `voidcraft:ship_systems`, to draw her
  field in the crew's colour and name it, and offers no control. Every observer sees the colour on
  each impact, as above.
- **An unknown colour id is handled two ways, on purpose.** An impact naming a colour this client
  does not know is drawn in the default, because the impact itself is real and the colour only
  decorates it. A Tactical readout naming one is refused whole, because the control would otherwise
  show a setting the server does not hold.

## Amendment (2026-12-28): Plasma is worked out for each pixel

The owner rejected the first Plasma shield: a flat blue patch with a torn black edge. Its shader's JSON declared no
blend, and a core shader without one switches blending off for its draw, so the patch was painted solid. Its light was
also decided at mesh corners a few metres apart, so no detail finer than that could follow a hit.

He then found its first replacement, a glowing pool with lightning on a still bubble, better but generic. Plasma now
behaves as the skin of a star:

- **A hit has its own life** (`PlasmaEvents`). The effect store starts a face's event again at every shot, which would cut
  each animation off, so the client gives every hit it sees begin 2.6 seconds of its own. Shots less than 0.6 seconds
  apart on one spot are one wound held open. A fall lasts 3.2 seconds and a recovery 2.4, once for the whole bubble. At
  most 12 events a ship are drawn, and a fall is never the one dropped.
- **The skin moves.** Each hit dents the mesh, which springs back and sends a wave round the ship. The wave lights the
  skin's net as it crosses, and the view behind bends with the slope.
- **It cools as plasma does**: white, the field's colour, then threads that break up. Arcs leap off and fall back, sparks
  are dragged down, and the hull and the ground are lit from the picture's own depth.
- **Every weapon has a reaction of its own**, in its shot's colour. A beam drills a point with rings running out of it; a
  phaser burns in licking sheets; a spinal shot punches deep, cracks the skin and sends two waves; a warhead's fireball
  flattens and rolls; a Nullstar draws skin and light in for 0.8 seconds, then bursts; flak pops; another hull presses
  the net until it glows. The hit's energy decides how deep, how wide and how bright.
- **A fall breaks it** into plates that crack from where it was struck, tumble off and burn out; a recovery flies them
  back in to lock.
- **Its light is a layer of its own** that can hold more than white, blurred twice for a glow.

What does not change: every light still comes from a committed event, the bubble is still the one shots meet, at most six
ships are drawn, and Legacy is untouched. Legacy is what is drawn if a Plasma shader fails or the depth cannot be copied.
Reduced motion keeps the skin flat and the plates in place, with no wave, bending, arcs or sparks; reduced flash leaves
out the first instant's flash and all flicker.

## Amendment (2026-12-28): A hit says what struck it and how hard

The owner asked that a hit's look depend on what hit the shield, how hard, and how much energy. Until now a client was
told only a severity band.

**What struck.** `ShieldHitSource` (OTHER, BEAM, PHASER, SPINAL, TORPEDO, MISSILE, NULLSTAR, FLAK, COLLISION, in that
order, one stable byte each, an unknown byte read as OTHER) names it. The producer sets it on its `DamageRequest` from
what it already holds: `WeaponSystem` from the mount's `WeaponKind` (a point-defence phaser is a phaser array, so
PHASER), `ProjectileSystem` from the round's munition (`ProjectileTuning.munitionOf`: TORPEDO or MISSILE),
`FlakBurstResolver` FLAK, `NullstarDetonationSystem` NULLSTAR, `PersonalWeaponSystem` PHASER, and the kinetic shield
barrier COLLISION. Vanilla explosions, developer hits and fixtures stay OTHER. `DamageEngine` hands it to
`ShieldPowerSystem.planImpact`, and the committed `ShieldImpactEvent` carries it. No damage, shield or protection rule
reads it: a source changes no outcome. A queued request keeps it across a restart (damage schema 8; a file whose queue
names no source is still written at the older schema, and an older file reads as OTHER).

**How hard.** The shield impact packet now carries the source byte and the energy the face absorbed as a float (49 to
54 bytes). That energy was deliberately left off before: a viewer now learns how much charge a hit took and, for a
collapsing hit, how much the face had left. This amendment accepts that, and so reverses the "exact impact energy"
half of a line in ADR-0022's rejected alternatives; the attacker's frequency half stands. The frequencies and the
bypass are still never sent, so a client still cannot probe the field. A recovery or a strain edge sends OTHER and 0.

`ShieldHitEnergyScale` puts the absorbed energy on a 0 to 1 scale: `log(E / 30) / log(40,000 / 30)`, clamped. The
game's weapons span three decades, so a linear scale would leave every beam and flak hit at the bottom. What one shot
or pulse delivers, and where it lands, by class (light, standard, capital, supercapital, strategic):

| Weapon | Light | Standard | Capital | Supercapital | Strategic |
|---|---|---|---|---|---|
| Beam | 150 = 0.22 | 250 = 0.29 | 625 = 0.42 | 2,000 = 0.58 | 6,000 = 0.74 |
| Phaser array | 120 = 0.19 | 200 = 0.26 | 500 = 0.39 | 1,400 = 0.53 | 3,600 = 0.67 |
| Flak shell, landing whole | 150 = 0.22 | 300 = 0.32 | 600 = 0.42 | 1,200 = 0.51 | 2,000 = 0.58 |
| Spinal | none | 4,000 = 0.68 | 12,000 = 0.83 | 36,000 = 0.99 | 96,000 = 1.00 |
| Torpedo | 2,000 = 0.58 | 2,000 = 0.58 | 3,200 = 0.65 | 8,000 = 0.78 | 20,000 = 0.90 |
| Missile | 800 = 0.46 | 800 = 0.46 | 800 = 0.46 | 800 = 0.46 | 800 = 0.46 |
| Nullstar punch pulse | 1,600 = 0.55 | 2,666 = 0.62 | 1,600 = 0.55 | 2,800 = 0.63 | 4,000 = 0.68 |
| Nullstar splash pulse | 3,000 = 0.64 | 6,000 = 0.74 | 7,000 = 0.76 | 9,000 = 0.79 | 10,000 = 0.81 |

A handheld phaser (3 to 22 EU at every setting) is 0. A flak shell shared between ships gives each its share, so a
pellet in a crowded burst is lower still. These are the most each hit can read. A face absorbs no more than the charge
it holds, so a heavy shot on a weak face reads as that face's charge and collapses it. A Nullstar reaches a shield as
pulses, one request each: each reads as the pulse, not the round's whole budget. `ShieldHitEnergyScaleTest` pins
these ranges against the game's tunings.

**On the client.** `ShieldImpactEffects` keeps the source and energy with each effect and each flak pepper (FLAK, at
the energy its face absorbed), and puts them in every `ShieldBubbleSpec`. When hits coalesce, the strongest hit inside
the coalesce window decides both. A harder newcomer shows as itself at once; a lighter one takes over only when the
strongest is older than the window; an equal one is the newer. A collapse is drawn as the hit that brought the face
down, and a hit through a face already down does not change it. Severity, reach, `bubblePeak` and `bubbleReach` are
decided as before, so Legacy draws exactly what it drew. A hit from code that names no energy reads at its own
intensity, as `ShieldBubbleSpec`'s older constructor does.

**Known limitation.** The coalescing gives the newest hit's anchor to the running effect, as D4 already did. Two
weapons striking different spots of one face inside the window therefore move the bubble's origin back and forth
between the two spots, hit by hit, while its source stays with the stronger one. This amendment does not change that.
