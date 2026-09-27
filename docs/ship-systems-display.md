# The whole-ship systems display (the Captain's console)

Right-click a Captain's console aboard your ship. The console opens the **Master Systems Display**:
a turning 3D schematic of your own hull in the middle, and panels down both sides. Everything it
shows is what the server holds for your ship at that moment. [ADR-0061](decisions/0061-whole-ship-systems-display-and-the-captains-feed.md)
records the decision, the disclosure rule and the budgets.

## What you are looking at

The schematic is your ship's own blocks, drawn as translucent glass, with every system block glowing
in its system's colour. Over it, six layers, each of which can be switched off with the buttons along
the bottom:

| Layer | What it draws | Where it comes from |
|---|---|---|
| **Hull** | The ship's blocks, depth-sorted. A block shot away is gone. | The blocks your client already holds for the ship (rebuilt every two seconds) |
| **Shields** | The bubble as a wireframe, each face lit in your field colour as brightly as it is charged, shimmering. A collapsed face flickers red; a lowered one is faint grey. | The shield bank's six faces and the colour Tactical set |
| **Systems** | A diamond at every installed component, in its system's colour: steady when nominal, blinking dim when starved of power, pulsing amber when degraded, grey when offline, flashing red with a cross when destroyed. A running reactor glows as brightly as its output. Healthy conduits are not marked; a hurt one is. | The component registry and the committed power allocation |
| **Air** | Every sealed compartment as a box, filled to its pressure like a gauge: calm teal when breathable, pulsing amber when thin or short of oxygen, flashing red when open to space. Breach cells are red crosses with an expanding ring. | The compartment topology and the gas simulation |
| **Damage** | Every hull block that has been hit and still stands, orange when scratched, red as it nears failing. | The damage state's per-block integrity |
| **Contacts** | A sensor ring around the ship with a turning sweep; each contact is an arc across its bearing sector at its range band, in the Science plot's colours. | Your seat's own Science report, turned into the ship's frame |

Hover over a mark to name it: a component's type, health, condition and power share; a room's
volume, pressure and oxygen; a breach; a hit block's remaining integrity; a contact's bearing.

The panels:

- **Left — Shields** (in the field colour, one bar per face), **Power** (output against capacity,
  load served against demand, storage, isolated nodes), **Reactors** (mode, output and heat).
- **Right — Weapons** (how many are ready, the worst three listed), **Hull & systems** (hit blocks,
  systems nominal, degraded, unfed, offline and destroyed), **Atmosphere** (breathable rooms,
  breaches, the three lowest-pressure rooms), **Contacts** (how many are on the plot).

The title row names the ship's condition in the alert colours the rest of the bridge uses.

## Controls

- **Drag** on the schematic to turn it and tip it; it starts turning by itself again after four
  seconds.
- **Scroll** on it to zoom.
- **Click** a layer button to hide or show that layer. The choice lasts until the game closes.

The display issues no commands. Changing anything is the other consoles' job.

## When it says nothing

- *Awaiting the ship's systems feed* — the server has not sent your seat a projection yet. It
  arrives within half a second of sitting down; if it never does, your seat's role does not hold the
  `COMMAND` domain on this server's permission table.
- *Hull not in view* — the client has not loaded the ship's blocks, or the ship's extent is larger
  than the display scans (262,144 cells).
- *Not aboard a ship* — the console could not find the ship you are standing on.

## What reaches the client, and how often

Only a seat whose role holds `COMMAND` receives the `voidcraft:ship_systems` channel, and only for
its own ship. It is considered at most every 10 ticks, sent only when something the display can show
has changed, and cleared the moment you stand up. It carries no other ship's anything; the contacts
come from the Science report every seat already gets. The widest projection is 7,442 bytes against
an 8 KiB budget; the Endeavour's is about 3 KiB, and a settled ship sends nothing.

| List | Ceiling |
|---|---|
| components | 192 (systems first, then conduits) |
| component types | 32 |
| reactors | 8 |
| compartments | 32 (largest first) |
| breach cells | 64 |
| hit hull blocks | 96 (the most damaged) |

Anything past a ceiling is counted, and the panels show it as "+N more".

## Seeing it for yourself

```
/voidcraftdev scenario fleet 3
```

Board the Endeavour through her port airlock, climb to the bridge and right-click the Captain's
console at the back of it. With `-Dvoidcraft.devCommands=true` and permission level 4 you can then
change her state and watch the display follow:

```
/voidcraftdev shield hit here <x> <y> <z> 4000        # a world point on her port side; repeat until the face collapses
/voidcraftdev damage inject here <x> <y> <z> 6000     # needs actor:1 authorised for her in voidcraft/damage-claims.txt
/voidcraftdev inspect component here voidcraft:power/generator
/voidcraftdev reactor scram here <component id>
```

`verification/systems-display/capture.sh` does all of this from a real development client under Xvfb
and records the result; its README says what the frames show and what they do not prove.
