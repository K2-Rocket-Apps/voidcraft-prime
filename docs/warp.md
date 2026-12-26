# The warp drive

Issue #43; the decisions are [ADR-0171](decisions/0171-warp-drive-state-machine-transit-and-hazards.md). Routes come
from the Helm's star map ([`navigation.md`](navigation.md), ADR-0169): a route whose leg crosses between two systems
says `warp=REQUIRED`, and the warp drive flies that leg.

## Which ships have it

Warp coils are blocks (`voidcraft:warp_coil_light`, `voidcraft:warp_coil`, `voidcraft:warp_coil_capital`,
`voidcraft:warp_coil_supercapital`, `voidcraft:warp_coil_strategic`) fed from the ship's power network. All five
Endeavours, the Strake, the Horizon, the Bastion, the Thessaly, the Concordance and the Aeternum are built with them;
the Tempest, the Cosco and the Halcyon are not. Any hull with coils on a powered network can warp.

| Class | Charge | Sustain | Speed |
|---|---|---|---|
| light | 50 W a coil | 12 W | 0.7x |
| standard | 100 W | 25 W | 1.0x |
| capital | 400 W | 100 W | 1.4x |
| supercapital | 1,600 W | 400 W | 1.7x |
| strategic | 6,400 W | 1,600 W | 2.0x |

The field she needs is (6 s + 3 s a light-year) at her coils' rated watts, scaled by her mass. Transit takes
`seconds_per_light_year` (30 by default) a light-year over the coils' speed.

## Going to warp

1. **Route.** At the Helm, NAV page, STAR MAP: choose a destination, a planet of her own system (Earth to Mars) or
   another star, and confirm a route (or press GO THERE, which confirms the fastest route and arms the drive). A
   planet more than 50 km beyond its approach is an in-system jump (`system warp`); one nearer is flown. Look at a star or planet in the sky and press **Sight** (Right Shift by default)
   to sight it: the star map opens on it.
2. **ARM** (the Helm). The drive checks her systems and starts charging the field from her coils. The coils glow up as
   it fills.
3. **CONFIRM** (Engineering, or the Captain). The Helm confirms only when nobody is at Engineering or the Captain's
   console.
4. **ENGAGE** (the Helm), once the field is full and she is slow enough (40 m/s), in open space, out of a gravity
   well and not cloaked (a cloaked ship cannot go to warp, and a ship in warp cannot raise her cloak). A 3 s spin-up, then the bubble forms and she is in subspace.
   An orbit entry still on its way to the planet ends when she engages. Once the crossing itself has begun, ENGAGE is
   refused until she is over the planet.
5. **Transit.** The bore, the barrel of glass blocks her drive has built round her, is behind every clear window and on
   the viewscreen, and its light is in her rooms; the HUD strip and the warp panel show the lane, the
   run and the ETA. Weapons, flight, tractors and transporters are off while in warp.
6. **Arrival.** A jump to a planet drops out on its predicted track ahead of it (it moves faster than she can hold
   station, so it comes to her): at the chart's arrival distance, or, for a body with a surface world, at least 20 s of
   its travel beyond the corners of its capture line (about 347 km at Earth, 189 km at Mars, 36 km at Luna;
   [ADR-0181](decisions/0181-physical-planetary-approach.md) D6). Where that is, is worked out for the tick she gets
   there, and those outside see her door open at that very place (`WarpLanePoints`; the server logs it as
   `WARP-OPENING`, and her coming out as `WARP-ARRIVE`). At such a body (Earth, Luna, Mars) the orbit entry is
   asked for at once from the seated Helm pilot, whether the planet itself, its orbit or a site there was picked
   ([ADR-0170 A7](decisions/0170-production-planet-handoff.md)), and the Helm's INTERCEPT autopilot then flies her onto
   the body's track until its capture line reaches her; from its orbit, hold Down to land. With nobody at the Helm, or
   after `/helm orbit cancel`, press GO THERE · ENTER ORBIT on the star map or type `/helm orbit enter` soon: the body
   is coming towards her, and once it has passed her she cannot catch it. A warp to another star drops out short
   of it (120 km by
   default). With anyone aboard she drops out at
   rest, so her crew stay on her deck; an empty hull coasts down the lane at 120 m/s (40 m/s after an emergency
   drop-out). The coils cool down before the next warp.

Every order is a key on the **warp panel** (WARP on the Helm's NAV page, WARP on Engineering, W on the Captain's
console) or `/warp <order>` typed at that console. Each refusal says what is wrong and how to fix it; the panel lists
every check.

**ABORT** drops her out where she is. **RESUME** carries on down the same lane from there; **RETURN** goes back.
She also drops out on her own if her coils overheat, lose power for 3 s, are destroyed, or the reactor stops.

## Emergency warp

When she has to leave *now* (under fire, on fire, Engineering gone) the Captain can authorise an **EMERGENCY WARP**
([ADR-0171 Amendment 5](decisions/0171-warp-drive-state-machine-transit-and-hazards.md)). It is the same warp, the
same lifecycle and the same corridor; it only stops waiting for procedure.

1. Confirm a route on the star map as for any warp. Nothing picks a destination for you.
2. On the **Captain's warp panel** (W), hold **EMERGENCY WARP** for two seconds; letting go sooner cancels it.
   `/warp emergency` at the Captain's console does the same. On a ship with nobody in the Captain's chair (a single
   seat, a short-handed bridge) the **Helm** may authorise it from its own warp panel. Engineering never can: its
   sign-off is what is being overridden. A warp already arming or charging is switched where it stands and keeps
   its field.
3. The field charges on the coils that still work. The Helm (or the Captain) **ENGAGEs** once it is full; no
   confirmation is needed. She is as exposed as ever while it charges and through the 3 s spin-up, and anything
   that leaves her unable to go in the spin-up (the reactor scrammed, the last coil lost) vents the field there.

The crew hear it: **WARNING: EMERGENCY WARP AUTHORIZED**, **ENGINEERING CONFIRMATION OVERRIDDEN**, **EMERGENCY WARP
FIELD CHARGING**, **ENGAGING EMERGENCY WARP**, and if it fails **EMERGENCY WARP FAILED** (or **— INSUFFICIENT
POWER**). The panel shows whether it is authorised, how many coils work, what it overrides (or would), and the one
physical limit that still stops her. The bore burns red, with chipped light and cracked, crooked blocks. The authorisation lasts for that one attempt:
an arrival, a drop-out or an abort ends it.

| Overridden for an emergency warp | Never overridden |
|---|---|
| Engineering's confirmation | a ship that is destroyed |
| critical condition (and shields down, hull breaches) | no working warp coil, or coils past their heat limit |
| a mission kill | a reactor producing nothing, or too little power to charge |
| damaged coils (only the working ones are used) | navigation lost, no confirmed route, destination unavailable |
| reactor overheating and failed cooling (warnings) | a gravity well, too fast, outside open space, the bubble full |
| the cooldown's threshold (not the coils' heat limit) | tractor beams, transports, a cloak, server and game-mode rules |

Nothing is random: a field starved of power says **INSUFFICIENT POWER** and waits; a drop-out has the same causes as
any warp's. Lumen can explain why a normal warp is unavailable and whether an emergency warp is possible, and will
give the order (`warp_emergency`) through the same seat and permissions as a player.

## Who goes with her

Everyone and everything saved inside her bubble as each move is made goes with her (at most 32 players and 64
entities), placed back where they stood on her deck. **Stepping out of the bubble in transit** (walking off the hull, a teleport, a
portal) leaves you in deep space at the point on the lane where she was, with a message, an alert and a marker on the
map. A player who disconnects in transit is put aboard on rejoining; one who dies respawns at their own spawn.

Her bubble is her hull's block extent with four blocks round it and eight above. That is also who is told anything about
the warp: the strip, the spin-up, the bore, its sounds and the chat lines are for whoever is in the bubble, and they
end the moment you leave it (in transit, two seconds after you step out, which is the time you have to step back).
**Step off while she charges or spins up** and you see her go from outside like anyone else. Hovering beside her within
four blocks is still aboard: she takes you with her.

If you sit in another ship's seat, you are aboard that ship: a shuttle parked on her deck is not taken, nor is its
pilot. If you sit in a boat or on a horse, you are stood up as she goes, and both of you go with her. If she is deleted
on her way, the bore ends and everyone she held is left in deep space on her lane.

## Hull visibility on arrival

When Valkyrien Skies publishes a jump greater than 2,000 metres, the client takes the destination pose in both its
ship tick and its render frame. This keeps the hull beside the passengers when the ship crosses space in one move.
A newly tracked ship still streams its shipyard chunks and compiles its meshes. Compare the server's block census to
the observer's block and mesh counts when investigating a missing hull. The
[two-client regression](../verification/issue-791-warp-hull/README.md) gives the reproduction and commands.

## What it looks like

Charging builds the bore round her, block by block, with the light in its grooves climbing as the field fills. Three
beats lock it, the light goes out of the walls and the room, and it fires. In transit the walls pass slowly and thin
bars of light pass fast; the colours follow how far along the lane she is, so a long warp changes slowly. She leaves
through the square of light at the far end. It is fixed to the ship, so it can be watched from a glass canopy, on a
viewscreen, from outside on her hull or in third person. Its light brightens the walls it reaches, in their own
colours, and lies evenly on the crew. When it ends, the view and the shake go back with it, before it is gone.
The jump turns the ship on to her lane, and her crew with her: whatever you faced aboard you still face.

The accessibility settings (the Voidcraft menu, or `config/voidcraft-accessibility.json`) each change it: **reduced
motion** has no rush, stretch, roll, shake or view kick; **reduced flash** has no flash, and the picture comes up slowly after the hush;
**colour-safe** is blue and yellow. Fast graphics draws a cheaper version, and so does every viewscreen. With an Iris
shader pack a version made of quads is drawn: the same blocks, edges and light, without the ore, the cracks and the
loose blocks. In both, the rooms take a little of its colour all over, and not more at the windows.

A viewport panel (the window most hulls have) is an opaque block: the light comes in at it, but the bore is not seen
through it. After a login in the middle of a warp, or a change from Fast graphics, the light at the windows takes up
to about three seconds to be worked out and then comes on over half a second. See ADR-0171 Amendment 8.

## What it looks like from outside

Anyone in the same dimension within 16 km who is not aboard her sees it too. As her field fills, a cage of dark glass
blocks comes together round her; it fits her, whether she is a runabout or the Cosco. At ENGAGE a square of light opens
ahead of her, the cage draws in, goes dark for a moment, and she is fired through the square as a bar of light. Two
square fronts go out from where she was, and her blocks fly off and cool. An arrival is told three seconds ahead: the
square opens where she will come out, the shot comes through it, and she is there. The shot lights up the hulls near it,
going and coming. An emergency is red, and its blocks are crooked. Come near halfway, or step off her, and you see it
from where it has got to. A shot within a few hundred metres shakes the view a little.

Everyone within those 16 km is told where she charges, whatever their sensors hold: a warp cannot be prepared in secret
except under a cloak or camouflage. A player's own log says what was seen and not where; `-Dvoidcraft.bridgeDiagnostics=true`
adds the place. A crew member who dies on her deck is not shown the cage they lie inside, only the shot, once she has
gone from under them.

If the warp is aborted, or she is deleted, the blocks fade. A cloaked or camouflaged ship is never shown, and one that
hides while her cage stands takes it with her. The accessibility settings change it as they change the inside: **reduced
motion** fades her into the light with no shot, no fronts and no shake; **reduced flash** has no flash; **colour-safe**
is blue and yellow. Fast graphics and viewscreens draw fewer blocks. With an Iris shader pack it is made of plain
coloured faces: the same blocks and the same motion, without the bright edges and with less glow.

A ship can only go to warp in space, and only people in space are told of it: from a planet's surface nothing of a warp
is seen or heard, whatever hangs in its sky.

Valkyrien Skies sends a ship to a client only within `shipLoadDistance` (128 m unless the operator raises it), so from
farther off the cage and the shot are seen but her hull is not. See ADR-0171 Amendment 9.

## Hazards

Each lane can hold hazards (`data/voidcraft/warp/hazards.json`; an operator's `<world>/voidcraft/warp-hazards.json`
replaces or removes them by id): **turbulence** (a coil heat spike, a wave runs down the bore), **drag** (the rest of the
transit takes longer), **interdiction** (a forced drop-out) and **disclosure** (the lane's hidden features appear on
her charts). A transit meets at most 8, at points fixed by the transit, and each once.

## Operators

`config/voidcraft-warp.properties`:

| Key | Default | Range |
|---|---|---|
| `enabled` | true | |
| `seconds_per_light_year` | 30 | 1 to 600 |
| `arrival_standoff_metres` | 120,000 | 20,000 to 1,000,000 |
| `arrival_speed` | 120 | 0 to 400 m/s |

`-Dvoidcraft.warp=off` turns the drive off. State is saved in `<world>/voidcraft/warp/warp.dat`; a file the server
cannot read is set aside and warp is held off for that run. Client switches: `-Dvoidcraft.warp.visuals=off`,
`-Dvoidcraft.warp.tunnel=off` (the bore, its light in her rooms, the shake and the view kick; the strip and the sounds
stay) and `-Dvoidcraft.warp.sky=plain` (the shader-pack version, without a pack). Developer commands are in [`dev-commands.md`](dev-commands.md) ("Warp").

## Checking it live

- `python3 verification/warp-crew/leave.py <name>`: a dedicated server and two real clients under Xvfb. One player
  stays aboard; the other steps off and on while she charges, off in the spin-up, and, after entering the second warp
  in a boat, off in transit. In a third warp she is deleted in transit. It checks what each client was told and what it
  was drawing (ADR-0171 Amendment 7).
- `verification/warp-crew/capture.sh`: one real client, who must still be aboard after an arrival and an emergency
  drop-out (Amendment 3).
- `python3 verification/issue-43-warp/live/warp_live.py [hull]`: a dedicated server warps the hull Sol to Alpha
  Centauri and checks every step from the server's own log.
- `python3 verification/issue-43-warp/live/warp_crash.py [hull] [spinup corridor-intent corridor arrival]`: kills the
  server with SIGKILL at each journalled stage of a warp and checks, on the next boot, that the drive recovered by
  observation, settled with its journal clear, and kept every component. The two "journalled but not made" stages use
  `-Dvoidcraft.warp.faultPause=corridor|arrival` (developer commands only), which holds that move once its journal
  entry is on disk: a move is otherwise made, and an arrival settled, within the tick it is acknowledged.
- `verification/warp-visuals/capture.sh` (Xvfb, one real client): exact moments of every stage from a cockpit, a side
  window, a bridge and its viewscreen and from outside on her hull, in every setting (`WARP_VISUALS_POSES` picks some);
  then one real warp out and home, filmed (`WARP_VISUALS_LIVE=0` leaves it out; `WARP_VISUALS_UI=1` gives every order
  through the panels). See [`verification/warp-visuals/README.md`](../verification/warp-visuals/README.md). Run nothing
  else under Gradle meanwhile.
- `python3 verification/warp-visuals/outside.py <name>` (Xvfb, a dedicated server and one real client): warps seen from
  outside, at several distances, of a small ship and a large one, two at once, over a planet, from inside the cage and
  joined halfway. The same Gradle rule.
- `python3 verification/warp-visuals/ground.py <name>` (Xvfb, one real client in its own world of hills): the warp beside
  [distant terrain](distant-terrain.md), which is only drawn over a planet's surface in a player's own world. A ship
  among the hills is refused ARM, is taken to space, and warps away and home; the player steps off while she charges and
  must see and hear nothing of the inside after it. The same Gradle rule.
