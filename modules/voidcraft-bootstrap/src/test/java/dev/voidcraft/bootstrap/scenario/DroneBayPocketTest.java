package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertFalse;

import dev.voidcraft.domain.drone.DroneBayTravel;
import dev.voidcraft.model.drone.DroneBayDesign;
import dev.voidcraft.model.space.BlockCell;
import org.junit.jupiter.api.Test;

class DroneBayPocketTest {
    @Test
    void installedRaisedDoorsHavePocketSpaceBesideEachAperture() {
        verify(EndeavourHull.blueprint(), PresetDroneBays.ENDEAVOUR, DroneBayDesign.ENDEAVOUR);
        verify(EndeavourTwoHull.blueprint(), PresetDroneBays.ENDEAVOUR_TWO, DroneBayDesign.ENDEAVOUR_CAPITAL);
        verify(EndeavourThreeHull.blueprint(), PresetDroneBays.ENDEAVOUR_THREE, DroneBayDesign.ENDEAVOUR);
        verify(StrakeHull.blueprint(), PresetDroneBays.STRAKE, DroneBayDesign.STRAKE_PORT);
        verify(BastionHull.streamed(), PresetDroneBays.BASTION, DroneBayDesign.BASTION);
        verify(HorizonHull.blueprint(), PresetDroneBays.HORIZON, DroneBayDesign.ENDEAVOUR);
    }

    private static void verify(Blueprint hull, PresetDroneBays fit, DroneBayDesign design) {
        for (var berth : fit.berths) {
            var installed = fit == PresetDroneBays.STRAKE && berth.dock().x() < 0 ? DroneBayDesign.STRAKE_STARBOARD
                    : design;
            int roof = berth.hatchY() + 1;
            var swept = DroneBayTravel.roofPockets(installed, berth.dock(), roof);
            for (int x = swept.min().x(); x <= swept.max().x(); x++) {
                for (int z = swept.min().z(); z <= swept.max().z(); z++) {
                    var cell = new BlockCell(x, roof, z);
                    assertFalse(hull.blocks().containsKey(cell), () -> installed + " roof pocket hits " + cell);
                }
            }
        }
    }
}
