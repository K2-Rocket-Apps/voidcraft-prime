package dev.voidcraft.engine.solver;

import dev.voidcraft.engine.body.BodyMass;
import dev.voidcraft.engine.body.BodyMotion;
import dev.voidcraft.engine.force.DragTable;
import dev.voidcraft.model.ship.InertiaTensor;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.Arrays;
import java.util.function.Function;

/**
 * One body for one step or a part of one. The centre of mass moves with the mean of its speed before and after, so a
 * steady force gives exactly the energy it should. The turning momentum is kept, not the spin, so an uneven hull
 * tumbles as it should and nothing is lost.
 *
 * <p>Drag is taken with the speed at the end, so however strong it is it can stop a body and never turn her round. A
 * drag with a most it can push is made weaker until it pushes no harder than that.
 */
public final class FreeMotion {

    /** The most a body is turned at once, in radians: a step of a body that turns once in two seconds. */
    private static final double TURN = 0.05;

    private final BodyMotion before;
    private final BodyMass mass;
    private final double dt;
    private final Outside outside;
    private final boolean first;
    /** For each load, the share of its drag that is left when it pushes no harder than it can. */
    private final double[] shares;
    private final WorldVector kicked;
    private final WorldVector kickedSpin;
    private final WorldVector push;
    private final WorldVector momentum;
    private final WorldVector motorImpulse;
    private WorldVector travel = WorldVector.ZERO;
    private WorldVector contactPush = WorldVector.ZERO;
    private WorldVector contactTwist = WorldVector.ZERO;
    private WorldVector contactMove = WorldVector.ZERO;
    private WorldVector contactTurn = WorldVector.ZERO;
    private BodyMotion after;

    /** @param first whether this is the first part of the step, the one the kicks belong to */
    public FreeMotion(BodyMotion before, BodyMass mass, double dt, Outside outside, boolean first) {
        this.before = before;
        this.mass = mass;
        this.dt = dt;
        this.outside = outside;
        this.first = first;
        this.shares = new double[outside.loads().size()];
        Arrays.fill(shares, 1.0);
        WorldVector start = before.velocity();
        WorldVector turning = turned(before.rotation(), before.spin(), false);
        if (first) {
            for (Outside.Kick kick : outside.kicks()) {
                start = start.plus(kick.push().scaled(1.0 / mass.kilograms()));
                turning = turning.plus(kick.twist());
            }
        }
        this.kicked = start;
        this.kickedSpin = first && !outside.kicks().isEmpty() ? turned(before.rotation(), turning, true)
                : before.spin();
        WorldVector force = WorldVector.ZERO;
        WorldVector motor = WorldVector.ZERO;
        for (Outside.Load load : outside.loads()) {
            force = force.plus(load.load().push());
            WorldVector twist = load.load().turning().scaled(dt);
            turning = turning.plus(twist);
            motor = motor.plus(twist);
        }
        this.push = force.scaled(dt);
        this.momentum = turning;
        this.motorImpulse = motor;
        weaken();
    }

    /** What the contacts did in this part of the step. */
    void contacts(WorldVector newtonSeconds, WorldVector newtonMetreSeconds) {
        contactPush = newtonSeconds;
        contactTwist = newtonMetreSeconds;
        after = null;
    }

    /**
     * When the contacts pushed. Without this a push counts as spread evenly over the time, and one that turns a body as
     * done at the start of it.
     *
     * @param move how much further the pushes moved the body than that, in kilogram metres
     * @param turn how much more they turned it, in newton metre seconds over the whole time
     */
    void when(WorldVector move, WorldVector turn) {
        contactMove = move;
        contactTurn = turn;
        after = null;
    }

    /** Works out again how strong each drag is, now that the contacts are known. Says whether anything changed. */
    boolean weaken() {
        boolean limited = false;
        for (Outside.Load load : outside.loads()) {
            limited |= load.load().drag().mostPush() < Double.POSITIVE_INFINITY;
        }
        if (!limited) {
            return false;
        }
        double[] old = shares.clone();
        for (int round = 0; round < 20; round++) {
            double moved = 0.0;
            for (int index = 0; index < shares.length; index++) {
                double most = outside.loads().get(index).load().drag().mostPush();
                if (most < Double.POSITIVE_INFINITY) {
                    double share = shareFor(index, most);
                    moved = Math.max(moved, Math.abs(share - shares[index]));
                    shares[index] = share;
                }
            }
            if (moved <= 1e-15) {
                break;
            }
        }
        after = null;
        return !Arrays.equals(old, shares);
    }

    /** The biggest share of one drag that pushes no harder than it can, the others as they are. */
    private double shareFor(int index, double most) {
        shares[index] = 1.0;
        if (dragPush(index, velocity()).length() <= most) {
            return 1.0;
        }
        double low = 0.0;
        double high = 1.0;
        for (int half = 0; half < 200 && low < high; half++) {
            // The share may be tiny, so the middle is taken by size and not by distance.
            double middle = low == 0.0 ? high / 1024.0 : StrictMath.sqrt(low * high);
            if (middle <= low || middle >= high) {
                break;
            }
            shares[index] = middle;
            if (dragPush(index, velocity()).length() <= most) {
                low = middle;
            } else {
                high = middle;
            }
        }
        return low;
    }

    /** Newtons one drag pushes with at this speed. */
    private WorldVector dragPush(int index, WorldVector velocity) {
        ModelVector speed = before.rotation().unrotate(velocity);
        ModelVector straight = outside.loads().get(index).load().drag().straight();
        double share = -shares[index];
        return before.rotation().rotate(new ModelVector(share * straight.x() * speed.x(),
                share * straight.y() * speed.y(), share * straight.z() * speed.z()));
    }

    private WorldVector dragTurning(int index, WorldVector spin) {
        ModelVector speed = before.rotation().unrotate(spin);
        ModelVector turning = outside.loads().get(index).load().drag().turning();
        double share = -shares[index];
        return before.rotation().rotate(new ModelVector(share * turning.x() * speed.x(),
                share * turning.y() * speed.y(), share * turning.z() * speed.z()));
    }

    /** Newton seconds of drag for each metre a second, along the body's axes, all loads together. */
    ModelVector straightDrag() {
        return drag(DragTable::straight);
    }

    /** Newton metre seconds of drag for each radian a second, about the body's axes, all loads together. */
    ModelVector turningDrag() {
        return drag(DragTable::turning);
    }

    private ModelVector drag(Function<DragTable, ModelVector> which) {
        double x = 0.0;
        double y = 0.0;
        double z = 0.0;
        for (int index = 0; index < shares.length; index++) {
            ModelVector one = which.apply(outside.loads().get(index).load().drag());
            x += dt * shares[index] * one.x();
            y += dt * shares[index] * one.y();
            z += dt * shares[index] * one.z();
        }
        return new ModelVector(x, y, z);
    }

    /** The speed at the start, kicks included. */
    WorldVector startVelocity() {
        return kicked;
    }

    /** The spin at the start, kicks included. */
    WorldVector startSpin() {
        return kickedSpin;
    }

    /** The speed at the end without drag and without contacts. */
    WorldVector freeVelocity() {
        return kicked.plus(push.scaled(1.0 / mass.kilograms()));
    }

    /** The turning momentum at the end without drag and without contacts. */
    WorldVector freeMomentum() {
        return momentum;
    }

    private WorldVector velocity() {
        double m = mass.kilograms();
        ModelVector drag = straightDrag();
        if (nothing(drag)) {
            return kicked.plus(push.plus(contactPush).scaled(1.0 / m));
        }
        ModelVector free = before.rotation().unrotate(kicked.scaled(m).plus(push).plus(contactPush));
        return before.rotation().rotate(new ModelVector(free.x() / (m + drag.x()), free.y() / (m + drag.y()),
                free.z() / (m + drag.z())));
    }

    private static boolean nothing(ModelVector drag) {
        return drag.x() == 0.0 && drag.y() == 0.0 && drag.z() == 0.0;
    }

    public BodyMotion finish() {
        if (after != null) {
            return after;
        }
        WorldVector velocity = velocity();
        WorldPoint centre = before.toRegion(mass.centre()).plus(kicked.plus(velocity).scaled(dt / 2.0))
                .plus(contactMove.scaled(1.0 / mass.kilograms()));
        WorldVector turning = momentum.plus(contactTwist);
        WorldVector distributed = motorImpulse;
        ModelVector drag = turningDrag();
        if (!nothing(drag)) {
            InertiaTensor own = mass.inertia();
            InertiaTensor slowed = InertiaTensor.rowMajor(own.ixx() + drag.x(), own.ixy(), own.ixz(),
                    own.iyx(), own.iyy() + drag.y(), own.iyz(), own.izx(), own.izy(), own.izz() + drag.z());
            WorldVector damped = before.rotation().rotate(
                    own.times(slowed.inverseTimes(before.rotation().unrotate(turning))));
            distributed = distributed.plus(damped.minus(turning));
            turning = damped;
        }
        // Both the motor and its brake act throughout the part. Keep the full change in final
        // momentum, but use half of each distributed impulse for the angular displacement.
        WorldVector swing = turning.plus(contactTurn).minus(distributed.scaled(0.5));
        WorldVector spinNow = turned(before.rotation(), swing, true);
        // The axis of an uneven hull moves as she turns. One that tumbles fast is turned in many small parts, or the
        // error of each step would give her energy.
        int parts = (int) Math.max(1.0, Math.ceil(spinNow.length() * dt / TURN));
        Rotation rotation = before.rotation();
        travel = WorldVector.ZERO;
        for (int part = 0; part < parts; part++) {
            // Half a part first: the axis in the middle is the fair one.
            Rotation middle = rotate(rotation, turned(rotation, swing, true), dt / parts / 2.0);
            WorldVector rate = turned(middle, swing, true);
            travel = travel.plus(rate.scaled(dt / parts));
            rotation = rotate(rotation, rate, dt / parts);
        }
        WorldVector spin = turned(rotation, turning, true);
        WorldVector arm = rotation.rotate(new ModelVector(mass.centre().x(), mass.centre().y(), mass.centre().z()));
        after = new BodyMotion(centre.plus(arm.scaled(-1.0)), rotation, velocity, spin);
        return after;
    }

    /** Offset one endpoint of a two-sample mean to account for the time of a contact. */
    void adjustMean(double[] speed, double fraction) {
        double scale = 2 * fraction / mass.kilograms();
        speed[0] += push.x() * scale;
        speed[1] += push.y() * scale;
        speed[2] += push.z() * scale;
    }

    /** Point speed due to a motor at the time a patch acted, relative to the midpoint. */
    void adjustTurn(double[] speed, double fraction, double[] arms, int patch) {
        if (fraction == 0 || motorImpulse.equals(WorldVector.ZERO)) {
            return;
        }
        int at = 3 * patch;
        WorldVector arm = new WorldVector(arms[at], arms[at + 1], arms[at + 2]);
        WorldVector change = turned(before.rotation(), motorImpulse, true).cross(arm).scaled(2 * fraction);
        speed[0] += change.x();
        speed[1] += change.y();
        speed[2] += change.z();
    }

    /** Adds what each outside force gave in this part of the step. */
    public void report(OutsideSum sum) {
        finish();
        if (first) {
            WorldVector velocity = before.velocity();
            WorldVector turning = turned(before.rotation(), before.spin(), false);
            for (Outside.Kick kick : outside.kicks()) {
                WorldVector next = velocity.plus(kick.push().scaled(1.0 / mass.kilograms()));
                WorldVector turnedNext = turning.plus(kick.twist());
                double joules = 0.5 * kick.push().dot(velocity.plus(next)) + 0.5 * kick.twist().dot(
                        turned(before.rotation(), turning, true).plus(turned(before.rotation(), turnedNext, true)));
                sum.add(kick.name(), kick.push(), kick.twist(), joules);
                velocity = next;
                turning = turnedNext;
            }
        }
        WorldVector meanSpeed = kicked.plus(after.velocity()).scaled(0.5);
        WorldVector meanSpin = kickedSpin.plus(after.spin()).scaled(0.5);
        for (int index = 0; index < shares.length; index++) {
            Outside.Load load = outside.loads().get(index);
            WorldVector given = load.load().push().plus(dragPush(index, after.velocity())).scaled(dt);
            WorldVector turned = load.load().turning().plus(dragTurning(index, after.spin())).scaled(dt);
            double extra = load.load().push().dot(contactMove) / mass.kilograms();
            extra += load.load().turning().dot(travel.minus(meanSpin.scaled(dt)));
            sum.add(load.name(), given, turned, given.dot(meanSpeed) + turned.dot(meanSpin) + extra);
        }
    }

    /** What the body did herself to her speed in this part of the step: her engines, and no other outside force. */
    WorldVector ownChange() {
        WorldVector own = first ? kicked.minus(before.velocity()) : WorldVector.ZERO;
        for (Outside.Load load : outside.loads()) {
            if (load.own()) {
                own = own.plus(load.load().push().scaled(dt / mass.kilograms()));
            }
        }
        return own;
    }

    /** What the body did herself to her spin in this part of the step. */
    WorldVector ownTurning() {
        WorldVector own = first ? kickedSpin.minus(before.spin()) : WorldVector.ZERO;
        for (Outside.Load load : outside.loads()) {
            if (load.own()) {
                own = own.plus(turned(before.rotation(), load.load().turning(), true).scaled(dt));
            }
        }
        return own;
    }

    /** Spin to turning momentum, or back, for a body with this attitude. */
    private WorldVector turned(Rotation rotation, WorldVector value, boolean back) {
        ModelVector inBody = rotation.unrotate(value);
        return rotation.rotate(back ? mass.inertia().inverseTimes(inBody) : mass.inertia().times(inBody));
    }

    /** Turns an attitude by a spin for some seconds. StrictMath gives the same bits on every machine. */
    static Rotation rotate(Rotation from, WorldVector spin, double seconds) {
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
