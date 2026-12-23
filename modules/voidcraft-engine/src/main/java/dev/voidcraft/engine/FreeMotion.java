package dev.voidcraft.engine;

import dev.voidcraft.engine.body.BodyMass;
import dev.voidcraft.engine.body.BodyMotion;
import dev.voidcraft.engine.body.OutsideTotal;
import dev.voidcraft.engine.force.OutsideLoad;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.List;

/**
 * One step of one body that touches nothing. The centre of mass moves with the mean of its speed before and after, so
 * a steady force gives exactly the energy it should. The turning momentum is kept, not the spin, so an uneven hull
 * tumbles as it should and nothing is lost.
 */
final class FreeMotion {

    private static final double DT = RegionConfig.STEP;

    private final BodyMotion before;
    private final BodyMass mass;
    private final List<Outside> loads = new ArrayList<>();
    private final List<OutsideTotal> kicks = new ArrayList<>();
    private WorldVector force = WorldVector.ZERO;
    private WorldVector turning = WorldVector.ZERO;
    private WorldVector push = WorldVector.ZERO;
    private WorldVector twist = WorldVector.ZERO;
    private BodyMotion after;

    private record Outside(String name, OutsideLoad load) {
    }

    FreeMotion(BodyMotion before, BodyMass mass) {
        this.before = before;
        this.mass = mass;
    }

    void push(String name, OutsideLoad load) {
        force = force.plus(load.push());
        turning = turning.plus(load.turning());
        loads.add(new Outside(name, load));
    }

    /** A push and a twist that come all at once, at the start of the step. */
    void kick(String name, WorldVector newtonSeconds, WorldVector newtonMetreSeconds) {
        push = push.plus(newtonSeconds);
        twist = twist.plus(newtonMetreSeconds);
        WorldVector spinAfter = turned(before.rotation(), turned(before.rotation(), before.spin(), false).plus(twist),
                true);
        double joules = newtonSeconds.dot(before.velocity().plus(push.scaled(0.5 / mass.kilograms())))
                + 0.5 * newtonMetreSeconds.dot(before.spin().plus(spinAfter));
        kicks.add(new OutsideTotal(name, newtonSeconds, newtonMetreSeconds, joules));
    }

    BodyMotion finish() {
        double m = mass.kilograms();
        WorldVector start = before.velocity().plus(push.scaled(1.0 / m));
        WorldVector velocity = start.plus(force.scaled(DT / m));
        WorldPoint centre = before.toRegion(mass.centre()).plus(start.plus(velocity).scaled(DT / 2.0));

        WorldVector momentum = turned(before.rotation(), before.spin(), false).plus(twist).plus(turning.scaled(DT));
        WorldVector spinNow = turned(before.rotation(), momentum, true);
        // Half a step first: the axis of an uneven hull moves in the step, and the middle one is the fair one.
        Rotation middle = rotate(before.rotation(), spinNow, DT / 2.0);
        Rotation rotation = rotate(before.rotation(), turned(middle, momentum, true), DT);
        WorldVector spin = turned(rotation, momentum, true);
        WorldVector arm = rotation.rotate(new ModelVector(mass.centre().x(), mass.centre().y(), mass.centre().z()));
        after = new BodyMotion(centre.plus(arm.scaled(-1.0)), rotation, velocity, spin);
        return after;
    }

    List<OutsideTotal> totals() {
        WorldVector meanSpeed = before.velocity().plus(push.scaled(1.0 / mass.kilograms())).plus(after.velocity())
                .scaled(0.5);
        WorldVector meanSpin = before.spin().plus(after.spin()).scaled(0.5);
        List<OutsideTotal> totals = new ArrayList<>(kicks);
        for (Outside outside : loads) {
            WorldVector given = outside.load().push().scaled(DT);
            WorldVector turned = outside.load().turning().scaled(DT);
            totals.add(new OutsideTotal(outside.name(), given, turned, given.dot(meanSpeed) + turned.dot(meanSpin)));
        }
        return totals;
    }

    /** Spin to turning momentum, or back, for a body with this attitude. */
    private WorldVector turned(Rotation rotation, WorldVector value, boolean back) {
        ModelVector inBody = rotation.unrotate(value);
        return rotation.rotate(back ? mass.inertia().inverseTimes(inBody) : mass.inertia().times(inBody));
    }

    /** Turns an attitude by a spin for some seconds. StrictMath gives the same bits on every machine. */
    private static Rotation rotate(Rotation from, WorldVector spin, double seconds) {
        double rate = StrictMath.sqrt(spin.dot(spin));
        double half = rate * seconds / 2.0;
        double s = rate == 0.0 ? 0.0 : StrictMath.sin(half) / rate;
        double c = StrictMath.cos(half);
        double x = spin.x() * s;
        double y = spin.y() * s;
        double z = spin.z() * s;
        return Rotation.normalized(
                c * from.x() + x * from.w() + y * from.z() - z * from.y(),
                c * from.y() - x * from.z() + y * from.w() + z * from.x(),
                c * from.z() + x * from.y() - y * from.x() + z * from.w(),
                c * from.w() - x * from.x() - y * from.y() - z * from.z());
    }
}
