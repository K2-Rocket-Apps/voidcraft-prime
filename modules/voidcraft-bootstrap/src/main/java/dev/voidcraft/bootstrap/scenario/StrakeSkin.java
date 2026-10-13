package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.space.BlockCell;
import java.util.Map;
import java.util.TreeMap;

/**
 * The USS Strake's plating: which ordinary hull block fills every cell of her envelope that is not
 * interior air, and the livery painted on it.
 *
 * <p>Her hull is three materials with one meaning each. {@code hull_marking_light} is flat
 * off-white paint on the upper surfaces, so her topsides read as clean sweeps of white rather than
 * a grid of panels. {@code hull_plating} is the grey of her flanks and nacelles, and {@code
 * belt_armor} the darker gunmetal of her belly, her leading edges and her nose, with the {@code
 * hull_marking} near-black paint for the trim lines that break up a long flat surface. All of them
 * are ordinary hull blocks of one damage profile or heavier: the livery changes nothing about how
 * she takes a hit that the old all-grey plating did not already do, and the armour belts sit where
 * her old armour rows did, behind the skin of her flanks and keel.
 */
final class StrakeSkin {

    static final BlockTypeId PAINT = new BlockTypeId("voidcraft", "hull_marking_light");
    static final BlockTypeId TRIM = new BlockTypeId("voidcraft", "hull_marking");
    static final BlockTypeId PLATING = ScenarioHulls.PLATING;
    static final BlockTypeId PLATE = new BlockTypeId("voidcraft", "hull_plate");
    static final BlockTypeId ARMOUR = ScenarioHulls.BELT_ARMOR;
    static final BlockTypeId RIB = ScenarioHulls.STRUCTURAL_RIB;
    static final BlockTypeId GLOW = ScenarioHulls.LIGHT_STRIP;
    /** The white-cyan lamp of her corridors and nacelle strips: a vanilla block, as the Endeavour's collectors are. */
    static final BlockTypeId LAMP = new BlockTypeId("minecraft", "sea_lantern");
    static final BlockTypeId WINDOW = AtmosphereTypes.VIEWPORT_PANEL;

    private static final int EAST = 1;
    private static final int WEST = 2;
    private static final int UP = 4;
    private static final int DOWN = 8;
    private static final int FORE = 16;
    private static final int AFT = 32;

    private final StrakeVolume volume;

    StrakeSkin(StrakeVolume volume) {
        this.volume = volume;
    }

    /**
     * Plates every non-interior cell of her envelope.
     *
     * @param ship the blueprint to fill
     */
    void plate(Blueprint ship) {
        Map<BlockCell, BlockTypeId> cells = new TreeMap<>(StrakeSkin::order);
        for (BlockCell cell : volume.solid()) {
            if (!volume.interior(cell)) {
                cells.put(cell, material(cell));
            }
        }
        cells.forEach(ship::set);
    }

    private static int order(BlockCell a, BlockCell b) {
        int c = Integer.compare(a.z(), b.z());
        if (c == 0) {
            c = Integer.compare(a.y(), b.y());
        }
        return c == 0 ? Integer.compare(a.x(), b.x()) : c;
    }

    BlockTypeId material(BlockCell cell) {
        StrakeShape.Part part = volume.part(cell);
        int exposed = volume.exposure(cell);
        if (exposed == 0) {
            return core(cell, part);
        }
        boolean pressureHull = part == StrakeShape.Part.HULL || part == StrakeShape.Part.BLISTER;
        if ((exposed & (EAST | WEST | UP | DOWN)) == 0 && pressureHull && volume.inward(cell) != 0) {
            return core(cell, part);
        }
        return switch (part) {
            case HULL, BLISTER -> volume.depth(cell) > 1 ? liner(cell, exposed) : hullSkin(cell, part, exposed);
            case WING -> wingSkin(cell, exposed);
            case NACELLE -> nacelleSkin(cell, exposed);
            case FIN -> finSkin(cell, exposed);
        };
    }

    private BlockTypeId core(BlockCell cell, StrakeShape.Part part) {
        if (part == StrakeShape.Part.HULL || part == StrakeShape.Part.BLISTER) {
            int inward = volume.inward(cell);
            if (inward != 0 && cell.z() <= StrakeHull.SCREEN_Z && cell.y() >= 2) {
                // A wall, deckhead or bulkhead seen from inside: white above the wainscot, grey below it.
                if ((inward & DOWN) != 0) {
                    return PAINT;
                }
                return cell.y() >= 4 ? PAINT : PLATING;
            }
            if (volume.depth(cell) == 2 || cell.y() <= 1) {
                return cell.y() <= 1 ? ARMOUR : PLATING;
            }
            return cell.z() > StrakeHull.SCREEN_Z ? ARMOUR : PLATE;
        }
        return PLATING;
    }

    /** A hull cell that is under the skin but still sees open space: a wing or fin cut across it. */
    private BlockTypeId liner(BlockCell cell, int exposed) {
        return (exposed & DOWN) != 0 ? ARMOUR : PLATING;
    }

    private BlockTypeId hullSkin(BlockCell cell, StrakeShape.Part part, int exposed) {
        int x = cell.x();
        int y = cell.y();
        int z = cell.z();
        int ax = Math.abs(x);
        if ((exposed & DOWN) != 0) {
            return ax <= 1 || Math.floorMod(z, 12) == 0 ? ARMOUR : PLATING;
        }
        if ((exposed & (FORE | AFT)) != 0 && (exposed & (UP | EAST | WEST)) == 0) {
            return ARMOUR;
        }
        if ((exposed & UP) != 0) {
            return upperHull(x, y, z, ax, part);
        }
        // A flank: grey below the waterline stripe, white above it.
        if (y == 3 && z <= StrakeHull.SCREEN_Z) {
            return TRIM;
        }
        return y > 3 ? PAINT : PLATING;
    }

    private BlockTypeId upperHull(int x, int y, int z, int ax, StrakeShape.Part part) {
        if (part == StrakeShape.Part.BLISTER && y >= 10 && ax <= 1) {
            return PLATING;
        }
        if (ax <= 1 && z >= -34 && z <= 12) {
            return PLATING;
        }
        if (Math.floorMod(z, 10) == 0 && ax >= 2) {
            return PLATING;
        }
        if (ax == 4 && z >= -36 && z <= 14) {
            return TRIM;
        }
        return PAINT;
    }

    private BlockTypeId wingSkin(BlockCell cell, int exposed) {
        int z = cell.z();
        int ax = Math.abs(cell.x());
        if ((exposed & FORE) != 0 && (exposed & (UP | DOWN)) == 0) {
            return ARMOUR;
        }
        if ((exposed & DOWN) != 0) {
            return PLATING;
        }
        if ((exposed & AFT) != 0 && (exposed & UP) == 0) {
            return PLATING;
        }
        if (ax == 15 && z > -38) {
            return TRIM;
        }
        return PAINT;
    }

    private BlockTypeId nacelleSkin(BlockCell cell, int exposed) {
        int z = cell.z();
        int ax = Math.abs(cell.x());
        double dx = ax - StrakeShape.NACELLE_X;
        double dy = cell.y() - StrakeShape.NACELLE_Y;
        if (z >= 9) {
            return LAMP;
        }
        // The warp strip: a lit line down the outboard flank, with a darker plate either side of it.
        if (dx >= 1.5 && Math.abs(dy) <= 0.5 && z >= -38 && z <= 4) {
            return LAMP;
        }
        if (dx >= 1.0 && Math.abs(dy) <= 1.5 && z >= -38 && z <= 4) {
            return ARMOUR;
        }
        if ((exposed & UP) != 0 && dy >= 1.5 && z > -36) {
            return PAINT;
        }
        if ((exposed & DOWN) != 0) {
            return ARMOUR;
        }
        return z < -40 ? ARMOUR : PLATING;
    }

    private BlockTypeId finSkin(BlockCell cell, int exposed) {
        if ((exposed & (FORE | AFT)) != 0 && (exposed & (EAST | WEST | UP)) == 0) {
            return ARMOUR;
        }
        return Math.floorMod(cell.z(), 6) == 0 ? PLATING : PAINT;
    }
}
