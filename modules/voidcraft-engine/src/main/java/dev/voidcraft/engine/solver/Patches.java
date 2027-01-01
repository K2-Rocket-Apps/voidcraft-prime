package dev.voidcraft.engine.solver;

import dev.voidcraft.engine.body.CellSection;
import dev.voidcraft.engine.body.Foot;
import dev.voidcraft.engine.body.GivenSpeed;
import dev.voidcraft.engine.rule.ContactAnswer;
import dev.voidcraft.engine.rule.PairRule;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The patches through which the bodies of a group push each other for a short time.
 *
 * <p>Of two blocks that are in each other one gives. The open faces of the other one, as far as they lie inside the
 * block that gives, are the patches: each has the way that face looks, the area that is inside, and the push of the
 * block that gives. A face that goes through a whole block that way uses up exactly the work it takes to crush it.
 */
final class Patches {

    /** A face that catches on a block by less than this, on a side where the block lies open, slides past it. */
    static final double SCRATCH = 0.02;

    /** Pressure reaching the same block through several neighbours shares the work of that one block. */
    private record Backing(Mover owner, int x, int y, int z) {
    }

    private static final class Allowance {
        double left;
        double asked;

        Allowance(double left) {
            this.left = left;
        }
    }

    /** One block that gives, and how much it has left. */
    static final class Giver {

        final Mover owner;
        final int x;
        final int y;
        final int z;
        final int row;
        final double wear;
        final int depth;
        /** Bits of the faces no other block of the same body covers. */
        final int open;
        final boolean holds;
        /** Whether it is ground that is pushed down. The same cell may be pushed from the side as well. */
        final boolean down;
        /** The landing foot that is pushed in here, as it was before this part, or null. */
        final Foot foot;
        /** How much further the foot went in this part, and the square metres that press on it. */
        double in;
        double face;
        final Strength strength;
        /** Joules its patches would take if the two were not slowed. */
        double planned;
        /** The share of its push that is left to it when it is used up in this time. */
        double share = 1.0;
        /** The way it is pushed, in its body's axes, by how hard. */
        final double[] way = new double[3];
        /** The block behind it, which a face goes into when this one is used up; its row, or 0 for none. */
        int nextX;
        int nextY;
        int nextZ;
        int nextRow;
        Strength next;
        /** The other pressure on the same soil cell, when both its top and side are loaded. */
        Giver across;
        private Allowance backing;
        private double extra;
        /** Joules of its own work this time. */
        double worked;
        /** The patch that did the most work, and that work. */
        Patch most;
        double mostWork;

        /** Direct work, in joules. Two directions share one fraction of remaining wear. */
        double reserved() {
            double left = (1 - wear) * strength.crush();
            if (across != null && planned > 0 && across.planned > 0) {
                double own = planned / strength.crush();
                double other = across.planned / across.strength.crush();
                return left * (own / (own + other));
            }
            return left + (foot == null ? 0 : foot.left() * strength.push() * face);
        }

        Giver(Block block, boolean in, Giving giving) {
            this.owner = block.owner;
            this.x = block.x;
            this.y = block.y;
            this.z = block.z;
            this.holds = block.holds;
            this.down = in && owner.ground != null;
            this.foot = in ? Giving.foot(owner, x, y, z) : null;
            CellSection section = owner.cells.section(x >> 4, y >> 4, z >> 4);
            int index = CellSection.index(x, y, z);
            this.row = section.material(index);
            this.strength = giving.strength(owner, x, y, z, row, in);
            this.wear = section.wear(index);
            this.depth = section.depth(index);
            this.open = Patches.open(owner, x, y, z);
        }
    }

    /** A block that gives, before anybody has looked which way it is pushed. */
    private record Block(Mover owner, int x, int y, int z, boolean holds) {
    }

    /** One patch. */
    static final class Patch {

        Touching pair;
        /** The block that gives; null for a face of a shield. */
        Giver giver;
        /** The body whose face it is, and the one that is pushed. */
        Mover holder;
        Mover owner;
        int holderX;
        int holderY;
        int holderZ;
        int holderRow;
        /** World coordinates of the widest footprint. The impulse acts at the time-weighted centre instead. */
        double biteX;
        double biteY;
        double biteZ;
        /** Second moments in the axes of the face for a hook that may form here. */
        double uu;
        double uv;
        double vv;
        /** The part of the face that is in the block, in square metres. */
        double face;
        /** The same times the share of this time it is in there. */
        double area;
        double x;
        double y;
        double z;
        /** The most it pushes in this time, newton seconds, before what is left of the block is looked at; else 1. */
        double push;
        /** How fast the two close here at the start. */
        double closing;
        /** The shares of this time at which the face enters the block and the mean push acts. */
        double enters;
        double mean;
        /** Fraction of the part from the actual time of the impulse to the middle. */
        double offsetFromMiddle;
        /** A bearing force without a hit turns the body from the start of this part. */
        double turnOffset;
        int number;
        boolean carriedPressure;

        /** A steady load that causes no wear. */
        boolean bears(PushSolve solve, double dt) {
            double impulse = solve.push[number];
            return giver.holds || impulse <= giver.strength.still() * area * dt
                    && impulse < (1.0 - 1e-9) * solve.most[number];
        }
    }

    private final Giving giving;
    private final PushSolve solve;
    private boolean hooked;
    private final FaceClip clip = new FaceClip();
    private final Map<Mover, Map<Long, Giver>> givers = new HashMap<>();
    final List<Giver> order = new ArrayList<>();
    final List<Patch> list = new ArrayList<>();
    private final double[] turn = new double[9];
    private final double[] slope = new double[3];
    private final double[] low = new double[3];
    private final double[] high = new double[3];

    Patches(Giving giving, PushSolve solve) {
        this.giving = giving;
        this.solve = solve;
    }

    void clear() {
        givers.clear();
        order.clear();
        list.clear();
        solve.clear();
    }

    /** Bits of the faces of a cell that no other block of its body covers. */
    static int open(Mover owner, int x, int y, int z) {
        if (owner.ground != null) {
            owner.ground.need(x - 1, y - 1, z - 1, x + 1, y + 1, z + 1);
        }
        int open = 0;
        for (int face = 0; face < 6; face++) {
            int axis = Boxes.AXIS[face];
            int side = Boxes.SIDE[face];
            if (!owner.cells.solid(x + (axis == 0 ? side : 0), y + (axis == 1 ? side : 0),
                    z + (axis == 2 ? side : 0))) {
                open |= 1 << face;
            }
        }
        return open;
    }

    /** Adds every patch between two bodies. */
    void add(Touching pair, double dt) {
        hooked = pair.contact != null && pair.contact.hooked();
        for (int at = 0; at < pair.count; at++) {
            int ax = pair.cells[6 * at];
            int ay = pair.cells[6 * at + 1];
            int az = pair.cells[6 * at + 2];
            int bx = pair.cells[6 * at + 3];
            int by = pair.cells[6 * at + 4];
            int bz = pair.cells[6 * at + 5];
            boolean oneHolds = giving.holds(pair, pair.one, ax, ay, az);
            boolean otherHolds = giving.holds(pair, pair.other, bx, by, bz);
            int rowA = pair.one.cells.materialAt(ax, ay, az);
            int rowB = pair.other.cells.materialAt(bx, by, bz);
            double dx = pair.apart[3 * at];
            double dy = pair.apart[3 * at + 1];
            double dz = pair.apart[3 * at + 2];
            Strength first = giving.one(pair, at);
            double wornA = pair.one.cells.wearAt(ax, ay, az);
            double wornB = pair.other.cells.wearAt(bx, by, bz);
            boolean soil = pair.other.ground != null && pair.other.ground.soft(rowB);
            Strength side = soil ? giving.strength(pair.other, bx, by, bz, rowB, false) : giving.other(pair, at, false);
            boolean lateral = giving.oneGives(pair, oneHolds, first, wornA, otherHolds, side, wornB);
            boolean vertical = soil ? giving.oneGives(pair, oneHolds, first, wornA, otherHolds,
                    giving.strength(pair.other, bx, by, bz, rowB, true), wornB) : lateral;
            double[] r = pair.r;
            if (vertical || lateral) {
                for (int row = 0; row < 3; row++) {
                    for (int column = 0; column < 3; column++) {
                        turn[3 * row + column] = r[3 * column + row];
                    }
                }
                faces(pair, new Block(pair.one, ax, ay, az, oneHolds), pair.other, bx, by, bz, rowB,
                        -(r[0] * dx + r[3] * dy + r[6] * dz), -(r[1] * dx + r[4] * dy + r[7] * dz),
                        -(r[2] * dx + r[5] * dy + r[8] * dz), dt, vertical, lateral);
            }
            if (!vertical || !lateral) {
                System.arraycopy(r, 0, turn, 0, 9);
                faces(pair, new Block(pair.other, bx, by, bz, otherHolds), pair.one, ax, ay, az, rowA, dx, dy, dz, dt,
                        !vertical, !lateral);
            }
        }
    }

    /** @param in whether it is ground that is pushed down, or a foot that is pushed in */
    private Giver giver(Block block, boolean in) {
        // A block may hold against one body and give way to another, so the two are kept apart. So are soil that is
        // pushed down and the same soil pushed from the side, and a foot that is pushed in and one that is not.
        long key = block.owner.key(block.x, block.y, block.z) * 4 + (block.holds ? 1 : 0) + (in ? 2 : 0);
        Map<Long, Giver> cells = givers.computeIfAbsent(block.owner, missing -> new HashMap<>());
        return cells.computeIfAbsent(key, missing -> {
            Giver giver = new Giver(block, in, giving);
            if (block.owner.ground != null) {
                giver.across = cells.get(key ^ 2L);
                if (giver.across != null) {
                    giver.across.across = giver;
                }
            }
            order.add(giver);
            return giver;
        });
    }

    /**
     * The faces of the block that holds, cut to the block that gives. The middle of the first one is at c in the axes
     * of the second.
     */
    private void faces(Touching pair, Block block, Mover holder, int hx, int hy, int hz, int holderRow, double cx,
            double cy, double cz, double dt, boolean vertical, boolean lateral) {
        // Relative spin in the axes of the block that gives.
        double[] r = block.owner.r;
        double sx = holder.before[3] - block.owner.before[3];
        double sy = holder.before[4] - block.owner.before[4];
        double sz = holder.before[5] - block.owner.before[5];
        double wx = r[0] * sx + r[3] * sy + r[6] * sz;
        double wy = r[1] * sx + r[4] * sy + r[7] * sz;
        double wz = r[2] * sx + r[5] * sy + r[8] * sz;
        // The centre of the receiving cell is the origin of the clipping planes.
        double x = block.x + 0.5;
        double y = block.y + 0.5;
        double z = block.z + 0.5;
        double px = block.owner.pivot[0] + r[0] * x + r[1] * y + r[2] * z;
        double py = block.owner.pivot[1] + r[3] * x + r[4] * y + r[5] * z;
        double pz = block.owner.pivot[2] + r[6] * x + r[7] * y + r[8] * z;
        double vx = speed(holder, 0, px, py, pz) - speed(block.owner, 0, px, py, pz);
        double vy = speed(holder, 1, px, py, pz) - speed(block.owner, 1, px, py, pz);
        double vz = speed(holder, 2, px, py, pz) - speed(block.owner, 2, px, py, pz);
        double half = 0.5 * dt;
        double dx = half * (r[0] * vx + r[3] * vy + r[6] * vz);
        double dy = half * (r[1] * vx + r[4] * vy + r[7] * vz);
        double dz = half * (r[2] * vx + r[5] * vy + r[8] * vz);
        clip.motion(dx, dy, dz, half * wx, half * wy, half * wz);
        int open = open(holder, hx, hy, hz);
        int depth = holder.cells.section(hx >> 4, hy >> 4, hz >> 4).depth(CellSection.index(hx, hy, hz));
        double[] corner = new double[3];
        boolean soft = block.owner.ground != null
                && block.owner.ground.soft(block.owner.cells.materialAt(block.x, block.y, block.z));
        Foot foot = block.holds ? null : Giving.foot(block.owner, block.x, block.y, block.z);
        Giver giver = soft || foot != null ? null : giver(block, false);
        for (int face = 0; face < 6; face++) {
            if ((open >> face & 1) == 0) {
                continue;
            }
            int k = Boxes.AXIS[face];
            int side = Boxes.SIDE[face];
            double nx = side * turn[k];
            double ny = side * turn[3 + k];
            double nz = side * turn[6 + k];
            if (nx * cx + ny * cy + nz * cz > 0.9) {
                continue;
            }
            // Soil pushing up uses its top face. When soil gives, use the actual direction
            // of the hull face pushing into it. The same choice must decide both strength and wear.
            boolean down = holder.ground != null ? k == 1 && side > 0 : ny < -GroupStep.STEEP;
            if (!(down ? vertical : lateral)) {
                continue;
            }
            if (soft) {
                giver = giver(block, down);
            } else if (foot != null) {
                giver = giver(block, Giving.in(foot, -nx, -ny, -nz));
            }
            int i = (k + 1) % 3;
            int j = (k + 2) % 3;
            clip.start();
            for (int at = 0; at < 4; at++) {
                corner[k] = Boxes.middle(depth, k) + side * Boxes.half(depth, k);
                corner[i] = Boxes.middle(depth, i) + (at == 0 || at == 3 ? -1 : 1) * Boxes.half(depth, i);
                corner[j] = Boxes.middle(depth, j) + (at < 2 ? -1 : 1) * Boxes.half(depth, j);
                clip.corner(cx + turn[0] * corner[0] + turn[1] * corner[1] + turn[2] * corner[2],
                        cy + turn[3] * corner[0] + turn[4] * corner[1] + turn[5] * corner[2],
                        cz + turn[6] * corner[0] + turn[7] * corner[1] + turn[8] * corner[2]);
            }
            room(giver, nx, ny, nz);
            int axis = front(nx, ny, nz);
            boolean slides = wx != 0 || wy != 0 || wz != 0
                    || axis != 0 && dx != 0 || axis != 1 && dy != 0 || axis != 2 && dz != 0;
            double along = axis == 0 ? nx : axis == 1 ? ny : nz;
            // A turning edge can reach the block before the centre does. Normal speed varies
            // across the face by (normal cross relative spin) dotted with the arm from its centre.
            double scale = 0.5 * dt / Math.abs(along);
            slope[0] = scale * (ny * wz - nz * wy);
            slope[1] = scale * (nz * wx - nx * wz);
            slope[2] = scale * (nx * wy - ny * wx);
            double centre = scale * closing(holder, giver, hx + 0.5, hy + 0.5, hz + 0.5, k, side);
            double sweep = centre - slope[0] * cx - slope[1] * cy - slope[2] * cz;
            boolean reaches = slides ? clip.moving(low, high, axis, along, sweep, slope)
                    : clip.sweep(low, high, axis, along, sweep, slope);
            if (reaches) {
                patch(pair, giver, holder, hx, hy, hz, holderRow, nx, ny, nz, k, dt);
            }
        }
    }

    /** The axis of a block along which a direction points most. */
    static int front(double x, double y, double z) {
        return Math.abs(y) >= Math.abs(x) && Math.abs(y) >= Math.abs(z) ? 1 : Math.abs(z) >= Math.abs(x) ? 2 : 0;
    }

    /** How fast a face of a block of one body goes into the other body at the start. */
    private static double closing(Mover holder, Giver giver, double x, double y, double z, int axis, int side) {
        double[] r = holder.r;
        double px = holder.pivot[0] + r[0] * x + r[1] * y + r[2] * z;
        double py = holder.pivot[1] + r[3] * x + r[4] * y + r[5] * z;
        double pz = holder.pivot[2] + r[6] * x + r[7] * y + r[8] * z;
        return side * (r[axis] * (speed(holder, 0, px, py, pz) - speed(giver.owner, 0, px, py, pz))
                + r[3 + axis] * (speed(holder, 1, px, py, pz) - speed(giver.owner, 1, px, py, pz))
                + r[6 + axis] * (speed(holder, 2, px, py, pz) - speed(giver.owner, 2, px, py, pz)));
    }

    static double speed(Mover mover, int axis, double x, double y, double z) {
        double[] v = mover.before;
        double[] c = mover.centre;
        return axis == 0 ? v[0] + v[4] * (z - c[2]) - v[5] * (y - c[1])
                : axis == 1 ? v[1] + v[5] * (x - c[0]) - v[3] * (z - c[2])
                : v[2] + v[3] * (y - c[1]) - v[4] * (x - c[0]);
    }

    /**
     * The part of the block that gives in which a face with this direction is held. Along the push it reaches a
     * quarter further than what is visibly left, so that a face that crushes the block goes on being held while the
     * dent grows by whole quarters. Across the push omit just the part that is already
     * paid for. Keeping a whole quarter until the last joule lets a twist crush it twice.
     */
    private void room(Giver giver, double nx, double ny, double nz) {
        for (int axis = 0; axis < 3; axis++) {
            low[axis] = -0.5;
            high[axis] = 0.5;
            boolean front = Math.abs(axis == 0 ? nx : axis == 1 ? ny : nz) >= 0.5;
            if (giver.depth != 0 && Boxes.AXIS[giver.depth >> 3] == axis) {
                int quarters = giver.depth & 7;
                double gone;
                if (front) {
                    gone = 0.25 * Math.max(0, quarters - 1);
                } else if (giver.owner.ground != null) {
                    // Each completed layer stays gone as the next starts. A dent can be ahead of the
                    // work paid, and wear from another direction cannot remove more than the dent.
                    gone = 0.25 * Math.min(quarters, Math.floor(4 * giver.wear));
                } else if (giver.strength.push() == 0) {
                    gone = giver.wear > 0 ? 0.25 * quarters : 0.0;
                } else {
                    gone = Math.min(0.25 * quarters, giver.wear * giver.strength.crush() / giver.strength.push());
                }
                if (Boxes.SIDE[giver.depth >> 3] > 0) {
                    high[axis] -= gone;
                } else {
                    low[axis] += gone;
                }
            }
        }
    }

    /** 0 for a face that only scratches the open side of a block, 1 for one that catches it, and what lies between. */
    private double caught(Giver giver, double nx, double ny, double nz) {
        double caught = 1.0;
        for (int axis = 0; axis < 3; axis++) {
            if (Math.abs(axis == 0 ? nx : axis == 1 ? ny : nz) < 0.5) {
                int below = Boxes.LOW[axis];
                if ((giver.open >> below & 1) != 0) {
                    caught = Math.min(caught, (clip.most(axis) - low[axis]) / SCRATCH - 1.0);
                }
                if ((giver.open >> below + 1 & 1) != 0) {
                    caught = Math.min(caught, (high[axis] - clip.least(axis)) / SCRATCH - 1.0);
                }
            }
        }
        return caught;
    }

    private void patch(Touching pair, Giver giver, Mover holder, int hx, int hy, int hz, int holderRow, double nx,
            double ny, double nz, int faceAxis, double dt) {
        double caught = caught(giver, nx, ny, nz);
        if (caught <= 0.0) {
            return;
        }
        Mover owner = giver.owner;
        Patch patch = new Patch();
        patch.pair = pair;
        patch.giver = giver;
        patch.holder = holder;
        patch.owner = owner;
        patch.holderX = hx;
        patch.holderY = hy;
        patch.holderZ = hz;
        patch.holderRow = holderRow;
        patch.face = clip.area * caught;
        if (!giver.holds && pair.other.body != null) {
            clip.moments(turn, (faceAxis + 1) % 3, (faceAxis + 2) % 3);
            patch.uu = clip.uu;
            patch.uv = clip.uv;
            patch.vv = clip.vv;
            double[] r = owner.r;
            double x = giver.x + 0.5 + clip.biteX;
            double y = giver.y + 0.5 + clip.biteY;
            double z = giver.z + 0.5 + clip.biteZ;
            patch.biteX = owner.pivot[0] + r[0] * x + r[1] * y + r[2] * z;
            patch.biteY = owner.pivot[1] + r[3] * x + r[4] * y + r[5] * z;
            patch.biteZ = owner.pivot[2] + r[6] * x + r[7] * y + r[8] * z;
        }
        patch.area = clip.effective * caught;
        patch.mean = clip.mean;
        patch.enters = clip.enters;
        double[] r = owner.r;
        double x = giver.x + 0.5 + clip.x;
        double y = giver.y + 0.5 + clip.y;
        double z = giver.z + 0.5 + clip.z;
        patch.x = owner.pivot[0] + r[0] * x + r[1] * y + r[2] * z;
        patch.y = owner.pivot[1] + r[3] * x + r[4] * y + r[5] * z;
        patch.z = owner.pivot[2] + r[6] * x + r[7] * y + r[8] * z;
        double rx = r[0] * nx + r[1] * ny + r[2] * nz;
        double ry = r[3] * nx + r[4] * ny + r[5] * nz;
        double rz = r[6] * nx + r[7] * ny + r[8] * nz;
        giver.face += patch.face;
        patch.push = giver.strength.push() * patch.area * dt;
        patch.number = solve.patch(holder.index, owner.index, rx, ry, rz,
                giver.holds ? Double.POSITIVE_INFINITY : patch.push);
        solve.arm(solve.armOne, patch.number, patch.x - holder.centre[0], patch.y - holder.centre[1],
                patch.z - holder.centre[2]);
        solve.arm(solve.armTwo, patch.number, patch.x - owner.centre[0], patch.y - owner.centre[1],
                patch.z - owner.centre[2]);
        if (hooked) {
            Hooks.turning(solve, patch.number, holder, solve.armOne, 0.5 * dt);
            Hooks.turning(solve, patch.number, owner, solve.armTwo, -0.5 * dt);
        }
        patch.closing = closing(patch, holder.before, owner.before);
        giver.planned += patch.push * Math.max(0.0, patch.closing);
        if (patch.closing > 0.0) {
            giver.way[0] += patch.push * nx;
            giver.way[1] += patch.push * ny;
            giver.way[2] += patch.push * nz;
        }
        list.add(patch);
    }

    /**
     * The final momentum acts through the final centre. Advancing it by an impulse J at
     * time t instead of the midpoint adds (0.5 - t) dt J / m to that centre. The arms
     * must therefore use the final relative velocity, including pushes at other contacts.
     */
    boolean timeArms(Patch patch, double[] holder, double[] owner, double dt) {
        int number = patch.number;
        // An unloaded candidate has no impulse to move its lever arm. Once this solve
        // loads the patch, follow the limiting arm even if a later iterate reaches zero.
        patch.carriedPressure |= solve.push[number] > 0.0;
        if (!patch.carriedPressure) {
            return false;
        }
        double time = when(patch, holder, owner, 0.5);
        Mover a = patch.holder;
        Mover b = patch.owner;
        boolean changed = false;
        for (int axis = 0; axis < 3; axis++) {
            double shift = (0.5 - time) * 0.5 * dt * (a.after[axis] - b.after[axis]);
            double at = axis == 0 ? patch.x : axis == 1 ? patch.y : patch.z;
            int index = 3 * number + axis;
            double arm = at - a.centre[axis] + shift;
            changed |= Math.abs(solve.armOne[index] - arm) > 1e-10;
            solve.armOne[index] = arm;
            solve.armTwo[index] = at - b.centre[axis] - shift;
        }
        return changed;
    }

    /** How fast two bodies with these speeds close at a patch. */
    double closing(Patch patch, double[] holder, double[] owner) {
        int at = 3 * patch.number;
        return along(holder, solve.armOne, at) - along(owner, solve.armTwo, at);
    }

    /**
     * The middle of the time in which a patch pushed, as a share of the whole time. A patch that could push harder than
     * it had to stopped the two as soon as they met, and only bore up against everything else from then on: weight,
     * engines, and other bodies that lean on them. So of all that the two pushed each other here, what they closed with
     * at the start is the part that came early. It is never more than what stops the two by this patch alone: a patch
     * under a body that leans pushes hard and does not lift the body there, because others push it back.
     *
     * @param holder speed and spin the body that holds got from the other one in this time
     * @param owner  the same for the body whose block gives
     * @param rest   what counts for the part of the push that only bears up
     */
    double when(Patch patch, double[] holder, double[] owner, double rest) {
        double push = solve.push[patch.number];
        double most = solve.most[patch.number];
        if (most == 0.0) {
            return rest;
        }
        // Keep the same lever arm as pressure approaches zero. Switching back to the
        // midpoint at exactly zero can alternate a loaded patch with a sliding, unloaded one.
        double full = push == 0.0 || most == Double.POSITIVE_INFINITY ? 0.0 : Math.min(1.0, push / most);
        double stopping = stopping(patch, holder, owner);
        return stopping * (patch.enters + (patch.mean - patch.enters) * full) + (1.0 - stopping) * rest;
    }

    /** The share of what a patch pushed that took closing speed away. */
    double stopping(Patch patch, double[] holder, double[] owner) {
        double push = solve.push[patch.number];
        if (patch.closing <= 0.0) {
            return 0.0;
        }
        double share = patch.closing / Math.max(patch.closing, -closing(patch, holder, owner));
        return push == 0.0 ? share : Math.min(share, solve.stops(patch.number, patch.closing) / push);
    }

    /** The share of what a patch held back sideways that took speed away with which the two slid past each other. */
    double braking(Patch patch, double[] holder, double[] owner) {
        double slid = sliding(patch, solve.apart(patch.number, patch.holder.before, patch.owner.before));
        return slid > 0.0 ? slid / Math.max(slid, sliding(patch, solve.apart(patch.number, holder, owner))) : 0.0;
    }

    private double sliding(Patch patch, double[] apart) {
        int at = 3 * patch.number;
        double closing = apart[0] * solve.normal[at] + apart[1] * solve.normal[at + 1]
                + apart[2] * solve.normal[at + 2];
        return Math.sqrt(Math.max(0.0, apart[0] * apart[0] + apart[1] * apart[1] + apart[2] * apart[2]
                - closing * closing));
    }

    private double along(double[] v, double[] arms, int at) {
        double x = arms[at];
        double y = arms[at + 1];
        double z = arms[at + 2];
        return (v[0] + v[4] * z - v[5] * y) * solve.normal[at] + (v[1] + v[5] * x - v[3] * z) * solve.normal[at + 1]
                + (v[2] + v[3] * y - v[4] * x) * solve.normal[at + 2];
    }

    /**
     * Makes a patch weaker when its block has less work left than the patch would take, and stronger for a debt. A
     * face that uses a block up in this time goes on into the block behind it, so that one pushes for the rest.
     */
    void limit() {
        Map<Backing, Allowance> shared = new HashMap<>();
        for (Giver giver : order) {
            double left = giver.reserved();
            if (!giver.holds && giver.planned > left) {
                next(giver);
                if (giver.nextRow != 0) {
                    double more = Math.min(1.0, giver.next.push() / giver.strength.push());
                    double worn = giver.owner.cells.wearAt(giver.nextX, giver.nextY, giver.nextZ);
                    // wear() carries into this block but cannot take it off until the next part.
                    double room = Math.max(0, 1.0 - 1e-6 - worn);
                    Backing cell = new Backing(giver.owner, giver.nextX, giver.nextY, giver.nextZ);
                    // Packed and plain soil spend different joules for the same fraction of a cell.
                    giver.backing = shared.computeIfAbsent(cell, ignored -> new Allowance(room));
                    giver.extra = Math.min(more * (giver.planned - left), room * giver.next.crush());
                    giver.backing.asked += giver.extra / giver.next.crush();
                }
                giver.share = left / giver.planned;
            }
        }
        if (!shared.isEmpty()) {
            // Reserve direct pressure before allocating any remainder, independently of face order.
            for (Giver giver : order) {
                if (!giver.holds && giver.planned > 0) {
                    Allowance own = shared.get(new Backing(giver.owner, giver.x, giver.y, giver.z));
                    if (own != null) {
                        double stroke = giver.foot == null ? 0 : giver.foot.left() * giver.strength.push() * giver.face;
                        double wear = Math.max(0, giver.planned - stroke) / giver.strength.crush();
                        own.left = Math.max(0, own.left - wear);
                    }
                }
            }
            for (Giver giver : order) {
                if (giver.extra > 0) {
                    double share = Math.min(1, giver.backing.left / giver.backing.asked);
                    giver.share += giver.extra * share / giver.planned;
                }
            }
        }
        for (Patch patch : list) {
            patch.push *= patch.giver.share;
            if (!patch.giver.holds) {
                solve.most[patch.number] = patch.push;
            }
        }
    }

    private void next(Giver giver) {
        double[] way = giver.way;
        int axis = front(way[0], way[1], way[2]);
        if (way[axis] == 0.0) {
            return;
        }
        int side = way[axis] > 0.0 ? 1 : -1;
        giver.nextX = giver.x + (axis == 0 ? side : 0);
        giver.nextY = giver.y + (axis == 1 ? side : 0);
        giver.nextZ = giver.z + (axis == 2 ? side : 0);
        giver.owner.cells.need(giver.nextX, giver.nextY, giver.nextZ, giver.nextX, giver.nextY, giver.nextZ);
        if (giver.owner.cells.solid(giver.nextX, giver.nextY, giver.nextZ)
                && !giving.stays(giver.owner, giver.nextX, giver.nextY, giver.nextZ)) {
            giver.nextRow = giver.owner.cells.materialAt(giver.nextX, giver.nextY, giver.nextZ);
            giver.next = giver.owner.ground == null ? giving.materials.strength[giver.nextRow]
                    : giver.owner.ground.strength(giver.nextX, giver.nextY, giver.nextZ, giver.nextRow, giver.down,
                            giver.down ? giver.owner.ground.packed(giver.x, giver.y, giver.z) + 1 : 0);
        }
    }

    /** What two bodies brought to a touch that begins with some patches. */
    record Begin(ContactAnswer answer, double closingSpeed, double closingEnergy) {
    }

    /**
     * Settles a contact at its first touch. The closing speed is that of all its patches, each by how hard it can
     * push, and a body's share is what its own speed brings, without what others gave it.
     */
    Begin begin(Touching pair, List<Patch> patches) {
        Mover first = pair.first();
        Mover second = pair.second();
        double weight = 0.0;
        double closing = 0.0;
        double byFirst = 0.0;
        double bySecond = 0.0;
        double[] ownFirst = own(first, second);
        double[] ownSecond = own(second, first);
        double[] way = new double[3];
        double[] middle = new double[3];
        for (Patch patch : patches) {
            int at = 3 * patch.number;
            boolean firstHolds = patch.holder == first;
            double sign = firstHolds ? 1.0 : -1.0;
            weight += patch.push;
            closing += patch.push * patch.closing;
            byFirst += patch.push * sign * along(ownFirst, firstHolds ? solve.armOne : solve.armTwo, at);
            bySecond -= patch.push * sign * along(ownSecond, firstHolds ? solve.armTwo : solve.armOne, at);
            for (int axis = 0; axis < 3; axis++) {
                way[axis] += patch.push * sign * solve.normal[at + axis];
            }
            middle[0] += patch.push * patch.x;
            middle[1] += patch.push * patch.y;
            middle[2] += patch.push * patch.z;
        }
        PairRule rule = giving.rule(first, second);
        if (!(weight > 0.0 && closing > 1e-6 * weight)) {
            return new Begin(LiveContact.answer(rule, 0.0, 0.0), 0.0, 0.0);
        }
        double speed = closing / weight;
        double size = Math.sqrt(way[0] * way[0] + way[1] * way[1] + way[2] * way[2]);
        double light = 0.0;
        for (Mover mover : new Mover[] {first, second}) {
            if (!mover.still && size > 0.0) {
                light += lightness(mover, middle, weight, way, size);
            }
        }
        return new Begin(LiveContact.answer(rule, share(byFirst / closing), share(bySecond / closing)), speed,
                light > 0.0 ? 0.5 * speed * speed / light : 0.0);
    }

    private static double share(double value) {
        return Math.min(1.0, Math.max(0.0, value));
    }

    /** The speed and spin a body brings by herself, with what she gave the other one counted as hers. */
    private static double[] own(Mover mover, Mover other) {
        double[] own = mover.before.clone();
        if (mover.body == null) {
            return own;
        }
        WorldVector[] given = Given.sum(mover.body.given());
        less(own, given[0], given[1]);
        if (other.body != null && other.body.given().containsKey(mover.body.id())) {
            GivenSpeed hers = other.body.given().get(mover.body.id());
            less(own, hers.velocity(), hers.spin());
        }
        return own;
    }

    private static void less(double[] own, WorldVector speed, WorldVector spin) {
        own[0] -= speed.x();
        own[1] -= speed.y();
        own[2] -= speed.z();
        own[3] -= spin.x();
        own[4] -= spin.y();
        own[5] -= spin.z();
    }

    private static double lightness(Mover mover, double[] middle, double weight, double[] way, double size) {
        double x = middle[0] / weight - mover.centre[0];
        double y = middle[1] / weight - mover.centre[1];
        double z = middle[2] / weight - mover.centre[2];
        double ax = (y * way[2] - z * way[1]) / size;
        double ay = (z * way[0] - x * way[2]) / size;
        double az = (x * way[1] - y * way[0]) / size;
        double[] i = Vec.inverse(Vec.inertia(mover.r, mover.body.mass()));
        return 1.0 / mover.body.mass().kilograms() + ax * (i[0] * ax + i[1] * ay + i[2] * az)
                + ay * (i[3] * ax + i[4] * ay + i[5] * az) + az * (i[6] * ax + i[7] * ay + i[8] * az);
    }
}
