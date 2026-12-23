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
import java.util.List;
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
    FreeMotion free;
    /** Whether its last block is gone. */
    boolean gone;
    /** Whether the caller added it or changed its cells since the last step. */
    final boolean changed;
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

    /**
     * Brings a loose block to this body's own speed at the place where it is.
     *
     * @param from  the body it came off, or the ground
     * @param speed of the block
     * @return the push that took, on this body
     */
    WorldVector pickUp(Mover from, WorldPoint place, WorldVector speed, double kilograms) {
        BodyMotion motion = body.motion();
        BodyMass mass = body.mass();
        double[] turned = new double[9];
        Vec.matrix(motion.rotation(), turned);
        double[] i = Vec.inverse(Vec.inertia(turned, mass));
        WorldVector arm = place.minus(motion.toRegion(mass.centre()));
        double x = arm.x();
        double y = arm.y();
        double z = arm.z();
        double light = 1.0 / mass.kilograms() + 1.0 / kilograms;
        // How much speed a push at that place gives the two, against each other, for the three axes.
        double[] give = {
            light + z * z * i[4] + y * y * i[8] - y * z * (i[5] + i[7]),
            y * z * i[6] + x * z * i[5] - z * z * i[3] - x * y * i[8],
            y * z * i[3] + x * y * i[7] - y * y * i[6] - x * z * i[4],
            0, light + z * z * i[0] + x * x * i[8] - x * z * (i[2] + i[6]),
            x * z * i[1] + x * y * i[2] - x * x * i[5] - y * z * i[0],
            0, 0, light + y * y * i[0] + x * x * i[4] - x * y * (i[1] + i[3])};
        give[3] = give[1];
        give[6] = give[2];
        give[7] = give[5];
        double[] back = Vec.inverse(give);
        WorldVector apart = speed.minus(speedAt(place));
        WorldVector push = new WorldVector(
                back[0] * apart.x() + back[1] * apart.y() + back[2] * apart.z(),
                back[3] * apart.x() + back[4] * apart.y() + back[5] * apart.z(),
                back[6] * apart.x() + back[7] * apart.y() + back[8] * apart.z());
        WorldVector turning = arm.cross(push);
        WorldVector velocity = push.scaled(1.0 / mass.kilograms());
        WorldVector spin = new WorldVector(i[0] * turning.x() + i[1] * turning.y() + i[2] * turning.z(),
                i[3] * turning.x() + i[4] * turning.y() + i[5] * turning.z(),
                i[6] * turning.x() + i[7] * turning.y() + i[8] * turning.z());
        Given given = new Given(body.given(), motion.velocity());
        given.push(from, velocity);
        body.given(given.parts());
        body.motion(new BodyMotion(motion.pivot(), motion.rotation(), motion.velocity().plus(velocity),
                motion.spin().plus(spin)));
        told(from, velocity, spin);
        return push;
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
