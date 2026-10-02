package dev.voidcraft.bootstrap.scenario.cosco;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;

/**
 * The warp core's shaft: a six-by-six column on the centreline of main engineering that rises through
 * every deck of the secondary hull, where the systems pass stacks the reactor cores.
 *
 * <p>Its inner four-by-four is kept clear on every level of every deck it passes and reserved; its
 * outer ring is a glass housing. Inside main engineering the hall stands open round it. On every other
 * deck a maintenance corridor three wide rings the shaft — the corridor behind the core the brief asks
 * for — and the spine corridor runs straight through that ring, so no deck loses its way fore and aft.
 * The ring takes the spine side of the rooms beside it, so each of those rooms opens onto the ring
 * where its spine doorway would have been.
 */
final class WarpCore implements CoscoFeature {

    static final int SHAFT_LO = -3;
    static final int SHAFT_HI = 2;
    static final int RING = 3;

    private final BoxRoom hall;
    private final boolean compact;
    private final SecondaryPlan plan;
    private final int zc;
    private final int lowFloor;
    private final int highFloor;
    private final BlockRegion box;

    WarpCore(CoscoLayout layout, BoxRoom hall, int zc) {
        this.hall = hall;
        this.compact = layout.shape().tuning().compactPlan();
        this.plan = layout.secondary;
        this.zc = zc;
        int low = -1;
        int high = -1;
        for (int floor = CoscoSpec.FLOOR_PHASE; floor <= 120; floor += CoscoSpec.DECK_PITCH) {
            boolean ok = true;
            for (int x = SHAFT_LO + 1; x <= SHAFT_HI - 1 && ok; x++) {
                for (int z = zc + SHAFT_LO + 1; z <= zc + SHAFT_HI - 1 && ok; z++) {
                    for (int level = 1; level <= CoscoSpec.DECK_AIR && ok; level++) {
                        ok = layout.interiorAt(x, floor + level, z)
                                && layout.shape().regionOf(x, floor + level, z) == CoscoShape.Region.SECONDARY;
                    }
                }
            }
            if (ok) {
                if (low < 0) {
                    low = floor;
                }
                high = floor;
            } else if (low >= 0) {
                break;
            }
        }
        if (low < 0) {
            throw new IllegalStateException("no decks for the warp core at z " + zc);
        }
        if (layout.shape().tuning().compactPlan()) {
            // A short hull's core stands in her hall, its decks and no others: the decks over the roof are rooms
            // of the frames either side.
            low = Math.max(low, hall.lowFloor());
            high = Math.min(high, hall.highFloor());
        }
        this.lowFloor = low;
        this.highFloor = high;
        this.box = BlockRegion.between(new BlockCell(SHAFT_LO - RING - 1, lowFloor, zc + SHAFT_LO - RING - 1),
                new BlockCell(SHAFT_HI + RING + 1, highFloor + CoscoSpec.DECK_AIR, zc + SHAFT_HI + RING + 1));
    }

    int lowFloor() {
        return lowFloor;
    }

    int highFloor() {
        return highFloor;
    }

    boolean inShaft(int x, int z) {
        return x >= SHAFT_LO && x <= SHAFT_HI && z >= zc + SHAFT_LO && z <= zc + SHAFT_HI;
    }

    boolean inShaftRing(int x, int z) {
        return x >= SHAFT_LO - RING && x <= SHAFT_HI + RING && z >= zc + SHAFT_LO - RING && z <= zc + SHAFT_HI + RING;
    }

    boolean inCore(int x, int z) {
        return x > SHAFT_LO && x < SHAFT_HI && z > zc + SHAFT_LO && z < zc + SHAFT_HI;
    }

    /** Reserves the core's column on every level it passes. */
    void reserve(LayoutFit fit) {
        // A short hull's hall roof is a zone boundary: the top row of air under it is a bulkhead, not shaft.
        int top = highFloor + CoscoSpec.DECK_AIR - (compact ? 1 : 0);
        for (int y = lowFloor + 1; y <= top; y++) {
            for (int x = SHAFT_LO + 1; x <= SHAFT_HI - 1; x++) {
                for (int z = zc + SHAFT_LO + 1; z <= zc + SHAFT_HI - 1; z++) {
                    fit.reserve(CoscoLayout.ReservationKind.WARP_CORE, "Warp core", new BlockCell(x, y, z), null, null,
                            "Main Engineering");
                }
            }
        }
    }

    @Override
    public BlockRegion box() {
        return box;
    }

    @Override
    public Phase phase() {
        return Phase.STRUCTURE;
    }

    @Override
    public void paint(SectionCanvas c) {
        if (!c.meets(box)) {
            return;
        }
        int xLo = Math.max(box.min().x(), c.minX());
        int xHi = Math.min(box.max().x(), c.maxX());
        int yLo = Math.max(box.min().y(), c.minY());
        int yHi = Math.min(box.max().y(), c.maxY());
        int zLo = Math.max(box.min().z(), c.minZ());
        int zHi = Math.min(box.max().z(), c.maxZ());
        for (int x = xLo; x <= xHi; x++) {
            for (int y = yLo; y <= yHi; y++) {
                int floor = CoscoSpec.floorOf(y);
                int level = CoscoSpec.levelOf(y);
                for (int z = zLo; z <= zHi; z++) {
                    if (!c.interior(x, y, z)) {
                        continue;
                    }
                    boolean inHall = hall.contains(x, y, z) && floor >= hall.lowFloor() && floor <= hall.highFloor();
                    if (inCore(x, z)) {
                        if (level == 0 && floor == lowFloor) {
                            c.set(x, y, z, CoscoBlocks.Block.CATWALK);
                        } else {
                            c.clear(x, y, z);
                        }
                    } else if (inShaft(x, z)) {
                        c.set(x, y, z, level == 0 ? CoscoBlocks.Block.STRUCTURAL_RIB
                                : CoscoBlocks.Block.LIGHT_BLUE_GLASS);
                    } else if (!inHall) {
                        paintRing(c, x, y, z, level);
                    }
                }
            }
        }
    }

    private void paintRing(SectionCanvas c, int x, int y, int z, int level) {
        boolean outerX = x == SHAFT_LO - RING - 1 || x == SHAFT_HI + RING + 1;
        boolean outerZ = z == zc + SHAFT_LO - RING - 1 || z == zc + SHAFT_HI + RING + 1;
        if (level == 0) {
            c.set(x, y, z, outerX || outerZ ? CoscoBlocks.Block.CATWALK : CoscoBlocks.Block.GRATE);
            return;
        }
        boolean spine = x >= SecondaryPlan.SPINE_LO && x <= SecondaryPlan.SPINE_HI;
        if (outerX && !outerZ && level <= 3 && roomDoorRow(x, y, z)) {
            c.clear(x, y, z);
        } else if (outerX || (outerZ && !spine)) {
            c.set(x, y, z, CoscoBlocks.Block.WALL_PANEL);
        } else {
            c.clear(x, y, z);
        }
    }

    /** Whether a cell of the ring's side wall is on the spine doorway rows of the room beyond it. */
    private boolean roomDoorRow(int x, int y, int z) {
        SecondaryPlan.Where w = new SecondaryPlan.Where();
        plan.locate(x, y, z, w);
        if (w.kind != SecondaryPlan.Kind.ROOM || w.column >= 2) {
            return false;
        }
        return plan.doorRow(w.zone, w.roomIndex, CoscoSpec.floorOf(y), z);
    }
}
