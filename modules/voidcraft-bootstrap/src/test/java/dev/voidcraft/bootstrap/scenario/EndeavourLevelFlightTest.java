package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.bridge.HelmManeuvers;
import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.model.helm.FlightController;
import dev.voidcraft.model.ship.InertiaTensor;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.station.StationRoles;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * The Endeavour stays level while she climbs.
 *
 * <p>Live, UP from rest lifted her cleanly for a second and then she pitched: 37 degrees nose-up at
 * the end of a four-second climb, 88 by the next key, the pilot thrown off the Helm. Weight support
 * carried her; nothing held how she sat, so the small torque left between the solve's centre of mass
 * and the engine's grew into a tumble. Here she is weighed by her own blocks, the fake engine turns
 * her by her angular velocity, and she is given the pitch rate she had live at the start of the climb;
 * the Helm's hover assist must bring her back level and keep her there.
 */
class EndeavourLevelFlightTest {

    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-00000000a1f8");
    private static final double KG_PER_BLOCK = 2_499_300.0 / 2_368;

    @Test
    void sheLevelsHerselfInAClimbAndHoldsLevelAtAllStop() {
        ScenarioHarness harness = new ScenarioHarness();
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        ScenarioManager manager = new ScenarioManager(
                new ScenarioRegistry().register(new SandboxScenario()), harness.systems, stage);
        harness.step(null);
        manager.start("sandbox", new ScenarioStartRequest(FakeShipWorld.OVERWORLD,
                new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5), 0f, Optional.of(PLAYER)));
        ScenarioRun run = manager.active().orElseThrow();
        harness.runUntil(manager, 6_000, () -> run.lifecycle() == ScenarioLifecycle.RUNNING || run.lifecycle().ended());
        assertEquals(ScenarioLifecycle.RUNNING, run.lifecycle(), run.failure());
        ScenarioContext ctx = run.context();
        ScenarioShip endeavour = ctx.ship(SandboxScenario.ENDEAVOUR);
        CrewSeat helm = ctx.crew().seat("player at Helm", endeavour, StationRoles.HELM, true);
        harness.world.recentreOnBlocks(endeavour.key(), KG_PER_BLOCK);
        // And turned as she really turns: her own blocks' inertia, not the fake plate's.
        harness.world.setMomentOfInertia(endeavour.key(), inertiaOfBlocks());
        harness.world.integrateRotation(true);
        harness.runUntil(manager, 3, () -> false);

        // Climbing, and already pitching at the rate she had live.
        ShipFrame start = frame(harness, endeavour);
        harness.world.setVelocities(endeavour.key(), WorldVector.ZERO,
                start.rotation().rotate(new ModelVector(0.15, 0, 0)));
        ctx.crew().helm(helm, HelmManeuvers.UP);
        double worst = 0.0;
        for (int tick = 0; tick < 80; tick++) {
            harness.runUntil(manager, 1, () -> false);
            worst = Math.max(worst, tiltDegrees(frame(harness, endeavour)));
        }
        double climbed = frame(harness, endeavour).worldAnchor().y() - start.worldAnchor().y();
        assertTrue(climbed > 2.0, "UP climbs: " + climbed + " m in four seconds");
        assertTrue(worst < 6.0, "the kick never became a tumble: worst tilt " + worst + " deg");
        double end = tiltDegrees(frame(harness, endeavour));
        assertTrue(end < worst, "and by the end of the climb she is coming back level: " + end
                + " deg after a worst of " + worst);

        // All Stop: she holds level, with nothing left turning her.
        ctx.crew().helm(helm, HelmManeuvers.ALL_STOP);
        harness.runUntil(manager, 120, () -> false);
        assertTrue(tiltDegrees(frame(harness, endeavour)) < 2.0, "level at All Stop: "
                + tiltDegrees(frame(harness, endeavour)));
        WorldVector spin = harness.world.state().kinematicsOf(harness.world.handleOf(endeavour.key()))
                .orElseThrow().angularVelocityRadiansPerSecond();
        assertTrue(Math.sqrt(spin.x() * spin.x() + spin.y() * spin.y() + spin.z() * spin.z()) < 0.02,
                "and not turning: " + spin);
    }

    @Test
    void aHeldPitchKeyTiltsHerTwentyDegreesAndNoFurtherAndSheLevelsWhenItIsReleased() {
        ScenarioHarness harness = new ScenarioHarness();
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        ScenarioManager manager = new ScenarioManager(
                new ScenarioRegistry().register(new SandboxScenario()), harness.systems, stage);
        harness.step(null);
        manager.start("sandbox", new ScenarioStartRequest(FakeShipWorld.OVERWORLD,
                new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5), 0f, Optional.of(PLAYER)));
        ScenarioRun run = manager.active().orElseThrow();
        harness.runUntil(manager, 6_000, () -> run.lifecycle() == ScenarioLifecycle.RUNNING || run.lifecycle().ended());
        ScenarioContext ctx = run.context();
        ScenarioShip endeavour = ctx.ship(SandboxScenario.ENDEAVOUR);
        CrewSeat helm = ctx.crew().seat("player at Helm", endeavour, StationRoles.HELM, true);
        harness.world.recentreOnBlocks(endeavour.key(), KG_PER_BLOCK);
        harness.world.setMomentOfInertia(endeavour.key(), inertiaOfBlocks());
        harness.world.integrateRotation(true);
        // Live: a two-second Pitch Up took her to 59 degrees, her pilot slid off the Helm, and she
        // went over. Held for four seconds here, she stops at the tilt limit.
        ctx.crew().helm(helm, HelmManeuvers.PITCH_UP);
        double worst = 0.0;
        for (int tick = 0; tick < 80; tick++) {
            harness.runUntil(manager, 1, () -> false);
            worst = Math.max(worst, tiltDegrees(frame(harness, endeavour)));
        }
        assertTrue(worst > 10.0, "Pitch Up pitches her: " + worst + " deg");
        assertTrue(worst < 25.0, "and no further than a deck crew can stand on: " + worst + " deg");
        // Released, she levels: past one overshoot of a few degrees, within fifteen seconds.
        ctx.crew().helm(helm, HelmManeuvers.ALL_STOP);
        double overshoot = 0.0;
        for (int tick = 0; tick < 300; tick++) {
            harness.runUntil(manager, 1, () -> false);
            if (tick > 150) {
                overshoot = Math.max(overshoot, tiltDegrees(frame(harness, endeavour)));
            }
        }
        assertTrue(overshoot < 4.0, "released, she never swings far past level: " + overshoot);
        assertTrue(tiltDegrees(frame(harness, endeavour)) < 1.0, "released, she levels: "
                + tiltDegrees(frame(harness, endeavour)));
    }

    /** Her blocks as point masses about their own centroid: the tensor Valkyrien Skies integrates. */
    private static InertiaTensor inertiaOfBlocks() {
        var cells = EndeavourHull.blueprint().blocks().keySet();
        double cx = cells.stream().mapToDouble(cell -> cell.x() + 0.5).average().orElseThrow();
        double cy = cells.stream().mapToDouble(cell -> cell.y() + 0.5).average().orElseThrow();
        double cz = cells.stream().mapToDouble(cell -> cell.z() + 0.5).average().orElseThrow();
        double xx = 0;
        double yy = 0;
        double zz = 0;
        double xy = 0;
        double xz = 0;
        double yz = 0;
        for (var cell : cells) {
            double x = cell.x() + 0.5 - cx;
            double y = cell.y() + 0.5 - cy;
            double z = cell.z() + 0.5 - cz;
            xx += KG_PER_BLOCK * (y * y + z * z);
            yy += KG_PER_BLOCK * (x * x + z * z);
            zz += KG_PER_BLOCK * (x * x + y * y);
            xy -= KG_PER_BLOCK * x * y;
            xz -= KG_PER_BLOCK * x * z;
            yz -= KG_PER_BLOCK * y * z;
        }
        return new InertiaTensor(xx, xy, xz, xy, yy, yz, xz, yz, zz);
    }

    private static ShipFrame frame(ScenarioHarness harness, ScenarioShip ship) {
        return harness.world.frameOf(ship.key());
    }

    private static double tiltDegrees(ShipFrame frame) {
        ModelVector up = frame.toModel(new WorldVector(0, 1, 0));
        return Math.toDegrees(Math.acos(Math.max(-1.0, Math.min(1.0, FlightController.SHIP_UP.dot(up)))));
    }
}
