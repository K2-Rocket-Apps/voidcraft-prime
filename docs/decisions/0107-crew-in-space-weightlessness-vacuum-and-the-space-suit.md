# ADR-0107: Crew in space — weightless drift, death in vacuum, the space suit, and breathing

- **Status:** **Accepted** (2026-10-06) — rules and their composition are built and tested on every
  build, three independent reviews' findings are fixed, and the live two-client run on the R710
  reference server passed (see Verification).
- **Decision date:** 2026-10-05
- **Owning request:** the repository owner, while [Issue #37](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/37)
  made [ADR-0025](0025-space-dimension-sectors-celestial-registry-and-transitions.md)'s
  `voidcraft:space` a real dimension: "players can't stand on space", "build zero-g now", "players
  need a space suit, make them die in space without it", "bed should not work", "crew use [oxygen]
  up". There is no separate issue; it ships in Issue #37's pull request at the owner's direction.
- **Prerequisites:** [ADR-0034](0034-compartment-atmosphere-pressure-oxygen-and-life-support.md)
  (pressure and oxygen per compartment, life support), [ADR-0079](0079-artificial-gravity-and-inertial-dampers.md)
  (artificial gravity holds the crew).
- **Verification:**
  - Pure rules: `VacuumExposureTest` (breathability and exposure), `SuitTankLedgerTest` (air is
    conserved across suit swaps and moves), `CrewRespirationTest`, `WeightlessMotionTest`,
    `WeightlessDriftCheckTest` (honest drift, batched packets, thrust rewound, server impulses taken as
    the line, an unexplained change not adopted, contact resets, a stall waits).
  - Composition: `CrewAirTest` (a fake-adapter ship frame rotated 33° at 6,000 km: space only, door
    seams, unknown rooms, the compartment breathed from), `CompartmentRespirationTest` (the real gas
    system: one person crosses the line at 20 minutes, two at 10, powered life support holds a room),
    `SuitUnderWaterRegistrationTest` (the real hook and suit items, head under water).
  - `checkArchitectureSources`, `checkArchitectureBytecode`; `scripts/dedicated-server-smoke.sh` and
    `scripts/client-smoke.sh` apply every mixin at launch.
  - **Local join, 2026-10-05:** a real client joined a local dedicated server, so every join-time
    mixin applied, and teleported into `voidcraft:space` in survival with no suit died of
    `death.attack.voidcraft.vacuum` about two seconds later.
  - **Live, 2026-10-06:** `scripts/space-live-run.sh` run 8 on the R710 reference server, two real
    clients ([evidence](../../verification/issue-37-space-architecture/README.md#live-run-on-the-r710-reference-server)).
    Both players rode a hull flown 300 m at 100 km, 500 km and 6,500 km holding on with sneak, and
    their cameras moved against the deck by a p95 of 17–19 nm a frame in flight. At 6,500 km Pilot, in
    survival in all four suit pieces, pushed off the deck: health stayed 20, the tank drained, the
    drift held at exactly 0.15 m a tick straight up, and the drift check rewound nothing. The runs
    before it found three defects no in-process test could see, all fixed: a plate in space fell
    under Valkyrien Skies' own gravity (now `vs_dimension_parameters`, ADR-0025 D9); the Helm's
    weight support climbed a hull at 9.3 m/s in zero gravity (`DimensionGravity`); and a teleport's
    impulse took the player's stale velocity on every axis, so the drift check rewound an honest
    spacewalk (it now keeps only the axes the teleport leaves relative, D6).

---

## Context

ADR-0034 and ADR-0035 publish every compartment's pressure and oxygen and push crew around when a
room vents, and both defer the consequence: *"Crew suffocation, damage from vacuum — needs a
crew/entity health owner"*. Nothing in the mod had ever hurt a player for the air they breathe.

Issue #37 made `voidcraft:space` a dimension players stand in. Without this record a player there
falls forever under vanilla gravity, breathes vacuum unharmed, and can sleep in a bed that explodes
because the dimension type says beds do not work. The owner ruled on each of these.

## Decision D1 — Weightless: pure drift; touch to hold on or push off

In `voidcraft:space`, a player whom no ship's artificial gravity holds (ADR-0079's server state is
"released") is weightless. `WeightlessMotion`:

- **Touching nothing:** velocity is unchanged — no gravity, no drag, no input. A player who steps
  off a moving hull keeps the hull's velocity, and the hull accelerates away from them.
- **Touching something, no key held:** nothing changes; Minecraft's collision stops the motion into
  the block and the player slides along it.
- **Touching something, sneak held:** they hold on and take the surface's velocity — at rest
  beside a hull at rest, carried along by one that moves.
- **Touching something, a move key or jump held:** they push off at 3 m/s
  (`PUSH_SPEED_PER_TICK` = 0.15) relative to the surface, along the look direction (strafe across
  it, jump up) — **only if the push points away from a touched face** by at least about 12°. A push
  along a surface or into it is no push. A push wins over a hold.

The owner chose "pure drift, no control" until you touch something, "sneak = hold on" over "bump =
stop" and "bounce", and — after a review found holding W along any wall crawled at 3 m/s with
instant turns — "push only away from the surface". In a one-block corridor a player bounces down
it, leaving each wall at an angle.

**Touching is geometric.** `WeightlessClient` moves the player's box 0.06 m in each of the six world
directions and probes ship blocks (`VsClientShipContact`, which takes the box into each nearby
ship's shipyard frame and returns that hull's velocity at the touch point) and world blocks; the
directions that touch are the faces a push must leave. A review found the first revision used the
previous move's collision flags; a player who stopped against a wall then made a zero-length move,
which sets no flag, and could never push off again. A hull **underfoot** gives zero relative
velocity, because Valkyrien Skies already drags a player standing on a hull by its motion (a review
found it counted twice). A crouching player's probe keeps the standing height, so sneaking does not
let go of a ceiling. Water and lava keep vanilla travel and its drag: a review found jump in water
was an unlimited jetpack otherwise.

**Where it runs.** On the client, because player movement is client-simulated (ADR-0079 D3, D5):
`PlayerTravelGravityMixin` asks ADR-0079's ship-frame movement first and `WeightlessClient` second.
On the server, `SpaceWeightless` records who is weightless each tick, and three things follow:

- `PlayerTravelWeightlessMixin` skips the server's own vanilla travel for them. A review found the
  server building world gravity into its copy of a weightless player's velocity, which the next
  hurt sent to the client as knockback — the first vacuum hit flung a player out of an airlock at up
  to 78 m/s.
- `ServerGamePacketListenerWeightlessMixin` resets fall distance per movement packet (vanilla
  applies fall damage per packet), after the handler has moved onto the server thread, and clears
  vanilla's "floating" mark. Valkyrien Skies' default `enableMovementChecks=false` already disables
  that flight kick and vanilla's "moved too quickly" check; clearing the mark keeps it off for
  weightless players if VS's checks are ever enabled, and only for them.
- The server keeps its copy of a weightless player's velocity equal to their actual drift each tick,
  so the next knockback is sent relative to what they are doing, not to a stale value.
- `WeightlessDriftCheck` (D6).

Creative flight, spectators, riders, sleepers, elytra flight, water and lava keep vanilla — on the
client and, for the drift check, on the server alike.

## Decision D2 — The air a player breathes

`CrewAir`:

- **Only `voidcraft:space` has no air.** Everywhere else every player breathes. ADR-0034's gas model
  treats a hull's exterior as vacuum in every dimension, so a room sealed on a ship parked in the
  overworld starts empty; a review found that would suffocate the builder, and the owner ruled that
  vacuum kills only in space.
- **In space, aboard a ship,** a player breathes from *any cell their body overlaps* (the eye and
  the box's corners at head and knee height) that is a compartment with breathable air. A review
  found a single eye cell read a pressure door — a connector, in no compartment — as vacuum between
  two pressurised rooms, four hearts a door.
- **Outside every compartment, or not aboard anything,** it is vacuum.
- **Not known yet** while a hull's gas is not reconciled, or while the player stands inside the
  bound of a hull the server does not yet treat as active — a ship that has just assembled, loaded,
  or come back after a restart. Reviews found the published view exists empty from registration,
  unreconciled gas reads as vacuum, and a loading hull reads as "not aboard"; each would have killed
  a crew that had just logged in. The hook treats unknown as breathable for at most ten seconds, and
  only breathable air resets that count, so a ship that never classifies is not free air.

`Breathability`: a mix is breathable at an **oxygen partial pressure of at least 16 kPa**
(pressure × oxygen share; sea level is 21.2 kPa), the usual onset of hypoxia. Partial pressure,
not total pressure, because ADR-0034 kept two species so that a room of inert gas at a comfortable
pressure can be the room that kills.

## Decision D3 — The space suit and its tank

Four armour pieces — Space Helmet, Space Suit, Space Leggings, Space Boots — **all four** worn is
"sealed". Iron's durability, leather's protection (1/3/2/1): a pressure suit is not combat armour.
Crafted from iron, white wool and glass, with a bucket for the suit's tank.

**The tank** is on the Space Suit (chest) item. A new suit's tank is **empty** and fills while worn
in breathable air: a review found "untagged means full" let two empty suits combined in the crafting
grid — whose repair recipe drops every other tag — come out full. `VacuumExposure`:

| Situation | Effect |
|---|---|
| Breathable air | No harm; a worn tank refills, empty to full in 15 s |
| Vacuum, sealed, air left | One tick of air is breathed; no harm. A full tank is **5 minutes** |
| Head under water in breathable air, sealed, air left | One tick of air is breathed, as in vacuum; the water does nothing |
| Head under water otherwise | Minecraft's own breath and drowning. The tank is not breathed, and does not fill |
| Vacuum otherwise — no suit, a missing piece, or an empty tank | After **half a second** of unbroken exposure, **8 damage (four hearts), then every second**: dead in two and a half seconds |

The owner chose a tank that runs out over unlimited air, and a fast death over a drowning-style
grace; the half-second grace absorbs a door seam or a lagged tick, not a walk outside. Vacuum damage
is its own type, `voidcraft:vacuum` ("suffocated in the vacuum of space"), tagged
`bypasses_armor`, `bypasses_enchantments`, `bypasses_resistance` and `no_impact`: only a sealed suit
with air protects (the owner's ruling), and the hit pushes no one. It does **not** bypass
invulnerability, so a Totem of Undying saves a player once and the three seconds of protection after
joining apply (the owner's ruling). A review found the first revision's tags in
`tags/damage_types/`, a folder 1.20.1 does not read, so armour had been softening vacuum all along.
Creative and spectator players are exempt.

**The HUD** is vanilla's air-bubble bar, showing the tank's fraction in vacuum and while a sealed suit is under water.
It is set only when
the shown value changes, and `LivingEntityAirSupplyMixin` holds vanilla's refill while in vacuum on
the server and always in space on the client: reviews found the hook and vanilla changing it twice a
tick (an entity-data packet every tick), and then a client refilling its own bar to full while
vacuum killed its player. The same mixin stops vanilla taking breath from a player who is breathing their tank, on
both sides. When the tank runs out under water it lets go: the bar is already empty, so drowning starts at once.

**The ledger.** `SuitTankLedger` holds the level server-side and writes it to the item once a
second and at every transition, because a stack whose tag changes is re-sent. A review found that
moving a suit copies its stack with the last written level, so swapping two suits faster than a
write never drained either. The air not yet written is a **debt charged to the next suit worn**:
swaps and moves can neither make nor lose air.

## Decision D4 — Beds in space do nothing

`SpaceBeds` answers any use of a bed in `voidcraft:space` with "You can't sleep in space" through
`UseBlockCallback`, before `BedBlock.use` and so before any of vanilla's bed logic: no sleep, no
respawn point, no explosion. A review found the first revision on the sleep event, which vanilla
reaches only after its own `natural` check has already refused silently. `bed_works` stays `true`
as a second guard: if anything reached vanilla's bed logic, it would refuse rather than explode.
Respawn anchors keep vanilla's `respawn_anchor_works: false` behaviour.

**Luna and Mars (2026-12-22).** Their dimension types are not `natural` either, so vanilla refused a bed there and
said nothing at all. `SpaceBeds.refusal` now answers in every world a planet profile names as its surface, with "You
can't sleep on this world". A bed aboard a ship answers as the world the ship is in. `SpaceBedsTest` reads the shipped
dimension types, so a new world that refuses sleep in silence fails the build.

## Decision D5 — Crew breathe a compartment's oxygen

A player breathing a compartment's air turns oxygen into inert gas in it (`CrewRespiration`,
`CompartmentAtmosphereSystem.respire`): pressure holds, the oxygen share falls, and ADR-0034's
conservation check is untouched because no gas enters or leaves the ship. The rate is derived from
the tuning so that **one person in a sealed 36-cell room with no life support crosses the
breathability line in 20 minutes**; a suit tank filling from the room draws its oxygen too (about 0.0032 mol a tick at default tuning — roughly ten times a
real person, by the owner's choice of "a small cabin lasts about 20 minutes"). More people, faster;
bigger rooms, slower. Powered life support already restores a room toward the nominal mix; one
standard unit out-supplies about fifteen people. The hook charges each compartment every four ticks
for the people breathing from it.

## Decision D6 — The server checks that weightless players drift

Movement is the client's, so a modified client could fly anywhere in space; the owner chose a
server check. `WeightlessDriftCheck` compares a weightless player's **average velocity over
one-second windows** with the one line they are entitled to — averaging is what makes packet timing
harmless.

- **Only two things set the line:** leaving contact (touching a world block or a hull's blocks —
  probed server-side the same way as on the client — or being aboard, remembered for ten ticks so
  bunched packets do not hide a push-off), and a velocity **the server itself sent**: knockback, an
  explosion, ADR-0035's decompression gust, the check's own rewind, or a teleport. These are
  captured where the server sends them (`ServerEntityImpulseMixin`, the teleport hook). A teleport's
  line keeps the player's velocity only on the axes the teleport is relative on and zeroes the rest,
  as the client does; the first version kept every axis, and the live run's first spacewalk was
  rewound for it. A second
  review found the first design re-settling on whatever line a player was on after a strike, and
  treating any damage as a push — a client could set any velocity twice in ten seconds, or keep
  Poison and Regeneration running to switch the check off.
- A window off by more than 1 m/s plus a quarter of the line's speed is a **strike**; the line is
  kept. **Three strikes in ten seconds** rewind the player to where the line says they are, with its
  velocity, as vanilla answers "moved wrongly" — never into blocks — and strikes survive a rewind.
- A window that would end on a stalled tick waits for the next movement, up to three windows,
  rather than judging a position that is merely late; skipping lagged windows could be farmed.

## Rejected options

- **Vanilla `NoGravity` on players.** Still drag, still steering, still the flight kick: "easy fly",
  which the owner did not choose.
- **Server-side zero-g movement.** A server can only nudge a client-simulated player (ADR-0079 D5).
- **Unlimited suit air; drowning-style grace.** Offered; the owner chose a tank and a fast death.
- **Vacuum in vented rooms in every dimension.** Offered; the owner chose space only, rather than
  teaching the gas model a breathable exterior per dimension.
- **Server-wide `allow-flight=true`.** Would also stop the kick for overworld cheaters.
- **Writing the tank to the item every tick.** Twenty item updates a second per player; the ledger's
  debt makes it unnecessary.

## Honest gaps

- **Mobs, items and projectiles keep vanilla gravity in space.** A dropped item — a suit included —
  falls into the void below `min_y`. Weightless entities other than players are later work.
- **Players can drift into the void** (below `min_y - 64`: y −448 on ADR-0113's 1,024 m dimension, which every world on a current build has, and −128 on the 384 m dimension before it) or away for ever. Nothing catches a lost player.
- **The drift check is lenient inside a hull's volume** (being aboard counts as contact) and within
  its tolerance (1 m/s plus a quarter of the line's speed, two strikes before a rewind).
- **Water and lava in zero-g** behave as vanilla, gravity and drag included.
- **A sealed suit is breathed from under water, but not in lava.** Lava burns the wearer as vanilla does. The Respiration
  enchantment on a suit's helmet does not make its tank last longer.
- **No EVA thrust.** Control is contact only, by the owner's choice.
- **The suit has no pressure-loss or puncture model**: damage to it is durability only.
- **Ships are weightless in space, but nothing else is** (see the first gap): Valkyrien Skies reads
  zero gravity for `voidcraft:space` from Issue #37's `vs_dimension_parameters` file, and the Helm
  stops carrying a weight there (ADR-0025 D9).
- **One live run.** The spacewalk was about 15 seconds of one player on one host; long spacewalks, many
  players, and a breached room in combat were not run live.
