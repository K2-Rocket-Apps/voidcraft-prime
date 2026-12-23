package dev.voidcraft.engine.solver;

import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.engine.body.BodyMass;
import dev.voidcraft.engine.body.BodyMotion;
import dev.voidcraft.engine.body.CellGrid;
import dev.voidcraft.engine.body.EngineBody;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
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
    /** Speed and spin at the start of this part of the step, kicks included, and at its end. */
    final double[] before = new double[6];
    final double[] after = new double[6];
    /** Speed and spin it would have at the end without contacts and without drag. */
    final double[] drift = new double[6];
    FreeMotion free;
    /** Whether its last block is gone. */
    boolean gone;
    /** Whether the caller added it or changed its cells since the last step. */
    final boolean changed;
    private final List<Loose> loose = new ArrayList<>();
    private final List<Push> pushes = new ArrayList<>();

    /** What a contact with one other body did to the speed in one part of a step. */
    record Push(Mover other, WorldVector velocity) {
    }

    /** What contacts did to its speed in this step, for each other body by its number; the ground is 0. */
    final SortedMap<Long, WorldVector[]> fromContacts = new TreeMap<>();

    Mover(EngineBody body, int rank, Outside outside, boolean changed) {
        this.body = body;
        this.ground = null;
        this.cells = body;
        this.rank = rank;
        this.still = body.fixed();
        this.outside = outside;
        this.changed = changed;
        this.baseX = body.low(0) - 64;
        this.baseY = body.low(1) - 64;
        this.baseZ = body.low(2) - 64;
        look(body.motion());
    }

    Mover(GroundCells ground, int rank) {
        this.body = null;
        this.ground = ground;
        this.cells = ground;
        this.rank = rank;
        this.still = true;
        this.outside = Outside.NONE;
        this.changed = false;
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
        pushes.add(new Push(other, velocity));
        told(other, velocity, spin);
    }

    /** The pushes of this part of the step, once. */
    List<Push> takePushes() {
        List<Push> taken = List.copyOf(pushes);
        pushes.clear();
        return taken;
    }

    /** A block, or a part of one, that this body broke loose and has to bring to its own speed. */
    private record Loose(Mover from, WorldPoint place, WorldVector speed, double kilograms) {
    }

    /** What bringing along the blocks of one other body, or of the ground, took. */
    record Brought(Mover from, WorldVector push, double joules) {
    }

    /**
     * Gives this body a loose block to bring along.
     *
     * @param from  the body it came off, or the ground
     * @param speed of the block
     */
    void load(Mover from, WorldPoint place, WorldVector speed, double kilograms) {
        loose.add(new Loose(from, place, speed, kilograms));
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
        double[] turned = new double[9];
        Vec.matrix(motion.rotation(), turned);
        double[] own = Vec.inertia(turned, mass);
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
            sum[0] = sum[0].plus(one);
            sum[1] = sum[1].plus(arm.cross(one));
            sum[2] = sum[2].plus(new WorldVector(-one.dot(start.plus(more.scaled(0.5))), 0, 0));
        }
        loose.clear();
        List<Brought> brought = new ArrayList<>();
        Given given = new Given(body.given(), motion.velocity());
        sums.forEach((from, sum) -> {
            WorldVector faster = sum[0].scaled(1.0 / mass.kilograms());
            given.push(from, faster);
            told(from, faster, times(light, sum[1]));
            brought.add(new Brought(from, sum[0], sum[2].x()));
        });
        body.given(given.parts());
        body.motion(new BodyMotion(motion.pivot(), motion.rotation(), motion.velocity().plus(velocity),
                motion.spin().plus(spin)));
        return brought;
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
