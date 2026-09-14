package dev.voidcraft.adapter.fake.repair;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.power.PowerDiscoveryRules;
import dev.voidcraft.domain.power.PowerLinkExtension;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.repair.RepairFaultCode;
import dev.voidcraft.model.repair.RepairKind;
import dev.voidcraft.model.repair.RepairStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #33 acceptance criteria 2, 3, 4 and 6, and section 8's second required experiment: a
 * repair changes the physical cause, and the ship's real power and atmosphere recover only after
 * the ordinary topology and system passes have run.
 *
 * <p>Every case runs on {@link RepairIntegrationHarness}, which is the shipped composition over
 * the fake Ship API: the production discovery rules, seal catalog, compartment and power
 * schedulers, allocation solve, and gas simulation, driven in {@code VoidcraftBootstrap}'s phase
 * order with the repair system sitting in P3 and P8 where the production tick puts it.
 *
 * <p>The point every case is making is the same one: <b>a repair changes a block, and nothing
 * else.</b> No case here sets a graph, a pressure, an allocation share, or a component state. The
 * ship recovers because the ordinary passes read a world the repair changed.
 */
class RepairRestorationIntegrationTest {

    @Test
    @DisplayName("a severed conduit is restored and downstream power returns through normal topology")
    void aSeveredConduitIsRestoredAndDownstreamPowerReturns() {
        RepairIntegrationHarness ship = RepairIntegrationHarness.settledShip();
        ComponentKey consumer = ship.keyAt(RepairShip.CONSUMER);
        int baseline = ship.deliveredWatts(consumer);
        assertTrue(baseline > 0, "the intact ship must serve its downstream consumer");

        ship.cutAndReport(RepairShip.CRITICAL_CONDUIT, RepairKind.CONDUIT, PowerTypes.CONDUIT_BLOCK);

        assertEquals(0, ship.deliveredWatts(consumer),
                "losing the only feed must isolate everything downstream of it");
        assertTrue(ship.componentAt(RepairShip.CRITICAL_CONDUIT).isEmpty(),
                "the lost conduit's component must be gone, not merely marked broken");

        assertEquals(RepairStatus.COMPLETED, ship.repairAt(RepairShip.CRITICAL_CONDUIT, 1L).status());

        assertEquals(PowerTypes.CONDUIT_BLOCK, ship.blockAt(RepairShip.CRITICAL_CONDUIT),
                "the repair must put the real conduit block back");
        assertTrue(ship.componentAt(RepairShip.CRITICAL_CONDUIT).isPresent(),
                "ordinary discovery must re-author the component from the restored block");
        assertEquals(baseline, ship.deliveredWatts(ship.keyAt(RepairShip.CONSUMER)),
                "downstream power must return to its pre-damage figure");
    }

    @Test
    @DisplayName("the block lands before the power does, so the repair never patches the allocation")
    void theBlockLandsBeforeThePowerDoes() {
        RepairIntegrationHarness ship = RepairIntegrationHarness.settledShip();
        ComponentKey consumer = ship.keyAt(RepairShip.CONSUMER);
        int baseline = ship.deliveredWatts(consumer);
        ship.cutAndReport(RepairShip.CRITICAL_CONDUIT, RepairKind.CONDUIT, PowerTypes.CONDUIT_BLOCK);
        assertEquals(0, ship.deliveredWatts(consumer));

        int wattsOnCommitTick = ship.repairAndReadWattsOnCommitTick(
                RepairShip.CRITICAL_CONDUIT, 2L, consumer);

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
    @DisplayName("sealing the hull lets the vented room repressurise through ordinary flow")
    void sealingTheHullLetsTheVentedRoomRepressurise() {
        RepairIntegrationHarness ship = RepairIntegrationHarness.settledShip();
        double sealed = ship.pressureAt(RepairShip.ROOM_SAMPLE);
        assertTrue(sealed > 0.0, "the intact room must hold pressure");

        ship.cutAndReport(RepairShip.BREACH_WALL, RepairKind.HULL_SEAL, RepairShip.PLATING);
        ship.run(120);

        double vented = ship.pressureAt(RepairShip.ROOM_SAMPLE);
        assertTrue(vented < sealed * 0.5,
                "an open wall must vent the room it opens; " + sealed + " -> " + vented);

        assertEquals(RepairStatus.COMPLETED, ship.repairAt(RepairShip.BREACH_WALL, 10L).status());
        assertEquals(RepairShip.PLATING, ship.blockAt(RepairShip.BREACH_WALL),
                "the seal must be a real block again");

        ship.run(600);
        double restored = ship.pressureAt(RepairShip.ROOM_SAMPLE);
        assertTrue(restored > vented,
                "a sealed room must repressurise through life support; " + vented + " -> " + restored);
    }

    @Test
    @DisplayName("life support draws real watts only once there is something for it to do")
    void lifeSupportDrawsRealWattsWhileRepressurising() {
        RepairIntegrationHarness ship = RepairIntegrationHarness.settledShip();
        ComponentKey unit = ship.keyAt(RepairShip.LIFE_SUPPORT);
        assertEquals(0, ship.deliveredWatts(unit),
                "a room already at pressure gives life support nothing to reserve watts for");

        ship.cutAndReport(RepairShip.BREACH_WALL, RepairKind.HULL_SEAL, RepairShip.PLATING);
        ship.run(120);
        ship.repairAt(RepairShip.BREACH_WALL, 20L);
        ship.run(4);

        assertTrue(ship.deliveredWatts(unit) > 0,
                "a sealed but depressurised room must have life support actually drawing power");
    }

    @Test
    @DisplayName("an emergency cable reconnects the run as a real but deliberately weaker conduit")
    void anEmergencyCableReconnectsTheRunAsAWeakerConduit() {
        RepairIntegrationHarness ship = RepairIntegrationHarness.settledShip();
        ComponentKey consumer = ship.keyAt(RepairShip.CONSUMER);
        int baseline = ship.deliveredWatts(consumer);
        ship.cutAndReport(RepairShip.CRITICAL_CONDUIT, RepairKind.CONDUIT, PowerTypes.CONDUIT_BLOCK);
        assertEquals(0, ship.deliveredWatts(consumer));

        assertEquals(RepairStatus.COMPLETED,
                ship.installEmergencyCable(RepairShip.CRITICAL_CONDUIT, 30L).orElseThrow().status());

        assertEquals(PowerTypes.EMERGENCY_CABLE_BLOCK, ship.blockAt(RepairShip.CRITICAL_CONDUIT));
        ComponentRecord cable = ship.componentAt(RepairShip.CRITICAL_CONDUIT).orElseThrow();
        assertEquals(PowerTypes.CONDUIT, cable.typeId(),
                "the cable must be discovered as the ordinary conduit type, not a parallel graph");
        PowerLinkExtension link = (PowerLinkExtension) cable.extension().orElseThrow();
        assertEquals(PowerDiscoveryRules.EMERGENCY_CABLE_LINK_CAPACITY, link.linkCapacity(),
                "the visible risk is its rating: a temporary cable carries less than a conduit");
        assertTrue(link.linkCapacity() < PowerDiscoveryRules.DEFAULT_LINK_CAPACITY);
        assertTrue(ship.deliveredWatts(ship.keyAt(RepairShip.CONSUMER)) > 0,
                "the run must be genuinely reconnected, not merely reported as connected");
        assertTrue(ship.deliveredWatts(ship.keyAt(RepairShip.CONSUMER)) <= baseline,
                "and it must never carry more than the conduit it replaced");
    }

    @Test
    @DisplayName("an expired emergency cable is removed and the run is isolated again")
    void anExpiredEmergencyCableIsRemovedAndTheRunIsIsolatedAgain() {
        RepairIntegrationHarness ship = RepairIntegrationHarness.settledShip();
        ship.cutAndReport(RepairShip.CRITICAL_CONDUIT, RepairKind.CONDUIT, PowerTypes.CONDUIT_BLOCK);
        ship.installEmergencyCable(RepairShip.CRITICAL_CONDUIT, 40L).orElseThrow();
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
        ship.cutAndReport(RepairShip.CRITICAL_CONDUIT, RepairKind.CONDUIT, PowerTypes.CONDUIT_BLOCK);
        ship.installEmergencyCable(RepairShip.CRITICAL_CONDUIT, 50L).orElseThrow();
        ship.expireEveryCable();

        assertEquals(RepairStatus.COMPLETED, ship.repairAt(RepairShip.CRITICAL_CONDUIT, 51L).status());

        assertEquals(PowerTypes.CONDUIT_BLOCK, ship.blockAt(RepairShip.CRITICAL_CONDUIT));
        assertTrue(ship.cablesOnShip().isEmpty(), "no temporary lifetime may outlive the real repair");
        assertEquals(baseline, ship.deliveredWatts(ship.keyAt(RepairShip.CONSUMER)),
                "and the permanent conduit carries the full load");
    }

    @Test
    @DisplayName("a cable cannot be run through an occupied cell")
    void aCableCannotBeRunThroughAnOccupiedCell() {
        RepairIntegrationHarness ship = RepairIntegrationHarness.settledShip();

        assertTrue(ship.installEmergencyCable(RepairShip.UPSTREAM_CONDUIT, 60L).isEmpty(),
                "a cell already carrying a conduit is not somewhere a cable may be run");
        assertEquals(PowerTypes.CONDUIT_BLOCK, ship.blockAt(RepairShip.UPSTREAM_CONDUIT),
                "and the refusal must leave the existing block exactly as it was");
    }

    @Test
    @DisplayName("a damage-control task resolves from the committed repair, not from the request")
    void aDamageControlTaskResolvesFromTheCommittedRepair() {
        RepairIntegrationHarness ship = RepairIntegrationHarness.settledShip();
        assertTrue(ship.damageControlTasks().isEmpty(), "an undamaged ship reports no work");
        long before = ship.repairTaskVersion();

        ship.cutAndReport(RepairShip.CRITICAL_CONDUIT, RepairKind.CONDUIT, PowerTypes.CONDUIT_BLOCK);

        assertFalse(ship.damageControlTasks().isEmpty(),
                "the crew must be able to see the work the hit created");
        assertTrue(ship.repairTaskVersion() > before, "and the report version must move with it");
        long afterDamage = ship.repairTaskVersion();

        ship.repairAt(RepairShip.CRITICAL_CONDUIT, 70L);

        assertTrue(ship.repairTaskAt(RepairShip.CRITICAL_CONDUIT).isEmpty(),
                "a committed repair must resolve its own task rather than leaving a stale one");
        assertTrue(ship.repairTaskVersion() > afterDamage);
    }

    @Test
    @DisplayName("a protection refusal leaves the failure standing and spends nothing")
    void aProtectionRefusalLeavesTheFailureStanding() {
        RepairIntegrationHarness ship = RepairIntegrationHarness.settledShip();
        ComponentKey consumer = ship.keyAt(RepairShip.CONSUMER);
        ship.cutAndReport(RepairShip.CRITICAL_CONDUIT, RepairKind.CONDUIT, PowerTypes.CONDUIT_BLOCK);
        int reservedBefore = ship.inventory.reservedCount();

        ship.access.refuse(RepairFaultCode.PROTECTION_DENIED);
        assertEquals(RepairStatus.REFUSED, ship.repairAt(RepairShip.CRITICAL_CONDUIT, 80L).status());

        assertEquals(BlockTypeId.AIR, ship.blockAt(RepairShip.CRITICAL_CONDUIT),
                "a refused repair must not touch the world");
        assertEquals(0, ship.deliveredWatts(consumer), "and the run must stay dark");
        assertEquals(reservedBefore, ship.inventory.reservedCount(),
                "a refusal decided before escrow must not reach the crew's inventory at all");
        assertTrue(ship.repairTaskAt(RepairShip.CRITICAL_CONDUIT).isPresent(),
                "the work order must survive so the crew can try again");

        ship.access.allow();
        assertEquals(RepairStatus.COMPLETED, ship.repairAt(RepairShip.CRITICAL_CONDUIT, 81L).status());
        assertEquals(PowerTypes.CONDUIT_BLOCK, ship.blockAt(RepairShip.CRITICAL_CONDUIT));
    }

    @Test
    @DisplayName("a protection withdrawal mid-work refunds the escrow exactly once")
    void aProtectionWithdrawalMidWorkRefundsTheEscrow() {
        RepairIntegrationHarness ship = RepairIntegrationHarness.settledShip();
        ship.cutAndReport(RepairShip.CRITICAL_CONDUIT, RepairKind.CONDUIT, PowerTypes.CONDUIT_BLOCK);
        assertEquals(RepairStatus.STARTED, ship.beginRepairAt(RepairShip.CRITICAL_CONDUIT, 90L).status());
        int refundsBefore = ship.inventory.refundedCount();

        ship.access.refuse(RepairFaultCode.PROTECTION_DENIED);
        ship.run(2);

        assertEquals(refundsBefore + 1, ship.inventory.refundedCount(),
                "the held material must come back exactly once");
        assertEquals(0, ship.inventory.consumedCount(), "and nothing may be spent");
        assertEquals(BlockTypeId.AIR, ship.blockAt(RepairShip.CRITICAL_CONDUIT));
    }
}
