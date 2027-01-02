# Quick Combat Scenarios

Start a server with `-Dvoidcraft.devCommands=true`, stand somewhere with open sky, and type one
command. The scenario surveys an empty arena beside you, builds the ships, seats scripted crews at
their consoles, and runs the engagement to an outcome it reads from committed server state. You stay
exactly where you are, in Creative, free to fly and watch from anywhere; nothing else needs typing,
pasting or scripting.

```
/voidcraftdev scenario list             what is on offer
/voidcraftdev scenario dogfight         the flagship: two ships, one fight, one disabled
/voidcraftdev scenario ambush           three ships: two raiders ambush a patrol ship
/voidcraftdev scenario damage-control   a hull cascade, the repair, and the comeback
/voidcraftdev scenario shield-stress    two gunboats drain, collapse and re-collapse a shielded target
/voidcraftdev shield show [weapon] [energy] [ship]   no fight: each weapon's shield hit, the fall and return, 4 s apart
/voidcraftdev scenario halcyon-flight   six Halcyons to compare six single-pilot control styles
/voidcraftdev scenario sandbox          your ship, every console on her bridge, nobody aboard: fly her yourself
/voidcraftdev scenario sandbox ship cosco       the million-block USS Cosco (the default): two bridges, eight airlocks
/voidcraftdev scenario sandbox ship tempest     her sister, the 244,000-block USS Tempest: the same ship and systems at a fifth of the size
/voidcraftdev scenario sandbox ship endeavour   the Endeavour: one deck, built in seconds
/voidcraftdev scenario fleet [count]    stage you, alone on the Endeavour's (or the USS Cosco's or USS Tempest's) bridge, against 1-8 corvettes (5 by default)
/voidcraftdev scenario fleet start      begin the staged fleet battle (STAGED -> ACTIVE)
/voidcraftdev scenario fleet status     STAGING / STAGED / ACTIVE / ENDED, shields, crews, what it waits on
/voidcraftdev scenario fleet stop       end it, remove everything, put you back where you stood
/voidcraftdev scenario hangar           the Tender, a carrier with a docked shuttle and escape pod: launch, board, recover
/voidcraftdev scenario tow              a tug's tractor beams: refused, torn off, then a tow held, pulled, flown and pushed
/voidcraftdev scenario capture          a capital beam grabs a running corvette and carries it off; a bay beam docks a shuttle
/voidcraftdev scenario status           name, elapsed time, phase, the step it is waiting on, crews, cost
/voidcraftdev scenario stop             ends it and removes everything it built
/voidcraftdev scenario <name> <x> <y> <z> [count]   from the server console: stage it beside a position
/voidcraftdev scenario <name> ship <id> [...]       name the ship you command and skip the picker
/voidcraftdev scenario <name> cast [<role>=<ship> ...] [at <x> <y> <z>]   tow, capture, dogfight: name the cast
```

`sandbox` and `fleet` ask which ship is yours before they build anything: typed by a player without
a ship, they open a picker with the default selected. `sandbox` offers the USS Cosco (the default), the
USS Tempest and the Endeavour; `fleet` offers the Endeavour (its default), the Cosco and the Tempest. The
Cosco takes minutes to build and needs a server with room for her ([`uss-cosco.md`](uss-cosco.md)); the Tempest,
her sister, is a fifth of her size and builds in about a minute ([`uss-tempest.md`](uss-tempest.md)); choose
the Endeavour for a ship built in seconds.
Launch starts it; Cancel, or a minute without a choice, starts nothing. Scripts name the ship instead —
`scenario sandbox ship endeavour` — and the server console always gets the default. See
[ADR-0074](decisions/0074-scenario-ship-picker.md).

`tow`, `capture` and `dogfight` cast their ships in parts instead ([ADR-0138](decisions/0138-scenario-casts.md)):
typed by a player with no cast, they open the **cast picker** — one row a part, a dropdown of the ships that can play
it with the one the scenario was written for first and marked (default), a card describing the ship chosen, and
Launch and Cancel. `scenario tow cast tower=endeavour shielded=strake` names the parts and skips it; every part left
out is its default, so a bare `cast` is the scenario as written. Tab completes each part's ships, and the server
console adds `at <x> <y> <z>`. What each part offers, and what was tried and left out, is under each scenario below.
Every other scenario casts nothing.

The suite needs permission level 4 (`/op`). One scenario runs at a time. A finished or failed
scenario leaves its battlefield standing so you can look at it with the rest of `/voidcraftdev` —
`inspect shield`, `inspect power`, `inspect component <ship> <type>` all work on its ships, whose
ids `status` prints. `stop` removes the ships, the ice pads and the force-loads, closes the crews'
seats, revokes the damage claims it granted, and puts your game mode back to what it was before you
started. You are never moved, so there is nowhere to put back. You can start again straight away; no
restart is needed.

Everything a ship does in these scenarios is decided by the production systems: the scenario
decides only *when* a crew member presses a button. Sensors find the contact, the lock registry
locks it, the weapon and launcher handlers fire, the shield bank absorbs or collapses, the damage
engine commits what breaks, the power graph starves what lost its feed, and `RepairSystem` rebuilds
it. The outcome is read from those systems, never from a health number. What is substituted, and
why, is listed at the end of this page and in
[ADR-0058](decisions/0058-one-command-combat-scenarios.md).

These are **scripted demonstrations, not enemy AI**. The raiders do not decide anything: a script
tells their gunner when to press Fire. Enemy decision-making is Issues #46 and #47; nothing here
pre-empts them, and nothing here is a parallel ship simulation for them to reuse.

## Dogfight

`/voidcraftdev scenario dogfight` — about seventy seconds from the command to the outcome.

1. **Setup.** The *Resolute* — Issue #31's six-deck cascade hull, fitted with a weapon pod, main
   engines and a bridge — is assembled on a packed-ice pad beside you. Discovery authors its 137
   components from the placed blocks. Its crew take the Helm, Tactical, Engineering and Damage
   Control consoles, and the engineer caps every warp core at 450 W through the Engineering station
   (#241).
2. **Helm.** The pilot presses Forward and then All Stop; the ship slides a dozen metres on the ice
   under its own thrusters, and the scenario waits until it is at rest.
3. **The raider.** A raider — a twelve-layer armoured wall with two warp cores, a spinal mount, a
   torpedo launcher and a survey array — is assembled 190 m off the Resolute's starboard beam, with its
   spinal mount on the line to her Deck 6. Its gunner and engineer take their consoles.
4. **Sensors and lock.** The Resolute's array finds the raider (BASIC), deepens the contact to
   DEEP, her gunner presses Next Target and the lock settles.
5. **First volley.** Spinal mount, then a torpedo. The raider's port shield collapses and
   armour, conduit and plating are destroyed.
6. **Return fire.** The raider finds, designates and locks the Resolute and returns fire with beam
   and torpedo until one of its hits costs the Resolute a real subsystem: conduits destroyed, the
   forward power run cut off, thrusters `POWER_STARVED`, `PROPULSION_OFFLINE` on her alert strip.
7. **Damage control.** Her damage controller works the repair orders the damage commit raised —
   conduits and components first — through `RepairSystem`. Discovery re-authors what was rebuilt,
   the power graph rejoins and the thrusters are fed again.
8. **The finish.** The Resolute fires volleys until the raider's plant is gone.
9. **Outcome.** `Raider DISABLED`, once all of these hold, each read from committed state or a real
   console press: its launcher and array are served 0 W with no generation on the launcher's
   network; its spinal mount cannot fire — whatever charge its capacitor still held has been fired
   by its own gunner and a last Fire press is rejected `INSUFFICIENT_RESOURCE`; its contact on the
   Resolute has aged out; and its gunner's Launch press is refused at the console for want of a
   designation (`NO_DESIGNATION`). Loss of power alone is not enough: a capacitor keeps its charge.
   The outcome is then called on the server's own combat status ([ADR-0121](decisions/0121-authoritative-ship-combat-status.md)),
   and names it: `Raider DISABLED: DESTROYED, every generator lost; ...` when its plant is gone.

### Choosing the cast

| Part | Ships (default first) |
|---|---|
| `fighter` | **Resolute**, Endeavour, Strake, USS Tempest |
| `opponent` | **Raider**, Resolute, Endeavour, Strake |

An Endeavour or Strake fighter is built bow west, down the line the Resolute's spinal fires along, and the
opponent is laid on the muzzle of the mount her gunner fires; the Tempest, streamed as the sandbox streams her, has
hers laid dead ahead, level with it, on a pad in the air. A hand-built opponent is turned so its own weapon looks
back at her. The opponent stands 190 m off when both primaries are spinal mounts, 150 m otherwise (torpedoes armed;
a 128 m beam is told it touched nothing).

Only the Resolute and the Raider were designed for every beat. Any other cast is held to the engagement and names its
outcome: a beat its hulls cannot give (an array a torpedo destroyed, a mount gone, a burn the pad's friction holds) is
told — `not done: ... ; the fight goes on` — and volleys that run out end it `DOGFIGHT UNDECIDED:` with what each
side still has. `DogfightCastIntegrationTest` and `DogfightTempestCastTest` (`./gradlew capitalScenarioTest`) run
every option ([ADR-0138](decisions/0138-scenario-casts.md)).

## Ambush

`/voidcraftdev scenario ambush` — three ships, fought in `voidcraft:space`.

The ambush is fought in `voidcraft:space` wherever you ask for it, as the Fleet Battle is. Asked for
in the overworld (or anywhere else a ship has weight), it is staged in space at the same x, y and z.
Once the Warden stands, you are carried there, to where you stood, facing her, still a Creative
observer; `/voidcraftdev scenario stop` puts you back where you were. Asked for in space, nobody is
moved. Log out while you are there and you are saved in your own game mode; come back while the
fight still stands and you are its Creative observer again, never in Survival in vacuum, and come
back after it has stopped and you are put back where you stood. The reason is the Warden's turn
(below). None of her thrusters bears her weight, so on a pad
under gravity the pad holds her: on 2026-12-29 her 1.93 MN m of yaw torque turned her 1,960 t not
at all on her ice pad, and 3.2 degrees a second in space. Her pads are still laid; in space they
carry no weight.

The *Warden* is on patrol: the dogfight's fitted hull with two more manoeuvring thrusters that
push her astern, and two more layers of armour outboard of her starboard skin along her engine room
(`ScenarioHulls.patrolWarship`). Every other nozzle pushes her forward, so without the astern pair
nothing stops a turn once her starboard engines are shot off, and without the belt the raiders'
guided rounds, which steer at her centre of mass, reach her engines within one turn. Six more
manoeuvring thrusters on her port trunk push across her and up and down, and make a couple about
her keel (`ScenarioHulls.PATROL_STATION_THRUSTERS`), so that ALL STOP holds her after each turn.
Without them she came out of her first turn drifting 0.1 m/s away from Raider B and rolling, ALL
STOP asked for both to be taken out and nothing she had could do it, the range opened 0.6 m a salvo,
and her torpedoes' aim point jumped from one hole to a new one twice: live she needed all six
salvos. With them she stops within six seconds of her turn and needs four.
*Raider A* stands 190 m off her starboard beam with
its spinal mount on her Deck 6; *Raider B* stands 190 m out, 28 degrees round toward her stern, where
its guided rounds have to turn in. Her array plots both contacts. Both raiders lock her and open
fire together — two torpedoes and a beam in the air at once, from two bearings. She answers Raider
A with beam and torpedo, repairs whatever the ambush cut, then her gunner presses Next Target until
the designation moves to Raider B (**TARGET CHANGE**), locks it, and fires salvo after salvo while
both raiders keep launching as long as they have power. The outcome is `Raider B DISABLED`, read
the same way as the dogfight's, plus the ambush's own proof.

Each salvo at Raider B is a beam then a torpedo, as in the dogfight. A torpedo stops at a charged
face's bubble ([ADR-0108](decisions/0108-shield-contact-and-world-block-impacts.md)), and B's port
face would come back up on the very tick every second round from the tube arrived. The beam knocks
the face down and the torpedo goes through to her hull. The Warden's spinal mount looks along her starboard beam, at
Raider A, so before each salvo her pilot turns her onto B, about 26 degrees the first time. The pilot uses the
Helm's YAW LEFT, YAW RIGHT and ALL STOP keys, so she turns on her own thrusters; she is never placed.
The pilot flies her on her turn rate as the engine reports it. When she swings back and forth across
the line the pilot halves the throttle (it scales the turn too), and puts it back to full before reporting
`spinal mount bears on Raider B (turned ..., ... off its line, ... m out)`. Both raiders keep firing
while she turns, and her damage control goes on mending conduits and components meanwhile
(`damage control repaired ... under fire`). A lost thruster is not rebuilt: a rebuilt block comes
back without its facing. If she cannot come round, the run fails and says why, as `Warden cannot
bring her spinal mount to bear on Raider B: ...`:
- her spinal mount is destroyed;
- her pilot's press was refused, with the code;
- Raider B is more than 30 degrees above or below the plane her yaw turns in;
- she came no nearer the line for 10 s, whatever keys were pressed;
- Raider B is past the mount's 256 m reach once she bears;
- she is still off the line after 60 s.

Each names how far off she is, the main engines and manoeuvring thrusters she has left, how many are
starved of power, and how fast she drifts. She is not stopped: her drift and the range are reported.
After six salvos with Raider B still powered, the run fails and says what her shields stopped,
what reached her hull, how many warp cores are still lit, how fast the Warden drifts and how far
Raider B is from her spinal mount.

What it proves beyond the dogfight, each checked rather than narrated: two contacts in one seat's
knowledge; a designation cycled between them with the console's own Next Target; hits from **both**
raiders committed against one hull — attributed by the damage pipeline's own cause references, so
a shot is counted only if the plan it caused committed; and at least two rounds in flight at once.
The run fails if either raider's hits never land. The outcome names the shield regions each
raider struck; at 28 degrees both usually strike the Warden's STARBOARD region, and the scenario reports
that rather than claiming otherwise.

With `-Dvoidcraft.bridgeDiagnostics=true` the logger `voidcraft/scenario-damage` writes, at `INFO`
(otherwise `DEBUG`), one `hit` line for every hit on a scenario's ship (its kind and cause, the
impact, origin and blast in her own cells, her centre of mass and pose), one `plan` line for what it
cut (blocks removed and their box, each component struck with its health before and after, the
energy), and, before each salvo at Raider B is assessed, one `aim salvo N at B` line: where the
Warden's lock believes Raider B is against her true centre of mass, the range, the solution's sigma
and quality. It is how a live fight and an in-process one are compared hit by hit.

## Damage Control

`/voidcraftdev scenario damage-control` — the internal cascade and the comeback.

The Resolute is at stations when a raider opens fire from her starboard beam. Its spinal mount collapses
her starboard shield and walks through the Deck 6 armour toward the one conduit that feeds Deck 6 starboard
(Issue #31's cascade, designed into this hull), and its torpedo follows. Deck 6 decompresses, the
forward power run splits off with no generation, and her thrusters on it are starved; her alert strip
says `HULL_BREACH`, `DECOMPRESSION`, `PROPULSION_OFFLINE`. Her damage controller
works the conduit, component and hull-seal orders through `RepairSystem`, the power graph rejoins,
the pilot presses Forward to prove the repaired thrusters actually take throttle, and her gunner
locks the raider and returns fire. The outcome is `Resolute RECOVERED`, which requires no actuator
starved and the return fire's hull damage on the raider.

## Shield stress

`/voidcraftdev scenario shield-stress` — watch a shield work under sustained fire.

The *Bastion* stands on a pad with an uneven field: one emitter on its starboard face, two on its
port face, one each forward, aft and dorsal, all fed from four generators. Its broadsides are
hull plating over two layers of belt armour on a solid stone core. The *Hammer* stands 60 m off
its starboard beam and the *Anvil* 60 m off its port beam, each with a beam turret laid on the middle
of the wall it faces. Their gunners fire three beams a volley, each whenever the turret is ready —
the turret's own heat decides how fast that is — for two minutes.

What the chat says, and what you should see from the vantage point it names:

- `Hammer beam -> Bastion: STARBOARD shield absorbed 250 - now 758/1000 (76%); no hull damage committed`
  — a blue hex-lattice patch lights where the beam met the field, and the charge falls hit by hit:
  76, 58, 41, 27, 17, 8%. One emitter recharges 4 W a tick; a beam every two seconds puts in more.
- `Bastion STARBOARD shield COLLAPSED` — the red collapse flash at the point the face gave way, and from
  then on the Hammer's beams reach the plating: `through to the hull: 1 blocks destroyed` or
  `armour chipped, no block destroyed`.
- `Bastion STARBOARD shield back up (4)` ten seconds later — a green shimmer where it went down — and
  the next beam drives it straight back down, because it came back up nearly empty.
- The port face takes the same beam from the Anvil and holds, settling around 88%: two
  emitters recharge 8 W a tick, more than one turret can put in.
- After each volley, one line lists every face: `FORWARD 1000/1000 (100%) | ... | STARBOARD DOWN, 5.9 s to
  recovery | PORT 1766/2000 (88%)`. `scenario status` prints the same for every ship.

The outcome names how many hits the starboard face absorbed before it first fell, how often it went
down, what reached the hull and where the port face held. The run **fails** instead if a block
is damaged while every face is up, or if the starboard face never falls — so a pass is the proof that
hull damage only ever came through a downed face. Once the Hammer's beams have dug a crater clean
through the starboard armour, a beam fired while the face is down goes down that clear line and hits
nothing (`the beam went through the downed face and down a clear line`), and one fired after the
face recovers is stopped by the field itself. That second case is the bug this scenario found:
until now a shot met a shield only where it struck a block, so a charged face let a beam down a
crater straight through. See [ADR-0063](decisions/0063-shield-balance-impact-localization-and-combat-presentation.md).

## Tow — tractor beams

`/voidcraftdev scenario tow` — a tug's tractor beams, end to end ([ADR-0072](decisions/0072-tractor-beam-simulation.md),
issue #278).

The *Tug* is a one-deck hull with three placed `voidcraft:tractor_emitter` blocks — astern, ahead and to
port — two reactor cores its engineer caps at 450 W, two main engines and maneuvering thrusters astern
and a pair at the bow, and Helm, Tactical and Engineering consoles. (The main engines are there because,
weighed as Valkyrien Skies weighs her, her grip on the pad is about 1 MN — all her four maneuvering
thrusters give; [ADR-0072](decisions/0072-tractor-beam-simulation.md) D13.) Around her: the *Drone*, a dead block of stone 30 m astern; the
*Corvette*, a light hull with one main engine and a pilot at its Helm, 32 m ahead; and the *Bastion*
(the shield-stress target) 34 m to port with its shields up. Her gunner works Tactical's tractor keys
exactly as a player would (`ScriptedCrew.tractor`, through `TractorPresets` and the station pipeline):

1. **Port, at the Bastion: `REFUSED TARGET_SHIELDED`.** A beam does not reach through a holding face.
2. **Ahead, at the Corvette:** the gunner eases the forward beam to 10 % strength, it latches, the
   corvette's pilot strains against it at 5 % throttle for 5 s, then opens the throttle and runs, and the beam
   **breaks `OVERSTRAINED`** about 6 s after she first pulled; the Tug's board
   shows `TRACTOR BEAM LOST`. Why a light hold: at full strength a standard beam's force cap is the
   lighter hull's mass at the Helm stick's own 20 m/s², so it can hold anything a pilot can accelerate —
   a runner at full strength leaves by range (`OUT_OF_RANGE` at 105.6 m) before the soft spring asks
   more than the cap. The Tug's pilot presses ALL STOP at once; the Corvette runs on until the warm beam, which
   takes her again by itself, gives her up (`CANT_HOLD`, the second strain-out) or closes, and then she stops too.
   Both ships come to rest; in `voidcraft:space` the Tug
   must also be level and still (under 0.003 rad/s) before the tow, since nothing but her own thrusters stops
   the turn the yank left her with, and there she is built with twelve more maneuvering thrusters so they can.
3. **Astern, the tow:** HOLD latches the Drone; PULL reels it in to the 12 m standoff; the Tug's pilot
   flies a Helm burn with it held and the Drone follows; PUSH reels it out until the beam lets go
   **`PUSHED_CLEAR`** at the push range (86.4 m).

The outcome line names the corvette's break distance, the standoff the pull reached, how far the Drone
was towed and where the push let go. Watch it from above the Tug's port quarter (the chat names the
point): each beam is drawn and sounds as [`tractor-beams.md`](tractor-beams.md) describes. In process,
`TractorScenarioIntegrationTest` runs the same scenario at 1.0 and at 0.25x and proves a restart leaves
no link, and `TowOnTheGroundTest` runs it on hulls weighed and grounded as Valkyrien Skies grounds them
(Coulomb friction on the pad, three physics steps a tick) — the difference that let the first live run
reel the stern beam in while the Drone never moved (ADR-0072 D13). Live,
`scripts/combat-scenarios-live.sh tow` is what records the hulls moving, because Valkyrien Skies moves
nothing with no player connected. `verification/tow-tour/capture.sh` films the same scenario from a
client whose camera follows each beat, and asserts the reel-in, the tow and the push from where that
client draws the hulls. Its last run passed; its README has the numbers.

When a step times out, its failure line says what became of the press it was waiting on — refused at
the console, refused at submission, not yet drained, or drained with its status and reason — and, for a
beam, the commanded length beside the beam's own and the force beside the cap. For more from the server,
`COMBAT_SCENARIOS_SERVER_ARGS=-Dvoidcraft.bridgeDiagnostics=true scripts/combat-scenarios-live.sh tow`
also logs every station command the pipeline refuses at INFO.

### Choosing the cast

| Part | Ships (default first) |
|---|---|
| `tower` | **Tug**, Endeavour |
| `towed` | **Drone** |
| `runner` | **Corvette**, Endeavour |
| `shielded` | **Bastion**, Halcyon, Endeavour, Strake |

The Endeavour as tower is refitted with three emitters at deck level — standard ahead and to port, as the Tug's,
and capital astern, since a standard beam is tuned to a hull of the Tug's mass — and a capital core. Every target is
laid off the tower's emitters at the gaps the tow was written with, and a runner is built without shields, which
would refuse the beam. Tried and left out: the Strake as tower (her stern beam stalls a metre short of the
standoff) and as runner (her Helm alone does not move her off the pad), and the Corvette as towed (the standard
stern beam overheats reeling it in). `TowCastIntegrationTest` runs every option on the ground
([ADR-0138](decisions/0138-scenario-casts.md)).

## Capture — a capital beam, a tow and a dock

`/voidcraftdev scenario capture` — the *Endeavour* drops in over a running corvette, grabs it, turns
round and flies off with it on a tether, and a carrier's bay beam brings her shuttle home
([ADR-0081](decisions/0081-tractor-classes-tow-and-dock.md), issue #289).

The *Endeavour* is refitted for the run with three tractor emitters in her keel, all looking straight
down, a metre to port of her centre line: a `voidcraft:tractor_emitter_light` aft, a
`voidcraft:tractor_emitter_capital` amidships and a second capital one forward, fed by a capital reactor
core set into her deck. Her assembler plate is taken off her keel, so no stone of her own stands on a
shallow beam's line. Round her stand the *Corvette* 45 m ahead, ballasted to about 395 t with a pilot at
its Helm; the *Bastion* off to port with its shields up; and the *Tender* off to starboard with her
shuttle docked. Crews press Tactical's tractor keys (`ScriptedCrew.tractor`, `tractorLength`) and fly
the Helm (`goTo`, `throttle`, `helm`) exactly as a player would; the hangar is worked as
`/voidcraftdev hangar` works it. These are the chat beats, in order:

1. `Endeavour: gunner sets both capital beams' tow length to 60 m`.
2. `Endeavour: pilot presses GO TO … over the Corvette`, then `Endeavour: hovering over the Corvette, her
   emitter … m above it` — the autopilot puts the light emitter 20 m over the corvette's deck.
3. `Endeavour: gunner presses HOLD on T… (light) at Corvette`, `Endeavour: light beam LATCHED Corvette …`.
4. `Corvette: pilot presses FORWARD and runs`, then `Endeavour: light beam BROKE OVERSTRAINED - the
   Corvette tore free at … m`. A light beam's 0.5 MN cannot hold a main engine.
5. `Endeavour: capital beam TOW LATCHED the running Corvette at … m (… presses, …)` — the gunner presses
   TOW every tick the boresight finds no hull (`NO_HULL_ON_LINE`) until the running corvette crosses it;
   then `Endeavour: second capital beam TOW LATCHED …`, and `Endeavour: two capital beams on the Corvette,
   forces ADD: … MN + … MN = … MN against its engine`.
6. `Endeavour: gunner presses RELEASE - second capital beam LET GO RELEASED_BY_CREW; the capital beam
   holds the Corvette alone` — a beam at her bow towing astern would swing her round.
7. `Endeavour: pilot sets the throttle to 30 % and presses GO TO …, 150 m away from it: she turns round with
   the Corvette in tow`, then `Endeavour: the Corvette is held on a … m tether against its engine …` once
   the tether has paid out to 60 m. From that tick on, the step fails the run if the corvette strays past
   15 % of the tow length.
8. `Endeavour: TURNED … degrees with the Corvette on a … m tether` (at least 150), `Endeavour: tether … m,
   pulling … MN; pilot opens the throttle to 40 %` (then 50 and 60), and `Endeavour: CARRIED the Corvette
   … m after turning … degrees, its tether … to … m of 60 m, its engine still pulling` (at least 100 m from
   where she had turned).
9. `Endeavour: gunner presses RELEASE - capital beam LET GO RELEASED_BY_CREW; the Corvette is free`.
10. `Endeavour: hovering over the Bastion …`, then `Endeavour: capital beam REFUSED TARGET_SHIELDED …`:
    not even a capital beam reaches through a holding face.
11. `Tender: shuttle LAUNCHED, astern of her bay`, `Tender: gunner presses DOCK on the bay's beam`,
    `Tender: bay beam DOCK LATCHED the shuttle at … m`, and `Tender: shuttle DOCKED in the Shuttle Bay, …
    m and … degrees off her dock cell at … m/s`. The bay's capital beam lifts her over the bay's lip,
    leads her in at 1 m/s and turns her to the bay.
12. `Tender: RECOVER pressed with the shuttle held DOCKED in the bay's beam`, then `Tender: shuttle
    RECOVERED into her bay; the bay's beam lets go TARGET_GONE`.

The outcome is `CAPTURE COMPLETE: the light beam broke OVERSTRAINED at … m; two capital beams' forces
added on the running Corvette, and one held it on a 60 m tether through a … degree turn and … m (… to …
m); Bastion refused TARGET_SHIELDED; the Shuttle DOCKED … m and … degrees off her dock cell and was
recovered`. In process at 1.0x the tether stayed between 60.5 and 66.6 m through a 193° turn and a 100 m
carry, and the shuttle docked 0.50 m and 0.0° off at 0.06 m/s.

`CaptureScenarioIntegrationTest` runs it at 1.0 and at 0.25x (hull motion in real time, Voidcraft every
fourth tick), on hulls weighed and grounded as `TowOnTheGroundTest`'s, with the Endeavour free to turn,
and checks the beats and the tractor system's own ends in order; a restart mid-carry leaves no link and
none re-forms. It has not been run live yet. What a live run risks that the fake does not: Valkyrien
Skies contact between the corvette and the lane while it is dragged, the 60 m tether's room in the
lane, the Endeavour's hover clearance over the Bastion's shield field (17 m), and the lift of the
shuttle over the bay's lip.

### Choosing the cast

| Part | Ships (default first) |
|---|---|
| `capturer` | **Endeavour**, Strake |
| `captured` | **Corvette** |
| `shielded` | **Bastion**, Halcyon, Endeavour, Strake |

The Strake as capturer hangs light, capital and capital emitters a cell under her keel (her keel is solid, so a beam
set into it would meet its next cell at a tether's angle), with a capital core, and flies the turn and carry at the
throttles that give the Endeavour's forces from her eight engines; her tether is held to 20 % rather than 15 %. The
Tender is not cast: hers are the only registered bays. `CaptureCastIntegrationTest` runs every option
([ADR-0138](decisions/0138-scenario-casts.md)).

## Sandbox — the Endeavour

`/voidcraftdev scenario sandbox ship endeavour` — a real ship, every console on its bridge, nobody at any
of them.

The *Endeavour* is built beside you: a 1,900-block starship with a tapered nose, a raised bridge,
two nacelles on pylons and four main engines. The briefing in chat gives her outer airlock door's
coordinates. Nothing aboard is a fixture; every console is a placed block bound to her, and every
system is fed by conduit.

| Where | What | What it does |
|---|---|---|
| Bridge, front wall | main viewscreen (7 × 3) | shows the nose hull camera's view; right-click it for full screen |
| Bridge, forward left | **Helm** | Forward, turns, All Stop — she really moves on her ice pad |
| Bridge, forward right | **Tactical** | fire the nose beam turret; designate (Next Target); launch torpedoes at the designation; point defense; shield overcharge; her shield colour (`Shields: BLUE ▸`, blue by default, then green, amber, violet) |
| Bridge, centre | **Captain** | the Master Systems Display: her whole hull as a hologram, a mode per system ([`ship-systems-display.md`](ship-systems-display.md)) |
| Bridge, starboard | **Science**, **Damage Control** | sensor modes and contacts; damage and repair readout |
| Bridge, port | **Engineering**, instrument **viewport** | reactor target, SCRAM, restart, coolant, shield allocation |
| Bridge, port, between them | **Computer Station** | the ship computer's own console: its status, diagnosis, shipwide announcements and the main viewer, and the controls of any console nobody sits at ([`lumen.md`](lumen.md), ADR-0136/0137) |
| Engineering, aft | warp core (two cores), storage bank behind a breaker, a second **Engineering** console, the ship computer's **core** against the port wall | the core is what the computer runs on: unpowered or destroyed, Lumen is silent and every console still works by hand |
| Midships | starboard airlock (controller in the lock's deck), two life-support units | |

**Boarding.** Her hull is sealed and her life support holds pressure, and a pressure door has no
handle, so the scenario keeps the lock for you. Both doors are two blocks tall, and both leaves of
each are powered (a pressure door is powered only by a conduit it touches, and until this pass the
upper leaves were not, which left a one-block crawlway); a survival player walks up the two boarding
steps, through the lock and on to the bridge: walk up to the outer door and it cycles to let you
in (a few seconds of pumping, then the door opens for five seconds); step into the lock and it
cycles you through to the ship; walk up to the inner door from inside and it cycles to let you out.
Each is the production `airlock.request_cycle` — the pump, the pressure interlock and the doors are
the airlock system's own. The briefing also prints the hand command
(`/voidcraftdev airlock cycle <ship> <controller> interior|exterior`).

**Nobody aboard.** During setup an engineer sits at her Engineering console for a moment to cap her
four warp cores at 450 W each (#241), 1,800 W in all, and then stands down, so every console is free: right-click one and
it opens for you and takes its lease for you. Nothing else is ever seated. The arena is *not*
guarded, unlike the scripted fights: you can use every console and break or build anything.

**The drone.** A shielded target drone stands on her beam turret's line, 90 m off her bow: one
emitter on its face toward her, belt armour behind it. From Tactical, fire until its face collapses,
then keep firing into the armour. A torpedo detonates on the drone however near it is: its arming
delay only keeps it from going off on her own hull (ADR-0090 D4, amended 2026-11-21). Her turret is
fixed along her bow, so once Helm has turned her it fires wherever her bow points; the console's
firing line says `MISS` and how far off her axis the drone is. To give her damage control work, make
the drone shoot back:
`/voidcraftdev fire <drone> <mount>` (the briefing prints both ids). For this run you — and only
you — may damage either ship.

It stands until `/voidcraftdev scenario stop`, which removes both ships, their pads and force-loads,
the damage claims, and puts your game mode back.

## Sandbox — the USS Cosco

`/voidcraftdev scenario sandbox ship cosco`, and the sandbox's default — the capital flagship
([`uss-cosco.md`](uss-cosco.md)): 266 × 156 × 523 blocks, 1,180,244 of them, 29 decks, two bridges
each with all eight consoles (the Computer Station among them), eight airlocks, 208 turbolift pads,
and a target drone off her bow.
Nobody is aboard once she is built.

She takes a while. Her plan is made off the server thread while the survey finds room (about 15–20 s
of one core), then she is streamed in at 16,384 blocks a tick, discovery authors her 41,293
components and binds both bridges, the atmosphere mirror and both topologies catch up with her, and
eight damage controllers put every interior blast door on its automatic policy through her Damage
Control console's door key before standing down: shut, opening for whoever walks up to it, and shutting
itself on a pressure hazard (ADR-0049 D8).
Then her engineer opens the 143 cross-ties between her two power buses through her Engineering
console's breaker key, so bus A and bus B run apart in service.
`/voidcraftdev scenario status` says which of those it is waiting on. The server needs heap for her
(give it 6 GB) and a raised Valkyrien Skies `shipLoadDistance`, or her far end unloads.

**Boarding.** Any of her eight airlocks: the four on her saucer rim (bow, port, starboard, aft; deck
6), two on the secondary hull (deck 23) and one on each nacelle (deck 3). The briefing prints every
boarding pad's coordinates. Walk onto a pad and that lock cycles you in; step into the lock and it
cycles you through — the same keeper as the Endeavour's, minding all eight. Her airlocks are high on
her hull; the scenario puts you in Creative, so fly up to one.

**Where things are.** The main bridge is deck 1, atop the saucer; the battle bridge is deck 18, in the
secondary hull. Each has Helm and Tactical facing the main viewscreen, the Captain and the viewscreen
console behind them, Science and Damage Control to one side and Engineering and the Computer Station to the
other. The ship computer's two cores stand in the saucer's Computer Core room on deck 7. Main
engineering and the warp core are on deck 24. Stairwells join every deck; turbolifts ride between
them. Her capital reactor cores run uncapped.

**The drone** stands 90 m ahead of her foremost bow beam mount, level with it, on a floating pad; the
briefing prints the `/voidcraftdev fire` line that makes it shoot back. For this run you — and only
you — may damage either ship. `/voidcraftdev scenario stop` removes both ships, the pads, the drydock
pylons under her, the force-loads and the claims.

## Fleet action — you against the corvettes

`/voidcraftdev scenario fleet` fields five; `/voidcraftdev scenario fleet 3` fields three. Any number
from 1 to 8 works. The number after the name is the scenario's own size, and a scenario that takes
none refuses it.

**It stages first, and waits for you.** The command builds the *Endeavour* and every corvette,
seats the corvettes' gunners and engineers, charges her shields, and then puts
**you on her bridge** — between Helm and Tactical ahead and the Captain's console behind, facing the
main viewscreen — and stops at **STAGED**. Nothing fires, no battle clock runs, and the corvettes
never move (they have no helm): walk her, open any console, look through the viewscreen, designate
and lock a target, lift her off with Helm. When you are ready:

```
/voidcraftdev scenario fleet start     STAGED -> ACTIVE: the corvettes open fire
```

A start before the fleet is staged, a second start, or a start with no fleet staged is refused by
name, and never starts a second fire loop. `fleet status` reports `STAGING`, `STAGED`, `ACTIVE` or
`ENDED` with every ship's shields; `fleet stop` removes everything and puts you back where you stood
when you typed the command (you are never left in the sky where she was).

The *Endeavour* is the sandbox's ship with nobody aboard but you; fight her from her own consoles.
The corvettes stand round her in this order, each with its beam turret laid on her hull:

| # | Where | What |
|---|---|---|
| 1 | dead ahead, 70 m | gunship: nose to nose with her own turret |
| 2 | off her starboard bow, 150 m | torpedo boat |
| 3 | off her port beam, 58 m | gunship |
| 4 | off her port quarter, 150 m | torpedo boat |
| 5 | off her starboard beam, 58 m | gunship |
| 6 | off her port bow, 150 m | torpedo boat |
| 7 | dead astern, 64 m | gunship |
| 8 | off her starboard quarter, 150 m | torpedo boat |

**The corvettes are light hulls** (Issue #271, [`component-classes.md`](component-classes.md)): their two
warp cores, beam turret and shield emitter are the light class — `reactor_core_light`,
`beam_mount_light`, `shield_emitter_light`. A light core declares 384 W and can shed all of it, so
unlike every other scenario's cores theirs are not capped against #241. A light turret hits for 150
rather than 250 and reaches 96 blocks rather than 128, and a light emitter holds half a standard
emitter's field and cannot overcharge. A torpedo boat's tube, magazine and search array stay
standard: a light launcher is a missile rack, and the array has to find her from 150 m.

Every corvette carries a beam turret. A **gunship** stands inside her beam's reach with its turret
laid on her hull and fires it. A **torpedo boat** also carries a torpedo tube with its magazine, a
search array, and a three-conduit power bus (the tube's 400 W would burn out a gunship's single
224 W trunk), and stands on one of her diagonals 150 m out — past the ~145 m a torpedo flies before
its warhead arms, so its rounds arrive armed — and out of her beam's 128 m reach. Its gunner finds
her with the corvette's own array, designates her with Next Target and launches through the same
Tactical pipeline a player uses; the rounds are guided by the production projectile system, her
point defense engages them, and her shields and hull take what gets through.

Their gunners fire in turn, one shot (a beam, or a torpedo launch) every 1.5 s across the fleet:
with five, each fires about every eight seconds. Her shields take it face by face. `scenario status`
lists every face, and Engineering's
allocation rows move power to the faces under fire.

**Fighting back.** Her beam turret is fixed on her nose and fires along it, so it bears on Corvette 1
from the start. For any other corvette, turn her with Helm's yaw keys until her nose points at it.
Then designate it from Science or Tactical and fire from Tactical. Torpedoes do not arm inside about
150 m, and every corvette is closer than that.

**Winning.** Each corvette's power runs straight down its centre line: two warp cores, a conduit,
the turret, all at the height of her own turret. A beam fired back down its line hits the turret,
and a beam across its middle cuts the line. Who is in the fight is the server's own combat status
([ADR-0121](decisions/0121-authoritative-ship-combat-status.md)): a corvette is **out** once it is
`MISSION_KILLED` (no weapon it fielded can fire or be powered to: its turret destroyed, or its charge
spent and no network powering it for a second) or `DESTROYED` (every core gone), and back in if that
changes. The battle ends in **victory** when no corvette is in the fight. It ends in **defeat** when
the Endeavour is `DESTROYED`, or `MISSION_KILLED` for longer than ADR-0120's 60 s repair window: repair
her inside it and she fights on. After fifteen minutes it is called **undecided**. Every one of those
is read from committed state, and each beat names the cause.

**Letting her fight on her own.** After `fleet start`, press **ENGAGE ALL** on her Tactical console (or
`/voidcraftdev engage <her id> on` with nobody at her Helm or Tactical): her automation
([ADR-0087](decisions/0087-engage-all-ship-automation.md)) takes both consoles, sets point defense to AUTO,
designates the best-scored corvette that has fired on her, flies the Helm's autopilot to hold her
weapons' best side on it, and fires until her sensors no longer hold it, then takes the next.
`/voidcraftdev inspect combat <her id>` shows its target, score, doctrine and every decision. It fights a
corvette until the corvette is **gone from her sensors**, not merely out: a corvette whose turret is
destroyed but whose hull remains stays its target. Any control pressed at Tactical, sitting down at the
Helm, All Stop or DISENGAGE hands her back.

### Fighting from the USS Cosco

`/voidcraftdev scenario fleet` asks which ship you command, the *Endeavour* first. Pick the USS Cosco,
or name her with `/voidcraftdev scenario fleet ship cosco [count]`, and the fleet is fought from her. The
USS Tempest is chosen the same way (`fleet ship tempest [count]`) and fights exactly as the Cosco does, on her own
plan and arena; her numbers are in [`uss-tempest.md`](uss-tempest.md):

- **Her build.** She is built exactly as `scenario sandbox` builds her: planned, streamed, settled, her
  interior doors opened and her two buses split. It takes minutes, not seconds (see
  [`uss-cosco.md`](uss-cosco.md)). Live, with eight corvettes, setup took about three minutes, and the eight
  corvettes about ten seconds of it.
  - She is held still while her blocks stream in, and let go once she is whole
    ([ADR-0097](decisions/0097-capital-fleet-arenas-hold-their-ground-and-their-ship.md) D1). Half built on her
    drydock, she could tip.
- **Where the corvettes stand.** They take the same stations in the same order, but each is laid on
  the point of her skin that reaches farthest toward it: her bow rim for Corvette 1, her starboard bow
  rim for Corvette 2, and so on. Each stands on a pad of its own in the air, level with that point,
  because her rim is far above the arena floor. A point too high to lay a plate level with, under the world's
  build limit, is passed over for the next one on that side (ADR-0097 D2). The server log says where each
  corvette went (`Corvette N laid at …`).
- **What stays loaded.** Once every corvette stands, only the ground the ships stand on is kept force-loaded:
  her pad and pylons and the corvettes' pads, 226 chunks instead of the arena's 2,436 (ADR-0097 D3).
  `-Dvoidcraft.scenario.keepWholeArena=true` keeps the whole arena loaded, as before.
- **Staged.** You are put at her main bridge's Tactical console. Its Banks page fires every phaser bank
  that bears, so you do not have to turn her to answer a corvette on her beam.
- **Shields.** Her charge wait allows three minutes rather than one: each of her faces holds four or
  more capital emitters.

`FleetCoscoIntegrationTest` (in `./gradlew capitalScenarioTest`) stages two corvettes on her and starts
the battle. It checks that Corvette 1 is ahead of her bow and up at her rim, that Corvette 2 is off her
starboard side, and that the player is on her bridge. It then checks that their fire reaches her
shields, and that stopping deletes all three ships.

`FleetScenarioIntegrationTest` fights `fleet 3` on every build. It checks all three are built and
crewed, that their fire reaches her shields, and that a player at her Tactical console puts
Corvette 1 out while the other two keep fighting. It also checks that stopping gives everything
back, that `fleet 9` is refused, and that `sandbox 2` is refused.

## Hangar — the Tender

`/voidcraftdev scenario hangar` builds the *Tender*, a small carrier with no engines, on packed ice
with aprons astern and to starboard. She carries a **shuttle** docked in a bay open astern and an
**escape pod** docked behind a closed two-leaf hatch, each with a Hangar Console beside it. Nothing
fires and nobody is seated; the arena is not guarded.

From the shuttle bay's console, **Launch** builds the shuttle about 10 m astern of the bay,
**Launch & Board** also puts you at her Helm, and **Recover** stows her again once you have flown her
back in, stopped and left her Helm. From the pod bay's console, **Launch Pod** sends the pod out once
its hatch is open (`/voidcraftdev door <carrier> <door> open`; chat gives the ids). A docked craft is
an inert shell of blocks in her carrier, because Valkyrien Skies 2.4.11 cannot carry one ship inside
another. A launch builds her fresh as a ship of her own. `/voidcraftdev hangar status` lists the bays.
`scenario stop` deletes every craft out, then the Tender.

The shuttle bay also has a capital tractor emitter, with a Tactical console beside it: its **Dock**
key leads a launched shuttle back to her dock cell, lifted over the bay's lip and turned to the bay,
and holds her there `DOCKED` for Recover ([ADR-0081](decisions/0081-tractor-classes-tow-and-dock.md)
D3). `scenario capture` plays it.

The player guide is [`hangars-and-shuttles.md`](hangars-and-shuttles.md) and the design is
[ADR-0076](decisions/0076-hangars-shuttles-and-escape-pods.md). `HangarServiceTest` builds her,
launches and recovers both craft, docks the shuttle on the bay's beam and refuses every precondition by
name on every build.

## Warp — the Endeavour goes to warp

`/voidcraftdev scenario warp` is for seeing the warp drive, not for fighting. It builds the Endeavour in the space
dimension, puts you on her bridge, confirms a route and charges her; she comes about onto her lane while she charges.
When she is ready she goes by herself, once; press = to watch from outside (0 and - change the angle), or fly out.
`/voidcraftdev scenario warp watch` puts you off her side instead, and takes you to where she arrives. One start is one
jump: once she has arrived, or the warp is called off (it stays off), or her drive has refused one order ten times, she is
yours and chat tells you how to go again. Unlike the other scenarios this one moves you; `stop` puts you back. See
[`warp.md`](warp.md). `scenario transwarp` and `scenario transwarp watch` are the same trip by transwarp: space cracks
open ahead of her and pulls her in; `scenario riptide` and `scenario riptide watch` by Riptide. She is built at
x = 600, z = 40,000 in space, or, when a ship is parked there (one you spawned beside her, say), at the first clear one
of eight places round it, 192 blocks apart; your ship is never moved or deleted. Only when all nine are taken does the
start fail, naming what is in the way and, for a spawned ship, the `/voidcraftdev ship despawn <n>` that clears it.

A number after the name, 1 to 7, sends that many ships together, yours included: `scenario warp 5`,
`scenario transwarp watch 7` or `scenario riptide 3 watch`. No number is one ship, exactly as above; 0, or 8 and more,
is refused before anything is built. The others are Endeavours named B to G, built one after another in an arrowhead
ahead of yours, so that from her bridge they are ahead, left and right: each rank is 90 m further out, 60 m further
ahead, and 12 m up (ranks 1 and 3) or down (rank 2). The places are laid out along the lane, so the arrowhead holds once
every ship has turned onto it, and no two touch while they turn. They charge together, and none engages until every
ship that can still go is READY; then all engage on the same tick. A ship whose drive gives up or is called off does not
hold the rest, and one still not ready half a minute after the first is stood down and named in chat. Chat has one set
of lines for the group. They come out at the far end in the same formation. With `watch` you are put back on the lane
far enough to see every ship in a 70 degree view, as they leave and as they arrive. `stop` takes every ship away.
Valkyrien Skies sends a client only the ships within its `shipLoadDistance` (128 m by default): without raising it,
from her bridge you see the first rank only, and the watcher's eye, which stands several hundred metres off, sees none.

## Swivel — an Endeavour whose engines turn

`/voidcraftdev scenario swivel` builds two Endeavours side by side in open space and seats you in the first. Hers are
prototype swivel engines ([ADR-0197](decisions/0197-a-prototype-swivel-engine.md)): each nozzle turns to where the push
is needed, so she goes where she points and stops when told. The other is the ordinary Endeavour, with a chair.
`/voidcraftdev scenario swivel swap` moves you to the other ship and back, from the seat. `scenario swivel stop` takes
both away and puts you back.

The mouse points her nose; W and S ahead and astern, A and D sideways, Space and C up and down, Q and E roll, Left Ctrl
held stops her. V looks at her from behind, and Left Alt held looks round her, which is how to see the nozzles turn. Each
swivel engine is twice a main engine's thrust for twice its power, so some of her speed is plain thrust. Shoot engines
off and she flies worse.

## What you see

You are switched to Creative where you stand — never moved, never spectator — so you can fly freely
and watch both ships from any angle you like; you take no fall, explosion or combat damage while a
scenario is loose in the world. Nothing about you is used by the fight: you are never seated at a
console and never a target. While a scripted fight's arena stands (every scenario but `sandbox`),
you cannot break or place a block, or open a console, anywhere inside it — a best-effort guard against bumping the scenario's own ships and
consoles by accident, not a precise per-ship check, so it also covers the ice pads and bare ground
inside the arena's footprint. Everything outside that footprint works normally. Progress arrives as
chat lines tagged with the scenario, one per event that matters — a shield collapsing, a conduit
destroyed, an alert raised or cleared, a repair finished — never one per tick.

A scripted camera director exists in the code (`ScenarioBuild.watch`/`watchRunning`,
`CombatSteps.cut`) and still works if something calls it directly, but none of the three shipped
scenarios do; it is not wired to any command.

## Watching it in slow motion

`/voidcraftdev timescale 0.25` before the scenario command runs every Voidcraft system — the crews'
presses, weapons, torpedoes, shields, damage, power, repairs, alerts — at a quarter speed while you
move and chat normally; torpedoes are drawn in slow motion too. `/voidcraftdev timescale 1` puts it
back without a restart. Ship *motion* under Valkyrien Skies is not slowed, so the helm burn can
overshoot a little and the fight can take a different number of volleys to the same outcome. See [`dev-commands.md`](dev-commands.md) ("Slow motion").

## Where it builds, and if it will not

The arena is tried in front of you, then to your left, your right and behind you, each with its
nearest edge about 24 m away. Each candidate is force-loaded and judged only once every chunk under
it has loaded (on a fresh world that means generating them, which is the slow part of starting);
a chunk that is not loaded is never guessed at. A candidate is refused, with the reason, when it
touches Valkyrien Skies shipyard space, would reach the build limit, has no ground under it, or has
something in it a heightmap cannot see — an entity, or anybody's ship — which the refusal names.
Dimensions with a roof (the Nether) are refused outright. The pads go one block above the highest
block anywhere in the footprint, so nothing you built is ever replaced, but the arena needs about
231 × 115 blocks (231 × 161 for the ambush) of open sky.

If no candidate is safe, the run reports `FAILED at step survey: no safe arena near you: ...` a few
moments after it starts, with one reason per direction; nothing was built, so it frees itself and
the next command can start at once. Other refusals are immediate:

- **another scenario holds the battlefield** — `stop` it first.
- **from the console** — the console has no position; give one: `scenario dogfight 0 -60 0`.

If a step waits too long, the run fails with that step's own diagnosis (for example the array's
served watts, or the lock's state and cause) and leaves the battlefield standing for inspection.

Things worth knowing before you type it in a world you care about:

- The pads are packed ice, which is opaque: while a battlefield stands, the ground under it is
  dark. A pad can float well above a base when the footprint has something tall in it.
- A dogfight holds about 130 chunks force-loaded for the arena and 49 for each ship's shipyard; an
  ambush about 340 in all. They are released on `stop`. `forceload query` lists them. A fleet, and the Cosco
  sandbox, hold the whole arena only while they build: once every ship stands they keep only the ground under
  the ships (ADR-0097 D3).
- You stay in Creative and are never moved for the whole run; the arena stays guarded against your
  own accidental block edits and console use until you `stop`.
- If you disconnect while a scenario has you secured, your game mode is put back before the server
  saves you. If you were offline when someone else stopped the scenario, you are put back when you
  rejoin.
- A server crash mid-scenario cannot run the cleanup. Afterwards, the ships are the ones whose slug
  starts `voidcraft-scenario-` (`/vs delete @v[slug=...]`), `forceload query` shows the forced
  chunks, and the observer may need `/gamemode`.

## What is real, and what is substituted

| Real — the production path | Substituted — dev-only, and why |
|---|---|
| Every button press: `StationGateway` sessions, control leases, `CommandEnvelope`s, the station bus drain, the shipped handlers | Crew are sessions opened with `StationAccessMode.SERVER`, which waives only the proximity check a body-less seat cannot answer. They are **not NPCs** |
| Helm maneuvers through `HelmManeuvers`, `FlightController`, `ControlAllocator`, P10 thrust on the Valkyrien Skies body | — |
| Contacts, deepening and aging from the sensor sweep and knowledge ledger; locks from the lock registry; designations from Next Target | — |
| Beams, torpedoes, magazines, arming, guidance, shield absorption and collapse, damage commit, conduit and component loss, power topology, decompression, alerts | — |
| Repairs through `RepairSystem`: its work orders, hazard gate, durations, revision-fenced commit and material consume/refund | The damage controller has no body, so `ScenarioCrewRoster` admits scenario crew without holding the recipe's tool (of any kind), without the reach check and without a player's permission level, only for the ship they crew. Their material comes from a locker the script restocks before every order, so material is never the constraint it is for a player |
| Discovery authors every component from placed blocks | Hull blocks are committed with `ShipBlockPort.commit` (the path `fixture cascade` uses), not placed by a player |
| The damage protection policy judges every hit | Scenario ships are claimed in memory (`ScopedDamageClaims`) for the run instead of in the operator's `damage-claims.txt`, which a scenario must not rewrite; the file still speaks first and a scoped claim never covers a ship the file names |
| The warp cores' own thermal model | The engineer caps each core at 450 W through the Engineering station, because a placed standard core cannot shed its declared 1024 W (#241). `fleet`'s corvettes are the exception: their cores are light-class, coolable at their whole 384 W (Issue #271), and run uncapped |
| — | Ships are created with the Valkyrien Skies assembler item on a stone plate and deleted with `vs delete` by slug, because 2.4.11 publishes no creation or deletion API. Ships are placed once when they are created and never moved by the scenario afterwards |
| — | You stay in Creative where you already are; nothing about you is used by the fight |
| — | Damage claims let each side's gunners hit only the other side's ships, never their own side's; in `sandbox`, only you may damage either ship |
| The airlock cycle, its pump, pressure interlock and doors (`AirlockSystem`) | In `sandbox`, the scenario requests the cycle when you walk up to the lock, as a door sensor would, because a pressure door has no handle; it reads where you stand and never moves you |
| — | `shield-stress` gunboats and the `sandbox` drone are hulls built for the test (a stone-cored, belt-armoured target), not ships a player designed |
| A launched shuttle or pod: discovery authors every system from her blocks, her reactor feeds them, her Helm, engines, airlock and doors are the production ones | In `hangar`, a docked craft is an inert shell of blocks in the carrier, and a launch builds her as a new ship with the assembler item (a recovery deletes her with `vs delete`), because 2.4.11 cannot carry one ship inside another. Her damage is not carried to the next launch. The service cycles her rear airlock for the players who used her bay's console as they walk up to it, as a door sensor would |
| The corvettes' shots, shields and power, and when one is out of the fight (its turret destroyed or starved) | In `fleet`, the corvettes' gunners are scripted seats pressing Fire in turn; they neither aim nor manoeuvre, because a fixed mount aims with its hull and a corvette has no helm. They are **not** enemy AI (#46, #47) |

## Second flight comparison

The original `halcyon-flight` remains available. `/voidcraftdev scenario halcyon-flight-2` adds six
more equal Halcyons: Spring Stick, Mouse Yoke, Banked Turns, Mouse Strafe, Flick Steps and Course Cast.
Use `/voidcraftdev scenario halcyon-flight-2 board 1` through `board 6`, then right-click the chair.
Hold Backslash to stand before switching; `... halcyon-flight-2 stop` cleans up the set. The scenario
manager runs one comparison at a time. [Exact behaviors and research](halcyon-flight-comparison-2.md).
These are experiments for the owner's playtest, not a replacement for normal Method #2.
