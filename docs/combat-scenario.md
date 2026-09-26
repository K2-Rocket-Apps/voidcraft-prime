# The first playable combat scenario (Issue #171)

This is the scenario definition Issue #171 asks for, written before the scenario was built. It names
the two ships, what each carries, who crews them, where they start, and the sixteen beats in the
order a player meets them. The evidence that each beat happens — or exactly why it does not — is in
[`verification/issue-171-combat-scenario/README.md`](../verification/issue-171-combat-scenario/README.md).

Nothing here is balance. The scenario proves the loop runs end to end on production systems. It does
not claim the fight is fun, fair, or tuned.

## The two ships

### *Resolute* — the player's ship

This is Issue #31's canonical multi-deck hull, `DevCascadeHull`: 13 by 13 by 9 cells, six decks, and a
two-layer port flank (armour at `x = 0`, plating at `x = 1`). It carries:

- two power trunks and a Deck 1 plant of four reactor cores;
- life support, and the armed Deck 6 blast door;
- four maneuvering thrusters facing `+Z`.

For this scenario it gains a **port weapons pod**, built outside the port armour so the ship's own
hull does not stand in its line of fire (ADR-0028 D3, as amended by #226):

| Component | Cell (ship-local) | Faces |
|---|---|---|
| Pod generator | `(-1, 8, 1)` | — |
| Pod conduits | `(-1, 9, 1)`, `(-1, 9, 2)`, `(-1, 8, 2)` | — |
| Beam mount | `(-2, 9, 1)` | `-X` (port) |
| Torpedo launcher | `(-2, 9, 2)` | `-X` |
| Torpedo magazine | `(-2, 8, 2)` | holds 4 torpedoes |
| Survey array | `(-2, 8, 1)` | `-X` |

It also gains two **braking thrusters** facing `-Z`, so the pilot can stop the ship as well as start
it. The existing port shield emitter at `(4, 9, 2)` covers the `PORT` region.

Four consoles stand on Deck 1: Helm, Tactical, Engineering, and Damage Control.

### *Raider* — the enemy

The Issue #31 torpedo boat, grown into a warship. It has an armoured box hull, 9 cells tall by 9 deep
by 4 thick:

- `x = -1` is armour and `x = -2` is plating;
- behind those sit two further plating layers;
- `y` runs from -4 to 4 and `z` from -4 to 4.

Its forward face (`+X`) looks at the *Resolute*. Its mounts stand proud of that face:

| Component | Cell | Faces |
|---|---|---|
| Torpedo launcher | `(0, 0, 0)` — the frame anchor | `+X` |
| Beam mount | `(0, 0, 2)` | `+X` |
| Survey array | `(0, 0, -2)` | `+X` |
| Shield emitter, `STARBOARD` region | `(0, 1, 0)` | `+X` |
| Power spine | conduits along `y = -1` at `x = 0`, then aft through the hull to a generator at `(-5, -1, 0)` | — |

The raider's plant, its spine, and its weapons are what a hit has to reach to disable it. It has one
console: Tactical, inside the hull.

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
flown its maneuver and stopped. It then stands off the *Resolute*'s port beam at the torpedo's
arming run (`CascadeHarness.armingRunMetres`), on the bearing of the Deck 6 port armour cell
`(0, 11, 4)`, facing it. At that range:

- both ships' beams, which run along their mounts' own axes, cross the other's hull;
- both ships' torpedoes arm on the tick their path reaches the other's face.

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
6. **Fire a beam and see it leave the ship.** Fire W1 (`weapon.request_fire`) aims along the beam
   mount's own forward. A `WeaponFireEvent` records a tracer from the mount to the raider's face.
7. **Launch a torpedo and watch it fly.** Launch L1 (`launcher.request_launch`) names the gunner's
   designation (#235). A round enters the projectile registry and closes on the raider tick by tick.
8. **See the enemy's shields react to both.** The raider's `STARBOARD` region records a
   `ShieldImpactEvent` for the beam and one for the torpedo.
9. **See a shield collapse or be bypassed.** The torpedo overflows what the region holds, and it
   collapses. Energy reaches the hull.
10. **See hull damage on the enemy.** The raider's armour cells are gone.
11. **Take return fire and see your own shields react.** The raider gunner designates the
    *Resolute*, locks, and launches. The *Resolute*'s `PORT` region records the impact.
12. **Receive understandable alerts.** The *Resolute*'s bridge and ship alerts name each of these:
    an incoming launch, a shield impact, a hull breach and decompression, and a starved thruster.
    Each reaches only the seats the permission table entitles.
13. **Experience a real subsystem consequence.** The return torpedo opens Deck 6 port to vacuum and
    destroys the critical conduit. The aft power run splits onto a network with no generation. The
    port thruster is `POWER_STARVED`, and Helm's feasible actuators fall. This is Issue #31's cascade,
    now caused by an enemy crew rather than a scripted boat.
14. **Repair or recover.** The damage controller takes the conduit task the damage commit minted
    and repairs it through `RepairSystem`. The conduit block is re-committed, discovery re-authors
    it, the power graph rejoins, and the port thruster is fed again.
15. **Keep fighting.** The gunner fires the beam again once it has recharged and cooled, and
    launches again.
16. **Reach a meaningful outcome.** The raider is **disabled**: its weapons are served no power and
    it can no longer fire. Read from its own allocation, not from a health bar.

## What "done" means for each beat

A beat is demonstrated only when committed authoritative state proves it: a registry, an
allocation, a published topology, a projectile registry, a shield bank, a block sample, a lock
registry, a ledger. An event the scenario raised itself does not count. The in-process run asserts
every beat on every `./gradlew build` (`CascadeEngagementTest`). The live run
(`scripts/combat-scenario-smoke.sh`) asserts the beats a headless dedicated server can show, from
its own `inspect` output. The verification record lists every beat against both runs, and names
what each run cannot show.
