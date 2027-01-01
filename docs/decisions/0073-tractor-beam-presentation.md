# ADR-0073: Tractor beam presentation — a beam packet that discloses nothing, its cadence, two-transform geometry, and cues from transitions

- **Status:** **Accepted**
- **Decision date:** 2026-09-28
- **Owning issues:** #277 (Tractor T5) and, for D6, #276 (Tractor T4), children of #269. The
  simulation it presents is [ADR-0072](0072-tractor-beam-simulation.md) (#273–#275).
- **Plan:** [`docs/superpowers/plans/2026-09-27-tractor-beams.md`](../superpowers/plans/2026-09-27-tractor-beams.md)
  §8 "Visuals" and §9, where this record is called ADR-0062.
- **Verification:** `TractorBeamPacketTest` (size, round trip, disclosure by reflection, defensive
  read), `TractorBeamProjectorTest`, `TractorBeamCoordinatorTest` (cadence), `TractorBeamBandwidthTest`
  (per-observer bytes against ADR-0003), `TractorBeamEffectsTest` (client store, caps, fades, cues),
  `TractorLoopControllerTest` (the hum), `TractorBeamGeometryTest` (two transforms, six quads, the
  48-quad frame, accessibility), `TractorBeamStyleTest`, `TractorBeamClientStateTimescaleTest`,
  `ClientAssetCompletenessTest` (the three cues' assets, unchanged from ADR-0072 D11). Captures:
  [`verification/tractor-beam-vfx/`](../../verification/tractor-beam-vfx/README.md) was run live on
  2026-09-28 in a real development client, and all 16 shots were taken and looked at.
  D6 (T4): `TacticalReadinessCodecTest` (the v3 tractor row's
  golden bytes and its refusals), `TacticalReadinessProjectionTest` (row invariants),
  `TractorReadinessRowsTest` (per-seat naming, slot order, the omitted count), `TacticalTractorButtonsTest`
  and `TacticalButtonIdTest` (ids), `TacticalTractorPresentationTest`, `TacticalPageTest`,
  `TacticalLangKeysTest`, `TacticalTractorPanelTest` and `TacticalConsolePanelTest` (layout audits in the
  client's own font widths), `TacticalBandwidthBudgetTest`, `TacticalTractorKeysAuthorityTest` (the keys
  through the whole pipeline), `TowStateTest`, `BridgeReadoutPacketTest`, `BridgeReadoutCoordinatorTest`,
  `HelmConsolePresentationTest` and `HelmConsolePanelTest` (the Helm tow row). No client has drawn the
  Tractor page yet (see Consequences).

## Context

A tractor link is server state: which emitter holds which cell of which hull, with what force,
strain, power and heat, and why it ended (ADR-0072). A watcher needs to *see* a beam between two
moving hulls and *hear* it latch, hum and snap — and must learn nothing else from the channel. The
repository already answers each half of that for other effects: `ThrusterPlumePacket` and its
coordinator for a small per-ship state set on a rate-limited cadence, `WeaponFirePacket` for what may
cross the wire, `ThrusterPlumeGeometry` for welding ship-local points to a render transform, and
`ThrusterLoopController` for a loop the client never decides. A beam differs in two ways: it has two
ends on two different hulls, and its end is an event (a snap) as much as a state.

## Decision D1 — One packet per source ship, and what it may carry

`voidcraft:tractor_beam` carries one source ship's visible beams: the source's Valkyrien Skies id and
a count (9 B), then per beam the emitter point (24), the held hull's Valkyrien Skies id (8), the latch
point (24), the mode (1), a strain band 0–3 (1) and a phase — HELD, BROKEN or RELEASED (1). At most
`TractorBeamStyle.MAX_BEAMS_PER_SHIP` = 4 beams, so a packet is **at most 245 bytes**, pinned by
`TractorBeamPacketTest` against the real encoder.

**What is absent**, and proven absent by walking the payload's record components reflectively:
no `ShipKey`, no `ComponentKey`, no `WorldVector`/`Wrench` (force, torque), no `TractorFaultCode`, and
no component named for force, torque, watts, power, heat, fault, code, key, limit or strength. The
strain is a band, not a number, and an end is BROKEN or RELEASED, not a reason. The two hulls are
named by the ids a client already holds for every ship it renders.

`TractorBeamProjector` reads `TractorSystem.emittersOf` and emits **only latched emitters** — an idle
emitter is not on the wire, so the channel does not disclose a hull's emitter layout.
`TractorBeamVisual`, the server-side record, still carries the component key and the target's
`ShipKey` so an end can be matched to what a client was shown; `toSample` is the one place both are
dropped. The bootstrap hook resolves both engine ids through the Voidcraft adapter
(`VsShipAdapter.engineIdFor`) and leaves off the wire a beam whose target the adapter cannot address.

Points are `double`s in each hull's own model space: a Valkyrien Skies model (shipyard) coordinate is
far from the origin (`ModelPoint`'s own javadoc), so the plume packet's quarter-block shorts cannot
hold it. The reader refuses a non-finite point, one beyond 3.2×10⁷ m, an unknown mode or phase, a
RELEASE mode, a band past 3 and a count past the cap, dropping the entry rather than throwing on the
network thread, and drains trailing bytes.

Interest is `ThrusterPlumeBroadcast.withinInterestOfAny` over **both ends'** world points — 192 m from
either — so the crew being towed see the beam their hull is caught in. Sends are gated on
`ServerPlayNetworking.canSend`. There is no client ingress on this channel.

## Decision D2 — Cadence: transitions at once, bands every half second, a keep-alive, a cut three times

`TractorBeamCoordinator` is the `ThrusterPlumeCoordinator` shape — one delivery cursor per source
ship, the projection pulled only past the gate — and is also a `TractorLinkHook`, told every committed
transition in P8 before it publishes in P10 (`VoidcraftBootstrap` calls it after the thruster plumes):

- **LATCHED and MODE_CHANGED** make the ship due the same tick.
- **ENDED** turns the beam the client was last shown into a cut — the same beam, phase BROKEN for a
  fault, RELEASED for a crew release or a push that carried its target clear (`TractorBeamPhase.endedBy`)
  — which rides `CUT_PUBLICATIONS` = 3 publications (the one that announces it and two keep-alives),
  so a watcher who drifted out of range and back still sees it end, and is then forgotten. An end
  nobody was shown needs no cut; a REFUSED event put nothing on screen. An emitter that re-latches
  shows its new beam, never the stale cut.
- **A strain-band change** is published at most every `MIN_BAND_INTERVAL_TICKS` = **10** ticks.
- **A keep-alive** every `HEARTBEAT_TICKS` = 20 while anything is held.

The plan said four ticks for a band change. It was measured and changed: a band is the one change on
this channel that can repeat, and at four ticks a `tier-l-capital` tier — six ships, each holding four
beams whose bands move every tick — costs one observer **7.9 KiB/s**, close to the whole
`high-rate-presentation` share ADR-0003 gives every such channel together (8.4 KiB/s). At ten it is
**3.15 KiB/s** (six ships × 2/s × 269 B on the wire), which `TractorBeamBandwidthTest` measures through
the real coordinator and asserts is inside the half of that share the exhaust channel's own test
leaves (4.2 KiB/s), and equal to the arithmetic worst case. A steady tow costs the keep-alive alone:
one publication per ship per second, pinned exactly. Half a second is invisible on a coarse
brightness/pitch cue; every transition a player acts on is still immediate.

## Decision D3 — The client store never decides a beam holds

`TractorBeamEffects` (pure, in `voidcraft-client`) holds each ship's last authoritative set. A beam is
drawn because a sample said it holds, and fades over `CLIENT_FADE_TICKS` = 6 when it ends, drops out
of the set, or its ship goes unheard for `CLIENT_STALE_TICKS` = 60. A ship's packet is trusted for
four beams; at most `MAX_BEAMS_DRAWN` = 8 are drawn across every ship, the brightest kept.

**Cues come from transitions this client saw**: a beam it was not drawing that now holds is ENGAGED;
a beam it was drawing that arrives BROKEN is BROKE; RELEASED plays no snap (since tractor v2, 2026-12, it has a soft
sound of its own, `TRACTOR_RELEASE`), and an end this client never saw holding (a repeated cut for a late watcher)
is silent. Its limitation is recorded rather than hidden:
a watcher who comes into range of a tow already in progress hears the latch once, when the keep-alive
first reaches it, because to that client the beam is new.

The store's clock counts server-side Voidcraft ticks: under the developer timescale (ADR-0059) it
advances at the scale the client last heard (`ProjectileClientState.timescaleThousandths`), because
the keep-alive is counted in simulation ticks — at 0.25× two keep-alives are 80 client ticks apart,
longer than the stale window. The animation clock runs at the frame rate regardless
(`TractorBeamClientStateTimescaleTest`).

## Decision D4 — Geometry: two transforms, six quads, accessibility as input

`TractorBeamGeometry` (`voidcraft-adapter-vs-client`, pure) takes the source's and the target's
model-to-world transforms and puts **each end through its own hull's transform, once**; the beam is
whatever joins the two world points this frame, so it stays welded to both hulls while either turns.
Every returned coordinate is relative to the viewpoint, in `double`, before the renderer casts to
`float`. Both ends are cell centres inside opaque blocks, so the beam starts and stops half a block
out.

A beam is at most `QUADS_PER_BEAM` = 6 quads: two crossed glow ribbons, a core ribbon, the mode
chevron (none while holding), the emitter disc and the grip halo, each with a colour per corner.
Beyond `SINGLE_RIBBON_BEYOND_METRES` = 96 from the viewer it is one ribbon. With the store's cap a
frame is at most `MAX_QUADS_PER_FRAME` = 48 quads, however many ships are towing.

A ribbon's colour is interpolated between its ends only, so six quads cannot carry many travelling
crests: `TractorBeamStyle` drives the two ends half a band out of phase (`BANDS_ALONG_BEAM` = 1.5), which
reads as a sweep toward the emitter when pulling and away when pushing, and a chevron **travels** along
the beam the way the held hull is moving (`chevronAlong`), so the mode reads by shape and motion, not
hue. Strain brightens the beam; band 3 flickers.

Accessibility arrives as three booleans (`Look`) because this module may not see the client's config:
**reduced motion** stops the sweep and parks the chevron at the middle (a static gradient remains,
brightest at the emitter); **reduced flash** stops the flicker; the **colour-safe palette** draws the
Okabe–Ito sky blue, and the chevron carries the mode either way.

`TractorBeamRenderer` draws after translucent terrain, additively, with depth writes off and the shader
colour reset, as `ThrusterPlumeRenderer` does; a beam whose source or target the client cannot place
this frame is skipped for the frame.

## Decision D5 — Sound: two one-shots from the store, one hum per emitter

The receiver plays ENGAGED through `CombatAudio.tractorEngage` and BROKE through
`CombatAudio.tractorEnd(true, …)` via `CombatAudioClient`, so each spends its ADR-0072 D11 budget and
audible range like every one-shot, **at the point on the beam nearest the listener** — whoever is near
either hull, or under the beam, hears it from the beam. A cue whose hulls the client cannot place yet
is skipped rather than played at a guessed position.

`TractorLoopController` (pure) is `ThrusterLoopController`'s shape: one hum per (source, emitter),
only for held — not ending — beams, slewed in and out, cut only once silent, at most `MAX_LOOPS` = 4,
the loudest kept; pitch 0.9 + 0.1 per strain band, glided. `TractorLoopClient` reuses
`ThrusterLoopSoundInstance` (a puppet with no engine-specific logic) and moves each hum to the nearest
point on its beam every tick; an unplaceable or out-of-earshot beam asks for no hum. The worst case
the audio system can sound is now 26 one-shots + 6 engine loops + 4 hums = 36 voices.

## Decision D6 — The console: a Tractor page on Tactical, readiness v3, and a tow row on the Helm (issue #276)

**The page.** `TacticalPage` gains `TRACTOR` after `BANKS`, so the view selector steps Sections → Plot →
Banks → Tractor (ADR-0071 left it that way for this). The page draws over `plotRegion()` like the plot
and the Banks page, and keeps the title, alert band, designation row and command bar live. It shows the
seat's target and lock (the Banks page's header, from the seat's own Science report), one line saying
what Hold, Pull and Push will aim at — the seat's own designation when it has one, the emitter's axis
when it has none, which is `TractorPresets`' choice read here only to say it — and one block per emitter
the report carried: class glyph and name, one state word, what it holds, beam length, strain, strength,
power, heat, the last refusal or break in the fault's own words, and six keys. `TacticalTractorPresentation`
decides it; `TacticalTractorPanel` places it at fixed slots.

**Keys and ids.** Hold, Pull, Push, Release, one step weaker and one stronger, for T1 and T2: ids
`-109..-114` and `-115..-120` (`TacticalTractorButtons`), pinned with every other Tactical id by
`TacticalButtonIdTest`; `-121..-128` stay free. The id is all the client sends. On the server a mode key
becomes `TractorPresets.mode` for the pressing seat's own session — aimed `DESIGNATED` only when *that*
seat holds a designation — and a strength key steps the emitter's committed setting, read on the server
(`BridgeStatusSource.tractorStrengthPermille`), by `TractorPresets.STRENGTH_STEP_PERMILLE`, clamped to
100..1000. A key with no emitter behind it is refused locally with an action-bar line and never
submitted. The keys are `ConsoleButton`s (mouse only, no hold-to-activate), live only when the page
says an action could do something, and a greyed key's tooltip says why.

**Readiness v3.** `TacticalReadinessCodec.VERSION` goes 2 → 3: after the banks, a count, an omitted
count, how many of the omitted emitters hold a hull (counted, never named, so the engaged cue below
covers a beam past T2), and one `TractorEmitterReadiness` row per emitter, at most `MAXIMUM_TRACTORS` = 2, in
component-key order — five packed bytes (grade, operational, engaging, link mode and power; strength
in 10‰ steps; alarm, relation and strain in 100‰ bands; metres, saturating at 255; last fault) plus an
eight-byte token when the held hull is one the seat knows. The held hull goes in as a ship key and
comes out as that seat's own `SeatContacts.identify` answer: `DESIGNATED` with its token, `OTHER_CONTACT`
with its token, or `UNIDENTIFIED` with none — never a ship key, a position, a force or another seat's
designation, which is ADR-0067's rule for a struck ship. Rows are WEAPONS seats' only, as the report
is, and `TacticalReadinessCoordinator` hands seats with the same target and the same rows one report
object. The plan and the issue budgeted "at most 4 rows of about 14 B"; the widest v3 report is 815
bytes, **4,075 B/s** at the interval gate against the armament channel's 4,096 B/s allowance (half of
ADR-0003's patrol mean), so two more rows at their widest (26 B, 130 B/s) would not fit. Two rows is
the page's size too; an emitter past T2 is counted as `+N more` and is operated with
`/voidcraftdev tractor`, the plan's "mount selection past slot 1 (like #211)" non-goal.

**The engaged cue and breaks.** While any emitter holds a hull — a row's link, or the omitted-holding
count — the selector's label carries `TOW` after
the page name on every page, with a tooltip saying why, so a held beam is never out of sight behind
another page. A break already surfaces in the alert band as `TRACTOR_LOST` (ADR-0072 D10) and on the
emitter's own `Last:` line.

**The Helm tow row.** `HelmStationProjection` gains `tow`, a `TowState` — `NONE`, `TOWING`, `HELD`,
`TOWING_AND_HELD` — one byte on `voidcraft:bridge_readout`, inside the projection only a FLIGHT seat
receives. `BridgeReadoutSources.tow` supplies it from `TractorSystem.towing` (a live link from one of the
hull's own emitters) and `heldStrain` (one holding it); neither names the other hull. The coordinator
treats a new tow state as a display change. The Helm draws it as an eighteenth fixed row, `Tow:`, with
`HELD` as a warning, since another hull's beam fights every command she flies.

**Accessibility.** Every state is a word, not only a colour; colours go through
`ConsolePalette.stateArgb`, so the colour-safe palette applies; nothing on the page flashes (strain is a
steady banded colour), so reduced flash has nothing to stop; every key has a tooltip.

**Amended by [ADR-0081](0081-tractor-classes-tow-and-dock.md) D4 (issue #289).** The page has ten keys per
emitter: Tow, Dock and a tow length step each way take ids `-121..-124` (T1) and `-125..-128` (T2). The
strength keys no longer read `BridgeStatusSource.tractorStrengthPermille`, which is removed: they send a
relative step that the server applies at the drain, as `TRACTOR_SET_STRENGTH` is now an ACTION. The aim
line reads the server's own choice for the seat, carried on the rows, and not the target read-out.
Readiness goes to version 4: six bytes a row, and the widest report is 817 bytes, 4,085 B/s. The beam's
travelling marker has a shape per mode.

## Consequences and limits

- **Captures are recorded** (2026-09-28): all 16 shots, under llvmpipe software rendering. The
  harness's README says what each frame shows and how the paired frames were compared.
- The harness writes to the store directly, so a capture will show what a client does with a beam it
  was told about, not that the server told it; the wire and the server side are the tests above plus
  `scripts/block-built-tractor-smoke.sh`, which asserts the frames, not the pixels.
- The plan's "viewscreen appearance checked in captures" is not covered: the harness photographs the
  world view only.
- A late watcher hears one latch (D3). A beam to a hull the client has not loaded is not drawn and not
  heard until it is.
- The budget measured in D2 is this channel alone. The exhaust channel's allowance (4.2 KiB/s) plus
  this channel's measured worst case (3.15) is 7.35 of the class's 8.4 KiB/s; shields, weapon beams and
  projectile tracks share the rest and are still unmeasured, as `ThrusterPlumeBandwidthTest` already
  records.
- Shader work is #251 and out of scope.
- **The Tractor page and the Helm tow row have not been seen in a client.** Their layout is audited in
  the client's own font widths and their keys are proven through the server pipeline in process; no
  capture or live run has drawn them. `docs/tactical-console.md` ("Tractor beams") says how a live run
  should exercise the page.
- **A key names its emitter by slot.** The server maps T1 or T2 to an emitter at the press, from the
  ship's emitters in key order. The page numbers them from the last report, which is up to 4 ticks
  old, plus the round trip. Rotating a placed emitter registers it again under a new key, and
  removing T1 moves T2 up, so a press in that window acts on the emitter now in that slot. It is
  always one of the ship's own emitters, under the pressing seat's own lease, as with the fire-slot
  keys (ADR-0067). An independent review on 2026-09-29 found this and it was accepted as a limit. The
  same review found no authority or disclosure defect in D6.
- **The Bridge readout has no version field.** Since 2026-09-29, `BridgeReadoutPacket.read` refuses
  bytes left over after the last field (`BridgeReadoutPacketTest`). A layout that adds a field, as
  D6's tow byte did, is therefore refused by a reader that does not know it, not half-read. A client
  built before that check still misreads a newer readout; mixed builds are unsupported.
- **A cold ship's console kept no emitters** (the owner's Aeternum bug, 1 January 2027). A client forgets a ship's
  emitter states `TractorWire.EMITTER_STALE_TICKS` after her last set, and the server refreshed only ships with an
  emitter not cold, so six seconds after the last change an idle ship's Operations console had no emitter to draw a
  cone for. A ship with an open Operations seat is now sent them when first watched and every
  `EMITTER_REFRESH_TICKS`, cold or not (`TractorEmitterPublisher`, `TractorBeamBroadcastHook.watchFrom`). The feed
  also joins a ship's samples to her rows when she has more emitters than the report's rows, which drew none. The
  console's view carries the designation's name, how many emitters bear on her and why the seat's order was refused
  (ADR-0072's amendment of 1 January 2027); how the page shows them is the page's own.
