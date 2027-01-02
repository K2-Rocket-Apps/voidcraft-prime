# VOIDCRAFT PRIME

Voidcraft Prime is a mega-scale multiplayer starship simulator built inside Minecraft. Its ships are not menus
or health bars: they are moving, multi-deck block structures whose propulsion, power, atmosphere, shields,
weapons, sensors, damage, and crew workflows affect one another.

A hit is a chain of physical and operational consequences. A torpedo strikes a directional shield, penetrates
armour, removes hull blocks, opens a compartment to vacuum, severs a conduit, depowers a maneuvering
thruster, changes the ship's real force and torque envelope, raises local alarms, and gives Damage Control a
physical repair task. The bridge reports those real failures to the crew.

> **Current status (`develop` at `cca1fa3d2`, 2026-12-30).** Phases 0–12 are checked complete in the
> canonical [`VISION.md`](VISION.md) roadmap. Phase 13's Earth crossing, planet visuals and transfer issues (#39, #40,
> #41) are closed; Luna and Mars (#870) are still open. `voidcraft:space` is live, with zero gravity, a per-player
> sky, data-driven content, and moving, crewed ships. Power, propulsion, shields, weapons, sensors, atmosphere,
> transporters, repair drones and physical repair run through the shared server-authoritative systems. The two-side
> `/vcmatch` runtime exists, but Fleet Battle's
> **M1 live multiplayer/NPC-crew exit gate is not passed**.
> Lumen has a powered ship computer, station-checked actions, and local/cloud client models;
> the Windows real-client harness has run, but human voice use is not yet qualified.
> A pilot asks to enter or leave orbit from the Helm at Earth, Luna or Mars (#39, #41, #870). The crossing is
> **staged, not seamless**: the ship flies herself onto the orbit (ADR-0181), then the client changes dimension. The
> Helm's star map plans knowledge-gated routes (#42), and the warp drive (#43) flies their warp legs. Crash **damage
> is on by default** for ground crashes, rams, scrapes, structural shock, crew effects and kinetic shields. NPC crew
> and enemy AI are not built.
>
> **Valkyrien Skies still moves every ship, and players still need it.** On 2026-12-22 the project decided to replace it
> with Voidcraft's own ship engine ([ADR-0183](docs/decisions/0183-voidcraft-owns-its-ship-engine.md), #1048). Phase 1 of
> ten is in progress and changes no gameplay: see [Ship engine](#ship-engine). The `VISION.md` checkboxes are the
> authority; this README describes **merged `develop` only**, not features in open pull requests.

## What exists today

PR #735 adds consistent first-person picking, validated ship-local console reach and footprint-based deck
support. Its real Minecraft qualification is recorded in
[the moving Endeavour evidence](verification/moving-endeavour/README.md).

Local artificial-gravity rear/front F5 cameras and the local avatar now share the deck frame (#742), including
collision-shortened camera booms and gravity loss/reactivation. Remote avatars retain their existing orientation.
[Client captures, tests and qualification limits](verification/gravity-f5/README.md) record the evidence.

The file counts cover the PS-01 branch at `e20f5f524`, including `develop` through
`38a2b1847`. The commit count covers that revision of `develop` alone.

| Measure | Count |
|---|---|
| Commits on `develop` | **3,042** through `38a2b1847` |
| ADR Markdown files in `docs/decisions/` | **201** |
| Java files under `modules/` | **4,251 production** (`src/main`) and **2,279 test-source** (`src/test`) |
| Blockstate JSON definitions | **258** |
| Top-level directories under `verification/` | **185** |
| Tracked files under `scripts/` | **226** |

| System | State | Evidence |
|---|---|---|
| Collision discovery, witnessed contact, and configuration | Implemented **with crash damage on by default**: bounded immutable physics steps feed a server-side swept occupied-cell contact finder and response verifier (including delayed Classic reactions). `CollisionConfig`, the energy-conversion contract and `ContactMath` supply the settings and patch kinematics. The durable contact episode book admits one pulse per crash and reconciles its joule ledger. Operators can inspect retained witnesses and episodes, read collision counters and tick costs, and join episode lifecycle events to a Bug Recorder export (#662). The six implemented collision gates (ground crash #651, ship ram #669, scrapes #676, structural shock #679, crew effects #681, kinetic shields #672) default on with a default 1 EU per 1,000 J calibration (owner decision D-18); the other three gates are not built. Gentle contact on a pad, while docking, or just after a spawn or teleport is not a crash (#664), and claims, match sides and ship ownership decide who may ram whom (ADR-0178). A crash makes sparks, debris and sound (#683, #684), and the Helm shows a collision warning and the last impact (#685). Crash problems are still open on this engine, for example #1005 to #1008; the [ship engine](#ship-engine) plan replaces how ships collide | [Collision reference](docs/collisions.md), [Reading a collision](docs/dev-commands.md#reading-a-collision), [live witness verification](verification/collision-witness/README.md); #645, #646, #647, #660, #662; `scripts/collision-range-smoke.sh a4-ground a4-ships` |
| Hull surface index for contact sampling | Implemented on demanded hulls, including Cosco: per-section occupied/exterior cells, explicit `UNKNOWN`/`STALE` results, and incremental invalidation on changes/damage. Collision witness discovery (#645) and the ground and ram crash-damage planners read it | ADR-0164, #661 (PR #721), #645 (PR #730); `HullSurfaceIndexCapitalTest` (`capitalScenarioTest`) |
| Bug Recorder: recording, reproduction steps, bug-report ZIP, replay | Implemented (phases 1 to 3): console presses, block use, payloads and allowlisted commands recorded on the client; the server trace (submits, drains, presses, fire results) for the integrated owner or a level-4 operator, joined by action id; steps, a versioned replay file and a ZIP; a replay runner that compares outcome chains and never claims determinism. Ship-state restoration, world snapshots and multiplayer reproduction are not built | ADR-0159; `scripts/bug-recorder-smoke.sh` (26/26 on 2026-11-07) |
| Ship identity, Ship API, VS adapter, block placement | Implemented and composed. Valkyrien Skies types are used only in the two VS adapter modules. Phase 1 of the [ship engine](#ship-engine) plan moves the last code that used those adapters' own classes behind the Ship API. A respawned player keeps one Valkyrien Skies identity, so their client's ships stay in step with the server, and every player tracking a ship is sent the same ship-data changes, so a newly built hull is drawn whole for every player. A thrust command the game thread stops replacing (a stalled server) switches to weight support and bounded spin braking after 15 physics steps, and the Helm flies on the body's latest pose and velocity even while her actuator set changes every tick (#599) | ADR-0006/0007/0008, ADR-0145, ADR-0146, ADR-0167; `scripts/dev-ship-spawn-smoke.sh`, `scripts/ship-launch-repro.sh`, `scripts/multiplayer-ship-sync-smoke.sh`, `scripts/multiplayer-ship-columns-smoke.sh` |
| Far hulls and served distant ground | Ships in plain sight beyond Valkyrien Skies' load distance drawn from a coarse outside shape and a streamed pose, in space and on surfaces (never a cloaked hull, no chunk ticket); distant-ground pages served by the server for dedicated servers, other dimensions and flat worlds | ADR-0182, #999, #1002; [`docs/far-hulls.md`](docs/far-hulls.md); `/voidcraftdev farhull gallery` |
| Component registry, incremental discovery, spatial index | Implemented and composed | ADR-0009/0010; 25,000-placement convergence fixture |
| Thrusters, main engines, force/torque, control allocation | Implemented, block-placed and fixture-authored. The three Endeavours climb and sink on their full lift while holding themselves level, braking with gravity and their dorsal mains; every Helm has FINE HOVER, the steady 10 m/s hover every other hull keeps by default. Crew walk, sit, place blocks and work every console at 110 m/s vertical | ADR-0011/0014/0046, ADR-0064 Amendment 1; `scripts/block-built-flight-smoke.sh`, `scripts/moving-endeavour-smoke.py --vertical` |
| Power conduits, generation, storage, allocation, breakers | Implemented, block-placed | ADR-0012/0016/0047; `scripts/power-block-flight-smoke.sh` |
| Reactors, heat, coolant, overload, recoverable cascades | Implemented | ADR-0017 |
| Six-quadrant shields, frequency warfare, overcharge, collapse | Implemented; a placed emitter helps the face of the hull it is on, and a face's capacity is the sum of its emitters' classes. The full sparks/fire spectacle chain is partial | ADR-0013/0021/0022/0048 (and its Amendment 1); `scripts/shield-emitter-stacking-smoke.py` |
| Bridge stations: Helm, Engineering, Tactical, Science, Captain, Damage Control | Implemented on a shared session/lease/permission protocol. The Captain's console is the Master Systems Display, an oversight view of the whole ship, with a few controls of its own: the main viewer, the crew page, the warp panel, the drones' emergency recall and the authorization for involuntary transport. Damage Control lists tasks, and repairs stay physical. Tactical opens a holographic console (Battlespace holotank, Target with a live track camera, a Weapons fire control board, Defense, and a View through the ship's own exterior cameras); the classic panel is kept for one release | ADR-0018/0019/0050, ADR-0135 Amendment 3; `scripts/station-binding-smoke.sh`, `verification/tactical-holo/capture.sh` |
| Command seats: command chairs, the single-seat Halcyon, seated input, the seat hologram rig | Implemented. Halcyon's fighter profile uses mouse steering, independent assists and real thrusters through Helm/allocator. PR #530 revises turn response, adds F4 exterior FPV and F12 camera angles, and provides six control styles in `scenario halcyon-flight`; PR #541 adds six more in `scenario halcyon-flight-2` and fixes computer handoff. Qualification is tracked in the flight verification record. Capital controls remain separate | ADR-0129 to ADR-0132, ADR-0140; [`docs/halcyon.md`](docs/halcyon.md), [`docs/command-experience.md`](docs/command-experience.md), [`flight verification`](docs/halcyon-flight-verification.md) |
| Holographic consoles, Tactical target page, hull silhouettes | Implemented client surfaces | ADR-0131/0134/0135; [`docs/holographic-consoles.md`](docs/holographic-consoles.md) |
| Beam, spinal, phaser-array weapons and the authoritative fire pipeline | Implemented and composed | ADR-0028/0029/0071; `scripts/block-built-weapons-smoke.sh` |
| Flak cannons (LIGHT to STRATEGIC, five classes) | Implemented through the authoritative Tactical fire pipeline with physical shells, proximity/contact/timed fuses, bounded blast, grade-specific turret presentation and a Barrage from CAPITAL up. FIRE ALL, ENGAGE ALL and mount-list firing were fixed after initial integration; a later client renderer fix prevents capital barrage buffer-format crashes. These merges do not certify the full alpha combat gate | #716, PRs #718, #722 and #729; [flak design and verification](docs/superpowers/specs/2026-11-16-flak-cannon-design.md) |
| Nullstar capital weapon and ship impacts | Implemented. Ship impacts now work through bounded hull blast shells instead of losing most energy to the world. An **off-by-default, ship-wide** Tactical toggle allows ENGAGE ALL to include Nullstar; ordinary station permissions and interlocks still apply | ADR-0165, PRs #725 and #728 |
| Guided torpedoes, magazines, launchers, point defense | Implemented; an unpowered tube refuses to launch (#239) | ADR-0037/0049; `scripts/torpedo-cascade-smoke.sh` |
| Physical damage, layered armour, block/component destruction | Implemented, with bounded mutation budgets | ADR-0020/0027/0054 |
| Vanilla explosion ingress (TNT, creepers) against shields and hull | Implemented; live two-ship acceptance passes | `0064-generalized-shield-damage-boundary.md`; `scripts/shield-boundary-tnt-smoke.sh`, run in CI for internal pull requests |
| Atmosphere: compartments, pressure, oxygen, life support, breaches | Implemented and composed | ADR-0032/0033/0034 |
| Decompression forces, powered bulkheads, airlocks and pressure interlocks | Implemented; live residual client verification for the placed doors is still pending | ADR-0035/0049 |
| Damage control: fires/hazards, physical repair, emergency cabling | Implemented. Combat damage carries its attacker (#120), and a ship no claim names is open to damage by default; `-Dvoidcraft.damage.unclaimed=protected` refuses it instead | ADR-0036/0038, ADR-0067 D6; [`docs/damage-protection.md`](docs/damage-protection.md) |
| Repair drones: three classes, physical bays, automatic and manual dispatch, Damage Control's drones tab | Implemented (epic #777, whose last issue #784 is still open). A drone works a Damage Control order through the same repair path as a crew member's tool, spends real plates from its bay, and plans its own route round the hull. Fitted on all five Endeavours, the Strake, the Bastion, the Horizon and the Aeternum. Disabled in a Fleet Battle | ADR-0172, ADR-0173; [`docs/drone-navigation.md`](docs/drone-navigation.md), [`verification/repair-drone-live/`](verification/repair-drone-live/README.md) |
| Sensors, per-observer knowledge, locks, EWAR, jamming, decoys | Implemented | ADR-0031/0039/0040/0041; `scripts/block-built-sensor-smoke.sh` |
| Tractor beams: hold, pull, push, tow, dock | Implemented | ADR-0072/0073/0081; `scripts/block-built-tractor-smoke.sh` |
| PS-01 Aegis personal shield projector | In qualification under #1080 and #1081. Craft and charge a handheld field, carry a pistol in the other hand, and use the rebindable Aegis control to deploy. | [ADR-0195](docs/decisions/0195-personal-projector.md) and [multiplayer evidence](verification/ps01/README.md) |
| Handheld phasers (pistol, rifle), energy cells, the armory rack; energy weapons that harm the people on their line | Implemented. Every setting, stun included, is a physical shot through the ship damage rules; a body stops what would kill it and the rest goes on; ship beams now harm exposed players and crew in rooms they break into. Held in both hands with the barrel along the look, the beam leaving the drawn emitter, a rifle scope (2x/4x/8x) and a switchable holographic sight. Models, animations and sounds are not yet judged by the owner | ADR-0149 and its Amendment 2; [`docs/handheld-phasers.md`](docs/handheld-phasers.md), `verification/phaser-handling/capture.sh` |
| Hull defense: hull polarization, emergency breach fields, active camouflage, full cloaking, the Defense Console | Implemented and fitted on all five Endeavours, the five Resolutions, the Strake, the Horizon, the Bastion, the Thessaly, the Concordance and the Aeternum (the Horizon has no cloaking device). Polarization takes damage after shields and before blocks, and resists tractors; breach fields seal holes whenever she has power, until shot down; under camouflage outsiders see a moving ghost, under the cloak nothing, while the server decides who is aboard and sees her. Hidden on vanilla, Sodium and Sodium with Iris (shaders off); a modified client could still draw her | ADR-0148; [`docs/hull-defense.md`](docs/hull-defense.md); `verification/hull-defense/capture.sh`, `scripts/hull-defense-multiplayer-smoke.sh`, `scripts/hull-defense-server-perf.sh` |
| Transporters: core (five classes), pad, emitter, pattern buffer (four classes), brig receiver, inhibitor (five classes), holographic projector table (four classes), communicator, personal scrambler, transport beacon, the Transporter Operations console | Implemented and tested in process: pad-to-pad, ship-to-ship between moving ships, groups, shield paths and transport windows (requested from the console, approved by the other ship's Tactical or her policy, closed when the transport ends), distant destinations held loaded, a crash-safe journal, landing markers in any room (named by the ship's builder, a vacuum room offered only with the operator's acknowledgement), recall with consent by communicator (its overlay, cell and revocation) and the CREW SIGNALS tab, emergency extraction on an unstable lock, life signs by scan, transporter scans with quantized life-sign tracks and pattern locks, boarding by the server's rules into rooms a side knows (never a reactor room or by a station in a match), room-scoped inhibitors with OFF, HOSTILE ONLY and LOCKDOWN, located intruder alerts, the hologram (Technical, Cutaway and Physical) with the plan's camera, pan and focus, a contact ring and a list view, and its projection over the console or a projector table, the cinematic (the passenger's shader dissolve, the beam's looks, ribbons and particles, animated cores, pads, emitters and buffers) and its sounds with the cores' loops, and Lumen's tools; fitted on all five Endeavours, the five Resolutions, the Strake, the Horizon, the Bastion, the Thessaly, the Concordance and the Aeternum; involuntary transport on a held pattern lock to a brig receiver's field or open space, with its warning, immunity and the Captain's authorization (off by default); suited deployment into open space, stations and derelicts as destinations, and transport beacons on a ship or in the world with extraction from them; the console offers only the ships her sensors hold, with why one cannot be chosen, and lands on a friendly ship with no pad at a landing site. Live runs, all under Xvfb on 2026-11-07: `verification/transporter-tour/` (an integrated server, 20/20: the SHIPS tab from her sensors, a click on the hologram's ring, the workflow guide, a lock, the shield refusal, windows on both ships' faces, ENERGIZE SELF onto the Strake's pad); on dedicated servers, `scripts/transporter-ship-to-ship-smoke.sh` (two clients, 21/21: a beam onto the Strake while she flew and turned, landing within 0.15 m of her pad in her own frame, watched by a bystander whose client drew the dissolve), `scripts/transporter-same-ship-smoke.sh` (the Bastion's pad 1 to pad 4 by the console's keys, 16/16), `scripts/transporter-recall-smoke.sh` (two clients, 17/17: home from open space onto the flying Endeavour, refused through the Strake's shields, home once they fall) and `scripts/transporter-crash-recovery-smoke.sh` (killed at all five journal fault points, 31/31); `verification/transporter-hologram/` (plan 6.11) photographs the hologram in every mode at 1920x1080, Cutaway deck by deck (16/16) | ADR-0152 to ADR-0157 (ADR-0152 Amendments 1 to 27); [`docs/transporters.md`](docs/transporters.md); `TransporterSameShipIntegrationTest`, `TransporterShipToShipIntegrationTest`, `TransporterRecallIntegrationTest`, `TransporterPersonnelSensingIntegrationTest`, `TransporterInvoluntaryIntegrationTest`, `TransporterSpaceDeploymentIntegrationTest`, `TransporterStationIntegrationTest`, `TransporterBeaconIntegrationTest`, `TransporterSensedShipsIntegrationTest`, `InhibitorFieldsTest` |
| Appearance tool: restyle placed blocks, one or an area at a time, without changing them | Implemented. Looks are stored with their chunks, decided by the server, drawn by the vanilla chunk mesher (not under Sodium), and follow Valkyrien Skies ships | ADR-0146; [`docs/appearance-tool.md`](docs/appearance-tool.md), `verification/appearance-tool/capture.sh` |
| Client surfaces: combat HUD, Tactical console, tactical plot, ship alerts, viewscreens, hull camera, MSD, IFF overlay | Shipped | ADR-0045/0050/0052/0056/0061/0078/0094 |
| Combat and ship audio | Recorded, CC0-source sound set for flak, beams, phasers, Nullstar, hull damage, alerts, turrets, ambience, doors and airlocks, with a client **Use old sounds** switch. Shield sounds were deliberately left unchanged; audio quality is not a blanket finished-polish claim | PR #726; [audio source licences](docs/audio-sources.md), [combat audio](docs/combat-audio.md) |
| Component classes (light/standard/capital), capital armour | Implemented | ADR-0070 |
| Supercapital and strategic component classes, their armour and plate, a graded power trunk; the capital Nullstar rebalanced to 100,000 EU; USS Endeavour 4 and 5 (refits) and USS Thessaly and USS Concordance (original ships) | Implemented and tested in process; drones stay three-class. All four ships spawned live on a client-free dedicated server (`scripts/five-class-dedicated-smoke.py`, `verification/adr-0174-five-class/`); Nullstar wave-node reach is follow-up research (#843) | ADR-0174, epic #838; [`docs/component-classes.md`](docs/component-classes.md), [five-class plan](docs/design/five-class-expansion-plan.md), [`docs/uss-thessaly.md`](docs/uss-thessaly.md), [`docs/uss-concordance.md`](docs/uss-concordance.md) |
| Hangars, shuttles, escape pods | Implemented but **developer-gated** (`-Dvoidcraft.devCommands=true`, permission level 4) | ADR-0076; `docs/hangars-and-shuttles.md` |
| Turbolifts, artificial gravity, inertial dampers, lift engines | Implemented. Since Issue #513 the field is judged from the walker's feet in her frame, so crew stay aboard under way (live: walking held to 152 m/s and beyond; the old rule released at 39 to 59 m/s) | ADR-0064/0075/0079; `scripts/crew-speed-smoke.sh` |
| Ship automation: ENGAGE ALL, PURSUE & DESTROY, return fire, autopilot, kept Helm courses | Implemented through the production station pipeline; not AI | ADR-0077/0087/0091/0093/0096/0098/0100/0106 |
| Automation Console: every automation's state, per-ship Return Fire and course-keeper switches, crew-made WHEN/IF/THEN rules | Implemented. Rules use a closed vocabulary of existing station commands, pressed from the ship's own consoles and never over a crew member; saved per ship. Return Fire and custom rules are off in a Fleet Battle. Fitted on all five Endeavours, the five Resolutions, the Strake, the Horizon, the Bastion, the Thessaly, the Concordance and the Aeternum. Not yet run in a real client | ADR-0147; [`docs/automation-console.md`](docs/automation-console.md); `scripts/automation-console-smoke.sh` |
| Survival ship ownership and crew | A player who assembles a ship owns it. A level-4 operator can commission an unclaimed ship that is not a scenario or match ship. `/shipcrew` invites, roles, and transfers. An owned ship enforces those permissions. Fleet Battle does not read the record. The Captain console's Crew tab and the Voidcraft menu's Crew invitations page call that same service. The security smoke's saved logs were rejudged 15/15; the script process itself exited 1 before that judge was on disk. `scripts/survival-crew-gui-smoke.sh` checks the crew page and the inbox | ADR-0160; [`docs/survival-ownership.md`](docs/survival-ownership.md) |
| Survival economy: sell anything to the server, the auction house, prices from one anchor | Implemented. Any item the server buys sells through `/sell` (a chest sold on close), `/sell hand` or `/sell all`; about eighty raw goods are priced by hand against the mining hour (1,000 cr by default), and everything else from the server's own recipes plus a 5 to 9% bonus that differs per item; tooltips and `/worth` show the price. The server pays full price up to a daily allowance and a fifth after it; players list stacks on `/ah` at their own prices and the server takes none. Every trade is journalled and committed only once the player's save file, read back from disk, includes it, so a crash neither duplicates nor loses an item or a credit. Ships are priced in mining hours; the shipyard that sells them is SY2 #816. Survival only; no `/pay` | ADR-0196; [`docs/economy.md`](docs/economy.md); `VanillaPricesRegistrationTest`, `EconomyDeskTest`; `scripts/survival-economy-smoke.sh` |
| Ship Assembly Core | A craftable utility opens a server-owned assembly summary. Structure scanning, preview and assembly are not yet available; Confirm is disabled | [`docs/ship-assembly.md`](docs/ship-assembly.md) |
| Ship computer (Lumen): computer core and station, a server-checked tool catalog, whole-ship control by yielding console claims, a client-side agent with local or cloud models, voice by push-to-talk or an optional local wake word ("Lumen, raise shields") | Implemented. Every ship her own computer and conversation (ADR-0141): every action is a station command from the speaker's console or the ship's own computer seat, which gives way to any crew member and keeps her orders running after the speaker leaves; nothing runs a model on the server. Its 72 tools also reach the warp drive, star-map routes, planet orbit, hull defense, repair drones, the Automation Console's switches, doors, airlocks and breakers (2026-11-28); it never starts an involuntary transport or stands in for anyone's consent. Exercised in a real client on Windows (`verification/lumen-live/`); no person has spoken to it yet | ADR-0136/0137/0139/0141; [`docs/lumen.md`](docs/lumen.md); `./gradlew lumenLiveEval`, `python verification/lumen-live/run.py` |
| Shared crew work board | Implemented as the one task board that crew, automation and enemy command will share. NPC bodies and pathfinding (#45) are not built | ADR-0112; `scripts/crew-work-smoke.sh` |
| Streamed capital hulls: USS Cosco (1,180,244 blocks) and USS Tempest (243,709 blocks) | Implemented; measured tick and frame cost, before and after | ADR-0069/0082/0085/0089/0110; `docs/uss-cosco.md`, `docs/uss-tempest.md` |
| Matches (`/vcmatch`): two sides, a fixed arena, seats, boarding, role kits, results | Implemented as the production match runtime. Each participant is put at their own console with their seat's kit and given everything back after (#316); NPC crew in unheld seats (#336) and the M1 exit gate (#320, a multi-client live match) are still open | ADR-0120 (accepted), ADR-0122 to ADR-0125, ADR-0142 (Lumen off in a match), ADR-0143; [`docs/fleet-battle.md`](docs/fleet-battle.md); `scripts/match-loop-smoke.sh`, `scripts/match-block-guard-smoke.sh`, `scripts/match-crew-smoke.py` |
| Space dimension, sector lattice, celestial registry, space content, vessels | **Phase 12 complete** ([#37](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/37), [#38](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/38); both checked in `VISION.md`). `voidcraft:space` is live with zero gravity and a per-player sky. Content is realized near players and vessels are built from templates. Ships fly across sector lines under their own Helm, and warp (#43) and the planet handoff (#41) move them further. The sector lattice's own relocation step is still `ShipRelocationPort.unsupported()` | ADR-0025 (accepted), ADR-0107, ADR-0109, ADR-0111, ADR-0113; `scripts/space-content-smoke.sh`, `space-realization-smoke.sh`, `space-discovery-smoke.sh`, `vessel-spawn-smoke.sh` |
| Planet, orbit and surface transitions | **Production, staged** ([#39](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/39), [#41](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/41)): Earth's six faces map to six Overworld regions and Earth binds itself; a pilot asks with `/helm orbit enter|leave|cancel` (`nav.planet_transition`, the same command automation sends), the server refuses by name or inserts her into upper orbit from up to 290 km out, and climbing past 46.5 km releases her. Each crossing is one journalled, recoverable native move carrying crew, non-player passengers, cargo, components, power and velocities exactly once; the crew sees each stage on the HUD and loading screen. Hulls up to 4,096 blocks: all three Endeavours fly up from the ground and back down under their own Helm, two players aboard, hover climbing and sinking at up to 200 m/s in clear air, each arrived hull held at rest until her artificial gravity holds the crew she carries; the client still changes dimension. The Strake and anything larger cannot cross. **Luna and Mars** have surface worlds and the same handoff: a warp to either ends in its orbit, and an Endeavour landed on both in a Windows singleplayer client on 2026-12-21. Their terrain comes from a downloaded real-data set, or is generated without one. A dedicated server, two clients and the way back up are not yet shown there ([#870](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/870) is open) | ADR-0163, ADR-0170 (its Amendment 1 and A7), ADR-0176 (proposed); `scripts/planet-transition-smoke.py --production` (two clients), fault matrix, `scripts/endeavour-planet-smoke.py` (two clients, all three Endeavours), [`verification/issue-870-luna-mars/`](verification/issue-870-luna-mars/README.md) |
| Stellar heat and radiation | Implemented and **on by default**: stars heat a hull and dose her crew by distance, with sheltered zones round the Cradle, the default arrivals and the match arena; solar flares, radiation belts, planetary shadow, re-entry heating and room temperatures; raised shields block part of it for power. Its cost inside a live server's tick is not measured yet | [`docs/environment.md`](docs/environment.md), [ADR-0180](docs/decisions/0180-environmental-simulation-engine.md) |
| Distant terrain (level of detail) | Implemented for the main view in singleplayer terrain worlds, **off by default** ([#998](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/998)): Voidcraft → Graphics → Distant Terrain draws land out to 192 chunks at most, from saved terrain where there is some and from the world generator elsewhere. Not on dedicated servers | [`docs/distant-terrain.md`](docs/distant-terrain.md) |
| Planet and moon visuals: categories, level of detail, culling, day and night, diagnostics | **Implemented** ([#40](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/40)): nine surface categories over one renderer and shader, each composing with atmosphere, clouds, rings, a spin and tilt (retrograde, sideways, none, or locked to a planet) and a data-driven night side; a client level of detail by pixels across (`DISC`, `SIMPLE`, `FULL`, with hysteresis) and conservative off-screen and occlusion culling, both capped by Fast graphics, the viewscreen's reduced pass and `-Dvoidcraft.space.bodyDetail`; one decision (`CelestialPlan`) feeds the picture and the diagnostics (`/voidcraftsky`, `/voidcraftdev space bodies`); every turn is the server's game time alone, so two clients and a client that rejoins agree to under a thousandth of a radian. The sky stays inside its network budget (a nine-body system is 543 bytes). Live on an RTX 4070 in vanilla, Sodium, and Sodium with Iris (shaders off); no surface, city lights or storms | ADR-0168; `scripts/planet-visuals-live.py`, `scripts/planet-two-clients-live.py`, [`verification/issue-40-planets/`](verification/issue-40-planets/README.md) |
| Navigation: destinations, charts, routes, the Helm star map | **Implemented** ([#42](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/42)): the Galaxy > Region > Star System > Planet/Moon > Orbit > Surface Target hierarchy as validated, versioned charts over the celestial registry (the shipped charts: Sol with Mercury, Venus, Earth, Luna and Mars, Alpha Centauri, Barnard's Star, Vael, and in the Andromeda galaxy Ilith and Veyra, seven lanes, of which Vael to Ilith is flown by Transwarp alone, ADR-0194); each ship's own charts, which disclose hazards, obstacles, anomalies, security and faction only as surveyed and otherwise say unknown or suspected; FASTEST and SAFEST routes planned on the server (bounded A*, p95 1.5 ms at the registry's caps) with distance in a named frame, time, warp and energy estimates; a route confirmed only by the Helm's leaseholder and stale when the charts lose a place; and the Helm's STAR MAP with a text list, which also draws the ships her sensors hold, a body's painted cube turning, overboard markers and GO THERE. Warp legs, between stars and in-system jumps to a planet, are flown by the warp drive (#43) | ADR-0169, ADR-0194; [`docs/navigation.md`](docs/navigation.md); `/voidcraftdev nav` |
| Warp drive: charge, confirm, engage, subspace transit, abort, resume, return, arrival, hazards | **Implemented** ([#43](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/43)): a pure state machine with named refusals; warp coils (five classes) on ship power with heat and cooldown, fitted on the five Endeavours and five Resolutions, the Strake, Horizon, Bastion, Thessaly, Concordance and Aeternum; three drives, Warp on the coils alone and Transwarp and Riptide each needing its own drive core (five classes, fitted on every Endeavour and Resolution), flown at a warp factor 1 to 9 the crew choose up to their class's top (ADR-0185); a warp scanner (five classes, fitted on every Endeavour and Resolution) that reads other ships' forming fields and wakes by class, never a ship her stealth hides, and the Helm's INTERCEPT to the end of a read field's lane (ADR-0186), drawn on the Helm's warp scanner page; the slipstream chase, SLIPSTREAM, in which faster ships catch one in warp and break into her bubble together, told ahead with a shake to every crew in it, and ride on with her, held still (ADR-0187), ordered on the Helm's chase page; in transit her planet, far planet and solar system scanners survey the end of her lane from the charts only, in a share of the trip set by their class, saved in her survey log and kept if she drops out, drawn on the Helm's survey page (ADR-0193); transit as two fenced native moves through a subspace corridor with the destination's chunks built first; riders carried, and anyone who steps out of the bubble left at the lane point with MAN OVERBOARD and a star map marker; a journal and recovery by observation; data-driven lane hazards; in-system jumps that drop out beside a planet and go on into its orbit (ADR-0171 Amendment 4); the warp panel on the Helm, Engineering and the Captain's console, `/warp`, Lumen's tools; an emergency override that preserves physical limits (Amendment 5), and a turn onto her heading as she charges; a bow and bubble round her, warp space from her bridge, one entry and one exit sound from where each ship is, and a Warp camera (=) to watch her from outside; look-to-pick of stars and planets. The client snaps the hull to a new warp pose ([#791](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/791)). Open at the time of writing: a few real-client runs ended in a server watchdog kill shortly after an arrival (PR #759) | ADR-0171, ADR-0185, ADR-0186, ADR-0187, ADR-0193; [`docs/warp.md`](docs/warp.md); `verification/issue-43-warp/live/warp_live.py`, `verification/warp-visuals/capture.sh` |
| NPC crew, enemy AI | **Not built** (Phases 15–16, #45–#47) | `VISION.md` Phases 15–16 |
| Cluster, realms, distributed ship/player handoff | **Proposed contracts only.** ADR-0102 is accepted for the ownership boundary and the single-server Public Alpha. ADR-0103/0104/0105 are Proposed with no composed runtime | `docs/architecture/ISSUE_GRAPH.md` |

**Hulls you can build today.** `/voidcraftdev ship spawn <name>` builds each of these:

- `endeavour`: the USS Endeavour, with a bridge holding every console role and a main viewscreen. `endeavour2` to
  `endeavour5` are the same hull refitted with capital, standard, supercapital and strategic systems;
- `resolution` through `resolution5` build the [USS Resolution](docs/uss-resolution.md) in five variants.
- `cosco` builds the million-block [USS Cosco](docs/uss-cosco.md).
- `strake`: a standard escort; `horizon`: a four-deck standard cruiser; `halcyon`: a single-seat runabout;
- `bastion` and `tempest`: capital warships; `thessaly`: a supercapital battlecruiser; `concordance`: a strategic
  flagship; `aeternum`: a strategic dreadnought that [is not release-ready yet](docs/uss-aeternum.md);
- `drone`: a shielded target.

`/voidcraftdev scenario sandbox ship cosco` builds the million-block USS Cosco, and `/voidcraftdev scenario hangar` the
Tender, a hangar carrier. See [`docs/dev-commands.md`](docs/dev-commands.md).

Developer-only tooling — the `/voidcraftdev` command tree, the shipyard linter, and the one-command combat
scenarios — is behind `-Dvoidcraft.devCommands=true` plus permission level 4, and is deliberately not a
gameplay feature. See [`docs/dev-commands.md`](docs/dev-commands.md) and
[`docs/quick-combat-scenarios.md`](docs/quick-combat-scenarios.md).

## Core simulation principles

These have not changed since the Phase 0 decisions and are enforced by gates, not by review:

- block-built ships remain physical places that players walk through;
- ship-local position and orientation matter to flight, targeting, shields, and damage;
- simulation systems connect through explicit contracts and traceable events;
- the server owns authoritative gameplay state; clients predict and interpolate but never decide an outcome;
- large ships are simulated from changed and active state, never by scanning every block every tick;
- visual and audio feedback reports committed simulation state rather than inventing spectacle;
- human crew, automation, NPC crew, and enemy ships will use the same ship capabilities and commands;
- every failure keeps enough causal provenance that a player or developer can answer "why did this fail?".

A request names an action, never an outcome. Clients ask to fire, allocate, cycle, repair, or manoeuvre; the
server resolves what happens. ADR-0002 D5 makes that structural: adding an outcome-shaped command fails the
architecture specification rather than passing review.

## System interconnect

The diagram below shows how Voidcraft's major simulation systems connect.
Arrows represent authoritative data flow; the server tick direction runs top to bottom.
Every named edge is an ADR boundary or an explicit contract type, with one exception named under the diagram.

```mermaid
flowchart TD
    %% ── External foundations ──────────────────────────────────────────
    MC["☰ Minecraft 1.20.1\n(world, blocks, players,\nnetworking, persistence)"]
    VS["⚙ Valkyrien Skies 2\n(rigid body, transforms,\ncollision, force integration)"]

    %% ── Voidcraft Ship API boundary ───────────────────────────────────
    SHIPAPI["🛡 Voidcraft Ship API\n(ShipHandle, CoordConvert,\nForcePort, AttachmentPort)"]

    MC --> SHIPAPI
    VS -->|"adapter-vs only"| SHIPAPI

    %% ── Ship identity & component layer ──────────────────────────────
    IDENTITY["🆔 Ship Identity\n(ShipRecord, ShipClass,\nblock → ship registry)"]
    COMPONENTS["🔩 Component Registry\n(incremental discovery,\nspatial index, dirty regions)"]

    SHIPAPI --> IDENTITY
    IDENTITY --> COMPONENTS

    %% ── Power ─────────────────────────────────────────────────────────
    REACTORS["⚛ Reactors\n(heat, coolant, overload,\nrecoverable cascade)"]
    POWER["⚡ Power\n(conduits, generation,\nstorage, allocation, breakers)"]

    COMPONENTS --> REACTORS
    REACTORS -->|"output W"| POWER

    %% ── Propulsion ────────────────────────────────────────────────────
    PROP["🚀 Propulsion\n(thrusters, main engines,\ncontrol allocation)"]
    POWER -->|"power budget"| PROP
    PROP -->|"force / torque"| SHIPAPI

    %% ── Atmosphere ────────────────────────────────────────────────────
    ATMO["🌬 Atmosphere\n(compartments, pressure,\nO₂, life support)"]
    DECOMP["💨 Decompression\n(forces, bulkheads,\nairlocks, interlocks)"]
    POWER -->|"life-support draw"| ATMO
    ATMO --> DECOMP

    %% ── Six-quadrant shields ──────────────────────────────────────────
    SHIELDS["🔵 Shields\n(6 quadrants, frequency,\novercharge, collapse)"]
    POWER -->|"shield draw"| SHIELDS

    %% ── Weapons ───────────────────────────────────────────────────────
    WEAPONS["💥 Weapons\n(beam, spinal, phaser-array,\nfire pipeline, tracers)"]
    TORPS["🚀 Torpedoes\n(magazines, launchers,\nguided, point defense)"]
    POWER -->|"weapon draw"| WEAPONS
    POWER -->|"launcher draw"| TORPS

    %% ── Sensors / EWAR ────────────────────────────────────────────────
    SENSORS["📡 Sensors\n(per-observer knowledge,\nlocks, EWAR, jamming, decoys)"]
    POWER -->|"sensor draw"| SENSORS

    %% ── Tractor beams ─────────────────────────────────────────────────
    TRACTOR["🔗 Tractor Beams\n(hold, pull, push, tow, dock)"]
    POWER -->|"tractor draw"| TRACTOR
    TRACTOR -->|"external force"| SHIPAPI

    %% ── Damage pipeline ───────────────────────────────────────────────
    DAMAGE["💔 Damage\n(layered armour, block/component\ndestruction, blast ingress)"]
    WEAPONS -->|"hit events"| DAMAGE
    TORPS   -->|"hit events"| DAMAGE
    MC      -->|"TNT / explosion events"| SHIELDS
    SHIELDS -->|"penetration events"| DAMAGE

    DAMAGE -->|"hull breach"| ATMO
    DAMAGE -->|"conduit severed"| POWER
    DAMAGE -->|"thruster lost"| PROP
    DAMAGE -->|"component destroyed"| COMPONENTS

    %% ── Hazards & Damage Control ──────────────────────────────────────
    DC["🔧 Damage Control\n(fires, hazards, physical repair,\nemergency cabling)"]
    DAMAGE -->|"hazard events"| DC

    %% ── Turbolifts / Gravity / Inertial dampers ───────────────────────
    INTERNAL["🏢 Internal Systems\n(turbolifts, artificial gravity,\ninertial dampers, lift engines)"]
    POWER -->|"internal draw"| INTERNAL

    %% ── Hangars / Shuttles ────────────────────────────────────────────
    HANGARS["✈ Hangars & Shuttles\n(bays, launch, recovery,\nescape pods) [dev-gated]"]
    INTERNAL --> HANGARS

    %% ── Bridge stations ───────────────────────────────────────────────
    STATIONS["🖥 Bridge Stations\n(Helm · Engineering · Tactical\nScience · Captain · Damage Control\nsession / lease / permission)"]

    COMPONENTS --> STATIONS
    POWER      --> STATIONS
    SHIELDS    --> STATIONS
    SENSORS    --> STATIONS
    PROP       --> STATIONS
    DC         --> STATIONS

    %% ── Command seats ─────────────────────────────────────────────────
    SEATS["🪑 Command Seats\n(chairs, Halcyon fighter,\nseated input, seat hologram)"]
    STATIONS --> SEATS

    %% ── Ship Automation ───────────────────────────────────────────────
    AUTO["🤖 Ship Automation\n(ENGAGE ALL, PURSUE & DESTROY,\nreturn fire, autopilot,\nkept Helm courses)"]
    STATIONS --> AUTO
    AUTO -->|"station commands"| STATIONS

    %% ── Lumen (ship computer) ─────────────────────────────────────────
    LUMEN["🧠 Lumen — Ship Computer\n(computer core & station,\nclient-side LLM agent,\nvoice push-to-talk / wake word)"]
    STATIONS --> LUMEN
    LUMEN -->|"station commands\n(same pipeline as crew)"| STATIONS

    %% ── Crew work board ───────────────────────────────────────────────
    WORKBOARD["📋 Crew Work Board\n(shared task board for crew,\nautomation & future NPC)"]
    DC       --> WORKBOARD
    STATIONS --> WORKBOARD
    AUTO     --> WORKBOARD

    %% ── Holographic client surfaces ───────────────────────────────────
    HUD["🖥 Client Surfaces\n(combat HUD, Tactical console,\ntactical plot, hull camera,\nMSD, IFF overlay, viewscreens)"]
    STATIONS --> HUD
    SENSORS  -->|"per-observer projection"| HUD
    SHIELDS  -->|"shield impact events"| HUD
    DAMAGE   -->|"hit events"| HUD

    %% ── Replication / Networking ──────────────────────────────────────
    NET["📶 Replication\n(6 stream classes: lifecycle,\ndurable delta, kinematic,\ncausal event, topology,\nsensor knowledge)"]

    STATIONS  -->|"P9 publish only"| NET
    SENSORS   -->|"P9 publish only"| NET
    DAMAGE    -->|"P9 publish only"| NET
    SHIELDS   -->|"P9 publish only"| NET
    PROP      -->|"P9 publish only"| NET
    NET --> HUD

    %% ── Persistence ───────────────────────────────────────────────────
    PERSIST["💾 Persistence\n(versioned, checksum-verified,\ndirty-write per system,\nheavy graphs off-thread)"]
    IDENTITY   --> PERSIST
    COMPONENTS --> PERSIST
    POWER      --> PERSIST
    ATMO       --> PERSIST
    DAMAGE     --> PERSIST
    SHIELDS    --> PERSIST
    SENSORS    --> PERSIST
    DC         --> PERSIST

    %% ── Space dimension ───────────────────────────────────────────────
    SPACE["🌌 Space Dimension\n(voidcraft:space, zero-gravity,\nper-player sky, sector lattice,\ncelestial registry)"]
    CONTENT["🪨 Space Content\n(data-driven objects, asteroids,\nstations, wrecks, ion currents,\nvessels built from templates)"]
    DISCOVERY["🔭 Discovery\n(per-player knowledge,\nvessels, anomalies)"]

    MC    --> SPACE
    SPACE --> CONTENT
    SPACE --> DISCOVERY
    CONTENT --> COMPONENTS

    %% ── Match runtime ─────────────────────────────────────────────────
    MATCH["⚔ Match Runtime\n(/vcmatch: two sides, fixed arena,\nSTAGING→LIVE→ENDED lifecycle,\nresults HUD)"]
    STATIONS --> MATCH
    MATCH    --> STATIONS

    %% ── Styling ───────────────────────────────────────────────────────
    classDef foundation  fill:#1a1a2e,stroke:#4a9eff,color:#e0e0ff
    classDef boundary    fill:#0d2137,stroke:#00bfff,color:#b0e0ff,stroke-width:2px
    classDef power       fill:#1a2a00,stroke:#88cc00,color:#ccff66
    classDef combat      fill:#2a0a00,stroke:#ff6633,color:#ffccaa
    classDef crew        fill:#1a0a2a,stroke:#bb66ff,color:#ddaaff
    classDef net         fill:#001a1a,stroke:#00cccc,color:#aaffff
    classDef space       fill:#000a1a,stroke:#3388ff,color:#aaccff
    classDef match       fill:#1a0a0a,stroke:#ff3333,color:#ffaaaa

    class MC,VS foundation
    class SHIPAPI boundary
    class POWER,REACTORS power
    class WEAPONS,TORPS,DAMAGE,SHIELDS combat
    class STATIONS,SEATS,AUTO,LUMEN,WORKBOARD,DC crew
    class NET,PERSIST net
    class SPACE,CONTENT,DISCOVERY space
    class MATCH match
```

> **Reading the diagram.** Every arrow is a deliberate, typed contract — not an informal call.
> The server tick runs in eleven ordered phases (P0 `RECONCILE_LIFECYCLE` → P10 `PERSIST_AND_PUBLISH`);
> the Replication node may only emit in P9, so a presentation event can never precede the outcome it reports.
> Valkyrien Skies types are used only in `adapter-vs` and `adapter-vs-client`, and both architecture gates enforce it.
> Phase 1 of the [ship engine](#ship-engine) plan also moves the code in `adapter-fabric-client` and `bootstrap` that
> used those two adapters' own classes behind the Ship API. The Valkyrien Skies box stays in this diagram until Phase 8.

## Architecture and modules

ADR-0002 D1 approves fourteen modules under `modules/`, each with a `README.md` stating what it owns and what it
may depend on. The machine-readable rule set is
[`verification/issue-2-architecture/rules/module-rules.txt`](verification/issue-2-architecture/rules/module-rules.txt);
both architecture gates read it, and a CI job fails if the directories on disk ever drift from it.

- **Eight inward modules** with no Minecraft on their classpath: `model`, `contract`, `domain`, `application`,
  `persistence`, `replication`, `diagnostics`, `adapter-fake`. Their approved edges are their Gradle `api`
  dependencies, so a forbidden edge fails in the compiler before any checker runs.
- **Six platform modules** that are source roots of the one Fabric Loom project: `adapter-vs`,
  `adapter-vs-client`, `adapter-fabric`, `adapter-fabric-client`, `client`, `bootstrap`. One Loom project
  produces one remapped mod jar. Server-side code is in the `main` source set and client-side code in `client`,
  so client-only classes stay off the dedicated server.
- `bootstrap` is the composition root: `VoidcraftBootstrap` wires every system and is the ground truth for what
  actually runs on the server tick.

The simulation runs in eleven ordered server tick phases, P0 `RECONCILE_LIFECYCLE` through P10
`PERSIST_AND_PUBLISH`, each with its own budget id and one declared over-budget policy. Replication is derived
only in P9, so a presentation event can never precede the outcome it reports.

## Ship engine

**What moves ships today.** Valkyrien Skies 2.4.11 owns every ship's motion and collision response, and every player
and server needs it installed. Voidcraft watches the contacts and works out the crash damage itself
([`docs/collisions.md`](docs/collisions.md)).

**What was decided.** On 2026-12-22 the project approved replacing Valkyrien Skies with Voidcraft's own ship engine,
built around collisions, in ten phases. Each phase must pass its test before the next one starts. The new engine has
not yet merged into `develop`. Read [the decision (ADR-0183)](docs/decisions/0183-voidcraft-owns-its-ship-engine.md),
[the engine rules](docs/ship-engine-rules.md) and [the inventory of what is kept](docs/ship-engine-inventory.md). The work is
tracked in [#1048](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/1048).

| Phase | What it covers | Status |
|---|---|---|
| 1. Clear the way | Valkyrien Skies code moves behind the Ship API, every ship's flight is recorded, the decision and rules are written down. No gameplay change | **In progress** |
| 2. Crash solver | The new crash solver, built and tested outside the game | Lab work on a separate branch ([#1049](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/1049)) |
| 3. First flight | Ships fly and crash in the game without Valkyrien Skies | Not started |
| 4. Full engine | Every ship and every crew action on the new engine | Not started |
| 5. Whole-ship crashes | Crashes damage power, air, shields and crew | Not started |
| 6. World and fleets | Ground, water, weather, plants and mobs react to ships, with many ships at once | Not started |
| 7. Tuning | Weights, thrust and ground strength are tuned by hand | Not started |
| 8. Removal | Worlds are converted and Valkyrien Skies leaves the build | Not started |
| 9. Earth to space | Flying from the ground to space with no loading screen | Not started |
| 10. Many servers | Space spread over several servers | Not started |

**Players keep today's engine until Phase 8.** Until then Valkyrien Skies stays in the build and stays required.

These are goals, not results:

- ships crush into each other and into the ground instead of bouncing, and stronger blocks cut into weaker ones;
- water stays out of a sealed hull, and there is no weather in space;
- distant land is drawn by the [distant terrain](docs/distant-terrain.md) that is already in, while collisions only
  ever use real blocks;
- one server holds 400 ships, about 40 of them awake at a time.

## Minecraft and Valkyrien Skies integration

Baseline pins, all accepted in [ADR-0001](docs/decisions/0001-toolchain-vs-physics-baseline.md) and enforced by
`./gradlew verifySelectedPins`:

| Component | Pin |
|---|---|
| Minecraft Java Edition | `1.20.1` |
| Java | `17` |
| Fabric Loader | `0.17.2` |
| Fabric API | `0.92.6+1.20.1` |
| Valkyrien Skies 2 | `2.4.11` |
| VS Core | `1.1.0+cf208d8b56` |
| Mappings | Mojang official |
| Fabric Loom / Gradle | `1.10.5` / `8.12` |

All three Krunch backends (Classic, PhysX, Jolt) are supported on the qualified target, Linux x86-64 with
JDK 17; none is canonical and Classic is the effective default because it is upstream's. Windows, macOS, and
AArch64 remain unqualified.

Until Phase 8 of the [ship engine](#ship-engine) plan, Valkyrien Skies owns moving structures, transforms, rigid-body
state, collision response, and physics integration. Voidcraft owns starship gameplay, including crash damage. Gameplay
never calls VS APIs directly: systems depend on a Voidcraft Ship API, and a replaceable adapter translates to VS. Both
gates enforce that no Valkyrien Skies type appears in a public signature and that VS-specific code stays on the
adapter's side of the boundary. A deterministic fake adapter backs the whole contract suite, which is why most of the
test suite needs no game runtime.

See [Technology Baseline](docs/TECHNOLOGY.md) and [Architecture Plan](docs/ARCHITECTURE_PLAN.md).

## Performance and the server tick model

Performance is a design constraint, not a later phase. ADR-0003 sets scale tiers (S / L / M / Fleet), per-phase
budgets, fixtures, a replication contract, and a profiling policy; the machine-readable numbers are
[`verification/issue-3-scale-and-budgets/spec/voidcraft-budgets.txt`](verification/issue-3-scale-and-budgets/spec/voidcraft-budgets.txt).

- The service objective is Minecraft's 20 TPS: a 50 ms tick with at least 25 ms reserved for everything that is
  not Voidcraft, and a Voidcraft total that may never exceed half the tick at any tier.
- Every queue declares a capacity and an overflow policy from `COALESCE`, `DROP_OLDEST`, or `REJECT_NEW`.
  Shedding may not discard an obligation, and the first mutation plan of a tick is always admitted.
- Topology work is incremental: power, atmosphere, and component topology are cached graphs rebuilt from dirty
  regions, not per-tick block scans. After 25,000 block placements, `IncrementalDiscoveryBenchmarkTest` measures
  a settled hull examining **zero** cells on each of the next 100 ticks.
- Absent a registered `ref-server`, no absolute budget may be asserted anywhere; relative budgets and
  before/after measurements on one named host are permitted and recorded as such. The R710 VM the first public
  server will run on is now registered as the reference server (ADR-0003 D1, amended under #37), but no scheduled
  job asserts the absolute gates on it yet (#234).

Measured costs on the four-core development VM, from ADR-0089: a capital hull's build and discovery went from
288 s to 190 s and her server tick from 22–31 ms to 13–21 ms after three fixes (a quadratic in published power
views, a synchronous whole-grid save, and breakers polling every tick). Client frame cost aboard a capital
hull is recorded in ADR-0085. These are one host's numbers, not a capacity claim.

## Networking and persistence

Six replication stream classes, each with its own reliability, ordering, overflow policy, byte share, and
entitlement source ([`docs/NETWORKING_PLAN.md`](docs/NETWORKING_PLAN.md)):

| Class | Overflow | Entitlement |
|---|---|---|
| Lifecycle snapshot | REJECT_NEW | membership + spatial |
| Durable state delta | COALESCE | role + membership |
| High-rate kinematic/presentation | DROP_OLDEST | spatial |
| Causal event | REJECT_NEW | membership + spatial + severity |
| Topology summary | COALESCE | role |
| Sensor knowledge | COALESCE | per-observer projection |

A lifecycle snapshot or causal event that cannot be delivered flags the observer for resync rather than
leaving it believing nothing happened. Serialisation consumes a per-observer projection, and the wire codec
lives in `voidcraft-contract`, which can only see `voidcraft-model` — so a codec physically cannot name a
domain truth type. Registered `voidcraft:` payload channels include `aegis_action`, `aegis_state`, `ship_alerts`,
`shield_impact`, `collision_event`, `crew_jolt`, `warp_state`, `warp_event`, `planet_transition`, `nav_map`,
`fire_result`, `tactical_readiness`, `tactical_picture`, `science_report`, `bridge_readout`, `ship_systems`,
`weapon_fire`, `hull_impact`, `projectile_snapshot`, `projectile_event`, `thruster_v2`, `point_defense_fire`,
`tractor_beam`, `crew_gravity`, `decompression_state`, `simulation_timescale`, `sky_projection`,
`hull_silhouette`, `match_results`, the seat pair `seat_command` and `seat_status`, the ship computer's pair
`lumen_request` and `lumen_reply`, the appearance tool's pair `appearance_request` and `appearance_chunk`, the Automation
Console's pair `automation_edit` and `automation_view`, and hull defense's five: `hull_field_state`, `hull_field_event`,
`stealth_list`, `ship_occupancy` and `defense_view`, and the transporter's nine: `transporter_view`,
`transporter_cycle`, `transporter_camera`, `transporter_projection`, `transporter_warning`, `communicator_status`,
`transporter_status`, `inhibitor_field` and `hull_appearance`, crew's four: `crew_notice`, `crew_query`,
`crew_action` and `crew_snapshot`, the Engineering power panel's pair `power_panel_view` and `power_panel_order`, the
warp drive's four: `warp_state`, `warp_event`, `warp_group` and `warp_scan`, the far hulls' four: `far_hull_hello`,
`far_hull_motion`, `far_hull_shape` and `far_hull_request`, and served distant ground's five: `terrain_hello`,
`terrain_info`, `terrain_request`, `terrain_page` and `terrain_invalidate`.

Persistence is versioned, checksum-verified, and refuses a future schema by name. Ship identity survives restart
(ADR-0008); components, power, atmosphere, damage, hazards, shields, sensors, and repair state each have their
own dirty-write store, and heavy graphs are written off the game thread (ADR-0089 D2). Planet crossings and warp jumps
are journalled and recovered after a crash (ADR-0163, ADR-0170, ADR-0171). What is **not** done: whole-flight soak and
failure injection, and long-running reconnect and migration campaigns. `VISION.md`'s Phase 17 boxes stay unchecked for
those reasons.

## Verification and CI

The baseline set, all runnable locally:

| Command | Enforces |
|---|---|
| `./gradlew build` | compilation, unit tests, and every gate below |
| `./gradlew checkFormat` | whitespace, encoding, and the 120-column code limit |
| `./gradlew checkArchitectureSources` / `checkArchitectureBytecode` | ADR-0002 boundaries over source and, authoritatively, over compiled classes |
| `./gradlew verifySelectedPins` | the resolved graph still matches the ADR-0001 pins |
| `./gradlew checkLifecycleEvidence` / `checkForceEvidence` | the committed Issue #5 and Issue #11 runtime evidence still meets its acceptance criteria |
| `./gradlew test` | unit tests, including `ClientAssetCompletenessTest`: every registered block/item has resolvable assets, and every `CombatCue` has a sound event, `sounds.json` entry, subtitle, and mono Ogg |
| `scripts/gate-failure-experiments.sh` | every gate above still fails on a seeded defect |
| `./gradlew capitalScenarioTest` | not part of `build`: the `@Tag("capital")` tests in a 4 GB JVM — the million-block USS Cosco streamed, fitted, and boarded in process |

Beyond unit tests, this repository verifies claims it cannot settle in JUnit:

- **Dedicated-server smokes** — `scripts/dedicated-server-smoke.sh` (headless boot and clean shutdown),
  `shipyard-lint-smoke.sh`, `station-binding-smoke.sh`, `helm-flight-smoke.sh`, `block-built-flight-smoke.sh`,
  `block-built-shield-smoke.sh`, `block-built-sensor-smoke.sh`, `block-built-tractor-smoke.sh`,
  `block-built-weapons-smoke.sh`, `power-block-flight-smoke.sh`, `torpedo-cascade-smoke.sh`,
  `explosion-ingress-smoke.sh`, `crew-work-smoke.sh`, `match-loop-smoke.sh`, `match-block-guard-smoke.sh`,
  `arena-crash-recovery-smoke.sh`,
  `combat-scenarios-live.sh`, `player-usability-live.sh`. The block-built smokes deliberately never install a
  fixture and assert that they did not, so they measure the placement path rather than the test rig.
- **Real-client scenarios** — `scripts/combat-scenario-smoke.sh` fights a whole two-ship engagement with one
  real client and asserts sixteen beats from the server's own `inspect` output and the client log;
  `scripts/client-smoke.sh` boots a development client under Xvfb. The live space and Public Alpha acceptance
  scripts also drive real clients under Xvfb and judge their evidence with PASS/FAIL per assertion:
  `scripts/solo-shuttle-smoke.sh` (the single-seat Halcyon, one client), `scripts/space-content-smoke.sh` and
  `scripts/space-realization-smoke.sh` (one client each), `scripts/space-discovery-smoke.sh` (two clients), and
  `scripts/vessel-spawn-smoke.sh`.
- **Live acceptance in CI** — internal pull requests and manual dispatch also run Issue #267's two-ship TNT
  shield-boundary acceptance, plus #662's ground-contact inspection and Bug Recorder ZIP checks. The latter
  co-records Helm presses and a separate crash fixture; it does not claim the presses caused that crash.
- **Client-side visual harnesses** — 98 directories under `verification/` hold a capture script or a `.java.txt`
  harness copied in for the run. They photograph or film what a test cannot judge: shield bubbles, beam and tractor
  VFX, the Tactical console across six states, the tactical plot and conformal overlay, the combat HUD, the viewscreen
  matrix, the USS Cosco tour, hangar procedures, the seat cockpit, and a player-usability run driven only by keys and
  clicks.

CI runs repository integrity, the full `./gradlew build`, and dedicated-server smoke on the self-hosted
Voidcraft runner pool. `.github/workflows/release.yml` also runs on a **self-hosted** Voidcraft runner for
merged pushes to `main`, `develop`, and `qa`. Its internal prerelease includes both the ordinary jar and the
rename-only protected jar (with its checksum); the protected mapping remains a restricted Actions artifact,
not a Release asset. The player-facing website distribution is a separate approval/switch, not implied by
publishing the internal release. Full command reference: [`CONTRIBUTING.md`](CONTRIBUTING.md) and
[`docs/obfuscation-release.md`](docs/obfuscation-release.md).

## Roadmap: what remains

- **Ship engine (ten phases).** Phase 1 is in progress and changes no gameplay. The phases are in
  [Ship engine](#ship-engine), and `VISION.md` holds their checkboxes.
- **Enemy crew and AI (Phase 16, #46–#47).** Enemy ships are developer seats today. The scripted scenario crews
  are demonstrations, not AI, and deliberately use the production systems rather than a parallel simulation.
- **NPC crew and automation (Phase 15, #45).** The shared task board (#44) exists. Pathfinding on a moving ship
  and an Engineering or Damage Control NPC are not built.
- **Planets and warp (Phases 13–14, #39–#43).** #39's journalled transfer, planet visuals (#40), navigation (#42:
  destinations, routes and the Helm star map) and #41's production handoff (requests through the Helm, an orbit
  entry flown as a physical interception (ADR-0181), passengers, recovery) and the warp drive (#43, which flies a
  confirmed route's warp legs) are merged. Still open: the rest of Luna and Mars (#870), hulls over 4,096 blocks, and
  a crossing with no loading screen. The last two are Phase 9 of the ship engine plan.
- **Public Alpha track (roadmap #335, ADR-0120).** M1, a playable internal multiplayer match, has its runtime,
  sides, arena, seats with boarding and role kits, and results in place. Its exit gate (#320: a multi-client live
  match with NPC crew visible) is still open. M2 (closed alpha) and M3 (public alpha) follow.
- **Mega-scale and networking hardening (Phase 17, #48–#50):** profiling and regression budgets, soak and failure
  injection, migration, accessibility, and release readiness; absolute budgets on the reference server (#234).
- **Named in-game gaps:** reactor caps are developer commands (#241); crashes on today's engine have open bugs
  (for example #1005 to #1008); and Science sends its whole picture on every change instead of knowledge deltas (#210).
- **Lumen, the ship computer (ADR-0136/0137/0139/0141, [`docs/lumen.md`](docs/lumen.md)):**
  - The agent and station actions have run in a real Windows client through
    `verification/lumen-live/`; that is not a human spoken-command or real-device audio qualification.
  - Wake-word thresholds were selected on synthesized voices; real-world miss/false-wake
    rates and real OS credential-store coverage have not been established by that run.
  - Each ship's computer uses the same permissioned station commands as its crew;
    computer-seat work yields to humans rather than granting new server powers.
- **Cluster work** (ADR-0103/0104/0105, [`docs/architecture/ISSUE_GRAPH.md`](docs/architecture/ISSUE_GRAPH.md))
  is contract work in four repositories, not mod code yet.

## Development workflow

Every implementation change begins from a GitHub issue with explicit prerequisites, non-goals, invariants,
acceptance criteria, tests, and multiplayer/performance expectations. Work is delivered as a coherent branch,
verified with the exact commands reported, and reviewed against the issue rather than a reduced reading of it.

[`AGENTS.md`](AGENTS.md) is the working agreement every human and AI contributor must read first, alongside
[`VISION.md`](VISION.md). It names the non-negotiable architecture rules, the prohibited shortcuts, and the
baseline verification commands. A milestone checkbox is checked only when the outcome is implemented, verified,
and merged. Dependencies are pinned and checksum-verified: never pass `--write-locks`,
`--refresh-dependencies`, or `--write-verification-metadata` outside the deliberate update flow in
`CONTRIBUTING.md`.

For an AI coding agent: read `AGENTS.md` and `VISION.md` before touching anything, treat
`verification/issue-2-architecture/rules/module-rules.txt` as the boundary authority, prefer evidence from code,
tests, ADRs, and merged work over prose, and do not mark work complete while a required test, doc, or acceptance
criterion is outstanding. Keep this README in step with merged work as `AGENTS.md` requires.

## Getting started

You need JDK 17 and nothing else; the committed wrapper pins Gradle 8.12 and verifies its SHA-256.

```bash
export JAVA_HOME=/path/to/jdk-17
./gradlew build                     # compile, test, and run every gate
./gradlew runServer                 # dedicated server
./gradlew runClient                 # development client
./gradlew runServer -Dvoidcraft.devCommands=true   # with the developer command suite
```

To exercise the implemented systems in game, install the published prerelease jar (or `./gradlew build` output)
alongside Minecraft 1.20.1, Fabric Loader 0.17.2+, Fabric API `0.92.6+1.20.1`, Valkyrien Skies 2.4.11+, and
GeckoLib 4.8.4+ (`geckolib-fabric-1.20.1-4.8.4.jar`, ADR-0173). Each is a separate mod jar in `mods/`; Voidcraft
bundles none of them, and Fabric Loader refuses to start with "requires ... geckolib, which is missing!" without it.
Start the server with `-Dvoidcraft.devCommands=true` and use `/voidcraftdev` as a permission-level-4 operator;
the command tree does not exist without that flag. `/vcmatch` is not a developer command: it has its own
permission node and needs no dev flag ([`docs/fleet-battle.md`](docs/fleet-battle.md)).

- [`docs/dev-commands.md`](docs/dev-commands.md) — the full command reference, the fixture rig, and the manual
  walkthrough.
- [`docs/quick-combat-scenarios.md`](docs/quick-combat-scenarios.md) — one-command engagements, what they
  substitute, and what they deliberately do not do.
- [`docs/uss-cosco.md`](docs/uss-cosco.md) — the capital flagship: her decks, systems, measured flight cost.
- [`docs/halcyon.md`](docs/halcyon.md) — the single-seat runabout and its command seat.

## Repository and release status

- **Pull-request verification.** [CI](.github/workflows/ci.yml) is triggered by pull requests into
  `develop`, `main`, or `qa`, including documentation-only changes. It can also run
  manually from GitHub Actions, but it does not rerun on merge pushes. See
  [`CONTRIBUTING.md`](CONTRIBUTING.md) for the automated build gate and
  [`docs/RUNNERS.md`](docs/RUNNERS.md) for self-hosted runner constraints. Passing CI
  does not replace gameplay's required live-client qualification evidence.
- **Private repository.** `fabric.mod.json` declares `LicenseRef-Voidcraft-Prime`; see Licensing below.
- **Release channels.** `release.yml` publishes `0.1.0` SemVer prereleases on pushes to
  `main`, `develop`, and `qa` on a self-hosted Voidcraft runner, with the full build gate.
  Each branch has its own tag series: `v0.1.0-build.N` (`main`),
  `v0.1.0-develop.build.N` (`develop`), and `v0.1.0-qa.build.N` (`qa`).
  Internal releases attach ordinary and rename-only protected jars for developer comparison;
  the mapping stays a restricted artifact. Tags change on every release, so use
  [GitHub Releases](https://github.com/K2-Rocket-Apps/voidcraft-prime/releases)
  for the latest one instead of a hard-coded build number. Development builds are
  not a finished game; worlds are not guaranteed compatible across versions.
  GitHub Releases remain internal while this repository is private
  ([ADR-0128](docs/decisions/0128-licence-distribution-and-release-channels.md) D3;
  [ADR-0162](docs/decisions/0162-rename-only-obfuscation-of-the-distributed-jar.md)).
- **Maturity.** Deep, heavily gated gameplay on the qualified target (Linux x86-64, JDK 17). Space, planet crossings
  and warp are live, and the Public Alpha track is in progress at M1. No public release has been made, and no
  release-readiness gate (#50) has been passed. Windows, macOS, and AArch64 remain unqualified.

## Documentation map

| Document | What it is |
|---|---|
| [`VISION.md`](VISION.md) | Canonical vision, per-system status, milestones, and every decision summary |
| [`AGENTS.md`](AGENTS.md) | Working agreement for human and AI contributors |
| [`CONTRIBUTING.md`](CONTRIBUTING.md) | Exact build, run, verification, and dependency-update commands |
| [`docs/decisions/`](docs/decisions) | Architecture decisions, including fighter flight ADR-0140 — the authority on every boundary and status claim |
| [`docs/dev-commands.md`](docs/dev-commands.md) | The `/voidcraftdev` command reference, the fixture rig, and manual walkthroughs |
| [`docs/fleet-battle.md`](docs/fleet-battle.md) | The Public Alpha match: sides, arena, results, and `/vcmatch` |
| [`docs/space-content.md`](docs/space-content.md) | The space content file format, operational caps, and honest gaps |
| [`docs/TECHNOLOGY.md`](docs/TECHNOLOGY.md) | Toolchain pins and VS API guidance |
| [`docs/ARCHITECTURE_PLAN.md`](docs/ARCHITECTURE_PLAN.md) | Boundaries, tick phases, threading, command surface |
| [`docs/PERFORMANCE_TARGETS.md`](docs/PERFORMANCE_TARGETS.md) | Budget rationale and the per-phase gate list |
| [`docs/NETWORKING_PLAN.md`](docs/NETWORKING_PLAN.md) | Authority rule, stream classes, per-observer budgets |
| [`docs/GITHUB_PROJECT_PLAN.md`](docs/GITHUB_PROJECT_PLAN.md) | Milestones, labels, and issue dependencies |
| [`docs/RUNNERS.md`](docs/RUNNERS.md) | Self-hosted runner isolation model and its limits |
| [`docs/architecture/ISSUE_GRAPH.md`](docs/architecture/ISSUE_GRAPH.md) | Dependency-ordered cluster and platform issue graph |

## Licensing

Voidcraft Prime is **free to play and closed source**. All rights are reserved under the root
[`LICENSE`](LICENSE) (`LicenseRef-Voidcraft-Prime`); see
[ADR-0128](docs/decisions/0128-licence-distribution-and-release-channels.md), which supersedes ADR-0004's
deferral. Players may download the jar free of charge from an official channel and run it. During closed
alpha, only invited testers may do so. Nobody may redistribute it, re-host it, sell it, or include it in a
modpack or server pack.

- **Official channels:** the Voidcraft website download, and later a CurseForge project page.
- **GitHub Releases** from `release.yml` (every push to `main`, `develop` and `qa`) are an internal channel
  for the development team. They stay internal only while this repository is private.
- **Valkyrien Skies 2** is LGPL-3.0. It is depended on, never bundled, and `LICENSE` preserves the LGPL
  rights to replace it and to debug the combination. This stands until it leaves the build in Phase 8 of the ship
  engine plan.
- **Revenue** comes from the server and website store, never from the mod. ADR-0128 D6 records the Minecraft
  EULA and Usage Guidelines limits. In particular, nothing that gives a competitive advantage may be sold.
- **Dependencies:** no dependency may change these terms without an issue that states its licence first
  (ADR-0004 D4).
