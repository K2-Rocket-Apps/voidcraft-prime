# The warp drive

Issue #43; the decisions are [ADR-0171](decisions/0171-warp-drive-state-machine-transit-and-hazards.md). Routes come
from the Helm's star map ([`navigation.md`](navigation.md), ADR-0169): a route whose leg crosses between two systems
says `warp=REQUIRED`, and the warp drive flies that leg.

## Which ships have it

Warp coils are blocks (`voidcraft:warp_coil_light`, `voidcraft:warp_coil`, `voidcraft:warp_coil_capital`) fed from
the ship's power network. The Endeavours (all three), the Bastion and the Strake are built with them; the Tempest, the
Cosco and the Halcyon are not. Any hull with coils on a powered network can warp.

| Class | Charge | Sustain | Speed |
|---|---|---|---|
| light | 50 W a coil | 12 W | 0.7x |
| standard | 100 W | 25 W | 1.0x |
| capital | 400 W | 100 W | 1.4x |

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
5. **Transit.** The tunnel is on every window and the viewscreen; the HUD strip and the warp panel show the lane, the
   run and the ETA. Weapons, flight, tractors and transporters are off while in warp.
6. **Arrival.** A jump to a planet drops out just inside its approach, ahead of it on its orbit (it moves faster
   than she can hold station, so it comes to her). When her route goes on into its orbit (a surface site or an orbit
   was picked), the
   orbit entry is asked for at once from the seated Helm pilot; otherwise press GO THERE · ENTER ORBIT on the star map
   or type `/helm orbit enter` within about ten minutes. A warp to another star drops out short of it (120 km by
   default). With anyone aboard she drops out at
   rest, so her crew stay on her deck; an empty hull coasts down the lane at 120 m/s (40 m/s after an emergency
   drop-out). The coils cool down before the next warp.

Every order is a key on the **warp panel** (WARP on the Helm's NAV page, WARP on Engineering, W on the Captain's
console) or `/warp <order>` typed at that console. Each refusal says what is wrong and how to fix it; the panel lists
every check.

**ABORT** drops her out where she is. **RESUME** carries on down the same lane from there; **RETURN** goes back.
She also drops out on her own if her coils overheat, lose power for 3 s, are destroyed, or the reactor stops.

## Who goes with her

Everyone and everything saved inside her bubble as each move is made goes with her (at most 32 players and 64
entities), placed back where they stood on her deck. **Stepping out of the bubble in transit** (walking off the hull, a teleport, a
portal) leaves you in deep space at the point on the lane where she was, with a message, an alert and a marker on the
map. A player who disconnects in transit is put aboard on rejoining; one who dies respawns at their own spawn.

## Hazards

Each lane can hold hazards (`data/voidcraft/warp/hazards.json`; an operator's `<world>/voidcraft/warp-hazards.json`
replaces or removes them by id): **turbulence** (a coil heat spike, the tunnel shudders), **drag** (the rest of the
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
`-Dvoidcraft.warp.tunnel=off`. Developer commands are in [`dev-commands.md`](dev-commands.md) ("Warp").

## Checking it live

- `python3 verification/issue-43-warp/live/warp_live.py [hull]`: a dedicated server warps the hull Sol to Alpha
  Centauri and checks every step from the server's own log.
- `python3 verification/issue-43-warp/live/warp_crash.py [hull] [spinup corridor-intent corridor arrival]`: kills the
  server with SIGKILL at each journalled stage of a warp and checks, on the next boot, that the drive recovered by
  observation, settled with its journal clear, and kept every component. The two "journalled but not made" stages use
  `-Dvoidcraft.warp.faultPause=corridor|arrival` (developer commands only), which holds that move once its journal
  entry is on disk: a move is otherwise made, and an arrival settled, within the tick it is acknowledged.
- `verification/warp-visuals/capture.sh` (Xvfb, one real client; `WARP_VISUALS_UI=1` gives every order through the
  panels): stills and film of the bridge, the tunnel, the drop-out, the departure seen from outside, the panels and the
  star map. Run nothing else under Gradle meanwhile.
