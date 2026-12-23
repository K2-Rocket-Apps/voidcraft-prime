package dev.voidcraft.engine.lab;

import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldVector;
import java.util.Random;

/** Attitudes for the lab, worked out by its own code. */
public final class Turn {

    private Turn() {
    }

    /** The nine numbers of an attitude, row by row: body axes in, region axes out. */
    static double[] matrix(Rotation q) {
        double x = q.x();
        double y = q.y();
        double z = q.z();
        double w = q.w();
        return new double[] {
            1 - 2 * (y * y + z * z), 2 * (x * y - w * z), 2 * (x * z + w * y),
            2 * (x * y + w * z), 1 - 2 * (x * x + z * z), 2 * (y * z - w * x),
            2 * (x * z - w * y), 2 * (y * z + w * x), 1 - 2 * (x * x + y * y)};
    }

    /** Turned by some degrees about an axis. */
    public static Rotation about(double x, double y, double z, double degrees) {
        double half = StrictMath.toRadians(degrees) / 2.0;
        double s = StrictMath.sin(half) / StrictMath.sqrt(x * x + y * y + z * z);
        return Rotation.normalized(x * s, y * s, z * s, StrictMath.cos(half));
    }

    /** Any attitude, each as likely as another. {@link Random} gives the same row of numbers on every machine. */
    public static Rotation any(Random random) {
        return Rotation.normalized(random.nextGaussian(), random.nextGaussian(), random.nextGaussian(),
                random.nextGaussian());
    }

    /** A direction in the region, turned. */
    public static WorldVector turned(Rotation by, WorldVector way) {
        double[] r = matrix(by);
        return new WorldVector(r[0] * way.x() + r[1] * way.y() + r[2] * way.z(),
                r[3] * way.x() + r[4] * way.y() + r[5] * way.z(), r[6] * way.x() + r[7] * way.y() + r[8] * way.z());
    }

    /** An attitude in the region, turned. */
    static Rotation turned(Rotation by, Rotation q) {
        return Rotation.normalized(by.w() * q.x() + by.x() * q.w() + by.y() * q.z() - by.z() * q.y(),
                by.w() * q.y() - by.x() * q.z() + by.y() * q.w() + by.z() * q.x(),
                by.w() * q.z() + by.x() * q.y() - by.y() * q.x() + by.z() * q.w(),
                by.w() * q.w() - by.x() * q.x() - by.y() * q.y() - by.z() * q.z());
    }

    /** How many degrees one attitude is turned from another. */
    public static double degrees(Rotation from, Rotation to) {
        double same = Math.abs(from.x() * to.x() + from.y() * to.y() + from.z() * to.z() + from.w() * to.w());
        return Math.toDegrees(2.0 * Math.acos(Math.min(1.0, same)));
    }

    /** The attitude between two that are close together. */
    static Rotation between(Rotation from, Rotation to, double share) {
        double same = from.x() * to.x() + from.y() * to.y() + from.z() * to.z() + from.w() * to.w() < 0 ? -1 : 1;
        double rest = 1 - share;
        return Rotation.normalized(rest * from.x() + same * share * to.x(), rest * from.y() + same * share * to.y(),
                rest * from.z() + same * share * to.z(), rest * from.w() + same * share * to.w());
    }
}
