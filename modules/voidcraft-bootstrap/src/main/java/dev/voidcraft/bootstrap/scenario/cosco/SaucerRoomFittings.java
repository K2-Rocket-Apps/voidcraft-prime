package dev.voidcraft.bootstrap.scenario.cosco;

import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockRegion;

/**
 * The fittings of one of the saucer's merged rooms — a half-sector of one or two rings of rooms,
 * perhaps several decks tall — that a furniture template cannot describe: the arboretum's planters,
 * the observation lounge's seating along the windows, the computer core's columns, stellar
 * cartography's starfield, and the dressing of the plants, impulse engineering and torpedo rooms.
 *
 * <p>Every fitting stands back from the room's door side, so the way in stays clear.
 */
final class SaucerRoomFittings implements CoscoFeature {

    private final CoscoLayout layout;
    private final SaucerPlan.Merge merge;
    private final CoscoRooms.Kind kind;
    private final double innerR;
    private final double outerR;
    private final BlockRegion box;

    SaucerRoomFittings(CoscoLayout layout, SaucerPlan.Merge merge, CoscoRooms.Kind kind) {
        this.layout = layout;
        this.merge = merge;
        this.kind = kind;
        SaucerPlan plan = layout.saucer;
        this.innerR = plan.bands().get(merge.firstBand()).r0();
        this.outerR = plan.bands().get(merge.lastBand()).r1();
        this.box = plan.mergeBox(merge);
    }

    @Override
    public BlockRegion box() {
        return box;
    }

    @Override
    public Phase phase() {
        return Phase.FITTING;
    }

    private boolean member(SaucerPlan.Where w, int x, int y, int z) {
        layout.saucer.locate(x, y, z, w);
        return w.kind == SaucerPlan.Kind.ROOM && w.sector == merge.sector() && w.half == merge.half()
                && layout.saucer.mergeAt(CoscoSpec.floorOf(y), w.band, merge.sector(), merge.half()) == merge;
    }

    private static int hash(int x, int z) {
        int h = x * 73_856_093 ^ z * 19_349_663;
        return Math.floorMod(h ^ (h >>> 13), 1_000);
    }

    @Override
    public void paint(SectionCanvas c) {
        if (kind == null || !c.meets(box)) {
            return;
        }
        SaucerPlan.Where w = new SaucerPlan.Where();
        int low = merge.floors().get(0);
        int xLo = Math.max(box.min().x(), c.minX());
        int xHi = Math.min(box.max().x(), c.maxX());
        int yLo = Math.max(box.min().y(), c.minY());
        int yHi = Math.min(box.max().y(), c.maxY());
        int zLo = Math.max(box.min().z(), c.minZ());
        int zHi = Math.min(box.max().z(), c.maxZ());
        for (int x = xLo; x <= xHi; x++) {
            for (int z = zLo; z <= zHi; z++) {
                for (int y = yLo; y <= yHi; y++) {
                    if (!c.interior(x, y, z) || !c.isEmpty(x, y, z) || !member(w, x, y, z)) {
                        continue;
                    }
                    int above = y - low;
                    double r = w.r;
                    // Stand back from the door side: the rooms open inward except a ring that opens outward.
                    double fromDoor = r - innerR;
                    if (fromDoor < 3.5 || Math.abs(w.offAvenue) < SaucerPlan.AVENUE_WALL + 1.5) {
                        continue;
                    }
                    fit(c, x, y, z, above, r, w);
                }
            }
        }
    }

    private void fit(SectionCanvas c, int x, int y, int z, int above, double r, SaucerPlan.Where w) {
        int h = hash(x, z);
        switch (kind) {
            case ARBORETUM -> {
                boolean planter = Math.floorMod(x, 6) < 3 && Math.floorMod(z, 6) < 3;
                if (above == 1 && planter) {
                    c.set(x, y, z, h % 7 == 0 ? CoscoBlocks.Block.MOSS_BLOCK : CoscoBlocks.Block.GRASS_BLOCK);
                } else if (above == 2 && planter) {
                    CoscoBlocks.Block[] plants = {CoscoBlocks.Block.POPPY, CoscoBlocks.Block.DANDELION,
                        CoscoBlocks.Block.BLUE_ORCHID, CoscoBlocks.Block.OXEYE_DAISY,
                        CoscoBlocks.Block.FLOWERING_AZALEA, CoscoBlocks.Block.AZALEA};
                    if (h % 3 != 0) {
                        c.set(x, y, z, plants[h % plants.length]);
                    }
                } else if (above == 1 && h % 11 == 0) {
                    c.set(x, y, z, CoscoBlocks.Block.MOSS_CARPET);
                }
            }
            case OBSERVATION_LOUNGE -> {
                double fromRim = outerR - r;
                if (above == 1 && fromRim > 3.0 && fromRim <= 4.0 && h % 5 != 0) {
                    c.set(x, y, z, CoscoBlocks.Block.BIRCH_STAIRS, facingAway(x, z));
                } else if (above == 1 && fromRim > 5.0 && fromRim <= 6.0 && h % 4 == 0) {
                    c.set(x, y, z, CoscoBlocks.Block.QUARTZ_SLAB);
                } else if (above == 1 && fromRim > 8.0 && fromRim <= 9.0 && h % 9 == 0) {
                    c.set(x, y, z, CoscoBlocks.Block.POTTED_AZALEA);
                } else if (above == 1 && fromRim > 4.0 && fromRim <= 8.0) {
                    c.set(x, y, z, CoscoBlocks.Block.CYAN_CARPET);
                }
            }
            case COMPUTER_CORE -> {
                boolean column = Math.floorMod(x, 4) == 1 && Math.floorMod(z, 4) == 1;
                if (column && above >= 1) {
                    int level = CoscoSpec.levelOf(y);
                    c.set(x, y, z, level == 2 ? CoscoBlocks.Block.LIGHT_STRIP : CoscoBlocks.Block.GRATE);
                }
            }
            case STELLAR_CARTOGRAPHY -> {
                if (above >= 6 && h % 37 == 0) {
                    c.set(x, y, z, h % 2 == 0 ? CoscoBlocks.Block.SEA_LANTERN : CoscoBlocks.Block.SHROOMLIGHT);
                } else if (above == 1 && h % 29 == 0) {
                    c.set(x, y, z, CoscoBlocks.Block.LECTERN, facingAway(x, z));
                }
            }
            case REACTOR_PLANT, IMPULSE_ENGINEERING -> {
                if (above == 4 && Math.floorMod(x + z, 5) == 0) {
                    c.set(x, y, z, CoscoBlocks.Block.STRUCTURAL_RIB);
                } else if (above == 1 && (outerR - r) < 2.0 && h % 3 == 0) {
                    c.set(x, y, z, CoscoBlocks.Block.SMITHING_TABLE);
                }
            }
            case TORPEDO_ROOM -> {
                if (above == 1 && (outerR - r) > 4.0 && (outerR - r) <= 5.0) {
                    c.set(x, y, z, CoscoBlocks.Block.IRON_BLOCK);
                } else if (above == 2 && (outerR - r) > 4.0 && (outerR - r) <= 5.0 && h % 2 == 0) {
                    c.set(x, y, z, CoscoBlocks.Block.BARREL);
                }
            }
            default -> {
                // Other merged rooms are furnished from templates.
            }
        }
    }

    /** A seat's facing that puts its back to the saucer's centre, so it looks out to the rim. */
    private BlockFacing facingAway(int x, int z) {
        CoscoShape.Saucer s = layout.shape().saucer();
        double dx = x + 0.5 - s.cx();
        double dz = z + 0.5 - s.cz();
        // A stair's back is its facing side; the sitter faces the other way, toward the rim.
        return LayoutFit.axisToward(-dx, -dz);
    }
}
