package dev.voidcraft.bootstrap.crashlab;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.bootstrap.scenario.EndeavourHull;
import dev.voidcraft.domain.component.GradedBlocks;
import dev.voidcraft.domain.sensor.WarpScannerTypes;
import dev.voidcraft.engine.material.Place;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.space.BlockCell;
import org.junit.jupiter.api.Test;

final class WarpScannerHullTest {

    @Test
    void theSupercapitalScannerReplacesExactlyOneTwoTonnePlate() {
        verify("endeavour4", ComponentGrade.SUPERCAPITAL, "supercapital_hull_plate", 2_000,
                4_661_200, 0.453, 4.362, 3.305);
    }

    @Test
    void theStrategicScannerReplacesExactlyOneThreeTonnePlate() {
        verify("endeavour5", ComponentGrade.STRATEGIC, "strategic_hull_plate", 3_000,
                7_261_200, 0.461, 4.290, 3.201);
    }

    private static double kilograms(BlockTypeId type) {
        return Crashes.TODAY.row(Crashes.TODAY.number(type, Place.HULL)).kilograms();
    }

    private static void verify(String name, ComponentGrade grade, String plate, double plateKg,
            double oldKg, double oldX, double oldY, double oldZ) {
        var scanner = GradedBlocks.variant(WarpScannerTypes.WARP_SCANNER_BLOCK, grade);
        var nose = new BlockCell(0, 4, 23);
        assertEquals(nose, EndeavourHull.WARP_SCANNER_CELL);
        assertEquals(1_000, kilograms(scanner));
        assertEquals(plateKg, kilograms(new BlockTypeId("voidcraft", plate)));
        var hull = Crashes.withPlate(name);
        double mass = 0;
        double x = 0;
        double y = 0;
        double z = 0;
        int scanners = 0;
        for (int i = 0; i < hull.count(); i++) {
            var block = hull.block(i);
            var at = hull.cell(i);
            if (GradedBlocks.isVariantOf(block, WarpScannerTypes.WARP_SCANNER_BLOCK, WarpScannerTypes.GRADES)) {
                scanners++;
                assertEquals(nose, at);
                assertEquals(scanner, block);
            }
            double kg = kilograms(block);
            mass += kg;
            x += (at.x() + 0.5) * kg;
            y += (at.y() + 0.5) * kg;
            z += (at.z() + 0.5) * kg;
        }
        assertEquals(1, scanners);
        double removed = plateKg - kilograms(scanner);
        assertEquals(oldKg - removed, mass, 1.0);
        // Undo the one replacement in the moments and compare with the pre-scanner measurements.
        assertEquals(oldX, (x + removed * (nose.x() + 0.5)) / oldKg, 0.0011);
        assertEquals(oldY, (y + removed * (nose.y() + 0.5)) / oldKg, 0.0011);
        assertEquals(oldZ, (z + removed * (nose.z() + 0.5)) / oldKg, 0.0011);
    }
}
