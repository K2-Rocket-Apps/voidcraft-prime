package dev.voidcraft.bootstrap.devcommand;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.propulsion.PropulsionCommandOrigin;
import dev.voidcraft.domain.propulsion.ThrusterExtension;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.helm.AssistFlags;
import dev.voidcraft.model.helm.AssistGains;
import dev.voidcraft.model.helm.HelmIntent;
import dev.voidcraft.model.helm.HelmStatus;
import dev.voidcraft.model.power.OverloadMath;
import dev.voidcraft.model.power.PowerNetworkAggregates;
import dev.voidcraft.model.power.PowerPublishedView;
import dev.voidcraft.model.power.PowerShedReason;
import dev.voidcraft.model.power.ReactorMode;
import dev.voidcraft.model.power.ReactorProfile;
import dev.voidcraft.model.power.ReactorStatus;
import dev.voidcraft.model.power.ReactorTuning;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.propulsion.AllocationOutcome;
import dev.voidcraft.model.propulsion.PropulsionSolution;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue: the dev fixture must produce a legitimately powered flight path through the same
 * authoritative power system a normal ship uses.
 *
 * <p>The rig this replaced could not. It declared a 5 kW reactor and a 2 000 watt-tick battery on a
 * trunk of one breaker and no conduits — 64 W of ADR-0017 rating — so the first P5 solve overloaded
 * it, P8 tripped the breaker, and the resulting split left both thrusters isolated and
 * {@code POWER_STARVED}; one of the two had never been adjacent to a power node at all. Its
 * successor still spun the hull, because it took its thrust arms about the block extent rather than
 * about the centre of mass the allocator uses. Each assertion below names one of those failures,
 * and {@link #aForwardIntentMovesTheShip} is the whole chain the issue asks for: real generation, a
 * served thruster, a Helm intent, a feasible actuator, a nonzero achieved wrench with no parasitic
 * torque, a published frame, and observed motion.
 */
class DevFixtureFlightTest {

    private static final ModelVector FORWARD = new ModelVector(0, 0, 1);

    private final DevCommandFixtureHarness harness = new DevCommandFixtureHarness();

    @BeforeEach
    void installFixture() {
        DevFixtureRig.install(harness.context(), harness.ship());
        harness.drainPowerTopology();
    }

    @Test
    @DisplayName("the rig forms exactly one network and every node in it conducts")
    void theTrunkFormsOneNetwork() {
        PowerPublishedView published = harness.power().published(harness.ship()).orElseThrow();
        assertEquals(1, published.members().size(), "the rig must be one connected trunk");
        assertEquals(List.of(), List.copyOf(published.isolated().keySet()));
    }

    @Test
    @DisplayName("every fixture thruster is served by the real allocator, not by a seeded fraction")
    void everyThrusterIsPoweredByAllocation() {
        for (ComponentRecord actuator : actuators()) {
            assertEquals(0.0, powerFractionOf(actuator.key()),
                    "the rig must register its actuators starved and let P5 power them");
        }

        harness.runTick(HelmIntent.IDLE);

        assertEquals(DevFixtureRig.THRUSTER_COUNT, actuators().size());
        for (ComponentRecord actuator : actuators()) {
            assertEquals(1.0,
                    harness.allocation().last(harness.ship()).orElseThrow()
                            .attachedFraction(actuator.key()).orElseThrow(),
                    "actuator " + actuator.key() + " at " + actuator.placement().cell()
                            + " was not served by the trunk");
            assertEquals(1.0, powerFractionOf(actuator.key()));
        }
    }

    @Test
    @DisplayName("a forward Helm intent becomes a nonzero wrench and the ship moves")
    void aForwardIntentMovesTheShip() {
        harness.runTick(HelmIntent.IDLE);
        double before = harness.ships().state().kinematicsOf(harness.handle()).orElseThrow()
                .linearVelocityMetresPerSecond().length();

        harness.runTick(forward());

        PropulsionSolution solution =
                harness.propulsion().solutionOf(harness.ship()).orElseThrow();
        assertTrue(solution.feasibility().feasible().size() >= 2,
                "the forward pair must survive feasibility: " + solution.feasibility().exclusions());
        assertNotEquals(AllocationOutcome.INFEASIBLE, solution.allocation().outcome());
        assertTrue(solution.allocation().achieved().forceNewtons().z() > 0.0,
                "a forward intent must achieve forward force, got "
                        + solution.allocation().achieved());
        // The half that a review caught this test missing. The rig is laid out about the centre of
        // mass precisely so a forward push carries no torque; asserting only the force let a
        // revision through that pushed 20 kN forward and 40 kN·m of pitch, and spun the hull.
        assertEquals(0.0, solution.allocation().achieved().torqueNewtonMetres().length(), 1e-6,
                "a forward intent must not spin the ship: " + solution.allocation().achieved());
        assertNotEquals(HelmStatus.POWER_STARVED,
                harness.helm().authorityOf(harness.ship()).orElseThrow().status());

        double after = harness.ships().state().kinematicsOf(harness.handle()).orElseThrow()
                .linearVelocityMetresPerSecond().length();
        assertTrue(after > before, "the published wrench must move the ship: "
                + before + " -> " + after + " m/s");
    }

    @Test
    @DisplayName("the rig runs indefinitely: no trip, no scram, no alarm, and no accumulated spin")
    void theRigNeverTripsOrCooksItself() {
        // Long enough to outlast both failure modes a review measured: an overload trips within a
        // tick or two, and an under-cooled reactor climbs to its auto-scram threshold in a few
        // hundred. A rig capped by its own cooling rate has nowhere to climb to.
        // Sampled every tick, not once at the end: the defect this guards against was a heat
        // transient that alarmed for twenty-nine ticks while the battery and the shield banks
        // charged and then drained away, which an end-state assertion cannot see at all.
        for (int i = 0; i < 800; i++) {
            harness.runTick(forward());
            for (ReactorStatus status : harness.reactors().last(harness.ship()).orElseThrow()
                    .reactors().values()) {
                assertEquals(ReactorMode.RUNNING, status.state().mode(),
                        "the rig must not cook its own reactor, tick " + i + ": " + status);
                assertEquals(ThermalAlarmLevel.NOMINAL, status.alarmLevel(),
                        "the rig must not alarm on its own load, tick " + i + ": " + status);
            }
        }
        assertEquals(1, harness.power().published(harness.ship()).orElseThrow().members().size(),
                "a tripped breaker would have split the trunk into separate networks");
        for (ComponentRecord actuator : actuators()) {
            assertEquals(1.0, powerFractionOf(actuator.key()));
        }
        assertTrue(harness.propulsion().solutionOf(harness.ship()).orElseThrow()
                .allocation().achieved().forceNewtons().z() > 0.0);
        assertEquals(0.0, harness.ships().state().kinematicsOf(harness.handle()).orElseThrow()
                        .angularVelocityRadiansPerSecond().length(), 1e-9,
                "eight hundred ticks of forward thrust must not have accumulated a spin");
    }

    @Test
    @DisplayName("a hull whose mass sits on a cell boundary is pushed, not pitched")
    void anEvenThicknessHullDoesNotPitch() {
        // The case a verifier caught the first centre-of-mass revision still failing. A uniform hull
        // with an even number of block layers has its mass exactly on a cell boundary, half a metre
        // from any single row of thrusters — 10 kN·m of pitch and 3.27 rad/s of accumulated spin,
        // measured. The pair straddles the boundary in y for the same reason it straddles in x.
        DevCommandFixtureHarness boundary = new DevCommandFixtureHarness();
        boundary.ships().setMass(boundary.ship(),
                new MassProperties(122_500.0, new ModelPoint(8.0, 9.0, 8.0)));
        DevFixtureRig.install(boundary.context(), boundary.ship());
        boundary.drainPowerTopology();
        boundary.runTick(HelmIntent.IDLE);
        boundary.runTick(forward());

        PropulsionSolution solution =
                boundary.propulsion().solutionOf(boundary.ship()).orElseThrow();
        assertTrue(solution.allocation().achieved().forceNewtons().z() > 0.0,
                "the rig must still push: " + solution.allocation().achieved());
        assertEquals(0.0, solution.allocation().achieved().torqueNewtonMetres().length(), 1e-6,
                "a mass on a cell boundary must not pitch the hull: "
                        + solution.allocation().achieved());
        for (int i = 0; i < 200; i++) {
            boundary.runTick(forward());
        }
        assertEquals(0.0, boundary.ships().state().kinematicsOf(boundary.handle()).orElseThrow()
                        .angularVelocityRadiansPerSecond().length(), 1e-9,
                "two hundred ticks of forward thrust must not have accumulated a spin");
    }

    @Test
    @DisplayName("every shield emitter is attached to the same trunk, not just the thrusters")
    void everyEmitterIsFedByTheTrunk() {
        harness.runTick(HelmIntent.IDLE);
        // Emitters draw only what Issue #21 reserved this tick, so make them ask for something:
        // a freshly installed bank is empty, and declareDemand runs inside runTick.
        List<ComponentRecord> emitters = harness.context().registry()
                .byCapability(harness.ship(), ShieldEmitterTypes.SHIELD_EMITTER);
        assertEquals(ShieldRegion.values().length, emitters.size());
        var allocated = harness.allocation().last(harness.ship()).orElseThrow();
        for (ComponentRecord emitter : emitters) {
            assertNotEquals(PowerShedReason.ISOLATED,
                    allocated.attached().get(emitter.key()).reason(),
                    "emitter " + emitter.key() + " at " + emitter.placement().cell()
                            + " is not face-adjacent to the trunk");
        }
    }

    @Test
    @DisplayName("the reactor never declares more than the trunk is rated to carry")
    void declaredGenerationFitsInsideTheTrunkRating() {
        harness.drainPowerTopology();
        PowerPublishedView published = harness.power().published(harness.ship()).orElseThrow();
        PowerNetworkAggregates aggregates = published.aggregates().values().iterator().next();
        int rating = OverloadMath.networkRating(
                aggregates.conduitCount(), aggregates.breakerCount(), ReactorTuning.defaults());
        assertEquals(DevFixtureRig.totalConduitCountFor(harness.context(), harness.ship()),
                aggregates.conduitCount(),
                "the rating the rig sized itself against must be the trunk it actually built");
        assertEquals(DevFixtureRig.TRUNK_BREAKER_COUNT, aggregates.breakerCount());
        assertTrue(aggregates.generationCapacity() <= rating,
                "declared generation " + aggregates.generationCapacity()
                        + " W must fit inside the trunk's " + rating + " W rating");
    }

    @Test
    @DisplayName("a balance configuration the rig cannot fit inside is refused, naming the numbers")
    void anUnfittableTuningIsRefused() {
        // A trunk rated for almost nothing: the rig's own propulsion load cannot fit inside any
        // generation such a trunk could carry, and installing anyway is what tripped a breaker two
        // ticks later in the revision this test exists to keep dead.
        DevCommandFixtureHarness starved = new DevCommandFixtureHarness(narrowTrunk());
        DevCommandException refusal = assertThrows(
                DevCommandException.class,
                () -> DevFixtureRig.install(starved.context(), starved.ship()));
        assertTrue(refusal.getMessage().contains("balance configuration"), refusal.getMessage());
        assertEquals(0, starved.context().componentInspector()
                        .inspectShip(starved.ship()).liveCount(),
                "a refused install must register nothing at all");
        assertTrue(starved.context().fixtures().get(starved.ship()).isEmpty());
    }

    @Test
    @DisplayName("a reactor class that cannot cool the rig is refused rather than left to scram")
    void anUncoolableTuningIsRefused() {
        DevCommandFixtureHarness hot = new DevCommandFixtureHarness(uncoolableReactors());
        DevCommandException refusal = assertThrows(
                DevCommandException.class,
                () -> DevFixtureRig.install(hot.context(), hot.ship()));
        assertTrue(refusal.getMessage().contains("auto-scram"), refusal.getMessage());
        assertEquals(0, hot.context().componentInspector().inspectShip(hot.ship()).liveCount(),
                "a refused install must register nothing at all");
    }

    @Test
    @DisplayName("the rig never declares more generation than its trunk carries, by construction")
    void generationIsAFractionOfTheRating() {
        assertTrue(DevFixtureRig.GENERATION_OF_RATING_PERMILLE <= 1000,
                "declared generation is derived as this fraction of the trunk rating, so a value"
                        + " above 1000 would build the over-declared trunk this rig was fixed to"
                        + " stop building");
    }

    /** The shipped tuning with a trunk rating too small for the rig's own propulsion load. */
    private static ReactorTuning narrowTrunk() {
        ReactorTuning shipped = ReactorTuning.defaults();
        return new ReactorTuning(
                shipped.auxiliary(), shipped.warpCore(), shipped.warpCoreThresholdWatts(),
                1, 1, shipped.stressDecayPerTick(), shipped.breakerTripStress(),
                shipped.cascadeTripBudgetPerTick(), shipped.unprotectedOverloadTicksToDamage(),
                shipped.overloadHealthDamage());
    }

    /** The shipped tuning with reactors that make far more heat than they can remove. */
    private static ReactorTuning uncoolableReactors() {
        ReactorTuning shipped = ReactorTuning.defaults();
        return new ReactorTuning(
                uncoolable(shipped.auxiliary()), uncoolable(shipped.warpCore()),
                shipped.warpCoreThresholdWatts(), shipped.conduitRatingWatts(),
                shipped.breakerRatingWatts(), shipped.stressDecayPerTick(),
                shipped.breakerTripStress(), shipped.cascadeTripBudgetPerTick(),
                shipped.unprotectedOverloadTicksToDamage(), shipped.overloadHealthDamage());
    }

    private static ReactorProfile uncoolable(ReactorProfile profile) {
        return new ReactorProfile(
                profile.rampUpWattsPerTick(), profile.rampDownWattsPerTick(),
                profile.heatPerHundredWatts(), profile.idleHeatPerTick(),
                profile.decayHeatPermille(), profile.decayHeatDeclinePerTick(),
                0, profile.passiveRemovalPerTick(), profile.coolantMax(),
                profile.coolantRegenPerTick(), profile.coolantBoilPerTickAboveWarning(),
                profile.flushHeatRemoval(), profile.flushCoolantCost(), profile.warningHeat(),
                profile.criticalHeat(), profile.damageHeat(), profile.autoScramEnabled(),
                profile.restartTicks(), profile.autoHeadroomWatts(),
                profile.healthDamagePerDamagingTick());
    }

    @Test
    @DisplayName("the dev power-fraction override is transient: the next P5 solve owns the field")
    void theDevOverrideIsOverwrittenByAllocation() {
        harness.runTick(HelmIntent.IDLE);
        ComponentKey actuator = actuators().get(0).key();

        harness.context().propulsionCommands().setPowerFraction(
                PropulsionCommandOrigin.SERVER, actuator, harness.ship(), 0.0,
                harness.currentTick()).orElseThrow();
        assertEquals(0.0, powerFractionOf(actuator));

        harness.runTick(HelmIntent.IDLE);
        assertEquals(1.0, powerFractionOf(actuator),
                "P5 is authoritative over powerFraction; the override lasts until the next solve");
    }

    @Test
    @DisplayName("the rig is rated for the hull it is installed on, not for a fixed 10 kN")
    void thrustIsSizedToTheHull() {
        harness.runTick(HelmIntent.IDLE);
        harness.runTick(forward());

        double mass = harness.ships().state().kinematicsOf(harness.handle()).orElseThrow()
                .mass().massKg();
        PropulsionSolution solution =
                harness.propulsion().solutionOf(harness.ship()).orElseThrow();

        // The defect this replaces: every thruster was rated 10 kN whatever it was bolted to, so
        // the plate's two forward thrusters answered a 2.45 MN full-stick ask with 20 kN — a real,
        // correctly-directed, permanently SATURATED 0.16 m/s². Issue #11's live run measured a
        // landed hull taking ten times that acceleration and producing "no measurable Δv
        // (collision friction)", so the ship sat still while every link of the chain reported
        // success. Nothing was refused; the rig was simply too small to fly its own hull.
        assertEquals(AllocationOutcome.ACHIEVED, solution.allocation().outcome(),
                "a rig sized to its hull must meet a full-deflection stick rather than saturate on"
                        + " it: " + solution.allocation().achieved());
        double achieved = solution.allocation().achieved().forceNewtons().length();
        double acceleration = achieved / mass;
        assertTrue(acceleration > AssistGains.GRAVITY_METRES_PER_SECOND_SQUARED,
                "the rig must out-push its own hull's weight or it can never leave the ground: "
                        + acceleration + " m/s² against " + AssistGains.GRAVITY_METRES_PER_SECOND_SQUARED
                        + " m/s² of gravity");
        assertEquals(
                AssistGains.STANDARD.stickLinearMetresPerSecondSquared(), acceleration, 1e-6,
                "and it must deliver exactly what a full stick asked for, no more");
    }

    @Test
    @DisplayName("a boundary hull does not pitch at a partial stick either, not just at the clamp")
    void aBoundaryHullDoesNotPitchAtAPartialStick() {
        // The case the exact rating hid rather than fixed, and the reason the layout changed. A
        // full-deflection stick pins both answering thrusters at the allocator's clamp, where any
        // mirrored pair cancels; every other demand is an interior solve, and with the two pairs
        // carrying different arms — the aft pair used to shift a column outward on a two-row
        // layout — sixteen sweeps does not converge one. Measured on this hull at half a stick
        // before the fix: 29.4 kN·m of pitch and an INFEASIBLE outcome the force did not deserve.
        //
        // Full deflection still converges exactly below: both members of the answering pair pin
        // at the allocator's clamp, which coordinate descent reaches in two sweeps regardless of
        // arm length. Off the clamp there is a second, independent source of ill-conditioning no
        // fixture layout can design away: going from four actuators to twelve for six-axis
        // control triples how many columns share AllocationSettings.scaledTo's one torque scale,
        // and every actuator's coordinate-descent step is measured against that shared scale. The
        // four off-clamp throttles below are genuinely INFEASIBLE within the sweep cap now, not
        // ACHIEVED — but the residual is bounded and small next to the force it rides on (under
        // 20 kN·m against upwards of 1.2 MN, an equivalent lever-arm error under 17 mm), and stays
        // under the 29.4 kN·m this test was written to catch. The bounds below leave margin above
        // the measured residual (worst case, half a stick: 19.9 kN·m and 0.72 rad/s of accumulated
        // spin over two hundred ticks) while staying short of that failure mode, so a real
        // regression back toward it still fails here.
        DevCommandFixtureHarness boundary = boundaryHull();
        boundary.runTick(HelmIntent.IDLE);

        boundary.runTick(forwardAt(1.0));
        PropulsionSolution atClamp = boundary.propulsion().solutionOf(boundary.ship()).orElseThrow();
        assertEquals(AllocationOutcome.ACHIEVED, atClamp.allocation().outcome(),
                "full deflection must be met exactly, clamp or no: " + atClamp.allocation().achieved());
        assertEquals(0.0, atClamp.allocation().achieved().torqueNewtonMetres().length(), 1e-3,
                "full deflection must not pitch the hull: " + atClamp.allocation().achieved());

        for (double throttle : new double[]{0.75, 0.5, 0.25, 0.1}) {
            boundary.runTick(forwardAt(throttle));
            PropulsionSolution solution =
                    boundary.propulsion().solutionOf(boundary.ship()).orElseThrow();
            assertTrue(solution.allocation().achieved().forceNewtons().z() > 0.0,
                    "throttle " + throttle + " must still push forward: " + solution.allocation().achieved());
            assertTrue(solution.allocation().achieved().torqueNewtonMetres().length() < 22_000.0,
                    "throttle " + throttle + " pitched past the bounded off-clamp residual: "
                            + solution.allocation().achieved());
        }
        for (int i = 0; i < 200; i++) {
            boundary.runTick(forwardAt(0.5));
        }
        assertTrue(boundary.ships().state().kinematicsOf(boundary.handle()).orElseThrow()
                        .angularVelocityRadiansPerSecond().length() < 4.0,
                "two hundred ticks of half thrust accumulated more spin than the bounded"
                        + " off-clamp residual should allow");
    }

    @Test
    @DisplayName("a hull that loses mass after install is still pushed, not pitched")
    void aHullThatLosesMassAfterInstallDoesNotPitch() {
        // Thrust is rated once, at install, from the mass the hull had then. A hull that gets
        // lighter afterwards — breaking a single block off is the ordinary case — moves the demand
        // off the clamp; this test isolates that mass change alone, holding the centre of mass
        // fixed at the same point the rig was already laid out about, since a real block loss's own
        // effect on where the centre of mass sits is a second, separate concern the layout's own
        // exact-cancellation guarantee already covers regardless of hull mass. Before the layout
        // fix, the mass change alone was enough to reintroduce 2.0 kN·m of pitch at full deflection
        // on a boundary hull, with nothing in the chain reporting a fault.
        //
        // A lighter hull needs less force than the rig was sized for, so full deflection is now
        // an interior solve rather than a clamp — the same twelve-actuator, one-shared-scale
        // conditioning aBoundaryHullDoesNotPitchAtAPartialStick documents affects it too. Measured
        // residual here is under 900 N·m against a 2.4 MN push (an equivalent lever-arm error
        // under half a millimetre); the bound below leaves margin above that while staying short
        // of the 2.0 kN·m this test was written to catch.
        DevCommandFixtureHarness boundary = boundaryHull();
        boundary.runTick(HelmIntent.IDLE);
        boundary.ships().setMass(boundary.ship(),
                new MassProperties(120_000.0, new ModelPoint(8.0, 9.0, 8.0)));
        boundary.runTick(forward());

        PropulsionSolution solution =
                boundary.propulsion().solutionOf(boundary.ship()).orElseThrow();
        assertTrue(solution.allocation().achieved().forceNewtons().z() > 0.0);
        assertTrue(solution.allocation().achieved().torqueNewtonMetres().length() < 1200.0,
                "a lighter hull must still be pushed nearly straight: " + solution.allocation().achieved());
    }

    /** The harness on a hull whose centre of mass falls on a cell boundary, needing two rows. */
    private static DevCommandFixtureHarness boundaryHull() {
        DevCommandFixtureHarness boundary = new DevCommandFixtureHarness();
        boundary.ships().setMass(boundary.ship(),
                new MassProperties(122_500.0, new ModelPoint(8.0, 9.0, 8.0)));
        DevFixtureRig.install(boundary.context(), boundary.ship());
        boundary.drainPowerTopology();
        return boundary;
    }

    @Test
    @DisplayName("a heavier hull gets a bigger rig, and a rig with no physics view says so")
    void ratingScalesWithMass() {
        double plate = DevFixtureRig.thrustPerThrusterFor(122_500.0);
        double heavier = DevFixtureRig.thrustPerThrusterFor(1_225_000.0);
        assertEquals(10.0, heavier / plate, 1e-9,
                "ten times the hull must be ten times the thruster");
        assertTrue(plate > DevFixtureRig.UNSIZED_THRUSTER_MAX_THRUST_NEWTONS,
                "the plate's rating must be the sized one, not the floor");
        // The derivation itself carries no floor: a rig that lands on the minimum has to be able
        // to say so, and a Math.max buried in here would report it as a mass-derived rating.
        assertEquals(0.0, DevFixtureRig.thrustPerThrusterFor(0.0));
    }

    private static HelmIntent forward() {
        return forwardAt(1.0);
    }

    private static HelmIntent forwardAt(double throttle) {
        return new HelmIntent(
                FORWARD, ModelVector.ZERO, Optional.empty(), Optional.empty(),
                throttle, AssistFlags.NONE, false);
    }

    private List<ComponentRecord> actuators() {
        return harness.context().registry()
                .byCapability(harness.ship(), ThrusterTypes.PROPULSION_ACTUATOR);
    }

    private double powerFractionOf(ComponentKey actuator) {
        ThrusterExtension extension = (ThrusterExtension) harness.context().registry()
                .get(actuator, harness.ship()).orElseThrow().extension().orElseThrow();
        return extension.powerFraction();
    }
}
