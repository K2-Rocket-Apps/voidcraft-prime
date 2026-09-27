package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import java.util.Objects;
import java.util.function.Predicate;

/**
 * The enemy hulls' look: industrial and cybernetic over their brick-built forms, the opposite of the
 * <i>Endeavour</i>'s smooth plating. Chunky, deliberately uneven machinery housings, exposed conduit
 * runs, heavy armour skirts, green-lit sections and weapon ports sunk into the armour.
 *
 * <p>It is dressing and nothing else. It only ever fills empty cells, so a hull's rooms, power
 * trunk, consoles, emitters and mounts are exactly where the fight put them, and every hull names
 * the cells it must never fill: its mounts' lines of fire, because a ship's own hull stops its own
 * shots, and whatever else the scenario's outcome depends on seeing. No block here is a component or
 * a conduit — the weapon ports are dispensers, the conduit runs are grating, the green light is
 * froglight and viewport panelling — so discovery, power and the station pipeline see the same ship
 * they saw before.
 */
final class IndustrialDressing {

    /** Heavy armour plate, dark with a cross brace. */
    static final BlockTypeId ARMOUR = ScenarioHulls.BELT_ARMOR;
    /** Dark structural panelling. */
    static final BlockTypeId PANEL = ScenarioHulls.STRUCTURAL_RIB;
    /** Open grating: vents, and the exposed runs that read as conduit. */
    static final BlockTypeId VENT = new BlockTypeId("voidcraft", "grate");
    /** Black casing for the machinery blocks. */
    static final BlockTypeId CASING = new BlockTypeId("minecraft", "black_concrete");
    /** Open lattice for masts and exposed framing. */
    static final BlockTypeId LATTICE = new BlockTypeId("minecraft", "iron_bars");
    /** The green glow of a working section. */
    static final BlockTypeId GLOW = new BlockTypeId("minecraft", "verdant_froglight");
    /** A lit green node at a mast head or a junction. */
    static final BlockTypeId NODE = new BlockTypeId("minecraft", "emerald_block");
    /** A green-lit window band. */
    static final BlockTypeId WINDOW = AtmosphereTypes.VIEWPORT_PANEL;
    /** A weapon port sunk into the armour: a dispenser, which fires nothing here. */
    static final BlockTypeId PORT = new BlockTypeId("minecraft", "dispenser");

    private final Blueprint ship;
    private final Predicate<BlockCell> keepClear;

    /**
     * @param ship the hull to dress
     * @param keepClear the cells the dressing must never fill
     */
    IndustrialDressing(Blueprint ship, Predicate<BlockCell> keepClear) {
        this.ship = Objects.requireNonNull(ship, "ship");
        this.keepClear = Objects.requireNonNull(keepClear, "keepClear");
    }

    /** Places a block in an empty cell the hull does not need clear; otherwise does nothing. */
    void put(BlockCell cell, BlockTypeId type) {
        if (fillable(cell)) {
            ship.set(cell, type);
        }
    }

    /** Places a block pointing one way, under the same rule as {@link #put(BlockCell, BlockTypeId)}. */
    void put(BlockCell cell, BlockTypeId type, BlockFacing facing) {
        if (fillable(cell)) {
            ship.set(cell, type, facing);
        }
    }

    /** Fills every empty, fillable cell of a box. */
    void box(BlockCell from, BlockCell to, BlockTypeId type) {
        for (int x = Math.min(from.x(), to.x()); x <= Math.max(from.x(), to.x()); x++) {
            for (int y = Math.min(from.y(), to.y()); y <= Math.max(from.y(), to.y()); y++) {
                for (int z = Math.min(from.z(), to.z()); z <= Math.max(from.z(), to.z()); z++) {
                    put(new BlockCell(x, y, z), type);
                }
            }
        }
    }

    /**
     * A machinery housing: a black casing whose top is grating and whose corners are panelled, with
     * a green glow set into the middle of its top.
     */
    void housing(BlockCell from, BlockCell to) {
        int x0 = Math.min(from.x(), to.x());
        int x1 = Math.max(from.x(), to.x());
        int y0 = Math.min(from.y(), to.y());
        int y1 = Math.max(from.y(), to.y());
        int z0 = Math.min(from.z(), to.z());
        int z1 = Math.max(from.z(), to.z());
        for (int x = x0; x <= x1; x++) {
            for (int y = y0; y <= y1; y++) {
                for (int z = z0; z <= z1; z++) {
                    boolean corner = (x == x0 || x == x1) && (z == z0 || z == z1);
                    put(new BlockCell(x, y, z), y == y1 && !corner ? VENT : corner ? PANEL : CASING);
                }
            }
        }
        put(new BlockCell((x0 + x1) / 2, y1 + 1, (z0 + z1) / 2), GLOW);
    }

    /** A lattice mast rising from a cell, with a green node at its head. */
    void mast(BlockCell base, int height) {
        for (int step = 0; step < height; step++) {
            put(new BlockCell(base.x(), base.y() + step, base.z()), LATTICE);
        }
        put(new BlockCell(base.x(), base.y() + height, base.z()), NODE);
    }

    /** An exposed conduit run of grating from one cell to another along one axis, lit at each end. */
    void run(BlockCell from, BlockCell to) {
        put(from, GLOW);
        put(to, GLOW);
        box(from, to, VENT);
    }

    /** A weapon port facing out of the hull. */
    void port(BlockCell cell, BlockFacing out) {
        put(cell, PORT, out);
    }

    /**
     * Re-skins a face of plain plating as a dark panel grid with grated seams and green-lit panels.
     *
     * <p>Only plain hull plating is touched, and only for other Voidcraft hull blocks, which every
     * engine this runs on weighs the same as plating — so a re-skin changes how a face looks without
     * moving the hull's centre of mass, which matters on a ship whose weakest point is laid on it.
     * No fitting, conduit, window or console is ever replaced.
     *
     * @param from one corner of the face
     * @param to the other; the face may be several cells thick, and every plating cell in it is re-skinned
     */
    void reskin(BlockCell from, BlockCell to) {
        for (int x = Math.min(from.x(), to.x()); x <= Math.max(from.x(), to.x()); x++) {
            for (int y = Math.min(from.y(), to.y()); y <= Math.max(from.y(), to.y()); y++) {
                for (int z = Math.min(from.z(), to.z()); z <= Math.max(from.z(), to.z()); z++) {
                    BlockCell cell = new BlockCell(x, y, z);
                    Blueprint.Placement placement = ship.blocks().get(cell);
                    if (placement != null && placement.type().equals(ScenarioHulls.PLATING) && !keepClear.test(cell)) {
                        ship.set(cell, skin(x, y, z));
                    }
                }
            }
        }
    }

    /** The grid a re-skinned face wears: panels, grated seams every few cells, green panels scattered through. */
    static BlockTypeId skin(int x, int y, int z) {
        if (Math.floorMod(3 * x + 5 * y + 7 * z, 13) == 0) {
            return WINDOW;
        }
        return Math.floorMod(x + y, 4) == 0 || Math.floorMod(z + y, 5) == 0 ? VENT : PANEL;
    }

    private boolean fillable(BlockCell cell) {
        return !ship.blocks().containsKey(cell) && !keepClear.test(cell);
    }
}
