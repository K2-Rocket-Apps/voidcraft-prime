package dev.voidcraft.engine.solver;

import dev.voidcraft.engine.contact.FacePool;
import dev.voidcraft.engine.contact.FaceSpent;
import dev.voidcraft.engine.contact.PatchKind;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.ModelPoint;
import java.util.EnumMap;
import java.util.Map;

/** One box with six faces around a body, a shield or polarized plating, while a step is solved. */
final class Shield {

    private static final BlockFacing[] FACES = BlockFacing.values();

    final PatchKind kind;
    /** The box in the axes of the body. */
    final double[] low;
    final double[] high;
    /** Joules each face may still spend in this step, and what it spent. */
    final double[] left = new double[6];
    final double[] spent = new double[6];
    /** Bits of the faces that ran out and wait until nobody is inside. */
    int down;

    /** @param down bits of the faces that ran out in an earlier step */
    Shield(FacePool pool, int down) {
        this.kind = pool.kind();
        this.low = corner(pool.low());
        this.high = corner(pool.high());
        this.down = down;
        for (int face = 0; face < 6; face++) {
            left[face] = pool.joules().get(FACES[face]);
        }
    }

    private static double[] corner(ModelPoint point) {
        return new double[] {point.x(), point.y(), point.z()};
    }

    /** Whether a face holds anybody out. */
    boolean up(int face) {
        return (down >> face & 1) == 0 && left[face] > 0.0;
    }

    /** Whether any face holds anybody out, or waits. */
    boolean there() {
        for (int face = 0; face < 6; face++) {
            if (left[face] > 0.0) {
                return true;
            }
        }
        return down != 0;
    }

    /** Takes joules off a face, and gives back what it had not. */
    double spend(int face, double joules) {
        // The solve finds the push of a face that runs out to a millionth.
        boolean out = joules >= left[face] * (1.0 - 2.0 * Faces.CLOSE);
        double paid = out ? left[face] : joules;
        spent[face] += paid;
        left[face] -= paid;
        if (out) {
            down |= 1 << face;
        }
        return joules - paid;
    }

    /** Nothing for a box that spent nothing. */
    FaceSpent told(Mover owner) {
        Map<BlockFacing, Double> joules = new EnumMap<>(BlockFacing.class);
        for (int face = 0; face < 6; face++) {
            if (spent[face] > 0.0) {
                joules.put(FACES[face], spent[face]);
            }
        }
        return joules.isEmpty() ? null : new FaceSpent(owner.body.id(), kind, joules);
    }
}
