# Tractor beams

A tractor beam is a force between two ships that neither ship's engines produce: an emitter on one
hull latches a cell on another and holds it at a length, reels it in, or pushes it away, with a
critically damped spring. This page is how to build, power and operate one and what it does when it
fails. The simulation's decisions — why the force rides each ship's one actuator frame, how the spring
is tuned and why it is stable, how the line and protection are checked — are
[ADR-0072](decisions/0072-tractor-beam-simulation.md); what a watcher is shown of a beam, and when,
is [ADR-0073](decisions/0073-tractor-beam-presentation.md); the plan the work follows is
[`superpowers/plans/2026-09-27-tractor-beams.md`](superpowers/plans/2026-09-27-tractor-beams.md).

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

Every placed emitter is the **standard** class: 1.5 MN at most, 96 m of range. It out-pulls a
maneuvering thruster (250 kN) and loses to a main engine at full burn (2.5 MN), so a disabled hull can
be towed and a hull under power can break free. Several emitters on the same target add their forces.
The light (0.5 MN, 64 m) and capital (12 MN, 160 m) classes arrive with component grades.

The emitter takes ship-system damage like a weapon mount beside it, draws on the schematic and the
Master Systems Display in the weapons colour (because fire control operates it) and is not counted as
armament.

## Power and heat

The emitter joins the power network by face adjacency, like any other load, at `NORMAL` priority
(Engineering can raise it). It draws nothing while idle. Engaged, it asks for
`40 + 200 × strength × (0.5 + 0.5 × length / range)` watts — 40 to 240 W — from the crew's strength
setting and the beam's length, never from the force of the moment. That is more than a plain
`power_generator`'s 64 W: feed it from a `reactor_core` (or several generators), or run it at a
lower strength. The force it may apply scales with
the share it is served; below 25 % for a second the beam drops (`POWER_LOST`), and with nothing served
it goes limp at once.

Heat rises with the force and bleeds off at a fixed rate. At full force from cold the emitter warns at
about 4.3 s, takes damage from about 5.75 s, and at 6.45 s lets go (`EMITTER_OVERHEATED`); it will not
engage again until it cools below the warning level. Heat and strength survive a restart. Links do not.

## Operating one

Fire control (the Tactical console's WEAPONS authority) operates tractors; the Helm cannot. Every
command goes through the station pipeline as `TRACTOR_SET_MODE` or `TRACTOR_SET_STRENGTH`, whoever
sends it — a console, `ScriptedCrew`, the developer suite or future AI — and the command never names a
ship.

| Mode | What the beam does |
|---|---|
| Hold | latches and holds the target at the length it latched at |
| Pull | latches and reels the target in at 2 m/s, down to a 12 m standoff, then holds |
| Push | latches and pushes it out; the beam lets go on its own once the target is carried clear (`PUSHED_CLEAR`) |
| Release | lets go (`RELEASED_BY_CREW`) |

Engaging aims one of two ways:

- **Boresight** grabs the first foreign hull straight down the emitter's axis. No lock is needed.
- **Designated** aims at the seat's own designated contact, which must still resolve and on which the
  seat must hold a guiding lock; the beam aims at the lock's believed position, within 45° of the
  emitter's facing and inside its range.

A mode sent to an emitter that already holds something changes only the mode; to grab something else,
release first. Strength is 10 % to 100 %.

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

At the console, a beam is operated from the Tactical console's **Tractor page** (Tractor T4, Issue
#276): step the view selector on the designation row past Banks to Tractor. It shows the hull's first
two emitters, T1 and T2, each with its state, what it holds (by this seat's own contact token, or
`UNKNOWN (no contact)`), the beam's length, strain, strength, power, heat and the reason it last
refused or let go, and six keys each: **Hold**, **Pull**, **Push**, **Release**, **-10%** and
**+10%**. Hold, Pull and Push aim at the seat's own designation when it has one and down the
emitter's axis when it has none, and the page says which before you press. While any beam holds a
hull the selector reads `TOW` on every page. The Helm's own console has a **Tow** row: `TOWING`,
`HELD`, both, or `—`. See [`tactical-console.md`](tactical-console.md) ("Tractor beams") and
[`helm-console.md`](helm-console.md).

The developer command uses the same pipeline from a server seat at the ship's Tactical console, and
reaches any emitter, not only T1 and T2:

```
/voidcraftdev tractor <ship> <emitter> <hold|pull|push|release> [boresight|designated]
/voidcraftdev tractor <ship> <emitter> strength <100-1000>
/voidcraftdev inspect tractor <ship>
/voidcraftdev inspect flight <ship>      # line 4b: the tractor force on this hull
```

See [`dev-commands.md`](dev-commands.md) ("Towing with a tractor beam") for a walkthrough and
`scripts/block-built-tractor-smoke.sh` for the automated run on two hand-built hulls.

## What stops a beam

An engage is refused, and a held beam is broken, with a named reason; `inspect tractor` shows each
emitter's last one and when.

| Reason | Means |
|---|---|
| `OWN_HULL_OCCLUDED` | your own hull is in the way |
| `LINE_OCCLUDED` | another ship, or a third party's shield, is in the way — the beam never grabs a bystander |
| `TARGET_SHIELDED` | the target's shield face on that side is holding; shields block beams, they do not resist them |
| `NO_HULL_ON_LINE` | nothing solid down the line (a decoy or a stale estimate grabs nothing) |
| `OUT_OF_RANGE`, `OUT_OF_ARC` | too far, or more than 45° off the emitter's axis (60° once held, so a beam does not flicker at the edge) |
| `NO_DESIGNATION`, `NO_LOCK`, `SELF_TARGET` | a designated engage with nothing to aim at: no designation this seat can still see, no guiding lock on it yet, or this ship itself |
| `TARGET_PROTECTED` | the server's damage claims do not allow this interaction |
| `LINK_CAP` | eight beams per ship, 128 per server |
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
flickers. Each end is welded to its own hull, so the beam follows both ships as they turn.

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
