package dev.voidcraft.domain.drone;

import static dev.voidcraft.domain.drone.DroneRig.SHIP;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.damage.BlockIntegrityChange;
import dev.voidcraft.model.damage.DamageKind;
import dev.voidcraft.model.damage.DamagePlan;
import dev.voidcraft.model.damage.EnergyAccount;
import dev.voidcraft.model.damage.PartitionVerdict;
import dev.voidcraft.model.damage.SplitObservation;
import dev.voidcraft.model.environment.EnvironmentHullStrike;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.time.TickStamp;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class RecentHostilityTest {

    @Test
    @DisplayName("stellar heat on the hull is not anybody shooting, so drones may still repair it")
    void heatIsNotHostile() {
        RecentHostility evidence = new RecentHostility(ship -> Optional.empty());
        BlockCell cell = new BlockCell(1, 0, 1);
        evidence.onDamageCommitted(new DamagePlan(DamagePlan.SCHEMA_VERSION, SHIP, 1, 1, DamageKind.ENVIRONMENT,
                EnvironmentHullStrike.CAUSE, List.of(), List.of(),
                List.of(new BlockIntegrityChange(cell, DroneRig.PLATING, 8, 8, 0)), List.of(),
                EnergyAccount.afterShield(1, 0, 0), new SplitObservation(PartitionVerdict.CONNECTED, 0, 1),
                List.of(cell), List.of(), false), new TickStamp(1000));
        assertFalse(evidence.hostileEvidence(SHIP.ship(), new TickStamp(1000)));
    }

    @Test
    @DisplayName("a hull hit or a shield impact counts as under fire for 20 s, and only for the ship that took it")
    void window() {
        Map<ShipKey, TickStamp> shields = new HashMap<>();
        RecentHostility evidence = new RecentHostility(ship -> Optional.ofNullable(shields.get(ship)));
        assertFalse(evidence.hostileEvidence(SHIP.ship(), new TickStamp(1000)));
        DroneRig rig = new DroneRig();
        evidence.onDamageCommitted(rig.plan(DroneRig.PLATING, new BlockCell(1, 0, 1)), new TickStamp(1000));
        assertTrue(evidence.hostileEvidence(SHIP.ship(), new TickStamp(1000 + DroneThreatPort.UNDER_FIRE_TICKS)));
        assertFalse(evidence.hostileEvidence(SHIP.ship(),
                new TickStamp(1001 + DroneThreatPort.UNDER_FIRE_TICKS)));
        assertFalse(evidence.hostileEvidence(DroneRig.OTHER.ship(), new TickStamp(1000)));
        shields.put(DroneRig.OTHER.ship(), new TickStamp(5000));
        assertTrue(evidence.hostileEvidence(DroneRig.OTHER.ship(), new TickStamp(5100)));
        assertFalse(evidence.hostileEvidence(DroneRig.OTHER.ship(), new TickStamp(5401)));
    }
}
