package dev.voidcraft.domain.drone;

import static dev.voidcraft.domain.drone.DroneRig.PLATING;
import static dev.voidcraft.domain.drone.DroneRig.SHIP;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.actor.ActorKeys;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.damage.ProtectionVerdict;
import dev.voidcraft.model.drone.DroneBayDesign;
import dev.voidcraft.model.drone.DroneBayId;
import dev.voidcraft.model.drone.DroneBaySite;
import dev.voidcraft.model.drone.DroneClass;
import dev.voidcraft.model.drone.DroneCommand;
import dev.voidcraft.model.drone.DroneFabricationRecipe;
import dev.voidcraft.model.drone.DroneFaultCode;
import dev.voidcraft.model.drone.DroneFleetSnapshot;
import dev.voidcraft.model.drone.DroneId;
import dev.voidcraft.model.drone.DroneSnapshot;
import dev.voidcraft.model.drone.DroneState;
import dev.voidcraft.model.drone.DroneView;
import dev.voidcraft.model.repair.RepairMaterial;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.WorldPoint;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Spec sections 10 and 11: battery and recharge, health, servicing, destruction and fabrication. */
class DroneFleetLifeTest {

    private static final DroneBayId BAY = new DroneBayId(1);
    private static final DroneClass LIGHT = DroneClass.of(ComponentGrade.LIGHT);
    private static final BlockCell FAR = new BlockCell(6, 0, 14);

    private static DroneId light(DroneRig rig, boolean charged) {
        rig.fit(List.of(DroneRig.bay(1, ComponentGrade.LIGHT, 0)), 236);
        return rig.drones.commission(SHIP.ship(), BAY, ComponentGrade.LIGHT, "STRAKE-1", charged);
    }

    private static DroneView view(DroneRig rig, DroneId id) {
        return rig.drones.drone(id).orElseThrow();
    }

    private static DroneSnapshot saved(DroneRig rig, DroneId id) {
        return rig.drones.snapshot(SHIP.ship()).orElseThrow().drones().stream()
                .filter(d -> d.id().equals(id)).findFirst().orElseThrow();
    }

    private static void flyOut(DroneRig rig, DroneId id) {
        rig.destroy(PLATING, FAR);
        rig.runUntil(() -> view(rig, id).state() == DroneState.TRANSIT, 200);
    }

    @Test
    @DisplayName("recharge comes from ship power, takes exactly the class's recharge time, and stops without power")
    void rechargeFromShipPower() {
        DroneRig rig = new DroneRig();
        DroneId id = light(rig, false);
        rig.power.on = false;
        rig.run(50);
        assertEquals(0L, saved(rig, id).battery());
        assertEquals(Optional.of(DroneFaultCode.NO_POWER), view(rig, id).fault());
        rig.power.on = true;
        int ticks = rig.runUntil(() -> view(rig, id).state() == DroneState.DOCKED_IDLE, 2000);
        assertEquals(LIGHT.rechargeTicks() + 1, ticks, "full after 45 s of charging and one settling tick");
        assertEquals(LIGHT.batteryCapacity(), saved(rig, id).battery());
        assertEquals(LIGHT.rechargeTicks(), rig.power.draws.get(LIGHT.chargingWatts()));
        assertEquals(Optional.empty(), view(rig, id).fault());
    }

    @Test
    void aCompletedRechargeClearsTheBatteryFaultAfterAnotherDroneFinishesTheWork() {
        DroneRig rig = new DroneRig();
        List<DroneBaySite> bays = List.of(DroneRig.bay(1, ComponentGrade.LIGHT, 0),
                DroneRig.bay(2, ComponentGrade.LIGHT, 8));
        rig.fit(bays, 64);
        DroneId charging = rig.drones.commission(SHIP.ship(), bays.get(0).id(), ComponentGrade.LIGHT, "LOW", false);
        DroneId ready = rig.drones.commission(SHIP.ship(), bays.get(1).id(), ComponentGrade.LIGHT, "READY", true);
        rig.drones.command(SHIP.ship(), new DroneCommand.Pause(ready));
        rig.stockLocker(PLATING, 1);
        rig.destroy(PLATING, FAR);
        rig.runUntil(() -> view(rig, charging).fault().equals(Optional.of(DroneFaultCode.BATTERY_LOW)), 100);
        rig.run(20);
        assertTrue(saved(rig, charging).battery() < LIGHT.batteryCapacity());
        assertEquals(Optional.of(DroneFaultCode.BATTERY_LOW), view(rig, charging).fault(),
                "charging alone does not prove that the low battery has been replenished");
        assertTrue(rig.drones.command(SHIP.ship(), new DroneCommand.Resume(ready)).isEmpty());
        rig.runUntil(() -> rig.drones.repairsCompleted() == 1
                && view(rig, charging).state() == DroneState.DOCKED_IDLE
                && view(rig, ready).state() == DroneState.DOCKED_IDLE, 2_000);
        assertTrue(rig.repairs.tasks(SHIP).isEmpty());
        assertEquals(LIGHT.batteryCapacity(), saved(rig, charging).battery());
        assertEquals(bays.get(0).dockPosition(), view(rig, charging).pose());
        assertEquals(Optional.empty(), view(rig, charging).fault(),
                "a fully recharged physical dock must not retain its old battery refusal");
        assertEquals(0, rig.drones.holdCount(charging, PLATING));
        assertEquals(0, rig.drones.holdCount(ready, PLATING));
        assertEquals(0, rig.drones.lockerCount(SHIP.ship(), PLATING));
    }

    @Test
    void aFullBatteryRefusalRemainsUntilItsWorkIsUnavailableWithoutAcceleratingEvaluation() {
        int[] estimates = {0};
        DroneBayDoorPort doors = new DroneBayDoorPort() {
            @Override
            public boolean open(ShipKey ship, DroneBaySite bay) {
                return true;
            }

            @Override
            public void close(ShipKey ship, DroneBaySite bay) {
            }

            @Override
            public OptionalInt recoveryDelayTicks(ShipKey ship, DroneBaySite bay) {
                if (bay.id().equals(BAY)) {
                    estimates[0]++;
                    return OptionalInt.of(LIGHT.batteryTicks());
                }
                return OptionalInt.of(0);
            }
        };
        DroneRig rig = new DroneRig(doors);
        List<DroneBaySite> bays = List.of(DroneRig.bay(1, ComponentGrade.LIGHT, 0),
                DroneRig.bay(2, ComponentGrade.LIGHT, 8));
        rig.fit(bays, 64);
        DroneId limited = rig.drones.commission(SHIP.ship(), bays.get(0).id(), ComponentGrade.LIGHT, "LIMITED", true);
        DroneId ready = rig.drones.commission(SHIP.ship(), bays.get(1).id(), ComponentGrade.LIGHT, "READY", true);
        rig.drones.command(SHIP.ship(), new DroneCommand.Pause(ready));
        rig.stockLocker(PLATING, 1);
        rig.destroy(PLATING, FAR);
        rig.runUntil(() -> view(rig, limited).fault().equals(Optional.of(DroneFaultCode.BATTERY_LOW)), 100);
        int before = estimates[0];
        rig.run(100);
        assertEquals(LIGHT.batteryCapacity(), saved(rig, limited).battery());
        assertEquals(Optional.of(DroneFaultCode.BATTERY_LOW), view(rig, limited).fault(),
                "the currently available mission really costs more than this full battery");
        assertEquals(Optional.of(DroneFaultCode.PAUSED), view(rig, ready).fault());
        assertEquals(100 / RepairDroneTuning.defaults().evaluateIntervalTicks(), estimates[0] - before,
                "starting just after admission, the next 100 stable ticks retain the configured evaluation cadence");
        rig.drones.command(SHIP.ship(), new DroneCommand.SetAuto(false));
        rig.drones.command(SHIP.ship(), new DroneCommand.Resume(ready));
        assertTrue(rig.drones.command(SHIP.ship(), new DroneCommand.Launch(ready)).isEmpty());
        rig.runUntil(() -> rig.drones.repairsCompleted() == 1
                && view(rig, ready).state() == DroneState.DOCKED_IDLE, 2_000);
        assertTrue(rig.repairs.tasks(SHIP).isEmpty());
        assertEquals(DroneState.DOCKED_IDLE, view(rig, limited).state());
        assertEquals(bays.get(0).dockPosition(), view(rig, limited).pose());
        assertEquals(Optional.empty(), view(rig, limited).fault(),
                "a due no-work evaluation clears stale battery evidence even while AUTO is off");
        assertEquals(0, rig.drones.lockerCount(SHIP.ship(), PLATING));
    }

    @Test
    void fullChargeDoesNotClearAnUnpoweredBayFault() {
        DroneRig rig = new DroneRig();
        DroneId id = light(rig, true);
        rig.stockLocker(PLATING, 1);
        rig.destroy(PLATING, FAR);
        rig.power.on = false;
        rig.runUntil(() -> view(rig, id).fault().equals(Optional.of(DroneFaultCode.NO_POWER)), 100);
        rig.drones.command(SHIP.ship(), new DroneCommand.SetAuto(false));
        rig.run(40);
        assertEquals(LIGHT.batteryCapacity(), saved(rig, id).battery());
        assertEquals(Optional.of(DroneFaultCode.NO_POWER), view(rig, id).fault());
        rig.power.on = true;
        rig.step();
        assertEquals(Optional.empty(), view(rig, id).fault());
    }

    @Test
    @DisplayName("flight drains one recharge-tick a tick, so a full battery lasts the class endurance; no charging")
    void flightDrain() {
        DroneRig rig = new DroneRig();
        DroneId id = light(rig, true);
        rig.stockLocker(PLATING, 10);
        flyOut(rig, id);
        long before = saved(rig, id).battery();
        int charging = rig.power.draws.getOrDefault(LIGHT.chargingWatts(), 0);
        rig.run(10);
        assertEquals(before - 10L * LIGHT.flightDrainPerTick(), saved(rig, id).battery());
        assertEquals(charging, rig.power.draws.getOrDefault(LIGHT.chargingWatts(), 0), "no charging in flight");
        assertEquals(LIGHT.batteryTicks(), LIGHT.batteryCapacity() / LIGHT.flightDrainPerTick());
    }

    @Test
    @DisplayName("a drone without the charge for a round trip plus reserve is refused BATTERY_LOW")
    void reserveRefusesLongTrip() {
        DroneRig rig = new DroneRig();
        DroneId id = light(rig, false);
        rig.stockLocker(PLATING, 10);
        rig.run(20);
        rig.drones.command(SHIP.ship(), new DroneCommand.SetAuto(false));
        rig.destroy(PLATING, new BlockCell(40, 0, 40));
        var immediate = rig.drones.command(SHIP.ship(), new DroneCommand.Launch(id));
        assertTrue(immediate.isEmpty() || immediate.equals(Optional.of(DroneFaultCode.BATTERY_LOW)));
        rig.runUntil(() -> view(rig, id).fault().equals(Optional.of(DroneFaultCode.BATTERY_LOW)), 100);
        assertTrue(view(rig, id).state().docked());
        assertEquals(10, rig.drones.lockerCount(SHIP.ship(), PLATING), "nothing was loaded for a refused trip");
    }

    @Test
    @DisplayName("low battery in flight forces an emergency recall home; an empty battery leaves the drone adrift")
    void lowBatteryRecallAndAdrift() {
        DroneRig rig = new DroneRig();
        DroneId id = light(rig, true);
        long reserve = LIGHT.batteryCapacity() * 10 / 200;
        rig.drones.install(withDrone(rig, id, DroneState.HOLDING, reserve + 900L, new ModelPoint(0.5, 0.5, 8.5)));
        rig.step();
        assertEquals(DroneState.EMERGENCY_RECALL, view(rig, id).state());
        assertEquals(Optional.of(DroneFaultCode.BATTERY_LOW), view(rig, id).fault());
        rig.runUntil(() -> view(rig, id).state().docked(), 400);

        DroneRig dead = new DroneRig();
        DroneId lost = light(dead, true);
        dead.drones.install(withDrone(dead, lost, DroneState.HOLDING, 2L * LIGHT.flightDrainPerTick(),
                new ModelPoint(0.5, 0.5, 8.5)));
        dead.run(2);
        assertEquals(DroneState.DISABLED_ADRIFT, view(dead, lost).state());
        assertEquals(3, dead.drones.holdCount(lost, PLATING), "an adrift drone keeps its hold for recovery");
        assertEquals(Optional.of(DroneFaultCode.ADRIFT), dead.drones.command(SHIP.ship(),
                new DroneCommand.Launch(lost)));
    }

    @Test
    void bayLineRetrievesADeadDroneWithoutRefillingItsBatteryOrHold() {
        DroneRig rig = new DroneRig();
        DroneId id = light(rig, true);
        ModelPoint origin = new ModelPoint(0.5, 0.5, 10.5);
        rig.drones.install(withDrone(rig, id, DroneState.DISABLED_ADRIFT, 0, origin));
        rig.step();
        var recall = new DroneCommand.Recall(id);
        BlockCell obstruction = new BlockCell(0, 0, 7);
        rig.airspace.block(obstruction);
        assertEquals(Optional.of(DroneFaultCode.UNREACHABLE), rig.drones.command(SHIP.ship(), recall));
        rig.airspace.open(obstruction);
        rig.step();
        assertTrue(rig.drones.command(SHIP.ship(), recall).isEmpty());
        rig.run(10);
        assertEquals(DroneState.RECOVERING, view(rig, id).state());
        ModelPoint partial = view(rig, id).pose();
        assertTrue(partial.z() < origin.z());
        rig.power.on = false;
        rig.run(5);
        assertEquals(partial, view(rig, id).pose());
        assertEquals(Optional.of(DroneFaultCode.NO_POWER), view(rig, id).fault());
        rig.power.on = true;
        rig.airspace.block(obstruction);
        rig.run(5);
        assertEquals(partial, view(rig, id).pose());
        assertEquals(Optional.of(DroneFaultCode.UNREACHABLE), view(rig, id).fault());
        rig.airspace.open(obstruction);
        rig.runUntil(() -> view(rig, id).state() == DroneState.DOCKED_CHARGING, 400);
        assertEquals(0, saved(rig, id).battery());
        assertEquals(3, rig.drones.lockerCount(SHIP.ship(), PLATING));
        assertEquals(0, rig.drones.holdCount(id, PLATING));
    }

    private static DroneFleetSnapshot withDrone(DroneRig rig, DroneId id, DroneState state, long battery,
            ModelPoint pose) {
        DroneFleetSnapshot fleet = rig.drones.snapshot(SHIP.ship()).orElseThrow();
        List<DroneSnapshot> drones = new ArrayList<>();
        for (DroneSnapshot d : fleet.drones()) {
            drones.add(!d.id().equals(id) ? d : new DroneSnapshot(d.id(), d.bay(), d.grade(), d.designation(),
                    state, d.health(), battery, pose, List.of(new RepairMaterial(PLATING, 3)), List.of(), false));
        }
        return new DroneFleetSnapshot(fleet.ship(), fleet.behavior(), fleet.locker(), fleet.lockerCapacity(),
                fleet.bays(), drones, fleet.nextActionSequence());
    }

    @Test
    @DisplayName("below 50% a drone finishes its job then services; servicing costs 1 part/25 HP + 1 plating/50 HP")
    void servicingAfterWork() {
        DroneRig rig = new DroneRig();
        DroneId id = light(rig, true);
        rig.stockLocker(PLATING, 10);
        rig.stockLocker(DroneRig.PARTS, 10);
        flyOut(rig, id);
        rig.drones.damage(id, 31);
        assertEquals(29, view(rig, id).health());
        assertEquals(DroneState.TRANSIT, view(rig, id).state(), "a hurt drone still finishes its job");
        rig.runUntil(() -> rig.blocks.cells.containsKey(FAR), 600);
        rig.runUntil(() -> view(rig, id).state() == DroneState.SERVICING, 600);
        assertEquals(10 - 2, rig.drones.lockerCount(SHIP.ship(), DroneRig.PARTS), "ceil(31/25) parts");
        assertEquals(10 - 1 - 1, rig.drones.lockerCount(SHIP.ship(), PLATING), "one repair plus ceil(31/50)");
        int ticks = rig.runUntil(() -> view(rig, id).state() != DroneState.SERVICING, 400);
        assertEquals(4 * 40, ticks, "2 s per 10 HP, rounded up to 40 HP");
        assertEquals(LIGHT.maxHealth(), view(rig, id).health());
        assertEquals(4 * 40, rig.power.draws.get(15), "servicing drew 15 W every servicing tick");
    }

    @Test
    @DisplayName("below 15% a drone drops its work, refunds the material to its hold and limps home at half speed")
    void criticalDamageLimpsHome() {
        DroneRig rig = new DroneRig();
        DroneId id = light(rig, true);
        rig.stockLocker(PLATING, 10);
        flyOut(rig, id);
        int held = view(rig, id).held();
        rig.drones.damage(id, 52);
        assertEquals(DroneState.DAMAGED, view(rig, id).state());
        assertEquals(Optional.of(DroneFaultCode.NEEDS_SERVICE), view(rig, id).fault());
        assertEquals(held, view(rig, id).held());
        assertEquals(LIGHT.blocksPerTick(false) / 2, LIGHT.blocksPerTick(true), 1e-9);
        assertEquals(1, rig.repairs.tasks(SHIP).size(), "the task returns to the board for another drone or crew");
        rig.runUntil(() -> view(rig, id).state() == DroneState.DOCKED_CHARGING, 800);
        assertEquals(8, view(rig, id).health(), "no parts in the locker, so it waits unserviced");
        assertEquals(Optional.of(DroneFaultCode.NEEDS_SERVICE), rig.drones.command(SHIP.ship(),
                new DroneCommand.Launch(id)));
    }

    private static DamageProvenance handheld(UUID player) {
        return new DamageProvenance(ActorKeys.fromUuid(player), Optional.empty(), Optional.empty());
    }

    @Test
    void personalWeaponHitsRespectCarrierClaimsAndDestroyOnlyTheExposedAirframe() {
        DroneRig rig = new DroneRig();
        DroneId id = light(rig, true);
        UUID permitted = new UUID(1, 2);
        UUID denied = new UUID(3, 4);
        UUID friendly = new UUID(5, 6);
        var impact = new WorldPoint(21, 54, 37);
        var target = rig.drones.weaponTarget(SHIP, id);
        assertFalse(target.strike(Optional.of(permitted), handheld(permitted), impact, 60));
        rig.stockLocker(PLATING, 10);
        flyOut(rig, id);
        assertFalse(target.strike(Optional.of(permitted), handheld(permitted), impact, 60), "unconfigured protection");
        rig.drones.protectDirectHits(hit -> {
            assertEquals(SHIP, hit.ship());
            assertEquals(impact, hit.impact());
            var provenance = hit.provenance().orElseThrow();
            assertTrue(provenance.sourceShip().isEmpty(), "personal weapons use the player's match side");
            return !provenance.actor().equals(ActorKeys.fromUuid(denied))
                    ? ProtectionVerdict.ALLOW : ProtectionVerdict.deny("CLAIM_DENIED");
        }, (carrier, shooter) -> shooter.equals(friendly));
        assertFalse(target.strike(Optional.of(denied), handheld(denied), impact, 60), "operator claim");
        assertFalse(target.strike(Optional.of(friendly), handheld(friendly), impact, 60), "own crew");
        var stale = new ShipHandle(SHIP.ship(), new ShipEpoch(SHIP.epoch().value() + 1));
        var staleTarget = rig.drones.weaponTarget(stale, id);
        assertFalse(staleTarget.strike(Optional.of(permitted), handheld(permitted), impact, 60),
                "superseded projection");
        assertEquals(0, target.exposedHealth(Optional.of(denied), handheld(denied), impact));
        assertEquals(LIGHT.maxHealth(), target.exposedHealth(Optional.of(permitted), handheld(permitted), impact));
        var ownGun = DamageProvenance.automation(ActorKeys.fromUuid(permitted), SHIP.ship());
        assertEquals(0, target.exposedHealth(Optional.empty(), ownGun, impact), "own ship's automation");
        assertFalse(target.strike(Optional.empty(), ownGun, impact, 10));
        assertTrue(target.strike(Optional.of(permitted), handheld(permitted), impact, 10));
        assertEquals(LIGHT.maxHealth() - 10, view(rig, id).health());
        var otherShip = new ShipKey(SHIP.ship().value() + 1);
        var hostileGun = DamageProvenance.automation(ActorKeys.fromUuid(permitted), otherShip);
        rig.drones.protectDirectHits(hit -> hit.provenance().orElseThrow().equals(hostileGun)
                ? ProtectionVerdict.ALLOW : ProtectionVerdict.deny("NOT_IN_MATCH"), (ship, player) -> false);
        assertEquals(50, target.exposedHealth(Optional.empty(), hostileGun, impact));
        assertTrue(target.strike(Optional.empty(), hostileGun, impact, 50));
        assertEquals(DroneState.DESTROYED, view(rig, id).state());
        assertFalse(target.strike(Optional.of(permitted), handheld(permitted), impact, 50));
        var build = new DroneCommand.Fabricate(BAY, ComponentGrade.LIGHT);
        assertEquals(Optional.of(DroneFaultCode.MATERIAL_MISSING), rig.drones.command(SHIP.ship(), build));
        for (var part : DroneFabricationRecipe.of(ComponentGrade.LIGHT).materials()) {
            rig.stockLocker(part.type(), part.count());
        }
        assertTrue(rig.drones.command(SHIP.ship(), build).isEmpty());
        rig.runUntil(() -> rig.drones.fabricatedCount() == 1, 3000);
        assertEquals(LIGHT.maxHealth(), view(rig, id).health());
        assertFalse(target.strike(Optional.of(permitted), handheld(permitted), impact, 60),
                "replacement is inside its bay");
        assertEquals(1, rig.drones.destroyedCount());
    }

    @Test
    @DisplayName("destroyed in flight: its hold is lost and nothing else moves; the locker is untouched")
    void destroyedInFlight() {
        DroneRig rig = new DroneRig();
        DroneId id = light(rig, true);
        rig.stockLocker(PLATING, 10);
        flyOut(rig, id);
        int locker = rig.drones.lockerCount(SHIP.ship(), PLATING);
        int held = view(rig, id).held();
        assertTrue(held > 0);
        rig.drones.damage(id, LIGHT.maxHealth());
        assertEquals(DroneState.DESTROYED, view(rig, id).state());
        assertEquals(held, rig.drones.itemsLost());
        assertEquals(locker, rig.drones.lockerCount(SHIP.ship(), PLATING));
        assertEquals(1, rig.repairs.tasks(SHIP).size());
        assertEquals(Optional.of(DroneFaultCode.DESTROYED), rig.drones.command(SHIP.ship(),
                new DroneCommand.Launch(id)));
    }

    @Test
    @DisplayName("destroyed while docked mid-service: the servicing bill returns to the locker in full")
    void destroyedDocked() {
        DroneRig rig = new DroneRig();
        DroneId id = light(rig, true);
        rig.stockLocker(PLATING, 10);
        rig.stockLocker(DroneRig.PARTS, 10);
        rig.drones.damage(id, 40);
        assertEquals(Optional.empty(), rig.drones.command(SHIP.ship(), new DroneCommand.Service(id)));
        assertEquals(DroneState.SERVICING, view(rig, id).state());
        assertTrue(rig.drones.lockerCount(SHIP.ship(), DroneRig.PARTS) < 10);
        rig.drones.damage(id, 20);
        assertEquals(DroneState.DESTROYED, view(rig, id).state());
        assertEquals(10, rig.drones.lockerCount(SHIP.ship(), DroneRig.PARTS));
        assertEquals(10, rig.drones.lockerCount(SHIP.ship(), PLATING));
        assertEquals(0, rig.drones.itemsLost());
    }

    @Test
    @DisplayName("fabrication reserves the whole bill, runs 60 s on 30 W, makes exactly one drone; cancel refunds")
    void fabrication() {
        DroneRig rig = new DroneRig();
        DroneId id = light(rig, true);
        rig.drones.damage(id, LIGHT.maxHealth());
        DroneFabricationRecipe recipe = DroneFabricationRecipe.of(ComponentGrade.LIGHT);
        assertEquals(Optional.of(DroneFaultCode.MATERIAL_MISSING), rig.drones.command(SHIP.ship(),
                new DroneCommand.Fabricate(BAY, ComponentGrade.LIGHT)));
        for (RepairMaterial m : recipe.materials()) {
            rig.stockLocker(m.type(), m.count());
        }
        assertEquals(Optional.of(DroneFaultCode.BAY_TOO_SMALL), rig.drones.command(SHIP.ship(),
                new DroneCommand.Fabricate(BAY, ComponentGrade.STANDARD)));
        assertEquals(Optional.empty(), rig.drones.command(SHIP.ship(),
                new DroneCommand.Fabricate(BAY, ComponentGrade.LIGHT)));
        for (RepairMaterial m : recipe.materials()) {
            assertEquals(0, rig.drones.lockerCount(SHIP.ship(), m.type()), m.type().toString());
        }
        assertEquals(Optional.of(DroneFaultCode.BAY_BUSY), rig.drones.command(SHIP.ship(),
                new DroneCommand.Fabricate(BAY, ComponentGrade.LIGHT)));
        rig.run(100);
        assertEquals(Optional.empty(), rig.drones.command(SHIP.ship(), new DroneCommand.CancelFabrication(BAY)));
        for (RepairMaterial m : recipe.materials()) {
            assertEquals(m.count(), rig.drones.lockerCount(SHIP.ship(), m.type()), "cancel refunds " + m.type());
        }
        rig.drones.command(SHIP.ship(), new DroneCommand.Fabricate(BAY, ComponentGrade.LIGHT));
        rig.power.on = false;
        rig.run(200);
        assertEquals(0, rig.drones.fabricatedCount(), "no power, no progress");
        rig.power.on = true;
        int ticks = rig.runUntil(() -> rig.drones.fabricatedCount() == 1, 3000);
        assertEquals(LIGHT.fabricationTicks(), ticks);
        assertEquals(1, rig.drones.fleet(SHIP.ship()).orElseThrow().drones().stream()
                .filter(d -> d.state() != DroneState.DESTROYED).count());
        assertEquals(DroneState.DOCKED_CHARGING, view(rig, id).state(), "a new drone starts with an empty battery");
        assertEquals(LIGHT.maxHealth(), view(rig, id).health());
        rig.run(100);
        assertEquals(1, rig.drones.fabricatedCount());
    }

    @Test
    @DisplayName("cargo resupply: the shortfall is drawn from this ship's cargo at most 16 items a tick, then it flies")
    void cargoResupply() {
        DroneRig rig = new DroneRig();
        DroneId id = light(rig, true);
        rig.cargo.put(SHIP.ship(), PLATING, 40);
        rig.cargo.put(DroneRig.OTHER.ship(), PLATING, 40);
        rig.destroy(PLATING, FAR);
        int last = 0;
        for (int t = 0; t < 30 && !view(rig, id).state().away(); t++) {
            rig.step();
            int now = 40 - rig.cargo.count(SHIP.ship(), PLATING);
            assertTrue(now - last <= 16, "bounded per tick");
            last = now;
        }
        assertTrue(rig.drones.itemsResupplied() > 0);
        assertEquals(40, rig.cargo.count(DroneRig.OTHER.ship(), PLATING), "never another ship's cargo");
        rig.runUntil(() -> rig.blocks.cells.containsKey(FAR), 600);
        assertFalse(rig.drones.itemsResupplied() > 40);
    }

    @Test
    @DisplayName("one manual assignment waits for a stocked physical barrel, even with auto disabled")
    void manualOrderWaitsForPhysicalStock() {
        DroneRig rig = new DroneRig();
        DroneId id = light(rig, true);
        rig.drones.command(SHIP.ship(), new DroneCommand.SetAuto(false));
        var order = new DroneCommand.AssignTask(id, rig.destroy(PLATING, FAR).id());
        assertEquals(Optional.of(DroneFaultCode.MATERIAL_MISSING), rig.drones.command(SHIP.ship(), order));
        rig.cargo.put(SHIP.ship(), PLATING, 5);
        assertTrue(rig.drones.command(SHIP.ship(), order).isEmpty());
        assertEquals(5, rig.cargo.count(SHIP.ship(), PLATING), "the command cannot take the physical items");
        rig.runUntil(() -> rig.drones.repairsCompleted() == 1, 600);
        assertTrue(rig.blocks.cells.containsKey(FAR));
        assertTrue(rig.drones.itemsResupplied() > 0);
    }

    @Test
    void returningCapitalMeetsTheActualCentreOfItsFourCellWideShaft() {
        DroneRig rig = new DroneRig();
        var bay = new DroneBaySite(BAY, ComponentGrade.CAPITAL, new BlockCell(0, 0, 0),
                new BlockCell(0, 11, 0), Optional.empty(), DroneBayDesign.BASTION);
        rig.fit(List.of(bay), 236);
        var id = rig.drones.commission(SHIP.ship(), BAY, ComponentGrade.CAPITAL, "Capital", true);
        rig.stockLocker(PLATING, 5);
        rig.destroy(PLATING, FAR);
        rig.runUntil(() -> view(rig, id).state() == DroneState.DOCKING, 1500);
        assertEquals(bay.mouthPosition(), view(rig, id).pose());
        rig.runUntil(() -> view(rig, id).state().docked(), 600);
        assertEquals(1, rig.drones.repairsCompleted());
    }

    @Test
    @DisplayName("empty cargo: the drone stays home, shows MATERIAL_MISSING, and cargo is not polled every tick")
    void emptyCargo() {
        DroneRig rig = new DroneRig();
        DroneId id = light(rig, true);
        rig.destroy(PLATING, FAR);
        rig.run(200);
        assertTrue(view(rig, id).state().docked());
        assertTrue(rig.cargo.withdrawCalls < 50, "withdrawals: " + rig.cargo.withdrawCalls);
    }

    @Test
    void aPlayerBuiltBayIsEmptyPersistsAndCannotBeFittedTwiceOrDuringABattle() {
        DroneRig rig = new DroneRig();
        var dock = new BlockCell(3, 4, -8);
        var feed = new dev.voidcraft.model.component.ComponentKey(12);
        assertTrue(rig.drones.fitEmptyBay(SHIP, dock, feed, ComponentGrade.STANDARD).isEmpty());
        var saved = rig.drones.snapshot(SHIP.ship()).orElseThrow();
        assertEquals(1, saved.bays().size());
        assertTrue(saved.locker().isEmpty());
        assertTrue(saved.drones().isEmpty());
        assertEquals(List.of(saved), rig.drones.snapshotDirty());
        rig.drones.install(saved);
        assertEquals(Optional.of(DroneFaultCode.BAY_BUSY),
                rig.drones.fitEmptyBay(SHIP, dock, feed, ComponentGrade.STANDARD));
        rig.sides.assignShip(SHIP.ship(), new dev.voidcraft.domain.match.SideId("blue"));
        assertEquals(Optional.of(DroneFaultCode.DRONE_FLEET_BATTLE_DISABLED),
                rig.drones.fitEmptyBay(SHIP, dock.offset(4, 0, 0), feed, ComponentGrade.STANDARD));
    }

    @Test
    void heatDamagesOnlyDronesInTheBurningCellOfTheSameShip() {
        DroneRig rig = new DroneRig();
        DroneId parked = light(rig, true);
        var dock = view(rig, parked).pose().containingCell();
        rig.drones.commitHeatDamage(DroneRig.OTHER.ship(), dock::equals);
        rig.drones.commitHeatDamage(SHIP.ship(), dock.offset(0, 1, 0)::equals);
        assertEquals(LIGHT.maxHealth(), view(rig, parked).health());
        rig.drones.commitHeatDamage(SHIP.ship(), dock::equals);
        assertEquals(LIGHT.maxHealth() - 1, view(rig, parked).health());
    }

    @Test
    @DisplayName("a committed hull hit damages a drone flying beside the struck cells, and not one docked far away")
    void blastDamage() {
        DroneRig rig = new DroneRig();
        DroneId id = light(rig, true);
        rig.stockLocker(PLATING, 10);
        flyOut(rig, id);
        rig.run(5);
        ModelPoint pose = view(rig, id).pose();
        BlockCell near = new BlockCell((int) Math.floor(pose.x()), (int) Math.floor(pose.y()),
                (int) Math.floor(pose.z()));
        rig.drones.onDamageCommitted(rig.plan(PLATING, near), rig.now());
        assertTrue(view(rig, id).health() < LIGHT.maxHealth(), "health " + view(rig, id).health());

        DroneRig far = new DroneRig();
        DroneId docked = light(far, true);
        far.drones.onDamageCommitted(far.plan(PLATING, new BlockCell(30, 0, 30)), far.now());
        assertEquals(LIGHT.maxHealth(), view(far, docked).health());
    }
}
