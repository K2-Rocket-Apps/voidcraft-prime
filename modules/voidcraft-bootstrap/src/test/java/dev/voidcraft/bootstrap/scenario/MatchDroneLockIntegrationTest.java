package dev.voidcraft.bootstrap.scenario;

import static dev.voidcraft.bootstrap.scenario.MatchRuntimeIntegrationTest.ALICE;
import static dev.voidcraft.bootstrap.scenario.MatchRuntimeIntegrationTest.BOB;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.drone.DroneAirspace;
import dev.voidcraft.domain.drone.DroneBayDoorPort;
import dev.voidcraft.domain.drone.DroneFleetBattleLock;
import dev.voidcraft.domain.drone.DroneNavigator;
import dev.voidcraft.domain.drone.DronePowerPort;
import dev.voidcraft.domain.drone.DroneRepairBoard;
import dev.voidcraft.domain.drone.DroneTaskTiers;
import dev.voidcraft.domain.drone.DroneThreatPort;
import dev.voidcraft.domain.drone.RepairDroneSystem;
import dev.voidcraft.domain.drone.RepairDroneTuning;
import dev.voidcraft.bootstrap.match.MatchDefinition;
import dev.voidcraft.bootstrap.match.MatchState;
import dev.voidcraft.domain.drone.ShipCargoPort;
import dev.voidcraft.domain.match.MatchSideListener;
import dev.voidcraft.domain.match.MatchSideRegistry;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.drone.DroneBayId;
import dev.voidcraft.model.drone.DroneBaySite;
import dev.voidcraft.model.drone.DroneCommand;
import dev.voidcraft.model.drone.DroneFaultCode;
import dev.voidcraft.model.drone.DroneId;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Repair drone spec section 13 on the production match runtime: STAGING's side assignment locks a ship's drones
 * out before the countdown, every order is refused server-side while she holds a side, and RESETTING releases the
 * lock with the sides.
 */
class MatchDroneLockIntegrationTest {

    @Test
    void stagingLocksDronesAndResetReleasesThem() {
        MatchRuntimeIntegrationTest.Rig rig = new MatchRuntimeIntegrationTest.Rig();
        MatchSideRegistry sides = rig.harness.sides;
        List<String> heard = new ArrayList<>();
        sides.addListener(new MatchSideListener() {
            @Override
            public void onShipSided(ShipKey ship) {
                heard.add("sided");
            }

            @Override
            public void onSidesCleared(Set<ShipKey> released) {
                heard.add("cleared " + released.size());
            }
        });
        DroneAirspace open = (ship, box, now) -> new DroneAirspace.Box() {
            @Override
            public long revision() {
                return 1L;
            }

            @Override
            public DroneAirspace.Passage passage(BlockCell cell) {
                return DroneAirspace.Passage.OPEN;
            }
        };
        RepairDroneSystem drones = new RepairDroneSystem(RepairDroneTuning.defaults(),
                DroneRepairBoard.of(rig.harness.repairs), new DroneTaskTiers(key -> Optional.empty()),
                new DroneNavigator(open), DronePowerPort.NONE, ShipCargoPort.NONE, DroneThreatPort.NONE,
                DroneBayDoorPort.APERTURE, new DroneFleetBattleLock(sides));
        sides.addListener(drones);

        rig.runtime.start(List.of(ALICE, BOB), OptionalInt.of(1), OptionalInt.empty(), "the console");
        rig.until(MatchState.COUNTDOWN, 6_000);
        assertEquals(List.of("sided", "sided"), heard, "STAGING put both ships on a side");
        ShipKey a1 = rig.ship("Endeavour A1");
        drones.fit(rig.harness.world.handleOf(a1), List.of(new DroneBaySite(new DroneBayId(1),
                ComponentGrade.LIGHT, new BlockCell(0, 0, 0), new BlockCell(0, 0, 2), Optional.empty())), 236);
        DroneId drone = drones.commission(a1, new DroneBayId(1), ComponentGrade.LIGHT, "A1-1", true);
        assertTrue(drones.fleet(a1).orElseThrow().fleetBattleLocked());
        assertEquals(Optional.of(DroneFaultCode.DRONE_FLEET_BATTLE_DISABLED),
                drones.command(a1, new DroneCommand.Launch(drone)));
        assertEquals(Optional.of(DroneFaultCode.DRONE_FLEET_BATTLE_DISABLED),
                drones.command(a1, new DroneCommand.Fabricate(new DroneBayId(1), ComponentGrade.LIGHT)));

        rig.runtime.abort("the test");
        rig.until(MatchState.IDLE, MatchDefinition.RESET_WATCHDOG_TICKS);
        assertEquals(List.of("sided", "sided", "cleared 2"), heard, "RESETTING released both");
        assertFalse(new DroneFleetBattleLock(sides).locked(a1));
    }
}
