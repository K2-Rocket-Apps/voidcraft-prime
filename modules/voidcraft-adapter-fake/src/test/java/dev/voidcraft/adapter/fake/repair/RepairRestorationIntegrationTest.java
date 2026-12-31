package dev.voidcraft.adapter.fake.repair;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.power.PowerDiscoveryRules;
import dev.voidcraft.domain.power.PowerLinkExtension;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.damage.ProductionMaterialCatalog;
import dev.voidcraft.domain.repair.EmergencyCableTuning;
import dev.voidcraft.model.atmosphere.DamageControlTask;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.power.PowerLinkLoad;
import dev.voidcraft.model.power.PowerShedReason;
import dev.voidcraft.model.repair.RepairFaultCode;
import dev.voidcraft.model.repair.RepairKind;
import dev.voidcraft.model.repair.RepairStatus;
import dev.voidcraft.model.repair.RepairTask;
import dev.voidcraft.model.repair.RepairTools;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #33 acceptance criteria 2, 3, 4 and 6, and section 8's second required experiment: a
 * repair changes the physical cause, and the ship's real power and atmosphere recover only after
 * the ordinary topology and system passes have run.
 *
 * <p>Every case runs on {@link RepairIntegrationHarness} — the shipped composition over the fake
 * Ship API — and every case's damage is a real committed hit through {@code DamageEngine}. Nothing
 * here hands the repair system a work order: the task, its family, its replacement block, and its
 * cause all come from {@code RepairSystem.onDamageCommitted} reading a committed {@code
 * DamagePlan}, which is the only way production ever mints one.
 *
 * <p>The point every case is making is the same one: <b>a repair changes a block, and nothing
 * else.</b> No case here sets a graph, a pressure, an allocation share, or a component state.
 */
class RepairRestorationIntegrationTest {

    @Test
    @DisplayName("committed damage alone derives the repair family and the replacement block")
    void committedDamageAloneDerivesTheFamilyAndTheReplacementBlock() {
        RepairIntegrationHarness ship = RepairIntegrationHarness.settledShip();
        assertTrue(ship.damageControlTasks().isEmpty(), "an undamaged ship reports no work");

        ship.destroy(RepairShip.CRITICAL_CONDUIT, 1L);

        var conduitTask = ship.anyRepairTaskAt(RepairShip.CRITICAL_CONDUIT).orElseThrow();
        assertEquals(RepairKind.CONDUIT, conduitTask.kind(),
                "a destroyed conduit must mint the conduit family, not a generic hull seal");
        assertEquals(PowerTypes.CONDUIT_BLOCK, conduitTask.replacement(),
                "and the replacement must be the exact block the server watched being destroyed");
        assertEquals(RepairTools.CONDUIT_SPLICER, conduitTask.recipe().tool(),
                "so the crew is sent for the conduit splicer");

        RepairIntegrationHarness hull = RepairIntegrationHarness.settledShip();
        hull.destroy(RepairShip.BREACH_WALL, 2L);

        var hullTask = hull.anyRepairTaskAt(RepairShip.BREACH_WALL).orElseThrow();
        assertEquals(RepairKind.HULL_SEAL, hullTask.kind());
        assertEquals(RepairShip.PLATING, hullTask.replacement());
        assertEquals(RepairTools.HULL_SEALER, hullTask.recipe().tool());
    }

    @Test
    @DisplayName("the far end of a boom whose length was shot away is still repaired, though it is beyond the two "
            + "chunks kept resident round what is left of her (ADR-0030's fifth amendment)")
    void theEndOfAShotAwayBoomIsRepaired() {
        RepairIntegrationHarness ship = RepairIntegrationHarness.settledShipWithBoom(60);
        BlockCell tip = RepairIntegrationHarness.boomCell(60);
        ship.destroy(tip, 70L);
        RepairTask task = ship.anyRepairTaskAt(tip).orElseThrow();
        List<BlockCell> rest = new ArrayList<>();
        for (int i = 1; i < 60; i++) {
            if (!ship.blockAt(RepairIntegrationHarness.boomCell(i)).equals(BlockTypeId.AIR)) {
                rest.add(RepairIntegrationHarness.boomCell(i));
            }
        }
        ship.shootAway(rest);
        ship.residentWithinHullPlus(32);
        ship.run(2);

        assertEquals(RepairStatus.COMPLETED, ship.repairAt(tip, task.kind(), 71L).status(),
                "a repair at a cell 60 beyond her blocks must not be refused as not resident");
        assertEquals(task.replacement(), ship.blockAt(tip));
    }

    @Test
    @DisplayName("a severed conduit is restored and downstream power returns through normal topology")
    void aSeveredConduitIsRestoredAndDownstreamPowerReturns() {
        RepairIntegrationHarness ship = RepairIntegrationHarness.settledShip();
        ComponentKey consumer = ship.keyAt(RepairShip.CONSUMER);
        int baseline = ship.deliveredWatts(consumer);
        assertTrue(baseline > 0, "the intact ship must serve its downstream consumer");

        ship.destroy(RepairShip.CRITICAL_CONDUIT, 10L);

        assertEquals(0, ship.deliveredWatts(consumer),
                "losing the only feed must isolate everything downstream of it");
        assertEquals(ComponentOperatingState.DESTROYED,
                ship.componentAt(RepairShip.CRITICAL_CONDUIT).orElseThrow().operatingState(),
                "a committed hit marks the component destroyed rather than removing it");

        assertEquals(RepairStatus.COMPLETED,
                ship.repairAt(RepairShip.CRITICAL_CONDUIT, RepairKind.CONDUIT, 11L).status());

        assertEquals(PowerTypes.CONDUIT_BLOCK, ship.blockAt(RepairShip.CRITICAL_CONDUIT),
                "the repair must put the real conduit block back");
        assertEquals(ComponentOperatingState.OPERATIONAL,
                ship.componentAt(RepairShip.CRITICAL_CONDUIT).orElseThrow().operatingState(),
                "and ordinary discovery must re-author a working component from the restored block");
        assertEquals(baseline, ship.deliveredWatts(ship.keyAt(RepairShip.CONSUMER)),
                "downstream power must return to its pre-damage figure");
    }

    @Test
    @DisplayName("the block lands before the power does, so the repair never patches the allocation")
    void theBlockLandsBeforeThePowerDoes() {
        RepairIntegrationHarness ship = RepairIntegrationHarness.settledShip();
        ComponentKey consumer = ship.keyAt(RepairShip.CONSUMER);
        int baseline = ship.deliveredWatts(consumer);
        ship.destroy(RepairShip.CRITICAL_CONDUIT, 20L);
        assertEquals(0, ship.deliveredWatts(consumer));

        int wattsOnCommitTick = ship.repairAndReadWattsOnCommitTick(
                RepairShip.CRITICAL_CONDUIT, RepairKind.CONDUIT, 21L, consumer);

        assertEquals(0, wattsOnCommitTick,
                "on the very tick the block commits the graph has not rebuilt yet, so a restored "
                        + "figure here would mean the repair wrote the derived state itself");
        assertEquals(PowerTypes.CONDUIT_BLOCK, ship.blockAt(RepairShip.CRITICAL_CONDUIT),
                "the physical cause is nonetheless already fixed on that tick");

        ship.settle();
        assertEquals(baseline, ship.deliveredWatts(ship.keyAt(RepairShip.CONSUMER)),
                "and once topology and the solve have run, the real watts come back");
    }

    @Test
    @DisplayName("sealing a real breach lets the vented room repressurise through ordinary flow")
    void sealingARealBreachLetsTheVentedRoomRepressurise() {
        RepairIntegrationHarness ship = RepairIntegrationHarness.settledShip();
        double sealed = ship.pressureAt(RepairShip.ROOM_SAMPLE);
        assertTrue(sealed > 0.0, "the intact room must hold pressure");

        ship.destroy(RepairShip.BREACH_WALL, 30L);
        // Measured on this fixture: the room falls through 45% of sea level at 300 ticks and
        // settles near 12% by 1,500, where the leak and one life-support unit balance. 700 ticks
        // is comfortably past the knee and well short of the floor.
        ship.run(700);

        double vented = ship.pressureAt(RepairShip.ROOM_SAMPLE);
        assertTrue(vented < sealed * 0.3,
                "an open wall must vent the room it opens; " + sealed + " -> " + vented);

        assertEquals(RepairStatus.COMPLETED,
                ship.repairAt(RepairShip.BREACH_WALL, RepairKind.HULL_SEAL, 31L).status());
        assertEquals(RepairShip.PLATING, ship.blockAt(RepairShip.BREACH_WALL),
                "the seal must be a real block again");
        var repairedMaterial = ProductionMaterialCatalog.create().profileOf(
                ship.blockAt(RepairShip.BREACH_WALL));
        assertEquals("voidcraft:hull_plate", repairedMaterial.id().toString(),
                "the repaired physical block must use the new hull profile");
        assertEquals(72, repairedMaterial.destroyCost());

        ship.run(2_500);
        double restored = ship.pressureAt(RepairShip.ROOM_SAMPLE);
        assertTrue(restored > sealed * 0.7,
                "a sealed room must repressurise most of the way back through life support; "
                        + vented + " -> " + restored + " against " + sealed);
    }

    @Test
    @DisplayName("an unsealed breach keeps venting, so the seal is what the recovery depends on")
    void anUnsealedBreachKeepsVenting() {
        RepairIntegrationHarness ship = RepairIntegrationHarness.settledShip();
        double sealed = ship.pressureAt(RepairShip.ROOM_SAMPLE);
        ship.destroy(RepairShip.BREACH_WALL, 40L);
        ship.run(700);
        double vented = ship.pressureAt(RepairShip.ROOM_SAMPLE);

        // The same 2,500 ticks the sealed room uses to climb back past 70% of sea level.
        ship.run(2_500);

        double afterWaiting = ship.pressureAt(RepairShip.ROOM_SAMPLE);
        assertTrue(afterWaiting <= vented,
                "with the hole still open, time alone must not refill the room; " + vented
                        + " -> " + afterWaiting);
        assertTrue(afterWaiting < sealed * 0.3,
                "it must stay vented, not drift back to sea level");
        assertEquals(BlockTypeId.AIR, ship.blockAt(RepairShip.BREACH_WALL));
    }

    @Test
    @DisplayName("life support draws real watts only once there is something for it to do")
    void lifeSupportDrawsRealWattsWhileRepressurising() {
        RepairIntegrationHarness ship = RepairIntegrationHarness.settledShip();
        ComponentKey unit = ship.keyAt(RepairShip.LIFE_SUPPORT);
        assertEquals(0, ship.deliveredWatts(unit),
                "a room already at pressure gives life support nothing to reserve watts for");

        ship.destroy(RepairShip.BREACH_WALL, 50L);
        ship.run(700);
        ship.repairAt(RepairShip.BREACH_WALL, RepairKind.HULL_SEAL, 51L);
        ship.run(4);

        assertTrue(ship.deliveredWatts(ship.keyAt(RepairShip.LIFE_SUPPORT)) > 0,
                "a sealed but depressurised room must have life support actually drawing power");
    }

    @Test
    @DisplayName("an emergency cable reconnects the run as a real conduit at a lower declared rating")
    void anEmergencyCableReconnectsTheRunAsARealConduitAtALowerRating() {
        RepairIntegrationHarness ship = RepairIntegrationHarness.settledShip();
        ComponentKey consumer = ship.keyAt(RepairShip.CONSUMER);
        int baseline = ship.deliveredWatts(consumer);
        ship.destroy(RepairShip.CRITICAL_CONDUIT, 60L);
        assertEquals(0, ship.deliveredWatts(consumer));

        assertEquals(RepairStatus.COMPLETED,
                ship.installEmergencyCable(RepairShip.CRITICAL_CONDUIT, 61L).orElseThrow().status());

        assertEquals(PowerTypes.EMERGENCY_CABLE_BLOCK, ship.blockAt(RepairShip.CRITICAL_CONDUIT));
        ComponentRecord cable = ship.componentAt(RepairShip.CRITICAL_CONDUIT).orElseThrow();
        assertEquals(PowerTypes.CONDUIT, cable.typeId(),
                "the cable must be discovered as the ordinary conduit type, not a parallel graph");
        PowerLinkExtension link = (PowerLinkExtension) cable.extension().orElseThrow();
        assertEquals(PowerDiscoveryRules.EMERGENCY_CABLE_LINK_CAPACITY, link.linkCapacity());
        assertTrue(link.linkCapacity() < PowerDiscoveryRules.DEFAULT_LINK_CAPACITY,
                "and it must be discovered at a lower rating than the conduit it replaces");
        assertTrue(ship.deliveredWatts(ship.keyAt(RepairShip.CONSUMER)) > 0,
                "the run must be genuinely reconnected, not merely reported as connected");
    }

    @Test
    @DisplayName("the cable's lower rating throttles the load behind it to exactly that rating")
    void theCablesLowerRatingThrottlesWhatItCarries() {
        // This case used to pin the opposite: that the rating was discovered and then ignored,
        // because ADR-0012 D6 allocated against declared capacities and never read an edge. It is
        // rewritten rather than deleted, as it said it should be, now that ADR-0038 D3's metered
        // cut links land the throttling half of criterion 4.
        RepairIntegrationHarness ship = RepairIntegrationHarness.settledShip();
        ComponentKey consumer = ship.keyAt(RepairShip.CONSUMER);
        int baseline = ship.deliveredWatts(consumer);
        int demand = ship.demandedWatts(consumer);
        ship.destroy(RepairShip.CRITICAL_CONDUIT, 70L);
        ship.installEmergencyCable(RepairShip.CRITICAL_CONDUIT, 71L).orElseThrow();

        ComponentKey afterCable = ship.keyAt(RepairShip.CONSUMER);
        int overCable = ship.deliveredWatts(afterCable);

        assertTrue(demand > PowerDiscoveryRules.EMERGENCY_CABLE_LINK_CAPACITY,
                "the fixture must demand more than the cable is rated for, or this proves nothing");
        assertEquals(demand, baseline, "the conduit it replaced served the whole demand");
        assertEquals(PowerDiscoveryRules.EMERGENCY_CABLE_LINK_CAPACITY, overCable,
                "the cable carries its rating and the rest of the demand is refused");
        assertEquals(PowerShedReason.LINK_LIMITED, ship.shedReason(afterCable),
                "and the refusal names the cable, not a shortage of generation");
        List<PowerLinkLoad> overloaded = ship.overloadedLinks();
        assertFalse(overloaded.isEmpty(), "a rating that refuses watts is an overloaded link");
        PowerLinkLoad load = overloaded.get(0);
        assertTrue(load.touches(RepairShip.CRITICAL_CONDUIT),
                "the overloaded link must be the one the cable runs through");
        assertEquals(PowerDiscoveryRules.EMERGENCY_CABLE_LINK_CAPACITY, load.flowWatts());
        assertEquals(demand - PowerDiscoveryRules.EMERGENCY_CABLE_LINK_CAPACITY,
                load.throttledWatts());
    }

    @Test
    @DisplayName("a cable held at its limit burns out through the ordinary removal path")
    void aSustainedOverloadBurnsTheCableOut() {
        RepairIntegrationHarness ship = RepairIntegrationHarness.settledShip();
        ship.destroy(RepairShip.CRITICAL_CONDUIT, 100L);
        ship.installEmergencyCable(RepairShip.CRITICAL_CONDUIT, 101L).orElseThrow();
        assertEquals(PowerTypes.EMERGENCY_CABLE_BLOCK, ship.blockAt(RepairShip.CRITICAL_CONDUIT));
        assertTrue(ship.cableOverloadTicks(RepairShip.CRITICAL_CONDUIT) > 0,
                "the overload must already be accumulating while the cable still stands");

        ship.run(EmergencyCableTuning.defaults().overloadTicksToFailure() + 2);

        assertEquals(BlockTypeId.AIR, ship.blockAt(RepairShip.CRITICAL_CONDUIT),
                "a cable asked for more than its rating for its whole budget must fail");
        assertTrue(ship.componentAt(RepairShip.CRITICAL_CONDUIT).isEmpty(),
                "and the component goes with it through ordinary discovery");
        assertTrue(ship.cablesOnShip().isEmpty(), "the lease is released with the block");
        assertEquals(0, ship.deliveredWatts(ship.keyAt(RepairShip.CONSUMER)),
                "the run is isolated again, exactly as it was before the cable");
    }

    @Test
    @DisplayName("a cable inside its rating is never burned out by the overload budget")
    void aCableWithinItsRatingSurvivesItsWholeLifetime() {
        RepairIntegrationHarness ship = RepairIntegrationHarness.settledShip();
        ship.setConsumerDemand(RepairShip.CONSUMER, PowerDiscoveryRules.EMERGENCY_CABLE_LINK_CAPACITY);
        ship.destroy(RepairShip.CRITICAL_CONDUIT, 110L);
        ship.installEmergencyCable(RepairShip.CRITICAL_CONDUIT, 111L).orElseThrow();

        ship.run(EmergencyCableTuning.defaults().overloadTicksToFailure() * 2);

        assertEquals(0, ship.cableOverloadTicks(RepairShip.CRITICAL_CONDUIT),
                "a cable carrying what it is rated for takes no overload at all");
        assertEquals(PowerTypes.EMERGENCY_CABLE_BLOCK, ship.blockAt(RepairShip.CRITICAL_CONDUIT));
        assertEquals(PowerDiscoveryRules.EMERGENCY_CABLE_LINK_CAPACITY,
                ship.deliveredWatts(ship.keyAt(RepairShip.CONSUMER)),
                "and it serves the whole demand, because the demand fits");
        assertTrue(ship.overloadedLinks().isEmpty());
    }

    @Test
    @DisplayName("maintaining a cable extends its lifetime through the same action contract")
    void maintainingACableExtendsItsLifetimeThroughTheSameActionContract() {
        RepairIntegrationHarness ship = RepairIntegrationHarness.settledShip();
        ship.destroy(RepairShip.CRITICAL_CONDUIT, 80L);
        ship.installEmergencyCable(RepairShip.CRITICAL_CONDUIT, 81L).orElseThrow();
        long firstExpiry = ship.cablesOnShip().get(0).expiresAtTick();
        ship.run(20);

        assertEquals(RepairStatus.COMPLETED,
                ship.installEmergencyCable(RepairShip.CRITICAL_CONDUIT, 82L).orElseThrow().status());

        assertEquals(1, ship.cablesOnShip().size(), "maintenance must not add a second cable");
        assertTrue(ship.cablesOnShip().get(0).expiresAtTick() > firstExpiry,
                "a second click on a live cable must extend it rather than refuse or duplicate it");
        assertEquals(PowerTypes.EMERGENCY_CABLE_BLOCK, ship.blockAt(RepairShip.CRITICAL_CONDUIT),
                "and the physical block must be left exactly as it was");
    }

    @Test
    @DisplayName("an expired emergency cable is removed and the run is isolated again")
    void anExpiredEmergencyCableIsRemovedAndTheRunIsIsolatedAgain() {
        RepairIntegrationHarness ship = RepairIntegrationHarness.settledShip();
        ship.destroy(RepairShip.CRITICAL_CONDUIT, 90L);
        ship.installEmergencyCable(RepairShip.CRITICAL_CONDUIT, 91L).orElseThrow();
        assertTrue(ship.deliveredWatts(ship.keyAt(RepairShip.CONSUMER)) > 0);

        ship.expireEveryCable();

        assertEquals(BlockTypeId.AIR, ship.blockAt(RepairShip.CRITICAL_CONDUIT),
                "expiry must remove the temporary block through an ordinary mutation plan");
        assertTrue(ship.componentAt(RepairShip.CRITICAL_CONDUIT).isEmpty(),
                "and the component must go with it through ordinary discovery");
        assertEquals(0, ship.deliveredWatts(ship.keyAt(RepairShip.CONSUMER)),
                "so the run is isolated again, by the same topology that connected it");
        assertTrue(ship.cablesOnShip().isEmpty());
    }

    @Test
    @DisplayName("a permanent repair after the cable expires leaves no temporary state behind")
    void aPermanentRepairAfterTheCableExpiresLeavesNoTemporaryStateBehind() {
        RepairIntegrationHarness ship = RepairIntegrationHarness.settledShip();
        int baseline = ship.deliveredWatts(ship.keyAt(RepairShip.CONSUMER));
        ship.destroy(RepairShip.CRITICAL_CONDUIT, 100L);
        ship.installEmergencyCable(RepairShip.CRITICAL_CONDUIT, 101L).orElseThrow();
        ship.expireEveryCable();

        assertEquals(RepairStatus.COMPLETED,
                ship.repairAt(RepairShip.CRITICAL_CONDUIT, RepairKind.CONDUIT, 102L).status());

        assertEquals(PowerTypes.CONDUIT_BLOCK, ship.blockAt(RepairShip.CRITICAL_CONDUIT));
        assertTrue(ship.cablesOnShip().isEmpty(), "no temporary lifetime may outlive the real repair");
        assertEquals(baseline, ship.deliveredWatts(ship.keyAt(RepairShip.CONSUMER)));
    }

    @Test
    @DisplayName("a cable cannot be run through an occupied cell")
    void aCableCannotBeRunThroughAnOccupiedCell() {
        RepairIntegrationHarness ship = RepairIntegrationHarness.settledShip();

        assertTrue(ship.installEmergencyCable(RepairShip.UPSTREAM_CONDUIT, 110L).isEmpty(),
                "a cell already carrying a conduit is not somewhere a cable may be run");
        assertEquals(PowerTypes.CONDUIT_BLOCK, ship.blockAt(RepairShip.UPSTREAM_CONDUIT),
                "and the refusal must leave the existing block exactly as it was");
    }

    @Test
    @DisplayName("the damage-control task names the cell, the tool, and the reach prerequisite")
    void theDamageControlTaskNamesTheCellTheToolAndTheReachPrerequisite() {
        RepairIntegrationHarness ship = RepairIntegrationHarness.settledShip();
        long before = ship.repairTaskVersion();

        ship.destroy(RepairShip.CRITICAL_CONDUIT, 120L);

        DamageControlTask task = ship.damageControlTasks().stream()
                .filter(candidate -> candidate.cell().equals(RepairShip.CRITICAL_CONDUIT))
                .findFirst()
                .orElseThrow();
        assertTrue(ship.repairTaskVersion() > before, "the report version must move with the work");
        assertTrue(task.context().equipment().contains(RepairTools.CONDUIT_SPLICER.toString()),
                "a crew reading the report must be told which tool to carry, was "
                        + task.context().equipment());
        assertTrue(task.context().prerequisites().contains("physical:reach"),
                "and that they have to physically get there, was " + task.context().prerequisites());
        assertTrue(task.context().causeRef().contains("test:hit:120"),
                "and the report must carry the hit's own provenance, was " + task.context().causeRef());
    }

    @Test
    @DisplayName("a committed repair resolves its own task and moves the report version")
    void aCommittedRepairResolvesItsOwnTaskAndMovesTheReportVersion() {
        RepairIntegrationHarness ship = RepairIntegrationHarness.settledShip();
        ship.destroy(RepairShip.CRITICAL_CONDUIT, 130L);
        long afterDamage = ship.repairTaskVersion();
        assertFalse(ship.damageControlTasks().isEmpty());

        ship.repairAt(RepairShip.CRITICAL_CONDUIT, RepairKind.CONDUIT, 131L);

        assertTrue(ship.anyRepairTaskAt(RepairShip.CRITICAL_CONDUIT).isEmpty(),
                "a committed repair must resolve its own task rather than leaving a stale one");
        assertTrue(ship.repairTaskVersion() > afterDamage);
    }

    @Test
    @DisplayName("a protection refusal leaves the failure standing and spends nothing")
    void aProtectionRefusalLeavesTheFailureStanding() {
        RepairIntegrationHarness ship = RepairIntegrationHarness.settledShip();
        ComponentKey consumer = ship.keyAt(RepairShip.CONSUMER);
        ship.destroy(RepairShip.CRITICAL_CONDUIT, 140L);
        int reservedBefore = ship.inventory.reservedCount();

        ship.access.refuse(RepairFaultCode.PROTECTION_DENIED);
        assertEquals(RepairStatus.REFUSED,
                ship.repairAt(RepairShip.CRITICAL_CONDUIT, RepairKind.CONDUIT, 141L).status());

        assertEquals(BlockTypeId.AIR, ship.blockAt(RepairShip.CRITICAL_CONDUIT),
                "a refused repair must not touch the world");
        assertEquals(0, ship.deliveredWatts(consumer), "and the run must stay dark");
        assertEquals(reservedBefore, ship.inventory.reservedCount(),
                "a refusal decided before escrow must not reach the crew's inventory at all");
        assertTrue(ship.anyRepairTaskAt(RepairShip.CRITICAL_CONDUIT).isPresent(),
                "the work order must survive so the crew can try again");

        ship.access.allow();
        assertEquals(RepairStatus.COMPLETED,
                ship.repairAt(RepairShip.CRITICAL_CONDUIT, RepairKind.CONDUIT, 142L).status());
        assertEquals(PowerTypes.CONDUIT_BLOCK, ship.blockAt(RepairShip.CRITICAL_CONDUIT));
    }

    @Test
    @DisplayName("a protection withdrawal mid-work refunds the escrow exactly once")
    void aProtectionWithdrawalMidWorkRefundsTheEscrow() {
        RepairIntegrationHarness ship = RepairIntegrationHarness.settledShip();
        ship.destroy(RepairShip.CRITICAL_CONDUIT, 150L);
        assertEquals(RepairStatus.STARTED,
                ship.beginRepairAt(RepairShip.CRITICAL_CONDUIT, RepairKind.CONDUIT, 151L).status());
        int refundsBefore = ship.inventory.refundedCount();

        ship.access.refuse(RepairFaultCode.PROTECTION_DENIED);
        ship.run(2);

        assertEquals(refundsBefore + 1, ship.inventory.refundedCount(),
                "the held material must come back exactly once");
        assertEquals(0, ship.inventory.consumedCount(), "and nothing may be spent");
        assertEquals(BlockTypeId.AIR, ship.blockAt(RepairShip.CRITICAL_CONDUIT));
    }

    @Test
    @DisplayName("an empty store refuses the repair at the integration level too")
    void anEmptyStoreRefusesTheRepairAtTheIntegrationLevel() {
        RepairIntegrationHarness ship = RepairIntegrationHarness.settledShip();
        ship.destroy(RepairShip.CRITICAL_CONDUIT, 160L);
        ship.inventory.exhaust();

        var refused = ship.repairAt(RepairShip.CRITICAL_CONDUIT, RepairKind.CONDUIT, 161L);

        assertEquals(RepairStatus.REFUSED, refused.status());
        assertEquals(RepairFaultCode.MATERIAL_MISSING, refused.fault().orElseThrow());
        assertEquals(BlockTypeId.AIR, ship.blockAt(RepairShip.CRITICAL_CONDUIT));

        ship.inventory.restock();
        assertEquals(RepairStatus.COMPLETED,
                ship.repairAt(RepairShip.CRITICAL_CONDUIT, RepairKind.CONDUIT, 162L).status());
    }

    @Test
    @DisplayName("the wrong tool finds no work at a damaged cell")
    void theWrongToolFindsNoWorkAtADamagedCell() {
        RepairIntegrationHarness ship = RepairIntegrationHarness.settledShip();
        ship.destroy(RepairShip.CRITICAL_CONDUIT, 170L);

        assertTrue(ship.repairTaskAt(RepairShip.CRITICAL_CONDUIT, RepairKind.HULL_SEAL).isEmpty(),
                "a crew carrying a hull sealer must not be offered a severed conduit");
        assertTrue(ship.repairTaskAt(RepairShip.CRITICAL_CONDUIT, RepairKind.CONDUIT).isPresent(),
                "and the splicer must find it");
    }
}
