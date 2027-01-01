# The warp drive

Issue #43; the decisions are [ADR-0171](decisions/0171-warp-drive-state-machine-transit-and-hazards.md). Routes come
from the Helm's star map ([`navigation.md`](navigation.md), ADR-0169): a route whose leg crosses between two systems
says `warp=REQUIRED`, and the warp drive flies that leg.

## Which ships have it

Warp coils are blocks (`voidcraft:warp_coil_light`, `voidcraft:warp_coil`, `voidcraft:warp_coil_capital`,
`voidcraft:warp_coil_supercapital`, `voidcraft:warp_coil_strategic`) fed from the ship's power network. The five
Endeavours, the five Resolutions, the Strake, Horizon, Bastion, Thessaly, Concordance and Aeternum carry coils.
The Tempest, the Cosco and the Halcyon do not. Any hull with coils on a powered network can warp.

| Class | Charge | Sustain | Top factor | Speed at the top |
|---|---|---|---|---|
| light | 50 W a coil | 12 W | 3 | 0.7x |
| standard | 100 W | 25 W | 5 | 1.0x |
| capital | 400 W | 100 W | 7 | 1.4x |
| supercapital | 1,600 W | 400 W | 8 | 1.7x |
| strategic | 6,400 W | 1,600 W | 9 | 2.0x |

A ship's top is that of her **lowest** working coil class. The field she needs is (6 s + 3 s a light-year) at her
coils' rated watts, scaled by her mass and by her drive's charge time below. Transit takes `seconds_per_light_year`
(30 by default) a light-year over her speed.

### Warp factors

The crew set a factor from 1 to 9 (`/warp factor <n>` at the Helm, Engineering or the Captain's console, the warp
panel's factor keys, or Lumen's `warp_order`). Speeds are 0.3, 0.5, 0.7, 0.85, 1.0, 1.2, 1.4, 1.7 and 2.0 times a
standard coil's. A factor above her top is refused (`FACTOR_TOO_HIGH`); one she has not set is her top. A slower factor
costs less to hold: sustain scales with the square of its speed over her top's. Set in transit, it rescales the rest of
the trip. Engineering may not set it.

### Three drives

| | Warp | Transwarp | Riptide |
|---|---|---|---|
| Needs | coils | coils and a working Transwarp core | coils and a working Riptide core |
| Charge | in half the time | in twice the time, at half the heat a tick | in the same time |
| Transit | x1 | x1 up to 3 ly of lane, x1.5 over 3 ly, x2 over 10 ly | x1 |
| Holding the bubble | x1 | x1 | x1.5 |

The cores (`voidcraft:transwarp_core` and `voidcraft:riptide_core`, five classes each) draw 60 W (light to capital),
240 W (supercapital) or 600 W (strategic), only while their drive's warp is being prepared or flown, and hold that
drive to their own class's top factor too. A core works while it is whole and undamaged. Every Endeavour and Resolution
carries both, in her coils' class. Without its core a drive cannot be chosen (`NO_DRIVE_CORE`); a core lost while she
prepares stands the drive down, and one lost in transit drops her out ("the drive core was lost"). The drive is chosen
before ARM: from ARM to READY a choice is refused as busy, and in warp as too late. An emergency warp goes by the chosen
drive if its core works, else by Warp. The cores light up with their drive: dormant, selected, charging, engaged, and
damaged when hit.

## Going to warp

1. **Route.** At the Helm, NAV page, STAR MAP: choose a destination, a planet of her own system (Earth to Mars) or
   another star, and confirm a route (or press GO THERE, which confirms the fastest route and arms the drive). A
   planet more than 50 km beyond its approach is an in-system jump (`system warp`); one nearer is flown. Look at a star or planet in the sky and press **Sight** (Right Shift by default)
   to sight it: the star map opens on it.
2. **ARM** (the Helm). The drive checks her systems and starts charging the field from her coils. The coils glow up as
   it fills. While it fills, the warp field **turns her onto her lane**, leaning into the turn, whether or not her
   thrusters could: a half turn takes about 15 s, a smaller one less, and a short charge turns her faster. The Helm
   cannot steer while the field holds her heading; aborting stops the turn and gives her back. The field is not READY
   until she points down her lane and is still. When another ship stands inside the circle her hull would sweep (a
   capital hull among her escorts), she is not turned there at all: the crew are told, and she is turned onto her lane
   as she goes into the corridor (ADR-0171 Amendment 15).
3. **CONFIRM** (Engineering, or the Captain). The Helm confirms only when nobody is at Engineering or the Captain's
   console.
4. **ENGAGE** (the Helm), once the field is full and she is slow enough (40 m/s), in open space, out of a gravity
   well and not cloaked (a cloaked ship cannot go to warp, and a ship in warp cannot raise her cloak). A 3 s spin-up, then the bubble
   closes and she is in subspace. A spin-up can still be called off: the strings slacken and her bubble opens.
5. **Transit.** The tunnel is on every window and the viewscreen; the HUD strip and the warp panel show the lane, the
   run and the ETA. Weapons, flight, tractors and transporters are off while in warp.
6. **Arrival.** A jump to a planet drops out on its predicted track ahead of it (it moves faster than she can hold
   station, so it comes to her): at the chart's arrival distance, or, for a body with a surface world, at least its
   capture line plus 20 s of its travel (Earth 180 km, Mars 117 km, Luna about 35 km;
   [ADR-0181](decisions/0181-physical-planetary-approach.md) D6). At such a body (Earth, Luna, Mars) the orbit entry is
   asked for at once from the seated Helm pilot, whether the planet itself, its orbit or a site there was picked
   ([ADR-0170 A7](decisions/0170-production-planet-handoff.md)), and the Helm's INTERCEPT autopilot then flies her onto
   the body's track until its capture line reaches her; from its orbit, hold Down to land. With nobody at the Helm, or
   after `/helm orbit cancel`, press GO THERE · ENTER ORBIT on the star map or type `/helm orbit enter` soon: the body
   is coming towards her, and once it has passed her she cannot catch it. A warp to another star drops out short
   of it (120 km by
   default). With anyone aboard she drops out at
   rest, so her crew stay on her deck; an empty hull coasts down the lane at 120 m/s (40 m/s after an emergency
   drop-out). The coils cool down before the next warp.

**Watching her go.** Anyone aboard can press **=** (Controls, Voidcraft, *Warp camera*) from the start of the charge to
the end of the trip to see their own ship from outside: **0** and **-** change the angle (*Warp camera: the angle
before* and *the next angle* in Controls; they were the arrow keys, which are the Helm flight view's and the seated
pilot's yaw keys), = comes back. A hit, leaving the ship or the end of the trip brings the view back by itself.
From the view the player only watches, for Warp, Transwarp and Riptide alike: nothing pressed or moved reaches them,
their seat, a fighter or the ship (walking, looking, the hotbar, the seat's and the Helm's keys, the throttle, a
phaser), and keys held as it opens are let go as a screen lets them go. The view's own three keys, Escape, chat and
commands, F1, F2, F3, F5, F11, the player list, the combat HUD and plot page keys and the Bug Recorder still work. To
do anything aboard, abort included, come back with = first (`WarpViewInput`, `WarpInputGate`).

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
physical limit that still stops her. The tunnel burns amber and red. The authorisation lasts for that one attempt:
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
map. **Stepping off during the spin-up** leaves you where you are: within a quarter of a second she is a ship you
see from outside, for the rest of her spin-up and as she goes. She goes from where you last saw her: one who steps
off late is shown her going from a moment that is always at least 1.2 s before her snap (3.0 s for a transwarp, which
glides forward through her whole spin-up), so the picture can run up to that much behind the spin-up's sound. Her hull
stays loaded for those who watched her go for 5 s after her going is announced (`VsDepartureWatch`).

A player who disconnects in transit returns to the ship in her current dimension. The last accepted position of
their feet on deck, or their seat, decides where they stand. A new planet placement, a later teleport or death
cancels an older return. Someone who dies respawns at their own spawn.

## Hull visibility on arrival

When Valkyrien Skies publishes a jump greater than 2,000 metres, the client takes the destination pose in both its
ship tick and its render frame. This keeps the hull beside the passengers when the ship crosses space in one move.
A newly tracked ship still streams its shipyard chunks and compiles its meshes. Compare the server's block census to
the observer's block and mesh counts when investigating a missing hull. The
[two-client regression](../verification/issue-791-warp-hull/README.md) gives the reproduction and commands.

## Hazards

Each lane can hold hazards (`data/voidcraft/warp/hazards.json`; an operator's `<world>/voidcraft/warp-hazards.json`
replaces or removes them by id): **turbulence** (a coil heat spike, the tunnel shudders), **drag** (the rest of the
transit takes longer), **interdiction** (a forced drop-out) and **disclosure** (the lane's hidden features appear on
her charts). A transit meets at most 8, at points fixed by the transit, and each once.

**Turbulence is seen coming** (the owner's order, 2026-12-29; `WarpTurbulence`, `WarpStorms`). Her crew are warned
2.4 s (48 ticks) before it strikes: the `TURBULENCE` event, now carrying the turbulence's seed (event wire version 3),
the alarm once, and "[WARP] Turbulence ahead. Brace." It strikes three times, at 0, 1.75 and 3.9 s, and its heat is
split over the three blows (a third each, the last taking the remainder, so the sum is the hazard's); "Turbulence in the
lane. The coils took a heat spike of N%." comes with the first blow, and "[WARP] We are through it." 7.9 s after it.
It is placed where the lane plan puts it when that fits, and moved when it does not: its warning never within 3 s of
the snap into the lane, and nothing of it within 2 s of the drop-out. A trip too short for that (under 306 ticks of
transit) has none. The client draws it with `TurbulenceMotion` (`WarpVisuals.turbulence(now, calm)`, `blow(i, now)`,
`turbulenceSeed()`; `shudder()` is the frame's strain and flash). It is met once: a turbulence whose warning was on
or before the tick a save was loaded at is not met again after a restart, so its blows that landed before the save
are in her saved heat and the rest do not land.

## Warp scanners, wakes and INTERCEPT

A warp scanner ([ADR-0186](decisions/0186-warp-scanners-wakes-and-intercept.md)) reads other ships' forming warp
fields: charging, ready or spinning up. Every Endeavour carries one on her nose and every Resolution one on her bow,
in her sensors' class.

| Class | Reads to | Draw | What it reads of a field |
|---|---|---|---|
| Light | 5 km | 120 W | that a field is forming, and its bearing and range |
| Standard | 10 km | 120 W | and its band (charging, ready or spinning up) and how full it is |
| Capital | 15 km | 120 W | and her coils, her lane, the system it ends in, her drive, and the factor she has set and her top factor |
| Supercapital | 30 km | 480 W | and the wakes ships leave (15 minutes) |
| Strategic | 60 km | 1,200 W | and her exact time to arrival; wakes for 30 minutes |

A Riptide field is read from half as far, and its wake lasts a quarter as long. A scanner reads nothing when it is
destroyed, below half its health, unpowered, or drowned by her own coils running hot; the crew are told which. A ship
whose stealth hides her from a crew is not read by them, nor is her wake; one who cloaks after she began to spin up is
shown to them as a warp called off. A forming field is also louder to every other sensor, the fuller it is.

A wake is left where a ship goes to warp and where she comes out. A supercapital scanner names the system at its other
end. Wakes are kept in the server's memory only and are gone after a restart.

INTERCEPT, from the Helm (or the Captain), takes a field the scanner reads by its handle, and, when her class reads that
field's lane, plans and confirms the fastest route the ship has charted to the end of that lane, then arms the drive as
ARM does: every core, factor, power and group rule still applies. The answer gives when each ship would arrive and the
margin between them; hers is the earliest she could make unless the scanner is strategic. It is refused, in words, when
the field is no longer read, its lane is not read, it ends where she already is, or no charted route reaches it. Give
it with `/warp intercept <handle>` or through Lumen. The picture reaches the client (`WarpScanView`); no console draws it
yet. Since a capital scanner reads a field's factors, the chase page shows SLIPSTREAM's sum for a field before she
goes.

The star map's warp layer is what the ship's own scanner reads, put on the lanes: each forming field and each wake's
departure or arrival end, with how old it is and the class of scanner that read it (at most 32, and none older than 30
minutes). It carries nothing the scanner picture does not: no ship's name, no route, no order. The map's client holds
it (`NavWarpLayer`); no screen draws it yet.

## Surveying the destination in warp

A ship in transit whose planet, far planet or solar system scanner reads (powered, whole) learns from the charts what
is at the end of her lane before she is there ([ADR-0193](decisions/0193-surveying-the-destination-during-warp.md)).
Each instrument reads what it would read from where she will come out, by its class (the table in
[`navigation.md`](navigation.md)): bodies in range, the whole system, the stars at the ends of its lanes, systems a lane
or two out. Charts only: never a ship, a station's state, a space object or a coordinate, and never a `hidden` feature.
The corridor stays blind to everything else.

It takes a share of the trip set by the class: LIGHT 90%, STANDARD 75%, CAPITAL 60%, SUPERCAPITAL 45%, STRATEGIC 30%,
so a longer trip takes longer. The clock is the lane: only what she travels while an instrument works counts, and a
restart or a slow pass loses nothing. A RESUME down the same lane goes on from where it was; a RETURN or another warp
starts a new survey. A ship that drops out or aborts keeps what she read. Every find is saved in her survey log
(`space-survey.dat`) with the instrument and class that found it and the server tick, and logged on `voidcraft/survey`
as `WARP-SURVEY found ...`. `sensors.survey_from_afar=false` or scanning in space off turns it off.

`/voidcraftdev inspect survey <ship>` and Lumen's `survey_log` show it ("survey ahead in warp: toward ... by ...",
then the finds, newest first). Her crew's client is sent it on `voidcraft:warp_survey` when it changes
(`WarpSurveyView`); no screen draws it yet.

## The slipstream chase

A faster ship can follow another into warp, catch her in the corridor and break into her bubble
([ADR-0187](decisions/0187-slipstream-chase.md)). The Helm (or the Captain) orders SLIPSTREAM with a handle her warp
scanner shows and a side: `/warp slipstream <handle> [behind|above|below]` (behind if none), `/warp slipstream
cancel`, or Lumen's `warp_order`.

- **What can be chased.** A forming field whose lane her scanner reads, which takes a capital scanner or better, or a
  departed wake, which takes a supercapital scanner. A drive at rest is armed for that lane first, as INTERCEPT arms
  it. One already charging or in warp pursues as she is.
- **The catch.** Once both ships are in her lane the server reckons the catch every second from where each really is.
  A Warp drive chases one factor above the one it flies (never past 9), Transwarp and Riptide at their own. She must
  be slower ("her warp is as high as yours"), you must be behind her, she must not be faster on this lane (a Transwarp
  ship on a long lane can outrun a higher Warp factor), and you must reach her before she reaches the end of her lane.
  Each refusal says what would change it. Under SLIPSTREAM you fly to her, not to the far end: once level with her you
  hold station beside her, at her pace, until the tear, so you never pass her or come out before her while the chase
  lives (ADR-0187 D20).
- **The break-in.** Chasers that would catch her within 10 s of one another go together, on the latest of their ticks.
  One already on her way after her but not yet reckoned is waited for, up to 10 s past the first catch, so chasers
  that left a moment apart still break in as one. A chase is the warp it was ordered for: when that warp is over, it is.
  The chase is told from 17 s out, as in the Movie, when her lane has the time: the approach is 340 ticks or what is
  left before she arrives, never under 6 s, and when even that and the 10 s inside do not fit, her arrival waits for
  them (about 18 s at most). Every crew of the chase is told each chaser closing, with the seconds to her own tear, from then on (her own crew
  on the first second their own warp scanner reads). The chasers of one tear come in one after another, each on her own
  beat (0, 0.45, 0.8, 1.2 and 1.55 s; 0.8 times that by Transwarp, 1.2 times by Riptide). Both crews are told 5 s
  ahead, the strain builds, and both ships go to red alert. The wall tears on the tick, with one hard knock. Every
  other ship already in her bubble feels it too, at 40% of the shake. A chaser told closing who is outrun for 5 s
  (she is faster, or the catch would come too late) is told that she got away. A chase that ends before its move is made
  (cancelled, failed, replaced by another order, or the chaser's warp over) is told as failed to everyone it was told
  to, and a warning that she was closing is called off, so nobody is left waiting for a ship that is not coming. Her
  move may come a few seconds after the tick it was told for when the chunks of her place are slow; the film holds at
  the wall until it does. Once her move into a bubble is journalled she cannot order another chase.
- **Seeing her coming.** From the moment the tear is locked her crew are sent the far hull of the host and his mates,
  and their crews hers, until 10 s after the tear, so the picture has them to draw while the ships' chunks come in. A
  crew told she is closing is sent hers from then. Nothing else of the corridor is sent, and no place is. A ship whose
  camouflage hides her is not sent, and a camouflaged chaser's break-in is not told to those she is hidden from, as
  her other warp events are not; nobody can cloak in warp. See [`far-hulls.md`](far-hulls.md).
- **Inside.** The chaser comes out at her berth beside the host, as in the Movie (behind, above, below, then behind
  again), moved out only until her hull stands 8 m clear of every hull already in the bubble, and is held still while
  the break-in film leads her in (8 s). Then her Helm and thrusters are hers again: she flies inside the bubble,
  relative to the host, who stays its middle and flies the lane. The host and ships that went to warp together stay
  held. Every ship with another in her bubble may fire, both ways, and sensors work between them; a ship alone in
  warp may not fire. A tractor beam or a transporter never reaches across the field: the press is refused and her crew
  is told so. Within 4 m of another hull in the bubble and closing, she is pushed back out once (the engine's own
  collisions also stay on). She may go up to 1,500 m from the host's middle; past that she drops out of warp alone,
  at her own point of the lane, and the others ride on. When the host arrives they all come out at his lane's end, each
  where she is relative to him. When he drops out, aborts, loses his coils or core (a guest's fire can shoot them out),
  or is lost, every ship that broke in drops out where he got to. One that aborts drops out alone. Cancel the chase
  before the break-in. Once in, leave by aborting the warp or by flying out past the edge. To fly, close the warp
  view: while it is open it takes the keys.
- **The chased crew is warned.** A chased ship whose own warp scanner reads the chaser is shown `VESSEL CLOSING IN
  SLIPSTREAM - CONTACT 14 S` (the seconds left; how many vessels when more than one). A ship without a scanner that
  reads gets no warning. At the tear the alert is `WARP BUBBLE BREACHED - VESSEL IN SLIPSTREAM`.
- **A formation leader who chases.** The leader of ships that went to warp together may order SLIPSTREAM. When she
  breaks into another bubble she leaves her formation as a leader who drops out does: the others keep their places and
  their own warp and come out on their own end tick, and the first of them in formation order leads the rest, so a
  chaser of one of them breaks into that ship's bubble. A guest of hers rides on with the new leader. Several of one
  formation may break into one bubble, each on her own beat and at a place of her own. A chaser never goes to warp
  in any formation, neither the one of the ship she chases nor one with another chaser, however near she engages,
  by a resume or after a restart: she flies a warp of her own. A leader who orders SLIPSTREAM leaves her formation at
  the order.
- **How many.** One bubble holds `chase_max_ships` ships (default 6), the ships she left with counted. Their players,
  other riders and blocks are summed against 32, 64 and 24,576, so the capital hulls do not share a bubble. A hull's
  blocks are counted once each warp, so one built on between warps is counted again.
- **The Helm chase page.** Each crew is sent the ships in warp their scanner reads, with the server's reckoning for the
  one they chase, on `voidcraft:warp_chase` (`WarpChaseView` on the client; Lumen's `ship_system_status chase`). The
  warp panel opens it as the chase page (`WarpChaseScreen`), which sends SLIPSTREAM and its side. A forming field's own warp factor is not read, so only the one chased and a wake show one.
- **Coming back.** One who logs back in to the corridor after their ship was lost while they were away is brought out
  onto her lane from anywhere in the corridor, even from a bubble her host still flies.

The scenarios `/voidcraftdev scenario chase [1-5]`, `transwarp-chase` and `riptide-chase` run the Movie's chase by
themselves: the Kestrel is in warp 8 s before the chasers go after her at a higher factor, and 45 s after the last is
in she drops out with all of them beside her, and the scenario is over. All of it is set up before the player is
brought aboard (he is told "Setting up: ..." meanwhile): he comes aboard when she is in warp and every chaser waits
only to be sent, and goes 5 s later (ADR-0187 D11, as amended on 2026-12-30). One chaser by default; the Kestrel is a
Resolution. Each line he is told is also a caption on his client (`voidcraft:scenario_caption`). A chase in which
nobody breaks in says why for each chaser and ends FAILED; one whose server's `seconds_per_light_year` leaves the Kestrel
too short a warp to be broken into (under 2.9 for Warp and Riptide, 4.3 for Transwarp) is refused at once and says so
(ADR-0187 D11, as amended again). Their `-quarry` forms put the player aboard the
ship being chased, and `chase-fly` (`transwarp-chase-fly`, `riptide-chase-fly`) gives the player the chaser's Helm to
catch, or lose, a Kestrel already in warp, who goes one factor faster once he is half way, while he can still catch
her. Its screen shows the one next step, and his crew takes the chase when he gives no order in 15 s (ADR-0187 D20).
The number after a fly version's name is the pace its two ships fly at, seconds a light-year: with none 16 by
Transwarp, 7 by Riptide (their drives charge longer) and 5 by Warp, whatever the server's `seconds_per_light_year`; one too fast is refused with the
least that fits.
Each is in the cast picker.
`scenario warp [1-7]` is the group warp, and says so (see [`dev-commands.md`](dev-commands.md), "Warp").

## PURSUE and ENGAGE ALL through warp

A ship under PURSUE or ENGAGE ALL whose target goes to warp follows her with no new key
([ADR-0187 D18](decisions/0187-slipstream-chase.md)). The automation's own Helm seat presses the keys a crew's Helm
has, so every lease, consent and refusal above still decides:

- It follows by her own warp scanner only: the target's forming field by its handle, or her departed wake. It knows
  nothing of where the target is going and says nothing of it.
- SLIPSTREAM when she can be caught (her chase factor, her own factor raised to her top first, beats the target's);
  else INTERCEPT to the end of the target's lane. A scanner that reads the field but not its lane waits for the wake.
  It engages only once the target has gone. Out of warp, or once in the target's bubble, the pursuit goes on.
- CONFIRM is pressed from the Helm, which the drive takes only with nobody at Engineering or in the Captain's chair;
  otherwise it waits for their sign-off.
- ENGAGE ALL follows only the target it was fighting; when she cannot be followed it takes the next.
- Every step and every reason it does not follow (switched off, Fleet Battle, no scanner or a scanner that reads
  nothing, lane not read, no charge, not faster, the drive's own refusal) is told to her crew once, logged as
  `WARP-FOLLOW ship=...`, shown on `inspect combat`'s `warp follow:` line, on her Tactical consoles' status words
  (`WarpFollowWords`) and on the Automation Console.
- Two Automation Console switches decide it: following a pursuit is on by default, following ENGAGE ALL off
  ([`automation-console.md`](automation-console.md)). A ship of a Fleet Battle never follows.
- Whoever holds the Helm's lease decides: a crew member taking the Helm stands the automation down and the follow
  with it. Across the warp's fenced moves the automation sits down again at the same consoles, or stands down if a
  crew member took one meanwhile.

## The second galaxy

One lane leaves the Milky Way: `voidcraft:lane/vael-ilith`, 40 ly from Vael to Ilith in Andromeda
([ADR-0194](decisions/0194-the-second-galaxy.md)). Only Transwarp flies it:

- The planner leaves it out of every route of a ship without a working Transwarp core, both ways, and says why: "no
  route: the way there is a Transwarp lane, and she has no working Transwarp core" (`NEEDS_TRANSWARP`). A ship that
  carries a working core is planned the lane whatever drive she is set to; her drive is what refuses (next line).
- The drive refuses ARM, RESUME, RETURN and an emergency warp on it unless she is set to Transwarp with a working
  Transwarp core (`NEEDS_TRANSWARP`, not overridable); her checklist shows "Transwarp for this lane".
- A core that dies on the lane drops her out where she is (`DRIVE_CORE_LOST`), as on any lane. Repair it, and RESUME
  or RETURN take her on or home. A ship whose core dies at Ilith is repaired there and flies home the same way.
- Transit: 600 s at a standard drive, 429 s capital, 353 s supercapital, 300 s strategic, 857 s light. Charge: 252 s
  at the Endeavour's mass, 126 s for the lightest hull and 630 s for the heaviest.
- Scanners read a field on this lane as on any. INTERCEPT plans through the ship's own planner, so a ship that cannot
  fly the lane is refused it. A SLIPSTREAM guest rides her host's field and needs no Transwarp core of her own.
- Andromeda's systems are uncharted until a ship surveys Vael (which charts the lane and Ilith) and then Ilith.

`/voidcraftdev scenario galaxy-crossing` puts the player aboard an Endeavour off Vael, her route to Ilith set and her
Transwarp field charging, with her charge and transit shortened to a tenth for looking only
(`/voidcraftdev warp <ship> trip 10`, not saved). `galaxy-crossing-full` is the real length.

Run live on 2026-12-31 on a windowless dedicated server (no client, idle priority; harness
`snapshots/chase/smoke-galaxy-crossing.py`, outside the repository), 38 of 40 checks passed:

- **The crossing at the real length.** An Endeavour (LIGHT Transwarp core) built 40 km off Vael, the lane and Ilith
  charted for her: charged in 261 s, `WARP-DEPART`, two `WARP-MOVE` lines (into the corridor, then out on the lane
  at (-120000, 128.5, -5000000)), out of warp after 866 s in transit, 120,000 m from Ilith's root, 377 components
  before and after, no `WARP-LOST` or `WARP-RETIRED`.
- **The way home.** Her Transwarp core broken at Ilith (`setblock ... air`): home to Vael `refused: NEEDS_TRANSWARP`.
  The core put back, `trip 10`: charged in 30 s, 98 s in transit, out 120,000 m from Vael's root.
- **A kill mid-lane.** A fresh world, `trip 10`, the server's whole process tree killed at 293 permille of the lane and
  booted again: `WARP-RECOVER ship=ship#1 not loaded; ticketed 9 chunks for her hull saved at ...`, settled IDLE with
  `journal: NONE`, back where she was saved off Vael, 377 components, no `WARP-LOST`. No ship was lost or doubled.
- The two failed checks were the harness's: it expected the planner to refuse a ship set to Warp or Riptide that carries
  a working Transwarp core, which it rightly plans. The harness now asks her drive to ARM instead (expecting
  `NEEDS_TRANSWARP`); that corrected check has not been run live. The machine's refusal is `WarpMachineGalaxyLaneTest`.

## Operators

`config/voidcraft-warp.properties`:

| Key | Default | Range |
|---|---|---|
| `enabled` | true | |
| `seconds_per_light_year` | 30 | 1 to 600 |
| `arrival_standoff_metres` | 120,000 | 20,000 to 1,000,000 |
| `arrival_speed` | 120 | 0 to 400 m/s |
| `chase` | true | ADR-0187's slipstream chase; `-Dvoidcraft.warp.chase=off` too |
| `chase_max_ships` | 6 | 2 to 6, the ships one shared bubble holds |

`-Dvoidcraft.warp=off` turns the drive off. State is saved in `<world>/voidcraft/warp/warp.dat`; a file the server
cannot read is set aside and warp is held off for that run. Client switches: `-Dvoidcraft.warp.visuals=off`,
`-Dvoidcraft.warp.tunnel=off`. Developer commands are in [`dev-commands.md`](dev-commands.md) ("Warp").

## The Movie's look (warp proof of concept)

The warp is drawn as the normal warp of the Voidcraft bridge demo's Movie, every moment timed from the server's records.
It has its own per-pixel shaders, written only for the warp and ported from the Movie's GLSL. They live in
`assets/voidcraft/shaders/core/warp_*`. `warp_wall` is the bubble wall, `warp_sky` is warp space, `warp_net` draws the
strings, `warp_line` and `warp_dot` draw the trails and lights, and `warp_post` is the glow pass. `WarpShaders` loads
them and `WarpGpu` draws with them. Everything is added as light, blended `ONE, ONE_MINUS_SRC_COLOR` as the Movie blends
it. The warp's light is drawn into a layer of its own, depth-tested against the world. The glow pass blooms that layer
alone, at a quarter and a sixteenth of the screen's size, and adds it to the picture; the world is never bloomed. A
shader that fails to compile, or fails when drawn, is dropped until the next resource reload, and the earlier CPU look
(`MovieWarp`) draws its part instead. `-Dvoidcraft.warp.shaders=off` and `-Dvoidcraft.warp.bloom=off` turn the shaders or
the glow off. `-Dvoidcraft.warp.look=classic` brings back the corridor tunnel.

The clocks are the Movie's. The snap is the end of the 3 s spin-up (`k = 0`). The drop-out is `q = 0`. One of her
lengths, `La`, is her biggest measure: her length, 1.3 times her breadth, or 1.7 times her height. Her bubble's radii
are half her size on each axis plus a fifth of her length (`WarpMotion`). The ship's model `+z` is her bow.

Two passes work on the finished picture instead of adding light (`WarpLight`): `warp_hull` lights a warping hull, or the
room about her crew, from the picture and its depth, and `warp_lens` pulls the picture toward the jump. Space draws a
block with no lamp near it at about half its own colour, so `warp_hull` takes that back out first. Her lamp blocks are
looked up and drawn as flat bright panes (`WarpWindows`). Under a shader pack neither pass runs, and Fast graphics
leaves out the lens.

### Her crew, on the bridge, elsewhere aboard, or on the hull

Her turn onto the lane is real, so her crew see the sky go round. The jump itself is in the sky, in the shake, and in
the light in the room.

- **Warp space** fills the whole sky, drawn by the sky pass in her travel frame. Every window shows it, and so does the
  bridge's forward viewscreen, because its nested pass draws the same sky. The sky cuts to it 50 ms after the snap,
  inside the flash, and cuts back at the drop-out, as in the Movie.
- **The bow.** Through the spin-up, strings gather round her own hull, scaled to her, and are pulled tight forward like a
  drawn bow. At the snap they whip, and a pulse runs off ahead.
- **The net.** As she drops out, a net spread ahead of her bow catches her, bulges, springs back and settles.
- **Her bubble from inside**, an amber wall that sweeps on from the bow to the stern through the spin-up.
- **The room.** The light of the windows falls on the room, with a flash at the snap and at the drop-out. The room
  rolls slowly about her bow and drifts a little as she sways (`WarpMotion.deck`), and kicks at the snap and the catch
  (`WarpClient.applyShake`).
- **The jump moves her crew and her on one server tick, but the two reach the client some frames apart.** `WarpHold`
  keeps the view in her room until they agree again, and keeps a viewscreen that had its picture from blinking to "no
  power" while her power is solved afresh.

### Anyone outside her, from any side, near or up to 16 km off

These players are not aboard. They see her from the server's events alone (`WarpSightings`). Her hull itself moves, as
a render-only offset of her Valkyrien Skies render transform (`VsWarpRenderMotion`, the API's own
`ClientShip.setTransformProvider`). Her physics, collision and tick transform are never touched. The offset is applied
along her own axes, so it reads the same from every side.

Valkyrien Skies sends a hull only to players within its own ship load distance (128 m by default). Farther off, a
watcher sees the strings, the bubble, the trail and the flash, but not her blocks.

- **Spin-up** (ENGAGE, 3 s before the snap). Her amber bubble sweeps on over her from the bow to the stern. The strings
  gather round her bow and tighten. Her engines brighten. For the last 1.3 s she crouches back, shaking.
- **Called off** (CANCEL). The strings slacken and the bubble opens again, twice as fast as they came.
- **Snap.** She stretches along her bow, shoots off and is gone in 0.3 s. The motion keeps drawing her where she was
  until then, although the server has moved her. The strings whip and are flung off ahead, a trail runs down her lane,
  and a flash bursts far off where she went. A DEPART with no spin-up seen (a watcher who came into range late) plays
  from the snap.
- **Arrival** (ARRIVE, or DROP_OUT in red), sent as the server moves her. It waits up to 1.5 s for her hull to stream
  in, then plays from when she is seen: she comes in down her lane, and the net catches her and throws her on and back.
- Reduced motion: she never shakes, sways, stretches or bounces, and the picture is not pulled. Reduced flash dims the
  flashes.

A ship that is itself in warp sees nothing of anyone else's warp. Every ship in transit is in a corridor slot of her
own, far from everyone, and events go only to players within 16 km.

An event says where she is, how large she is and which way she faces, and a watcher's client draws her bubble and her
lit hull there. So a ship whose stealth field hides her from a player (ADR-0148 D5) sends that player none of them: no
spin-up, departure or arrival (`WarpRuntime.tellsOfEvent`, `WarpEventAudienceTest`; the server log's `WARP-EVENT` line
counts them as `withheld`). A player who was told of her spin-up is still told how it ended, a departure or a call-off,
even if she has cloaked since, so the picture already begun is closed.

Ships beyond the engine's load distance are drawn by the far-hull pass instead ([`far-hulls.md`](far-hulls.md)). It
stops drawing her the moment her drive snaps (TRANSIT) and draws her again at her arrival place once she leaves
ARRIVING. While a warp render motion runs on her, it never takes her over. In the corridor's sector it draws nothing.

### Transwarp

A ship whose drive is set to transwarp (the warp panel, or `/warp transwarp`) goes through a hole in space instead of a
bubble. `TranswarpMotion` holds its clocks and `TranswarpOutside` and `TranswarpSky` draw it.

- **Going** (3.4 s of spin-up). Seams of light crack a square lattice ahead of her, blocks of space break out of it and
  the hole opens. She is drawn in and thinned toward its middle, cut off at its plane (`warp_cut`), and is through at
  the snap. The hole shuts behind her and its blocks fly back into place.
- **Aboard.** The sky is the inside of a tunnel (`warp_tunnel`) with the far end's light ahead, on the windows and on
  the forward viewscreen. The far end grows until she is thrown out of it.
- **Coming.** The server sends `OPENING` 2.4 s ahead to those near where she will come out, so they see space crack
  before she bursts through (`WarpSightings`).
- `warp_hole` and `warp_blocks` are solid: they hide what is behind them, so they are drawn on the picture itself and
  not in the layer of light. Fast graphics draws half the blocks. If a shader is missing, the normal warp is drawn.

### Riptide

`/warp riptide` sets it. Space is water. `RiptideMotion` holds its clocks and `RiptideOutside` and `RiptideSky` draw it.

- **Going** (3.1 s of spin-up). Strands of light wrap round her own outline (`ShipOutline`, sixteen slices of her blocks)
  and stream off astern (`warp_skin`). Space ahead lies like still water (`warp_water`); she dives through it, is cut off
  at it, and it throws up a crown and droplets (`warp_splash`). A ring of ripples runs out over the picture
  (`warp_lens`).
- **Under way.** Her light runs back past the windows. On a trip of 20 s or more it grows into a trail and then a stream
  that closes round her (`warp_stream`), and lets her go before the end. A shorter trip has none.
- **Coming.** The water behind her place rises, she comes up out of it, and the neck of water she draws pinches off.
- If a shader is missing, the ordinary warp is drawn.

### Settings

| File | Key | Default | What it does |
|---|---|---|---|
| `config/voidcraft-warp-look.properties` (each player's own) | `sway` | 1 | how much she drifts and rolls under warp, and her deck under her crew (1 is 1.4 times the Movie's) |
| | `shake` | 1 | how hard the view shakes at the jump and the drop-out |
| | `pull` | 1 | how hard the picture is drawn in at the jump |
| `config/voidcraft-warp.properties` (the server's) | `half_turn_seconds` | 15 | how long a half turn onto her lane takes, 4 to 60 |
| | `turn_bank_degrees` | 10 | the most she leans into it, 0 to 25 |

The first three are shares of their normal strength: 0 is none, 3 the most. They are read when the game starts.

### Seeing it

- `/voidcraftdev scenario warp` builds the Endeavour in space, puts you on her bridge and charges her. When she is
  ready she goes by herself, once: stay aboard, or fly out and watch. `/voidcraftdev scenario warp watch` puts you
  outside her to begin with, and takes you to where she arrives. One start is one jump: when she has arrived, or the
  warp is called off, or her drive has refused one of its orders ten times, she is yours, and chat says so and how to go again
  (plan a route on the Helm's NAV page and arm her at Engineering, or start the scenario again).
  `/voidcraftdev scenario stop` puts you back.
- `/voidcraftdev scenario transwarp`, and `transwarp watch`, do the same by transwarp; `scenario riptide`, and
  `riptide watch`, by Riptide.
- A number from 1 to 7 after any of them (`scenario warp 5`, `warp watch 5`, `warp 5 watch`) sends that many
  Endeavours together, the player's own at the back of an arrowhead. They engage on the same tick and go as one
  group (below). Each chosen arrival place is held until the ship stands in it, so that ships dropping out on the same
  tick are never given one place (`WarpArrivals`). See [`quick-combat-scenarios.md`](quick-combat-scenarios.md).

### Several ships go as one (2026-12-29)

Ships that engage together form one group (`WarpGroups`): the same scenario order, or players' ships on the same
lane in the same kind of warp engaged within 3 s of the group's first and within 600 m of one of its ships. The first
to engage leads (place 0: the player's own ship in the scenario, which engages first); at most 7. The group shares
the leader's corridor slot, each ship in the Movie's place to the leader's right, up and back, in lengths of the
group's longest ship: `{0,0,0}, {1.25,.16,.5}, {-1.25,-.12,.6}, {.66,.86,1.35}, {-.66,-.82,1.45}, {1.9,-.5,2.1},
{-1.9,.55,2.2}`, widened all together so that no two hulls come nearer than their half diagonals and 12 m. Each
ship tickets her own place in it; a chunk two ships stand in is ticketed once. Ship n snaps into the lane n x 0.34 s
(7 ticks) after the leader, n x 0.2 s (4 ticks) by Riptide, and is timed to drop out n x 0.6 s (12 ticks) after the
leader, n x 0.14 s (3 ticks) by transwarp and n x 0.42 s (8 ticks) by Riptide (`WarpMachine.retime`, which keeps
her progress continuous). They come out in the same shape, 1.7 times wider across and up (the back distances scale
by 0.6 + 0.4 x 1.7, as the Movie's `slot(n, k)`). The group meets the hazards planned for the leader's warp, each
ship as her own run crosses them, and its turbulence together, on one tick with one seed. One that drops out early,
fails, or is called off leaves the group, and the others keep their places and their timing; a ship whose leader has
not gone 5 s after her own spin-up goes without her, still in her place. Each grouped ship's crew are told her group
every half second on `voidcraft:warp_group` (the ship aboard, then each ship's engine id, place and leave beat;
`WarpVisuals.group()`, empty when alone). Groups are held in memory: after a restart in transit each ship finishes
her warp on her own timing and comes out at her own lane point. Valkyrien Skies sends a client only the ships within
its `shipLoadDistance` (128 m by default): the group spans up to about 2.5 lengths back and 1.9 across, so its far
places are not drawn from the leader's bridge unless that is raised (Voidcraft does not reach into the engine for it).
- `python scripts/warp-poc.py` boots a local server and a client and does the same. `--film DIR` films a jump from the
  bridge, the hull, four sides of her leaving, her turn and her arrival, with ffmpeg; the frames come from the game
  itself (`WarpFilm`), so nothing else on the screen is in them.

### When a warp ends, however it ends (2026-12-28)

The server keeps, for each ship, who it has told of her warp and under which engine id (`WarpAudience`). Whoever it
stops telling is told so: a **release** record (`voidcraft:warp_state`, its `released` flag), after which their client
ends the picture, the strip and the warp sounds for that ship (`WARP-CLIENT released from ship ...` in the client log).
A client that hears nothing of the busy ship it follows for 8 of the server's seconds (its time-of-day packets, so a
stalled or paused server ends nothing) lets go by itself (`WARP-CLIENT lease ran out`).
A client follows one ship at a time: a record from another ship never takes over from a busy one unless the player is
aboard her, so two ships near each other do not mix their strips or sounds, and the first record of a ship just boarded
sounds only a drive armed that moment.

- **She is deleted** in any state (a scenario stopped, an operator's `/vs delete`, mid-move, mid-settle, in recovery):
  Voidcraft's ship registry publishes her retirement, and her warp is ended at once (`WARP-LOST ship=... deleted in
  <state>`). Anyone aboard her in the corridor, or within 1 km of her slot, is left on her lane between the two stars
  and told in chat (`WARP-STRANDED`); a crew member offline at the time is put there when they rejoin. A ship the engine
  loses without Voidcraft deleting it is found by a backstop within ten seconds and retired the same way.
- **Recovery finds her gone** after a restart, and the engine has no ship of her saved id at all: her warp is ended the
  same way. A ship that is only slow to load is still quarantined for an operator, as before.
- **A rejoin** waits at most a minute for her to load, then leaves the player where they are; one who logs in in an
  empty corridor slot is put on its lane (or at the default arrival) and told.
- **Leaving her**: digging or climbing out of her is never undone. Only someone the jump itself threw off (more than
  2 km outside her hull, however soon after her move) is put back aboard. Whoever the server itself puts off her
  (overboard, stranded, taken elsewhere) leaves every placement watch first (`WARP-UNWATCH`). A rider taken more than
  1 km from her corridor slot (teleported away, `/kill`, a dimension change) is dropped from her roster
  (`WARP-LEFT ... taken N km`).
- **Left behind means left behind**: whoever is not on her roster at a move (jump, drop-out, arrival), on foot,
  flying or in a vanilla vehicle, stays where they are, however recently they stood on her. Whoever sits in one of
  her chairs goes with her seat. Valkyrien Skies would otherwise drag them by her teleport for 25 ticks after they
  left her, on the server and on their client, and apply their client's position in the frame she left.
  `WARP-LEFT-BEHIND` names each one near her at the move; `VS-DRAG ... not carried by her teleport` and
  `VS-REPORT ... refused` (`voidcraft/drag`) show either engine path refused (ADR-0171 Amendment 9).
- **Stepping off in her spin-up**: one who walks, flies or digs off her while she spins up sees her from outside from
  their first tick out of her bubble, so her hull is never left unlit (`WARP-CLIENT stepped off ... ticksOut=1 way=...`,
  the way she went by).
  That is for one clearly off her, more than 1.5 m past her bubble; one at its edge (hovering over her, leaning off her
  rail) is off her after a quarter of a second out without a break, so drifting in and out of it does not flip the view
  to outside and back (`WarpStepOff.EDGE_METRES`).

## Checking it live

- [The bridge witness](../verification/warp-crew/README.md) follows a player's position on a real client through
  a normal arrival and an aborted jump.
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
