# Voidcraft Prime — Survival Manual Shipbuilding & Assembly

> **Status:** Agreed gameplay direction from the November 19, 2026 design discussion; implementation not authorized by this document.
>
> **Mode:** Survival. This document does not change the separate Fleet Battle mode.
>
> **Scope:** Player-built ships constructed block by block in the world, the craftable temporary Ship Assembly Core, structure scanning and preview, assembly, ownership, construction/docking state, and normal ship management afterward.
>
> **Companion vision:** [Survival Shipyards, Fabrication & Hangar Bays](survival-shipyards-fabrication-and-hangars.md) covers physical factories, blueprint manufacturing, purchases, delivery hangars and protected departures. **This document covers the alternative: building a ship yourself without using a factory.**
>
> **Reading key:** **Agreed** = selected/accepted player experience; **Proposed detail** = suggested behavior or illustrative UX consistent with that direction; **Open** = not yet decided or not technically proven. These are design statements, not claims that a feature already exists.

## 1. The player fantasy

A player is living in the normal Minecraft Overworld. They have a house, a workshop, materials they gathered, and maybe a small farm to earn credits. Rather than visiting a commercial shipyard and buying a finished shuttle, they decide to **build their own ship**.

They find an open area beside the base, put down blocks and construct a spacecraft in any shape they like. It might be tiny and ugly, or a carefully designed custom starship. They install an assembly device, preview what the game believes is the spacecraft, confirm, and have **a real physical Voidcraft ship** with a persistent owner.

The ship remains a block-built place the player can enter and modify. The player is not required to keep the assembly device aboard forever, nor to use the device every time they add a room or replace an engine.

**Agreed guiding rule:** Shipbuilding should feel like normal creative Minecraft construction performed with legitimate Survival resources, not like a developer tool or mandatory factory reservation.

## 2. Assembly approach selected: an assembly-only core

The owner chose **Option B: an assembly-only physical Ship Control Core** rather than a permanent control component.

**Working player-facing name:** **Ship Assembly Core**, to distinguish it from the ship's normal computers and controls. The name can be changed when art and item naming are designed.

**Agreed:**

- The core is a **craftable Survival item** that the player can place as a real block.
- The player installs/uses it in or on their unfinished ship.
- Interacting with it opens the **Ship Assembly** interface.
- Its purpose is to inspect the structure and initiate **initial ship assembly**.
- Once assembly succeeds, the **ship's identity, ownership and function are independent of the core**.
- It is **not a permanent power, navigation, command, AI or life-support requirement**.
- Players can remove and reuse the device after assembling a ship.
- Removing, losing or destroying the device after successful assembly **does not delete, disable, unclaim or disassemble** the finished spacecraft.
- Existing ship consoles and systems remain meaningful. The device is not a replacement for the Helm, Engineering, Captain, Tactical or a Lumen AI computer core.

**Proposed detail:** The successful operation leaves the placed assembly device recoverable as an item, rather than consuming it. Whether it automatically returns to inventory or must be picked up is an open minor UX choice; either way, it should not remain compulsory aboard.

## 3. The complete player journey

1. **Collect or craft materials.** The player gathers hull blocks, windows, consoles, engines, power and other ordinary shipbuilding equipment. The exact resource progression is designed separately.
2. **Choose somewhere to build.** An open area near the player's Overworld home is as valid as a private dock, subject to legitimate building and protection rules. No factory, paid shipyard or mandatory construction platform is required.
3. **Build the desired shape.** The player places blocks directly in the world, including interior rooms and whatever ship systems they currently have.
4. **Place the Ship Assembly Core.** The player crafts the device and installs it in/on the proposed spacecraft.
5. **Open Ship Assembly.** The core shows an initial scan, detected size and what the game expects to treat as the ship.
6. **Preview the selected structure in 3D.** The player can see which blocks would be included, correct problems and rescan.
7. **Name the ship and confirm.** The server checks the legitimate operation and assembles precisely the approved structure.
8. **Ship becomes real and owned.** The spacecraft receives a durable ship identity, and its creator becomes its owner. It remains secured for continued construction.
9. **Recover the assembly device.** The player can remove/reuse it; the ship does not depend on that block afterward.
10. **Continue building and prepare for launch.** Install missing systems, make repairs or add rooms before intentionally releasing the ship for flight.
11. **Fly and manage it through normal Voidcraft systems.** The player uses the pilot's seat, consoles, crew interface and relevant ship systems, without returning to the assembly device.

**Simple player summary:** **Build → Place core → Scan → Preview → Assemble → Finish / Fly.**

This should work for a first tiny shuttle and for an incomplete hull that will be expanded over days.

## 4. The core's visual role

**Agreed:** A physically placed machine handles assembly. Its appearance should communicate that purpose without suggesting it is the reactor or a permanent command computer.

**Proposed visual direction:**

- Compact industrial module or machine block with visible ports, lights, controls and an illuminated status area.
- Neutral/inactive appearance when placed.
- Brief scanning light or holographic/outline effect while detecting connected structure.
- Distinct ready, warning and blocked states.
- A clear, deliberate assembly confirmation effect, not a giant explosion or random teleportation.

The core should look like **ship construction equipment**, not an essential powered heart whose destruction would kill the vessel.

Exact texture, model, animation, placement constraints and sounds remain open.

## 5. The ship assembly interface

**Agreed:** Right-clicking/using the core opens a clear GUI. No normal player should need `/voidcraftdev` or Valkyrien Skies testing knowledge.

### Information the GUI should present

- Player-editable ship name.
- Detected block count and approximate footprint/dimensions.
- A **Preview Hull** action or equivalent immediate 3D highlight.
- A clear description of what is and is not selected.
- Detected important ship components where useful (e.g. Helm, engines, power, life support).
- Warnings and errors in plain language, with a way to correct or rescan.
- Separate **assembly validity** and **flight readiness** indications.
- A deliberate final **Assemble Ship** confirmation.

### Illustrative screen

```text
+------------------------------------------+
| SHIP ASSEMBLY                            |
| Name: My First Shuttle                   |
|                                          |
| Detected structure: 412 blocks           |
| Structure selection: Ready to review     |
|                                          |
| [Preview Hull] [Rescan]                  |
|                                          |
| Helm:         Detected                   |
| Engines:      Detected                   |
| Power:        Missing                    |
| Life support: Missing                    |
|                                          |
| ASSEMBLY: Allowed                        |
| FLIGHT: Not ready                        |
|                                          |
| [Confirm Assembly]                       |
+------------------------------------------+
```

**Important:** This is a visual/product sketch, **not** a finalized GUI layout or an implemented screen. Wording and exact system checks may change with actual content.

## 6. Selecting the right blocks — the central usability problem

A ship may be built near the player's Minecraft house, on scaffolding, or touching a walkway, landing support or terrain block. A naive connected-block scan could include the player's house or huge parts of the world.

**Agreed direction:** The assembly process must **show the actual selected ship structure before any irreversible conversion** and give the player a way to correct mistakes.

### Primary experience: automatic structure detection

- The core attempts to identify the structure connected to the intended craft.
- A **visible 3D preview** shows exactly which blocks would move with the ship.
- Players can orbit or otherwise inspect the selection from sensible viewpoints.
- The preview clearly distinguishes intended ship blocks from excluded surrounding world.
- Dangerous or ambiguous connections trigger a recognizable warning, not silent automatic assembly.
- Players can change blocks and rescan without restarting their whole project.

### Fallback: optional two-corner selection

**Proposed and positively received:** If automatic detection is uncertain or incorrect, let the player define an area using **two selected corners** or an equivalent simple bounding-box tool.

The box narrows the region considered by the scanner; it **must not blindly convert every block inside the box** or override world ownership/protection. The final selected structure is still previewed and validated.

For an ordinary small shuttle, the player should **not need this fallback**.

### Safeguards

- Never silently pull in the player's house, the ground, a nearby player's build or an existing protected ship.
- Never assume that simply touching terrain makes the entire world part of the craft.
- Reject or clarify ambiguous assemblies that cannot be selected safely.
- Show a helpful reason why assembly is blocked and how to fix it.
- Respect legitimate permissions and protected claims; the core is not a block-stealing or griefing tool.
- Final assembly must match the visible, approved selection, not a stale preview after blocks or permissions changed.

**Open:** Exact connectivity rules, whether the selection is constrained by hull/material categories, how disconnected substructures are handled, highlight colors, preview range, and the exact two-corner interaction. These require technical investigation and playtesting.

## 7. Assembly is not the same as being flight-ready

**Agreed:** A player can assemble an incomplete ship. They do **not** need to finish every reactor, weapon, life-support system or interior before their creation becomes a ship.

Examples:

- A shell with rooms but no installed engines can be assembled and expanded.
- A small shuttle with engines but no adequate power may assemble but cannot fly successfully.
- A capital ship can be assembled with unfinished decks and receive additional systems later.
- Missing life support should be identified as a hazard for crewed space travel, rather than automatically forbidding the existence of the ship.

The GUI distinguishes:

- **Assembly validity:** Is this an acceptable, safe-to-register physical structure owned/controlled by the player?
- **Operational readiness:** Can this ship actually move, power itself, support crew, and survive the environment with its current systems?

A successful assembly action should not cheat in missing components or grant imaginary power, propulsion or atmosphere. Ship systems behave according to the real Voidcraft simulation.

**Open:** The truly minimal structural conditions for assembly and how to handle edge cases (e.g. a lone core with no ship blocks, oversized structures or a structure already registered as a ship).

## 8. Initial construction / docked state and first launch

**Agreed design direction:** A freshly assembled ship should remain **secured at its building site** instead of unexpectedly falling, sliding, crushing the builder or launching itself when assembly completes.

Intended experience:

- After assembly, the structure is a real physical ship.
- It can still be boarded, inspected and edited.
- Construction can continue without needing the core again.
- The player prepares actual installed systems for use.
- The pilot intentionally releases it from construction support or docking state when ready to fly.
- Normal physics and gameplay rules apply after release.

This securing mechanism is **not** an invulnerability cheat. It should not allow a player to freeze an active combat ship indefinitely or evade ordinary damage and capture rules.

**Open:** Whether securing uses physical clamps/landing gear, an authorized construction anchor, a limited setup state, or another technically supported design. Also open: how to avoid trapping the ship in terrain, whether a foundation is required, and precise first-release controls.

## 9. Ownership: the core is not the title deed

**Agreed:** Successfully assembling the ship grants durable ownership to the authorized builder. Ownership **does not live in the item** and cannot be changed by stealing or reusing the device.

| Event | Intended behavior |
| --- | --- |
| Player successfully assembles their new craft | New ship identity and owner registered |
| Player removes the assembly device | Ship remains real, owned and usable |
| Device is lost or destroyed | Nothing about existing ship identity or ownership changes |
| Another player finds or crafts the same kind of device | They cannot claim an existing owned ship by scanning it |
| Player disconnects or server restarts | Ownership and crew permissions persist |
| Player invites crew | Permissions apply through ordinary ship/crew controls |
| Player transfers ship ownership legitimately | Existing authorized ownership-transfer flow; no reassembly required |
| A ship is damaged or disabled | Ownership does not vanish because systems are damaged |

Only the **server** can accept an assembly or grant ownership, using validated state and actual permissions. Multiple clicks, retries or a failure during assembly must not accidentally grant ownership twice or produce duplicate spacecraft.

A purchased/shipyard-built ship, a captured ship and an existing assembled ship **do not need a new assembly device** just because their owner changes.

## 10. How players manage the ship afterward

**Agreed:** After the ship is assembled, use Voidcraft's ordinary physical stations, ownership system and menus. No permanent mandatory assembly/management core.

| Player goal | Intended surface |
| --- | --- |
| Steer, throttle and maneuver | Pilot seat / Helm |
| Manage real power, generators and engineering systems | Engineering systems / console |
| Operate weapons, shields, tactical systems | Appropriate ship stations and controls |
| Invite crew and manage permissions | Existing Survival crew system and Captain/crew GUI |
| Repair a damaged block or system | Physical repair/gameplay mechanisms |
| Install an engine or add a room | Place or remove actual ship blocks with authorization |
| Name, identify or inspect owned ships | Ship management surface (see below) |
| Transfer ownership | Existing authorized ship ownership flow |

### Proposed convenience: Voidcraft menu → My Ships

A **My Ships** page could show the player's owned vessels, their names and useful management information, including a way to reach existing authorized configuration/crew interfaces.

The exact page does **not** currently exist as part of this proposal's verified baseline. Its design and remote-management scope are open.

A distant menu must **not** magically repair ships, issue unrestricted controls, bypass permissions or provide power. Physical ship capabilities remain meaningful.

## 11. Ships remain editable after assembly

**Agreed:** The player must not repeat initial assembly every time the ship changes.

A player may:

- Add new rooms, corridors or decks.
- Install or replace engines, reactors, consoles, conduits, windows and hull blocks.
- Change weapons and other equipment.
- Repair battle damage.
- Modify the interior and exterior.
- Continue turning a barely finished starter hull into a more complete vessel.

The existing ship retains its persistent identity and ownership through legitimate construction and repairs. Real structural and system consequences still apply to modifications. The assembly core should not become a recurring fee, required maintenance item or mandatory "re-register" button.

**Open:** More involved structural operations—splitting one ship into two, merging ships, separating modules, moving builds between worlds, or recovering after destruction—are not settled by this manual-assembly vision.

## 12. Crafting and progression

**Agreed:**

- The assembly device must be craftable using legitimate Survival resources.
- A beginner should not need a paid industrial shipyard to build a tiny ship.
- Manual building consumes ordinary hull blocks and real ship components.
- The core is an assembly utility, not the main source of propulsion, power or hull strength.
- Buying a ship with earned credits and manually crafting a ship are both valid progression paths.

**Proposed balance:** Keep the basic core reasonably approachable; much of the actual effort and value should come from obtaining engines, materials and ship components. Do not force five arbitrary tiers of core before players can make a shuttle.

**Open:** Exact recipes, custom ores, Nether/End resource requirements, machine prerequisites, first-ship pacing, fuel/launch costs and any higher-tier construction constraints. These belong to the later **resources, manufacturing and progression** design, not this document.

## 13. Relationship to official shipyards and blueprints

The manual path and the shipyard path should coexist rather than replace one another.

| Manual shipbuilding | Factory / shipyard |
| --- | --- |
| Player places blocks by hand in a permitted world location | Player visits a physical Overworld factory |
| Uses a temporary craftable Ship Assembly Core | Uses a purchase/blueprint fabrication terminal |
| No mandatory factory fee or reservation | May require credits and/or provided materials |
| Player constructs at their own pace | Robotic equipment fabricates the ship visibly |
| Assembled ship stays at the player's build location | Delivered to shared hangar for collection |
| Player remains owner after assembly | Buyer becomes owner through a legitimate shipyard transaction |

**Future possibility:** A player-built ship may eventually be saved as a blueprint and manufactured by a shipyard, but the exact blueprint capture and distribution flow is **not** decided here. See the [shipyard vision](survival-shipyards-fabrication-and-hangars.md).

## 14. Confirmed existing codebase versus new design

This section records the baseline inspected on `develop` during the November 19, 2026 design session, not a claim that the new gameplay exists.

### Existing baseline

- [Survival ship ownership](../survival-ownership.md) already describes persistent ownership and crew permissions.
- [ADR-0160](../decisions/0160-survival-ship-ownership-and-crew.md) currently attributes ownership to successful use of `valkyrienskies:ship_assembler` by a real player, or to a permitted operator commissioning path.
- Existing Survival crew commands and the Captain/crew interface already authorize inviting and managing members.
- Valkyrien Skies assembly, normal ship components, and other physical Voidcraft systems already exist; these do **not** by themselves establish that the proposed player-facing core is implemented.

### New concepts recorded by this document, **not currently confirmed implemented**

- Craftable assembly-only core.
- Friendly scan-and-preview GUI and optional two-corner fallback.
- New manual player-assembly ownership integration through the core.
- Initial construction/docked mode and deliberate first release.
- Proposed My Ships management convenience page.

Implementations must reconcile with the existing authoritative Ship API and ownership records, not treat this document as a replacement for their accepted architecture decisions.

## 15. Decisions made and details still open

### Agreed gameplay direction

1. Players can build custom spacecraft manually, block by block, without using a factory.
2. A physical, craftable **Ship Assembly Core** is the assembly interaction.
3. **Option B:** It is **assembly-only**, not a permanent ship-control component.
4. It is recoverable/reusable after assembly; removing it does not affect the completed ship.
5. Automatic scan with a clear 3D preview is the normal user experience.
6. An optional two-corner selection is the favored fallback when automatic detection is not enough.
7. Assembly must not silently include terrain, nearby houses or protected structures.
8. Incomplete ships can be assembled; operational readiness is separate.
9. Newly assembled ships remain secured for construction until intentionally released.
10. Ship ownership persists independently of the device.
11. Existing Voidcraft systems and crew permissions manage ships after assembly.
12. Players can upgrade and expand assembled ships without repeating the assembly process.

### Open for later design or proof

- Exact recipe and tech progression for the core.
- Exact connected-block detection, selection correction and two-corner UX.
- Precise minimum valid ship and limits on extremely large assemblies.
- Actual 3D preview rendering, highlighting and performance behavior.
- Core model, textures, interaction sounds and status effects.
- Precise recovery animation and whether the device is automatically returned.
- How the initial construction/docked mode is physically supported.
- Exact release/first-launch interaction.
- The scope of a future My Ships menu.
- Advanced split/merge behavior and other complex ship lifecycle cases.
- Real server/client verification that this approach safely assembles the intended blocks without ownership or duplication problems.

These open items **do not negate the agreed main player experience**. They remain visible so later planning can resolve them instead of inventing answers.

## 16. The scene to preserve

The player has built a little shuttle out of blocks in a clearing next to their Overworld house. Its windows are uneven, the engine is installed, and a few components still need work. They place their craftable Ship Assembly Core and open the Ship Assembly screen. A visible outline highlights exactly the blocks that would become their shuttle.

The outline accidentally catches a temporary support near their walkway. The player spots it, removes the support and rescans. The correct shuttle is highlighted. The GUI says the structure can assemble, but the ship lacks life support and is not ready for spaceflight. The player names it **My First Shuttle** and confirms.

Voidcraft registers one real physical ship and makes the builder its owner. The craft stays secured in place while the player adds equipment. They remove the assembly device to keep for the next project. Tomorrow, they install another engine and finish the cabin. They never need to reassemble the ship just because they changed blocks.

When they are ready, they enter the pilot's seat, power the vessel through its actual systems, release it from construction, and fly away from their base.

**That ordinary, flexible, self-built experience—not a magical all-in-one core or mandatory factory—is the intent of manual Voidcraft Survival shipbuilding.**
