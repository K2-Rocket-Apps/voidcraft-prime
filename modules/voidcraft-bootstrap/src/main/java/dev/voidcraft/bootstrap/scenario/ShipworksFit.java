package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.domain.component.GradedBlocks;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.transporter.TransporterTypes;
import dev.voidcraft.domain.viewscreen.HullCameraTypes;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import java.util.List;

/**
 * Fit-out routines both original hulls share (ADR-0174): a bridge with every console and a main viewscreen, a reactor
 * plant, a transporter room, hull cameras. Every graded block is built in the hull's own class.
 */
final class ShipworksFit {

    static final BlockTypeId VIEWSCREEN = new BlockTypeId("voidcraft", "viewscreen");
    static final BlockTypeId CAPTAIN_CONSOLE = new BlockTypeId("voidcraft", "captain_console");
    static final BlockTypeId SCIENCE_CONSOLE = new BlockTypeId("voidcraft", "science_console");
    static final BlockTypeId VIEWSCREEN_CONSOLE = new BlockTypeId("voidcraft", "viewscreen_console");
    static final BlockTypeId OPERATIONS_CONSOLE = new BlockTypeId("voidcraft", "operations_console");

    private ShipworksFit() {
    }

    /** A graded family's block in a class. */
    static BlockTypeId v(BlockTypeId standard, ComponentGrade grade) {
        return GradedBlocks.variant(standard, grade);
    }

    /**
     * A bridge on {@code floor} between {@code xa..xb} and {@code za..zb}, facing the bow: a main viewscreen across
     * the forward wall at {@code zb + 1}, the Helm and Tactical forward, the Captain's console with the viewer and
     * Operations behind them, Science, Defense, Automation and Damage Control down the port wall, Engineering and the
     * Computer Station down the starboard wall. Every console is a real console block the station binding finds.
     */
    static void bridge(ShipworksBuild b, String name, int floor, int xa, int xb, int za, int zb) {
        b.room(name, floor, xa, xb, za, zb);
        for (int x = xa; x <= xb; x++) {
            for (int z = za; z <= zb; z++) {
                b.clear(x, floor + 1, z);
                b.clear(x, floor + 2, z);
                b.clear(x, floor + 3, z);
            }
        }
        int mid = (xa + xb) / 2;
        int halfScreen = Math.max(2, (xb - xa) / 2 - 1);
        for (int x = mid - halfScreen; x <= mid + halfScreen; x++) {
            for (int y = floor + 2; y <= floor + 3; y++) {
                BlockCell cell = new BlockCell(x, y, zb + 1);
                if (b.free(cell) && b.depth(x, y, zb + 1) >= 2) {
                    b.ship.clear(cell);
                    b.fit(cell, VIEWSCREEN, BlockFacing.NORTH, "viewscreen", true);
                }
            }
        }
        int fwd = zb - 2;
        b.fit(new BlockCell(mid - 2, floor + 1, fwd), ScenarioHulls.HELM_CONSOLE, BlockFacing.NORTH, "console", true);
        b.fit(new BlockCell(mid + 2, floor + 1, fwd), ScenarioHulls.TACTICAL_CONSOLE, BlockFacing.NORTH, "console",
                true);
        int aft = fwd - 5;
        b.fit(new BlockCell(mid, floor + 1, aft), CAPTAIN_CONSOLE, BlockFacing.NORTH, "console", true);
        b.fit(new BlockCell(mid + 2, floor + 1, aft), VIEWSCREEN_CONSOLE, BlockFacing.NORTH, "console", true);
        b.fit(new BlockCell(mid - 2, floor + 1, aft), OPERATIONS_CONSOLE, BlockFacing.NORTH, "console", true);
        List<BlockTypeId> port = List.of(SCIENCE_CONSOLE, ScenarioHulls.DEFENSE_CONSOLE,
                ScenarioHulls.AUTOMATION_CONSOLE, ScenarioHulls.DAMAGE_CONTROL_CONSOLE);
        for (int i = 0; i < port.size(); i++) {
            b.fit(new BlockCell(xb, floor + 1, fwd - 1 - 2 * i), port.get(i), BlockFacing.WEST, "console", true);
        }
        List<BlockTypeId> starboard = List.of(ScenarioHulls.ENGINEERING_CONSOLE, ScenarioHulls.COMPUTER_STATION);
        for (int i = 0; i < starboard.size(); i++) {
            b.fit(new BlockCell(xa, floor + 1, fwd - 1 - 2 * i), starboard.get(i), BlockFacing.EAST, "console", true);
        }
        // A lit runner up the centreline and a ring round the command well.
        for (int z = za; z <= zb; z++) {
            b.relight(mid, floor, z);
        }
        for (int dx = -3; dx <= 3; dx++) {
            b.relight(mid + dx, floor, aft - 2);
            b.relight(mid + dx, floor, aft + 2);
        }
    }

    /**
     * A reactor plant: {@code cores} cores in a row along x from {@code x}, a storage bank behind them, and an
     * Engineering console, in a named room.
     */
    static void plant(ShipworksBuild b, ComponentGrade grade, String plant, int floor, int x, int z, int cores) {
        b.room(plant, floor, x - 2, x + 2 * cores + 1, z - 3, z + 3);
        for (int i = 0; i < cores; i++) {
            b.generator(v(PowerTypes.REACTOR_CORE_BLOCK, grade), plant, x + 2 * i, floor, z);
            b.equip(v(PowerTypes.STORAGE_BLOCK, grade), null, x + 2 * i, floor, z - 2, "storage (" + plant + ")");
        }
        b.equip(ScenarioHulls.ENGINEERING_CONSOLE, BlockFacing.NORTH, x, floor, z + 2, "console (" + plant + ")");
    }

    /**
     * A transporter room on {@code floor} centred at {@code (x, z)}: four pads in a square with their emitters three
     * above them, the core and two pattern buffers along one wall, the console and the projector table facing the
     * pads. All within the core's binding reach.
     */
    static void transporterRoom(ShipworksBuild b, ComponentGrade grade, int floor, int x, int z) {
        b.room("transporter room", floor, x - 4, x + 4, z - 4, z + 4);
        int[][] pads = {{-1, -1}, {1, -1}, {-1, 1}, {1, 1}};
        for (int[] p : pads) {
            BlockCell pad = new BlockCell(x + p[0], floor, z + p[1]);
            b.ship.clear(pad);
            b.fit(pad, TransporterTypes.PAD_BLOCK, null, "transporter pad", false);
            BlockCell emitter = new BlockCell(x + p[0], floor + 4, z + p[1]);
            b.ship.clear(emitter);
            b.fit(emitter, TransporterTypes.EMITTER_BLOCK, BlockFacing.DOWN, "transporter emitter", false);
        }
        b.equip(v(TransporterTypes.CORE_BLOCK, grade), BlockFacing.EAST, x - 4, floor, z - 2, "transporter core");
        b.equip(v(TransporterTypes.BUFFER_BLOCK, grade), BlockFacing.EAST, x - 4, floor, z, "pattern buffer");
        b.equip(v(TransporterTypes.BUFFER_BLOCK, grade), BlockFacing.EAST, x - 4, floor, z + 2, "pattern buffer");
        b.equip(ScenarioHulls.TRANSPORTER_CONSOLE, BlockFacing.SOUTH, x + 3, floor, z - 3, "console (transporter)");
        b.equip(v(TransporterTypes.PROJECTOR_BLOCK, grade), BlockFacing.SOUTH, x + 1, floor, z - 3, "holo projector");
        // Wall-mounted, its front looking into the room it protects: discovery needs a horizontal facing.
        b.equip(v(TransporterTypes.INHIBITOR_BLOCK, grade), BlockFacing.NORTH, x + 3, floor, z + 3,
                "transport inhibitor");
    }

    /** A hull camera on each of the six faces, at the given mid-points (ADR-0078). */
    static void cameras(ShipworksBuild b, int midX, int midY, int midZ) {
        b.mount(HullCameraTypes.HULL_CAMERA_BLOCK, BlockFacing.SOUTH, midX, midY, "hull camera");
        b.mount(HullCameraTypes.HULL_CAMERA_BLOCK, BlockFacing.NORTH, midX, midY, "hull camera");
        b.mount(HullCameraTypes.HULL_CAMERA_BLOCK, BlockFacing.UP, midX, midZ, "hull camera");
        b.mount(HullCameraTypes.HULL_CAMERA_BLOCK, BlockFacing.DOWN, midX, midZ, "hull camera");
        b.mount(HullCameraTypes.HULL_CAMERA_BLOCK, BlockFacing.EAST, midY, midZ, "hull camera");
        b.mount(HullCameraTypes.HULL_CAMERA_BLOCK, BlockFacing.WEST, midY, midZ, "hull camera");
    }

    /** Quarters furniture in a room: a bed, a locker and a table, set on the deck beside its walls. */
    static void quarters(ShipworksBuild b, int floor, int x, int z) {
        for (int[] item : new int[][] {{0, 0}, {1, 0}, {0, 2}}) {
            BlockCell cell = new BlockCell(x + item[0], floor + 1, z + item[1]);
            if (b.interior(cell.x(), cell.y(), cell.z()) && b.free(cell) && !b.clearAt(cell.x(), cell.y(), cell.z())
                    && b.at(cell.x(), cell.y(), cell.z()) == null) {
                BlockTypeId type = item[1] == 2 ? ShipworksBuild.TABLE : item[0] == 0 ? ShipworksBuild.LOCKER
                        : ShipworksBuild.PLANTER;
                b.set(cell.x(), cell.y(), cell.z(), type);
            }
        }
    }
}
