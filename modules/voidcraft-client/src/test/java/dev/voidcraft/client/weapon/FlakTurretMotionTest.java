package dev.voidcraft.client.weapon;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.weapon.WeaponKind;
import dev.voidcraft.model.weapon.WeaponTuning;
import org.junit.jupiter.api.Test;

/** Issue #716: the flak turret's servo, idle scan, recoil and glow. */
class FlakTurretMotionTest {

    @Test
    void classesDifferInBarrelsSpeedAndRecoilAndElevationMatchesTheArc() {
        FlakTurretMotion.Spec light = FlakTurretMotion.spec(ComponentGrade.LIGHT);
        FlakTurretMotion.Spec standard = FlakTurretMotion.spec(ComponentGrade.STANDARD);
        FlakTurretMotion.Spec capital = FlakTurretMotion.spec(ComponentGrade.CAPITAL);
        assertEquals(1, light.barrels());
        assertEquals(2, standard.barrels());
        assertEquals(3, capital.barrels());
        assertTrue(light.traverseDegreesPerTick() > standard.traverseDegreesPerTick());
        assertTrue(standard.traverseDegreesPerTick() > capital.traverseDegreesPerTick());
        assertTrue(light.recoilPixels() < standard.recoilPixels() && standard.recoilPixels() < capital.recoilPixels());
        assertTrue(capital.recoilReturnTicks() > light.recoilReturnTicks(), "the heavy gun runs out slower");
        // ADR-0174: each larger class carries more barrels on a slower mount.
        assertEquals(4, FlakTurretMotion.spec(ComponentGrade.SUPERCAPITAL).barrels());
        assertEquals(5, FlakTurretMotion.spec(ComponentGrade.STRATEGIC).barrels());
        assertTrue(capital.traverseDegreesPerTick() > FlakTurretMotion.spec(ComponentGrade.SUPERCAPITAL)
                .traverseDegreesPerTick());
        assertTrue(FlakTurretMotion.spec(ComponentGrade.SUPERCAPITAL).traverseDegreesPerTick()
                > FlakTurretMotion.spec(ComponentGrade.STRATEGIC).traverseDegreesPerTick());
        for (ComponentGrade grade : ComponentGrade.values()) {
            double arc = WeaponTuning.forKind(WeaponKind.FLAK, grade).arcToleranceMilliDegrees() / 1000.0;
            assertEquals(90.0 - arc, FlakTurretMotion.spec(grade).minElevationDegrees(), 1e-9,
                    grade + " barrels stop at the arc's edge");
        }
    }

    @Test
    void aimIsYawAboutTheFacingAndElevationClampedToTheArc() {
        FlakTurretMotion.Spec light = FlakTurretMotion.spec(ComponentGrade.LIGHT);
        double[] straightUp = FlakTurretMotion.aim(0, 1, 0, light);
        assertEquals(90.0, straightUp[1], 1e-9);
        double[] east = FlakTurretMotion.aim(1, 1, 0, light);
        assertEquals(90.0, east[0], 1e-9);
        assertEquals(45.0, east[1], 1e-9);
        double[] flat = FlakTurretMotion.aim(0, 0, 1, light);
        assertEquals(0.0, flat[0], 1e-9);
        assertEquals(20.0, flat[1], 1e-9, "below the arc the barrels rest on its edge");
        assertEquals(90.0, FlakTurretMotion.aim(0, 0, 0, light)[1], 1e-9);
    }

    @Test
    void servoSlewsAtTheClassRateTheShortWayRoundAndInterpolates() {
        FlakTurretMotion.Spec capital = FlakTurretMotion.spec(ComponentGrade.CAPITAL);
        FlakTurretMotion.Servo servo = new FlakTurretMotion.Servo();
        servo.step(350.0, 60.0, capital);
        assertEquals(350.0, servo.yaw(1.0), 1e-9, "the first step snaps");
        servo.step(10.0, 70.0, capital);
        assertEquals(355.0, servo.yaw(1.0), 1e-9, "5 deg/tick, across north rather than the long way");
        assertEquals(64.0, servo.elevation(1.0), 1e-9);
        assertEquals(352.5, servo.yaw(0.5), 1e-9);
        assertEquals(62.0, servo.elevation(0.5), 1e-9);
        for (int i = 0; i < 10; i++) {
            servo.step(10.0, 70.0, capital);
        }
        assertEquals(10.0, servo.yaw(1.0), 1e-9);
        assertEquals(70.0, servo.elevation(1.0), 1e-9);
    }

    @Test
    void readingTheServoNeverMovesIt() {
        FlakTurretMotion.Spec light = FlakTurretMotion.spec(ComponentGrade.LIGHT);
        FlakTurretMotion.Servo servo = new FlakTurretMotion.Servo();
        servo.step(0.0, 50.0, light);
        servo.step(90.0, 80.0, light);
        double yaw = servo.yaw(0.3);
        for (int pass = 0; pass < 5; pass++) {
            // The player's view and any number of viewscreen passes read the same frame.
            assertEquals(yaw, servo.yaw(0.3), 1e-12);
        }
    }

    @Test
    void snapPutsTheTurretOnTheShotAtOnce() {
        FlakTurretMotion.Spec capital = FlakTurretMotion.spec(ComponentGrade.CAPITAL);
        FlakTurretMotion.Servo servo = new FlakTurretMotion.Servo();
        servo.step(0.0, 40.0, capital);
        servo.snap(200.0, 80.0);
        assertEquals(200.0, servo.yaw(0.0), 1e-9);
        assertEquals(80.0, servo.elevation(0.0), 1e-9);
    }

    @Test
    void recoilKicksFastReturnsSlowerAndRestsAtBattery() {
        FlakTurretMotion.Spec capital = FlakTurretMotion.spec(ComponentGrade.CAPITAL);
        assertEquals(0.0, FlakTurretMotion.recoil(0.0, capital), 1e-9);
        assertEquals(capital.recoilPixels(), FlakTurretMotion.recoil(capital.recoilBackTicks(), capital), 1e-9);
        double mid = FlakTurretMotion.recoil(capital.recoilBackTicks() + capital.recoilReturnTicks() / 2.0, capital);
        assertTrue(mid > 0.0 && mid < capital.recoilPixels());
        assertEquals(0.0, FlakTurretMotion.recoil(capital.recoilBackTicks() + capital.recoilReturnTicks(), capital),
                1e-9);
        assertEquals(0.0, FlakTurretMotion.recoil(-1.0, capital), 1e-9, "never fired");
        assertEquals(0.0, FlakTurretMotion.housingKick(3.0, FlakTurretMotion.spec(ComponentGrade.LIGHT)), 1e-9,
                "a light mount's housing does not rock");
        assertTrue(FlakTurretMotion.housingKick(capital.recoilBackTicks(), capital) > 0.0);
    }

    @Test
    void heatAndChargeGlowAreBounded() {
        assertEquals(1.0, FlakTurretMotion.heat(0.0), 1e-9);
        assertEquals(0.0, FlakTurretMotion.heat(FlakTurretMotion.HEAT_TICKS), 1e-9);
        assertTrue(FlakTurretMotion.heat(10.0) < FlakTurretMotion.heat(5.0));
        assertTrue(FlakTurretMotion.chargeGlow(0.0, 0.0, true) < FlakTurretMotion.chargeGlow(0.5, 0.0, true));
        assertEquals(1.0, FlakTurretMotion.chargeGlow(1.0, 0.0, true), 1e-9);
        for (double t = 0; t < 80; t += 0.7) {
            double glow = FlakTurretMotion.chargeGlow(1.0, t, false);
            assertTrue(glow > 0.8 && glow <= 1.0);
        }
    }

    @Test
    void barrageShellsLeaveTheirOwnBarrelsAndSingleShotsAlternate() {
        FlakTurretMotion.Spec capital = FlakTurretMotion.spec(ComponentGrade.CAPITAL);
        assertEquals(0, FlakTurretMotion.barrelFor(0, 2, capital));
        assertEquals(1, FlakTurretMotion.barrelFor(1, 0, capital));
        assertEquals(2, FlakTurretMotion.barrelFor(2, 0, capital));
        FlakTurretMotion.Spec standard = FlakTurretMotion.spec(ComponentGrade.STANDARD);
        assertEquals(1, FlakTurretMotion.barrelFor(-1, 3, standard));
        assertEquals(0, FlakTurretMotion.barrelFor(-1, 0, FlakTurretMotion.spec(ComponentGrade.LIGHT)));
    }

    @Test
    void idleScanStaysInsideTheArcAndHoldsStillUnderReducedMotion() {
        FlakTurretMotion.Spec light = FlakTurretMotion.spec(ComponentGrade.LIGHT);
        for (double t = 0; t < 400; t += 3.3) {
            double elevation = FlakTurretMotion.idleElevation(t, 42L, light, false);
            assertTrue(elevation >= light.minElevationDegrees() && elevation <= 90.0);
        }
        assertEquals(FlakTurretMotion.idleYaw(0.0, 42L, light, true), FlakTurretMotion.idleYaw(99.0, 42L, light, true),
                1e-9);
        assertTrue(Math.abs(FlakTurretMotion.idleYaw(0.0, 42L, light, false)
                - FlakTurretMotion.idleYaw(30.0, 42L, light, false)) > 1.0, "it scans");
    }

    @Test
    void everyFacingPutsItsOwnDirectionStraightUpTheTurret() {
        double[][] facings = {{0, -1, 0}, {0, 1, 0}, {0, 0, -1}, {0, 0, 1}, {-1, 0, 0}, {1, 0, 0}};
        for (int facing = 0; facing < 6; facing++) {
            double[] f = facings[facing];
            double[] local = FlakTurretMotion.toTurretFrame(facing, f[0], f[1], f[2]);
            assertEquals(0.0, local[0], 1e-12, "facing " + facing);
            assertEquals(1.0, local[1], 1e-12, "facing " + facing);
            assertEquals(0.0, local[2], 1e-12, "facing " + facing);
        }
        double[] tilted = FlakTurretMotion.toTurretFrame(5, 0.3, 0.4, 0.5);
        assertEquals(0.3 * 0.3 + 0.4 * 0.4 + 0.5 * 0.5,
                tilted[0] * tilted[0] + tilted[1] * tilted[1] + tilted[2] * tilted[2], 1e-12, "a rotation");
    }
}
