package dev.voidcraft.engine.lab;

import dev.voidcraft.engine.body.BodyMotion;
import dev.voidcraft.model.ship.InertiaTensor;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.WorldVector;

/**
 * Two bodies that hang together, looked at as one stiff body. It has all the momentum and all the spin of the two, and
 * it turns about the middle of both.
 */
final class AsOne {

    private AsOne() {
    }

    /** How fast the middle of the first body moves against the middle of the second one, if the two turn as one. */
    static WorldVector against(JudgeBody first, JudgeBody second) {
        JudgeBody.Bulk one = first.bulk();
        JudgeBody.Bulk two = second.bulk();
        WorldVector arm = first.middle().minus(second.middle());
        WorldVector passing = first.motion.velocity().minus(second.motion.velocity());
        double reduced = one.kilograms() * two.kilograms() / (one.kilograms() + two.kilograms());
        double[] all = new double[9];
        add(all, one, first.motion);
        add(all, two, second.motion);
        double[] at = {arm.x(), arm.y(), arm.z()};
        for (int row = 0; row < 3; row++) {
            for (int column = 0; column < 3; column++) {
                all[3 * row + column] += reduced * ((row == column ? arm.dot(arm) : 0.0) - at[row] * at[column]);
            }
        }
        WorldVector turning = turning(one, first.motion).plus(turning(two, second.motion))
                .plus(arm.cross(passing).scaled(reduced));
        ModelVector spin = new InertiaTensor(all[0], all[1], all[2], all[3], all[4], all[5], all[6], all[7], all[8])
                .inverseTimes(new ModelVector(turning.x(), turning.y(), turning.z()));
        return new WorldVector(spin.x(), spin.y(), spin.z()).cross(arm);
    }

    /** What a body resists turning with, about her own middle and along the axes of the region. */
    private static double[] inertia(JudgeBody.Bulk bulk, BodyMotion motion) {
        double[] r = Turn.matrix(motion.rotation());
        double[] i = bulk.inertia();
        double[] own = {i[0], i[3], i[5], i[3], i[1], i[4], i[5], i[4], i[2]};
        double[] out = new double[9];
        for (int row = 0; row < 3; row++) {
            for (int column = 0; column < 3; column++) {
                for (int a = 0; a < 3; a++) {
                    for (int b = 0; b < 3; b++) {
                        out[3 * row + column] += r[3 * row + a] * own[3 * a + b] * r[3 * column + b];
                    }
                }
            }
        }
        return out;
    }

    private static void add(double[] all, JudgeBody.Bulk bulk, BodyMotion motion) {
        double[] own = inertia(bulk, motion);
        for (int i = 0; i < 9; i++) {
            all[i] += own[i];
        }
    }

    /** The angular momentum of a body about her own middle. */
    private static WorldVector turning(JudgeBody.Bulk bulk, BodyMotion motion) {
        double[] i = inertia(bulk, motion);
        WorldVector s = motion.spin();
        return new WorldVector(i[0] * s.x() + i[1] * s.y() + i[2] * s.z(), i[3] * s.x() + i[4] * s.y() + i[5] * s.z(),
                i[6] * s.x() + i[7] * s.y() + i[8] * s.z());
    }
}
