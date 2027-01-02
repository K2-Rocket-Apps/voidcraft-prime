# The Master Systems Display (the Captain's console)

Right-click a Captain's console aboard your ship to open the **Master Systems Display**. Your ship
fills the middle of it as a turning 3D hologram of her own blocks, block for block, standing on a
projector ring: lit plates with panel lines ruled across them, a bright rim where a surface is seen
edge-on, crisp lines along her folds, soft scanlines and a scan band climbing through her. Seven
status chips run down the left, and a card for the current mode sits on the right. Along the bottom
are eight tabs, one per mode. Everything the display shows is what the server holds for your ship
at that moment. [ADR-0061](decisions/0061-whole-ship-systems-display-and-the-captains-feed.md)
records the decisions, the disclosure rule and the budgets (D8 is the redesign),
[ADR-0084](decisions/0084-msd-hologram-on-the-gpu.md) how the hologram is built and drawn, and
[ADR-0158](decisions/0158-hull-defense-on-the-master-systems-display.md) the Defense mode.

## The modes

Each tab is its own view of the ship. Choosing one swings the hologram round to that mode's camera
and fades its overlays in over about a third of a second.

| Tab | Key | What it shows | Camera |
|---|---|---|---|
| **Overview** | 1 | Every system at a glance, and the alerts that matter most pinned to where they are | Three-quarter view, turning |
| **Shields** | 2 | The field in the colour Tactical set. Each face is a lit cap with its charge written on it; a collapsed face flickers red, a lowered one is grey. The card has a plan of the six faces | Low, drawn out to the bubble |
| **Power** | 3 | Power running out from every live reactor and generator down every conduit, pulses as fast as she is working. Runs no live source reaches are dark; a run past a conduit the server did not list is drawn faint, without pulses, because its condition is unknown. Each core's rings turn with its output and a heat gauge closes round it | High, drawn in on the hull |
| **Weapons** | 4 | A fan along every mount's bearing: red when ready with a charge running out along it, amber when degraded, grey when offline. Contacts on the ring | Three-quarter |
| **Damage** | 5 | Hit hull blocks glowing by how badly, failed systems crossed and ringed, breaches. The hull goes grey so the damage stands out | Three-quarter, drawn in |
| **Atmosphere** | 6 | Every sealed room filled to its pressure: teal when breathable, amber when thin, red when venting or vacuum. Up to eight rooms carry their kPa, and a label that would overlap another is left off. Air streams out of every breach | High |
| **Sensors** | 7 | A near-plan view, bow up: range bands, bearing ticks, a sweep, and every contact on the ring with its bearing | About 70° down, still, settling bow-up |
| **Defense** | 8 | Her hull defenses ([`hull-defense.md`](hull-defense.md)): the polarized plating as a lattice over each side, the emitters and their reach, every breach field holding a hole, the cloaking devices, and the stealth field's signature ring on the projector floor. While she hides, the hologram itself is veiled | Three-quarter, turning |

The left and right arrow keys step through the tabs.

### Defense

- **The plating.** Each of the six sections (FWD, AFT, PORT, STBD, DORSAL, VENTRAL) is a woven lattice of light
  hugging its side of the hull, as bright as it is charged, with its charge written on it. It sweeps while the emitters
  spread over it, beats amber while a hit holds its restoring, and breaks up red when it has nothing left. A section
  switched off is not drawn.
- **The emitters.** A core with turning rings and a heat gauge, a ring as wide as it reaches and a pulse running out
  to it while she is polarized; red and crossed while tripped, grey when offline.
- **The breach fields.** A glowing box over every hole a field holds, as bright as the field is whole; it flickers
  amber when unstable, and a downed field is a red outline with its countdown ("BACK IN 9S").
- **The cloaking devices.** Violet cores (green under camouflage) whose halo opens while the field works.
- **The signature ring**, on the projector's floor: an arc closing round her for the concealment the field buys, an
  outer ring for the engines' load against the devices' rating (half way round, at the white tick, is the rating:
  past it the field strains), stability in lit segments, and ripples washing across the floor while the field engages
  or drops. Its label reads mode, concealment and stability.
- **The veil.** While the stealth field hides her, the hologram is veiled on every tab, faintly on the others and in
  full here: under the **cloak** her plates fade to a glass ghost of rims and panel lines, under **camouflage** they
  take the field's green in slow shifting bands. A ripple runs along her while the field engages or drops, and an
  unstable field tears rows of the image. Clicking a chip opens its mode, and clicking
the chip of the mode already open goes back to the Overview.

Every mark is drawn in the hologram's own depth. Where the hull is in front of a mark — a reactor
deep in her engineering section, the far side of the shield bubble, the part of the sensor ring
behind her — the mark glows dimmed through the plate; where nothing is in front of it, it is drawn in
full. The fainter a mode draws the hull, the less it hides.

## Alerts on the hull

A label in the margin names each alert, and a line runs from it to the place on the hologram it is
about. Each mode pins its own:

- the Overview pins breaches, scrams, faces down or critically low, damaged, offline or unpowered
  systems and rooms open to space;
- Shields pins every face that is down, low or lowered;
- Power pins every scrammed core, every running core at 65% heat or more, and every system short of
  power;
- Defense pins a depleted or failing section of plating, a tripped or offline emitter, a breach field down or
  unstable, and an unstable stealth field; the Overview pins the depleted sections, the downed fields and a stealth
  field about to break;
- and so on for the other modes.

Alerts of one kind close together share a label with a count ("7 hull breaches"). The Overview
pins at most five labels and every other mode at most six, the worst first.

Whatever gets worse between one update from the server and the next lights up where it happened:

- a shockwave where a breach opened, a mount was destroyed or a core scrammed;
- a flash across the shield face that just took a hit;
- a flash across the side of the hull whose plating was emptied or drained by a hit, a shockwave where a breach
  field was shot down, where an emitter tripped, and at the cloaking devices when the stealth field broke.

The display compares the two server updates to find these. It never flashes on a guess.

## The chips and the card

Each chip is one system in one figure:

- **Shields:** mean charge;
- **Power:** load served;
- **Weapons:** mounts ready, out of the total;
- **Hull:** systems nominal; red with a count when blocks were destroyed outright and not yet rebuilt;
- **Air:** breathable rooms, out of the total;
- **Sensors:** contacts drawn; red when the sensor arrays are down, whatever the plot shows;
- **Defense:** CLOAK or CAMO and its phase while the stealth field works (the gauge is its concealment); otherwise
  the weakest polarized section's charge, or OFF; the line under it counts emitters online and breach fields up.

**The Defense card** lists the plating section by section, the stealth field (its phase and progress, concealment,
engine load, stability, the devices and their rating, WEAPONS LOCKED, the last fault), then the emitters, worst first,
the breach fields and the power they draw. Its bars are compact so all three fit.

Each chip also has a ring gauge and one line saying what matters most. A system the server has
not described shows a dash, never a healthy figure. The card lists the current mode's own details.

**The Overview card** lists the priority alerts: the worst marks on the hull, then hull destroyed, a
short power supply and unpowered systems. It never says "All systems nominal" while the ship's
condition is not nominal. When nothing on the hull explains the condition, it names the condition and
the alerts behind it ([ADR-0068](decisions/0068-one-ship-condition-and-honest-damage-control.md)).

**The Shields card** always has a row for all six faces. On a short card the plan shrinks first, then
the rows go compact. The plan's inner rings are the dorsal (outer) and ventral (inner) faces, labelled
`D`/`V` with their charge. A raised face at 0% reads "DOWN" and one with no emitters says so.

The header's "Ship condition" is the one every console shows, derived once on the server.

Hover over a mark on the hologram to name it:

- a component's type, health, condition and power share;
- a room's volume, pressure and oxygen;
- a breach;
- a hit block's remaining integrity;
- a core's mode, output and heat;
- a contact's bearing.

## Controls

- **Drag** on the hologram to turn it and tip it. It starts turning by itself again four seconds
  later (the Sensors plan settles bow-up instead).
- **Scroll** on it to zoom. The view is a slight perspective: zooming narrows the lens rather than
  moving into her, so the bow never balloons. Drawn near enough, her edges and panel lines sharpen
  in.
- **I** opens the **interior cutaway**: everything above one of her decks is taken away, so its floor,
  its rooms and their walls are in view from above, and the plate the cut passes through is drawn as
  a pale section. It opens on her widest deck. **]** or **Page Up** moves it a deck up, **[** or
  **Page Down** a deck down, and **I** closes it. The footer names the deck ("Deck 12 of 28"),
  counting the floors the display found from the top — which is not necessarily the ship's own deck
  plan. Rooms, power runs and bearings above the cut are not drawn, so in the Atmosphere mode it shows
  one deck's rooms at a time; every system, hit and breach is still marked, dimmed where plate hides
  it. The cutaway and its deck are kept until the game closes, as the mode is.
- **1–8**, **←/→**, a tab or a chip change mode. The mode you leave it in is kept until the game
  closes.
- **9** or **V**, or the **Viewer** tab after the eight, opens the main viewer's controls
  ([ADR-0078](decisions/0078-one-click-external-views-and-lock-on-overlay-v2.md) D8): the same keys as
  a viewscreen console, which choose what every screen aboard shows. On that page **1–6** choose the hull
  views, **C** chase, **T** track, **+/−** zoom and **R** reset; **←/→** or **9** go back to the modes.

Reduced motion stops the automatic turn, every pulse and every transition: a mode or a shield's
charge changes at once, and the Sensors plan is put bow-up. The hologram's scanlines hold still, its
scan band is gone and it does not shimmer. A change still lights up where it happened, fading
without growing. Reduced flashing holds flashing marks steady, and the hologram's shimmer with them.
In the Defense mode reduced motion stills the plating's sweep, the reach pulses, the ripples and the veil;
reduced flashing holds the depleted and unstable flickers steady and takes the veil's tearing out.
The eight system modes issue no commands: changing a system is the other consoles' job (polarization and the
stealth field are the Defense console's). The Captain's own controls are beside them: the Viewer page, whose keys are
the main viewer's station commands, the Crew page (**0**), the warp panel (**W**), the drones' emergency recall
(**DRONES**) and the AUTHORIZE chip for involuntary transport.

The words along the bottom of the hologram — the hull's status note, the cutaway's deck and the
controls hint — each have a row of their own unless two fit side by side; the hint is left out
before anything overlaps, and while alerts are pinned.

## Which way round

The hologram is the ship, not her mirror image. Seen from astern, a console on her −X side is on the
right, as it is when you stand aboard facing forward.

Port is on her left and starboard on her right, as everywhere aboard: ship-local +X is port and
−X starboard, the right-handed reading of a bow at +Z ([ADR-0062](decisions/0062-ship-handedness-port-is-plus-x.md)),
so the display, the Tactical console, the Helm keys and every scenario line name the same side.

## The second layout

H changes the console to its second layout and back, and the game remembers the choice until it
closes. Start the client with `-Dvoidcraft.captain.layout=holo` to open it first. It is the same
display with the same tabs, keys, camera and data, drawn in the look of the holographic consoles
([`holographic-consoles.md`](holographic-consoles.md)), with these differences
([ADR-0208](decisions/0208-captains-second-console-on-the-light-table.md)):

- your ship stands solid on a light table, and rises out of it block by block when you sit down;
- the table's light turns to the alert's colour while the ship's condition is WARNING or worse;
- the Overview lists every station with the one line that matters most about it;
- the Sensors page names each sensor fitted, what it finds and why one is not working. A ship whose
  arrays are all destroyed, dark or unpowered reads Blind, never "0 contacts". An array whose health
  reads exactly its least working health is "at health limit": the display cannot tell it from one
  just under, so it is never counted as seeing, and a ship with nothing better reads "No array sure to
  work" with a dash on the Sensors chip;
- on a very large hull the feed lists only part of her components. Counts taken from that list say
  so ("Listed engines 4/4 ok", "listed arms", "Seeing · 2/3 listed"), and no weapon listed reads
  "arms unlisted", not unarmed;
- the foot of the screen holds keys: Q and E for the page before and after, O for the Overview, I for
  the cutaway, ] and [ for a deck up and down, F for the ship alone, and H for the first layout. A
  key that can do nothing now is dark.

The thermal and radiation lines show on Overview and Atmosphere. A warning shows on every page.

## When it says nothing

- *Awaiting the ship's systems feed* — the server has not sent your seat a projection yet. It
  normally arrives within half a second of sitting down. If it never does, the likely causes are:
  - your seat's role does not hold the `COMMAND` domain on this server's permission table;
  - your client and the server are different builds.
- *Scanning hull…* — the hologram's skin is still being read and built (the million-block Cosco
  takes a second or two; a small hull a frame or two). Every overlay is drawn meanwhile. Reopening
  the console on the same ship shows her at once: the last ship's hologram is kept.
- *Hull drawn at N-block detail* — the hull's quads and edges were more than the display's GPU budget
  (1,500,000), so it is drawn from coarser cells. Every system is still marked where it is. The Cosco
  is drawn at one block a cell; only a pathological hull, such as a checkerboard, is coarsened.
- *Hull too large to draw* — the ship's extent is larger than the display reads (1,024 blocks on a
  side, or 134 million cells: 600 × 320 × 640 fits). Every overlay the projection describes is still
  drawn. The power runs and the mounts' bearing fans are not, because they come from the hull's
  blocks.
- *Not aboard a ship* — the console could not find the ship you are standing on.

## What reaches the client, and how often

Only a seat whose role holds `COMMAND` receives the `voidcraft:ship_systems` channel, and only for
its own ship.

- **When:** it is considered at most every 10 ticks, sent only when something the display can show
  has changed, and cleared the moment you stand up.
- **What:** it carries nothing about any other ship. The contacts come from the Science report every
  seat already gets.
- **Size:** the widest projection is 7,958 bytes against an 8 KiB budget, 513 of them the hull's defenses
  at their caps (ADR-0158). The Endeavour's is about 3 KiB, and a settled ship sends nothing.

| List | Ceiling |
|---|---|
| components | 192 (systems first, then conduits) |
| component types | 32 |
| reactors | 8 |
| compartments | 32 (largest first) |
| breach cells | 64 |
| hit hull blocks | 96 (the most damaged) |
| hull field emitters | 12 |
| cloaking devices | 6 |
| breach fields | 12 (standing fields first) |

Anything past a ceiling is counted, and the card shows it as "+N more".

What the client adds is bounded too ([ADR-0084](decisions/0084-msd-hologram-on-the-gpu.md)):

- the hull is read from the blocks the client already holds, a 16-cube section at a time, at most
  262,144 cells and 0.75 ms a frame (1.5 ms while nothing is shown yet); a section with no block in
  it is skipped whole; she is read again every two seconds;
- it is kept in a paletted store — the Cosco's 21.7 million cells in 1.4 MB — frozen once read;
- only the parts of the mesh a changed section touches are rebuilt: the hull is meshed in regions
  of 64 cells a side on two background threads, never on the render thread, and a read that finds
  nothing changed rebuilds nothing;
- the render thread hands the GPU at most 4 MB and about a millisecond of finished vertices a frame;
  after that the hull is drawn from its vertex buffers with one matrix, and turning, tipping and
  zooming it costs nothing more;
- the mesh is at most 1,500,000 quads and edge segments (120 MB of vertices); the Cosco is 296,631
  quads and 424,277 edges, 58 MB;
- the power walk records at most 4,096 links, runs on a background thread when the hull or the
  projection changes, and names nothing dark when it stopped at that cap or the hull held more power
  blocks than it kept;
- a frame places its marks from a fixed pool of projected points and allocates none for them;
- at most 48 change flashes are live at once.

## Seeing it for yourself

```
/voidcraftdev scenario fleet 3
```

Board the Endeavour through her starboard airlock, climb to the bridge and right-click the Captain's
console at the back of it. With `-Dvoidcraft.devCommands=true` and permission level 4 you can then
change her state and watch the display follow:

```
/voidcraftdev shield hit here <x> <y> <z> 4000        # a world point on one side; repeat until the face collapses
/voidcraftdev damage inject here <x> <y> <z> 6000     # needs actor:1 authorised for her in voidcraft/damage-claims.txt
/voidcraftdev inspect component here voidcraft:power/generator
/voidcraftdev reactor scram here <component id>
```

On Windows, [`verification/captain-holo`](../verification/captain-holo/README.md) works either layout
through every page, hurt and whole, blind, and at several window sizes and GUI scales.

`verification/systems-display/capture.sh` does all of this from a real development client under Xvfb.
It visits every mode, draws the hologram in near and opens the cutaway, and records the result. Its
README says what the frames show and what they do not prove.

To see the Cosco's hologram, build her with `/voidcraftdev scenario sandbox ship cosco`, go up to her
main bridge on deck 1 ([`uss-cosco.md`](uss-cosco.md)) and right-click the Captain's console behind
Helm and Tactical on the centreline.
