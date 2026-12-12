package dev.voidcraft.domain.drone;

import static dev.voidcraft.domain.drone.DroneRig.PLATING;
import static dev.voidcraft.domain.drone.DroneRig.SHIP;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.drone.DroneBaySite;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Test;

/** Six capital drones under a sustained repair backlog, with timing limited to the server-domain tick. */
class CapitalFleetLoadTest {
    @Test
    void sixCapitalDronesShareOneNavigationBudget() {
        DroneRig rig = new DroneRig();
        List<DroneBaySite> bays = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            bays.add(DroneRig.bay(i + 1, ComponentGrade.CAPITAL, i * 6));
        }
        rig.fit(bays, 1888);
        for (DroneBaySite site : bays) {
            rig.drones.commission(SHIP.ship(), site.id(), ComponentGrade.CAPITAL, "B-" + site.id().value(), true);
        }
        rig.stockLocker(PLATING, 512);
        for (int task = 0; task < 36; task++) {
            rig.destroy(PLATING, new BlockCell(task % 6 * 6, 0, 12 + task / 6 * 4));
        }
        int peakActive = 0;
        long maxNodes = 0;
        long[] nanos = new long[900];
        for (int tick = 0; tick < nanos.length; tick++) {
            long priorNodes = rig.navigator.nodesExpanded();
            long start = System.nanoTime();
            rig.step();
            nanos[tick] = System.nanoTime() - start;
            maxNodes = Math.max(maxNodes, rig.navigator.nodesExpanded() - priorNodes);
            peakActive = Math.max(peakActive, (int) rig.drones.fleet(SHIP.ship()).orElseThrow().active());
        }
        assertEquals(6, peakActive);
        assertTrue(maxNodes <= DroneNavigator.SHIP_NODES_PER_TICK);
        assertTrue(rig.drones.repairsCompleted() >= 6);
        Arrays.sort(nanos);
        System.out.printf(Locale.ROOT, "capital-fleet domain ticks=%d peakActive=%d completed=%d maxNodes=%d "
                        + "p50Us=%.1f p95Us=%.1f p99Us=%.1f maxUs=%.1f%n",
                nanos.length, peakActive, rig.drones.repairsCompleted(), maxNodes, nanos[449] / 1e3,
                nanos[854] / 1e3, nanos[890] / 1e3, nanos[899] / 1e3);
    }
}
