package dev.voidcraft.domain.drone;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.drone.DroneBayDesign;
import dev.voidcraft.model.drone.DroneBayId;
import dev.voidcraft.model.drone.DroneBaySite;
import dev.voidcraft.model.space.BlockCell;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class DroneBayTravelTest {

    @Test
    void occupiedBastionStrokePassesEachGateOnlyWhenItIsFullyClear() {
        var bay = bay(DroneBayDesign.BASTION);
        var previous = DroneBayTravel.at(bay, 0);
        assertEquals(bay.dockPosition(), previous.drone());
        for (int tick = 1; tick <= DroneBayTravel.end(bay); tick++) {
            var pose = DroneBayTravel.at(bay, tick);
            assertTrue(pose.inner() == 0 || pose.outer() == 0, "interlock at " + tick);
            // Conservative 1.6-block folded body separating both aperture planes.
            double y = pose.drone().y();
            if (y + .8 > 34 && y - .8 < 35) {
                assertEquals(100, pose.inner(), "inner clearance at " + tick);
            }
            if (y + .8 > 39 && y - .8 < 40) {
                assertEquals(100, pose.outer(), "outer clearance at " + tick);
                assertEquals(100, pose.released(), "clamps at exit");
            }
            assertTrue(pose.drone().minus(previous.drone()).length() <= .25, "position step at " + tick);
            previous = pose;
        }
        assertEquals(0, previous.outer());
        assertEquals(bay.mouthPosition(), previous.drone());
    }

    @Test
    void roofHatchesAndRailHandednessMatchTheTravelOfTheOccupiedPlatform() {
        var port = bay(DroneBayDesign.STRAKE_PORT);
        var starboard = bay(DroneBayDesign.STRAKE_STARBOARD);
        var scissor = bay(DroneBayDesign.ENDEAVOUR_CAPITAL);
        for (int tick = 0; tick <= DroneBayTravel.end(port); tick++) {
            var a = DroneBayTravel.at(port, tick);
            var b = DroneBayTravel.at(starboard, tick);
            assertEquals(a.drone().y(), b.drone().y());
            assertEquals(port.dockPosition().z() - a.drone().z(), b.drone().z() - starboard.dockPosition().z(),
                    1e-8);
            var e = DroneBayTravel.at(scissor, tick);
            if (e.drone().y() + .8 > scissor.mouth().y() - 2 && e.drone().y() - .8 < scissor.mouth().y() - 1) {
                assertEquals(100, e.outer());
            }
        }
    }

    private static DroneBaySite bay(DroneBayDesign design) {
        boolean shaft = design == DroneBayDesign.BASTION;
        var dock = new BlockCell(0, shaft ? 30 : 2, 0);
        return new DroneBaySite(new DroneBayId(1), ComponentGrade.CAPITAL, dock, dock.offset(0, shaft ? 11 : 5, 0),
                Optional.empty(), design);
    }
}
