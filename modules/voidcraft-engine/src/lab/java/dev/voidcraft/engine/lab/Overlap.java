package dev.voidcraft.engine.lab;

import dev.voidcraft.engine.body.BodyMotion;
import dev.voidcraft.engine.body.CellDepth;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.WorldVector;

/**
 * The brute-force overlap test. It takes every block of one body, looks at every block of the other that could reach
 * it, and measures how deep the two boxes are in each other. A crushed block is the box that is left of it. It shares
 * no code with the engine.
 */
final class Overlap {

    /** Two unit cubes cannot touch when their middles are further apart than this. */
    private static final double REACH = Math.sqrt(3.0);

    /** The deepest pair, how many pairs were deeper than asked for, and where. */
    static final class Found {

        double deepest = Double.NEGATIVE_INFINITY;
        int pairs;
        String where = "";

        void add(double depth, double allowed, int[] one, int[] other) {
            if (depth > allowed) {
                pairs++;
            }
            if (depth > deepest) {
                deepest = depth;
                where = one[0] + ", " + one[1] + ", " + one[2] + " in " + other[0] + ", " + other[1] + ", " + other[2];
            }
        }
    }

    /** Says whether a pair is not to be counted, because no motion put it there. */
    interface Marked {

        boolean pair(BlockCell one, BlockCell other);
    }

    private Overlap() {
    }

    /**
     * How deep two bodies are in each other.
     *
     * @param allowed how deep a pair may be before it is counted
     */
    static Found bodies(JudgeBody one, BodyMotion oneAt, JudgeBody other, BodyMotion otherAt, double allowed,
            Marked marked) {
        JudgeBody small = one.count <= other.count ? one : other;
        JudgeBody big = small == one ? other : one;
        BodyMotion smallAt = small == one ? oneAt : otherAt;
        BodyMotion bigAt = small == one ? otherAt : oneAt;
        double[] a = Turn.matrix(smallAt.rotation());
        double[] b = Turn.matrix(bigAt.rotation());
        // From the small body's axes into the big one's: relative = transposed(b) x a, offset in the big one's axes.
        double[] r = new double[9];
        for (int row = 0; row < 3; row++) {
            for (int column = 0; column < 3; column++) {
                r[3 * row + column] = b[row] * a[column] + b[3 + row] * a[3 + column] + b[6 + row] * a[6 + column];
            }
        }
        WorldVector gap = smallAt.pivot().minus(bigAt.pivot());
        double ox = b[0] * gap.x() + b[3] * gap.y() + b[6] * gap.z();
        double oy = b[1] * gap.x() + b[4] * gap.y() + b[7] * gap.z();
        double oz = b[2] * gap.x() + b[5] * gap.y() + b[8] * gap.z();
        Found found = new Found();
        Box smallBox = new Box();
        Box bigBox = new Box();
        for (int y = small.y0; y < small.y0 + small.ny; y++) {
            for (int z = small.z0; z < small.z0 + small.nz; z++) {
                // The row of cells along x is a line in the big body: only the part inside her box is looked at.
                double sx = ox + r[1] * (y + 0.5) + r[2] * (z + 0.5);
                double sy = oy + r[4] * (y + 0.5) + r[5] * (z + 0.5);
                double sz = oz + r[7] * (y + 0.5) + r[8] * (z + 0.5);
                double[] part = {small.x0 + 0.5, small.x0 + small.nx - 0.5};
                if (!cut(part, sx, r[0], big.x0 - REACH, big.x0 + big.nx + REACH)
                        || !cut(part, sy, r[3], big.y0 - REACH, big.y0 + big.ny + REACH)
                        || !cut(part, sz, r[6], big.z0 - REACH, big.z0 + big.nz + REACH)) {
                    continue;
                }
                int last = (int) Math.floor(part[1]);
                for (int x = (int) Math.floor(part[0]); x <= last; x++) {
                    if (small.solid(x, y, z)) {
                        double cx = sx + r[0] * (x + 0.5);
                        double cy = sy + r[3] * (x + 0.5);
                        double cz = sz + r[6] * (x + 0.5);
                        near(found, small, new int[] {x, y, z}, cx, cy, cz, big, r, allowed, marked, smallBox, bigBox);
                    }
                }
            }
        }
        return found;
    }

    private static void near(Found found, JudgeBody small, int[] cell, double cx, double cy, double cz, JudgeBody big,
            double[] r, double allowed, Marked marked, Box smallBox, Box bigBox) {
        boolean set = false;
        for (int y = (int) Math.floor(cy) - 1; y <= (int) Math.floor(cy) + 1; y++) {
            for (int z = (int) Math.floor(cz) - 1; z <= (int) Math.floor(cz) + 1; z++) {
                for (int x = (int) Math.floor(cx) - 1; x <= (int) Math.floor(cx) + 1; x++) {
                    double dx = cx - x - 0.5;
                    double dy = cy - y - 0.5;
                    double dz = cz - z - 0.5;
                    if (dx * dx + dy * dy + dz * dz > REACH * REACH || !big.solid(x, y, z)) {
                        continue;
                    }
                    if (!set) {
                        smallBox.set(small.depths.get(new BlockCell(cell[0], cell[1], cell[2])));
                        set = true;
                    }
                    bigBox.set(big.depths.isEmpty() ? null : big.depths.get(new BlockCell(x, y, z)));
                    double depth = deep(smallBox, bigBox, dx, dy, dz, r);
                    if (depth > 0.0 && !marked.pair(new BlockCell(cell[0], cell[1], cell[2]), new BlockCell(x, y, z))) {
                        found.add(depth, allowed, cell, new int[] {x, y, z});
                    }
                }
            }
        }
    }

    /** Cuts a stretch of a line to where start + slope * x lies between two planes. */
    private static boolean cut(double[] part, double start, double slope, double low, double high) {
        if (Math.abs(slope) < 1e-9) {
            return start >= low && start <= high;
        }
        double a = (low - start) / slope;
        double b = (high - start) / slope;
        part[0] = Math.max(part[0], Math.min(a, b));
        part[1] = Math.min(part[1], Math.max(a, b));
        return part[0] <= part[1];
    }

    /** What is left of a unit cube: its half sizes, and where its middle is from the middle of the whole cube. */
    private static final class Box {

        final double[] half = new double[3];
        final double[] middle = new double[3];

        void set(CellDepth depth) {
            set(depth, 0.0);
        }

        /** @param doubt how much of what is told as pushed in may still be there */
        void set(CellDepth depth, double doubt) {
            for (int axis = 0; axis < 3; axis++) {
                half[axis] = 0.5;
                middle[axis] = 0.0;
            }
            if (depth != null && depth.face().isPresent()) {
                BlockFacing face = depth.face().get();
                int axis = face.stepX() != 0 ? 0 : face.stepY() != 0 ? 1 : 2;
                double gone = Math.max(0.0, depth.blocks() - doubt) / 2.0;
                half[axis] -= gone;
                middle[axis] -= gone * (face.stepX() + face.stepY() + face.stepZ());
            }
        }
    }

    /**
     * How deep two boxes are in each other: the least they would have to move apart, over the 15 directions that can
     * hold two boxes apart. Below zero when they do not touch. The middle of box a is at (dx, dy, dz) in the axes of
     * box b, before crushing, and r turns a's axes into b's.
     */
    private static double deep(Box a, Box b, double dx, double dy, double dz, double[] r) {
        double x = dx + r[0] * a.middle[0] + r[1] * a.middle[1] + r[2] * a.middle[2] - b.middle[0];
        double y = dy + r[3] * a.middle[0] + r[4] * a.middle[1] + r[5] * a.middle[2] - b.middle[1];
        double z = dz + r[6] * a.middle[0] + r[7] * a.middle[1] + r[8] * a.middle[2] - b.middle[2];
        double least = Double.POSITIVE_INFINITY;
        for (int axis = 0; axis < 3; axis++) {
            least = Math.min(least, along(a, b, x, y, z, r, axis == 0 ? 1 : 0, axis == 1 ? 1 : 0, axis == 2 ? 1 : 0));
            least = Math.min(least, along(a, b, x, y, z, r, r[axis], r[3 + axis], r[6 + axis]));
            if (least <= 0.0) {
                return least;
            }
        }
        for (int i = 0; i < 3; i++) {
            for (int j = 0; j < 3; j++) {
                double ex = r[j];
                double ey = r[3 + j];
                double ez = r[6 + j];
                double nx = i == 0 ? 0 : i == 1 ? ez : -ey;
                double ny = i == 0 ? -ez : i == 1 ? 0 : ex;
                double nz = i == 0 ? ey : i == 1 ? -ex : 0;
                double length = Math.sqrt(nx * nx + ny * ny + nz * nz);
                if (length > 1e-6) {
                    least = Math.min(least, along(a, b, x, y, z, r, nx / length, ny / length, nz / length));
                    if (least <= 0.0) {
                        return least;
                    }
                }
            }
        }
        return least;
    }

    private static double along(Box a, Box b, double x, double y, double z, double[] r, double nx, double ny,
            double nz) {
        double reach = b.half[0] * Math.abs(nx) + b.half[1] * Math.abs(ny) + b.half[2] * Math.abs(nz);
        for (int axis = 0; axis < 3; axis++) {
            reach += a.half[axis] * Math.abs(nx * r[axis] + ny * r[3 + axis] + nz * r[6 + axis]);
        }
        return reach - Math.abs(x * nx + y * ny + z * nz);
    }

    /**
     * Whether any block of a body touches the ground. A dent is told in whole quarters, so the last quarter of it may
     * not be gone yet, and counts as there.
     */
    static boolean touches(JudgeBody body, BodyMotion at, JudgeGround ground) {
        return ground(body, at, ground, 0.0, (one, other) -> false, 0.25).deepest > 0.0;
    }

    /** How deep a body is in the ground. Ground cells lie square to the region's axes. */
    static Found ground(JudgeBody body, BodyMotion at, JudgeGround ground, double allowed, Marked marked) {
        return ground(body, at, ground, allowed, marked, 0.0);
    }

    private static Found ground(JudgeBody body, BodyMotion at, JudgeGround ground, double allowed, Marked marked,
            double doubt) {
        double[] r = Turn.matrix(at.rotation());
        Found found = new Found();
        Box box = new Box();
        Box cell = new Box();
        for (int y = body.y0; y < body.y0 + body.ny; y++) {
            for (int z = body.z0; z < body.z0 + body.nz; z++) {
                for (int x = body.x0; x < body.x0 + body.nx; x++) {
                    double cy = at.pivot().y() + r[3] * (x + 0.5) + r[4] * (y + 0.5) + r[5] * (z + 0.5);
                    if (cy > ground.top() + REACH || !body.solid(x, y, z)) {
                        continue;
                    }
                    double cx = at.pivot().x() + r[0] * (x + 0.5) + r[1] * (y + 0.5) + r[2] * (z + 0.5);
                    double cz = at.pivot().z() + r[6] * (x + 0.5) + r[7] * (y + 0.5) + r[8] * (z + 0.5);
                    box.set(body.depths.get(new BlockCell(x, y, z)), doubt);
                    for (int gy = (int) Math.floor(cy) - 1; gy <= (int) Math.floor(cy) + 1; gy++) {
                        for (int gz = (int) Math.floor(cz) - 1; gz <= (int) Math.floor(cz) + 1; gz++) {
                            for (int gx = (int) Math.floor(cx) - 1; gx <= (int) Math.floor(cx) + 1; gx++) {
                                if (!ground.solid(gx, gy, gz)) {
                                    continue;
                                }
                                cell.set(ground.depth(gx, gy, gz), doubt);
                                double depth = deep(box, cell, cx - gx - 0.5, cy - gy - 0.5, cz - gz - 0.5, r);
                                if (depth > 0.0 && !marked.pair(new BlockCell(x, y, z), new BlockCell(gx, gy, gz))) {
                                    found.add(depth, allowed, new int[] {x, y, z}, new int[] {gx, gy, gz});
                                }
                            }
                        }
                    }
                }
            }
        }
        return found;
    }
}
