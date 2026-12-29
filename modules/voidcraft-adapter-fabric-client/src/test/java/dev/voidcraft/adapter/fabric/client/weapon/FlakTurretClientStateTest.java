package dev.voidcraft.adapter.fabric.client.weapon;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.weapon.FlakTurretMotion;
import dev.voidcraft.model.component.ComponentGrade;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Issue #716: the client's flak turrets, advanced once a tick and read any number of times. */
class FlakTurretClientStateTest {

    private static final long POS = 123_456_789L;
    private static final FlakTurretClientState.Mount UP_CAPITAL =
            new FlakTurretClientState.Mount(1, ComponentGrade.CAPITAL);
    private static final FlakTurretClientState.Mount EAST_LIGHT =
            new FlakTurretClientState.Mount(5, ComponentGrade.LIGHT);

    @BeforeEach
    @AfterEach
    void clear() {
        FlakTurretClientState.reset();
    }

    private static void ticks(int n, FlakTurretClientState.Mount mount) {
        for (int i = 0; i < n; i++) {
            FlakTurretClientState.advance(pos -> pos == POS ? mount : null, false);
        }
    }

    @Test
    void aTrackingTurretSlewsOntoItsLayAtTheClassRate() {
        FlakTurretClientState.status(POS, 1.0, 1.0, 0.0, true, 255);
        ticks(1, UP_CAPITAL);
        ticks(40, UP_CAPITAL);
        FlakTurretClientState.status(POS, 1.0, 1.0, 0.0, true, 255);
        ticks(1, UP_CAPITAL);
        FlakTurretClientState.Pose pose = FlakTurretClientState.pose(POS, UP_CAPITAL, 1.0, false);
        assertTrue(pose.tracking());
        assertEquals(90.0, pose.yaw(), 1e-6, "toward ship +x");
        assertEquals(45.0, pose.elevation(), 1e-6);
        assertEquals(1.0, pose.charge(), 0.2);
    }

    @Test
    void theLayIsReadInTheMountsOwnFrame() {
        // A light mount facing east, asked to look east: straight up its own axis.
        FlakTurretClientState.status(POS, 1.0, 0.0, 0.0, true, 128);
        ticks(30, EAST_LIGHT);
        assertEquals(90.0, FlakTurretClientState.pose(POS, EAST_LIGHT, 1.0, false).elevation(), 1e-6);
    }

    @Test
    void renderingTheSameFrameTwiceDrawsTheSameTurret() {
        FlakTurretClientState.status(POS, 0.3, 0.8, 0.5, true, 200);
        ticks(3, UP_CAPITAL);
        FlakTurretClientState.shot(POS, 0, 0.0, 1.0, 0.0, ComponentGrade.CAPITAL);
        ticks(2, UP_CAPITAL);
        FlakTurretClientState.Pose main = FlakTurretClientState.pose(POS, UP_CAPITAL, 0.4, false);
        // A viewscreen's nested pass of the same frame, any number of times.
        for (int pass = 0; pass < 4; pass++) {
            FlakTurretClientState.Pose nested = FlakTurretClientState.pose(POS, UP_CAPITAL, 0.4, false);
            assertEquals(main.yaw(), nested.yaw(), 1e-12);
            assertEquals(main.elevation(), nested.elevation(), 1e-12);
            assertArrayEquals(main.recoil(), nested.recoil(), 1e-12);
        }
        assertEquals(1, FlakTurretClientState.size(), "one turret, not one per pass");
    }

    @Test
    void everyBarrelOfEveryClassCanFireAndRecoil() {
        for (ComponentGrade grade : ComponentGrade.values()) {
            FlakTurretClientState.reset();
            FlakTurretClientState.Mount mount = new FlakTurretClientState.Mount(1, grade);
            FlakTurretClientState.status(POS, 0.0, 1.0, 0.0, false, 255);
            ticks(2, mount);
            int barrels = FlakTurretMotion.spec(grade).barrels();
            assertEquals(barrels, FlakTurretClientState.pose(POS, mount, 0.0, false).recoil().length,
                    grade + " is drawn before it has fired");
            for (int barrel = 0; barrel < barrels; barrel++) {
                FlakTurretClientState.shot(POS, barrel, 0.0, 1.0, 0.0, grade);
            }
            ticks(1, mount);
            FlakTurretClientState.Pose pose = FlakTurretClientState.pose(POS, mount, 0.5, false);
            for (int barrel = 0; barrel < barrels; barrel++) {
                assertTrue(pose.recoil()[barrel] > 0.0 && pose.heat()[barrel] > 0.0, grade + "'s barrel " + barrel);
            }
        }
    }

    @Test
    void aShotRecoilsItsOwnBarrelAndSnapsTheTurretOntoTheShellsHeading() {
        FlakTurretMotion.Spec spec = FlakTurretMotion.spec(ComponentGrade.CAPITAL);
        FlakTurretClientState.status(POS, 0.0, 1.0, 0.0, false, 255);
        ticks(5, UP_CAPITAL);
        FlakTurretClientState.shot(POS, 1, 0.0, 1.0, 1.0, ComponentGrade.CAPITAL);
        ticks(1, UP_CAPITAL);
        FlakTurretClientState.Pose pose = FlakTurretClientState.pose(POS, UP_CAPITAL, 1.0, false);
        assertEquals(0.0, pose.yaw(), 1e-6, "the shell's heading, ship +z");
        assertEquals(45.0, pose.elevation(), 1e-6);
        assertEquals(0.0, pose.recoil()[0], 1e-9);
        assertTrue(pose.recoil()[1] > 0.0, "Barrage shell 1 left barrel 1");
        assertEquals(0.0, pose.recoil()[2], 1e-9);
        assertTrue(pose.heat()[1] > 0.0);
        assertTrue(pose.housingKick() > 0.0);
        ticks(spec.recoilBackTicks() + spec.recoilReturnTicks() + 1, UP_CAPITAL);
        assertEquals(0.0, FlakTurretClientState.pose(POS, UP_CAPITAL, 0.0, false).recoil()[1], 1e-9,
                "back in battery");
    }

    @Test
    void singleShotsWalkAcrossTheBarrels() {
        FlakTurretClientState.shot(POS, -1, 0, 1, 0, ComponentGrade.STANDARD);
        FlakTurretClientState.Mount standard = new FlakTurretClientState.Mount(1, ComponentGrade.STANDARD);
        ticks(1, standard);
        FlakTurretClientState.Pose first = FlakTurretClientState.pose(POS, standard, 1.0, false);
        assertTrue(first.recoil()[0] > 0.0);
        assertEquals(0.0, first.recoil()[1], 1e-9);
        FlakTurretClientState.shot(POS, -1, 0, 1, 0, ComponentGrade.STANDARD);
        ticks(1, standard);
        assertTrue(FlakTurretClientState.pose(POS, standard, 1.0, false).recoil()[1] > 0.0);
    }

    @Test
    void aStaleLayFallsBackToTheIdleScanAndAGoneBlockIsForgotten() {
        FlakTurretClientState.status(POS, 1.0, 1.0, 0.0, true, 255);
        ticks(FlakTurretMotion.TRACK_STALE_TICKS + 2, UP_CAPITAL);
        assertFalse(FlakTurretClientState.pose(POS, UP_CAPITAL, 0.0, false).tracking());
        FlakTurretClientState.advance(pos -> null, false);
        assertEquals(0, FlakTurretClientState.size());
    }

    @Test
    void anUnknownTurretScansIdleInsideItsArc() {
        FlakTurretClientState.Pose pose = FlakTurretClientState.pose(POS, UP_CAPITAL, 0.5, false);
        assertFalse(pose.tracking());
        assertTrue(pose.elevation() >= FlakTurretMotion.spec(ComponentGrade.CAPITAL).minElevationDegrees());
        assertEquals(0, FlakTurretClientState.size(), "reading creates nothing");
    }

    @Test
    void theTableIsBounded() {
        for (int i = 0; i < FlakTurretClientState.MAX_TRACKS + 50; i++) {
            FlakTurretClientState.status(i, 0, 1, 0, true, 10);
        }
        assertEquals(FlakTurretClientState.MAX_TRACKS, FlakTurretClientState.size());
    }
}
