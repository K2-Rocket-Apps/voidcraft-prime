# ADR-0174: Supercapital and Strategic component classes

- **Status:** **Proposed**, 2026-11-27, for the owner's review in the pull request that implements it.
- **Extends:** [ADR-0070](0070-component-classes-and-capital-armour.md) (classes),
  [ADR-0148](0148-hull-polarization-breach-fields-and-cloaking.md) (hull fields),
  [ADR-0165](0165-nullstar-ship-impacts.md) (Nullstar).
- **Plan and balance table:** [`docs/design/five-class-expansion-plan.md`](../design/five-class-expansion-plan.md).
- **Owner direction:** the five-class request of 2026-11-27, which gives the shield, polarization and Nullstar
  values as requirements. The owner later added: "Leave drones alone; do not expand drones into the new classes."

## Context

`ComponentGrade` has three classes. The owner asks for two more above Capital across every graded family, two Endeavour
refits that use them, and two original ships. An audit (plan §1.3) found 24 places that assume three classes. The worst
are the `all()` widening, the `== CAPITAL ? … : STANDARD` defaults that compile and silently mis-classify, a 2-bit
class field on the Tactical wire, and length-3 client arrays indexed by ordinal.

## Decisions

### D1. Append two constants; no codec version bump

`SUPERCAPITAL` (wire code 3, health 600, suffix `supercapital`) and `STRATEGIC` (wire code 4, health 1,500, suffix
`strategic`) are declared after `CAPITAL`. Declaration order stays size order, and every ordinal already written to a
wire keeps its meaning. `ComponentCodec` stays at version 3: its class byte already holds any code, and codes 3 and 4
simply become known. An older build still refuses a code it does not know as corrupt data, which is ADR-0070 D5's rule.
`ComponentGrade.sizeRank()` (1 to 5) is the only way to compare sizes. `ordinal()` is not a size.

### D2. `all()` no longer seeds a family's set

The new `ComponentGrade.throughCapital()` is `{LIGHT, STANDARD, CAPITAL}`. A family declares the classes it is really
built in, and a family built in all five declares `all()` deliberately, together with its blocks, tuning and assets.
No family gains a class by accident.

### D3. No silent defaults

Every comparison that defaulted an unknown class to STANDARD or to CAPITAL becomes an exhaustive switch or a
`sizeRank()` comparison. A family that does not support a class keeps refusing it at registration with
`UNSUPPORTED_GRADE`, as ADR-0070 D2 does.

### D4. Drones stay three-class

At the owner's direction, repair drones, drone bays and drone fabrication remain LIGHT, STANDARD and CAPITAL. Repair
work on a Supercapital or Strategic component is ranked as Capital work for the drone's "drone class ≥ work class" rule
(`RepairMaterialCatalog.droneWorkGrade`). It is still priced at its own class's material cost. A capital drone can
therefore service the new classes, and nothing in the drone code learns about them.

### D5. Separate capacity, recharge and thermal terms

Shields, hull fields and reactors get explicit per-class values for capacity, regeneration, heat, cooling and recovery,
as listed in plan §3. The new classes do not reuse the capacity multiple for regeneration. Every existing class's
numbers are unchanged.

### D6. The Capital Nullstar is reduced

The owner's explicit rebalance: Light 20,000, Standard 60,000, **Capital 100,000** (was 250,000), Supercapital
175,000, Strategic 250,000 EU a round. A round already in flight keeps the budget its ledger locked.

### D7. Graded power trunk

`power_conduit` and `power_breaker` gain Supercapital and Strategic blocks, rated per cell at 512 W and 2,048 W
(conduit) and 1,024 W and 4,096 W (breaker). `OverloadMath` rates a network by summing each cell's class rating.
Plain conduit and breakers keep 32 W and 64 W.

### D8. Class marks that do not rely on colour

- Light: one narrow band.
- Capital: one wide notched band.
- Supercapital: two bands with chevrons.
- Strategic: a wide band with a diamond and rails.

## Consequences

- Every existing block id, save and wire keeps its meaning. The deliberate exceptions are the capital Nullstar's energy
  and the Tactical readiness wire version.
- A family gains the new classes through ADR-0070 D3's procedure: one `GradedBlocks.register` with the wider set, its
  tuning arms, its Fabric ids and its assets.
- Drones keep their three classes until an owner decision changes D4.

## Amendment (ADR-0184, 2026-12-27)

The five new sensors' classes each add a capability as well as range and draw, as fixed data (rule change R16, [ADR-0184](0184-scanning-in-space-survey-instruments-and-the-long-range-array.md) D3).
