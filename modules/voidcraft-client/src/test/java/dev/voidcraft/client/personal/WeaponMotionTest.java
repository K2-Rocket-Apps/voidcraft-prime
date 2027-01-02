package dev.voidcraft.client.personal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.personal.PhaserHold.Rot;
import dev.voidcraft.client.personal.PhaserHold.Vec;
import dev.voidcraft.client.personal.WeaponMotion.Drive;
import dev.voidcraft.client.personal.WeaponMotion.Feel;
import dev.voidcraft.client.personal.WeaponMotion.Pose;
import dev.voidcraft.model.personal.PersonalWeaponFamily;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * A held weapon moves the way a hand moves it: nothing about it jumps from one frame to the next, whatever the holder
 * does and whenever the server's answer arrives, and it never waits for the next tick to move.
 */
class WeaponMotionTest {

    /** Frames drawn in a tick at 240 frames a second. */
    private static final int FRAMES = 12;

    private static Drive still() {
        return new Drive(0, true, 0, 0, false, false, false, false, false, false, false, 0, 0, 0);
    }

    private static Drive aiming(boolean aim) {
        return new Drive(0, true, 0, 0, false, aim, false, false, false, false, false, 0, 0, 0);
    }

    private static Drive turning(double yaw) {
        return new Drive(0, true, 0, 0, false, false, false, false, false, false, false, 0, yaw, 0);
    }

    private static PersonalWeaponFamily family(Feel feel) {
        return feel == Feel.PISTOL ? PersonalWeaponFamily.PISTOL : PersonalWeaponFamily.RIFLE;
    }

    /** What a camera would see of the weapon: where its muzzle is, in blocks, and which way it points. */
    private record Seen(Vec muzzle, Vec barrel) {
        static Seen of(Vec muzzle, Rot rotation) {
            return new Seen(muzzle, rotation.apply(new Vec(0, 0, -1)));
        }

        double turned(Seen other) {
            return Math.toDegrees(Math.atan2(barrel.cross(other.barrel).length(), barrel.dot(other.barrel)));
        }

        double moved(Seen other) {
            return muzzle.minus(other.muzzle).length();
        }
    }

    private static Seen first(Feel feel, Pose pose) {
        var hold = feel == Feel.HEAVY ? PhaserHold.axFirst(pose, false)
                : PhaserHold.firstPerson(family(feel), pose, false);
        return Seen.of(hold.muzzle(), hold.rotation());
    }

    private static Seen outside(Feel feel, Pose pose) {
        var hold = feel == Feel.HEAVY ? PhaserHold.axThird(pose, 0, 0, 2, false)
                : PhaserHold.thirdPerson(family(feel), pose, 0, 0, 2, false);
        return Seen.of(hold.muzzle().times(1 / 16.0), hold.rotation());
    }

    /** Where the other arm is seen: the way it points, hanging at the side until it comes to the weapon. */
    private static Vec otherArm(Feel feel, Pose pose) {
        var hold = feel == Feel.HEAVY ? PhaserHold.axThird(pose, 0, 0, 2, false)
                : PhaserHold.thirdPerson(family(feel), pose, 0, 0, 2, false);
        double w = hold.leftWeight();
        return Rot.aboutY(w * hold.left().yRot()).times(Rot.aboutX(w * hold.left().xRot())).apply(new Vec(0, 1, 0));
    }

    private static double between(Vec a, Vec b) {
        return Math.toDegrees(Math.atan2(a.cross(b).length(), a.dot(b)));
    }

    /**
     * Ten seconds of everything at once: walk, sprint, jump, stop, sidestep, sweep the view, aim, fire aimed, fire
     * fast from the hip between two ticks, overheat and change the cell.
     */
    private static Drive script(int t, double pace, int lastShot) {
        boolean air = t >= 84 && t < 96;
        boolean sprint = t >= 60 && t < 100;
        double strafe = t >= 104 && t < 112 ? 1 : t >= 112 && t < 120 ? -1 : 0;
        double yaw = t >= 120 && t < 136 ? 60 * Math.sin((t - 120) * Math.PI / 8) : 0;
        return new Drive(pace, !air, air ? 0.42 - 0.08 * (t - 84) : 0, strafe, sprint, t >= 140 && t < 160, t > 220,
                t - lastShot < 16, t >= 200 && t < 212, t >= 182 && t < 195, t >= 196 && t < 216, t / 260.0, yaw,
                yaw * 0.3);
    }

    @ParameterizedTest
    @EnumSource(Feel.class)
    void nothingJumpsBetweenTwoFrames(Feel feel) {
        WeaponMotion motion = new WeaponMotion(feel);
        double pace = 0;
        double stride = 0;
        int lastShot = -100;
        Seen hand = null;
        Seen body = null;
        Vec arm = null;
        int walking = 0;
        int frozen = 0;
        for (int t = 0; t < 260; t++) {
            boolean moving = t >= 20 && t < 100 || t >= 104 && t < 120;
            double before = pace;
            pace += ((moving ? 1 : 0) - pace) * 0.4;
            motion.step(script(t, pace, lastShot));
            for (int frame = 0; frame < FRAMES; frame++) {
                double moment = frame / (double) FRAMES;
                if ((t == 150 || t == 168 || t == 172 || t == 176) && frame == 7) {
                    motion.fire(1.0);
                    lastShot = t;
                }
                Pose pose = motion.sample(moment, stride + (before + (pace - before) * moment) * moment * 0.45,
                        t + moment, 1, 1);
                motion.shown(moment);
                Seen nowHand = first(feel, pose);
                Seen nowBody = outside(feel, pose);
                Vec nowArm = otherArm(feel, pose);
                if (hand != null) {
                    String where = feel + " at tick " + t + " frame " + frame;
                    assertTrue(nowHand.turned(hand) < 2.0,
                            "first person turned " + nowHand.turned(hand) + ", " + where);
                    assertTrue(nowBody.turned(body) < 2.6, "outside turned " + nowBody.turned(body) + ", " + where);
                    assertTrue(between(nowArm, arm) < 4.0, "other arm turned " + between(nowArm, arm) + ", " + where);
                    assertTrue(nowHand.moved(hand) < 0.05, "first person moved " + nowHand.moved(hand) + ", " + where);
                    assertTrue(nowBody.moved(body) < 0.06, "outside moved " + nowBody.moved(body) + ", " + where);
                    if (t > 30 && t < 58) {
                        walking++;
                        frozen += nowHand.moved(hand) < 1e-5 ? 1 : 0;
                    }
                }
                hand = nowHand;
                body = nowBody;
                arm = nowArm;
            }
            stride += pace * 0.45;
        }
        assertTrue(frozen * 20 < walking, feel + " stood still for " + frozen + " of " + walking + " walking frames");
    }

    @ParameterizedTest
    @EnumSource(Feel.class)
    void interruptingATickDoesNotChangeWhereItGoes(Feel feel) {
        double[] ends = new double[3];
        int[] frames = {2, 6, 24};
        for (int i = 0; i < frames.length; i++) {
            WeaponMotion motion = new WeaponMotion(feel);
            double most = 0;
            for (int t = 0; t < 12; t++) {
                motion.step(aiming(true));
                for (int frame = 0; frame < frames[i]; frame++) {
                    motion.shown(frame / (double) frames[i]);
                    // Every one of these closes the curve there and opens it again; only one is a shot.
                    motion.ready();
                    motion.fire(t == 3 && frame * 2 == frames[i] ? 1.0 : 0.0);
                    Pose now = motion.sample(0.5, 0, 0, 1, 1);
                    most = Math.max(most, frame * 2 == frames[i] ? now.kick() + now.climb() : 0);
                }
            }
            assertTrue(most > 0.1, "the shot is seen");
            Pose end = motion.sample(1, 0, 0, 1, 1);
            ends[i] = most + end.aim() + end.brace() + end.kick() + end.climb();
        }
        assertEquals(ends[0], ends[1], 1e-9);
        assertEquals(ends[0], ends[2], 1e-9);
    }

    @ParameterizedTest
    @EnumSource(Feel.class)
    void aimingArrivesAndLeavesCompletely(Feel feel) {
        WeaponMotion motion = new WeaponMotion(feel);
        motion.step(aiming(true));
        for (int t = 0; t < 5; t++) {
            motion.step(aiming(true));
        }
        assertTrue(PersonalWeaponPose.smooth(motion.aim(0)) > 0.95,
                "at the eye within a quarter of a second: " + motion.aim(0));
        for (int t = 0; t < 20; t++) {
            motion.step(aiming(true));
        }
        assertEquals(1.0, motion.aim(0), 0.0, "exactly, or the scope never opens");
        for (int t = 0; t < 25; t++) {
            motion.step(aiming(false));
        }
        assertEquals(0.0, motion.aim(0), 0.0, "exactly, or the sight never closes");
    }

    @ParameterizedTest
    @EnumSource(Feel.class)
    void aShotAddsToTheLastOneAndTheKickStaysInTheHands(Feel feel) {
        WeaponMotion motion = new WeaponMotion(feel);
        motion.step(still());
        motion.fire(1.0);
        double single = 0;
        for (int i = 0; i <= 100; i++) {
            single = Math.max(single, motion.sample(i / 100.0, 0, 0, 1, 1).kick());
        }
        double most = single;
        for (int t = 0; t < 30; t++) {
            double before = motion.sample(0.5, 0, 0, 1, 1).kick();
            motion.shown(0.5);
            motion.fire(1.0);
            assertEquals(before, motion.sample(0.5, 0, 0, 1, 1).kick(), 1e-9, "a shot moves it, it does not place it");
            for (int i = 50; i <= 100; i++) {
                most = Math.max(most, motion.sample(i / 100.0, 0, 0, 1, 1).kick());
            }
            motion.step(still());
        }
        assertTrue(most > single, "fast fire builds up");
        assertTrue(most < 2.2, "but not out of the hands: " + most);
        for (int t = 0; t < 40; t++) {
            motion.step(still());
        }
        Pose rest = motion.sample(0, 0, 0, 1, 1);
        assertEquals(0.0, rest.kick(), 1e-9);
        assertEquals(0.0, rest.climb(), 1e-9);
    }

    @Test
    void aHeavierShotKicksHarder() {
        assertTrue(PersonalWeaponPose.kick(12) > PersonalWeaponPose.kick(3));
        WeaponMotion weak = new WeaponMotion(Feel.PISTOL);
        WeaponMotion strong = new WeaponMotion(Feel.PISTOL);
        weak.fire(PersonalWeaponPose.kick(3));
        strong.fire(PersonalWeaponPose.kick(12));
        assertTrue(strong.sample(0.8, 0, 0, 1, 1).kick() > weak.sample(0.8, 0, 0, 1, 1).kick());
    }

    @ParameterizedTest
    @EnumSource(Feel.class)
    void itTrailsATurnAndCatchesUp(Feel feel) {
        WeaponMotion motion = new WeaponMotion(feel);
        double yaw = 0;
        motion.step(turning(yaw));
        for (int t = 0; t < 8; t++) {
            motion.step(turning(yaw += 10));
        }
        double trailing = motion.sample(0, 0, 0, 1, 1).pan();
        assertTrue(trailing > 1.0, "turning right leaves the muzzle to the left: " + trailing);
        assertTrue(trailing < 4.0, "a little: " + trailing);
        // Across the seam where the yaw wraps, the same turn is the same turn.
        for (int t = 0; t < 40; t++) {
            motion.step(turning(yaw));
        }
        motion.step(turning(yaw + 358));
        motion.step(turning(yaw + 358));
        assertTrue(Math.abs(motion.sample(0, 0, 0, 1, 1).pan()) < 1.0, "a wrapped yaw is not a spin");
        for (int t = 0; t < 40; t++) {
            motion.step(turning(yaw + 358));
        }
        assertEquals(0.0, motion.sample(0, 0, 0, 1, 1).pan(), 1e-9);
    }

    @Test
    void stairsAreWalkedAndAJumpIsLanded() {
        WeaponMotion stairs = new WeaponMotion(Feel.RIFLE);
        double most = 0;
        for (int t = 0; t < 40; t++) {
            stairs.step(new Drive(1, t % 3 == 0, -0.15, 0, false, false, false, false, false, false, false, 0, 0, 0));
            most = Math.max(most, Math.abs(stairs.sample(0.5, 0, 0, 1, 1).lift()));
        }
        assertEquals(0.0, most, 1e-9, "a step down is not a fall");
        WeaponMotion jump = new WeaponMotion(Feel.RIFLE);
        for (int t = 0; t < 12; t++) {
            jump.step(new Drive(0, false, 0.42 - 0.08 * t, 0, false, false, false, false, false, false, false, 0, 0,
                    0));
        }
        double falling = jump.sample(0, 0, 0, 1, 1).lift();
        for (int t = 0; t < 2; t++) {
            jump.step(still());
        }
        assertTrue(falling > 0.1, "it floats up as the holder falls: " + falling);
        assertTrue(jump.sample(0, 0, 0, 1, 1).lift() < 0, "and dips as they land");
    }

    @ParameterizedTest
    @EnumSource(Feel.class)
    void aDrawnWeaponComesUpFromBelowAndAPutAwayOneGoesDown(Feel feel) {
        WeaponMotion motion = new WeaponMotion(feel);
        motion.draw(1);
        motion.step(still());
        double previous = PersonalWeaponPose.firstPerson(feel, motion.sample(0, 0, 0, 1, 1)).y();
        assertTrue(previous < -0.4, "out of sight: " + previous);
        for (int t = 0; t < 30; t++) {
            motion.step(still());
            double y = PersonalWeaponPose.firstPerson(feel, motion.sample(0, 0, 0, 1, 1)).y();
            assertTrue(y >= previous - 1e-9, "rising at tick " + t);
            previous = y;
        }
        assertEquals(0.0, previous, 1e-9);
        motion.lower(0);
        for (int t = 0; t < 4; t++) {
            motion.coast();
        }
        assertTrue(PersonalWeaponPose.firstPerson(feel, motion.sample(0, 0, 0, 1, 1)).y() < -0.45, "gone again");
    }

    @Test
    void theHeavyHoldKeepsBothHandsAndStaysClearOfTheEye() {
        WeaponMotion motion = new WeaponMotion(Feel.HEAVY);
        double pace = 0;
        for (int t = 0; t < 180; t++) {
            pace += ((t < 100 ? 1 : 0) - pace) * 0.4;
            motion.step(script(t, pace, t > 145 ? 150 : -100));
            Pose pose = motion.sample(0.5, t * 0.4, t, 1, 1);
            var hold = PhaserHold.axFirst(pose, false);
            assertNotNull(hold.left());
            assertTrue(hold.muzzle().y() < -0.04, "the muzzle crosses the eye at tick " + t + ": " + hold.muzzle());
            var offset = PersonalWeaponPose.firstPerson(Feel.HEAVY, pose);
            assertTrue(Math.abs(offset.yaw()) < 14, "yaw " + offset.yaw() + " at tick " + t);
            assertTrue(Math.abs(offset.pitch()) < 9, "pitch " + offset.pitch() + " at tick " + t);
            for (double pitch : new double[] {-0.9, 0, 0.9}) {
                var body = PhaserHold.axThird(pose, 0, pitch, 2, false);
                Vec miss = body.left().pointAlong(1, 10).minus(body.model(body.anchors().support()));
                assertTrue(miss.length() < 1.8, "the support hand is off by " + miss.length() + " at tick " + t);
            }
        }
    }

    @ParameterizedTest
    @EnumSource(Feel.class)
    void stepsAndHeatDoNotTurnABracedWeaponOffTheLook(Feel feel) {
        for (double stride = 0; stride < 2 * Math.PI; stride += 0.3) {
            Pose braced = new Pose(0, 1, 0, 1, 0, 1, 0, 1, 0, 0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0, stride, 0);
            Pose calm = new Pose(0, 1, 0, 1, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0);
            assertEquals(0.0, first(feel, braced).turned(first(feel, calm)), 1e-9, "in the hand");
            assertEquals(0.0, outside(feel, braced).turned(outside(feel, calm)), 1e-9, "from outside");
        }
    }

    @ParameterizedTest
    @EnumSource(Feel.class)
    void aLeftHandTrailsTheSameWayAsARightHand(Feel feel) {
        WeaponMotion motion = new WeaponMotion(feel);
        motion.step(turning(0));
        double level = first(feel, motion.sample(0, 0, 0, 1, 1)).barrel().x();
        double yaw = 0;
        for (int t = 0; t < 8; t++) {
            motion.step(turning(yaw += 10));
        }
        Pose pose = motion.sample(0, 0, 0, 1, 1);
        double right = first(feel, pose).barrel().x() - level;
        double left = -first(feel, pose.mirrored()).barrel().x() + level;
        assertTrue(right < -0.02, "turning right, a right-handed muzzle is left behind to the left: " + right);
        assertTrue(left < -0.02, "and a left-handed one too: " + left);
    }

    @Test
    void motionThatWasSwitchedOffIsNotShown() {
        WeaponMotion motion = new WeaponMotion(Feel.RIFLE);
        for (int t = 0; t < 10; t++) {
            motion.step(new Drive(1, true, 0, 1, false, false, false, false, true, false, false, 0, t * 9, t * 4));
        }
        var calm = PersonalWeaponPose.firstPerson(Feel.RIFLE, motion.sample(0.5, 0.3, 77, 0, 0));
        var other = PersonalWeaponPose.firstPerson(Feel.RIFLE, motion.sample(0.5, 2.1, 12, 0, 0));
        assertEquals(calm, other, "with steps and sway off, neither the stride nor the clock moves it");
    }
}
