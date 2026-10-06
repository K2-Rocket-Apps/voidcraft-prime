# ADR-0107: Crew in space — weightless drift, death in vacuum, and the space suit

- **Status:** **Proposed** — rules and their composition are built and tested on every build; the
  live two-client run on the reference server is pending (see Verification).
- **Decision date:** 2026-10-05
- **Owning request:** the repository owner, while [Issue #37](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/37)
  made [ADR-0025](0025-space-dimension-sectors-celestial-registry-and-transitions.md)'s
  `voidcraft:space` a real dimension: "players can't stand on space", "build zero-g now",
  "players need a space suit, make them die in space without it", "bed should not work". There is no
  separate issue; it ships in Issue #37's pull request at the owner's direction.
- **Prerequisites:** [ADR-0034](0034-compartment-atmosphere-pressure-oxygen-and-life-support.md)
  (pressure and oxygen per compartment), [ADR-0035](0035-decompression-effects-and-powered-automatic-bulkheads.md),
  [ADR-0079](0079-artificial-gravity-and-inertial-dampers.md) (artificial gravity holds the crew).
- **Verification:**
  - `BreathabilityTest` (in `VacuumExposureTest`), `VacuumExposureTest`, `WeightlessMotionTest`:
    the rules, pure.
  - `CrewAirTest`: which air a player breathes, through a real fake-adapter ship frame rotated 33°
    at 6,000 km.
  - `checkArchitectureSources`, `checkArchitectureBytecode`; `scripts/client-smoke.sh` applies every
    mixin at launch.
  - **Live: pending.** `scripts/space-live-run.sh` on the R710 reference server, held until the
    owner releases the host (2026-10-05: the host was saturated by CI and measurements taken then
    were discarded).

---

## Context

ADR-0034 and ADR-0035 publish every compartment's pressure and oxygen and push crew around when a
room vents, and both defer the obvious consequence: *"Crew suffocation, damage from vacuum — needs a
crew/entity health owner"*. Nothing in the mod has ever hurt a player for the air they breathe.

Issue #37 made `voidcraft:space` a dimension players stand in. Without this record a player there
falls forever under vanilla gravity, breathes vacuum unharmed, and can sleep in a bed that explodes
because the dimension type says beds do not work. The owner ruled on all of it.

## Decision D1 — Weightless: pure drift, and contact is the only control

In `voidcraft:space`, a player whom no ship's artificial gravity holds (ADR-0079's server state is
"released") is weightless. `WeightlessMotion`:

- **Not touching anything:** velocity is unchanged — no gravity, no drag, and no input. A player who
  steps off a moving hull keeps the hull's velocity, and the hull accelerates away from them.
- **Touching something** (the previous tick's movement collided, or they rest on a block): with no
  key held they grab it and the drift stops; with a key held they push off at 3 m/s
  (`PUSH_SPEED_PER_TICK` = 0.15), forward/back along the look direction, strafe across it, jump up,
  sneak down. Leaving the surface is drifting again.

The owner chose this over a "small push anywhere" and an "easy swim/fly": control comes from
something to push against, as it would. EVA equipment that adds thrust is later work.

**Where it runs.** On the client, because player movement is client-simulated
(ADR-0079 D3, D5): `PlayerTravelGravityMixin` asks ADR-0079's ship-frame movement first and
`WeightlessClient` second, so a held player is never weightless and a weightless player is never
in a ship's frame. The server's part is bookkeeping: a weightless player's fall distance is reset
every tick (drifting into a hull is not a fall), and vanilla's "Flying is not enabled" kick — which
would remove every player who steps off a hull after four seconds — is suppressed in this dimension
only (`ServerGamePacketListenerWeightlessMixin`), leaving it intact everywhere else.

Creative flight, spectators, riders, sleepers and elytra flight keep vanilla.

## Decision D2 — The air a player breathes

`CrewAir`: aboard a ship, the air of the compartment the player's **head** is in; outside every
compartment — an open deck, open space, the overworld — the dimension's own air: none in
`voidcraft:space`, breathable anywhere with a sky.

`Breathability`: a mix is breathable at an **oxygen partial pressure of at least 16 kPa**
(pressure × oxygen share; sea level is 21.2 kPa), the usual onset of hypoxia. Partial pressure,
not total pressure, because ADR-0034 kept two species so that a room of inert gas at a comfortable
pressure can be the room that kills, and so a venting room stops being breathable before vacuum —
at Earth's mix, below about 76% of sea level.

So vacuum kills **in open space and in any vented compartment, in any dimension** — the owner's
choice over "only in open space".

Two cases are answered "breathable" deliberately: a hull whose rooms are not yet published, and a
room with no status yet. Both are the server catching up with a ship that just assembled or
loaded, and killing a crew for that window would make server latency their cause of death.

## Decision D3 — The space suit and its tank

Four armour pieces — Space Helmet, Space Suit, Space Leggings, Space Boots — **all four** worn is
"sealed". Iron's durability, leather's protection (1/3/2/1): a pressure suit is not combat armour
and must not become the best armour in the game by being what every spacefarer wears. Crafted from
iron, white wool and glass, with a bucket for the suit's tank.

**The tank** is on the Space Suit (chest) item, so it travels with the suit. `VacuumExposure`:

| Situation | Effect |
|---|---|
| Breathable air | No harm; a worn tank refills, empty to full in 15 s |
| Vacuum, sealed, air left | One tick of air is breathed; no harm. A full tank is **5 minutes** |
| Vacuum otherwise — no suit, a missing piece, or an empty tank | **8 damage (four hearts) on the first tick, then every second**: dead in about two seconds, never in one tick |

The owner chose a tank that runs out over unlimited air, and a fast death over a drowning-style
grace. Vacuum damage is its own damage type, `voidcraft:vacuum` ("suffocated in the vacuum of
space"), tagged `bypasses_armor` so a half-worn suit's armour points do not soften it. Creative
and spectator players are exempt, as vanilla exempts them underwater.

**The HUD** is vanilla's air-bubble bar: in vacuum it shows the tank's fraction (or empty), and in
air vanilla refills it as after surfacing. No packet.

**Bandwidth.** The tank's authoritative level lives server-side and is written to the item every
second, on every air/vacuum transition, at empty and full, when the worn chest stack changes, on
disconnect and on shutdown — not every tick, because a stack whose tag changes is re-sent to its
owner.

## Decision D4 — Beds in space do nothing

`bed_works` is `true` in the dimension type, so vanilla does not blow the bed up and hole the hull
it stands on; `SpaceBeds` then refuses every sleep in the dimension ahead of vanilla's checks and
before a respawn point is set, with "You can't sleep in space". Respawn anchors keep vanilla's
`respawn_anchor_works: false` behaviour.

## Rejected options

- **Setting vanilla's `NoGravity` on players.** Vanilla still applies drag, still lets keys steer,
  and the server still kicks a floating player; it is "easy fly", which the owner did not choose.
- **Server-side zero-g.** A server can only nudge a client-simulated player (ADR-0079 D5).
- **Unlimited suit air.** Offered; the owner chose a tank.
- **Server-wide `allow-flight=true`.** Would also stop the kick for overworld cheaters.
- **Writing the tank to the item every tick.** Twenty item updates a second per player.

## Honest gaps

- **Mobs, items and projectiles keep vanilla gravity in space.** A dropped item falls into the
  void. Weightless entities other than players are later work.
- **No EVA thrust.** Control is contact only, by the owner's choice; a manoeuvring pack is later.
- **The suit has no pressure-loss or puncture model**: damage to the suit is durability only.
- **Live verification is pending** on the reference server, as the Status says.
