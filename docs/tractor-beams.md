# Tractor beams

A tractor beam is a force between two ships that neither ship's engines produce: an emitter on one
hull latches a cell on another and holds it at a length, reels it in, or pushes it away, with a
critically damped spring, tows it on a tether, or docks it at a hangar bay. This page is how to build,
power and operate one and what it does when it fails. The simulation's decisions — why the force rides
each ship's one actuator frame, how the spring is tuned and why it is stable, how the line and
protection are checked — are [ADR-0072](decisions/0072-tractor-beam-simulation.md); the first three classes,
the tow tether and the dock are [ADR-0081](decisions/0081-tractor-classes-tow-and-dock.md); what a
watcher is shown of a beam, and when, is [ADR-0073](decisions/0073-tractor-beam-presentation.md); the
plan the work follows is [`superpowers/plans/2026-09-27-tractor-beams.md`](superpowers/plans/2026-09-27-tractor-beams.md).

## Building one

Place a **Tractor Emitter** (`voidcraft:tractor_emitter`, in Voidcraft's creative tab and beside the
weapon mounts in the Redstone tab). It is a six-way block, and **the way it faces is the way the beam
leaves**: it takes the direction its placer was looking, so stand inside the hull, look out through a
gap in the plating, and place it. The orientation dialog names the facing as "Beam reaches toward
<side>". This is the weapon mounts' convention, not the thrusters' (a thruster's facing is its exhaust,
and its push is the opposite).

Discovery turns the placed block into one `voidcraft:tractor/emitter` component on that cell, with the
facing as its ship-local axis. Turning the block re-authors the axis; breaking it removes exactly that
emitter and ends any beam it held (`EMITTER_DESTROYED`). A sample with no facing authors nothing.

The emitter comes in five classes, each its own block, which discovery reads as the component's
grade ([ADR-0070](decisions/0070-component-classes-and-capital-armour.md),
[ADR-0174](decisions/0174-supercapital-and-strategic-component-classes.md)):

| Block | Class | Force | Range | Draw engaged |
|---|---|---|---|---|
| `voidcraft:tractor_emitter_light` | light, for shuttles and small hulls | 0.5 MN | 64 m | 20–120 W |
| `voidcraft:tractor_emitter` | standard | 1.5 MN | 96 m | 40–240 W |
| `voidcraft:tractor_emitter_capital` | capital, a flagship's | 12 MN | 160 m | 240–1,440 W |
| `voidcraft:tractor_emitter_supercapital` | supercapital | 60 MN | 224 m | 800–4,800 W |
| `voidcraft:tractor_emitter_strategic` | strategic | 240 MN | 288 m | 2,400–14,400 W |

A standard beam out-pulls a maneuvering thruster (250 kN) and loses to a main engine at full burn
(2.5 MN), so a disabled hull can be towed and a hull under power can break free. A light beam loses to
that engine at once; a capital beam holds it several times over. Several emitters on the same target
add their forces, whatever their classes. Everything else — the spring, the cone, the standoff, the
heat, the strain — is the same for every class, and every class is capped at the lighter hull's mass at
20 m/s² (see Limits). The block's tooltip gives its class's force, reach, draw and hit points.

The emitter takes ship-system damage like a weapon mount beside it, draws on the schematic and the
Master Systems Display in the weapons colour (because fire control operates it) and is not counted as
armament.

## Power and heat

The emitter joins the power network by face adjacency, like any other load, at `NORMAL` priority
(Engineering can raise it). It draws nothing while idle. Engaged, a standard emitter asks for
`40 + 200 × strength × (0.5 + 0.5 × length / range)` watts — 40 to 240 W — from the crew's strength
setting and the beam's length, never from the force of the moment; a light one asks half that and a
capital one six times it. That is more than a plain `power_generator`'s 64 W: feed a standard emitter
from a `reactor_core` (or several generators), or run it at a lower strength, and a capital one from a
`reactor_core_capital` beside it, which is coolable at its whole 4,096 W and needs no cap (#241). A
network also carries only what its conduits and breakers are rated for, so a capital emitter on a long
conduit run may be served less than it asks. The force it may apply scales with
the share it is served; below 25 % for a second the beam drops (`POWER_LOST`), and with nothing served
it goes limp at once.

Heat rises with the force, as a share of the class's own maximum, and bleeds off at a fixed rate, faster
between the warning heat and the damage heat (the radiators: 3 a tick at 600, just under 6 at 800). A beam
left alone on an ordinary load, under 60 % of its full force, settles below the damage heat and never wrecks
itself; overcharged, fighting engines or holding too much it still heats, strains and trips. At
full force from cold the emitter warns at about 4.3 s, takes damage from about 6.15 s, and at 6.9 s
lets go (`EMITTER_OVERHEATED`); it will not engage again until it cools below the warning level. Heat,
strength and the tow length survive a restart, and turning the block (which re-registers it) keeps them
and any trip. Links do not.

## Operating one

Fire control (the Tactical console's WEAPONS authority) operates tractors; the Helm cannot. Every
command goes through the station pipeline as `TRACTOR_SET_MODE`, `TRACTOR_SET_STRENGTH` or
`TRACTOR_SET_LENGTH`, whoever sends it — a console, `ScriptedCrew`, the developer suite or future AI —
and the command never names a ship.

| Mode | What the beam does |
|---|---|
| Hold | latches and holds the target at the length it latched at |
| Pull | latches and reels the target in at 2 m/s, down to a 12 m standoff, then holds |
| Push | latches and pushes it out; the beam lets go on its own once the target is carried clear (`PUSHED_CLEAR`) |
| Tow | latches and keeps the target on a tether at the tow length: it pulls only while the target stands beyond that length, and leaves it free to swing and turn behind the ship |
| Dock | latches and leads the craft to this ship's dock point — a hangar bay's dock cell — turns her to the bay and holds her there; the page reads `DOCKED` once she is within 0.5 m, 3° and 0.2 m/s |
| Release | lets go (`RELEASED_BY_CREW`), whatever the mode |

Engaging aims one of two ways:

- **Boresight** grabs the first foreign hull straight down the emitter's axis. No lock is needed.
- **Designated** aims at the seat's own designated contact, which must still resolve and on which the
  seat must hold a guiding lock; the beam aims at the lock's believed position, within 45° of the
  emitter's facing and inside its range.

A mode sent to an emitter that already holds something changes only the mode; to grab something else,
release first. Strength is 10 % to 100 %. The **tow length** is the crew's setting, from the 12 m
standoff to the class's range; a Tow reels its tether to it at 2 m/s, and a Tow started with none set
keeps the length it latched at. Strength and length keys are steps the server applies to the setting it
holds when the command drains, so two quick presses move two steps.

**Towing.** A tow is a rope, not a hold. Along the beam it is the hold's spring and load take-up at one
and a half times the stiffness, so a towed hull that fights its tether is held about its length rather
than stretching it; inside its length it applies nothing, and across the beam and in attitude it applies
nothing at all. So a towed hull trails behind a ship that turns, and nothing holds it off: a free hull
reeled in may cross its length still moving and coast on inside it, while a hull with a load of its own
(its engine, its grip on the ground) is held about its length. A
beam holding, towing or docking keeps its target however the ship turns: the emitter's 45° cone decides
only what it can grab. A pull or a push reels along the emitter's own axis, so it still breaks
`OUT_OF_ARC` past 60°.

**Docking.** A dock point is a hangar bay's dock cell
([`hangars-and-shuttles.md`](hangars-and-shuttles.md)), and only a bay's own craft fits it. The beam
takes the craft where she is when Dock is pressed and carries its rest point toward the dock cell at
1 m/s, waiting whenever she lags 2 m behind, while a slow rotational spring (at most 8.6°/s) turns her
onto the bay's axes. The force is applied at her centre of mass, so the lead never tips her; the
attitude is the turning spring's alone. The Tender's bay beam is capital, because the craft must be
lifted over the bay's lip against her own weight. Once she reads `DOCKED`, the bay's Recover stows her
in the beam's hold.

The reel moves the length the beam **commands** at 2 m/s; the held hull follows as fast as the beam
can move it. Whatever holds the hull back along the beam — its grip on the ground, a runner's engine —
the beam takes up over a few seconds, up to its force cap, the way a winch takes up a load on its line
([ADR-0072](decisions/0072-tractor-beam-simulation.md) D13). A dead hull resting on a pad is dragged
in; one the ground holds harder than the cap is held at the cap until the emitter overheats. So a pull
reads `HOLD` once its reel reaches the standoff, whether or not the hull has arrived: `inspect tractor`
and a scenario's failure line show the commanded length beside the beam's own, and the force beside
the cap.

Who may send them is the station pipeline's to decide, as for every other command: only a seat whose
role holds WEAPONS (Tactical — never the Helm), under its own control lease, at a console of the ship
whose emitter it names. A designated engage spends that seat's own designation and lock and nobody
else's; the command carries no ship at all. `TractorPresets` is the one mapping from a key to a
command, shared by the console's tractor view, `ScriptedCrew` (`tractor`, `tractorStrength`) and any
future crew.

At the console, a beam is operated from the **Operations console** ([ADR-0119](decisions/0119-operations-console.md);
until then it was the Tactical console's Tractor page, Tractor T4, Issue #276). Its **Next target** and **Release**
keys set that seat's own designation, which is what an engage key aims at. It shows
two emitters per page (initially T1 and T2, then T3/T4 and T5/T6 through NEXT EMITTERS),
each with its state, what it holds (by this seat's own contact token, or
`UNKNOWN (no contact)`), the beam's length, strain, strength, power, heat and the reason it last
refused or let go, and ten keys each: **Hold**, **Pull**, **Push**, **Release**, **-10%**, **+10%**,
and (Issue #289) **Tow**, **Dock**, **-5 m** and **+5 m**. The engage keys aim at the seat's own
designation when it has one and down the emitter's axis when it has none — the server's choice for the
press, which the page reads from the server rather than guessing — and the page says which before you
press. A towing emitter reads `TOW n m`, a docking one `DOCK n m` and then `DOCKED`. The Helm's own console has a **Tow** row: `TOWING`,
`HELD`, both, or `—`. See [`tactical-console.md`](tactical-console.md) ("Tractor beams") and
[`helm-console.md`](helm-console.md).

**Operations emitter pages.** NEXT EMITTERS below the first two rows cycles through
the pairs T1-T2 to T11-T12, wrapping to the first pair. The page label shows the real emitter
slot and total. The server synchronizes each player's open menu page and maps the existing
two tractor key IDs to the selected slots, so Hold, Pull, Push, Release, Tow, Dock, strength
and length work on the displayed pair. Tactical's original two-row report and IDs are
unchanged. Operations receives at most twelve detailed rows (tractor v2; it was six); use the
developer command below for any emitter after T12.

**Operations master keys** ([ADR-0119](decisions/0119-operations-console.md) Amendment 1). Under the emitter
pages, the **ALL EMITTERS** row orders every emitter aboard at once: **Hold**, **Pull**, **Push**, **Tow**, **Dock**
and **Release**. It sends one `tractor.set_mode_all` command (TRACTOR domain), aimed at the seat's own designation
when it has one and down each emitter's axis when it has none. The server, not the console, decides which emitters
take part (`TractorSystem.requestModeAll`):

- an emitter already holding the designated hull (any hull, for a boresight order) changes mode on that link; one
  holding some other hull is left alone;
- an idle emitter is given an engage exactly as its own key would give it. One whose aim turns out to be out of
  range, outside its cone or blocked (`OUT_OF_RANGE`, `OUT_OF_ARC`, `NO_HULL_ON_LINE`, `OWN_HULL_OCCLUDED`,
  `LINE_OCCLUDED`, or the ship's link cap reached) **stands by**: no fault on its row and no refusal event, as long as another emitter of the same
  order latched. When none of them latches, each says why, as a single press would;
- **Release** lets go of everything the ship holds.

A designated order whose designation does not resolve is refused as a whole by name (`NO_DESIGNATION`, `NO_LOCK`)
and queues nothing. An order considers at most 64 emitters; the per-ship link cap still bounds what latches. A
DOCK order leads the craft to the same dock point from every emitter that latched.

The developer command uses the same pipeline from a server seat at the ship's Tactical console, and
reaches any emitter, not only T1 and T2:

```
/voidcraftdev tractor <ship> <emitter> <hold|pull|push|release|tow|dock> [boresight|designated]
/voidcraftdev tractor <ship> <emitter> strength <100-1000>
/voidcraftdev tractor <ship> <emitter> length <metres>
/voidcraftdev inspect tractor <ship>
/voidcraftdev inspect flight <ship>      # line 4b: the tractor force on this hull
```

See [`dev-commands.md`](dev-commands.md) ("Towing with a tractor beam") for a walkthrough and
`scripts/block-built-tractor-smoke.sh` for the automated run on two hand-built hulls.

## The emitter cycle, groups and automatic levels (tractor v2)

**The cycle.** An emitter is no longer a switch. Every emitter runs one cycle, and the console, the wire and
the beam's look all read it (`TractorEmitterPhase`): `COLD` → `BOOTING` → `READY` → `CHARGING` → `LATCHING` →
`HOLDING`, then on a release `WARM` → `CLOSING` → `COLD`. A standard emitter boots for 1.8 s (36 ticks) and
charges for 1.2 s (24 ticks) from cold; a light one 24 + 16 ticks, a capital one 48 + 32, a supercapital one
60 + 40 and a strategic one 72 + 48 (`TractorCycleTiming`). A beam that lets go is `WARM` for 5 s
(`WARM_TICKS`) and can latch again at once, at most one warm re-latch every 10 s. With **Stay armed** on an
emitter waits `READY` instead of folding. A **quick start** (a standard emitter's 20 ticks, no boot) is taken
when the ship already holds the hull or has just lost it. `TRIPPED` is the overheat lockout, held until the heat
falls to 300 of 1,000; `OFFLINE` is the crew's Power switch off; `NO_POWER` is under 25 % served for a second.

**Standby draw.** While waiting an emitter draws a share of its engaged draw: `COLD` 5 %, `BOOTING` 50 %,
`READY` 25 %, `CHARGING` 100 %, `WARM` 25 %, `CLOSING` 25 % (`TractorTuning`'s `*_DRAW_PERMILLE`). Charging
also heats it, 5 a tick.

**The crew's switches** (`tractor.set_switch`, on one emitter or on every emitter aboard): **Arm**, **Stay
armed**, **Auto re-latch** (on by default for Hold, Pull, Tow and Dock, off for Push, so a push never grabs
the hull back) and **Power**.

**Groups.** Every hull a ship holds is a group: its beams share one number on the wire, and its load. The beams on
one hull in one mode pull together: the spring is solved once against the sum of their caps (force and the 20 m/s²
acceleration cap alike, so N beams pull N times one, on a light hull too), and each beam pulls its share, its own cap
over the sum (a capital beam beside a light one carries more, by what each can give). The strain is judged against
the sum of the full caps, so it is the same on every beam. A beam still ramping in carries only what its ramp gives,
and a beam that joins a hull already held starts where the others are, so a helper never lowers the pull. When a
beam goes, the others are solved again without it on the same tick. When the group is pulled past its limit one beam
goes, the weakest (then the one that latched last), and the others get their grace in the same tick, so they go one
after another, not all together; beams that together cannot hold her give up (`CANT_HOLD`). Beams in another mode on
the same hull (a HOLD beside a PUSH) are not shared with. A group is one spring of one beam's stiffness: its standing
load, a dock's or a sagging hold's, winds up at one beam's rate. Before 31 December each beam judged the whole catch
against its own cap, so two beams taking a running hull on one tick both strained out within three ticks.
At an automatic level the group calls help when a beam's strain passes half its limit (one call a second at
most), brings every beam back on the same tick after a snap (the **sync latch**: a warm beam waits up to a
second, `SYNC_HOLD`, for the beam charging beside it), hands a beam over to a cooler emitter when it passes
heat 600, and keeps one emitter open as a **standby** when the hull is fighting the beam (its own engines
pulling). It gives up after 10 s without a hold (`CANT_HOLD`). Six beams at most on one hull.
A lead torn off by strain calls at least one helper even when one beam's headroom would cover the load, the lead
itself is never its own helper, and the group lasts through the snap's tick, so the help it calls comes and the
two latch together (`TractorGroupIntegrationTest.helpCalledAfterTheSnapIsNotTheLeadItself`).

**Levels** (`tractor.set_auto_level`): **Manual** (each emitter is the crew's), **Auto group** (the default)
and **Auto catch**. The Operations console's group keys (`tractor.group`) engage or release the seat's
designated hull: at Manual every emitter in position takes it, at an automatic level one lead goes and the group
calls the rest. The lead is chosen among the emitters that bear on her now, in reach and inside the engage cone
(an emitter already warm on her first, then ready, booting, cold; then the cooler; then key order). A lead whose line
turns out blocked hands the order to the next that bears, each emitter once. With none that bears the order is
refused at once (ADR-0072's amendment of 1 January 2027).

**Auto catch** (`tractor.auto_catch`): at Auto catch the ship catches the ships on her list (at most eight,
each with a mode) when they come into reach, one tried a tick and each at most once a second
(`CATCH_RETRY_TICKS`). Only ships of her own crew are caught: the same owner, or a ship one of them crews;
two server ships with no owner may catch each other, a player's ship and an unowned ship may not
(`TractorCatchConsent`, `CATCH_CONSENT`).

**Kept settings.** The level, the switches (by the emitter's cell, so a rebuilt emitter keeps them) and the
catch list are saved per ship in `<world>/voidcraft/tractor/ship-<id>.dat` (`TractorSettingsPersister`, CRC32
framed, written atomically; on Windows the directory force is skipped as every other store does). A file that
cannot be read is set aside as `.unreadable` and the ship starts at the defaults. A ship at the defaults has no
file.

**What the console is told.** Tactical readiness v6 carries each row's cycle (phase, percent through it,
flags, group number, heat) and, to Operations seats only, the ship's level and catch list, each listed ship
named only as that seat knows her. Since v8 the strip also ends with why that seat's newest order on its
designation was refused (`TractorOrderRefusal`: "No emitter faces her. Turn the ship.", "Too far: 155 m, reach
96 m", "No lock on her yet" and the rest, under `voidcraft.tactical.tractor.order.*`). It is shown until an order
takes, the seat designates another hull, or 10 s pass. A ship with an Operations seat open on her is sent her
emitter states every 2 s even when all are cold, so the console keeps their cones. Lumen has the same keys in `tractor_mode`: with no emitter named, its `mode`
choice is a group key (engage on the designation, `release_all`, the switches, the levels, `catch_<mode>` and
`uncatch`), so the family stays one tool and the catalog stays under its bound.

## What stops a beam

An engage is refused, and a held beam is broken, with a named reason; `inspect tractor` shows each
emitter's last one and when.

| Reason | Means |
|---|---|
| `OWN_HULL_OCCLUDED` | your own hull is in the way |
| `LINE_OCCLUDED` | another ship, or a third party's shield, is in the way — the beam never grabs a bystander |
| `TARGET_SHIELDED` | the target's shield face on that side is holding; shields block beams, they do not resist them |
| `NO_HULL_ON_LINE` | nothing solid down the line (a decoy or a stale estimate grabs nothing) |
| `OUT_OF_RANGE`, `OUT_OF_ARC` | too far (the class's range; a held beam breaks at 1.1 times it), or more than 45° off the emitter's axis; a pull or a push also breaks past 60° off it, while a hold, tow or dock keeps its target however the ship turns |
| `NO_DOCK_POINT`, `DOCK_UNFIT` | Dock on a ship with no hangar bay, or on a hull that is not a bay's own craft (or whose bay is busy) |
| `NO_DESIGNATION`, `NO_LOCK`, `SELF_TARGET` | a designated engage with nothing to aim at: no designation this seat can still see, no guiding lock on it yet, or this ship itself |
| `TARGET_PROTECTED` | the server's damage claims do not allow this interaction |
| `LINK_CAP` | twelve beams per ship, 128 per server, and at most six on one target |
| `CATCH_CONSENT`, `CATCH_LIST_FULL` | auto catch: the listed ship is not her own crew's, or a ninth ship was listed |
| `OVERSTRAINED` | something pulled harder than the beam for long enough (a main engine at full burn) |
| `POWER_LOST`, `EMITTER_OVERHEATED`, `EMITTER_OFFLINE`, `EMITTER_DESTROYED` | the emitter's own state |
| `ATTACHMENT_LOST`, `TARGET_GONE`, `SOURCE_LIFECYCLE`, `VIEW_LOST`, `NUMERIC_FAULT` | the latched cell, either ship, or the physics view went away, or the physics answered a number the spring could not use |
| `UNAUTHORIZED_ORIGIN` | the command did not come through the station pipeline or the server itself |

Once latched, the link is physical: losing the lock or leaving the seat does not drop it, and
jamming does not affect it (jamming acts on acquisition, through the lock). Its line is re-checked on
a budget and a blocked line breaks only after half a second.

Your own shields never block your own beam. A server with no damage claims configured allows
tractoring, because a tractor damages nothing; once claims are configured they decide tractors
exactly as they decide hits. An active beam is not treated as hostile for IFF.

## Alerts

- **TRACTOR BEAM LOST** (warning, Tactical) is raised on the ship whose beam broke, naming its own
  emitter, when a link ends on a fault. A crew's own release and a push that carried its target clear
  raise nothing.
- **HELD BY TRACTOR BEAM** (caution, warning once the hardest-pulling beam passes half its strain
  limit) is a condition on the held hull for as long as a beam holds it. It is part of the ship's one
  condition, announced to everyone aboard, and never says which ship holds it.

## What a beam looks and sounds like

Everyone within 192 m of either end of a beam sees it ([ADR-0073](decisions/0073-tractor-beam-presentation.md)):
a translucent pale blue-white ribbon from the emitter to the point it grips, a glow disc on the
emitter and a halo on the held hull. Brightness sweeps toward the emitter while it pulls and away
while it pushes, and shimmers in place while it holds; a chevron runs along the beam the way the held
hull is being moved (none while holding). A beam working hard is brighter, and one near breaking
flickers. Each end is welded to its own hull, so the beam follows both ships as they turn. The marker
that travels along the beam tells the mode apart by its shape: an arrowhead for a pull or a push, a bar
across the beam for a tow, and a diamond for a dock.

- **Reduced motion** stops the sweep and parks the chevron at the middle; its shape still says which
  way the hull is going. **Reduced flash** stops the near-break flicker. The **colour-safe palette**
  draws the beam in the Okabe–Ito sky blue; the mode is carried by the chevron either way.
- It sounds: a latch when a beam takes hold, a hum while it holds (higher as it strains; at most four
  hums at once), and a snap when it breaks — never when its crew releases it or a push carries its
  target clear. See [`combat-audio.md`](combat-audio.md).
- A watcher learns only what a beam is doing, not why: the `voidcraft:tractor_beam` packet carries
  the two hulls by the ids the client already renders them by, each end's point on its own hull, the
  mode, a coarse strain band (0–3) and whether it holds, broke or was let go. No ship key, force,
  power, heat or fault code leaves the server, and an idle emitter is not mentioned at all.
- Beyond 96 m from the viewer a beam is drawn as a single ribbon, and a client draws at most eight
  beams at once (the brightest).
- `verification/tractor-beam-vfx/` is the capture harness for all of the above. Its last run, on
  2026-09-28, took all 16 shots; its README says what each one shows.

## Trying it: `scenario tow`

`/voidcraftdev scenario tow` builds a tug with three emitters and the three things a beam meets — a
shielded hull, a crewed corvette and a dead drone — and plays them through Tactical's tractor keys:
the shielded hull is refused `TARGET_SHIELDED`, the corvette running on its main engine tears a light
hold off `OVERSTRAINED`, and the drone is held, reeled in to the standoff, towed while the tug's pilot
flies, and pushed until the beam lets go `PUSHED_CLEAR`. See
[`quick-combat-scenarios.md`](quick-combat-scenarios.md) ("Tow").

## Trying it: the movie scenarios (tractor v2)

`/voidcraftdev scenario towline`, `scenario pushoff` and `scenario bringin` play the tractor film's three stories
on the production systems (`TractorFilmScenario`), on a Tug given a second bow emitter at Auto group: E1 and E2,
both looking ahead, stacked over her spine a deck above the bow row, so that a hull reeled in close and swung to one
side is neither hidden by the bow thrusters nor out of one beam's arc before the other's:

- **towline**: the film's strain shot, set up by the crew's own settings. The gunner puts the tractors at Manual
  (nobody is called), sets E1 to 10 % and E2 to 100 %, arms E2 (it opens and waits READY) and switches E1's auto
  re-latch off. E1 holds the Corvette ahead; her pilot runs on her main engine, E1 strains, warns at 10 of 20 and
  snaps (`OVERSTRAINED`) about 34 m off. Only then does the gunner set E1 to full, the tractors to Auto group and
  E1's auto re-latch on: the group calls E2, and E1 and E2 latch on one tick (`SYNC_LATCH`) and hold her, sharing
  her load. She cuts her engine; the crew reel her in to 30 m on both beams with the master Pull key, hold her there
  with the master Hold key and let her go, and both go warm. The numbers are the engine's (Valkyrien Skies' masses,
  her 219.5 t against the Tug's 330 t, on packed ice): her main engine pulls about 2.5 MN, more than the ice holds
  of both hulls together (about 1.7 MN), so two beams hold the line while the pair slides, and no beam strength
  stops them. The help takes its 20-tick quick charge and its latch ramp, so the catch comes 1.5 to 2 s after the
  snap: E1 at 10 % snaps early enough that the two catch her at 16.5 m/s and hold with strain 2 of 20; at 20 % she
  is caught at 18.8 m/s, 50 m off, where falloff has taken a third of each beam, and the group gives up
  (`CANT_HOLD`), as it should.
- **pushoff**: the dead Drone held, reeled in to the standoff and pushed clear (`PUSHED_CLEAR`); the beam is warm
  and does not grab her back, since auto re-latch is off for Push.
- **bringin**: the Drone caught from cold, reeled in, carried under a Helm burn and let go; the beam goes warm,
  closes and is cold again.

Every beat is read from the committed links and the emitters' samples, so the times are the game's, not the
film's. The film's Cosco, Halcyon, bay dock and warp arrival are not in them (a Tug stands in, as in `scenario
tow`). `TractorFilmScenarioIntegrationTest` runs all three in process. In `voidcraft:space` the films' Tug is built
on `scenario tow`'s space Tug, with its twelve more maneuvering thrusters: without them nothing aboard her could stop
a pitch or a roll after the carry's ALL STOP (live on 31 December she was still drifting at 3 m/s 65 s later);
`TowInSpaceTest` runs all three there, and gives her that turn once. The tow line's Corvette is built in space as
`TowScenario.spaceCorvette()`: on the engine's masses her main engine pushed 0.6 m above her centre of mass, which
lies down in her plate, and it turned her over running free between the two catches (live on 31 December, CANT_HOLD
at the surge; her first beam had latched on her Helm console, 1.6 m above it). Stone ballast over her deck lifts her
centre of mass onto the engine's line, and she carries the space Tug's twelve thrusters and two more generators to
feed them. The bow beams pull above the Tug's own centre of mass, so she still sags about 15 degrees while they hold,
and at the end both pilots press ALL STOP until each is level and still. In Bringing her in the Tug carries the
Drone ahead on her bow beam; in space her pilot opens the throttle to 25 % for that burn, since at full thrust (about
15 m/s^2) she closed on the 167 t Drone faster than the beam could push her away and rammed her at 12 to 14 m/s in
every live run, once cutting her own bow conduit row so that she could not stop.

## Trying it: `scenario capture`

`/voidcraftdev scenario capture` refits the *Endeavour* with a light and two capital emitters in her keel
and plays the three classes, the tow and the dock end to end: her light beam is torn off a running
corvette `OVERSTRAINED`; a capital beam catches it in TOW, a second one's force adds and lets go; she
turns round and carries the corvette off on a 60 m tether, within 15 % of that length the whole way;
RELEASE frees it; a capital beam on the shielded Bastion is refused `TARGET_SHIELDED`; and the *Tender*'s
bay beam docks her shuttle, which is then recovered. See
[`quick-combat-scenarios.md`](quick-combat-scenarios.md) ("Capture").

## Limits

- At full strength a beam's force cap is the lighter hull's mass at the Helm stick's own 20 m/s², so a
  standard beam holds anything a pilot can accelerate on its own engines: a runner does not overstrain
  it, it runs out of range (`OUT_OF_RANGE` past 105.6 m) first, because the spring is soft (one radian
  a second) and asks for more than the cap only at a long stretch. A lighter hold — lower strength — is
  what a determined runner tears off, as `scenario tow` shows at 10 %.
- A beam cannot grab terrain or entities, is not saved across a restart, and does not compensate for
  gravity across the beam: a target held on a level beam sags about 10 m.
- A static target discards the force on it, but the reaction still applies, so a beam on a pinned
  station pulls the source to it.
- Valkyrien Skies does not move hulls with no player connected, so a headless run proves the forces
  reach each ship's frame, not the motion; the motion is proven in process
  (`TractorFakeShipIntegrationTest`, `TractorScenarioIntegrationTest`, and `TowOnTheGroundTest` on
  hulls weighed and grounded as Valkyrien Skies grounds them) and, live, by
  `scripts/combat-scenarios-live.sh tow` with a real client.
