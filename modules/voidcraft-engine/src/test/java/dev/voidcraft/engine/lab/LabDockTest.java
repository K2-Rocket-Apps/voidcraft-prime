package dev.voidcraft.engine.lab;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.engine.contact.Strut;
import dev.voidcraft.engine.material.MaterialTable;
import dev.voidcraft.engine.material.Place;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.space.BlockFacing;
import org.junit.jupiter.api.Test;

class LabDockTest {

    private static final MaterialTable TABLE = LabTables.named("today");
    private static final BlockTypeId PLATE = LabTables.block("voidcraft:hull_plating");

    @Test
    void aWideLevelBowDocksUnderItsOwnStrength() {
        LabHull hull = LabHull.box("barge", PLATE, 5, 5, 8);
        for (LabBody body : LabDock.together(hull, 2, TABLE).bodies()) {
            assertSame(hull, body.hull());
            assertTrue(body.struts().isEmpty());
        }
    }

    @Test
    void aThinBowCanTakeAHitSlightlyAboveTheMiddleOfItsFaces() {
        LabHull.Builder narrow = LabHull.builder("beam");
        for (int x = -1; x <= 1; x++) {
            for (int z = 0; z < 12; z++) {
                narrow.put(x, 0, z, PLATE);
            }
        }
        LabHull ship = narrow.put(0, 1, 3, PLATE).build();
        Scene dock = LabDock.together(ship, 2, TABLE);
        assertSame(ship, dock.bodies().get(0).hull());
        CrashReport report = CrashLab.run(dock.lasting(300)).report();
        assertEquals(0, report.blocksLost(), report::text);
        assertEquals("[]", report.faults().toString(), report::text);
    }

    @Test
    void aLongOverhangDoesNotRequireCoveringTheWholeBowWithGear() {
        LabHull.Builder hull = LabHull.builder("overhang");
        for (int y = 0; y < 20; y++) {
            for (int x = 0; x < 20; x++) {
                hull.put(x, y, 0, PLATE);
                if (y >= 14) {
                    hull.put(x, y, 1, PLATE);
                }
            }
        }
        LabHull ship = hull.build();
        LabBody fitted = LabDock.together(ship, 2, TABLE).bodies().get(0);
        assertTrue(fitted.struts().size() >= 2);
        // Even a single row of this many pads above and below the centre is ample.
        assertTrue(fitted.struts().size() < 40, () -> fitted.struts().size() + " pads");
        assertTrue(fitted.hull().count() - ship.count() < ship.count() / 4);
    }

    @Test
    void levelPadsDoNotPitchAHeavyNoseOverTheLowerRow() {
        LabHull.Builder hull = LabHull.builder("offset");
        for (int x = -1; x <= 0; x++) {
            for (int z = 0; z < 32; z++) {
                hull.put(x, 0, z, PLATE);
                if (z >= 28) {
                    hull.put(x, 1, z, PLATE);
                }
            }
        }
        LabHull ship = hull.put(0, 1, 32, PLATE).build();
        Scene dock = LabDock.together(ship, 2, TABLE);
        LabBody body = dock.bodies().get(0);
        assertTrue(body.struts().size() >= 2);
        double cy = -body.motion().pivot().y();
        double pitch = 0;
        double force = 0;
        for (Strut pad : body.struts()) {
            pitch += pad.push() * (pad.cell().y() + 0.5 - cy);
            force += pad.push();
        }
        assertTrue(force * LabFeet.GIVE >= LabKeel.SPARE * kilograms(body.hull()));
        assertEquals(0, pitch / force, 1e-9);
        CrashReport report = CrashLab.run(dock.lasting(1245)).report();
        assertEquals(0, report.blocksLost(), report::text);
        assertEquals("[]", report.faults().toString(), report::text);
    }

    @Test
    void noPadIsLeftUnpoweredWhenTheAddedGearCentresTheShipOnOneRow() {
        LabHull.Builder builder = LabHull.builder("stepped");
        int[][] columns = {{0, 0, 0, 9}, {0, 1, 9, 11}, {-1, 0, 0, 0}, {-1, -1, 0, 3}, {1, 0, 0, 4}};
        for (int[] column : columns) {
            for (int z = column[2]; z <= column[3]; z++) {
                builder.put(column[0], column[1], z, PLATE);
            }
        }
        Scene dock = LabDock.together(builder.build(), 2, TABLE);
        assertTrue(dock.bodies().get(0).struts().stream().allMatch(pad -> pad.push() > 0));
        CrashReport report = CrashLab.run(dock.lasting(1245)).report();
        assertEquals(0, report.blocksLost(), report::text);
        assertEquals("[]", report.faults().toString(), report::text);
    }

    private static LabHull pointed() {
        LabHull.Builder hull = LabHull.builder("probe");
        for (int x = -3; x <= 3; x++) {
            for (int y = -3; y <= 3; y++) {
                for (int z = 0; z < 64; z++) {
                    hull.put(x, y, z, PLATE);
                }
            }
        }
        return hull.put(0, 3, 64, PLATE).build();
    }

    private static double kilograms(LabHull hull) {
        double sum = 0;
        for (int n = 0; n < hull.count(); n++) {
            sum += TABLE.row(TABLE.number(hull.block(n), Place.HULL)).kilograms();
        }
        return sum;
    }

    @Test
    void thePadsAndTheirSupportsHaveMassAndStopBothShipsWithinOneStroke() {
        LabHull ship = pointed();
        Scene dock = LabDock.together(ship, 2, TABLE);
        for (LabBody body : dock.bodies()) {
            assertTrue(body.struts().size() > 1, "a single offset tooth cannot balance this bow");
            assertTrue(kilograms(body.hull()) > kilograms(ship));
            double work = 0;
            for (Strut pad : body.struts()) {
                assertEquals(BlockFacing.SOUTH, pad.toward());
                assertEquals(65, pad.cell().z());
                assertTrue(pad.push() <= 4e6);
                work += pad.give() * pad.push();
            }
            // For two equal masses at 2 m/s relative, the energy at stake is m * v^2 / 4.
            assertTrue(work >= kilograms(body.hull()));
        }
        CrashReport report = CrashLab.run(dock.lasting(300)).report();
        assertTrue(report.meeting().touchedAt() >= 0);
        assertEquals(0, report.blocksLost(), report::text);
        assertEquals("[]", report.faults().toString(), report::text);
    }
}
