# ADR-0158: Hull defense on the Master Systems Display

- **Status:** **Accepted**, 2026-11-06 (the owner asked for it and chose view-only, like every other mode of the
  Captain's console).
- **Owning request:** the repository owner's request that the Captain's console show hull polarization, camouflage
  and the cloak: "we added hull polarisation and cloaking and camouflage but the captain's console doesn't show them
  ... I want something cool on it, a new screen to press on and everything for it, just like everything else", then
  "just make it view only like everything else in the captain's console, make it really cool". There is no separate
  GitHub issue.
- **Amends:** [ADR-0061](0061-whole-ship-systems-display-and-the-captains-feed.md) D2 (what a Captain may see) and D3
  (bounds), and D8 (a mode per tab); [ADR-0148](0148-hull-polarization-breach-fields-and-cloaking.md) D9, which said
  the crew's hull field report is "never sent to anyone but a seat at her Defense console".
- **Developer guide:** [`docs/ship-systems-display.md`](../ship-systems-display.md) ("Defense"),
  [`docs/hull-defense.md`](../hull-defense.md).
- **Verification:** `ShipSystemsCodecTest`, `SystemsHullDefenseTest`, `ShipSystemsDefenseProjectionTest`,
  `HullDefensePresentationTest`, `SystemsDisplayModeTest`, `SystemsDisplayLayoutTest`,
  `HullDefenseIntegrationTest.theCaptainsFeedCarriesHerDefenses` (a spawned Strake polarized, breached and cloaked,
  read through the production wiring), every build. No real-client capture has been run for the new mode yet.

## Context

ADR-0148 gave ships polarized plating, breach fields, camouflage and the cloak, and a Defense console to work them.
The Captain's console, the Master Systems Display (ADR-0061), is the one place that shows the whole ship, and showed
none of it: its feed, `voidcraft:ship_systems`, carried no hull-field state, emitters and cloaking devices fell in no
system family (their type ids are `voidcraft:defense/...`) and so glowed as plain hull, and a cloaked ship looked on
the display exactly like one in plain sight.

## Decisions

### D1. The Captain's feed carries the hull's defenses

`ShipSystemsProjection` gains `Optional<SystemsHullDefense> defense`, empty for a hull with no emitter, cloaking
device or breach field. It is the Defense console's own `HullFieldReport` at display resolution, built by
`ShipSystemsProjector.defenseOf` from the hull field system's committed report and its presentation (for each
emitter's reach and each breach field's cells, reduced to a box), through a narrow `ShipSystemsSources.DefenseSource`.
Nothing is computed for the display. It is published on the same entitlement frame, cadence and change gate as the
rest of the feed (ADR-0061 D1): only to a seat holding `COMMAND`, and only for its own ship.

### D2. Disclosure: why this is not an escalation

ADR-0148 D9 kept the crew's report to a Defense seat. ADR-0061 D2's argument applies unchanged: every value is the
ship's own state, a seat that can open a session at her Captain's console is crew (ADR-0045 D3), and the Captain is
given the union of the stations' displays at display resolution and no command authority. The breach fields' boxes
are her own interior, which ADR-0061 already sends a Captain as compartments and breach cells. Nothing about another
ship is added. ADR-0148 D9 is amended to read: never sent to anyone but a seat at her Defense console or a seat holding
`COMMAND` on her (this channel).

A ship that is cloaked hides from *outsiders* (ADR-0148 D10); a Captain seated at her console is aboard and already
sees her exactly as she is, so the feed is not withheld while she hides.

### D3. Resolution, bounds and budget

| Value | On the wire |
|---|---|
| six sections | state, charge and coverage in 20‰ steps, restoring paused |
| emitters | at most 12, by cell; class, working, tripped, heat (20‰ steps, to 2,000), reach, fields held |
| cloaking devices | at most 6, by cell; class, working, tripped, heat |
| breach fields | at most 12, standing fields first; phase, cells (to 255), integrity in 20‰ steps, recovery in whole seconds, box |
| stealth field | mode, phase, progress, load (to 2,000), stability and concealment in 20‰ steps, rating in kN at three significant figures, weapons locked, last fault as its `HullFieldFaultCode` (never free text; a name this build does not know is sent as none) |
| power | demand and served at three significant figures |

Every list past its ceiling is counted. `ShipSystemsCodec` moves to version 3 and appends a flag byte and the block.
The defense block at its caps is **513 bytes**; the widest projection the record admits is now **7,958 bytes** against
the channel's **8 KiB** budget (`ShipSystemsCodecTest.capsFitTheBudget`, `defenseAtCapsCountedInTheBudget`). A
client and server of different versions drop each other's packets, as before.

Server cost: one `report` and one `presentation` per hull per publish for a hull with a Captain seated, both bounded by
the hull field system's own ceilings; nothing else.

### D4. An eighth mode: Defense

`SystemsDisplayMode.DEFENSE` is the last tab (key 8; the Viewer page moves to 9, `V` unchanged), with three new
overlays: `POLARIZATION`, `HULL_FIELDS` and `STEALTH`. It shows:

- **The plating:** each section a lattice of light hugging its side of the hull's box, as bright as it is charged;
  sweeping while the emitters spread over it, an amber beat while a hit holds its restoring, a broken red when
  depleted, absent when off. Each section carries its charge.
- **The emitters:** a core with turning rings, a heat gauge, a ring as wide as its reach with a pulse running out to
  it; red and crossed when tripped.
- **The breach fields:** a glowing box over each hole, as bright as it is whole; flickering when unstable; a red outline
  and a countdown when shot down.
- **The cloaking devices:** a violet core whose halo opens while the field works (green under camouflage).
- **The signature ring:** on the projector's floor, the concealment the field buys as an arc closing round her, the
  engines' load against the devices' rating on an outer ring (half way round is the rating), stability in lit
  segments, and ripples washing across the floor while the field engages or drops.
- **The veil:** the hologram's hull shader takes a `HoloVeil`: under the cloak the body of the plates fades to a glass
  ghost of rims and panel lines, under camouflage the plates take the field's tint in slow bands; a ripple runs along
  the hull while it engages or drops and an unstable field tears rows of the image. Full in the Defense mode, at 40% on
  every other, so a Captain never mistakes a hiding ship for one in plain sight.

A seventh chip leads with the stealth field while it works (CLOAK or CAMO, its phase, the concealment it buys), else
the weakest section's charge, else OFF. The card lists the plating, the stealth field, then the emitters and breach
fields; the Overview card says when she is hiding and whether that holds her weapons. Alerts are pinned for a depleted
or failing section, a tripped or offline emitter, a downed or unstable field and an unstable stealth field; flashes
light a section emptied or drained by a hit, a field shot down or failing, an emitter tripping and the field breaking.
The Damage mode draws the breach fields too.

Hull field emitters and cloaking devices glow in the shields' family: they stand beside the shields in her damage
order, and the hull shader's eight families are fixed (ADR-0084), so a ninth would need a shader change for no reader.

Reduced motion stills every sweep, pulse, ripple and the veil's clock; reduced flashing holds the depleted and unstable
flickers steady and takes the veil's tearing out.

### D5. View only

Like every other mode, the Defense mode issues no command. Polarization and stealth stay the Defense console's; a
Captain who wants them takes that console's controls by the existing claim (ADR-0132) from the command chair.

## Consequences and known limitations

- A breach field is drawn as the box its cells fill, so an L-shaped seal overdraws its corner; its phase and integrity
  are exact.
- Thirteen or more emitters, seven or more devices or thirteen or more fields are counted, not drawn.
- The Defense mode's sections are labelled at the middle of each side of the hull's box, which on a tapered hull can
  sit off the plating.
- No real-client capture of the mode has been run yet; `verification/systems-display/capture.sh` still visits seven
  modes.
