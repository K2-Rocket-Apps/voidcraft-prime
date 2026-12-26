package dev.voidcraft.engine.lab;

import dev.voidcraft.engine.body.BodyMotion;
import dev.voidcraft.engine.material.MaterialTable;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.List;
import java.util.Optional;
import java.util.Random;

/** Places two ships so that one flies into the other. */
public final class Approach {

    /** How far apart they are at the start, along the line of flight. */
    public static final double GAP = 0.5;

    private static final WorldVector AHEAD = new WorldVector(0, 0, 1);

    private Approach() {
    }

    /** Nose to nose, with the centres of mass in one line. The first flies along +z and the second lies still. */
    public static Scene noseToNose(LabHull first, LabHull second, double speed, MaterialTable table) {
        BodyMotion a = centredAt(first, table, Rotation.IDENTITY, WorldPoint.ORIGIN);
        BodyMotion b = centredAt(second, table, Turn.about(0, 1, 0, 180), WorldPoint.ORIGIN);
        return ram(first.name() + " into " + second.name() + " nose to nose at " + speed + " m/s", first, a, second, b,
                AHEAD, speed, table);
    }

    /** The first flies along +z into the middle of the side of the second. */
    public static Scene broadside(LabHull first, LabHull second, double speed, MaterialTable table) {
        BodyMotion a = centredAt(first, table, Rotation.IDENTITY, WorldPoint.ORIGIN);
        BodyMotion b = centredAt(second, table, Turn.about(0, 1, 0, 90), WorldPoint.ORIGIN);
        return ram(first.name() + " into the side of " + second.name() + " at " + speed + " m/s", first, a, second, b,
                AHEAD, speed, table);
    }

    /**
     * Any attitude for both and any line of flight, chosen by a seed. A block of one ship is aimed at a block of the
     * other, so that they always hit. The seed goes with the two names and not with their order.
     */
    public static Scene seeded(LabHull one, LabHull other, double speed, long seed, MaterialTable table) {
        boolean inOrder = one.name().compareTo(other.name()) <= 0;
        LabHull first = inOrder ? one : other;
        LabHull second = inOrder ? other : one;
        Random random = new Random(31L * (31L * seed + first.name().hashCode()) + second.name().hashCode());
        Rotation firstTurn = Turn.any(random);
        Rotation secondTurn = Turn.any(random);
        WorldVector along = Turn.any(random).rotate(new ModelVector(0, 0, 1));
        along = along.scaled(1.0 / along.length());
        BodyMotion a = aimedAt(first, random, firstTurn);
        BodyMotion b = aimedAt(second, random, secondTurn);
        Scene scene = ram(first.name() + " into " + second.name() + " at " + speed + " m/s, seed " + seed, first, a,
                second, b, along, speed, table);
        return inOrder ? scene : scene.swapped();
    }

    /** One ship moves, the other lies still, and they start just apart. */
    public static Scene ram(String title, LabHull first, BodyMotion a, LabHull second, BodyMotion b, WorldVector along,
            double speed, MaterialTable table) {
        String secondName = second.name().equals(first.name()) ? second.name() + " (2)" : second.name();
        JudgeBody front = copy(first, table, a);
        JudgeBody back = copy(second, table, b);
        double apart = front.reach(along) + back.reach(along.scaled(-1.0)) + GAP;
        BodyMotion start = new BodyMotion(a.pivot().plus(along.scaled(-apart)), a.rotation(), along.scaled(speed),
                WorldVector.ZERO);
        double length = front.reach(along) + front.reach(along.scaled(-1.0)) + back.reach(along)
                + back.reach(along.scaled(-1.0));
        int steps = (int) Math.ceil(60.0 * ((length + GAP) / speed + 2.0));
        Meeting meeting = new Meeting(first.name(), Optional.of(secondName), along);
        return Scene.inSpace(title, table, List.of(LabBody.ship(first.name(), first, start),
                LabBody.ship(secondName, second, b)), List.of(meeting), steps);
    }

    /** Lying still in an attitude, with the centre of mass at a place. */
    public static BodyMotion centredAt(LabHull hull, MaterialTable table, Rotation turn, WorldPoint place) {
        ModelPoint centre = copy(hull, table, BodyMotion.still(WorldPoint.ORIGIN, Rotation.IDENTITY)).bulk().centre();
        return at(centre, turn, place);
    }

    /** How far a ship in some attitude reaches from her pivot along a direction. */
    public static double reach(LabHull hull, MaterialTable table, Rotation turn, WorldVector direction) {
        return copy(hull, table, BodyMotion.still(WorldPoint.ORIGIN, turn)).reach(direction);
    }

    private static JudgeBody copy(LabHull hull, MaterialTable table, BodyMotion motion) {
        return new JudgeBody(hull.name(), false, table, cells -> hull.forEach(table, cells), motion);
    }

    private static BodyMotion aimedAt(LabHull hull, Random random, Rotation turn) {
        BlockCell cell = hull.cell(random.nextInt(hull.count()));
        return at(new ModelPoint(cell.x() + 0.5, cell.y() + 0.5, cell.z() + 0.5), turn, WorldPoint.ORIGIN);
    }

    private static BodyMotion at(ModelPoint point, Rotation turn, WorldPoint place) {
        WorldVector out = turn.rotate(new ModelVector(point.x(), point.y(), point.z()));
        return BodyMotion.still(place.plus(out.scaled(-1.0)), turn);
    }
}
