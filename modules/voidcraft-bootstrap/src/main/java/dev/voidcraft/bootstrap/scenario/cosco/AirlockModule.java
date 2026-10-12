package dev.voidcraft.bootstrap.scenario.cosco;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockRegion;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * One of the Cosco's airlocks: the Endeavour's airlock ({@code EndeavourHull}), cell for cell, set
 * into a vertical stretch of her hull and turned to face out of it.
 *
 * <p>The module is laid out in its own frame: {@code u} outward through the outer door ({@code u = 0}
 * is the hull face), {@code v} along the hull (the lock is {@code v = 0..1}), {@code w} up from the
 * deck ({@code w = 0} is the lock's deck, level with the corridor's floor). Exactly as on the
 * Endeavour:
 *
 * <ul>
 *   <li>a two-by-two lock, two high ({@code u = −2..−1, v = 0..1, w = 1..2}), walled fore and aft, with
 *       its own deckhead at {@code w = 3};
 *   <li>an outer pressure door ({@code u = 0}) and an inner one ({@code u = −3}), each two leaves tall
 *       at {@code v = 0};
 *   <li>the controller in the lock's deck ({@code u = −2, v = 1}), plating beside it;
 *   <li>conduit under both doors and across the lock's deck, up a column in the lock's inner corner
 *       ({@code u = −3, v = 2}), and — Issue #268's fix — a run across the deckhead over both doors,
 *       because a pressure door is fed only by a conduit it touches and never relays power to the leaf
 *       above it: with conduit only underfoot the upper leaves stayed shut and left a one-block gap no
 *       player could walk through;
 *   <li>dark jambs either side of the outer door, lights over them and a lit lintel outside;
 *   <li>and, where the Endeavour has boarding steps down to her pad, a three-by-three boarding pad at
 *       deck level outside the outer door, since her locks are high on a hull that stands on pylons.
 * </ul>
 *
 * <p>The conduit here is the lock's own feed: the systems pass ({@link CoscoSystems}) joins it to her
 * grid. It is placed with the lock because a lock is only walkable when both leaves of both doors can
 * open, and that is decided by which faces touch conduit.
 */
public final class AirlockModule implements CoscoFeature {

    private final String name;
    private final BlockCell anchor;
    private final BlockFacing out;
    private final BlockFacing along;
    private final int zone;
    private final BlockRegion box;

    /**
     * An airlock.
     *
     * @param name what the plan calls it
     * @param anchor the outer door's lower leaf's deck cell: {@code u = 0, v = 0, w = 0}
     * @param out the way out through the outer door
     * @param along the way {@code v} runs, perpendicular to {@code out}
     * @param zone the pressure zone its inner door opens into
     */
    AirlockModule(String name, BlockCell anchor, BlockFacing out, BlockFacing along, int zone) {
        this.name = Objects.requireNonNull(name, "name");
        this.anchor = Objects.requireNonNull(anchor, "anchor");
        this.out = Objects.requireNonNull(out, "out");
        this.along = Objects.requireNonNull(along, "along");
        this.zone = zone;
        if (out.stepY() != 0 || along.stepY() != 0 || out.stepX() * along.stepX() + out.stepZ() * along.stepZ() != 0) {
            throw new IllegalArgumentException(name + ": out " + out + " and along " + along);
        }
        this.box = BlockRegion.between(at(-3, -1, 0), at(3, 2, 4));
    }

    /** @return what the plan calls it */
    public String name() {
        return name;
    }

    /** @return the way out through its outer door */
    public BlockFacing out() {
        return out;
    }

    /** @return the zone its inner door opens into */
    public int zone() {
        return zone;
    }

    /**
     * A cell of the module's frame in hull coordinates.
     *
     * @param u outward
     * @param v along the hull
     * @param w up from the deck
     * @return the cell
     */
    BlockCell at(int u, int v, int w) {
        return new BlockCell(anchor.x() + u * out.stepX() + v * along.stepX(), anchor.y() + w,
                anchor.z() + u * out.stepZ() + v * along.stepZ());
    }

    /** @return the outer door's two leaves, lower first */
    public List<BlockCell> outerDoor() {
        return List.of(at(0, 0, 1), at(0, 0, 2));
    }

    /** @return the inner door's two leaves, lower first */
    public List<BlockCell> innerDoor() {
        return List.of(at(-3, 0, 1), at(-3, 0, 2));
    }

    /** @return the controller */
    public BlockCell controller() {
        return at(-2, 1, 0);
    }

    /** @return the lock's air: two by two, two high */
    public List<BlockCell> lock() {
        List<BlockCell> cells = new ArrayList<>();
        for (int u = -2; u <= -1; u++) {
            for (int v = 0; v <= 1; v++) {
                for (int w = 1; w <= 2; w++) {
                    cells.add(at(u, v, w));
                }
            }
        }
        return cells;
    }

    /** @return the lock's conduit: under the doors and across its deck, up its inner corner, over both doors */
    public List<BlockCell> feed() {
        return List.of(at(0, 0, 0), at(-1, 0, 0), at(-2, 0, 0), at(-3, 0, 0), at(-3, 1, 0), at(-3, 2, 0),
                at(-3, 2, 1), at(-3, 2, 2), at(-3, 2, 3), at(0, 0, 3), at(-1, 0, 3), at(-2, 0, 3), at(-3, 0, 3),
                at(-3, 1, 3));
    }

    /** @return the top of the lock's conduit column, where its feed turns in over the doors */
    public BlockCell busTie() {
        return at(-3, 2, 3);
    }

    /** @return where a player stands on the boarding pad, facing the outer door */
    public BlockCell padStanding() {
        return at(2, 0, 1);
    }

    /**
     * Where a hull-relative point stands in this lock's own frame: {@code u} outward from the middle of
     * the outer door's leaves, {@code v} along the hull from the middle of the lock's first column, and
     * {@code w} up from the top of the lock's deck — so the feet of someone standing in the lock, on
     * the boarding pad or at the inner threshold are at {@code w = 0}, and a cell's {@code (u, v)} is
     * its centre.
     *
     * @param x hull-relative x
     * @param y hull-relative y
     * @param z hull-relative z
     * @return {@code {u, v, w}}
     */
    public double[] frameOf(double x, double y, double z) {
        double dx = x - (anchor.x() + 0.5);
        double dz = z - (anchor.z() + 0.5);
        return new double[] {dx * out.stepX() + dz * out.stepZ(), dx * along.stepX() + dz * along.stepZ(),
            y - (anchor.y() + 1.0)};
    }

    /** @return the pad's cells */
    public List<BlockCell> pad() {
        List<BlockCell> cells = new ArrayList<>();
        for (int u = 1; u <= 3; u++) {
            for (int v = -1; v <= 1; v++) {
                cells.add(at(u, v, 0));
            }
        }
        return cells;
    }

    /** @return the corridor cell just inside the inner door, where a player stands to use it */
    public BlockCell innerThreshold() {
        return at(-4, 0, 1);
    }

    @Override
    public BlockRegion box() {
        return box;
    }

    @Override
    public Phase phase() {
        return Phase.HULL;
    }

    @Override
    public void paint(SectionCanvas c) {
        if (!c.meets(box)) {
            return;
        }
        for (int u = -3; u <= 3; u++) {
            for (int v = -1; v <= 2; v++) {
                for (int w = 0; w <= 4; w++) {
                    BlockCell cell = at(u, v, w);
                    if (!c.contains(cell.x(), cell.y(), cell.z())) {
                        continue;
                    }
                    CoscoBlocks.Block block = blockAt(u, v, w);
                    if (u == 1 && block == null && (v == 0 || v == 1) && (w == 1 || w == 2)
                            && c.get(cell.x(), cell.y(), cell.z()) != null) {
                        // A skin one block thick in front of the outer door (a flank whose curve rounds to a lip on
                        // some lengths): the lock cuts through it, so the door opens onto the pad.
                        c.clear(cell.x(), cell.y(), cell.z());
                        c.mark(cell.x(), cell.y(), cell.z(), SectionCanvas.MARK_EXEMPT);
                        continue;
                    }
                    if (u >= 1 && block == null) {
                        continue;
                    }
                    c.set(cell.x(), cell.y(), cell.z(), block);
                    c.mark(cell.x(), cell.y(), cell.z(), SectionCanvas.MARK_EXEMPT);
                }
            }
        }
    }

    /** The module's block at a frame cell, or null for air (inside) or untouched (outside). */
    CoscoBlocks.Block blockAt(int u, int v, int w) {
        if (u >= 1) {
            if (w == 0 && u <= 3 && v >= -1 && v <= 1) {
                return CoscoBlocks.Block.HULL_PLATE;
            }
            if (u == 1 && v == 0 && w == 4) {
                return CoscoBlocks.Block.LIGHT_STRIP;
            }
            return null;
        }
        boolean feed = feed().contains(at(u, v, w));
        if (feed) {
            return CoscoBlocks.Block.CONDUIT;
        }
        if (w == 0) {
            if (u == -2 && v == 1) {
                return CoscoBlocks.Block.AIRLOCK_CONTROLLER;
            }
            return CoscoBlocks.Block.HULL_PLATE;
        }
        if (w == 1 || w == 2) {
            if (v == 0 && (u == 0 || u == -3)) {
                return CoscoBlocks.Block.PRESSURE_DOOR;
            }
            if ((u == -1 || u == -2) && (v == 0 || v == 1)) {
                return null;
            }
            if (u == 0) {
                return CoscoBlocks.Block.HULL_PLATE;
            }
            return CoscoBlocks.Block.WALL_PANEL;
        }
        if (w == 4 && u == 0 && (v == -1 || v == 1)) {
            return CoscoBlocks.Block.LIGHT_STRIP;
        }
        return u == 0 ? CoscoBlocks.Block.HULL_PLATE : CoscoBlocks.Block.WALL_PANEL;
    }
}
