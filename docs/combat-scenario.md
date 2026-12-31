# The first playable combat scenario (Issue #171)

This is the scenario definition Issue #171 asks for. It names the two ships, what each carries, who
crews them, where they start, and the sixteen beats in the order a player meets them. It was written
before the scenario was built and then revised to match what was built. Each revision, and the
reason for it, is listed under [Revisions while building](#revisions-while-building): every one was
forced by a real system behaving as shipped. The evidence that each beat happens — or exactly why it
does not — is in
[`verification/issue-171-combat-scenario/README.md`](../verification/issue-171-combat-scenario/README.md).

The engagement is built twice, and the two rigs differ. "The two ships", "Crew" and "Starting
geometry" below describe the **in-process** rig, `CascadeEngagement`, which runs on every build.
[The live rig](#the-live-rig) describes what `scripts/combat-scenario-smoke.sh` builds on a real
dedicated server, and how it differs.

Nothing here is balance. The scenario proves the loop runs end to end on production systems. It does
not claim the fight is fun, fair, or tuned.

For the current turret and torpedo tuning, see [the range decision](#current-turret-and-torpedo-range-decision);
the original arming-run figures in this scenario are historical.

## The two ships

### *Resolute* — the player's ship

This is Issue #31's canonical multi-deck hull, `DevCascadeHull`: 13 by 13 by 9 cells, six decks, and a
two-layer starboard flank (armour at `x = 0`, plating at `x = 1`). It carries:

- two power trunks and a Deck 1 plant of four reactor cores;
- life support, and the armed Deck 6 blast door;
- four maneuvering thrusters facing `+Z`.

For this scenario it gains a **starboard weapons pod**, a separate plant built outside the starboard armour. It
sits there so the ship's own hull does not stand in its line of fire (ADR-0028 D3, as amended by #226).
It is high on the flank, so the hit that opens Deck 6 is more than a torpedo's four-cell blast radius
away from it:

| Component | Cell (ship-local) | Faces |
|---|---|---|
| Pod generators, 512 W each | `(-1, 16, 0)`, `(-1, 16, 1)` | — |
| Pod conduits | the rest of the `x = -1` plate, `y` 15–21 by `z` -2–2: 33 conduits, 1056 W rated | — |
| Spinal mount | `(-2, 17, 1)` | `-X` (starboard) |
| Torpedo launcher | `(-2, 17, 2)` | `-X` |
| Torpedo magazine | `(-2, 16, 2)` | holds 4 torpedoes |
| Survey array | `(-2, 16, 1)` | `-X` |

It also gains two **braking thrusters** facing `-Z`, at `(2, 5, 1)` and `(10, 5, 1)`, so the pilot
can stop the ship as well as start it. The existing starboard shield emitter at `(4, 9, 2)` covers the
`STARBOARD` region.

Four consoles stand on Deck 1: Helm `(4, 1, 6)`, Tactical `(5, 1, 6)`, Engineering `(6, 1, 6)`, and
Damage Control `(7, 1, 6)`.

### *Raider* — the enemy

This is the Issue #31 torpedo boat, grown into a warship. It has an armoured box hull 15 by 15 cells
across its face and six layers deep:

- `x = -1` is armour;
- `x = -2` to `x = -6` are plating;
- `y` and `z` both run from -7 to 7.

Its forward face (`+X`) looks at the *Resolute*. Its mounts stand proud of that face:

| Component | Cell | Faces |
|---|---|---|
| Torpedo launcher | `(0, 0, -2)` | `+X` |
| Torpedo magazine | `(0, 0, -1)` | holds 4 torpedoes |
| Survey array | `(0, 0, -3)` | `+X` |
| Shield emitter, `PORT` region | `(0, -2, -2)` | — |
| Power spine | 25 conduits: under the mounts at `y = -1`, aft through the hull, then along the innermost layer | — |
| Plant: two generators, 512 W each | `(-6, 0, 4)`, `(-6, 0, 3)` | — |

The frame anchor is `(-5.5, 0.5, 4.5)`, the centre of the forward generator. A guided round steers at
its target's frame anchor, so the anchor is where the *Resolute*'s torpedoes arrive. Putting it over
the plant, with the mounts on the far side of the face, is a design decision. It means the first
torpedo only strips armour, the raider can still answer, and later hits dig through to the plant.
That order comes from where the guns and the reactor are, not from any tuning.

The raider carries no beam of its own: see the revisions. It has one console, Tactical, inside the
hull at `(-4, 2, -5)`.

## Crew

Every seat is a real station session (`PHYSICAL`), opened by an actor who stands at the console. The
Ship API proximity port measures that — it is not waived. Every seat holds a real control lease where
it commands anything.

| Actor | Ship | Seat | Does |
|---|---|---|---|
| Pilot | *Resolute* | Helm | flies, brakes |
| Gunner | *Resolute* | Tactical | designates, locks, fires the beam, launches torpedoes |
| Engineer | *Resolute* | Engineering | reads the plant; nothing scripted |
| Damage controller | *Resolute* | Damage Control | reads tasks, repairs the conduit |
| Raider gunner | *Raider* | Tactical | designates, locks, returns fire |

**No enemy AI exists** (#46 and #47 own it, and are not pre-empted here). The raider gunner is a
second, scripted crew member. They act only through the same station pipeline the *Resolute*'s gunner
uses: `targeting.select_target`, `weapon.request_fire`, and `launcher.request_launch`, pressed through
the same `TacticalFirePresets` a physical Tactical console calls.

Damage is authorised by the server's claim file (`DamageProtectionPolicies.configured`):

- the *Resolute*'s claim names the raider gunner;
- the raider's claim names the *Resolute*'s gunner.

So each side is entitled to hit the other, and nobody else is.

## Starting geometry

The *Resolute* floats with identity rotation. The raider is placed only after the *Resolute* has
flown its maneuver and stopped. It then stands off the *Resolute*'s starboard beam at the torpedo's
arming run (`CascadeHarness.armingRunMetres`, about 153 m), level with the Deck 6 starboard armour cell
`(0, 11, 4)`, and facing it. It is the raider's launcher, not its anchor, that stands at the arming
run: the raider's round has to be armed by the time it reaches the *Resolute*. At that range:

- the *Resolute*'s spinal mount (256-cell reach), firing along its own axis, crosses the raider's
  armour face;
- both ships' torpedoes arm before their path reaches the other's face.

## The sixteen beats, in order

1. **Board a ship.** The *Resolute*'s crew are placed aboard at their consoles. The Ship API
   proximity port places them; the station protocol does not assume it.
2. **Take a station and hold a control lease.** Each opens a `PHYSICAL` session. Helm and Tactical
   acquire their exclusive leases. The Helm lease is what grants the pilot the stick
   (`HelmLeaseBridge`).
3. **Move the ship under Helm.** The pilot presses Forward (`helm.intent`), and the ship's world
   position moves under the published wrench. The pilot then presses Back against the braking
   thrusters until the ship is nearly stopped, and then All Stop.
4. **Discover the enemy on sensors.** The raider arrives. The *Resolute*'s survey array, powered by
   the pod, sweeps it. The gunner's seat — an observer reconciled from their open session by
   `SensorObserverSync` — plots a contact and deepens it to an analysis.
5. **Acquire and hold a lock.** The gunner presses Next Target (`targeting.select_target`). The lock
   reaches `LOCKED` and holds.
6. **Fire a beam and see it leave the ship.** Fire W1 (`weapon.request_fire`) aims along the spinal
   mount's own forward (#235). A `WeaponFireEvent` records a tracer from the mount to the raider's
   face, and the ray is swept against the other ship's blocks (#226), so it strikes the raider.
7. **Launch a torpedo and watch it fly.** Launch L1 (`launcher.request_launch`) names the gunner's
   designation (#235). A round enters the projectile registry and closes on the raider tick by tick.
8. **See the enemy's shields react to both.** The raider's `PORT` region records a
   `ShieldImpactEvent` on the tick of the beam and another on the tick the torpedo's hit commits.
   The beam meets a charged region and is partly absorbed. The torpedo, twenty ticks later, meets
   the region the beam has just collapsed. Its event records the overload with nothing left to
   absorb, which is the honest reaction of an empty shield.
9. **See a shield collapse or be bypassed.** The region collapses, and every impact bypasses part
   of its energy onto the hull.
10. **See hull damage on the enemy.** The raider's armour cells are gone.
11. **Take return fire and see your own shields react.** The raider gunner designates the
    *Resolute*, locks, and launches. The *Resolute*'s `STARBOARD` region records the impact.
12. **Receive understandable alerts.** The *Resolute*'s ship alerts (#161) name each of these:
    `TORPEDO_INCOMING`, `SHIELDS_HIT`, `SHIELDS_COLLAPSED`, `HULL_BREACH`, `DECOMPRESSION`, and
    `PROPULSION_OFFLINE`. Its bridge alert list carries the shield and atmosphere sources. Each
    reaches only the seats the permission table entitles.
13. **Experience a real subsystem consequence.** The return torpedo opens Deck 6 starboard to vacuum and
    destroys the critical conduit. The forward power run splits onto a network with no generation. The
    starboard thruster is `POWER_STARVED`, and Helm's feasible actuators fall. This is Issue #31's cascade,
    now caused by an enemy crew rather than a scripted boat.
14. **Repair or recover.** The damage controller takes the conduit task the damage commit minted
    and repairs it through `RepairSystem`. The conduit block is re-committed, discovery re-authors
    it, the power graph rejoins, and the starboard thruster is fed again.
15. **Keep fighting.** The gunner fires the spinal mount again once it has recharged and cooled,
    and launches again. The volley repeats, at most three times, until the raider is disabled.
    The second spinal shot misses. The mount fires along a fixed axis, and after the first volley
    that axis runs down the tunnel its own first shot cut, and out through the far side of a hull
    six layers deep. The torpedoes, which steer, are what dig through to the plant.
16. **Reach a meaningful outcome.** The raider is **disabled**. A torpedo destroys a generator,
    and the plant is cut from the weapons. The raider's own allocation then serves its launcher,
    its survey array, and its shield emitter nothing, and no generation serves the launcher's
    network. With the array dark, the raider gunner's contact of the *Resolute* ages out of the
    plot, and their lock breaks. The raider gunner's Launch press is then refused locally with
    `NO_DESIGNATION`, and no round leaves. Every part of this is read from committed state, not
    from a health bar.

## The live rig

`scripts/combat-scenario-layout.py` prints every block the live run places. The server then
discovers every component in the fight from a placed block; nothing is registered by hand. The live
rig differs from the in-process one where a real Valkyrien Skies world, a real client, or a real
player's body forced it:

| In-process | Live | Why |
|---|---|---|
| Pod: two 512 W generators and a 33-conduit plate at `y` 15–21 | Three placed `reactor_core` blocks at `(-1, 16, -1..1)` in a 60-conduit plate at `x = -1`, `y` 14–22, `z` -3–3; survey array at `(-2, 15, 1)`; a pod shield emitter at `(-2, 18, 0)` | A placed core declares 1024 W and sheds about 538 W ([#241](https://github.com/CrazyMan28/voidcraft-prime/issues/241)). Every core is capped at 450 W before the fight, so three carry what two uprated generators did. |
| Four consoles on Deck 1 | Helm `(8, 13, 6)` and Tactical `(9, 13, 6)` on the roof; the Deck 1 Helm is removed | Deck 1 is one block tall, and a player standing at a console has to fit. The roof also keeps the player out of the Deck 6 region the return fire opens. |
| Two braking thrusters; the pilot presses Forward, Back, All Stop | Four `main_engine` blocks at `(3, 5, 2)`, `(9, 5, 2)`, `(3, 7, 2)`, `(8, 7, 2)` facing north; the pilot presses Forward, then All Stop | A 2.4 kt landed hull needs main engines to move at all. They sit at the centre of mass's height, balanced about its `x`, and the hull stands on packed ice, because ground friction otherwise tips it over. It slides after All Stop, so the fight starts wherever it came to rest. |
| A 15 × 15 raider box, six layers deep | A wall 30 columns wide (`z` from the launcher's line −10 to +19) and 8 layers deep (`x` -7–0: reinforced deepslate armour at `x = 0`, hull plating behind), on stone ballast, with two cores at `(-6, 9, lz+4..5)` on its measured centre of mass, four shield emitters, and its Tactical console behind the wall | The raider is assembled on the ground and has to stay upright. The Helm slide yaws the *Resolute* by up to about 1°, which moves the spinal mount's fixed axis about 3 m sideways by 200 m. |
| Standoff at the arming run, about 153 m | 200 m west of the aim point, shifted 6 m along `+Z` | Valkyrien Skies only sends a ship to a client within its `shipLoadDistance`, which the run raises to 320 m. 200 m clears the arming run with margin. |
| Five seated crew, every seat `PHYSICAL` | One real client, `Gunner`, `PHYSICAL` at Helm and then Tactical; the raider's crew is `/voidcraftdev fire` from a `SERVER` seat at the raider's own Tactical station | One client can be recorded. The raider has no AI (#46, #47), and ADR-0055's server seat is the station pipeline without proximity. |
| The crew are placed at their consoles | `Gunner` is put aboard by `/tp`, made an operator (a repair needs permission level 2), put in creative, and given night vision | Walking aboard a moving hull is not what this issue proves. Creative keeps the only witness alive through the return fire. |
| The damage controller repairs from a crew kit through `RepairSystem.start` | `Gunner` holds a Conduit Splicer and a Power Conduit and right-clicks each conduit the return fire destroyed | The production repair gateway, as a player uses it. Which conduit is destroyed varies by a cell between runs, so the script repairs what was actually lost. |
| — | The server console caps every warp core on both ships at 450 W before the fight | #241. The caps are developer commands, not an Engineering station. |

The live run's verdicts are decided only from committed state the server itself prints: `inspect`
output, the bridge console diagnostics, the command-drain lines, and `execute if block` against the
world. The client's own log supplies what the player was shown.

## What "done" means for each beat

A beat is demonstrated only when committed authoritative state proves it: a registry, an
allocation, a published topology, a projectile registry, a shield bank, a block sample, a lock
registry, a ledger. An event the scenario raised itself does not count. The in-process run asserts
every beat on every `./gradlew build` (`CascadeEngagementTest`). The live run
(`scripts/combat-scenario-smoke.sh`) asserts every beat it can observe on a dedicated server with a
real client connected, from the server's own output and the client's log. The verification record lists every beat against both runs, and names
what each run cannot show.

## Current turret and torpedo range decision

The default beam turret reaches 128 cells (approximately 128 m); a default torpedo's
contact fuse arms after 20 ticks **or** 24 m travelled, whichever comes first. Thus their
ranges overlap: a clear, straight shot at a hull beyond 24 m and within turret reach can
use either weapon. The exact encounter also depends on mount positions, line of sight,
projectile path and the target's motion. The automation's 34 m minimum adds 10 m of
margin; it is not the fuse's arming distance.

This is the existing tuning decision in [ADR-0090 D4](decisions/0090-owner-combat-fixes-strips-fire-all-arming-and-capital-shields.md),
not a new balance change. The 153 m figures in this document describe the original scenario's
20-tick-only rule and the conservative geometry retained from that run. They do not
state the current minimum arming distance. `WeaponTuning.beamDefaults` and
`WarheadSpec.armed` hold the current values; `WeaponTuningTest` pins their overlap.

## Revisions while building

The first draft of this document was written before any of it existed. These are the places the
build departed from it, and why. None of them is tuning to make a beat pass. Each one is a real
system, as shipped, refusing the draft.

| Draft | As built | Why |
|---|---|---|
| A beam turret on the pod and on the raider | A spinal mount on the pod; no beam on the raider | A torpedo arms only after about 153 m, so two ships able to torpedo each other stand at least that far apart. A beam turret reaches 128 cells (`WeaponTuning.beamDefaults`), so it falls short. The spinal mount reaches 256 cells through the same ray pipeline. The shortfall is filed as [#240](https://github.com/CrazyMan28/voidcraft-prime/issues/240). |
| One pod generator and three conduits | Two 512 W generators and a plate of 33 conduits | A ready torpedo tube draws 400 W continuously (`LauncherPowerHeatMath.demand`), a survey array 180 W, and a charging spinal mount 400 W. One warp-core generator carrying that load scrams inside 200 ticks. A network's rating is 32 W per conduit. |
| The pod at `y` 8–9 | The pod at `y` 15–21 | The Deck 6 impact's four-cell blast radius reached the draft pod, so the hit that should open Deck 6 also took the guns. |
| The raider's launcher at its frame anchor; plant at `(-5, -1, 0)` | The anchor over the plant, the mounts on the far side of the face, and a six-layer hull | Guided rounds steer at the frame anchor. In the draft the first torpedo cut the spine and silenced the raider before it could return fire. Then later rounds flew through the crater and missed the plant. |
| A 9 by 9 hull | 15 by 15 | The spinal mount fires six cells above the raider's launcher, and it has to meet armour rather than pass the edge. |
| "Disabled: its weapons are served no power and it can no longer fire" | Served no power, *and* blind, *and* Launch is refused | A torpedo tube launched with no power delivered (`LauncherPowerHeatMath.launch` ignored the allocation). "Unpowered" therefore did not mean "cannot fire", so the outcome is defined by what does stop the next round: no contact, no lock, no designation. The defect was filed as [#239](https://github.com/CrazyMan28/voidcraft-prime/issues/239) and fixed with Issue #312: a tube now launches only once it has been served its launch power, and the outcome also requires the server's combat status ([ADR-0121](decisions/0121-authoritative-ship-combat-status.md)). |

## What the in-process run substitutes

The in-process run (`CascadeEngagementTest` and its three siblings) composes production systems in
`VoidcraftBootstrap`'s phase order and runs `VoidcraftBootstrap`'s flight path on every tick. Where
it does not use a production path, it says so here.

- **Components are registered by hand.** The pod's mounts, the arrays, the brakes and the raider's
  emitter are registered with the component registry, and the plant's generators are uprated to
  512 W, instead of being discovered from placed blocks. The cascade hull's own conduits, reactors,
  thrusters and doors are discovered. The live run places every block and lets discovery author
  it.
- **Magazines are linked to their launchers when they are registered.** Production's
  `LauncherMagazineAssociationSystem.reconcile` is not composed.
- **Repair starts through `RepairSystem.start`**, with the crew member placed within reach by the
  Ship API and a crew kit standing in for a player inventory. Production reaches the same call
  through the Fabric repair gateway when a player uses a tool. The live run does that.
- **Ship motion is integrated only for beat 3.** The fake adapter integrates the published wrench
  with explicit Euler on request. The fight after the maneuver is fought at the geometry the ships
  stopped in.
- **No enemy AI.** The raider gunner is a second scripted crew member at a real seat.
- **No electronic warfare.** `ShipAlertConditions` reads `InterferenceBand.NONE`, and neither ship
  fits a point-defense mount.
