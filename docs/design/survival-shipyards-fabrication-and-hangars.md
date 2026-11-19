# Voidcraft Prime — Survival Shipyards, Fabrication & Hangar Bays

> **Status:** Owner-agreed gameplay and visual direction, recorded November 19, 2026. Not an implemented feature or authorization to implement.
>
> **Game mode:** Survival only. Fleet Battle is not changed by this document.
>
> **Scope:** The physical shipyard experience: Overworld shipyard locations, purchasing and blueprint fabrication, what construction looks like, moving completed ships to a shared hangar, pickup/launch, ownership and protection. Manual shipbuilding is included only to preserve it as an alternative.
>
> **Interpretation:** Sections marked **Agreed vision** describe what the owner and assistant settled in design discussion. **Illustrative** details are ways to picture the scene, not locked specifications. **Open** items still require decisions or technical proof. This document deliberately contains no coding instructions or implementation task list.

## 1. The experience we want

**Agreed vision:** Getting a new spacecraft in Survival should be an actual event in the world, not clicking a buy button and having a complete ship appear at the player's feet.

A player travels to an enormous, recognizable spaceship factory. They can buy a catalog ship, or bring a blueprint and the materials needed to manufacture a custom ship. From a safe public observation area, they can watch machines construct the real vessel. The completed ship travels out of the factory and into a **shared collection hangar** containing other players' spacecraft. The owner finds their bay, boards their ship, and leaves through the large departure doors. No one can steal it while it is being built, stored or collected. Departure includes a **two-minute protection period** against people camping the shipyard exit.

The process must be straightforward even for younger Minecraft players:

**Find shipyard → Choose ship or blueprint → Pay / supply materials → Watch or go play → Find your ship in the hangar → Board and depart.**

The factory, transport machinery and populated hangar provide the spectacle. The player does not need to understand how the machines, physics or ownership records work.

## 2. Where shipyards exist

**Agreed vision:**

- There should be **a few physical shipyard locations around the Overworld**, not merely a shop GUI accessible from anywhere.
- Each shipyard is a combined **factory and hangar facility** in one large location.
- Players should be able to find shipyards on an **in-game map**, select one and travel to it. Waypoints or directions are suitable.
- At least some Overworld shipyards should be reachable as part of normal early Survival progression.
- The facility is an actual place made of blocks, with walls, doors, industrial machinery, viewing windows, ordering terminals and parking/launch areas.

**Illustrative world detail:** One facility could be near a starting settlement, with others elsewhere on the map. The number, exact spacing and generation method were **not** finalized.

**Longer-term possibility discussed:** Different facility sizes could exist, including starter Overworld factories for shuttles, larger industrial sites for medium vessels and enormous orbital shipyards for capital ships. This is a size/progression concept, **not** a fixed location roster or a requirement to design planetary content now.

## 3. One facility, several connected areas

The preferred layout is a real, continuous industrial building, not a set of unrelated teleport menus.

### A. Public entrance and order terminals

Players walk into a reception/order area inside the shipyard and use ordinary GUIs. These terminals present:

- Available prebuilt ship models with clear prices and previews.
- A way to submit a custom ship blueprint and required materials.
- A clear confirmation before credits or items are committed.
- An order/status view showing queue, fabrication and pickup status.
- Directions to the viewing gallery and assigned hangar bay.

Players can use the factory without learning special commands.

### B. Fabrication chambers

The heart of the shipyard: a huge industrial chamber containing a **stationary ship construction platform**. The empty pad is where a particular vessel takes shape.

The intended equipment is spectacular but grounded in the building:

- Large robotic arms extending from walls or rail mounts.
- Overhead gantries and cranes riding on ceiling rails.
- Storage racks, containers and mechanical material feeders at the edges.
- Industrial lamps, warning lights, work lights and illuminated machine status.
- Welding flashes, sparks, construction noises and moving machinery.
- A holographic outline of the ship design while the build is unfinished.

**Important visual distinction:** For most ships, **the machinery moves around the ship while the ship stays in its construction position**. This is what we meant by a *fabrication chamber* rather than an ordinary conveyor belt.

### C. Public viewing gallery

Players should be able to stand **behind large glass windows** and watch ship construction. This was a specific part of the owner's idea.

The gallery is close enough to clearly see the machinery and build stages but physically separate from the production floor. Spectators can enjoy the scene without walking into active machinery, interfering with materials or changing somebody else's spacecraft.

### D. Industrial transport path

There is a deliberate, visible connection from the fabrication chambers to the hangar. A finished ship does not simply disappear from the factory and silently reappear in an unrelated room.

The preferred visual mechanism is described in Section 5.

### E. Shared pickup hangar

This is a **large, bustling common hangar with multiple parking positions**. Players can see several actual completed spacecraft owned by different people, rather than receiving a separate private world for each purchase.

A wide central lane leads toward enormous departure doors. Each ship has an identifiable parking position, suitable clearance and owner information where permitted.

### F. Departure doors and flight corridor

The hangar opens to a safe departure path outside the shipyard. The site is protected against players waiting outside the door to destroy new purchases.

## 4. How the factory visually builds a spacecraft

**Agreed vision:** A finished vessel must not merely pop into existence without any convincing factory activity. The owner especially liked robotic arms that appear to retrieve and position blocks or components. The build should look like a working spaceship manufacturer.

The following is a proposed **visual storyboard**, preserving what we discussed:

1. **Order starts.** The allocated construction chamber lights up, doors seal as appropriate, machinery activates and an outline of the requested ship appears over the empty build platform.
2. **Frame and first hull sections.** Gantries move overhead and articulated arms swing or slide into position. The basic shape starts appearing in meaningful sections, not random scatter.
3. **Hull assembly.** Robotic machinery brings in larger sections and individual blocks from visible feeder units. The outer hull, wings or nose take shape in stages.
4. **Systems installation.** Arms work around engine bays, power equipment, doors, windows, consoles and other areas actually present in the design.
5. **Interior and finishing.** Lights, small details and interior equipment appear. Construction work travels from one area of the ship to another.
6. **Final inspection.** Machinery retracts, the holographic outline fades, the construction lights change, and a visible status announces that the vessel is complete.
7. **Dispatch.** The factory prepares the finished spacecraft for transport to the collection hangar.

**Visual intention:** Machine arms should appear to be **doing** the construction—grabbing, carrying, positioning, welding or securing pieces. The spectacle should match the ship being built, rather than playing an unrelated loop of sparks.

**Illustrative materials and motion:** Storage hoppers, crates, component pallets, telescoping arms, overhead rails, cranes, warning beacons, scanning lights and welding effects. Their exact models, animation speeds and arrangement were not decided.

**Small-ship variation discussed:** A smaller shuttle factory could have a short assembly-line feel, with the vessel advancing between stations. For medium and large ships, the stationary fabrication bay is the preferred picture. A giant capital vessel should not look like a loaf of bread riding a tiny conveyor belt.

Players may watch the whole process, but they do not have to stay there; their order continues while they do other Survival activities.

## 5. How a finished ship reaches the collection hangar

This answers the owner's central question: *If the ship is built in one area, how does it actually get to the place where the owner picks it up?*

**Intended final visual experience: an automated rail-mounted heavy transport platform.**

1. The factory finishes construction and retracts its assembly equipment.
2. A large transport platform **underneath** the ship engages. Supports or clamps visibly secure the vessel.
3. Heavy industrial doors between the fabrication chamber and transport corridor open.
4. The platform moves slowly along massive floor rails, carrying the **entire completed spacecraft** toward the shared hangar.
5. The transport system guides the ship to an available, reserved parking position.
6. The platform lowers or disengages, leaving the ship on landing gear or appropriate docking supports.
7. The owner receives a notification such as: **Your ship is ready — Hangar Bay 06.**
8. The transport equipment can return to the factory for another order.

This is **not** a normal Minecraft item conveyor. It is more like an oversized industrial flatbed and guided factory transport system. The ship itself travels visibly from fabrication to collection.

**Open technical constraint, not a change in vision:** Actual Valkyrien Skies ship movement/relocation through the factory must be proven before this sequence can be promised as working gameplay. A first version may need to build directly at the final hangar position and animate the assembly there. That is an **interim fallback**, not a replacement for the agreed long-term rail transport scene. The desired result remains a real block-built ship, never a fake decorative stand-in.

## 6. Shared hangar: what players see and do

**Agreed vision:** The collection area is a huge hangar where **multiple players can see and pick up their ships**.

Imagine walking into the hangar and seeing:

- A small starter shuttle on one pad.
- A different player's explorer ship across the aisle.
- An industrial utility craft being prepared for departure.
- Another fabrication delivery arriving from the factory.
- Big numbered parking positions and a wide central departure lane.
- Massive doors opening when a spacecraft leaves.

A player receives a bay assignment and can walk to that location. The completed ship exists physically in the hangar; it is not simply an icon in a menu. The public hangar remains a shared social space, while **using, changing or stealing someone else's ship is blocked by ownership permissions**.

**Illustrative floor plan (not to scale):**

    [PUBLIC ENTRY / ORDER TERMINALS]
                  |
           [VIEWING GALLERY]
                  |
        glass overlooks factory
                  |
        [FABRICATION CHAMBERS]
                  |
       [RAIL TRANSPORT CORRIDOR]
                  |
    +---------------------------------+
    | BAY 01   BAY 02   BAY 03        |
    |                                 |
    |    CENTRAL DEPARTURE LANE       |
    |                                 |
    | BAY 04   BAY 05   BAY 06        |
    +---------------------------------+
                  |
        [MASSIVE HANGAR DOORS]
                  |
       [PROTECTED DEPARTURE AREA]
                  |
              OPEN WORLD

The six-bay drawing is just a scene illustration; the number of physical bays is not settled.

### Collection and launch

- The owner is told which bay holds the completed ship.
- Ownership and crew permissions determine who may control it.
- The owner boards, powers up and leaves via the hangar exit.
- The owner also imagined **automated departure** ("pick up and the ship auto goes out"). An assisted or automated move to the exterior is a possible part of the experience; **whether departure is automatic, player-piloted or selectable remains open**.
- Players should not have to fight other customers, break blocks or navigate developer tools just to retrieve a purchase.

## 7. Two ways to order, plus freeform manual building

### A. Buy a catalog ship with credits

1. Visit a real shipyard and open its purchase GUI.
2. Browse predesigned ships and choose one.
3. See the fixed price, the facility's capacity, and the expected queue/build duration.
4. Confirm the purchase using Survival credits.
5. The order is reserved for that player.
6. The factory manufactures the ship through the visible construction sequence.
7. The finished ship is delivered to the shared pickup hangar.
8. The player is notified, boards and departs safely.

The shipyard provides the materials as part of the purchase price. A player who earns credits by farming or trading can use this route without hand-crafting the entire spaceship.

### B. Submit blueprint and materials

1. The player has a ship blueprint and visits a factory that can build its size/design.
2. At the terminal, the player submits the blueprint.
3. The GUI previews the ship and **shows a clear material checklist** and any service charge.
4. The player supplies the required blocks/components or materials and any agreed credits.
5. The player confirms the job; the resources are reserved for fabrication.
6. The same physical assembly and viewing sequence occurs.
7. The factory delivers a real copy of the design to the pickup hangar, owned by the customer.

A blueprint is **not** a free instant ship. It represents a design; fabrication still uses real resources and may require a service fee. A custom design includes meaningful functional systems, not just the outer shell.

**Open:** How blueprints are captured, shared, traded or edited, and which exact ingredients the factory accepts. This document records the expected player interaction, not a blueprint file format.

### C. Build a ship yourself in the world

**Explicit owner confirmation:** Manual building must remain possible.

Players may gather materials and construct their own spacecraft **block by block**, without being forced to pay for factory services. They need a normal Survival-friendly way to assemble their creation as a functioning ship, rather than relying on a developer-only command or an awkward testing tool.

The details of manual assembly, selecting the structure, the crafting/placement of a ship core and initial launch are **not** decided here. They belong in a separate manual-shipbuilding discussion. This document only preserves the player's freedom to build independently.

## 8. Safe factory, persistent ownership and departure protection

### Shipyard safe zone — agreed direction

The shipyard has a protected perimeter around the buildings, work areas, collection hangar and immediate departure area.

- No PvP inside the protected area.
- Visitors cannot destroy the factory, interfere with orders or steal materials.
- Hostile ships cannot destroy freshly manufactured or parked ships.
- Ramming and other nonstandard damage paths must not bypass the safe zone.
- Public visibility is fine; unauthorized operating, breaking, cargo access, ownership changes or forced launch are not.
- Ownership is assigned to the customer through the legitimate order/ship-creation process and survives leaving the facility. Authorized crew may be granted access.

### Two-minute protection — explicit owner requirement

**After the newly collected ship exits the shipyard's protected area, it receives 120 seconds of protection** so enemy ships cannot simply camp the exit and instantly destroy it.

Players should clearly see that departure protection is active and how long is left.

**Proposed fairness guardrails discussed:**

- A protected departing vessel cannot use the protection offensively to fire at others or ram them.
- The protection should not be refreshed indefinitely by repeatedly crossing the boundary, disconnecting and reconnecting, or cycling shipyard pickups.
- The launch lane should give players a plausible route away from the facility, rather than trapping them beside campers until exactly 120 seconds elapse.
- Normal Survival combat rules resume when protection expires.

The exact effects on weapons, collision, crew occupants, damage, re-entry and cross-boundary events remain to be defined. The **120-second grace period itself is part of the owner's requested experience**.

## 9. Queues, waiting, parking and notifications

Several players can order ships at the same facility. They should see a simple queue and construction status rather than being told to guess whether the factory is busy.

Suggested plain-language stages:

**Order placed → Waiting for factory → Building → Finished → Moving to hangar → Ready to collect.**

The design calls for real fabrication bays, reserved pickup positions and clear owner notifications.

**Agreed player experience:** Players can leave and return; they should not be forced to stand watching construction. Disconnecting must not simply make a paid order vanish.

**Open:** Number of simultaneous builds, how many ships fit in the hangar, what happens when every slot is occupied, how long a player may leave a delivered ship parked, and whether or how storage fees work. Avoid inventing a punitive rule before this is discussed.

### Illustrative build times, not final balance

During brainstorming, these example durations were suggested:

| Approximate vessel class | Suggested duration |
| --- | --- |
| Tiny shuttle | 1–3 minutes |
| Small fighter/explorer | 3–5 minutes |
| Medium ship/corvette | 5–15 minutes |
| Large ship | 15–30 minutes |
| Capital ship | 30–60 minutes |

They express the desired pacing—**construction is noticeable, not instant; a starter ship isn't an hour-long chore**—but the owner did not lock these exact values. They should remain configurable and subject to playtesting.

## 10. Art direction and atmosphere

The factory should feel like an important place in the universe, not a small crafting station.

**Daytime / public view:** Huge industrial structure in the Overworld, visible manufacturing sections, glass galleries, unmistakable shipyard markings and obvious entrances.

**Inside the build hall:** Tall ceilings, machinery on overhead tracks, articulated arms that reach different ship sections, stacked component storage, powerful work lights, subtle warning illumination and visible construction stages.

**From the gallery:** Players see an incomplete ship being actively worked on. The camera can take in the whole hull outline and the mechanical motion. Construction events are visible rather than hidden entirely behind a text progress bar.

**Moving the ship:** Doors cycle open, securing supports engage, a heavy rail carrier starts moving and the ship travels down a wide corridor. Its motion should look deliberate, slow and weighty.

**Inside the hangar:** Several unique block-built ships at once, numbered parking positions, a large central aisle, an illuminated exit and the sense that other players are arriving and departing.

**Launch moment:** The player enters their completed ship, activates it and heads out through enormous doors into the Overworld, with a clear grace-period indicator.

The visuals should scale down gracefully on lower graphics settings without obscuring orders, bay assignments, ownership or safety status.

## 11. What is agreed versus still open

### Agreed gameplay and visual direction

- Physical, map-discoverable shipyard/factory locations in the Overworld.
- A combined manufacturing facility and shared collection hangar.
- Clear purchase and blueprint/material ordering through a GUI inside that facility.
- A glass gallery where players watch visible robotic ship assembly.
- A stationary construction platform with moving arms/gantries as the primary factory image.
- An intended industrial rail-platform journey from fabrication to pickup.
- A large shared hangar containing multiple players' completed spacecraft.
- Persistent ownership: buyers can collect their ships; other visitors cannot steal them.
- A protected no-PvP/no-grief shipyard perimeter.
- **120 seconds of ship departure protection** beyond the safe boundary.
- Manual, block-by-block self-built ships remain possible outside the shipyard.
- Easy-to-understand player interactions despite cinematic machinery and more complex systems behind the scenes.

### Not yet settled / not to be presented as implemented

- Exact generated building designs, counts and map coordinates.
- Exact sizes and numbers of assembly and collection bays.
- Detailed rig/animation models, VFX assets, audio and machine behavior.
- A proven physical transport/relocation path for real assembled Valkyrien Skies ships.
- Whether pickup departure uses manual piloting, automatic departure or both.
- Blueprint acquisition and sharing rules, blueprint formats and ingredient lists.
- Exact costs, construction durations and capacity policy.
- Full-hangar behavior and rules for ships left parked.
- Fine-grained safe-zone and timed-protection edge cases.
- Player-operated shipyards and orbital-scale factory implementations.

## 12. One scene that captures the whole vision

A player who earned money from an Overworld sugar-cane farm opens their map and travels to a shipyard. At the terminal they buy a small spacecraft, or instead hand over a blueprint and their collected materials. A screen directs them to the public observation windows. Behind the glass, a projected outline hangs over an empty pad. Gantries glide overhead; robotic arms swing toward the frame, placing blocks while welding light flashes. Slowly the hull, engines and interior take shape.

When the build completes, the machines retract. A heavy carrier engages beneath the ship. Huge factory doors open and the completed ship rides down the rail corridor into a busy shared hangar. There are other players' spacecraft parked nearby. The player follows a bay sign to their vessel, which already belongs to them and cannot be stolen by another visitor. They board, the hangar doors open, and they leave with a visible **two-minute protected departure** before the ordinary Survival world takes over.

**That scene—not an instant-spawn button—is the intended Voidcraft Survival shipyard experience.**
