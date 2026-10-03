# ADR-0098: The Helm's power distribution, and APPROACH or FOLLOW handed back to the crew

- **Status:** **Accepted**; D2's engines-below-balanced rule **amended 2026-10-03** (see D2 and "Measured on a live
  server")
- **Decision date:** 2026-10-01
- **Owning issue:** #283 (the Helm), under #269; the owner's task list items #35 and #36
- **Related:**
  - ADR-0017: the generation governor and the allocator's solve.
  - ADR-0018: stations, sessions and leases.
  - ADR-0064: weight support, which nothing here may starve.
  - ADR-0077: the Helm's throttle lever, which the engines' share works through.
  - ADR-0091: Helm courses that outlive their pilot, whose hand-back D4 repairs.
- **Verification:**
  - `PowerDistributionTest`: twelve pips, each family two to eight, factors, rebalancing from every reachable
    distribution.
  - `HelmNavigationStationTest`: only the leaseholder moves the pips, through `helm.set_power_distribution`;
    BALANCE puts them back.
  - `HelmAutopilotTest.enginesShareScalesTheStick`: below a balanced share the stick is scaled; weight support is
    not.
  - `PropulsionSystemTest.enginesShareRatesTheThrusters`: above it every actuator's rated thrust is raised, and
    the actuator generation turns over; below it every actuator but a lift engine is rated down
    (`enginesBelowBalancedLeaveLiftEnginesAtTheirFullRating`).
  - `PowerAllocationSystemTest.enginePipsScaleActuatorDraw`: the watts each actuator asks for scale the same way.
  - `EndeavourLevelFlightTest.enginePipsScaleHerAchievedForwardForceAndTwoPipsNeverDropHer`: on the Endeavour's own
    hull the achieved forward force is half at two pips and double at eight, and at two pips All Stop still holds
    her in the air.
  - `ShieldPowerMathTest.demandScalesWithTheShieldsFactor`: a region asks for its recharge rate times its factor.
  - `HelmNavKeysTest`, `HelmConsolePanelTest`, `HelmStatusWordsTest`: the pips' ids, layout and status word.
  - `CourseKeeperIntegrationTest.followFliesOnWhenTheCrewTakeItBack`: the D4 repair, on the sandbox Endeavour.
  - `verification/helm-course/capture.sh`: the live run in a real client (see its README).

## Context

The owner asked for "a throttle slider plus a power-distribution slider (engines/shields/weapons) on the flight
page", and for courses that keep flying after the pilot leaves the Helm. The throttle slider shipped first, with
the existing `helm.set_throttle` command.

A power distribution needs three things:

- something on the server that decides what each family gets;
- a way for the Helm to change it;
- an effect on each family that a crew can feel and that the systems already have a lever for.

Voidcraft's allocator (ADR-0017) serves loads by priority. It has no notion of a family's "share", and giving it one
would change every ship's solve. Each family already has its own rate, though:

- a shield region asks for its emitters' recharge rate;
- an energy weapon asks for its capacitor's charge rate;
- an actuator asks for the watts its rated thrust needs.

A share can scale those rates without touching the allocator at all.

ADR-0091's live run (2026-10-01, `verification/helm-course`) also found a fault: a FOLLOW kept by the server seat
read `TARGET_LOST` and held the moment a crew member sat back down.

## Decision

### D1. Twelve pips, each family two to eight

`PowerDistribution(engines, shields, weapons)` is a model record:

- **Pips.** Always twelve, each family holding 2 to 8. BALANCED (4/4/4) is how every ship ran before.
- **Factor.** A family's factor is its pips over four: 0.5 to 2.0, and exactly 1 when balanced. Every effect
  below short-circuits at exactly 1, so a balanced ship's numbers are bit-for-bit what they were.
- **Moving one family.** `with(family, pips)` sets it and rebalances the other two in proportion to what they
  held, each kept in bounds. The pilot moves one thing and the other two follow, as a bar of pips does in every
  game that has one.
- **Where it lives.** The Helm keeps it per ship, beside the throttle lever, between pilots. A retired ship forgets
  it. A restart puts it back to balanced, as it does the throttle.
- **No sum to balance.** Pips are not watts. A ship's reactors produce what they produce, and the distribution
  decides how fast each family asks for its share of that.

### D2. What each family's factor does

- **Shields.** Each region's demand is its emitters' recharge rate times the factor
  (`ShieldPowerMath.demand(..., rateFactor)`). A region stores what it is served, so eight pips recharge at twice
  the rate and two pips at half, as long as the reactors can serve it.
- **Energy weapons.** Each mount's charge demand is its charge rate times the factor (`WeaponSystem.declareDemand`).
  The capacitor fills by what is delivered, so the factor is the refire rate.
  - Launchers are unchanged: their power is not what limits their rate.
- **Engines above balanced.** Every actuator's rated thrust is raised by the factor, and so are the watts it asks
  for.
  - `PropulsionSystem` samples carry the raised thrust. A change of factor marks the ship's samples dirty, so the
    allocator re-solves and the actuator generation turns over, exactly as a component change would.
  - `PowerAllocationSystem` asks for the raised watts. If the reactors cannot serve them, she is power-starved the
    ordinary way, and the Helm reads so.
- **Engines below balanced.** Two things scale, and a lift engine is not one of them.
  - **The stick** is scaled, through the throttle lever: the effective lever is `throttle × factor`
    (`HelmSystem.stickOf`). It applies both to the pilot's keys and to the autopilot.
  - **Every actuator except a lift engine is rated down by the factor, in thrust and in the watts it asks for**
    (`ThrusterTypes.enginePipScale`, read by `PropulsionSystem` and `PowerAllocationSystem`). The rating is what
    makes the pips bite at the top of the lever; scaling the stick alone does not (see "Measured on a live server":
    a full lever asks for several times a hull's capacity, so a half lever is still saturated). Rated down, the
    force a lever gets is the factor times what it got at a balanced share at every lever, and the watts freed are
    there for the shields and weapons that were given more.
  - Weight support, levelling, damping, the emergency stop and the autopilot's own braking are assists, not the
    pilot's ask, and the stick scaling does not touch them (ADR-0077's split). They fly on the actuators, so they
    have the factor's share of the thrusters' authority.
  - **She never falls because the pilot took power from her engines.** Her lift engines are exactly what carries
    her weight (ADR-0064), and they keep their full rating and draw at any pips, so the exemption is what makes it
    safe to rate the rest down. A hull whose weight is carried by maneuvering thrusters instead of lift engines
    has no such guarantee at two pips: the unit and flight tests pin the lift exemption and the Endeavour's
    hold, not every hull a player can build.

### D3. The command, the keys and the panel

- **Command.** `helm.set_power_distribution` (FLIGHT domain, ACTION) carries
  `PowerDistributionPayload(Optional<PowerFamily> family, int pips)`; an empty family means BALANCE.
  - `HelmPowerDistributionHandler` admits it through the same pipeline as the throttle.
  - Only the Helm's leaseholder moves the pips; a client origin is refused (`HelmCommands`).
- **Keys.** The pips are button ids 84 to 104, seven for each family (2 to 8 pips), and BALANCE is 122. All are
  below 128, as a click packet's signed byte requires.
  - The pips are Helm-only ids, dispatched after the role check. They do not collide with Tactical's ids of the
    same number, nor with the viewer's global 110 to 121.
- **Status.** The Helm's status container carries the distribution in slot 48 as `e·100 + s·10 + w`. The keypad
  slots move to 49 to 55.
- **Panel.** On the FLIGHT page, under the attitude row, there is a "Power" heading with a BALANCE key, then one row
  per family: its name, eight pips and its factor (`×1.50`).
  - A family above balanced lights its pips bright, one below lights them amber, and one at balanced lights them
    in the normal colour.
  - A click on a pip sets that family to that many pips; the first pip counts as two.
  - `HelmConsolePanelTest` audits that the pips sit inside the keys column, clear of every key and of each other,
    and under BALANCE. It also checks that a click maps to its family and pips, and that what is lit matches the
    distribution.
- **Inspection.** `inspect flight` line 1a appends `power=E4 S4 W4`.

### D4. An APPROACH or FOLLOW handed back flies on the crew's own picture

ADR-0091's keeper re-finds an APPROACH or FOLLOW target from its own server seat's sensor picture. When a crew
member sits down, the lease and the course go back to them, and the keeper's seat closes.

**The fault.** The course's target was still the keeper's seat's contact. A closed seat's picture is gone, so the
autopilot read `TARGET_LOST` and held.

**The repair.** When the keeper hands a course with a target back, it remembers the order and the target ship.

- Each tick it looks for the same ship in the crew seat's own picture, among the contacts that seat may navigate
  by. When it finds it, it selects it as that seat's Helm target and re-aims the engaged autopilot at it
  (`HelmSystem.retargetAutopilot`). The new seat's Helm then shows the target too.
- It stops looking once that is done, if the crew change the order, or after `RETARGET_TICKS` (400).
- It never picks a target the crew's seat could not have picked itself.

## Consequences

- A pilot can trade shields for engines or weapons, and the trade is felt:
  - shields recharge faster or slower;
  - energy weapons refire faster or slower;
  - she accelerates harder, at the reactor's cost.
  It works through the levers each system already had. The allocator's priorities and every balanced ship are
  untouched.
- **More engine power costs real power.** At eight engine pips her actuators ask for twice their watts. A ship whose
  reactors cannot serve that will be power-starved, which is the honest outcome.
- **Fewer engine pips lower her maneuvering ceiling, not her lift.** The weight her lift engines can hold is
  unchanged. How hard she can push, turn and brake falls with the factor, and so do the watts those actuators ask
  for.
- **NPC crews and ENGAGE ALL** use the same command, so they could move the pips. None does yet.
- **No persistence.** The distribution, like the throttle, is not saved.
- A course handed back to the crew no longer drops its target.

## Measured on a live server (2026-10-03)

`/voidcraftdev helm <ship> power …` (added for this check) moves the pips on a real dedicated server with the
Endeavour from `scenario sandbox ship endeavour`; `inspect shield` and `inspect flight` read the result. These were
two one-off driver scripts whose logs are not committed, so the numbers below are the record; the shield run
sampled `inspect shield` every 1.5 s, and the engine run held full forward for nine seconds before reading line 4 of
`inspect flight`. Taking the Helm for the command costs the previous holder their stick (the dev command's
server grant says so in its reply).

- **Shields: exactly as written.** After a 600-point hit on the dorsal face the first sample read 476, 552 and 438 charge at 4, 8
  and 2 pips. It then recharged 120, 240 and 60 a step (one `inspect` every 1.5 s): ×1, ×2 and ×0.5. A second run at
  4 pips repeated the first (120 a step).
- **Engines above balanced: as written.** The same full-forward stick gave an achieved forward force of
  10,000,000 N at 4 pips and 20,000,000 N at 8 (250,000 N and 500,000 N per actuator).
- **Engines below balanced: nothing, until the 2026-10-03 amendment of D2.** With the stick scaled and no actuator
  rated down, 2 pips achieved the same 10,000,000 N as 4. The stick was scaled as first written (the requested
  force fell from 53.8 MN to 25.0 MN), but a full lever asks for five times what her actuators can give, so the
  half lever was still saturated and the allocator answered the same; the pips only showed below a lever of about
  19% at four pips. The in-process Endeavour reproduced it (`1.0E7 of 1.0E7`), which is what the fix's test fails
  on first.
- **After the amendment (every actuator but a lift engine rated down, same commands):** full forward, read from
  `inspect flight` line 4 nine seconds in, was **5,000,000 N at 2 pips, 10,000,000 N at 4 and 20,000,000 N at 8**
  (again 10,000,000 N when the pips went back to 4): exactly 0.5, 1 and 2. Her lift was not touched: the vertical
  force read 24.8 MN throughout, and at two pips her height moved from y -53.98 to -53.87 over the burn. One run,
  one dedicated server, the Endeavour from `scenario sandbox ship endeavour`; a one-off driver script, not
  committed.
- **Weapons: unit-tested, not run live.** `WeaponSystemTest.weaponsPipsScaleTheChargeRate` shows a beam mount's
  capacitor charging at 2×, 1× and 0.5× its rate at 8, 4 and 2 pips. No live fire was measured.

## Alternatives considered

- **Allocator priority by family.** This would have needed a family share inside the solve. It would also have
  changed every ship's allocation, including balanced ones, and starved families outright instead of slowing
  them. Rejected.
- **Lower every actuator's rated thrust below a balanced engine share.** This would have weakened weight support, so
  she could sink when the pilot took power from engines. It was rejected for the stick scaling alone in the first
  version of D2, and that alone turned out to do nothing at a full lever. Rating every actuator *except the lift
  engines* down keeps the reason for the rejection and gives the pips their effect (2026-10-03).
- **Make the throttle's demand follow the hull's capacity** (a full lever asking for what she can give, so a half
  lever is half of that). It would make the pips bite with the stick alone, but it changes what every lever
  position means on every ship, which is ADR-0077's decision and its own issue.
- **A continuous slider.** Pips are easier to read at a glance and to click exactly. They also fit the click
  packet's byte without a new channel.
- **Keeping the keeper's seat open after the hand-back.** A seat nobody sits in would hold a sensor picture and a
  navigation target for nobody. Re-aiming at the crew's own picture keeps one seat per course.
