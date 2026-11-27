# USS Horizon

Owner-requested four-deck STANDARD multipurpose cruiser (#835). Original hull,
not a refit of Endeavour or a scaled Cosco. Spawn with `/voidcraftdev ship spawn horizon`
or select USS Horizon in the sandbox ship picker. The blueprint is built in
bounded sections by the existing Ship API.

## Layout and equipment

Primary hull 79 blocks long, twin nacelles extending aft to z=-43; 41 blocks
across the widest nacelle section. Four occupied decks at y=1, 6, 11, 16;
bridge uppermost. Bow +Z, port +X. A separate 7x7 assembly plate remains.

| Deck | Spaces |
|---|---|
| 1 (upper) | Captain's console, bridge stations, viewscreen, ready room, observation lounge, aft repair bay chambers |
| 2 | Quarters, medical/laboratory space, mess and storage |
| 3 | Operations, cargo racks, transporter equipment |
| 4 (lower) | Reactor and storage banks, engineering console, Lumen core, hull field machinery, starboard airlock |

Twin ladder shafts connect the decks. Physical conduits connect the deck buses.
The setup engineer caps Standard cores at the same 450 W target used for
Endeavour and Strake; no global tuning changes. Two Standard repair bays use
the existing commissioned fleet, actual hatch leaves, and physical starter lockers.

| System | Authored count |
|---|---:|
| Standard reactor cores | 16 |
| Standard storage | 8 |
| Standard shields | 8 |
| Standard hull polarization | 12 |
| Standard phaser arrays | 8 |
| Standard beam mounts | 4 |
| Standard torpedo tubes | 2 |
| Standard Nullstar launchers | 2 |
| Standard flak cannons | 4 |
| Standard point defense | 4 |
| Standard magazines | 4 |
| Standard main engines (all directions) | 50 |
| Standard lift engines | 24 |
| Standard maneuvering thrusters | 16 |
| Standard warp coils | 6 |
| Life support and gravity | 8 each |
| Cameras | 6 |
| Standard repair bays | 2 |

## Verification

- `HorizonHullTest`: deterministic blueprint, 16,931 authored blocks,
  equipment counts and face-connected power topology.
- `HorizonReadinessIntegrationTest`: real in-process discovery, shield charge,
  reactor grade, allocation, weapon readiness and Lumen.
- `PresetDroneBaysTest` and `DroneBayPocketTest`: physical feeds, lockers,
  hatch leaves and exit clearance; existing spawn/picker tests include Horizon.
- `bash scripts/horizon-live-smoke.sh`: real dedicated-server spawn, inspect
  power/shields, flight, tractor, weapon command and despawn, wired into CI.

These are acceptance checks, not claims of passing evidence. The full Gradle
suite, dedicated-server smoke and a real-client tour must pass before merging.
The client tour should check both ladder shafts, usable stations and chair,
airlock/atmosphere, cameras, all decks, actual flight/braking, weapon arcs,
repair drone launch/return, damage response and multiplayer access. Record any
failures and correct them before marking the issue complete.
