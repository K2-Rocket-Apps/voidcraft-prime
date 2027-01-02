package dev.voidcraft.engine.solver;

import dev.voidcraft.engine.body.CellSection;
import dev.voidcraft.engine.body.EngineBody;
import dev.voidcraft.engine.contact.EnergyLine;
import dev.voidcraft.engine.contact.PatchKind;
import java.util.ArrayList;
import java.util.List;

/**
 * The shield faces that others run into in one part of a step. A face pushes at the middle of the blocks that cross
 * it, straight out, as hard as it takes and as long as it can pay. It is solved together with every other contact, so
 * the hull behind a face that runs out feels only what is left.
 */
final class Faces {

    /** How near to what a face has left its work comes, as a share. */
    static final double CLOSE = 1e-6;
    /** A block that is this much deeper in than its own size has gone through a face. */
    private static final double THROUGH = 1e-6;

    /** One body that crosses one face. */
    static final class Face {

        final Shield shield;
        final int face;
        final Patches.Patch patch;
        /** The kind of block that is deepest behind the face. */
        final int row;
        /** Joules it took in this part. */
        double joules;
        /** What it would push if it could pay for everything, and the share of that it pushes. */
        private double whole;
        private double share = 1.0;

        Face(Shield shield, int face, int row, Patches.Patch patch) {
            this.shield = shield;
            this.face = face;
            this.row = row;
            this.patch = patch;
        }

        /** Its newton seconds times how fast the two closed there on average. */
        private double work(PushSolve solve) {
            int number = patch.number;
            double[] before = solve.apart(number, patch.holder.before, patch.owner.before);
            double[] after = solve.apart(number, patch.holder.after, patch.owner.after);
            double sum = 0.0;
            for (int axis = 0; axis < 3; axis++) {
                sum += 0.5 * (before[axis] + after[axis]) * solve.normal[3 * number + axis];
            }
            return solve.push[number] * sum;
        }
    }

    /** What of one body is in a box: how much of it crosses each face, and where. */
    private static final class Crossing {

        final double[] weight = new double[6];
        final double[] place = new double[18];
        final double[] deepest = new double[6];
        final int[] row = new int[6];
        boolean inside;
        boolean through;
    }

    final List<Face> list = new ArrayList<>();

    /** Adds the faces of each of the two that the other one crosses. */
    void add(Touching pair, PushSolve solve, boolean pass) {
        add(pair, pair.one, pair.other, solve, pass);
        add(pair, pair.other, pair.one, solve, pass);
    }

    private void add(Touching pair, Mover holder, Mover other, PushSolve solve, boolean pass) {
        for (Shield shield : holder.shields) {
            if (other.body == null || pass && shield.kind == PatchKind.SHIELD) {
                continue;
            }
            Crossing crossing = crossing(holder, shield, other, false);
            for (int face = 0; face < 6 && !crossing.through; face++) {
                if (crossing.weight[face] > 0.0 && shield.up(face)) {
                    list.add(face(pair, holder, shield, other, face, crossing, solve));
                }
            }
        }
    }

    private static Face face(Touching pair, Mover holder, Shield shield, Mover other, int face, Crossing crossing,
            PushSolve solve) {
        double[] r = holder.r;
        double x = crossing.place[3 * face] / crossing.weight[face];
        double y = crossing.place[3 * face + 1] / crossing.weight[face];
        double z = crossing.place[3 * face + 2] / crossing.weight[face];
        int axis = Boxes.AXIS[face];
        int side = Boxes.SIDE[face];
        Patches.Patch patch = new Patches.Patch();
        patch.pair = pair;
        patch.holder = holder;
        patch.owner = other;
        patch.x = holder.pivot[0] + r[0] * x + r[1] * y + r[2] * z;
        patch.y = holder.pivot[1] + r[3] * x + r[4] * y + r[5] * z;
        patch.z = holder.pivot[2] + r[6] * x + r[7] * y + r[8] * z;
        patch.push = 1.0;
        patch.number = solve.patch(holder.index, other.index, side * r[axis], side * r[3 + axis], side * r[6 + axis],
                Double.POSITIVE_INFINITY);
        solve.arm(solve.armOne, patch.number, patch.x - holder.centre[0], patch.y - holder.centre[1],
                patch.z - holder.centre[2]);
        solve.arm(solve.armTwo, patch.number, patch.x - other.centre[0], patch.y - other.centre[1],
                patch.z - other.centre[2]);
        double[] apart = solve.apart(patch.number, holder.before, other.before);
        for (int k = 0; k < 3; k++) {
            patch.closing += apart[k] * solve.normal[3 * patch.number + k];
        }
        return new Face(shield, face, crossing.row[face], patch);
    }

    /**
     * Lets no face take more than it has left. Returns whether the pushes have to be solved again for that. The work
     * of a push that is a share s of the one that stops the two goes with 2s - s x s, and with more than two bodies
     * nearly so.
     */
    boolean limit(PushSolve solve) {
        boolean again = false;
        for (Face face : list) {
            face.joules = face.work(solve);
        }
        for (int at = 0; at < list.size(); at++) {
            Face face = list.get(at);
            double all = 0.0;
            boolean first = true;
            for (int other = 0; other < list.size(); other++) {
                if (list.get(other).shield == face.shield && list.get(other).face == face.face) {
                    all += Math.max(0.0, list.get(other).joules);
                    first &= other >= at;
                }
            }
            double left = face.shield.left[face.face];
            boolean limited = solve.most[face.patch.number] != Double.POSITIVE_INFINITY;
            if (all <= left * (1.0 + CLOSE) && (!limited || all >= left * (1.0 - CLOSE)) || all == 0.0) {
                continue;
            }
            if (!limited) {
                face.whole = solve.push[face.patch.number];
            }
            double wanted = (2.0 - face.share) * face.share * left / all;
            double share = wanted >= 1.0 ? 1.0 : 1.0 - Math.sqrt(1.0 - wanted);
            again |= first && Math.abs(share - face.share) > 1e-12;
            face.share = share;
            solve.most[face.patch.number] = face.whole * share;
        }
        return again;
    }

    /** Works out what every face took, before anything is taken off for what others gave back. */
    void work(PushSolve solve) {
        for (Face face : list) {
            face.joules = face.work(solve);
        }
    }

    /** Lets the faces pay. Returns whether any of them pushed. */
    boolean pay(PushSolve solve, Notes notes) {
        boolean pushed = false;
        for (Face face : list) {
            Patches.Patch patch = face.patch;
            double push = solve.push[patch.number];
            if (push > 0.0) {
                double rest = face.shield.spend(face.face, face.joules);
                notes.spend(face.shield.kind == PatchKind.SHIELD ? EnergyLine.SHIELD : EnergyLine.POLARIZATION,
                        face.joules - rest);
                notes.spend(EnergyLine.HEAT, rest);
                notes.shield(face, push, solve);
                pushed = true;
            }
        }
        return pushed;
    }

    /** Whether a body is in the box around another one, as far as they were given to look for. */
    static boolean inside(Mover holder, Shield shield, Mover other) {
        return crossing(holder, shield, other, true).inside;
    }

    /** Whether one of two bodies is in a box around the other one. */
    static boolean touch(Mover one, Mover other) {
        return any(one, other) || any(other, one);
    }

    private static boolean any(Mover holder, Mover other) {
        if (other.body != null) {
            for (Shield shield : holder.shields) {
                if (shield.there() && inside(holder, shield, other)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Looks which blocks of a body are in the box. A block crosses the face it is least deep behind.
     *
     * @param any whether one block is enough
     */
    private static Crossing crossing(Mover holder, Shield shield, Mover other, boolean any) {
        Crossing found = new Crossing();
        double[] r = PairLook.turn(other, holder);
        double[] offset = new double[3];
        double[] reach = new double[3];
        double[] apart = {other.pivot[0] - holder.pivot[0], other.pivot[1] - holder.pivot[1],
            other.pivot[2] - holder.pivot[2]};
        for (int axis = 0; axis < 3; axis++) {
            offset[axis] = holder.r[axis] * apart[0] + holder.r[3 + axis] * apart[1] + holder.r[6 + axis] * apart[2];
            reach[axis] = 0.5 * (Math.abs(r[3 * axis]) + Math.abs(r[3 * axis + 1]) + Math.abs(r[3 * axis + 2]));
        }
        EngineBody body = other.body;
        double[] c = new double[3];
        for (int y = body.low(1) >> 4; y <= body.end(1) - 1 >> 4; y++) {
            for (int z = body.low(2) >> 4; z <= body.end(2) - 1 >> 4; z++) {
                for (int x = body.low(0) >> 4; x <= body.end(0) - 1 >> 4; x++) {
                    CellSection section = body.section(x, y, z);
                    if (section == null) {
                        continue;
                    }
                    double least = Double.POSITIVE_INFINITY;
                    for (int axis = 0; axis < 3; axis++) {
                        c[axis] = offset[axis] + r[3 * axis] * (16 * x + 8) + r[3 * axis + 1] * (16 * y + 8)
                                + r[3 * axis + 2] * (16 * z + 8);
                        least = Math.min(least, Math.min(c[axis] - shield.low[axis], shield.high[axis] - c[axis])
                                + 16.0 * reach[axis]);
                    }
                    if (least > 0.0 && cells(section, x << 4, y << 4, z << 4, shield, offset, r, reach, found, any)) {
                        return found;
                    }
                }
            }
        }
        return found;
    }

    /** Returns whether enough is known. */
    private static boolean cells(CellSection section, int x0, int y0, int z0, Shield shield, double[] offset,
            double[] r, double[] reach, Crossing found, boolean any) {
        for (int row = 0; row < 256; row++) {
            for (int bits = section.solid(row); bits != 0; bits &= bits - 1) {
                double x = x0 + Integer.numberOfTrailingZeros(bits) + 0.5;
                double y = y0 + (row >> 4) + 0.5;
                double z = z0 + (row & 15) + 0.5;
                double least = Double.POSITIVE_INFINITY;
                int face = 0;
                double[] c = new double[3];
                for (int axis = 0; axis < 3; axis++) {
                    c[axis] = offset[axis] + r[3 * axis] * x + r[3 * axis + 1] * y + r[3 * axis + 2] * z;
                    double low = c[axis] + reach[axis] - shield.low[axis];
                    double high = shield.high[axis] - c[axis] + reach[axis];
                    if (Math.min(low, high) < least) {
                        least = Math.min(low, high);
                        face = low <= high ? Boxes.LOW[axis] : Boxes.LOW[axis] + 1;
                    }
                }
                if (least <= THROUGH) {
                    continue;
                }
                found.inside = true;
                if (any || least > 2.0 * reach[Boxes.AXIS[face]] + THROUGH) {
                    found.through = !any;
                    return true;
                }
                found.weight[face] += least;
                if (least > found.deepest[face]) {
                    found.deepest[face] = least;
                    found.row[face] = section.material(row << 4 | Integer.numberOfTrailingZeros(bits));
                }
                for (int axis = 0; axis < 3; axis++) {
                    found.place[3 * face + axis] += least * c[axis];
                }
            }
        }
        return false;
    }
}
