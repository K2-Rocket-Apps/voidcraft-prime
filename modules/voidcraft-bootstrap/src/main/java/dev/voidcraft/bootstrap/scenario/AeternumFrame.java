package dev.voidcraft.bootstrap.scenario;

import static dev.voidcraft.bootstrap.scenario.ShipworksFit.v;

import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.domain.computer.ComputerCoreTypes;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.transit.TurboliftTypes;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import java.util.ArrayList;
import java.util.List;

/**
 * Original ten-deck arrowhead and swept-wing structure for USS Aeternum (issue #976).
 * The structural and engineering pass is followed by the combat and service-deck fit-out.
 */
final class AeternumFrame {

    static final String NAME = "USS Aeternum";
    static final String REGISTRY = "NCC-2601";
    static final ComponentGrade GRADE = ComponentGrade.STRATEGIC;
    static final int MIN_BLOCKS = 150_000;
    static final int MAX_BLOCKS = 200_000;
    static final int[] FLOORS = {7, 12, 17, 22, 27, 32, 37, 42, 47, 52};
    static final BlockTypeId PLATE = new BlockTypeId("voidcraft", "strategic_hull_plate");
    static final BlockTypeId ARMOUR = new BlockTypeId("voidcraft", "strategic_armor");
    private static final int[] SPINE_Z = {-120, -100, -55, 20, 55, 100, 120};
    private static final int[] WING_Z = {-110, -80, -40, 0, 35, 55, 70};
    private static final double[] CORE_W = profile(SPINE_Z, new int[] {4, 12, 15, 23, 21, 7, 0});
    private static final double[] CORE_H = profile(SPINE_Z, new int[] {7, 17, 24, 30, 25, 12, 0});
    private static final double[] WING_C = profile(WING_Z, new int[] {64, 70, 64, 52, 31, 22, 15});
    private static final double[] WING_W = profile(WING_Z, new int[] {2, 8, 9, 7, 7, 6, 1});
    private static final double[] WING_H = profile(WING_Z, new int[] {3, 8, 9, 9, 8, 7, 2});

    /** Intended assignment, not a claim that the power networks have been connected. */
    enum Bus {
        A, B, C, D
    }

    record Plant(String name, Bus bus, int x, int floor, int z) {
    }

    static final List<Plant> PLANTS = List.of(
            new Plant("01 starboard aft engineering", Bus.B, -70, 27, -80),
            new Plant("02 starboard wing engineering", Bus.B, -64, 27, -40),
            new Plant("03 starboard forward engineering", Bus.B, -54, 27, -5),
            new Plant("04 port aft engineering", Bus.A, 69, 27, -80),
            new Plant("05 port wing engineering", Bus.A, 63, 27, -40),
            new Plant("06 port forward engineering", Bus.A, 54, 27, -5),
            new Plant("07 forward central engineering", Bus.C, 0, 37, 55),
            new Plant("08 midship primary engineering", Bus.C, 0, 42, -20),
            new Plant("09 aft central engineering", Bus.C, 0, 37, -65),
            new Plant("10 forward ventral engineering", Bus.D, 0, 17, 50),
            new Plant("11 midship auxiliary engineering", Bus.D, 0, 17, -25),
            new Plant("12 aft emergency engineering", Bus.D, 0, 17, -80));

    private AeternumFrame() {
    }

    private static double[] profile(int[] knots, int[] values) {
        double[] samples = new double[240];
        for (int z = -120; z < 120; z++) {
            double p = z + 0.5;
            double value = values[values.length - 1];
            for (int i = 1; i < knots.length; i++) {
                if (p <= knots[i]) {
                    double t = Math.max(0.0, (p - knots[i - 1]) / (knots[i] - knots[i - 1]));
                    value = values[i - 1] + t * (values[i] - values[i - 1]);
                    break;
                }
            }
            samples[z + 120] = value;
        }
        return samples;
    }

    static int wingCentre(int z) {
        return (int) Math.round(WING_C[z + 120]);
    }

    /** Two open wing channels, forward swept joins, aft cross-member, and tapered dorsal/ventral hull. */
    static final ShipworksBuild.Shape SHAPE = new ShipworksBuild.Shape() {
        @Override
        public BlockCell min() {
            return new BlockCell(-82, 0, -120);
        }

        @Override
        public BlockCell max() {
            return new BlockCell(82, 64, 119);
        }

        @Override
        public boolean inside(int x, int y, int z) {
            if (x < -82 || x > 82 || y < 0 || y > 64 || z < -120 || z >= 120) {
                return false;
            }
            int i = z + 120;
            double cx = Math.abs(x + 0.5);
            double cy = y + 0.5;
            double cz = z + 0.5;
            double h = CORE_H[i];
            double dy = (cy - 32.0) / Math.max(1.0, h);
            if (Math.abs(cy - 32.0) <= h && cx <= CORE_W[i] * (1.0 - 0.32 * dy * dy)) {
                return true;
            }
            if (cz >= -110.0 && cz <= 70.0) {
                double dx = Math.abs(cx - WING_C[i]);
                double w = WING_W[i];
                if (dx <= w && Math.abs(cy - 30.0) <= WING_H[i] * (1.0 - 0.25 * dx * dx / (w * w))) {
                    return true;
                }
            }
            boolean hangar = cx >= 55.0 && cx <= 82.0 && cz >= -62.0 && cz <= -48.0
                    && cy >= 26.0 && cy <= 35.0;
            return hangar || Math.abs(cz + 78.0) <= 6.0 && cx <= 70.0 && Math.abs(cy - 31.0) <= 7.0;
        }
    };

    static ShipworksBuild build() {
        ShipworksBuild b = new ShipworksBuild(NAME, SHAPE, 3);
        b.shell(depth -> depth == 1 ? PLATE : depth == 2 ? ARMOUR : null);
        b.decks(FLOORS, 57);
        for (int floor : FLOORS) {
            for (int z = -100; z <= 95; z += 10) {
                for (int x : new int[] {-6, 6}) {
                    for (int y = floor + 1; y < floor + 5; y++) {
                        if (b.interior(x, y, z)) {
                            b.set(x, y, z, ShipworksBuild.RIB);
                        }
                    }
                }
            }
        }
        bulkheads(b);
        for (int k = 0; k < FLOORS.length - 1; k++) {
            int floor = FLOORS[k];
            b.stairs(-5, floor, k % 2 == 0 ? 1 : 13);
            b.stairs(3, floor, k % 2 == 0 ? 13 : 1);
        }
        for (int floor : FLOORS) {
            for (int z : new int[] {-5, 23}) {
                BlockCell cell = new BlockCell(0, floor, z);
                if (b.interior(0, floor, z) && b.free(cell)) {
                    b.fit(cell, TurboliftTypes.TURBOLIFT_BLOCK, null, "turbolift pad", false);
                }
            }
        }
        ShipworksFit.bridge(b, "main bridge", 42, -6, 6, 25, 39);
        ShipworksFit.bridge(b, "battle bridge", 32, -16, -9, -14, 0);
        ShipworksFit.bridge(b, "emergency bridge", 17, -6, 6, -62, -48);
        for (Plant plant : PLANTS) {
            plant(b, plant);
        }
        fit(b, ComputerCoreTypes.CORE_BLOCK, null, new BlockCell(3, 43, 43), "forward computer core");
        AeternumServices.interior(b);
        fit(b, ComputerCoreTypes.CORE_BLOCK, null, new BlockCell(-65, 33, -40), "starboard computer core");
        fit(b, ComputerCoreTypes.CORE_BLOCK, null, new BlockCell(64, 33, -40), "port computer core");
        fit(b, ComputerCoreTypes.CORE_BLOCK, null, new BlockCell(3, 18, -68), "emergency computer core");
        ShipworksFit.transporterRoom(b, GRADE, 22, 0, -40);
        ShipworksFit.transporterRoom(b, GRADE, 22, 0, 25);
        ShipworksFit.transporterRoom(b, GRADE, 37, 0, -20);
        ShipworksFit.transporterRoom(b, GRADE, 37, 0, 20);
        ShipworksFit.transporterRoom(b, GRADE, 27, -59, -20);
        ShipworksFit.transporterRoom(b, GRADE, 27, 59, -20);
        if (b.ship.size() >= MAX_BLOCKS) {
            throw new IllegalStateException("Aeternum frame exceeds the total ship's hard block budget");
        }
        return b;
    }

    /**
     * Physical transverse bulkheads and pressure doors. Their final zone count must be measured
     * with the production compartment topology after the rest of the ship is fitted.
     */
    private static void bulkheads(ShipworksBuild b) {
        for (int floor : FLOORS) {
            for (int z : new int[] {-35, 45}) {
                for (int x = -82; x <= 82; x++) {
                    for (int y = floor + 1; y < floor + 5; y++) {
                        if (!b.interior(x, y, z)) {
                            continue;
                        }
                        boolean door = y <= floor + 2 && (x == 0 || x == -12 || x == 12);
                        if (door) {
                            b.fit(new BlockCell(x, y, z), AtmosphereTypes.PRESSURE_DOOR, null,
                                    "transverse pressure door", false);
                        } else {
                            b.set(x, y, z, ShipworksBuild.BULKHEAD);
                        }
                    }
                }
            }
        }
    }

    private static void plant(ShipworksBuild b, Plant plant) {
        int x = plant.x();
        int y = plant.floor();
        int z = plant.z();
        b.room(plant.name(), y, x - 3, x + 3, z - 3, z + 3);
        List<BlockCell> cores = new ArrayList<>();
        for (int dx : new int[] {-1, 1}) {
            BlockCell core = new BlockCell(x + dx, y + 1, z);
            fit(b, v(PowerTypes.REACTOR_CORE_BLOCK, GRADE), null, core, "reactor core (" + plant.name() + ")");
            cores.add(core);
        }
        b.plants.put(plant.name(), List.copyOf(cores));
        for (int dx : new int[] {-2, 2}) {
            for (int dz : new int[] {-2, 2}) {
                fit(b, v(PowerTypes.STORAGE_BLOCK, GRADE), null, new BlockCell(x + dx, y + 1, z + dz),
                        "storage (" + plant.name() + ")");
            }
        }
        fit(b, ScenarioHulls.ENGINEERING_CONSOLE, BlockFacing.NORTH, new BlockCell(x, y + 1, z + 2),
                "console (" + plant.name() + ")");
    }

    private static void fit(ShipworksBuild b, BlockTypeId type, BlockFacing facing, BlockCell cell, String name) {
        if (!b.interior(cell.x(), cell.y(), cell.z())) {
            throw new IllegalStateException(name + " is outside the usable hull at " + cell);
        }
        b.fit(cell, type, facing, name, true);
    }
}
