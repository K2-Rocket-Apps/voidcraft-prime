# Hull defense: polarization, breach fields, camouflage and the cloak

[ADR-0148](decisions/0148-hull-polarization-breach-fields-and-cloaking.md), Issue
[#548](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/548). All five Endeavours, the five Resolutions, the Strake, the
Bastion, the Thessaly, the Concordance and the Aeternum carry all of it. The Horizon carries all but the cloaking
device. Any ship built with the blocks below has it too.

## The hardware

| Block | What it does | Classes |
|---|---|---|
| **Hull Field Emitter** (`voidcraft:hull_field_emitter`) | Polarizes the hull within its reach; seals breaches; resists tractors | light, standard, capital, supercapital, strategic |
| **Cloaking Device** (`voidcraft:cloaking_device`) | Camouflage and the cloak | light, standard, capital, supercapital, strategic |
| **Defense Console** (`voidcraft:defense_console`) | The controls for all of it | — |
| **Emergency Breach Field** (`voidcraft:breach_field`) | Placed by the emitters only; no item | — |

Emitters and devices draw power from the ship's network like any other load, and heat up: overcharging (power level 4)
while restoring, absorbing hits, resisting a tractor, or driving a cloak hard. A tripped emitter or device shuts itself
off until it has cooled.

The **Endeavour** has two standard emitters in her keel (`(0, 0, -9)` and `(0, 0, 9)`), a standard cloaking device in
engineering's deck (`(-1, 1, -7)`) and her Defense Console on the bridge's starboard wall (`(-5, 2, 13)`). The **Strake**
has three standard emitters along her spine (`(1, 1, -30)`, `(-1, 1, 2)`, `(1, 1, 30)`), two standard cloaking devices
forward of engineering (`(±1, 1, -20)`) and her Defense Console beside the Automation Console (`(-4, 2, 30)`).

## The Defense Console

It stands on the bridge as the other bridge consoles do: a monitor on its stand whose screen is live, drawn from the
same public monitor words the other consoles show (ADR-0117). Its screen reads `DEFENSE`, her lowest polarized section as a
percentage with a bar, the stealth mode and phase, how many breach fields stand, the emitters working, and
`CONTAINMENT ALWAYS UP` with the alert level. Its frame takes the ship's alert colour like the others.

Right-click it to sit. Three columns:

- **Hull polarization**: a ring for each of the six sections (FWD, DORSAL, PORT, AFT, VENTRAL, STBD) filled to its
  charge; how many of her exterior cells are covered. **POLARIZE** / **OFF**, and **PWR 1** to **PWR 4** (3 by default;
  4 is an overcharge that heats the emitters while they restore).
- **Emitters and breach fields**: each emitter's class, whether it is working and its heat; each breach field's cells,
  integrity and phase (FORMING, HOLDING, UNSTABLE, COLLAPSED with its recovery countdown). Containment has no key: the
  column's foot says whether it is up (it is whenever an emitter has power).
- **Stealth field**: its mode and phase with a progress bar, engine load, stability and concealment, the devices'
  rating, and WEAPONS LOCKED while the cloak holds them. **OFF**, **CAMO**, **CLOAK**.

Below the columns, the **TRANSPORT INHIBITORS** strip has a key for each of her transport inhibitors, stepping its mode
OFF, HOSTILE ONLY, LOCKDOWN; red while one that is on is not working ([`transporters.md`](transporters.md),
"Inhibitors"). Damage Control's console has the same strip.

Power drawn against power served and the latest warnings run along the foot.

## On the Captain's console

The Captain's console (the Master Systems Display) has a **Defense** tab, key **8**
([ADR-0158](decisions/0158-hull-defense-on-the-master-systems-display.md)): the polarized plating as a lattice
over each side of the hull, the emitters and their reach, every breach field, the cloaking devices, and the stealth
field's signature ring, with the whole hologram veiled while she hides. It shows; it does not switch anything. See
[`ship-systems-display.md`](ship-systems-display.md) ("Defense").

## What each does in a fight

**Polarization** is drawn on her outside only; a hole held by a breach field does not light up the room behind it.
It takes damage after the shields and before the blocks: a hit on a polarized section drains that
section, and only what it cannot hold reaches the plating. Sections restore on their own after a short pause. Turning a
fresh section toward the enemy works as it does for shields. With shields down, a polarized hull still shrugs off a good
deal; with both up, a hit has to get through both.

Her hull shows it. Switched on, a white front runs out from each emitter and her blocks turn into broad metal plates
with current in their seams. The fewer plates a section has, the less charge it has left: blue and filling in, it is
charging up; orange and broken, hits have worn it down. A hit cracks the plating and glows until it cools, a big one
wide, a small one a spot.

**Breach fields** are always up whenever the ship has power: there is no switch. A hole in her hull inside an
emitter's reach is sealed at once, and the field stays up for as long as its emitter is powered. It goes down only when
it loses power (the emitter unpowered, destroyed or overheated) or when it is shot down: it holds the room's air and
takes hits until its integrity runs out, then collapses, and comes back up by itself after a short recovery as long as
there is power. A hole no field could take when it opened (an emitter too hot, every field already up, her hull not yet
scanned) is sealed as soon as one can. The destroyed blocks are still destroyed: place a block into a field cell to
repair it, and the field gives that cell up. The block has to close the cell. A chest, a fence or a torch does not: air
goes out past it, the repair is still owed, the Defense Console says which block holds the field open, and the field
comes back once you take that block away. Water, lava or fire in a hole does not stop a field, and none of them can flow
into one.

A field seals the **bare minimum first**: of the cells a hit took, the fewest that part her rooms from space (where her
outer face was, when there is a choice). It holds the air in as soon as those are filled, then **patches the rest of the
hole** outward from them, the plating behind and the crater in front, as far as its size allows. Only the seal counts
against an emitter's containment (6 cells light, 24 standard, 96 capital); a field holds up to four times that, at most
96 cells. It is a **field, not a physical block**: it keeps the air in, but crew walk through it, it has no outline and
it cannot be clicked. To repair, place plating against the hole's rim into the field's cell.

**Camouflage** drops the shields, halves polarization and makes the ship hard to see and hard to lock; she can still
fire, but every shot gives her away for a moment: everyone near sees the shimmer at her muzzle. A blast set off inside
one of her rooms is inside her hull, and her polarization and fields do not take it.

**In a Fleet Battle** neither camouflage nor the cloak is allowed: the console refuses them (`MATCH_FORBIDS`). Polarization
and breach fields work as everywhere else. Outside a match (survival) both are allowed.

**The cloak** drops the shields, takes polarization off and locks every weapon; she cannot be seen by anyone outside her,
and sensors struggle to find her, more so the slower she goes. Flying hard puts load on the devices: past their rating
the field becomes unstable and then breaks. Ordering shields up at Tactical decloaks her first; her shields come up once
the field has recovered.

## Who sees a cloaked ship

The server decides who is aboard: a player in a seat on her, or standing in one of her rooms (an airlock and a doorway
count). Once aboard, a player stays aboard while they are inside her hull's extent, even when a block broken from
inside opens the room to space, so she never vanishes around her own crew. Players aboard see her exactly as she is. Everyone else sees nothing of her (a camouflaged ship, a moving,
colour-matched ghost), not her blocks, the crew inside, her plumes and wake, her tractor beams, the sparks or the
effects, and hears nothing that starts on her: footsteps, doors, blocks broken or placed, engines. A camouflaged ship
whose ghost cannot be drawn yet (her blocks still arriving, or too many ghosts in view at once) is drawn as she is rather
than not at all. Crew who stepped out of the airlock in the last ten minutes see a faint outline of her field so they
can find her.

**Supported renderers:** vanilla, Sodium, and Sodium with Iris (shaders off). With an Iris shader pack the same hooks
apply but this is an observation, not a guarantee. OptiFine and Valkyrien Skies' Flywheel renderer are not supported
and may draw a cloaked ship. A modified client could always draw her: Valkyrien Skies sends every nearby client her
blocks so collision works.

## Recovery and inspection

- `/voidcraftdev inspect defense <ship>`: every section, emitter, device and field, the stealth field, block writes
  and orphans removed, and for each player online whether the server counts them aboard and whether she is hidden from
  them.
- `/voidcraftdev defense <ship> polarize on|off`, `power <1-4>`, `stealth off|camouflage|cloak`,
  `fields clear`, `strike <section> <energy> [n]`: as the console sets them, with the developer suite's server grant.
  `fields clear` takes every field down for good: its holes stay open until repaired.
- A field block nobody owns removes itself within five seconds. A hull-field file that cannot be read is set aside
  as `.unreadable` and the ship's holes are sealed again from the atmosphere's record of them.
- `-Dvoidcraft.defense.renderDiagnostics=true` (client) logs which hide path is active and each ship's draw mode.

## Checking it

- `HullDefenseIntegrationTest`: the in-process run on a spawned Strake (damage order, breach lifecycle, the cloak's
  gates, tractor resistance).
- `verification/hull-defense/capture.sh`: the filmed real-client tour on one client (see its README).
- `scripts/hull-defense-multiplayer-smoke.sh`: a dedicated server and two real clients, one aboard and one outside:
  who sees her under camouflage and the cloak, walking in and out, a late join, what each is sent, and a restart.
- `scripts/hull-defense-server-perf.sh [strakes]`: the server tick (TPS/MSPT), GC pauses and heap of N Strakes and an
  Endeavour with their hull fields off, polarized, under fire, breached, camouflaged and cloaked. Run it on the
  reference server (the R710); a number from any other host decides nothing.
