package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.bridge.HelmManeuvers;
import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.model.helm.AssistGains;
import dev.voidcraft.model.helm.FlightController;
import dev.voidcraft.model.propulsion.ActuatorExclusionReason;
import dev.voidcraft.model.propulsion.PropulsionSolution;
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
                new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5), 0f, Optional.of(PLAYER))
                .withShip(CommandShips.ENDEAVOUR.id()));
        ScenarioRun run = manager.active().orElseThrow();
        harness.runUntil(manager, 6_000, () -> run.lifecycle() == ScenarioLifecycle.RUNNING || run.lifecycle().ended());
        assertEquals(ScenarioLifecycle.RUNNING, run.lifecycle(), run.failure());
        ScenarioContext ctx = run.context();
        ScenarioShip endeavour = ctx.ship(SandboxScenario.ENDEAVOUR);
        CrewSeat helm = ctx.crew().seat("player at Helm", endeavour, StationRoles.HELM, true);
        // ADR-0064 D9 and D10 are FINE HOVER's law since Amendment 1; the Endeavours fit out FULL.
        assertTrue(ctx.crew().vertical(helm, dev.voidcraft.model.helm.HoverVertical.FINE).accepted());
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
        assertTrue(climbed > 2.0, "UP climbs: " + climbed + " m in 80 ticks");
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
        // The fake engine takes one 1/60 s physics step a tick: 900 ticks are fifteen simulated seconds.
        Flight flight = Flight.of(false);
        // Live: a two-second Pitch Up took her to 59 degrees, her pilot slid off the Helm, and she
        // went over. Held here until she settles, she settles at twenty degrees.
        flight.press(HelmManeuvers.PITCH_UP);
        double peak = 0.0;
        for (int tick = 0; tick < 900; tick++) {
            flight.tick();
            peak = Math.max(peak, flight.tilt());
        }
        assertEquals(20.0, flight.tilt(), 1.5, "a held Pitch Up settles at twenty degrees (ADR-0064 D8)");
        assertTrue(peak < 25.0, "and never goes further than a deck crew can stand on: " + peak + " deg");

        // Released, she levels, past one overshoot of a few degrees.
        flight.press(HelmManeuvers.ALL_STOP);
        boolean crossed = false;
        double overshoot = 0.0;
        for (int tick = 0; tick < 900; tick++) {
            flight.tick();
            crossed |= flight.tilt() < 0.5;
            if (crossed) {
                overshoot = Math.max(overshoot, flight.tilt());
            }
        }
        assertTrue(crossed, "released, she comes back to level");
        assertTrue(overshoot < 4.0, "and never swings far past it: " + overshoot);
        assertTrue(flight.tilt() < 1.0, "and settles level: " + flight.tilt());
    }

    @Test
    void forwardRightAfterAClimbKeepsHerMainEnginesInTheBurn() {
        // Review: the altitude hold rode in the maneuver, so Forward while climbing at ten metres a
        // second pointed 22 degrees off the bow and every main engine sat out the burn.
        Flight flight = Flight.of(true);
        flight.press(HelmManeuvers.UP);
        flight.run(600);
        assertEquals(10.0, flight.vertical(), 0.5, "climbing");
        flight.press(HelmManeuvers.FORWARD);
        for (int tick = 0; tick < 120; tick++) {
            flight.tick();
            PropulsionSolution burn = flight.solution();
            // Only her dorsal mains, nozzles up for space, sit outside their cones; every aft main burns.
            long outside = burn.feasibility().exclusions().values().stream()
                    .filter(reason -> reason == ActuatorExclusionReason.ALIGNMENT_EXCLUDED).count();
            assertEquals(EndeavourHull.DORSAL_ENGINES.size(), outside,
                    "tick " + tick + ": " + burn.feasibility().exclusions() + " for " + burn.request());
        }
    }

    @Test
    void anEmergencyStopInTheAirBringsHerToRestLevelAndHolding() {
        // Review: an emergency stop dropped her weight support and she sank at 12.5 m/s, and from a
        // held tilt it froze her at twenty degrees.
        Flight flight = Flight.of(true);
        flight.press(HelmManeuvers.UP);
        flight.run(300);
        flight.press(HelmManeuvers.PITCH_UP);
        flight.run(600);
        assertTrue(flight.tilt() > 15.0, "tilted: " + flight.tilt());
        flight.press(HelmManeuvers.EMERGENCY_STOP);
        flight.run(900);
        assertEquals(0.0, flight.vertical(), 0.2, "at rest in the air");
        assertTrue(flight.tilt() < 1.0, "and level: " + flight.tilt());
        assertEquals(AssistGains.GRAVITY_METRES_PER_SECOND_SQUARED,
                flight.solution().request().supportMetresPerSecondSquared().length(), 0.1,
                "with her weight carried: " + flight.solution().request());
    }

    @Test
    void underGravityUpAndDownClimbAndSinkAtTenMetresASecondAndAllStopHoldsHer() {
        // Each leg is 600 ticks: ten simulated seconds.
        // Live: Up climbed at 51 m/s, and Down fell at 50 m/s until her pilot was out of the Helm's
        // reach, All Stop was refused and she struck the ground.
        Flight flight = Flight.of(true);
        flight.press(HelmManeuvers.UP);
        double fastestUp = 0.0;
        for (int tick = 0; tick < 600; tick++) {
            flight.tick();
            fastestUp = Math.max(fastestUp, flight.vertical());
        }
        assertEquals(10.0, flight.vertical(), 0.5, "Up climbs at ten metres a second (ADR-0064 D9)");
        assertTrue(fastestUp < 11.0, "and never faster: " + fastestUp);

        flight.press(HelmManeuvers.DOWN);
        double fastestDown = 0.0;
        for (int tick = 0; tick < 600; tick++) {
            flight.tick();
            fastestDown = Math.min(fastestDown, flight.vertical());
        }
        assertEquals(-10.0, flight.vertical(), 0.5, "Down sinks at the same rate");
        assertTrue(fastestDown > -11.0, "and she never falls: " + fastestDown);

        flight.press(HelmManeuvers.ALL_STOP);
        flight.run(600);
        assertEquals(0.0, flight.vertical(), 0.1, "All Stop holds her in the air");
        assertTrue(flight.tilt() < 2.0, "level: " + flight.tilt());
    }

    /**
     * ADR-0098, measured live on the Endeavour: engines at eight pips doubled her achieved forward force, but at two
     * pips it stayed the same as at four, because a full lever asks for several times what her actuators give and
     * the half lever was still saturated. Below a balanced share the rating of every actuator but a lift engine is
     * scaled too, so the force falls with the pips at every lever and her lift is not touched.
     */
    @Test
    void enginePipsScaleHerAchievedForwardForceAndTwoPipsNeverDropHer() {
        double balanced = forwardForceWithEnginePips(4);
        double starved = forwardForceWithEnginePips(2);
        double overdriven = forwardForceWithEnginePips(8);

        assertTrue(balanced > 1.0e6, "she drives forward at a balanced share: " + balanced);
        assertEquals(0.5, starved / balanced, 0.05, "two pips: half the force (" + starved + " of " + balanced + ")");
        assertEquals(2.0, overdriven / balanced, 0.05, "eight pips: twice the force");

        Flight flight = Flight.of(true);
        setEnginePips(flight, 2);
        flight.press(HelmManeuvers.UP);
        flight.run(300);
        flight.press(HelmManeuvers.ALL_STOP);
        flight.run(600);
        assertEquals(0.0, flight.vertical(), 0.2, "at two engine pips All Stop still holds her in the air");
        assertTrue(flight.tilt() < 3.0, "and level: " + flight.tilt());
    }

    private static double forwardForceWithEnginePips(int pips) {
        Flight flight = Flight.of(true);
        setEnginePips(flight, pips);
        flight.press(HelmManeuvers.FORWARD);
        flight.run(240);
        return flight.solution().allocation().achieved().forceNewtons().z();
    }

    private static void setEnginePips(Flight flight, int pips) {
        var token = flight.harness().helmCommands.tokenOf(flight.endeavour().key()).orElseThrow();
        var set = flight.harness().helmCommands.setPowerDistribution(
                dev.voidcraft.domain.helm.HelmCommandOrigin.SERVER,
                flight.harness().world.handleOf(flight.endeavour().key()), token.holder(), token.id(),
                dev.voidcraft.model.power.PowerDistribution.BALANCED.with(
                        dev.voidcraft.model.power.PowerFamily.ENGINES, pips),
                flight.harness().tick());
        assertTrue(set.isAvailable(), String.valueOf(set));
    }

    /** The sandbox Endeavour at her Helm, weighed and turned by her own blocks. */
    private record Flight(ScenarioHarness harness, ScenarioManager manager, ScenarioContext ctx,
            ScenarioShip endeavour, CrewSeat helm) {

        static Flight of(boolean gravity) {
            ScenarioHarness harness = new ScenarioHarness();
            FakeScenarioStage stage = new FakeScenarioStage(harness.world);
            ScenarioManager manager = new ScenarioManager(
                    new ScenarioRegistry().register(new SandboxScenario()), harness.systems, stage);
            harness.step(null);
            manager.start("sandbox", new ScenarioStartRequest(FakeShipWorld.OVERWORLD,
                    new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5), 0f, Optional.of(PLAYER))
                    .withShip(CommandShips.ENDEAVOUR.id()));
            ScenarioRun run = manager.active().orElseThrow();
            harness.runUntil(manager, 6_000,
                    () -> run.lifecycle() == ScenarioLifecycle.RUNNING || run.lifecycle().ended());
            assertEquals(ScenarioLifecycle.RUNNING, run.lifecycle(), run.failure());
            ScenarioContext ctx = run.context();
            ScenarioShip endeavour = ctx.ship(SandboxScenario.ENDEAVOUR);
            CrewSeat helm = ctx.crew().seat("player at Helm", endeavour, StationRoles.HELM, true);
            // ADR-0064 D9 and D10 are FINE HOVER's law since Amendment 1; the Endeavours fit out FULL.
            assertTrue(ctx.crew().vertical(helm, dev.voidcraft.model.helm.HoverVertical.FINE).accepted());
            harness.world.recentreOnBlocks(endeavour.key(), KG_PER_BLOCK);
            harness.world.setMomentOfInertia(endeavour.key(), inertiaOfBlocks());
            harness.world.integrateRotation(true);
            if (gravity) {
                harness.world.gravity(AssistGains.GRAVITY_METRES_PER_SECOND_SQUARED);
                // In the air: none of the harness's stand-in for a pad's friction.
                harness.world.linearDamping(0.0);
            }
            return new Flight(harness, manager, ctx, endeavour, helm);
        }

        void press(HelmManeuvers.Key key) {
            ctx.crew().helm(helm, key);
        }

        void tick() {
            harness.runUntil(manager, 1, () -> false);
        }

        void run(int ticks) {
            harness.runUntil(manager, ticks, () -> false);
        }

        double tilt() {
            return tiltDegrees(frame(harness, endeavour));
        }

        double vertical() {
            return EndeavourLevelFlightTest.vertical(harness, endeavour);
        }

        PropulsionSolution solution() {
            return ctx.systems().propulsion().solutionOf(endeavour.key()).orElseThrow();
        }
    }

    private static double vertical(ScenarioHarness harness, ScenarioShip ship) {
        return harness.world.state().kinematicsOf(harness.world.handleOf(ship.key())).orElseThrow()
                .linearVelocityMetresPerSecond().y();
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
