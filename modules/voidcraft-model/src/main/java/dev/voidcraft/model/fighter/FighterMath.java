package dev.voidcraft.model.fighter;

import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldVector;

/**
 * The little rotation algebra fighter flight needs. Craft axes are a ship's model axes: {@code +z} the nose,
 * {@code +y} up, {@code +x} the left wing. So a positive yaw turns left, a positive pitch puts the nose down and a
 * positive roll rolls right.
 */
public final class FighterMath {

    /** The nose, in craft axes. */
    public static final ModelVector NOSE = new ModelVector(0, 0, 1);
    /** Up, in craft axes. */
    public static final ModelVector UP = new ModelVector(0, 1, 0);
    /** The left wing, in craft axes. */
    public static final ModelVector LEFT = new ModelVector(1, 0, 0);

    private FighterMath() {
    }

    /** @return the turn {@code second} followed by the turn {@code first}: {@code first * second} */
    public static Rotation times(Rotation first, Rotation second) {
        return Rotation.normalized(
                first.w() * second.x() + first.x() * second.w() + first.y() * second.z() - first.z() * second.y(),
                first.w() * second.y() - first.x() * second.z() + first.y() * second.w() + first.z() * second.x(),
                first.w() * second.z() + first.x() * second.y() - first.y() * second.x() + first.z() * second.w(),
                first.w() * second.w() - first.x() * second.x() - first.y() * second.y() - first.z() * second.z());
    }

    /** @return the turn that undoes this one */
    public static Rotation inverse(Rotation turn) {
        return new Rotation(-turn.x(), -turn.y(), -turn.z(), turn.w());
    }

    /**
     * An attitude turned about its own axes.
     *
     * @param attitude craft to world
     * @param x radians about the left wing (positive is nose down)
     * @param y radians about up (positive is nose left)
     * @param z radians about the nose (positive is roll right)
     * @return the new attitude
     */
    public static Rotation turned(Rotation attitude, double x, double y, double z) {
        double angle = Math.sqrt(x * x + y * y + z * z);
        if (angle < 1e-12) {
            return attitude;
        }
        return times(attitude, Rotation.ofAxisAngle(x, y, z, angle));
    }

    /**
     * The shortest turn from one attitude to another, as an axis times an angle on the first one's own axes.
     *
     * @return radians about the craft's axes, at most pi long
     */
    public static ModelVector error(Rotation from, Rotation to) {
        Rotation d = times(inverse(from), to);
        double sign = d.w() < 0 ? -1 : 1;
        double s = Math.sqrt(d.x() * d.x() + d.y() * d.y() + d.z() * d.z());
        if (s < 1e-12) {
            return ModelVector.ZERO;
        }
        double k = sign * 2 * Math.atan2(s, Math.abs(d.w())) / s;
        return new ModelVector(d.x() * k, d.y() * k, d.z() * k);
    }

    /** @return the attitude a share of the way from one to the other, by the shortest turn */
    public static Rotation between(Rotation from, Rotation to, double share) {
        ModelVector e = error(from, to);
        return turned(from, e.x() * share, e.y() * share, e.z() * share);
    }

    /** @return the attitude nearest this one whose nose points along a direction */
    public static Rotation pointedAt(Rotation attitude, WorldVector direction) {
        ModelVector d = attitude.unrotate(direction);
        double length = Math.sqrt(d.x() * d.x() + d.y() * d.y() + d.z() * d.z());
        if (length < 1e-9) {
            return attitude;
        }
        double across = Math.hypot(d.x(), d.y());
        double angle = Math.atan2(across, d.z());
        if (across < 1e-9) {
            return angle < 1 ? attitude : turned(attitude, 0, Math.PI, 0);
        }
        // nose x direction = (-dy, dx, 0)
        return turned(attitude, -d.y() / across * angle, d.x() / across * angle, 0);
    }

    /** @return this attitude with its nose no further than an angle from another's; its roll is kept */
    public static Rotation withinCone(Rotation attitude, Rotation centre, double radians) {
        WorldVector wanted = attitude.rotate(NOSE);
        WorldVector nose = centre.rotate(NOSE);
        double angle = angle(wanted, nose);
        if (angle <= radians) {
            return attitude;
        }
        return pointedAt(attitude, towards(nose, wanted, radians));
    }

    /** @return a unit direction at most an angle from {@code from}, as near {@code to} as that allows */
    public static WorldVector towards(WorldVector from, WorldVector to, double radians) {
        WorldVector a = unit(from);
        WorldVector b = unit(to);
        double angle = angle(a, b);
        if (angle <= radians) {
            return b;
        }
        double c = dot(a, b);
        WorldVector side = new WorldVector(b.x() - a.x() * c, b.y() - a.y() * c, b.z() - a.z() * c);
        if (length(side) < 1e-9) {
            side = Math.abs(a.y()) < 0.9 ? new WorldVector(0, 1, 0) : new WorldVector(1, 0, 0);
            double k = dot(a, side);
            side = new WorldVector(side.x() - a.x() * k, side.y() - a.y() * k, side.z() - a.z() * k);
        }
        side = unit(side);
        double cos = Math.cos(radians);
        double sin = Math.sin(radians);
        return new WorldVector(a.x() * cos + side.x() * sin, a.y() * cos + side.y() * sin,
                a.z() * cos + side.z() * sin);
    }

    /** @return the angle between two directions, radians */
    public static double angle(WorldVector a, WorldVector b) {
        double cx = a.y() * b.z() - a.z() * b.y();
        double cy = a.z() * b.x() - a.x() * b.z();
        double cz = a.x() * b.y() - a.y() * b.x();
        return Math.atan2(Math.sqrt(cx * cx + cy * cy + cz * cz), dot(a, b));
    }

    /** @return the dot product */
    public static double dot(WorldVector a, WorldVector b) {
        return a.x() * b.x() + a.y() * b.y() + a.z() * b.z();
    }

    /** @return the length */
    public static double length(WorldVector v) {
        return Math.sqrt(dot(v, v));
    }

    /** @return {@code a + b * scale} */
    public static WorldVector plus(WorldVector a, WorldVector b, double scale) {
        return new WorldVector(a.x() + b.x() * scale, a.y() + b.y() * scale, a.z() + b.z() * scale);
    }

    /** @return the direction as a unit vector; the world's north-south axis for a vector with no length */
    public static WorldVector unit(WorldVector v) {
        double length = length(v);
        return length < 1e-9 ? new WorldVector(0, 0, 1)
                : new WorldVector(v.x() / length, v.y() / length, v.z() / length);
    }

    /**
     * Where to aim so that a shot meets a target that holds its course.
     *
     * @param offset the target from the gun, metres
     * @param relative the target's velocity less the gun's, metres a second (the shot inherits the gun's)
     * @param shotSpeed the shot's own speed
     * @return the point to aim at from the gun; the target itself when no shot could ever meet it
     */
    public static WorldVector lead(WorldVector offset, WorldVector relative, double shotSpeed) {
        double a = dot(relative, relative) - shotSpeed * shotSpeed;
        double b = 2 * dot(offset, relative);
        double c = dot(offset, offset);
        double t;
        if (Math.abs(a) < 1e-6) {
            t = Math.abs(b) < 1e-9 ? 0 : -c / b;
        } else {
            double disc = b * b - 4 * a * c;
            if (disc < 0) {
                return offset;
            }
            double root = Math.sqrt(disc);
            double one = (-b - root) / (2 * a);
            double two = (-b + root) / (2 * a);
            t = Math.min(one, two) > 0 ? Math.min(one, two) : Math.max(one, two);
        }
        return t > 0 && t < 10 ? plus(offset, relative, t) : offset;
    }

    /** @return the value held between two bounds */
    public static double clamp(double value, double low, double high) {
        return Math.max(low, Math.min(high, value));
    }
}
