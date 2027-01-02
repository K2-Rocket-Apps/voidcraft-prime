package dev.voidcraft.domain.fighter;

import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.fighter.FighterCraft;
import dev.voidcraft.model.fighter.FighterInput;
import dev.voidcraft.model.fighter.FighterMath;
import dev.voidcraft.model.fighter.FighterStyle;
import dev.voidcraft.model.physics.Wrench;
import dev.voidcraft.model.ship.InertiaTensor;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipKinematics;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayDeque;
import java.util.Deque;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class HullTrackerTest {

    /** The Halcyon's own: 691 tonnes, longer than she is wide. */
    private static final double MASS = 6.91e5;
    private static final double[] INERTIA = {2.6e7, 3.2e7, 9.0e6};

    /** A body in space moved by the impulses alone, each one acting some ticks after it was worked out. */
    private static final class Hull {
        private final Deque<Wrench> coming = new ArrayDeque<>();
        private Rotation at = Rotation.IDENTITY;
        private WorldVector velocity = WorldVector.ZERO;
        private WorldVector spin = WorldVector.ZERO;

        Hull(int late) {
            for (int i = 0; i < late; i++) {
                coming.add(Wrench.ZERO);
            }
        }

        ShipKinematics seen() {
            return new ShipKinematics(new ShipHandle(new ShipKey(1), new ShipEpoch(1)),
                    new ShipFrame(new DimensionKey("voidcraft", "space"), new ModelPoint(0, 0, 0),
                            new WorldPoint(0, 100, 0), at, 1.0), new MassProperties(MASS, new ModelPoint(0, 0, 0)),
                    InertiaTensor.rowMajor(INERTIA[0], 0, 0, 0, INERTIA[1], 0, 0, 0, INERTIA[2]), velocity, spin,
                    new TickStamp(1), 1);
        }

        void tick(Wrench impulse) {
            coming.add(impulse);
            Wrench now = coming.remove();
            velocity = velocity.plus(at.rotate(now.forceNewtons()).scaled(1 / MASS));
            ModelVector turn = now.torqueNewtonMetres();
            spin = spin.plus(at.rotate(new ModelVector(turn.x() / INERTIA[0], turn.y() / INERTIA[1],
                    turn.z() / INERTIA[2])));
            for (int i = 0; i < 3; i++) {
                ModelVector rate = at.unrotate(spin).scaled(1 / 60.0);
                at = FighterMath.turned(at, rate.x(), rate.y(), rate.z());
            }
        }
    }

    private static double[] worst(FighterStyle style, int late) {
        FighterCraft craft = new FighterCraft(style.tuning(), Rotation.IDENTITY);
        Hull hull = new Hull(late);
        HullTracker tracker = new HullTracker();
        double turn = 0;
        double speed = 0;
        for (int tick = 0; tick < 400; tick++) {
            // Hard turns one way and the other, a climb in each, and boost now and then.
            double side = tick / 50 % 2 == 0 ? 1 : -1;
            Rotation aim = FighterMath.turned(craft.attitude(), 0.15, 0.5 * side, 0);
            tracker.observe(hull.seen(), craft);
            craft.fly(new FighterInput(aim, 0.8, 0, 0, 0, tick % 90 > 70, false, false, true, false), 0.05);
            hull.tick(tracker.follow(hull.seen(), craft));
            if (tick > 20) {
                turn = Math.max(turn, tracker.turnedOff());
                speed = Math.max(speed, tracker.missed());
            }
        }
        return new double[] {Math.toDegrees(turn), speed};
    }

    @ParameterizedTest
    @EnumSource(FighterStyle.class)
    @DisplayName("a free hull keeps to her craft through hard turns, whether an impulse acts at once or two ticks late")
    void keepsToTheCraft(FighterStyle style) {
        for (int late = 0; late <= 2; late++) {
            double[] worst = worst(style, late);
            String what = style + " " + late + " tick(s) late: " + worst[0] + " degrees, " + worst[1] + " m/s";
            // Her hardest pull is 10 m/s in one tick, so half of that may be missing at any moment. An impulse acts on
            // the next step in the game; two ticks late is a stalling server, where she may trail but must not swing.
            assertTrue(worst[0] < (late < 2 ? 8 : 12), what);
            assertTrue(worst[1] < (late < 2 ? 5 : 8), what);
        }
    }

    @Test
    @DisplayName("a knock is taken up by the craft instead of fought")
    void aKnockIsKept() {
        FighterCraft craft = new FighterCraft(FighterStyle.ARCADE.tuning(), Rotation.IDENTITY);
        Hull hull = new Hull(1);
        HullTracker tracker = new HullTracker();
        for (int i = 0; i < 10; i++) {
            tracker.observe(hull.seen(), craft);
            craft.fly(FighterInput.stop(craft.attitude()), 0.05);
            hull.tick(tracker.follow(hull.seen(), craft));
        }
        hull.velocity = new WorldVector(0, 80, 0);
        tracker.observe(hull.seen(), craft);
        assertTrue(craft.velocity().minus(hull.velocity).length() < 1e-9);
    }
}
