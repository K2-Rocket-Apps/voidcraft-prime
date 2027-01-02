package dev.voidcraft.engine.solver;

import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.engine.body.BodyMass;
import dev.voidcraft.engine.body.BodyMotion;
import dev.voidcraft.engine.body.CellGrid;
import dev.voidcraft.engine.body.EngineBody;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;

/** One body of a contact group while the group is solved, or the ground. */
final class Mover {

    /** The body, on a fork that is thrown away when the step has to be done again; null for the ground. */
    final EngineBody body;
    final GroundCells ground;
    final CellGrid cells;
    /** Its place in the order things are worked in. It follows from the state of the bodies and not from their ids. */
    final int rank;
    /** Its place among the bodies of the group. */
    int index;
    /** Whether it never moves: the ground and fixed bodies. */
    final boolean still;
    final Outside outside;
    final OutsideSum outsideSum = new OutsideSum();
    /** Cell numbers are counted from here when they are packed into one number. */
    private final int baseX;
    private final int baseY;
    private final int baseZ;

    /** The attitude, the cell origin and the centre of mass the contacts are looked for with. */
    final double[] r = {1, 0, 0, 0, 1, 0, 0, 0, 1};
    final double[] pivot = new double[3];
    final double[] centre = new double[3];
    /** The boxes around it whose faces hold others out. */
    List<Shield> shields = List.of();
    /** Speed and spin at the start of this part of the step, kicks included, and at its end. */
    final double[] before = new double[6];
    final double[] after = new double[6];
    /** Speed and spin it would have at the end without contacts and without drag. */
    final double[] drift = new double[6];
    FreeMotion free;
    /** Where it was at the start of the step; null for the ground. */
    final BodyMotion started;
    /** Where it was when the blocks last had room, and where the contacts are looked for now. */
    private BodyMotion roomy;
    private BodyMotion looked;
    private WorldVector spinChange;
    /** Whether its last block is gone. */
    boolean gone;
    /** Its blocks that went, each with who broke it, or null when the caller took it away before the step. */
    final Map<BlockCell, Mover> lost = new LinkedHashMap<>();
    /** The body before the step; null for the ground. */
    EngineBody was;
    /** Whether the caller added it or changed its cells since the last step. */
    final boolean changed;
    /** The ground cells that bore it up in this step. */
    final Set<BlockCell> stoodOn = new HashSet<>();
    private final List<Loose> loose = new ArrayList<>();
    private final List<Push> pushes = new ArrayList<>();

    /** What a contact with one other body did to the speed in one part of a step. */
    record Push(Mover other, WorldVector velocity, WorldVector spin) {
    }

    /**
     * What took the speed of a hit away since the planes across the body were looked at last: places and newton
     * seconds, three numbers each, in the body's axes.
     */
    final List<double[]> strains = new ArrayList<>();

    /** What contacts did to its speed in this step, for each other body by its number; the ground is 0. */
    final SortedMap<Long, WorldVector[]> fromContacts = new TreeMap<>();

    Mover(EngineBody body, int rank, Outside outside, boolean changed) {
        this(body, rank, outside, changed, body.motion());
    }

    Mover(EngineBody body, int rank, Outside outside, boolean changed, BodyMotion started) {
        this.body = body;
        this.ground = null;
        this.cells = body;
        this.rank = rank;
        this.still = body.fixed();
        this.outside = outside;
        this.changed = changed;
        this.started = started;
        this.baseX = body.low(0) - 64;
        this.baseY = body.low(1) - 64;
        this.baseZ = body.low(2) - 64;
        look(body.motion());
        roomy();
    }

    Mover(GroundCells ground, int rank) {
        this.body = null;
        this.ground = ground;
        this.cells = ground;
        this.rank = rank;
        this.still = true;
        this.outside = Outside.NONE;
        this.changed = false;
        this.started = null;
        this.baseX = 0;
        this.baseY = 0;
        this.baseZ = 0;
    }

    /** The body's id, or empty for the ground. */
    Optional<BodyId> id() {
        return body == null ? Optional.empty() : Optional.of(body.id());
    }

    /** The body's number, or 0 for the ground. */
    long number() {
        return body == null ? 0 : body.id().value();
    }

    /** A cell of this body in one number. */
    long key(int x, int y, int z) {
        return (x - baseX & 0x3FFFFFFL) << 38 | (z - baseZ & 0x3FFFFFFL) << 12 | y - baseY & 0xFFFL;
    }

    /** Sets the place the contacts are looked for in. */
    void look(BodyMotion at) {
        if (body == null) {
            return;
        }
        looked = at;
        spinChange = null;
        Vec.matrix(at.rotation(), r);
        pivot[0] = at.pivot().x();
        pivot[1] = at.pivot().y();
        pivot[2] = at.pivot().z();
        BodyMass mass = body.mass();
        double cx = mass.centre().x();
        double cy = mass.centre().y();
        double cz = mass.centre().z();
        centre[0] = pivot[0] + r[0] * cx + r[1] * cy + r[2] * cz;
        centre[1] = pivot[1] + r[3] * cx + r[4] * cy + r[5] * cz;
        centre[2] = pivot[2] + r[6] * cx + r[7] * cy + r[8] * cz;
    }

    /**
     * The solver applies free angular momentum to the inertia at the contact search pose.
     * Material points finish the step with that momentum about the turned axes instead.
     * Cache the difference for all samples sharing the same trial pose.
     */
    WorldVector remainingSpin() {
        if (still || free == null) {
            return WorldVector.ZERO;
        }
        if (spinChange == null) {
            var mid = looked.rotation();
            var end = free.finish().rotation();
            var inertia = body.mass().inertia();
            WorldVector momentum = free.freeMomentum();
            spinChange = end.rotate(inertia.inverseTimes(end.unrotate(momentum)))
                    .minus(mid.rotate(inertia.inverseTimes(mid.unrotate(momentum))));
        }
        return spinChange;
    }

    /** How far any point of the body can have moved since it lay like this, in metres. */
    double movedSince(BodyMotion then) {
        BodyMotion now = body.motion();
        double far = 0.0;
        double[] centre = {body.mass().centre().x(), body.mass().centre().y(), body.mass().centre().z()};
        for (int axis = 0; axis < 3; axis++) {
            double most = Math.max(centre[axis] - body.low(axis), body.end(axis) - centre[axis]);
            far += most * most;
        }
        Rotation back = then.rotation();
        Rotation turned = Vec.times(now.rotation(), new Rotation(-back.x(), -back.y(), -back.z(), back.w()));
        double half = Math.sqrt(turned.x() * turned.x() + turned.y() * turned.y() + turned.z() * turned.z());
        return now.toRegion(body.mass().centre()).minus(then.toRegion(body.mass().centre())).length()
                + 2.0 * Math.asin(Math.min(1.0, half)) * Math.sqrt(far);
    }

    /** Where the body is a part of the way from where it began the step to where it is now. */
    BodyMotion onTheWay(double part) {
        if (part == 0.0) {
            return started;
        }
        BodyMotion now = body.motion();
        WorldPoint from = started.toRegion(body.mass().centre());
        WorldVector way = now.toRegion(body.mass().centre()).minus(from);
        Rotation a = started.rotation();
        Rotation b = now.rotation();
        double sign = a.x() * b.x() + a.y() * b.y() + a.z() * b.z() + a.w() * b.w() < 0.0 ? -part : part;
        double rest = 1.0 - part;
        Rotation turned = Rotation.normalized(rest * a.x() + sign * b.x(), rest * a.y() + sign * b.y(),
                rest * a.z() + sign * b.z(), rest * a.w() + sign * b.w());
        WorldVector arm = from.plus(way.scaled(part))
                .minus(BodyMotion.still(new WorldPoint(0, 0, 0), turned).toRegion(body.mass().centre()));
        return BodyMotion.still(new WorldPoint(arm.x(), arm.y(), arm.z()), turned);
    }

    /** Its blocks have room where they were looked for last. */
    void roomy() {
        roomy = looked;
    }

    /** Lies where every block of the pile had room. */
    void backToRoom() {
        if (!still && !gone) {
            BodyMotion motion = body.motion();
            body.motion(new BodyMotion(roomy.pivot(), roomy.rotation(), motion.velocity(), motion.spin()));
        }
    }

    /**
     * Puts two bodies that move as one now back to how they lay when their blocks last had room. The lighter one goes
     * back: a small wreck that spins would turn a whole ship with it. Their common centre of mass stays where it is,
     * unless one of the two never moves.
     */
    static double putBack(Mover one, Mover two) {
        boolean first = two.still
                || !one.still && one.body.mass().kilograms() < two.body.mass().kilograms();
        Mover moves = first ? one : two;
        Mover stays = first ? two : one;
        WorldPoint from = moves.middle();
        Rotation orientation = moves.body.motion().rotation();
        WorldPoint other = stays.middle();
        moves.lie(stays);
        if (!stays.still) {
            double weight = moves.body.mass().kilograms();
            WorldVector back = moves.middle().minus(from)
                    .scaled(-weight / (weight + stays.body.mass().kilograms()));
            moves.shift(back);
            stays.shift(back);
        }
        return moves.reviseWork(from, orientation) + stays.reviseWork(other, null);
    }

    /** Restore the last accepted pose after braking against fixed ground on a retry. */
    double restore(BodyMotion accepted) {
        WorldPoint from = middle();
        BodyMotion now = body.motion();
        body.motion(new BodyMotion(accepted.pivot(), accepted.rotation(), now.velocity(), now.spin()));
        return reviseWork(from, now.rotation());
    }

    /** A restored pose changes the distance and angle over which loads acted. Their impulses stay the same. */
    private double reviseWork(WorldPoint from, Rotation orientation) {
        if (still || outside.loads().isEmpty()) {
            return 0;
        }
        WorldVector shift = middle().minus(from);
        WorldVector turn = WorldVector.ZERO;
        if (orientation != null && !orientation.equals(body.motion().rotation())) {
            turn = correction(orientation, body.motion().rotation());
        }
        double correction = 0;
        for (Outside.Load load : outside.loads()) {
            double work = load.load().push().dot(shift) + load.load().turning().dot(turn);
            if (work != 0) {
                outsideSum.add(load.name(), WorldVector.ZERO, WorldVector.ZERO, work);
                correction += work;
            }
        }
        return correction;
    }

    /** Shortest turn from the trial pose to the accepted one, on the same world axes as the torque. */
    private static WorldVector correction(Rotation from, Rotation to) {
        Rotation delta = Vec.times(to, new Rotation(-from.x(), -from.y(), -from.z(), from.w()));
        WorldVector axis = new WorldVector(delta.x(), delta.y(), delta.z());
        double sine = axis.length();
        if (sine == 0) {
            return WorldVector.ZERO;
        }
        double angle = 2 * StrictMath.atan2(sine, Math.abs(delta.w()));
        return axis.scaled(Math.copySign(angle, delta.w()) / sine);
    }

    /** Lies against another body, wherever that is now, as it did when the blocks last had room. */
    private void lie(Mover other) {
        BodyMotion motion = body.motion();
        if (other.still) {
            body.motion(new BodyMotion(roomy.pivot(), roomy.rotation(), motion.velocity(), motion.spin()));
            return;
        }
        BodyMotion now = other.body.motion();
        Rotation back = other.roomy.rotation();
        Rotation turned = Vec.times(now.rotation(), new Rotation(-back.x(), -back.y(), -back.z(), back.w()));
        WorldVector apart = roomy.pivot().minus(other.roomy.pivot());
        WorldPoint pivot = now.pivot().plus(turned.rotate(new ModelVector(apart.x(), apart.y(), apart.z())));
        body.motion(new BodyMotion(pivot, Vec.times(turned, roomy.rotation()), motion.velocity(), motion.spin()));
    }

    private void shift(WorldVector way) {
        BodyMotion motion = body.motion();
        body.motion(new BodyMotion(motion.pivot().plus(way), motion.rotation(), motion.velocity(), motion.spin()));
    }

    /** Where the middle of a cell is now. */
    WorldPoint middle(int x, int y, int z) {
        if (body == null) {
            return new WorldPoint(x + 0.5, y + 0.5, z + 0.5);
        }
        return body.motion().pivot().plus(body.motion().rotation().rotate(new ModelVector(x + 0.5, y + 0.5, z + 0.5)));
    }

    /** The speed of a point that is fixed to this body. */
    WorldVector speedAt(WorldPoint point) {
        if (still) {
            return WorldVector.ZERO;
        }
        BodyMotion motion = body.motion();
        return motion.velocity().plus(motion.spin().cross(point.minus(motion.toRegion(body.mass().centre()))));
    }

    /** Notes what a contact with another body did to this one's speed in this part of the step. */
    void pushed(Mover other, WorldVector velocity, WorldVector spin) {
        pushes.add(new Push(other, velocity, spin));
        told(other, velocity, spin);
    }

    /** The pushes of this part of the step, once. */
    List<Push> takePushes() {
        List<Push> taken = List.copyOf(pushes);
        pushes.clear();
        return taken;
    }

    /** A block, or a part of one, that this body broke loose and has to bring to its own speed. */
    private record Loose(Mover from, WorldPoint place, WorldVector speed, double kilograms, boolean strains) {
    }

    /** What bringing along the blocks of one other body, or of the ground, took. */
    record Brought(Mover from, WorldVector push, double joules) {
    }

    /**
     * Gives this body a loose block to bring along.
     *
     * @param from    the body it came off, or the ground
     * @param speed   of the block
     * @param strains whether a hit pays for what that does to this body
     */
    void load(Mover from, WorldPoint place, WorldVector speed, double kilograms, boolean strains) {
        loose.add(new Loose(from, place, speed, kilograms, strains));
    }

    /** Notes a push that took speed of a hit away, where the body is now. */
    void strain(WorldPoint place, WorldVector push) {
        ModelPoint at = body.motion().toBody(place);
        ModelVector way = body.motion().rotation().unrotate(push);
        strains.add(new double[] {at.x(), at.y(), at.z(), way.x(), way.y(), way.z()});
    }

    /** Use the same torque arm as the final impulse, and the actual block to choose the loaded layer. */
    void strain(double[] arms, int at, double x, double y, double z, int bx, int by, int bz) {
        double dx = arms[at];
        double dy = arms[at + 1];
        double dz = arms[at + 2];
        ModelPoint centreOfMass = body.mass().centre();
        strains.add(new double[] {centreOfMass.x() + r[0] * dx + r[3] * dy + r[6] * dz,
            centreOfMass.y() + r[1] * dx + r[4] * dy + r[7] * dz,
            centreOfMass.z() + r[2] * dx + r[5] * dy + r[8] * dz,
            r[0] * x + r[3] * y + r[6] * z, r[1] * x + r[4] * y + r[7] * z,
            r[2] * x + r[5] * y + r[8] * z, bx, by, bz});
    }

    /**
     * Brings all loose blocks to this body's speed where they are, together and in one blow, so that it makes no
     * difference which of them came loose first.
     */
    List<Brought> bring() {
        if (loose.isEmpty() || gone) {
            loose.clear();
            return List.of();
        }
        BodyMotion motion = body.motion();
        BodyMass mass = body.mass();
        double[] own = inertia();
        double[] heavy = own.clone();
        WorldPoint centre = motion.toRegion(mass.centre());
        double all = mass.kilograms();
        WorldVector lever = WorldVector.ZERO;
        WorldVector push = WorldVector.ZERO;
        WorldVector twist = WorldVector.ZERO;
        for (Loose block : loose) {
            WorldVector arm = block.place().minus(centre);
            all += block.kilograms();
            lever = lever.plus(arm.scaled(block.kilograms()));
            WorldVector needs = block.speed().minus(speedAt(block.place())).scaled(block.kilograms());
            push = push.plus(needs);
            twist = twist.plus(arm.cross(needs));
            around(heavy, arm, block.kilograms());
        }
        // The change of speed is (push - spin x lever) / all, and that leaves three numbers to find: the spin.
        around(heavy, lever, -1.0 / all);
        WorldVector spin = times(Vec.inverse(heavy), twist.minus(lever.cross(push).scaled(1.0 / all)));
        WorldVector velocity = push.minus(spin.cross(lever)).scaled(1.0 / all);
        Map<Mover, WorldVector[]> sums = new LinkedHashMap<>();
        double[] light = Vec.inverse(own);
        for (Loose block : loose) {
            WorldVector arm = block.place().minus(centre);
            WorldVector start = speedAt(block.place());
            WorldVector more = velocity.plus(spin.cross(arm));
            WorldVector one = block.speed().minus(start).minus(more).scaled(block.kilograms());
            WorldVector[] sum = sums.computeIfAbsent(block.from(), missing -> new WorldVector[] {WorldVector.ZERO,
                WorldVector.ZERO, WorldVector.ZERO});
            if (block.strains()) {
                strain(block.place(), one);
            }
            sum[0] = sum[0].plus(one);
            sum[1] = sum[1].plus(arm.cross(one));
            sum[2] = sum[2].plus(new WorldVector(-one.dot(start.plus(more.scaled(0.5))), 0, 0));
        }
        loose.clear();
        List<Brought> brought = new ArrayList<>();
        Given given = new Given(body);
        sums.forEach((from, sum) -> {
            WorldVector faster = sum[0].scaled(1.0 / mass.kilograms());
            WorldVector turned = times(light, sum[1]);
            given.push(from, faster, turned);
            told(from, faster, turned);
            brought.add(new Brought(from, sum[0], sum[2].x()));
        });
        body.given(given.parts());
        body.motion(new BodyMotion(motion.pivot(), motion.rotation(), motion.velocity().plus(velocity),
                motion.spin().plus(spin)));
        return brought;
    }

    /**
     * What a blow between two bodies did.
     *
     * @param push   on the first
     * @param joules it took off the two
     * @param left   the energy that their motion against each other had before, as far as this blow could take it
     */
    record Blow(WorldVector push, double joules, double left) {
    }

    /**
     * Takes energy off the way two bodies move past each other at one place. The blow makes them slower against each
     * other there, by the same share in every direction, and at the most it stops them.
     */
    static Blow blow(Mover one, Mover two, WorldPoint place, double joules) {
        WorldVector apart = one.speedAt(place).minus(two.speedAt(place));
        double[] light = new double[9];
        one.lightness(place, light);
        two.lightness(place, light);
        WorldVector stop = times(Vec.inverse(light), apart);
        double all = 0.5 * apart.dot(stop);
        if (!(all > 0.0)) {
            return new Blow(WorldVector.ZERO, 0.0, 0.0);
        }
        double share = joules >= all ? 1.0 : 1.0 - Math.sqrt(1.0 - joules / all);
        WorldVector push = stop.scaled(-share);
        one.hit(two, push, place.minus(one.middle()).cross(push));
        two.hit(one, push.scaled(-1.0), place.minus(two.middle()).cross(push.scaled(-1.0)));
        return new Blow(push, Math.min(joules, all), all);
    }

    /** The energy of all of the motion of two bodies against each other. */
    static double left(Mover one, Mover two) {
        return one.gone || two.gone ? 0.0 : brake(one, two, 0.0).left();
    }

    /**
     * Takes energy off all of the motion of two bodies against each other: both come nearer to the motion they would
     * have as one body, by the same share, and at the most they have it then.
     */
    static Blow brake(Mover one, Mover two, double joules) {
        WorldPoint centre = null;
        WorldVector velocity = WorldVector.ZERO;
        WorldVector spin = WorldVector.ZERO;
        if (!one.still && !two.still) {
            double other = two.body.mass().kilograms();
            double kilograms = one.body.mass().kilograms() + other;
            centre = one.middle().plus(two.middle().minus(one.middle()).scaled(other / kilograms));
            velocity = one.body.momentum().plus(two.body.momentum()).scaled(1.0 / kilograms);
            double[] heavy = new double[9];
            WorldVector turning = one.about(centre, velocity, heavy).plus(two.about(centre, velocity, heavy));
            spin = times(Vec.inverse(heavy), turning);
        }
        WorldVector[] first = one.needs(centre, velocity, spin);
        WorldVector[] second = two.needs(centre, velocity, spin);
        double all = one.takes(first) + two.takes(second);
        if (!(all > 0.0) || joules == 0.0) {
            return new Blow(WorldVector.ZERO, 0.0, all);
        }
        double share = joules >= all ? 1.0 : 1.0 - Math.sqrt(1.0 - joules / all);
        one.hit(two, first[0].scaled(share), first[1].scaled(share));
        two.hit(one, second[0].scaled(share), second[1].scaled(share));
        return new Blow(one.still ? second[0].scaled(-share) : first[0].scaled(share), Math.min(joules, all),
                all);
    }

    /** Where the centre of mass is, or the pivot of what never moves. */
    private WorldPoint middle() {
        return still || gone ? WorldPoint.ORIGIN : body.motion().toRegion(body.mass().centre());
    }

    private double[] inertia() {
        double[] turned = new double[9];
        Vec.matrix(body.motion().rotation(), turned);
        return Vec.inertia(turned, body.mass());
    }

    /** Adds this body's inertia about a point, and gives its turning about a point that moves. */
    private WorldVector about(WorldPoint centre, WorldVector velocity, double[] heavy) {
        double[] own = inertia();
        WorldVector turning = times(own, body.motion().spin());
        for (int at = 0; at < 9; at++) {
            heavy[at] += own[at];
        }
        WorldVector arm = middle().minus(centre);
        around(heavy, arm, body.mass().kilograms());
        return turning.plus(arm.cross(body.motion().velocity().minus(velocity).scaled(body.mass().kilograms())));
    }

    /** The push and the turning that give this body the motion of a bigger one it would be a part of. */
    private WorldVector[] needs(WorldPoint centre, WorldVector velocity, WorldVector spin) {
        if (still) {
            return new WorldVector[] {WorldVector.ZERO, WorldVector.ZERO};
        }
        WorldVector wanted = centre == null ? velocity : velocity.plus(spin.cross(middle().minus(centre)));
        return new WorldVector[] {wanted.minus(body.motion().velocity()).scaled(body.mass().kilograms()),
            times(inertia(), spin.minus(body.motion().spin()))};
    }

    /** The energy of the motion that such a push and turning take off. */
    private double takes(WorldVector[] needs) {
        if (still) {
            return 0.0;
        }
        return 0.5 * needs[0].dot(needs[0]) / body.mass().kilograms()
                + 0.5 * needs[1].dot(times(Vec.inverse(inertia()), needs[1]));
    }

    /** Adds how much speed a push at a place gives this body there. */
    private void lightness(WorldPoint place, double[] light) {
        if (still || gone) {
            return;
        }
        BodyMass mass = body.mass();
        double[] i = Vec.inverse(inertia());
        WorldVector arm = place.minus(middle());
        for (int column = 0; column < 3; column++) {
            WorldVector push = new WorldVector(column == 0 ? 1 : 0, column == 1 ? 1 : 0, column == 2 ? 1 : 0);
            WorldVector faster = push.scaled(1.0 / mass.kilograms()).plus(times(i, arm.cross(push)).cross(arm));
            light[column] += faster.x();
            light[3 + column] += faster.y();
            light[6 + column] += faster.z();
        }
    }

    /** Hands this body a push at its centre of mass and a turning. */
    private void hit(Mover other, WorldVector push, WorldVector turning) {
        if (still || gone) {
            return;
        }
        BodyMotion motion = body.motion();
        WorldVector velocity = push.scaled(1.0 / body.mass().kilograms());
        WorldVector spin = times(Vec.inverse(inertia()), turning);
        Given given = new Given(body);
        given.push(other, velocity, spin);
        body.given(given.parts());
        told(other, velocity, spin);
        body.motion(new BodyMotion(motion.pivot(), motion.rotation(), motion.velocity().plus(velocity),
                motion.spin().plus(spin)));
    }

    /** Adds to an inertia what some weight has at the end of an arm. */
    private static void around(double[] inertia, WorldVector arm, double kilograms) {
        double[] a = {arm.x(), arm.y(), arm.z()};
        double squared = arm.dot(arm);
        for (int row = 0; row < 3; row++) {
            for (int column = 0; column < 3; column++) {
                inertia[3 * row + column] += kilograms * ((row == column ? squared : 0.0) - a[row] * a[column]);
            }
        }
    }

    private static WorldVector times(double[] m, WorldVector v) {
        return new WorldVector(m[0] * v.x() + m[1] * v.y() + m[2] * v.z(), m[3] * v.x() + m[4] * v.y() + m[5] * v.z(),
                m[6] * v.x() + m[7] * v.y() + m[8] * v.z());
    }

    private void told(Mover other, WorldVector velocity, WorldVector spin) {
        fromContacts.merge(other.number(), new WorldVector[] {velocity, spin},
                (one, more) -> new WorldVector[] {one[0].plus(more[0]), one[1].plus(more[1])});
    }

    static void put(double[] speeds, WorldVector velocity, WorldVector spin) {
        speeds[0] = velocity.x();
        speeds[1] = velocity.y();
        speeds[2] = velocity.z();
        speeds[3] = spin.x();
        speeds[4] = spin.y();
        speeds[5] = spin.z();
    }
}
