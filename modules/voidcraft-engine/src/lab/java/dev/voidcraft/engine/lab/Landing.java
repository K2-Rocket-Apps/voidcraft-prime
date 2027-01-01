package dev.voidcraft.engine.lab;

import dev.voidcraft.engine.RegionConfig;
import dev.voidcraft.engine.body.BodyKind;
import dev.voidcraft.engine.body.BodyMotion;
import dev.voidcraft.engine.force.Gravity;
import dev.voidcraft.engine.material.MaterialTable;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Places ships just above flat ground, so that they are set down on it or fall on it. */
public final class Landing {

    /** How far above the ground a ship starts, and how far above the ship under her. */
    public static final double GAP = 0.02;

    private static final WorldVector DOWN = new WorldVector(0, -1, 0);

    private Landing() {
    }

    /** One ship in some attitude, coming straight down at a speed. */
    public static Scene one(String title, LabFeet ship, Rotation turn, double speed, LabGround ground,
            MaterialTable table, int steps) {
        double below = Approach.reach(ship.hull(), table, turn, DOWN);
        BodyMotion start = BodyMotion.still(new WorldPoint(0, below + GAP, 0), turn).moving(DOWN.scaled(speed));
        return onGround(title, List.of(body(ship, "", start)), ground, table, steps);
    }

    /** A level ship with others on her back, all coming down at one speed. Each has her place on the one before. */
    public static Scene stack(String title, LabFeet lowest, List<LabHull> others, List<Seat> seats, double speed,
            LabGround ground, MaterialTable table, int steps) {
        return supported(title, lowest, others.stream().map(LabFeet::none).toList(), seats, speed, ground,
                table, steps);
    }

    /** Set down both full ships, including any feet between their hulls. */
    public static Scene stack(String title, Stack stack, double speed, LabGround ground, MaterialTable table,
            int steps) {
        return supported(title, stack.lowest(), List.of(stack.riding()), List.of(stack.seat()), speed, ground, table,
                steps);
    }

    private static Scene supported(String title, LabFeet lowest, List<LabFeet> others, List<Seat> seats,
            double speed, LabGround ground, MaterialTable table, int steps) {
        WorldPoint at = new WorldPoint(0, Approach.reach(lowest.hull(), table, Rotation.IDENTITY, DOWN) + GAP, 0);
        List<LabBody> bodies = new ArrayList<>(List.of(body(lowest, "", level(at, speed))));
        for (int index = 0; index < others.size(); index++) {
            Seat seat = seats.get(index);
            at = at.plus(new WorldVector(seat.x(), seat.height() + GAP, seat.z()));
            bodies.add(body(others.get(index), " (" + (index + 2) + ")", level(at, speed)));
        }
        return onGround(title, bodies, ground, table, steps);
    }

    private static BodyMotion level(WorldPoint at, double speed) {
        return BodyMotion.still(at, Rotation.IDENTITY).moving(DOWN.scaled(speed));
    }

    /** Ships over flat ground with gravity on. The first of them is the one that is to meet the ground. */
    public static Scene onGround(String title, List<LabBody> bodies, LabGround ground, MaterialTable table,
            int steps) {
        Meeting meeting = new Meeting(bodies.get(0).name(), Optional.empty(), DOWN);
        return new Scene(title, table, RegionConfig.STANDARD, bodies, List.of(meeting), ground, ground.top(),
                List.of(Gravity.DOWN), steps);
    }

    private static LabBody body(LabFeet ship, String number, BodyMotion start) {
        return new LabBody(ship.hull().name() + number, BodyKind.HULL, ship.hull(), start, ship.feet());
    }
}
