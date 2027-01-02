package dev.voidcraft.model.fighter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** The Halcyon fighter's own flight law (ADR-0196). */
class FighterCraftTest {

    private static FighterInput input(Rotation aim, double lever) {
        return new FighterInput(aim, lever, 0, 0, 0, false, false, false, true, false);
    }

    private static FighterInput boost(Rotation aim) {
        return new FighterInput(aim, 0.5, 0, 0, 0, true, false, false, true, false);
    }

    private static Rotation yaw(double degrees) {
        return Rotation.ofAxisAngle(0, 1, 0, Math.toRadians(degrees));
    }

    private static double off(FighterCraft craft, Rotation aim) {
        return Math.toDegrees(FighterMath.angle(craft.attitude().rotate(FighterMath.NOSE),
                aim.rotate(FighterMath.NOSE)));
    }

    @ParameterizedTest
    @EnumSource(FighterStyle.class)
    @DisplayName("the nose comes onto the aim, stays there and does not swing past it")
    void noseSettles(FighterStyle style) {
        FighterCraft craft = new FighterCraft(style.tuning(), Rotation.IDENTITY);
        Rotation aim = yaw(25);
        double past = 0;
        for (int i = 0; i < 120; i++) {
            craft.fly(input(aim, 0.5), 1 / 60.0);
            double yaw = Math.toDegrees(Math.atan2(craft.attitude().rotate(FighterMath.NOSE).x(),
                    craft.attitude().rotate(FighterMath.NOSE).z()));
            past = Math.max(past, yaw - 25);
        }
        assertTrue(off(craft, aim) < 0.3, "off " + off(craft, aim));
        assertTrue(past < 1.5, "overshot by " + past);
    }

    @ParameterizedTest
    @EnumSource(FighterStyle.class)
    @DisplayName("she turns best at her corner speed, worse at full speed and worst under boost")
    void speedAndTurnTrade(FighterStyle style) {
        FighterStyle.Tuning t = style.tuning();
        double corner = FighterCraft.turnRate(t, t.corner());
        assertTrue(corner > FighterCraft.turnRate(t, 0));
        assertTrue(corner > 1.25 * FighterCraft.turnRate(t, t.max()));
        assertTrue(FighterCraft.turnRate(t, t.max()) > 1.3 * FighterCraft.turnRate(t, t.boost()));
        assertEquals(Math.toRadians(t.turn()), corner, 1e-9);
    }

    @ParameterizedTest
    @EnumSource(FighterStyle.class)
    @DisplayName("boost is fast, runs out, locks out and comes back")
    void boostRunsOut(FighterStyle style) {
        FighterCraft craft = new FighterCraft(style.tuning(), Rotation.IDENTITY);
        double top = 0;
        double lasted = 0;
        for (int i = 0; i < 600 && !craft.locked(); i++) {
            craft.fly(boost(Rotation.IDENTITY), 1 / 60.0);
            top = Math.max(top, craft.speed());
            lasted += 1 / 60.0;
        }
        assertTrue(top > style.tuning().max() * 1.3, "top " + top);
        assertEquals(FighterCraft.FULL / style.tuning().drain(), lasted, 0.1);
        craft.fly(boost(Rotation.IDENTITY), 0.5);
        assertFalse(craft.boosting(), "an empty tank must not boost");
        for (int i = 0; i < 600; i++) {
            craft.fly(input(Rotation.IDENTITY, 0.5), 1 / 60.0);
        }
        assertFalse(craft.locked());
        assertTrue(craft.speed() <= style.tuning().max() * 0.5 + 1, "she slows again: " + craft.speed());
    }

    @Test
    @DisplayName("arcade goes where it points, sim-lite slides")
    void stylesDiffer() {
        double[] slip = new double[2];
        int i = 0;
        for (FighterStyle style : List.of(FighterStyle.ARCADE, FighterStyle.SIM_LITE)) {
            FighterCraft craft = new FighterCraft(style.tuning(), Rotation.IDENTITY);
            craft.velocity(new WorldVector(0, 0, 80));
            for (int k = 0; k < 60; k++) {
                craft.fly(input(FighterMath.turned(craft.attitude(), 0, 0.5, 0), 0.9), 1 / 60.0);
            }
            slip[i++] = Math.toDegrees(FighterMath.angle(craft.attitude().rotate(FighterMath.NOSE), craft.velocity()));
        }
        assertTrue(slip[1] > slip[0] + 8, "arcade slid " + slip[0] + ", sim-lite " + slip[1]);
    }

    @Test
    @DisplayName("flight assist off: she coasts while the nose turns free, and thrust adds to her course")
    void assistOff() {
        FighterCraft craft = new FighterCraft(FighterStyle.SIM_LITE.tuning(), Rotation.IDENTITY);
        craft.velocity(new WorldVector(0, 0, 60));
        FighterInput coast = new FighterInput(yaw(90), 1, 0, 0, 0, false, false, false, false, false);
        for (int i = 0; i < 180; i++) {
            craft.fly(coast, 1 / 60.0);
        }
        assertEquals(60, craft.velocity().z(), 0.01);
        assertTrue(off(craft, yaw(90)) < 1);
        craft.fly(new FighterInput(yaw(90), 1, 1, 0, 0, false, false, false, false, false), 1);
        assertEquals(32, craft.velocity().x(), 1);
        assertEquals(60, craft.velocity().z(), 2);
    }

    @Test
    @DisplayName("a drift keeps her course while the nose swings round faster")
    void drift() {
        FighterCraft drifting = new FighterCraft(FighterStyle.DOGFIGHT.tuning(), Rotation.IDENTITY);
        FighterCraft turning = new FighterCraft(FighterStyle.DOGFIGHT.tuning(), Rotation.IDENTITY);
        for (FighterCraft craft : List.of(drifting, turning)) {
            craft.velocity(new WorldVector(0, 0, 100));
            for (int i = 0; i < 48; i++) {
                craft.fly(new FighterInput(FighterMath.turned(craft.attitude(), 0, 0.38, 0), 0.9, 0, 0, 0, false,
                        false, craft == drifting, true, false), 1 / 60.0);
            }
        }
        assertTrue(drifting.velocity().z() > 90, "her course changed: " + drifting.velocity());
        double a = FighterMath.angle(drifting.attitude().rotate(FighterMath.NOSE), new WorldVector(0, 0, 1));
        double b = FighterMath.angle(turning.attitude().rotate(FighterMath.NOSE), new WorldVector(0, 0, 1));
        assertTrue(a > b * 1.2, "drifting turned " + a + ", gripping " + b);
    }

    @Test
    @DisplayName("a flip faces her the other way in a little over half a second, costs boost and has to wait")
    void flip() {
        FighterCraft craft = new FighterCraft(FighterStyle.DOGFIGHT.tuning(), Rotation.IDENTITY);
        craft.velocity(new WorldVector(0, 0, 80));
        Rotation back = yaw(179);
        FighterInput flip = new FighterInput(back, 0.5, 0, 0, 0, false, false, false, true, true);
        for (int i = 0; i < 36; i++) {
            craft.fly(flip, 1 / 60.0);
        }
        assertTrue(off(craft, back) < 12, "off " + off(craft, back));
        assertTrue(craft.velocity().z() > 70, "she flies on backwards");
        assertTrue(craft.energy() <= 70);
        assertFalse(craft.canFlip());
        FighterCraft arcade = new FighterCraft(FighterStyle.ARCADE.tuning(), Rotation.IDENTITY);
        assertFalse(arcade.canFlip());
    }

    @Test
    @DisplayName("sixty small steps and twenty large ones fly the same, so the client's copy stays with the server")
    void stepsAgree() {
        for (FighterStyle style : FighterStyle.values()) {
            FighterCraft client = new FighterCraft(style.tuning(), Rotation.IDENTITY);
            FighterCraft server = new FighterCraft(style.tuning(), Rotation.IDENTITY);
            FighterInput in = input(FighterMath.turned(yaw(20), 0.2, 0, 0), 0.8);
            for (int i = 0; i < 20; i++) {
                server.fly(in, 0.05);
                for (int k = 0; k < 6; k++) {
                    client.fly(in, 0.05 / 6);
                }
                double apart = Math.toDegrees(FighterMath.error(client.attitude(), server.attitude()).length());
                assertTrue(apart < 2.5, style + " drew " + apart + " degrees apart at tick " + i);
            }
        }
    }

    @Test
    @DisplayName("the lead point is where a shot meets a target that holds its course")
    void lead() {
        WorldVector offset = new WorldVector(0, 0, 200);
        WorldVector moving = new WorldVector(80, 0, 0);
        WorldVector aim = FighterMath.lead(offset, moving, FighterGuns.SHOT_SPEED);
        double t = aim.length() / FighterGuns.SHOT_SPEED;
        assertEquals(offset.x() + moving.x() * t, aim.x(), 1e-6);
        assertEquals(200, aim.z(), 1e-6);
        assertEquals(offset, FighterMath.lead(offset, new WorldVector(0, 0, 500), FighterGuns.SHOT_SPEED));
    }

    @Test
    @DisplayName("the aim is held within its cone of the nose, and its roll is kept")
    void cone() {
        Rotation held = FighterMath.withinCone(yaw(80), Rotation.IDENTITY, Math.toRadians(30));
        assertEquals(30, Math.toDegrees(FighterMath.angle(held.rotate(FighterMath.NOSE),
                new WorldVector(0, 0, 1))), 1e-6);
        assertEquals(yaw(10), FighterMath.withinCone(yaw(10), Rotation.IDENTITY, Math.toRadians(30)));
    }

    @Test
    @DisplayName("a held trigger overheats the guns; bursts do not")
    void heat() {
        FighterGuns held = new FighterGuns(1);
        int shots = 0;
        for (int i = 0; i < 400 && !held.jammed(); i++) {
            held.cool();
            shots += held.fire() ? 1 : 0;
        }
        assertTrue(held.jammed() && shots > 30 && shots < 60, "jammed after " + shots);
        FighterGuns bursts = new FighterGuns(1);
        for (int i = 0; i < 1200; i++) {
            bursts.cool();
            if (i % 40 < 20) {
                bursts.fire();
            }
        }
        assertFalse(bursts.jammed());
    }

    @Test
    @DisplayName("the course closes on itself, and only a move through a ring counts")
    void rings() {
        List<RingCourse.Ring> rings = RingCourse.round(new WorldPoint(0, 128, 0));
        assertEquals(RingCourse.RINGS, rings.size());
        for (RingCourse.Ring ring : rings) {
            WorldPoint before = ring.centre().plus(ring.facing().scaled(-5));
            WorldPoint after = ring.centre().plus(ring.facing().scaled(5));
            assertTrue(ring.crossed(before, after));
            assertFalse(ring.crossed(before, ring.centre().plus(ring.facing().scaled(-1))));
            WorldVector aside = FighterMath.unit(ring.facing().cross(new WorldVector(0, 1, 0))).scaled(30);
            assertFalse(ring.crossed(before.plus(aside), after.plus(aside)));
        }
    }
}
