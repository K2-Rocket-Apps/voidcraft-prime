package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.repair.RepairMaterial;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import java.util.ArrayList;
import java.util.List;

/**
 * The commissioned installations in blueprint coordinates (ADR-0172, sections 7 and 8), and the supercapital and
 * strategic Endeavours' (ADR-0174).
 */
public enum PresetDroneBays {
    ENDEAVOUR(ComponentGrade.STANDARD, List.of(cell(3, 3, -14)),
            supplies(96, 0, 0, 32, 32, 16, 24, 24, 12), endeavourDock()),
    ENDEAVOUR_TWO(ComponentGrade.CAPITAL, List.of(cell(3, 3, -14)),
            supplies(32, 128, 32, 64, 64, 24, 40, 32, 16), endeavourDock()),
    ENDEAVOUR_THREE(ComponentGrade.STANDARD, List.of(cell(3, 3, -14)),
            supplies(96, 0, 0, 32, 32, 16, 24, 24, 12), endeavourDock()),
    // ADR-0174: the supercapital and strategic Endeavours carry a capital bay (drones stay three-class, D4), stocked
    // with the parts their components' higher repair costs call for and their own hull plate and armour.
    ENDEAVOUR_FOUR(ComponentGrade.CAPITAL, List.of(cell(3, 3, -14)),
            heavy(supplies(32, 0, 0, 96, 128, 24, 40, 32, 16), "supercapital", 96, 32), endeavourDock()),
    ENDEAVOUR_FIVE(ComponentGrade.CAPITAL, List.of(cell(3, 3, -14)),
            heavy(supplies(32, 0, 0, 128, 256, 24, 40, 32, 16), "strategic", 96, 32), endeavourDock()),
    STRAKE(ComponentGrade.STANDARD, List.of(cell(8, 3, -26)),
            supplies(192, 0, 0, 64, 64, 32, 48, 48, 24), List.of(
                    new Berth(cell(11, 3, -27), 6, cell(10, 4, -25)),
                    new Berth(cell(-11, 3, -27), 6, cell(-10, 4, -30)))),
    BASTION(ComponentGrade.CAPITAL, List.of(cell(1, 30, -91), cell(-1, 30, -91)),
            supplies(512, 384, 128, 192, 256, 96, 128, 128, 64), bastionDocks()),
    AETERNUM(ComponentGrade.CAPITAL, List.of(cell(-3, 53, -1), cell(12, 48, 31)),
            heavy(supplies(32, 0, 0, 128, 256, 48, 96, 64, 32), "strategic", 256, 128), List.of(
                    new Berth(cell(1, 54, -1), 59, cell(2, 53, -1)),
                    new Berth(cell(12, 49, 30), 57, cell(13, 48, 30)))),
    HORIZON(ComponentGrade.STANDARD, List.of(cell(7, 17, -25), cell(-7, 17, -25)),
            supplies(192, 0, 0, 64, 64, 32, 48, 48, 24), List.of(
                    new Berth(cell(10, 18, -28), 21, cell(7, 17, -28)),
                    new Berth(cell(-10, 18, -28), 21, cell(-7, 17, -28))));

    static final BlockTypeId FEED = new BlockTypeId("voidcraft", "drone_bay_feed");
    static final BlockTypeId CONTROLLER = new BlockTypeId("voidcraft", "drone_bay_controller");
    static final BlockTypeId LEAF = new BlockTypeId("voidcraft", "drone_bay_leaf");
    static final BlockTypeId LOCKER = new BlockTypeId("minecraft", "barrel");

    record Berth(BlockCell dock, int hatchY, BlockCell consumer) {
        BlockCell mouth() {
            return cell(dock.x(), hatchY + 2, dock.z());
        }
    }

    final ComponentGrade grade;
    final List<BlockCell> lockers;
    final List<RepairMaterial> manifest;
    final List<Berth> berths;

    PresetDroneBays(ComponentGrade grade, List<BlockCell> lockers, List<RepairMaterial> manifest, List<Berth> berths) {
        this.grade = grade;
        this.lockers = lockers;
        this.manifest = manifest;
        this.berths = berths;
    }

    private static List<Berth> endeavourDock() {
        return List.of(new Berth(cell(5, 2, -13), 5, cell(6, 1, -13)));
    }

    private static List<Berth> bastionDocks() {
        List<Berth> result = new ArrayList<>();
        for (int x : List.of(6, -5)) {
            for (int z : List.of(-88, -83, -78)) {
                result.add(new Berth(cell(x, 30, z), 39, cell(Integer.signum(x), 34, z)));
            }
        }
        return List.copyOf(result);
    }

    private static List<RepairMaterial> supplies(int... counts) {
        List<String> ids = List.of("hull_plating", "capital_hull_plate", "capital_armor", "power_conduit",
                "component_parts", "console_parts", "coolant_conduit", "fire_suppressant", "emergency_cable");
        List<RepairMaterial> materials = new ArrayList<>();
        for (int i = 0; i < ids.size(); i++) {
            if (counts[i] > 0) {
                materials.add(new RepairMaterial(new BlockTypeId("voidcraft", ids.get(i)), counts[i]));
            }
        }
        return List.copyOf(materials);
    }

    /** A manifest with a heavy hull's own plate and armour added (ADR-0174). */
    private static List<RepairMaterial> heavy(List<RepairMaterial> base, String grade, int plate, int armour) {
        List<RepairMaterial> materials = new ArrayList<>(base);
        materials.add(new RepairMaterial(new BlockTypeId("voidcraft", grade + "_hull_plate"), plate));
        materials.add(new RepairMaterial(new BlockTypeId("voidcraft", grade + "_armor"), armour));
        return List.copyOf(materials);
    }

    private static BlockCell cell(int x, int y, int z) {
        return new BlockCell(x, y, z);
    }

    void install(Blueprint hull) {
        switch (this) {
            case BASTION -> {
                hull.fill(cell(-10, 30, -91), cell(-10, 33, -74), AtmosphereTypes.BULKHEAD_PLATING);
                hull.fill(cell(12, 30, -91), cell(12, 33, -74), AtmosphereTypes.BULKHEAD_PLATING);
                hull.fill(cell(-10, 30, -73), cell(12, 33, -73), AtmosphereTypes.BULKHEAD_PLATING);
                hull.fill(cell(-1, 30, -73), cell(1, 32, -73), AtmosphereTypes.PRESSURE_DOOR);
            }
            case AETERNUM -> {
                for (Berth berth : berths) {
                    BlockCell d = berth.dock();
                    hull.fill(d.offset(-2, 0, -2), d.offset(-2, 2, 2), AtmosphereTypes.BULKHEAD_PLATING);
                    hull.fill(d.offset(2, 0, -2), d.offset(2, 2, 2), AtmosphereTypes.BULKHEAD_PLATING);
                    hull.fill(d.offset(-2, 0, -2), d.offset(2, 2, -2), AtmosphereTypes.BULKHEAD_PLATING);
                    hull.fill(d.offset(-2, 0, 2), d.offset(2, 2, 2), AtmosphereTypes.BULKHEAD_PLATING);
                    hull.set(d.offset(-2, 0, 0), AtmosphereTypes.PRESSURE_DOOR);
                    hull.set(d.offset(-2, 1, 0), AtmosphereTypes.PRESSURE_DOOR);
                    for (int dx = -1; dx <= 1; dx++) {
                        for (int dz = -3; dz <= 3; dz++) {
                            hull.clear(cell(d.x() + dx, berth.hatchY() + 1, d.z() + dz));
                        }
                    }
                }
            }
            case HORIZON -> {
                for (int side : List.of(-1, 1)) {
                    for (int x = 8; x <= 12; x++) {
                        for (int y = 17; y <= 20; y++) {
                            hull.set(cell(side * x, y, -30), AtmosphereTypes.BULKHEAD_PLATING);
                            hull.set(cell(side * x, y, -26), AtmosphereTypes.BULKHEAD_PLATING);
                        }
                    }
                    for (int z = -29; z <= -27; z++) {
                        for (int y = 17; y <= 20; y++) {
                            hull.set(cell(side * 8, y, z), AtmosphereTypes.BULKHEAD_PLATING);
                            hull.set(cell(side * 12, y, z), AtmosphereTypes.BULKHEAD_PLATING);
                        }
                    }
                    for (int y = 17; y <= 18; y++) {
                        hull.set(cell(side * 8, y, -28), AtmosphereTypes.PRESSURE_DOOR);
                    }
                }
            }
            case STRAKE -> {
                for (int side : List.of(1, -1)) {
                    for (int y = 3; y <= 4; y++) {
                        hull.clear(cell(side * 8, y, -27)).clear(cell(side * 9, y, -27))
                                .set(cell(side * 7, y, -27), AtmosphereTypes.PRESSURE_DOOR);
                    }
                }
            }
            default -> {
                hull.fill(cell(3, 2, -14), cell(3, 4, -12), AtmosphereTypes.BULKHEAD_PLATING);
                hull.fill(cell(4, 2, -11), cell(6, 4, -11), AtmosphereTypes.BULKHEAD_PLATING);
                hull.fill(cell(3, 2, -13), cell(3, 3, -13), AtmosphereTypes.PRESSURE_DOOR);
            }
        }
        for (Berth berth : berths) {
            BlockCell dock = berth.dock();
            int radiusEnd = this == BASTION ? 2 : 1;
            for (int x = dock.x() - 1; x <= dock.x() + radiusEnd; x++) {
                for (int z = dock.z() - 1; z <= dock.z() + radiusEnd; z++) {
                    for (int y = dock.y(); y < berth.hatchY(); y++) {
                        hull.clear(cell(x, y, z));
                    }
                    if (this == BASTION) {
                        hull.set(cell(x, 34, z), LEAF);
                    }
                    hull.set(cell(x, berth.hatchY(), z), LEAF);
                }
            }
            hull.set(cell(dock.x(), dock.y() - 1, dock.z()), CONTROLLER);
            hull.set(berth.consumer(), FEED);
        }
        for (BlockCell locker : lockers) {
            hull.set(locker, LOCKER, this == STRAKE ? BlockFacing.NORTH : BlockFacing.SOUTH);
        }
    }
}
