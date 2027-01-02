package dev.voidcraft.client.personal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.personal.PhaserHold.Arm;
import dev.voidcraft.client.personal.PhaserHold.FirstPerson;
import dev.voidcraft.client.personal.PhaserHold.Rot;
import dev.voidcraft.client.personal.PhaserHold.ThirdPerson;
import dev.voidcraft.client.personal.PhaserHold.Vec;
import dev.voidcraft.model.personal.PersonalWeaponFamily;
import org.junit.jupiter.api.Test;

/**
 * ADR-0149 Amendment 2: the hold puts the barrel along the look, both hands on the grips, and the beam's origin on
 * the emitter the mesh draws.
 */
class PhaserHoldTest {

    private static final double WIDE = 1.0;

    /** A weapon up and steady in the hands. */
    private record Held(PersonalWeaponFamily family, WeaponMotion.Pose pose) {
    }

    private static Held at(PersonalWeaponFamily family, double aim) {
        return moving(family, aim, 0.0, 0.0);
    }

    private static ThirdPerson third(Held held, double headYaw, double headPitch, double shoulderY, boolean slim) {
        return PhaserHold.thirdPerson(held.family(), held.pose(), headYaw, headPitch, shoulderY, slim);
    }

    private static FirstPerson first(Held held, boolean slim) {
        return PhaserHold.firstPerson(held.family(), held.pose(), slim);
    }

    private static Vec forwardOf(Rot meshToSpace) {
        // The barrel runs along the mesh's -z.
        return meshToSpace.apply(new Vec(0.0, 0.0, -1.0));
    }

    /** Where an arm's hand is on its centre line, nearest the target, and how far the target is from it. */
    private static double miss(Arm arm, Vec target, double centreX) {
        Vec origin = arm.pointAlong(centreX, 0.0);
        Vec axis = arm.pointAlong(centreX, 1.0).minus(origin);
        double down = target.minus(origin).dot(axis) / axis.dot(axis);
        down = Math.max(PhaserHold.HAND_NEAR, Math.min(PhaserHold.HAND_FAR, down));
        return arm.pointAlong(centreX, down).minus(target).length();
    }

    @Test
    void theArmSolverIsModelPartsOwnRotationBackwards() {
        // Vanilla's bow pose: an arm straight ahead is xRot -pi/2, yRot 0.
        Arm ahead = PhaserHold.solveArm(new Vec(-5.0, 2.0, 0.0), new Vec(-6.0, 2.0, -9.0), -WIDE);
        assertEquals(-Math.PI / 2.0, ahead.xRot(), 1e-9);
        assertEquals(0.0, ahead.yRot(), 1e-9);
        assertEquals(1.0, ahead.yScale(), 1e-9);
        // An arm hanging is xRot 0 (pointing down +y).
        Arm hanging = PhaserHold.solveArm(new Vec(-5.0, 2.0, 0.0), new Vec(-6.0, 11.0, 0.0), -WIDE);
        assertEquals(0.0, hanging.xRot(), 1e-6);
        // Any reachable point lies on the solved arm.
        Vec target = new Vec(2.0, 5.0, -6.0);
        Arm across = PhaserHold.solveArm(new Vec(5.0, 2.0, 0.0), target, WIDE);
        assertTrue(miss(across, target, WIDE) < 1e-3, "the target is on the arm");
    }

    @Test
    void thirdPersonBarrelsPointAlongTheLookNotBackwards() {
        for (PersonalWeaponFamily family : PersonalWeaponFamily.values()) {
            ThirdPerson aimed = third(at(family, 1.0), 0.0, 0.0, 2.0, false);
            Vec forward = forwardOf(aimed.rotation());
            assertEquals(-1.0, forward.z(), 1e-9, family + " aimed points forward (model -z)");
            Vec up = aimed.rotation().apply(new Vec(0.0, 1.0, 0.0));
            assertEquals(-1.0, up.y(), 1e-9, family + " is upright (mesh up is model -y)");
            assertTrue(aimed.muzzle().z() < aimed.weaponGrip().z() - 3.0, family + " muzzle ahead of the grip");
            assertEquals(1.0, aimed.rotation().determinant(), 1e-9, "a rotation, not a mirror");

            ThirdPerson ready = third(at(family, 0.0), 0.0, 0.0, 2.0, false);
            Vec low = forwardOf(ready.rotation());
            assertTrue(low.z() < -0.4, family + " at the low ready still points forward");
            assertTrue(low.y() > 0.3, family + " and down");
            assertTrue(Math.abs(low.x()) < 0.05, family + " not off to the side");
        }
    }

    @Test
    void bothHandsAreOnTheRifleAcrossTheLook() {
        for (int pitch = -45; pitch <= 45; pitch += 15) {
            for (int yaw = -40; yaw <= 40; yaw += 20) {
                for (double aim : new double[] {0.0, 0.5, 1.0}) {
                    ThirdPerson hold = third(at(PersonalWeaponFamily.RIFLE, aim),
                            Math.toRadians(yaw), Math.toRadians(pitch), 2.0, false);
                    String where = "pitch " + pitch + " yaw " + yaw + " aim " + aim;
                    assertTrue(miss(hold.right(), hold.weaponGrip(), -WIDE) < 0.05, "right hand on grip, " + where);
                    Vec foregrip = hold.model(hold.anchors().support());
                    assertTrue(miss(hold.left(), foregrip, WIDE) < 0.05, "left hand on foregrip, " + where);
                    assertTrue(hold.right().yScale() <= 1.15 && hold.left().yScale() <= 1.15,
                            "arms at most a little stretched, " + where);
                    assertEquals(1.0, hold.leftWeight(), 1e-9);
                }
            }
        }
    }

    @Test
    void aimedRifleFollowsThePitchOfTheLook() {
        double pitch = Math.toRadians(-30.0);
        ThirdPerson hold = third(at(PersonalWeaponFamily.RIFLE, 1.0), 0.0, pitch, 2.0, false);
        Vec look = Rot.aboutX(pitch).apply(new Vec(0.0, 0.0, -1.0));
        assertEquals(1.0, forwardOf(hold.rotation()).dot(look), 1e-9);
    }

    @Test
    void aPistolsFreeHandJoinsOnlyToAim() {
        ThirdPerson ready = third(at(PersonalWeaponFamily.PISTOL, 0.0), 0.0, 0.0, 2.0, false);
        assertEquals(0.0, ready.leftWeight(), 1e-9, "one-handed at the low ready");
        assertTrue(miss(ready.right(), ready.weaponGrip(), -WIDE) < 0.05, "but the grip is in the hand");
        ThirdPerson aimed = third(at(PersonalWeaponFamily.PISTOL, 1.0), 0.0, 0.0, 2.0, false);
        assertEquals(1.0, aimed.leftWeight(), 1e-9);
        assertTrue(miss(aimed.left(), aimed.model(aimed.anchors().support()), WIDE) < 0.05, "the cupping hand");
    }

    @Test
    void crouchingMovesTheHoldWithTheShoulders() {
        ThirdPerson standing = third(at(PersonalWeaponFamily.RIFLE, 1.0), 0.0, 0.0, 2.0, false);
        ThirdPerson crouched = third(at(PersonalWeaponFamily.RIFLE, 1.0), 0.0, 0.0, 5.2, false);
        assertEquals(3.2, crouched.weaponGrip().y() - standing.weaponGrip().y(), 1e-9);
        assertTrue(miss(crouched.right(), crouched.weaponGrip(), -WIDE) < 0.05);
    }

    @Test
    void aimingLinesTheSightUpOnTheCentreOfTheView() {
        FirstPerson rifle = first(at(PersonalWeaponFamily.RIFLE, 1.0), false);
        Vec eyepiece = rifle.view(rifle.anchors().sight());
        assertEquals(0.0, eyepiece.x(), 1e-9);
        assertEquals(PhaserHold.RIFLE_EYEPIECE.y(), eyepiece.y(), 1e-6);
        assertEquals(1.0, rifle.scoped(), 1e-9, "fully aimed, the rifle is looked through");
        Vec barrel = forwardOf(rifle.rotation());
        assertEquals(-1.0, barrel.z(), 1e-9, "the barrel runs down the look");

        FirstPerson pistol = first(at(PersonalWeaponFamily.PISTOL, 1.0), false);
        Vec sight = pistol.view(pistol.anchors().sight());
        assertEquals(0.0, sight.x(), 1e-9);
        assertTrue(sight.y() < 0.0 && sight.y() > -0.03, "the pistol's sight sits just under the crosshair");
        assertEquals(0.0, pistol.scoped(), 0.0);
    }

    @Test
    void firstPersonHandsCloseOnTheGrips() {
        for (PersonalWeaponFamily family : PersonalWeaponFamily.values()) {
            for (double aim : new double[] {0.0, 0.5, 1.0}) {
                FirstPerson hold = first(at(family, aim), false);
                Vec grip = hold.view(hold.anchors().grip());
                assertTrue(hold.right().hand(-WIDE).minus(grip).length() < 1e-9, family + " right hand on grip");
                if (hold.left() != null && (family == PersonalWeaponFamily.RIFLE || aim == 1.0)) {
                    Vec support = hold.view(hold.anchors().support());
                    assertTrue(hold.left().hand(WIDE).minus(support).length() < 1e-9, family + " support hand");
                    assertEquals(1.0, hold.left().rotation().determinant(), 1e-9);
                }
                assertEquals(1.0, hold.right().rotation().determinant(), 1e-9);
            }
        }
        assertNotNull(first(at(PersonalWeaponFamily.RIFLE, 0.0), false).left(), "rifle: two hands");
        assertNull(first(at(PersonalWeaponFamily.PISTOL, 0.0), false).left(), "pistol: one");
        assertNotNull(first(at(PersonalWeaponFamily.PISTOL, 1.0), false).left(), "aimed: both");
    }

    @Test
    void thePistolsOtherHandComesUpToItFromBelowTheScreen() {
        double before = Double.POSITIVE_INFINITY;
        for (int i = 1; i <= 100; i++) {
            FirstPerson hold = first(at(PersonalWeaponFamily.PISTOL, i / 100.0), false);
            Vec hand = hold.left().hand(WIDE);
            double away = hand.minus(hold.view(hold.anchors().support())).length();
            if (i == 1) {
                // The hand pass sees 35 degrees down.
                assertTrue(hand.y() < Math.tan(Math.toRadians(35.0)) * hand.z(), "out of sight: " + hand);
            } else {
                assertTrue(away < before && before - away < 0.03, "nearer, and no jump: " + before + " to " + away);
            }
            before = away;
        }
        assertEquals(0.0, before, 1e-9, "closed on the grip");
    }

    private static Held moving(PersonalWeaponFamily family, double aim, double walk, double sprint) {
        return new Held(family, new WeaponMotion.Pose(aim, aim, aim, Math.min(1.0, 0.8 * walk + sprint), sprint, walk,
                0.0, 1.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0));
    }

    @Test
    void onTheMoveTheRifleIsCarriedMuzzleLeftWithBothHandsOnIt() {
        double previous = 0.0;
        for (double[] motion : new double[][] {{0.5, 0.0}, {1.0, 0.0}, {1.0, 0.5}, {1.0, 1.0}}) {
            Held in = moving(PersonalWeaponFamily.RIFLE, 0.0, motion[0], motion[1]);
            ThirdPerson hold = third(in, 0.0, 0.0, 2.0, false);
            Vec muzzle = forwardOf(hold.rotation());
            String where = "walk " + motion[0] + " sprint " + motion[1];
            // Model +x is the holder's left.
            assertTrue(muzzle.x() > 0.25, "muzzle to the left, " + where + ": " + muzzle);
            // Its heading, ignoring how far a sprint tips it up.
            double heading = Math.atan2(muzzle.x(), -muzzle.z());
            assertTrue(heading >= previous - 1e-9, "the carry deepens with speed, " + where);
            previous = heading;
            assertTrue(miss(hold.right(), hold.weaponGrip(), -WIDE) < 0.05, "right hand on grip, " + where);
            assertTrue(miss(hold.left(), hold.model(hold.anchors().support()), WIDE) < 0.05,
                    "left hand on foregrip, " + where);
            assertTrue(hold.right().yScale() <= PhaserHold.MAX_ARM_SCALE
                    && hold.left().yScale() <= PhaserHold.MAX_ARM_SCALE, "arms within their stretch, " + where);
            FirstPerson view = first(in, false);
            // View -x is the screen's left.
            assertTrue(forwardOf(view.rotation()).x() < -0.2, "first person: muzzle to the left, " + where);
        }
        ThirdPerson sprint = third(moving(PersonalWeaponFamily.RIFLE, 0.0, 1.0, 1.0), 0.0, 0.0, 2.0,
                false);
        assertTrue(forwardOf(sprint.rotation()).y() < 0.0, "at a sprint the muzzle comes up across the chest");
    }

    @Test
    void aimingTakesTheRifleOutOfItsCarry() {
        ThirdPerson aimed = third(moving(PersonalWeaponFamily.RIFLE, 1.0, 1.0, 1.0), 0.0, 0.0, 2.0,
                false);
        assertEquals(-1.0, forwardOf(aimed.rotation()).z(), 1e-9, "aimed on the move, the barrel is on the look");
        assertEquals(0.0, PhaserHold.carry(WeaponMotion.Feel.PISTOL,
                moving(PersonalWeaponFamily.PISTOL, 0.0, 1.0, 1.0).pose()), 0.0,
                "a pistol is not carried");
    }

    @Test
    void aLeftHandedHoldIsTheMirrorImageAndStillARotation() {
        FirstPerson hold = first(at(PersonalWeaponFamily.RIFLE, 0.0), false);
        Rot mirrored = hold.rotation().mirrored();
        assertEquals(1.0, mirrored.determinant(), 1e-9, "no reflection, so faces and normals stay right");
        Vec point = new Vec(0.3, -0.2, -0.7);
        Vec viaMirror = mirrored.apply(point.mirrored()).mirrored();
        assertTrue(viaMirror.minus(hold.rotation().apply(point)).length() < 1e-12, "S R S");
        // The left arm, drawn with the mirrored pivot and rotation and its own (positive) centre line, closes on the
        // mirror image of the right hand's grip.
        PhaserHold.ViewArm right = hold.right();
        PhaserHold.ViewArm left = new PhaserHold.ViewArm(right.pivot().mirrored(), right.rotation().mirrored());
        assertTrue(left.hand(WIDE).minus(right.hand(-WIDE).mirrored()).length() < 1e-12);
    }

    @Test
    void theHipMuzzleIsOnTheWeaponDrawnNotBesideIt() {
        for (PersonalWeaponFamily family : PersonalWeaponFamily.values()) {
            FirstPerson hip = first(at(family, 0.0), false);
            Vec muzzle = hip.muzzle();
            Vec grip = hip.view(hip.anchors().grip());
            assertTrue(muzzle.z() < grip.z(), family + " muzzle in front of the grip");
            assertTrue(muzzle.x() > 0.0 && muzzle.y() < 0.0, family + " in the lower right where it is drawn");
            assertTrue(muzzle.y() > grip.y(), family + " level with the bore, above the hand");
        }
    }
}
