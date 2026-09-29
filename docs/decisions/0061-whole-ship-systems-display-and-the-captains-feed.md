# ADR-0061: The whole-ship systems display and the Captain's feed

- **Status:** **Accepted**
- **Decision date:** 2026-09-27
- **Owning request:** the repository owner's request for "a proper whole-ship systems
  visualization": an animated 3D ship schematic showing shield geometry and health around the
  ship, localized hull damage, subsystem and power state, weapons, sensors and contacts, and
  atmosphere and compartments, all from real authoritative ship state, not decoration. There is no
  separate GitHub issue.
- **Amends:** [ADR-0045](0045-bridge-readout-channel-and-role-scoped-console-disclosure.md) by
  adding a second channel owed to one role (`COMMAND`) on the bridge readout's entitlement frame,
  and `BridgeReadoutCoordinator.Observer` by one grant bit; [ADR-0047](0047-tactical-science-captain-damage-control-consoles.md)'s
  Captain console, which was an alerts-only panel and is now the systems display.
- **Amended by:** [ADR-0084](0084-msd-hologram-on-the-gpu.md), which replaces D7's hull derivation and
  D8's hologram rendering — the hull at one block a cell, meshed off the render thread and drawn on the
  GPU in depth with one perspective camera for it and every overlay — and fixes the footer's overlap.
  The feed, D1 to D6, is unchanged.
- **Developer guide:** [`docs/ship-systems-display.md`](../ship-systems-display.md).
- **Verification:** `ShipSystemsCodecTest`, `ShipSystemsProjectionTest`, `ShipSystemsProjectorTest`,
  `CompartmentBoundsTest`, `ShipSystemsCoordinatorTest`, `ShipSystemsPacketTest`,
  `SystemsDisplayPresentationTest`, `SchematicGeometryTest`, `SystemsDisplayModeTest`,
  `SystemsDisplayLayoutTest`, `SystemsDisplayChipsTest`, `SystemsDisplayCalloutsTest`,
  `CalloutLayoutTest`, `PowerFlowNetworkTest`, `SystemsDisplayChangesTest`,
  `ShipSystemsDisplayIntegrationTest`, and ADR-0084's hologram tests (`SchematicMeshBudgetTest` and
  the projection's tests in `SchematicGeometryTest` went with the classes they tested)
  (the sandbox Endeavour, a Captain seated through the production station protocol, and the feed
  following a hit component, a drained face, a colour change, a hull hit and a reactor scram),
  `CascadeEngagementDisclosureTest` (no seat in the Issue #171 fight is ever sent the channel) and
  `ConsoleScreenLiteralsTest`, every build; `verification/systems-display/` (real-client
  screenshots and a video of the display during `scenario fleet 3`).

## Context

A Captain seated at the Captain's console was shown one line: the ship's ambient alert level
(ADR-0047). Everything the owner asked for already existed on the server — the component registry,
the shield bank, the power topology and allocation, the reactor thermal view, the compartment
topology and gas, the durable breach cells and the damage state's per-block integrity — and some of
it already reached other seats in slices: Tactical sees the shield faces, Engineering sees the
reactors and networks, Damage Control sees breaches and hazards. Nothing drew the ship as a whole,
and nothing sent a Captain any of it.

Five projections for this state already existed in `voidcraft-contract`
(`ComponentProjection`, `ShieldShipProjection`, `DamageShipProjection`, `PowerShipProjection`,
`AtmosphereShipProjection`) with no production caller. They did not fit: none carries a cell, which
is the one thing a 3D schematic needs to put a mark where a thing is, and together they would have
been five packets with five cadences for one screen.

## Decisions

### D1. A `voidcraft:ship_systems` channel, owed to `COMMAND` seats of their own ship

One projection, `ShipSystemsProjection`, built by `ShipSystemsProjector` from committed state and
delivered by `ShipSystemsCoordinator` on the bridge readout's own entitlement frame
(`BridgeReadoutEntitlements.observersOf`): an open station session, an online actor, on the ship
being published. Of those seats only one whose role the server's permission table grants the
`COMMAND` domain receives it — in the standard table, the Captain. `BridgeReadoutCoordinator.Observer`
gains a `commandPermitted` bit read from the same table, so an add-on role granted `COMMAND` gets
the display without touching this code.

The coordinator is `TacticalReadinessCoordinator`'s contract: a pair missing from the frame, or
whose seat lost `COMMAND`, is actively cleared, and a clear the channel refuses is retried every
publish until it lands, so standing up leaves nothing on the client; a send the channel refuses is
not taken as delivered; a reconnect delivers the whole current picture. A seat sent a Science report
**or a bridge readout** this tick is held back to the next without being charged its interval, so
this channel's 8 KiB never shares a tick with either of the other two large packets a Captain
receives (ADR-0003's per-observer tick ceiling).

### D2. What a Captain may see, and why it is not an escalation

The projection describes the observer's own hull and nothing else:

- every installed component — type, ship-local cell, health, operating state, and the committed
  allocation share that fed it (demand, served fraction, shed reason), keyed exactly as the solver
  keys it (a node by its node id, an adjacent load such as a beam mount by its component key);
- the six shield faces (charge, capacity, raised, collapsed, emitter count) and the field colour
  the crew has set (ADR-0063 D13);
- the power budget summed over every network, and each reactor's mode, output against its ceiling,
  heat against the damage threshold and alarm;
- each compartment's volume, pressure, oxygen, breach and starved-life-support flags, and the box
  its cells fill (D5); the durable breach cells; and the most damaged hull blocks still standing
  (D6).

ADR-0045 D3 records that a seat is "crew" by holding an open session, and that disclosing ship
state to someone who can already command the ship is not an escalation. Every value above is the
ship's own state, and each is already shown to some seat on the same ship at finer resolution —
Engineering's reactors and networks, Tactical's faces, Damage Control's breaches. The Captain is
given the union at display resolution and **no command authority**: the display issues nothing.

What it deliberately does not carry:

- **Anything about another ship.** There is no contact, target or foreign cell field. The contacts
  on the display are the seat's own Science report (every seat is a sensor observer and already
  receives one, ADR-0031), turned into the ship's frame on the client. This channel adds no
  sensor disclosure at all.
- **Fire-control detail.** Capacitor charge, heat, cooldowns and the fire path's refusal reasons stay
  on Tactical's `tactical_readiness` channel (ADR-0050), owed to `WEAPONS`. The Captain sees whether
  each mount is intact, fed and operating, which is its condition, not its readiness to fire.
- **Crew, station leases and alert causes** beyond what the bridge readout already sends the seat.

The interior layout this carries — where every system sits, each compartment's box and every breach
— is exactly the state `PermissionedCompartmentInspector` guards for remote callers, because an enemy
must not be able to ask for it. The Captain's console is not a remote caller: to receive this a
player has to be standing at the console aboard the ship and hold an open session there, which is
ADR-0045 D3's definition of crew. A boarder who fights their way to the Captain's chair and sits
down therefore sees the ship's systems display, exactly as a boarder at Engineering can already scram
its reactor. Tightening who may open a session at all is Issue #18's to reopen, and it would narrow
this channel with every other.

### D3. Bounds, quantisation and budget

| List | Ceiling | Beyond it |
|---|---|---|
| component type ids | 32, each ≤ 48 characters | components of further types are counted as omitted |
| components | 192, systems before conduits | `omittedComponents` |
| shield faces | 6 or none | — |
| reactors | 8 | `omittedReactors` (also counts a reactor with no component record to place it) |
| compartments | 32, largest first | `omittedCompartments` |
| breach cells | 64, mint order | `omittedBreaches` |
| damaged hull blocks | 96, the most damaged of those examined | `damagedBlocks` is the ship's total |

Charges, integrity, heat and served power ride in 20‰ steps, health in 10‰ steps, oxygen in 10‰,
pressure in 500 Pa steps and watts at three significant figures, and a positive value never shows
as zero — heat, pressure and oxygen included — nor a partial one as whole. A shield recharging a little every tick is therefore not a
packet every tick.

`ShipSystemsCodec` leads with a version byte, carries cells as unsigned 16-bit offsets from the
projection's smallest corner (shipyard cells are tens of millions; a hull spans dozens), and
refuses a hull spanning more than 65,535 cells rather than wrapping. Every list at its ceiling with
the longest type ids encodes to **7,442 bytes** (`ShipSystemsCodecTest`) against the channel's
**8 KiB** budget, half ADR-0003's smallest per-observer tick ceiling. The Endeavour encodes to
**2,989 bytes** (`ShipSystemsDisplayIntegrationTest`), and a settled hull sends nothing.

### D4. Cost on the server

`ShipSystemsCoordinator` considers a pair at most every **10 ticks** and projects a hull at most
once per publish however many Captains it has, and not at all when it has none. One projection is
one walk of the list of component records the registry hands back (systems, then conduits), one
pass over its reactors, compartments and faces, at most 1,024 partial-integrity entries each checked
against the block standing in its cell (D6), at most 64 breach cells read without copying the rest
of the durable set, and — at most once every 40 ticks, and only when the topology changed — the
walk of D5. Nothing is re-flooded, re-solved or re-scanned for the display.

Stored energy is summed only over stores still on a network: the allocator's ledger keeps the charge
of a store that was destroyed or cut off, and counting it against a capacity that no longer includes
that store read a draining battery bank as full.

### D5. A compartment's box is measured from published members, once per topology version

A published compartment names its volume and one anchor cell, not its extent. `CompartmentBounds`
walks the compartment's own members outward from the anchor through the published view's immutable
lookup, never the live mirror: the anchor and each visited member's six neighbours are probed, so a
measurement costs at most seven probes per member cell. It visits at most the compartment's
declared volume, largest compartments first, within **8,192 member cells per measurement**, and a
hull is measured **at most once every 40 ticks**: the topology version moves on every effective
block write, so a hull under fire would otherwise be walked on every projection. A measurement is
keyed by the topology version and the published lookup it walked, so a hull re-registered under the
same key with a restarted version is measured afresh at once: within one registration the version
only climbs, so a version that went back, or repeated over a different lookup, is a restart, while a
version that climbed is the same hull under fire and waits for the 40-tick throttle. Between measurements a room keeps its last
box, a room the last measurement did not know has none, and a compartment the budget does not
reach is sent without a box rather than with a wrong one. A hull whose Captain stands up is
forgotten. (The first budget, 65,536 cells, cost a measured 9.6 ms median on a 64,000-cell room;
the review below found it.)

### D6. Hull damage is the damage state's own partial integrity

`DamageState` gains `integrityCount(ship)` (constant time). The projector reads at most the first
1,024 entries in cell order. `DamageState` invalidates an entry lazily — a block mined out or
replaced after a hit keeps its entry until the damage or repair path next touches that cell, and the
entry is persisted — so each entry read is checked against the block standing in its cell now, as
the damage path itself would read it, and one whose block has changed is neither shown nor counted.
The 96 standing blocks with the least integrity left are sent, in cell order so an unchanged hull
compares equal. `damagedBlocks` is the standing entries read plus every entry past the scan,
unchecked, so it is exact whenever a hull holds no more than 1,024. A cell the block sampler cannot
read at all (a sampling fault, not a changed block) is treated as still standing and is shown and
counted, because hiding real damage on a read fault is the worse error.

### D7. The client draws only what the server said, and says so when it has not

`CaptainConsoleScreen` becomes the systems display: the schematic in the middle, shields, power and
reactors on the left, weapons, hull, atmosphere and contacts on the right, and layer switches
along the bottom (hull, shields, systems, air, damage, contacts). `SystemsDisplayPresentation`
(in `voidcraft-client`, unit-tested without a client) decides every panel line, every mark's
colour and every animation from one projection; `ShipSchematicView` draws them.

The hull's shape is the one thing the client derives: the exposed faces of the blocks it already
holds for the ship it stands in, rebuilt at most every two seconds from a bounded scan (≤ 262,144
cells). That is geometry the client already renders; every condition drawn on it comes from the
projection. A panel with no projection reads "Awaiting the ship's systems feed", never a healthy
ship. A shield face's changed charge eases from the previous projection's value to the new one over
half a second and never overshoots it; power, reactors and rooms show each projection as it
arrives. Reduced motion stills every pulse and the automatic turn; reduced
flashing holds destroyed marks, collapsed faces and vacuum steady. Every word is a translation key
(`ConsoleScreenLiteralsTest` guards all three files).

### D8. The Master Systems Display: a hologram with a mode per tab

The owner asked for the display to be redesigned rather than recoloured: the ship as a large
animated hologram at the centre, clear overlays for every system, damage that lights up where it
happens, less text, and each tab its own visual mode. D1 to D6 are unchanged — nothing new crosses
the wire — and D7's layout is replaced:

- **Seven modes, not six layer switches.** Overview, Shields, Power, Weapons, Damage, Atmosphere
  and Sensors (`SystemsDisplayMode`). Each sets the camera's distance and tilt, whether the hologram
  turns by itself, the hull's tint, how strongly each overlay is drawn, and which systems' blocks
  glow at full strength. `DisplayTransition` eases all of it exponentially (about a third of a
  second), so choosing a mode swings the ship round and cross-fades its overlays; the Sensors mode
  settles into a near-plan view (about 70° down), bow up. Tabs, chips, the number keys and the arrow keys choose a mode.
- **The hologram is the display.** It is fitted to everything the chips and card leave free, about
  two thirds of the panel at a 640×360 GUI, and drawn additively over a projector ring, so it
  reads as light and needs no depth sort. Faces seen edge-on are brighter than faces seen square,
  which draws the silhouette and the decks, and a scan band climbs through the hull. *(Superseded by
  ADR-0084: the hull is now depth-tested, lit and drawn on the GPU; this bullet and the cost bullets
  below record the display as D8 built it.)*
- **Overlays drawn where things are.** Every overlay comes from the projection:
  - shield faces as lit caps with their charge written on them;
  - power running out from every live source down every conduit, and dark where no live source
    reaches (`PowerFlowNetwork`: a breadth-first walk from running reactors and working
    generators through the client's power blocks, entering no component the server reports
    destroyed or offline, bounded to 4,096 links and redone only when the hull or the projection
    changes. A walk stopped by that bound names nothing dark, and a run past a conduit the
    projection did not list is drawn faint, as the blocks' shape rather than the server's word);
  - reactors as cores whose rings turn as fast as they work, with a heat gauge round each;
  - each mount's bearing as a fan along the facing its block records (a weapon mount's facing is
    where it aims, `WeaponMountBlock`), coloured by its condition;
  - rooms filled to their pressure and venting particles at every breach;
  - hit blocks glowing by how badly;
  - contacts on the sensor ring.
- **Alerts pinned to the hull.** `SystemsDisplayCallouts` picks the alerts a mode is about, ranks
  them worst first and gathers those of one kind within four blocks. `CalloutLayout` stacks their
  labels down the stage's margins without overlap or crossing leaders.
- **What got worse lights up where it happened.** `SystemsDisplayChanges` compares the projection
  that arrived with the one it replaced — a new breach, a face collapsing or losing charge, a core
  scramming, a component's condition worsening, a hit block, a room's air getting worse — and the
  hologram throws a shockwave at each place, or lights the face. Both inputs are the server's, so
  nothing flashes on a guess.
- **Less text.** Six status chips replace the side panels: one figure, one ring gauge and one line
  each. One card lists the current mode's own section.
- **Bounded cost, measured.** The independent review measured the old per-frame hull work at a
  median of 74 ms for a large decked hull and about 3 MB of garbage a frame for an Endeavour-sized
  one. Now:
  - The hull is read a bounded 16,384 cells a frame into a byte grid (`SchematicVoxels`); a hull
    of 65,536 cells or fewer is read whole on the first frame.
  - Its skin is built with at most 24,576 faces (`SchematicMesh.MAX_FACES`), from two-, four- or
    larger-block cells when the blocks' own faces would be more. The display says so ("Hull drawn
    at 4-block detail").
  - Each frame projects those faces into flat arrays without allocating, and every other mark into
    a fixed pool of points.
  - The hull is read again every two seconds, and its mesh and power walk are rebuilt only when
    that read finds a block, a block's system or a mount's facing changed.
  - `SchematicMeshBudgetTest` pins the budget on the review's three fixtures: an Endeavour-sized
    shell at one-block cells, a 40×24×256 decked hull at four-block cells, and a 64³ checkerboard.
    Its log records 5–7 ms to build each on the review container.
  - A hull larger than the scan still gets every overlay the projection describes. Its skin, its
    power runs and its mounts' bearing fans come from its blocks, so they are not drawn.
- **A rotation, never a mirror.** `SchematicProjection` drew the right-handed ship-local frame into
  a left-handed screen. It now draws a proper rotation (`projectionIsNeverAMirror`), so a console
  on a hull's −X side is on the right of the display seen from astern, as it is aboard.
- **Room for the alert strip.** The panel leaves 41 pixels under itself wherever the screen is
  tall enough, so the bridge's ship-alert strip, drawn outside every console, has its header and a
  row at every common GUI size. `SystemsDisplayLayout` lays out every rectangle; its test sweeps
  over ten thousand GUI sizes for overlap, clipping and an empty stage.

## Review

Two independent reviewers read this work with different briefs. One reviewed the shield-colour
change it merges with and found three untested paths (fixed separately). One reviewed the feed for
disclosure, bounds and staleness, confirmed nothing reaches a seat without `COMMAND`, and found
eight defects, each confirmed by a probe: stored energy counting destroyed stores (D4), stale hull
damage for removed blocks (D6), the compartment walk's cost and whole-hull copies (D4, D5), an
arithmetic overflow escaping the codec unwrapped, type ids the encoder wrote and the decoder
refused, the sink-refusal paths untested, the per-observer ceiling claimed but unmeasured (D1's
hold-back behind the readout), and this record missing. Each has a test that fails without its fix
(`ShipSystemsProjectorTest`, `CompartmentBoundsTest`, `ShipSystemsCodecTest`,
`ShipSystemsProjectionTest`, `ShipSystemsCoordinatorTest`, `ShipSystemsDisplayIntegrationTest`).

Two more reviewers read the finished display before D8, again with different briefs:

- **Client rendering.** This reviewer found eight defects; D8 was written to fix them:
  - the unbudgeted per-frame hull work above;
  - the alert strip never drawn at common GUI sizes;
  - the mirror image;
  - breach marks lost when no room had a box — breaches are now drawn from their own cells;
  - buttons off-screen and a client crash at narrow widths — `SystemsDisplayLayout` never yields
    an empty stage;
  - stale tooltips when the ship was lost;
  - a breached room at 95 kPa labelled vacuum (now "venting");
  - an omitted-room count read as bad air;
  - a load 0.1% short reading amber;
  - a breach ring that ignored reduced flashing;
  - another mod's type ids taken for Voidcraft's.

  Each fix has a test (`SchematicMeshBudgetTest`, `SystemsDisplayLayoutTest`,
  `SchematicGeometryTest.projectionIsNeverAMirror`, `SystemsDisplayPresentationTest`).
- **Authority, persistence and documentation.** This reviewer found no functional regression. It
  found records that no longer matched the code:
  - ADR-0063 D13's statement that only a Shields seat is shown the field colour;
  - D5's probe count;
  - D5's re-registration claim — the code now re-measures a new lookup at once
    (`CompartmentBoundsTest.aNewLookupIsMeasuredAtOnce`);
  - D6's unreadable-cell case;
  - D7's easing;
  - two stale guides and two stale comments.

  It also noted that a client of a different version decoding the shield-impact packet could throw
  on the network thread. That receiver now drops an undecodable packet, as the readout and systems
  receivers already did.

A fifth reviewer read the redesigned client code after D8 and found eight defects, each fixed and
re-run:

- a hit block or breach flashing merely for entering a list the server caps — a change now flashes
  only against a complete earlier list (`SystemsDisplayChangesTest.cappedListsDoNotFlashOnAGuess`);
- the whole mesh rebuilt, and the power walk redone, every two seconds for an unchanged hull
  (`SchematicVoxels.sameAs`);
- a hull that grew past the scan keeping the smaller hull's bearings and power runs;
- a capped walk, or a conduit past the list, drawing powered runs as dead
  (`PowerFlowNetworkTest`);
- reduced motion leaving the Sensors plan where it opened (`SystemsDisplayModeTest`);
- a sensor array with no reported condition drawn healthy;
- thousands of small arrays allocated a frame in the overlays;
- five statements in this guide the code did not do.

## Consequences and known limitations

- On a large hull the component list loses conduits first. The Endeavour has 208 components and
  sends 192; the 16 omitted are conduits, which the schematic already draws from their blocks.
  A healthy conduit is not marked at all; a hurt one is.
- A compartment is drawn as its bounding box, so an L-shaped corridor overdraws the corner it
  wraps. Its pressure, oxygen and breach state are exact.
- A hull holding more than 1,024 partial-integrity entries counts the ones past the scan without
  checking them, so its damaged-block total may include blocks since removed.
- A component type id outside printable ASCII, longer than 48 characters or with more than one
  colon cannot ride the wire unchanged; its components are left out and counted as omitted
  (`ShipSystemsProjection.acceptsTypeId`). Every built-in type qualifies.
- `CompartmentAtmosphereSystem.statuses` reports a compartment with no gas entry yet as vacuum. A
  republished topology is solved in the same tick, before this channel publishes, so the window is
  not expected to reach a Captain; nothing here distinguishes the two if it did.
- A clear the channel refuses on exactly the tick a ship leaves the active set cannot be retried,
  because the client's id for that ship is gone with it (the bridge readout shares this). The client
  keeps the stale projection until it reconnects or is next sent one for that ship; it is drawn only
  while the player is aboard that ship and seated at its Captain's console, which re-sends at once.
- Contacts are placed on a ring by bearing and the plot's range fraction, not at their distance,
  because the Science report discloses a bearing sector and a range band, not a position.
- The display needs the player aboard the ship (`VsClientShipTransforms.shipCarrying`), which a
  seated Captain always is. `CaptainConsoleMenu` carries no ship id, so a Captain docked inside
  another ship's box could in principle be shown that ship's hull with "Awaiting feed" beside it.
- `ShieldRegion` named `+X` starboard, which is port in a right-handed frame with the bow at `+Z`.
  Drawing the hull truthfully exposed it; [ADR-0062](0062-ship-handedness-port-is-plus-x.md)
  corrected the names everywhere, so the display, Tactical and the Helm agree with the geometry.
- A hull whose exposed faces exceed the budget is drawn from coarser cells, which loses interior
  walls and can bury a system block inside a coarse cell; every system is still marked from the
  projection itself. At D8's 24,576 faces that took in the Cosco, which was drawn from 4- and 8-block
  cells as a few white blobs; ADR-0084 raised the hull to one block a cell and the budget to 1,500,000
  greedy-meshed quads and edges, which she fits.
- The status note and the controls hint shared the stage's last row and, on a narrow stage, were
  printed over each other. ADR-0084 D7 gives each a row.
