# Transporters

Status: **being implemented** (epic #569). Nothing in this guide is playable until the phase that delivers it has
merged; each section says which phase that is. The design is the
[master plan](superpowers/plans/2026-11-05-transporter-system-master-plan.md); the decisions are ADR-0152 to ADR-0157.

## What exists by phase

| Phase | Issue | Delivers | State |
|---|---|---|---|
| T0 | #570 | ADRs, decisions, threat model, this guide | this change |
| T1 | #571 | Pure model and math | in review |
| T2 | #572 | Core, pad, emitter, pattern buffer: blocks, binding, power, heat, looks (console to T3; ADR-0152 amendment 2); the holographic projector table (Amendment 16) | built; a degraded table's LOD floor outstanding |
| T3 | #573 | Same-ship transport, journal, console v1 and STANDBY, fit-outs of the Endeavour, Strake and Bastion (ADR-0152 Amendment 3; Engineering readout to T4) | built; live: `scripts/transporter-same-ship-smoke.sh` (one client, the Bastion's pad 1 to pad 4) and `scripts/transporter-crash-recovery-smoke.sh` (killed at all five journal fault points) pass |
| T4 | #574 | Ship-to-ship between moving ships, shield paths, windows, groups (ADR-0152 Amendment 4); window requests and policy, Tactical's WINDOWS page, the MSD badge, early close, Engineering's loads, distant destinations held loaded (Amendment 16) | built; live: the real-client tour and `scripts/transporter-ship-to-ship-smoke.sh` (dedicated server, two clients, a moving Strake) pass |
| T5 | #575 | Columns, particles, hide, first-person shimmer and flash, nine cues, all from server cycle events (ADR-0152 Amendment 5); the shader dissolve, ribbons, rings, anchor disc, looks, pooled particles, settings page, equipment animations and four more cues (Amendment 17) | built; real-client capture outstanding |
| T6 | #576 | Focused hologram view, in-world projection with per-observer entitlement, four-ship cache, rebindable keys (ADR-0152 Amendment 6); the plan's camera, pan, double-click focus, the contact ring, the list view (Amendment 16) | built; real-client captures (`verification/transporter-hologram/`) and the bystander's projection (the ship-to-ship smoke) pass; GPU budgets outstanding (#616) |
| T7 | #577 | Physical mode from the ship's own block textures, vanilla-shader path (Amendment 7); the shield-path line, scan sweep, scale bar, systems markers and the inhibitor's wall ripple (Amendment 18); hostile contacts drawn from server-built appearance shells with her attitude at DEEP and life signs on her (Amendment 19); the primary technique: greedy textured quads through the `transporter_hologram_physical` shader, baked ambient occlusion, model blocks, see-through and glow passes, rim, scanline and projector cone (Amendment 20) | built; friendly ships captured in a real client (`verification/transporter-hologram/`); hostile contacts at BETTER and DEEP outstanding |
| T8 | #578 | Landing-site catalog, coloured markers, transports to a marker, Cutaway decks (Amendment 7); the vacuum acknowledgement, the generators' room names, the room highlight (Amendment 16) | built; live smokes outstanding |
| T9 | #579 | Communicators, recall, remote beam-up with consent, emergency extraction (ADR-0152 Amendment 8); the console's CREW SIGNALS tab (Amendment 13); the overlay, the cell and its recharging, revocation, the EMERGENCY profile and a breached or burning room as an emergency (Amendment 15) | built; the transport beacon (Amendment 23, with T15) built; live: `scripts/transporter-recall-smoke.sh` (two clients: from open space onto a flying Endeavour, refused through the Strake's shields, home once they are down) passes |
| T10–T11 | #580–#581 | Life signs and crew counts by scan; boarding by the server's rules into known rooms; inhibitors; intruder alerts (Amendment 9); transporter scans, life-sign tracks, pattern locks, interior disclosure by visit and scan, the scrambler (Amendment 13); inhibitor classes, rooms and modes, `no_transport` and protected landings, the located intruder alert (Amendment 15) | built, with life-sign markers on a contact's hologram and the inhibitor's wall ripple (Amendments 18 and 19); live smokes outstanding |
| T12 | #582 | Involuntary transport and the brig receiver, off unless the server's rules turn it on (Amendments 10 and 14) | built; live two-client smoke run, 11 of 14 checks: the warning tone and the scrambler abort are not proven live ([record](../verification/transporter-involuntary/README.md)) |
| T13 | #583 | Lumen's transporter tools (Amendment 10); `transporter_targets` and `transporter_choose`, the console's own rows and keys (Amendment 25) | built; live eval order and lumen-live beat outstanding |
| T14 | #584 | Hardening (Amendment 11); request limits, a permissioned `inspect transporter`, transporter diagnostics (Amendment 16) | measured in process only; reference server and GPU outstanding |
| T15 | #585 | Space deployment for suited players: open space 4 to 12 m beside the hull, offered only in space and only to sealed suits (Amendment 21); stations and derelicts as destinations, held realized while chosen, their landing sites read from their blocks (Amendment 22); the transport beacon, on a ship or in the world (Amendment 23) | built; captures outstanding |
| T16 | #586 | Production gate (Amendment 11) | not met: live smokes and captures outstanding |
| T17 | #587 | Planets | not started; #39, #40 and #41, which it waited for, are done |
| T18 | #588 | Cargo and relays | future |

## The machinery (T2)

| Block | Classes | What it does now |
|---|---|---|
| `voidcraft:transporter_core` (`_light`, `_capital`, `_supercapital`, `_strategic`) | LIGHT to STRATEGIC, five | Owns an installation. Placed facing you; fed by conduit; draws 20 / 40 / 80 / 160 / 320 W idle |
| `voidcraft:transporter_pad` | one | A full block set into the deck; the passenger stands on it. Draws through its core |
| `voidcraft:transporter_emitter` | one | Hangs from the ceiling 3 to 6 blocks over a pad, lens down; collides only in its top 6 px |
| `voidcraft:pattern_buffer` (`_capital`, `_supercapital`, `_strategic`) | STANDARD to STRATEGIC, four | Fed by conduit; draws 30 / 60 / 120 / 240 W idle |

A core binds every pad, emitter and buffer within 8 / 12 / 16 / 20 / 24 blocks (by class) that no nearer core claims. While the
core is intact and served its idle watts the installation is IDLE and its blocks glow; a damaged part shows a red fault
glow; anything unbound, unpowered or broken is dark. `/voidcraftdev inspect transporter <ship>` lists each
installation ([`dev-commands.md`](dev-commands.md)). Nothing transports until T3.

## Beaming pad to pad (T3)

Stand on a pad. At the **Transporter Operations console** near the core (`voidcraft:transporter_console`), press
**FROM PAD** and **TO PAD** to choose where you leave from and arrive, **LOCK**, then **ENERGIZE**. The capacitor charges
from the ship's power while the lock holds; when it is full the 3-second sequence runs and you arrive on the other pad
at 1.6 s. Alone? **ENERGIZE SELF** gives you 5 seconds to step onto any pad of that transporter; the one you stand on
is where you leave from. **ABORT** works until the moment of transport. **STANDBY** switches the installation off. One
person a pad, and one transport at a time; a sequence that began, even if aborted, heats the core and starts its
cooldown.

Every refusal is named on the console: nobody on the pad (`NO_PASSENGER`), two on it (`PAD_OBSTRUCTED`), someone or
something on the destination (`DESTINATION_OCCUPIED`, `DESTINATION_UNSAFE`), power cut mid-sequence
(`POWER_INTERRUPTED`), the passenger stepping off (`ACTOR_INTERRUPTED`), the core still cooling (`COOLING_DOWN`), and
so on. Every transport is written to a journal under `<world>/voidcraft/transporter/journal/` before it may happen; a
crash never moves anyone again on reboot. `scripts/transporter-crash-recovery-smoke.sh` proves it on a dedicated
server, killed at each of the journal's five fault points (`verification/transporter-crash-recovery/`).

The Endeavours (one pad, beside her life support), the five Resolutions (two pads each),
the Strake (two pads in her main hall), the Bastion (four pads in
her D4 transporter room), the Horizon, the Thessaly, the Concordance (two transporter rooms) and the Aeternum (six) are
built with one. A ship built earlier can be fitted with
`/voidcraftdev transporter <ship> refit <class> <ox> <oy> <oz>` ([`dev-commands.md`](dev-commands.md)).

## Beaming to another ship (T4)

The console's **SHIPS** tab lists your own ship and then every ship your ship's sensors hold, nearest first, by
bearing and distance as Tactical shows them: a ship your sensors have not found is not listed, whatever is out there.
At a plain detection only a bearing sector and a range band are known, so that is what the row shows. Click a ship to
choose her; **TO SHIP** steps through the ones you can choose. A ship you cannot choose is listed greyed with the reason
underneath: out of reach (the farthest a lock is stable: about 180 m LIGHT, 725 m STANDARD, 2,900 m CAPITAL, a little
more with a pattern buffer), hostile without the boarding rules, only a stale memory, or not yet surveyed for a landing.
A friendly ship needs no transporter of her own: with no pad you land at one of her landing sites, and you can pick
another on the hologram. A site has no emitter over it, so its lock is stable only closer in: about 124 m LIGHT, 500 m
STANDARD and 1,990 m CAPITAL (145, 580 and 2,315 m with a pattern buffer). Further out the lock stays short of 75%, and
the console says so under the meter: close the range, or land on a pad. Both ships may be
moving and turning: you arrive on the pad or site you chose, in that ship's own frame, moving with her deck. Everyone standing on one of your installation's pads
goes together, one to a pad, landing on the target's pads in turn; a group, or a target beyond half your range, needs a
pattern buffer. A raised shield face the beam would cross blocks it: yours on the way out, theirs on the way in, or a
third ship's in between. Tactical can open a **transport window**, one face stood down for up to 10 seconds: a real
hole for fire, but still closed to anyone's transport but a friend's.

When your beam is blocked, **REQUEST WINDOW** on the console asks the ship whose face is in the way. Outside a match
her policy opens it at once; during one, the request waits up to 10 seconds on her Tactical console's **WINDOWS** page
for APPROVE or DENY (her **AUTO** key changes the policy). A window opened for your transport closes as soon as your
transport is over. The Captain's display marks each open window, and Engineering lists every transporter's load and
can stand them all by. While you are locked on a distant ship, the server keeps the world round your landing loaded.

## What a transport looks and sounds like (T5)

Everything you see and hear follows what the server decided, sent on `voidcraft:transporter_cycle` to every player
within 64 m of either pad: START when ENERGIZE is accepted, an UPDATE every 2 ticks (so a player arriving late, or a
lagging client, picks the sequence up at the right tick), COMMIT the tick the passenger moves, then COMPLETE or ABORT.
A light column rises on the source pad and fades as you go; a fainter one waits on the destination and brightens when
you arrive, and both follow their decks if the ships move. The passenger is not drawn for the two ticks either side of
the move. In first person the passenger sees a shimmer close in at the edges and a short white flash at the transfer
(at most 150 ms). **Reduce motion** removes the shimmer and thins the particles; **reduce flashes** removes the flash.

| Cue | Heard |
|---|---|
| `transporter_console_activate` | the console opens |
| `transporter_target_select` | a pad or ship is chosen |
| `transporter_lock_acquired` | the lock holds |
| `transporter_energize` | ENERGIZE is accepted |
| `transporter_dematerialize` | the column takes the passenger (tick 16) |
| `transporter_transfer` | the move (tick 32) |
| `transporter_materialize` | the arrival (tick 33) |
| `transporter_complete` | the column settles (tick 50) |
| `transporter_abort` | a cancel before the move |

Since Amendment 17 the passenger dissolves through a shader, pads, emitters and cores animate, the charge, core-hum and
sensor-scan loops and the equipment-failure cue play. The client's Transporter settings page, in the Voidcraft menu, sets
their intensity (Full, Reduced or Minimal), reduced flashes and motion, particle density, the first-person effect and
colour-safe colours.

Since Amendment 29 (#1114) the beam is drawn as a volume of light that lights the room, takes the body apart and builds
it again; where that cannot be drawn (under a shader pack, or once one of its shaders failed) the plain column, ribbons,
rings and motes above are drawn instead. Either way:

- **It stands on the deck.** A pad on a ship is placed where her hull is drawn this frame, and the beam rises along her
  own up, so it stays on a tilted or turning deck and does not step along a moving one. A pad in the open world stands
  upright where the server said. A ship you cannot see (a cloaked one) shows no beam.
- **It reaches what is over it.** Each beam knows its headroom: the lens of an emitter hanging facing down over the pad,
  otherwise the first block with collision overhead, otherwise 7 m of open air. An emitter whose lens a beam starts at
  knows it, so it can light up with it.
- **It never runs ahead of the server.** If the server is slow to report the move, or the game is paused, the beam holds
  at the moment before it, with the passenger between the two places and drawn in neither, and goes on when the server
  reports it. A player who arrives after the move sees the arrival, not a passenger held at the pad, and hears only what
  is still to come, never a dematerialize or materialize that was already over.
- **An abort only fades.** A cancelled transport's column, ring, ribbons and the passenger's body go back from where
  they were to nothing (the body to solid) over 12 ticks, never brighter than they were at the cut. A new ENERGIZE on
  the same pad starts its own beam beside the fading one, and both light the body.
- **The nearest beams are drawn.** At most 24 beams are drawn at once, the 24 nearest you, so on a big transport the
  pads beside you keep theirs.
- **You are told only your end.** A player near one pad is never sent where the other end is, nor which ship it is on.

## The hologram and landing markers (T6 to T8)

The console's middle panel is a hologram of the ship it is aimed at: your own, or the friendly ship you chose with TO
SHIP. Drag to turn it and scroll to zoom. **1** shows her as she looks (Physical, her blocks' own textures), **2** the
cyan schematic with her shield faces (Technical), **3** one deck cut open (Cutaway), stepped with **[** and **]** (or
**Page Up** and **Page Down**); **R** (or **Home**) resets the view. Right-drag pans; the arrows and **+** and **-** turn
and zoom from the keyboard. Double-click the hull to centre and zoom on that point, or empty space to see the whole
ship again. Click the hull to highlight a room and list its markers. **V** (or the LIST tab) shows everything as text
rows instead of the hologram. Your sensors' contacts ring your own ship at their bearings. Everyone near the console
sees the same hologram floating over it, turning as you turn it, unless they are not crew or allies, who see only your
own ship as a still schematic.

Physical mode draws her blocks' own textures, with runs of one block merged so even a large hull stays cheap, model
blocks such as consoles and slopes in their real shapes, the shading of corners and edges, windows you can see through,
and light strips that glow in the console's own view. A cyan rim, a scanline climbing the hull every four seconds and,
over the console, a soft cone of light mark it as a projection. The scanline stops under reduced motion. Under Fast
graphics the hull is drawn coarser, with solid windows and no glow. With an Iris shader pack in use, or if the shader
cannot load, she is drawn the simpler way: one square per block face, still in her own textures.

A **holographic projector table** within 8 blocks of the console, with three clear cells above it, draws that hologram
larger over itself while it is powered (40 W standard, 90 W capital, which is also taller); the console then shows only a
status ring. Unpowered, the console draws it again.

Besides pads, every room has up to eight **landing markers** where a person fits: green (it could beam now), amber (it
would, but at the edge of range, the ship is turning, or the room is open to vacuum), red (blocked: occupied,
obstructed, no floor, a shield in the way), grey (out of reach, or the transporter cannot beam). A vacuum marker is
offered only after **ACK VACUUM**, for one transport, and only passengers in sealed suits go. A room's markers carry its
name where the ship's builder named it (the Strake's MAIN HALL, the Bastion's D1 to D6), else DECK n, COMPARTMENT k. Each is also a shape (filled circle,
triangle, cross, hollow circle) and listed with its room and reason. Click one, or press **Tab**, to choose it; then
LOCK and **Shift+E** to energize. One passenger goes to a marker, from the chosen pad. A marker is checked again the
moment you energize and the moment you go, so something put there after it turned green stops the transport.

## Beaming into open space (T15)

In space, a Transporter console can put the people standing on its pads into open space beside the ship: for a walk
along the hull, a repair outside, or a crossing to a nearby wreck in a suit. The **SPACE** row under the pads shows
whether it may:

- **[DEPLOY INTO OPEN SPACE]**: everyone on the pads wears a sealed suit and helmet. Click it, then LOCK and ENERGIZE
  as for any transport.
- **SPACE: SUIT REQUIRED** (amber): someone on the pads is not sealed in. Nobody goes until they are.
- **SPACE: nobody on the pads**, or **no open space beside her**: there is nobody to send, or no clear place 4 to 12 m
  outside her hull on any side.

The passengers arrive side by side, 2 m apart, 4 to 12 m outside her hull. The side closest to the pads is tried
first, then the others, then above and below her. They arrive moving with her, so a ship under way does not leave
them behind. The suits, the open space, and her own shields are checked again at the moment of transport, so someone
who takes off their helmet while the beam charges stays aboard. The row is not shown outside space, where open space
beside her would be a fall. Come back with your communicator's recall, or ask the console for a remote beam-up.

## Beaming to a station (T15)

In space, the console's **STATIONS** tab lists the stations and derelicts within your transporter's reach, with how far
each is and whether it is **READY** (built and loaded). Click one to choose it. A station far from anyone may not be
built yet: choosing it builds it (REALIZING), and its landing sites appear once it stands. Each site is a place to stand,
shown with its offset from the station's centre and coloured as on a ship. Red is blocked or occupied. Amber is vacuum,
which a station in space always is: press **ACK VACUUM** and wear a sealed suit and helmet. Choose a site, then LOCK
and ENERGIZE. One person goes, from the chosen pad. Come back with your communicator's recall, or ask the console for
a remote beam-up.

## Transport beacons (T9 and T15)

Craft a **transport beacon** (a lightning rod over copper, redstone and copper, on two iron ingots) and place it where
someone should be beamed to or from. It needs the two cells over it free: that is where its person stands.

- **On a ship** it is one of her components and one of her landing sites. It charges its own cell from her power,
  20 W while it is below full, so wire it to a conduit.
- **Anywhere else** it is a world beacon. It belongs to the ship its placer crews and is offered to her and her
  friends' consoles, never to a hostile's. Placed by someone who crews no ship, it is offered to whichever ship its
  placer crews. A world beacon runs on its cell for about ten minutes: it shows LOW CELL (amber) in its last two minutes, then
  OFFLINE (grey), and nothing recharges it. Pick it up and the item keeps what is left of its cell; a ship's beacon is
  where it fills again.

On the Transporter console, the **BEACONS** tab lists the beacons offered to you, nearest first, with their cell and
state. Click one to choose it as the destination, then LOCK and ENERGIZE: one person goes, from the chosen pad, to the
cell over it. A beacon on a ship is landed on under her rules, and a world beacon under a station's (clear cells, ACK
VACUUM and a sealed suit in space). **EXTRACT** beams up the one person standing on the beacon onto a free pad, if they
crew this ship or the beacon's owner; nobody is asked. A stranger or a hostile standing on it is never taken. Both need
a **pattern buffer** in the installation. A beacon that has run dry or been broken is refused as BEACON OFFLINE.

## Getting back to your ship (T9)

Craft a **communicator** (a copper ingot over three iron ingots round a redstone dust) and right-click a transporter
core of your ship with it: it is paired. The server checks that the block is a core of an active ship, that your eye
is within ordinary reach of that core's world position (the ship's frame, not the shipyard cell), and that the ship
carrying you is that ship. It does not wait for rooms to be classified. A click that names some other block, or a core
you are not standing at, is refused with the reason. Use it and its **overlay** opens: the ship it is paired with, a status line
(how far you are, how many of her pads are free and whether the path is clear, or what would refuse you), its cell, and
RECALL, DISTRESS, CANCEL, your two consents and UNPAIR. RECALL beams you home onto the first free pad; hold still for the
three seconds the beam takes. DISTRESS tells your crew that for a minute they may extract you without asking. The
**Communicator: recall** key (unbound until you choose one in Controls) recalls without opening the overlay. If an
operator asks to beam you up, you are asked in chat; click ACCEPT or DENY within ten seconds. Shields in the way, an
inhibitor, a full ship, being out of range or moving off stop it, and you are told why.

Its **cell** holds 20 recalls: each recall or distress call you send spends one, and an operator can beam you up only
while you carry it with charge, because the beam locks on its signal. Put it in a ship's armory rack to recharge it, a
recall a second while the ship powers the rack, or sneak and right-click a powered Transporter console with it to fill
it at once. A **breached or burning room** you stand in counts as an emergency, as low health, low suit oxygen and a
distress call do. An emergency extraction may energize on an **unstable** lock (D-14) and so reaches as far as the
core's nominal range; an ordinary recall needs a stable lock.

The Transporter console's CREW SIGNALS tab **revokes** a crew member's communicator (REVOKE), a holder can **unpair**
their own, and leaving the ship's crew or match side revokes it within a second.

## Boarding, inhibitors and life signs (T10 and T11)

A science scan now tells whether anyone is aboard a contact, and a deep scan how many, and roughly where (fore,
middle or aft, high or low). Whether you may beam onto a ship that is not friendly is the server's rule
(`config/voidcraft-transporter.properties`: `boarding` and `boarding.match`, each `OFF`, `OPPOSING_SIDES` or `ON`).
Even then you may only land in a room your side knows: one open to space through a breach, one a crew member of your
side has stood in while she was this ship, or one a held transporter scan has reached.

### Inhibitors (plan section 5.8, ADR-0152 Amendment 15)

A **transport inhibitor** is a wall-mounted box in five classes. It protects the room its front looks into and, by
the ship's compartment topology, the rooms beyond it: none for a LIGHT one, one for a STANDARD, two for a CAPITAL,
three for a SUPERCAPITAL, four for a STRATEGIC. It never covers a sphere and never open deck: a point in no room is
covered by nothing. It draws 60, 150, 400, 800 or 1,600 W while on. Its mode is set from the Transporter console's INHIBITORS tab, the Defense console's TRANSPORT INHIBITORS strip or
Damage Control's, each press stepping OFF, HOSTILE ONLY and LOCKDOWN:

- **HOSTILE ONLY** (the default): a transport by a ship that is not friendly cannot land in or leave the rooms it
  covers.
- **LOCKDOWN**: no transport in or out, the ship's own included.
- **OFF**: it draws nothing and refuses nothing.

The same check decides a landing marker's colour, ENERGIZE and the commit, so a marker is never green inside a
protected room. An inhibitor that was on and stops working (unserved, inoperative, destroyed) raises TRANSPORT
INHIBITOR OFFLINE for her crew. Its mode is kept on the component and survives a restart. A refusal plays the
`inhibitor_blocked` cue to the operator.

### Where a boarder may never land (plan section 11.2)

Even in a room the boarders know: a room holding a reactor core is `no_transport`
(`boarding.no_transport_reactor_rooms`, on by default, D-12), and during a LIVE match nobody beams within 2 cells of
one of her stations, where her crew are put back aboard when they respawn. Such a marker shows red, "forbidden to
boarders". When boarders arrive, her crew hear the `intruder_alert` and are told INTRUDER ALERT with the cell they
arrived in, if a working inhibitor in that room or a working sensor array of hers saw it; otherwise UNAUTHORIZED
TRANSPORT SIGNATURE, with no place.

### Life signs (ADR-0155)

At the transporter console, **SCAN** chooses the next ship your ship's sensors hold at a deep scan, within your core's
range; press it past the last to stop. The LIFE SIGNS tab shows the scan: `HOLDING` for its first three seconds, then
`TRACKING`. Each person aboard in a room your side knows is a **life sign**, measured twice a second on a two-block
grid and shown with how old the measurement is. You see a name only for your own side or an ally, or for someone
carrying a communicator paired with your side; everyone else is `LIFE SIGN n`. Held ten seconds, a scan also makes
known the rooms within 6, 10 or 16 blocks (light, standard or capital core) of the hull face it looks at, unless a
polarized hull section covers them.

A track is lost, and freezes grey where it was last measured (it never follows the person), when they leave a known
room, when an inhibitor covers them, when a polarized hull section is over them, when one of her raised shield
regions lies between your core and them (`A raised shield hides some of them`), or when your sensors are jammed at
MODERATE or worse (`JAMMED`; LIGHT jamming halves the update rate).

Click a life sign, or press **PATTERN**, to hold a **pattern lock** on it: after two seconds on a current track at a
stable quality it is a level-4 lock, which an involuntary transport needs (T12). It moves nobody by itself.

### The personal scrambler

A belt-clip disc with a crystal core (`voidcraft:personal_scrambler`, crafted from four iron ingots around an
amethyst shard over redstone). Use it to turn it on; it works only from your **off-hand**, runs ten minutes on its
cell and crackles faintly while on. Any pattern lock on you by a ship that is not your own is weakened to 0.4 of its
quality, which keeps it from ever being stable. It makes you easier to find, not harder: a deep scan tracks you even
under a polarized hull section, and your track is marked `SCRAMBLER`.

### Involuntary transport and the brig (ADR-0156 D5)

Off unless the server's operator turns it on: `involuntary=true` in `config/voidcraft-transporter.properties` (outside a
match) and `involuntary.match=true` (during one); `involuntary.warning_ticks` sets the warning, 64 by default and never
under 48; `involuntary.vacuum=true` lets someone without a sealed suit be put in open space.

When it is on, the **Captain** presses AUTHORIZE INVOLUNTARY TRANSPORT on the Captain's console: for the next 60 s the
ship's transporters may use it. At the transporter console, hold a level-4 pattern lock on a life sign, then press
**TO BRIG** (a free, powered **brig receiver** of the installation) or **TO SPACE** (8 to 16 m outside your hull, only
for someone in a sealed suit and helmet). It also needs a pattern buffer, the person within half the core's range, every
shield region between you and them down (and between them and the brig), and no inhibitor over them; each refusal is
named. The installation charges, and then the person is **warned**: a red banner counts down on their screen, a pulsing
tone sounds at them, they shimmer, and their ship's crew see HOSTILE TRANSPORTER LOCK. They have the warning's time to
step into an inhibited room, switch on a scrambler, have their ship raise the region, jam you or get out of range: any of
these stops it before anyone moves. Each attempt costs twice the energy and heat, a 30 s cooldown, and makes the person
immune for 60 s; a ship may try three times a minute.

On a brig receiver the prisoner is caged in a translucent amber field for 60 s. The cage drops sooner if the receiver
loses power or is broken, or when the console's RELEASE is pressed. The transporter never hurts anyone: what happens
after an arrival in open space is the suit's and gravity's.

### CREW SIGNALS

The console's CREW SIGNALS tab lists every crew member carrying a communicator paired with this ship: their range,
`S` for standing consent and `E` for emergency consent, `EMERGENCY` when an emergency holds for them, and why a
beam-up would be refused now (out of range, a raised shield on the way, not in this dimension, offline). **BEAM UP**
asks them (or beams them at once with standing consent); **EXTRACT** is the emergency extraction, which needs their
emergency consent and an emergency. A **transporter
inhibitor**, powered, turns hostile beams away from everything within 8 m of it, both into that space and out of it.
When a hostile transport lands aboard, the ship's crew see an **INTRUDER ALERT**.

## Decisions (plan section 26), as approved on 2026-11-05

The owner approved implementation with every decision at its recommended default.

| ID | Decision | Adopted | Record |
|---|---|---|---|
| D-01 | Scope, phases, milestones | As planned | ADR-0152 |
| D-02 | Bastion redundancy | One installation with two pattern buffers; a second room later | ADR-0157 |
| D-03 | Contact fidelity in Physical mode | Appearance shell ≤ 64 cells at BETTER, ≤ 256 cells with material ids at DEEP | ADR-0154 |
| D-04 | Contact orientation | Disclosed at DEEP while a lock is held | ADR-0154 |
| D-05 | "Allied" | `TransportAffiliation` only | ADR-0152 |
| D-06 | Enemy at your projection | Own ship, Technical, no markers | ADR-0154 |
| D-07 | Friendly shield windows | Per-region window approved by Tactical; per-ship auto-approve toggle, ON in the sandbox, OFF in matches | ADR-0156 |
| D-08 | Personnel sensing thresholds | As proposed, tuned in playtest | ADR-0155 |
| D-09 | Emergency consent for own crew | ON | ADR-0152 D9 |
| D-10 | Identifying hostile individuals | Never in v1 | ADR-0155 |
| D-11 | Involuntary transport | Built, off by default, forced off in the Fleet Battle alpha | ADR-0156 |
| D-12 | Boarding defaults | Sandbox `ON`, Fleet Battle `OFF`, otherwise `OPPOSING_SIDES`; reactor rooms `no_transport` | ADR-0156 |
| D-13 | Involuntary parameters | Warning 64 ticks (floor 48), Captain authorization, 60 s immunity, 60 s brig, vacuum off | ADR-0156 |
| D-14 | Lock thresholds | 0.75 stable, 0.60 refuse | ADR-0156 |
| D-15 | Damage during a charge | No abort; death aborts | ADR-0156 |
| D-16 | Recovery policy | Never replay; measure a targeted player save | ADR-0153 |
| D-17 | Power and heat values | As proposed, no reactor-coolant coupling in v1 | ADR-0152 D9 |
| D-18 | Transport out of one's own cloak | Refused in v1 | ADR-0156 |
| D-19 | Texture density | 32 × 32 | ADR-0152 D9 |
| D-20 | Survival recipes for ship blocks | Creative-only | ADR-0157 |
| D-21 | Off-ship installations and beacons | Beacons yes; installations on ships only | ADR-0152 D9 |
| D-22 | Scrambler slot | Off-hand | ADR-0156 |
| D-23 | Cross-dimension before planets | None before T17 | ADR-0152 D9 |
| D-24 | Conn holds `TRANSPORTER` | Granted | ADR-0156 |

## Threat model

| Threat | Mitigation | Phase |
|---|---|---|
| A client forges a destination, lock, shield state or allegiance | Requests carry server-issued tokens only; every check is re-run in P7 from authoritative state | T3 |
| Replay of an old request or operation | Per-session nonce window; operation ids carry a persisted server epoch | T3 |
| Double relocation or duplication | In-memory commit markers set before the move; no retry; recovery never replays; the journal holds no player data | T3 |
| Moving a player who did not consent | Voluntary passengers must be the operator, have confirmed, have standing consent, or be a consenting communicator holder | T3 |
| Wallhack through the hologram, markers or life signs | Geometry and compartments only as disclosed; tracks quantized, rate-limited and filtered per observer; anti-leak tests | T7, T10 |
| Abduction abuse | Involuntary transport off by default, Captain authorization, a warning floor in code, immunity, rate limits, counterplay | T12 |
| Using a friendly shield window to board | A window is open only for the operation that opened it | T4 |
| Boarders taking over a ship | Boarding grants a position only; consoles, blocks and ownership keep their own guards | T11 |
| Server stalls on disk | Durable journal writes happen on a writer thread; the tick never waits on I/O | T3 |
| Packet spam | Rate limits per player and per installation; `RATE_LIMITED` logged once per window | T3 |
| Forged communicator | The server registry is authoritative; the item carries a server HMAC | T9 |
| Grief transports into protected rooms | `no_transport` compartments in the rules; inhibitors; spawn exclusions | T11 |
| A shield window used to time enemy fire | Windows last at most 200 ticks, show as WINDOW on both ships' displays where disclosed, and are the crew's own decision | T4 |
| Lumen beaming crew without consent | Lumen's tools submit the same commands and pass the same consent rules; it has no involuntary tool | T13 |
| A boarder reading the console's projection | A non-crew observer sees only the console's own ship in Technical mode, with no markers or contacts | T6 |
| A transport used as an escape button | Damage during the charge does not abort; a passenger stays vulnerable until control returns | T3 |

## Tuning and rules files (schemas; each value is PROPOSED until measured)

- `TransporterTuning` per core grade (LIGHT / STANDARD / CAPITAL): pads 1 / 2 / 4; range 256 / 1,024 / 4,096 m;
  binding radius 8 / 12 / 16 blocks; idle 20 / 40 / 80 W, targeting 60 / 120 / 250 W, charging 300 / 600 / 1,500 W;
  `E_base` 3,000 / 6,000 / 12,000, `E_passenger` 2,000 / 3,000 / 4,000, `E_range` 2,000 / 4,000 / 8,000 W·t; heat
  10 / 8 / 6 units per 1,000 W·t consumed, cooling 2 / 3 / 6 units a tick, capacity 1,000 / 1,600 / 3,000 units
  (warning 60%, trip 85% latched until under 60%, damage above 100%); cooldown 240 / 200 / 160 ticks. The heat
  figures are new in T1 (the plan gives only the thresholds). In full: pads, range, binding radius, watts, `E_base`,
  `E_passenger`, `E_range`, the interference surcharge (25% per band step), cooling, heat thresholds, cooldown (plan
  sections 5 and 13).
- `TransportTimingProfile`: `STANDARD` (60 ticks, commit 32, control at 40), `EMERGENCY` (the same 60 ticks; what
  differs is that an emergency extraction may energize on an unstable lock), `INVOLUNTARY` (default 64, floor 48).
- `TransporterRules`, as built: `config/voidcraft-transporter.properties`, version 1: `boarding`, `boarding.match`,
  `involuntary`, `involuntary.match`, `involuntary.vacuum`, `involuntary.warning_ticks` (≥ 48) and
  `boarding.no_transport_reactor_rooms` (default true). An unknown key or a bad value is refused by name and the
  defaults kept. The window policy is per ship (D-07) and the request limits are in code (plan section 4.5:
10 transporter requests a second a player, one new operation an installation every 10 ticks, 4 communicator requests
in 5 s), so neither is a key of the file (ADR-0152 Amendment 16).

## Console wireframes (T3 to T8)

The console screen (T3's version one; T6 adds the 3D focused view over the same layout):

```
+--------------------------------------------------------------------------------+
| TRANSPORTER OPERATIONS - USS STRAKE            CORE  READY  [####----] 52% heat |
|--------------------------------------------------------------------------------|
| SHIPS | PADS | CREW SIGNALS | BEACONS | STATIONS | PLANETS (unavailable) | MAINT |
|--------------------------------------------------------------------------------|
| Targets                 | Hologram / list view       | Solution                   |
|  > USS Endeavour  150 m |                            |  Target  Endeavour pad 1   |
|    USS Bastion    480 m |   (T3: list of pads;       |  Range   150 m (stable)    |
|    CONTACT 3      2.1km |    T6+: the 3D model)      |  Lock    0.86 STABLE       |
|                         |                            |  Path    PORT exit  OPEN   |
|                         |                            |          STBD entry WINDOW |
|                         |                            |  Power   600/600 W  [100%] |
|                         |                            |  Pads    1 of 2 selected   |
|--------------------------------------------------------------------------------|
|  [ LOCK ]   [ ENERGIZE ]   [ ENERGIZE SELF 5 s ]   [ ABORT ]   status: LOCKED   |
+--------------------------------------------------------------------------------+
```

The communicator overlay (T9), drawn at the screen's lower right while the item is in use:

```
+-------------------------------+
| COMMUNICATOR - USS ENDEAVOUR  |
| IN RANGE . PAD 1 FREE . CLEAR |
| [ RECALL ] [ DISTRESS ] [ X ] |
| standing consent:   off       |
| emergency consent:  on        |
+-------------------------------+
```

The in-world projection (T5 Technical, T6 and T7 full): the selected ship floating over the console aperture or the
projector table, a contact ring around it, the shield-path line, and a small stage ring under the model that follows
the operation's stage. No text panels are drawn in the world; text stays on the operator's screen.

## Sound brief (T5, T9, T11, T12)

All transporter cues are original and synthesized by `scripts/render-transporter-sounds.py` (mono, 44.1 kHz Ogg),
with no franchise or third-party samples. The palette: high glass-like partials over a warm mechanical bass and an
airy granular sheen; a small harmonic up-sweep at departure and a down-sweep at arrival. Lock acquired, abort and
completion must be told apart by interval and contour alone, never only by loudness. The intruder alert and the
involuntary warning use intervals no combat alarm uses. Durations, triggers and budgets are in plan section 15.1.
