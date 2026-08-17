package dev.voidcraft.bootstrap.devcommand;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.propulsion.PropulsionCommandOrigin;
import dev.voidcraft.domain.propulsion.ThrusterExtension;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.helm.AssistFlags;
import dev.voidcraft.model.helm.HelmIntent;
import dev.voidcraft.model.helm.HelmStatus;
import dev.voidcraft.model.power.PowerPublishedView;
import dev.voidcraft.model.propulsion.AllocationOutcome;
import dev.voidcraft.model.propulsion.PropulsionSolution;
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
 * <p>The rig this replaced could not. It declared a 5 kW reactor and a 2 kW battery on a trunk of
 * one breaker and no conduits — 64 W of ADR-0017 rating — so the first P5 solve overloaded it, P8
 * tripped the breaker, and the resulting split left both thrusters isolated and
 * {@code POWER_STARVED}; one of the two had never been adjacent to a power node at all. Each
 * assertion below names one of those failures, and {@link #aForwardIntentMovesTheShip} is the
 * whole chain the issue asks for: real generation, a served thruster, a Helm intent, a feasible
 * actuator, a nonzero achieved wrench, a published frame, and observed motion.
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
        assertNotEquals(HelmStatus.POWER_STARVED,
                harness.helm().authorityOf(harness.ship()).orElseThrow().status());

        double after = harness.ships().state().kinematicsOf(harness.handle()).orElseThrow()
                .linearVelocityMetresPerSecond().length();
        assertTrue(after > before, "the published wrench must move the ship: "
                + before + " -> " + after + " m/s");
    }

    @Test
    @DisplayName("the rig runs indefinitely without overloading its own trunk")
    void theRigNeverTripsItsBreaker() {
        for (int i = 0; i < 200; i++) {
            harness.runTick(forward());
        }
        assertEquals(1, harness.power().published(harness.ship()).orElseThrow().members().size(),
                "a tripped breaker would have split the trunk into separate networks");
        for (ComponentRecord actuator : actuators()) {
            assertEquals(1.0, powerFractionOf(actuator.key()));
        }
        assertTrue(harness.propulsion().solutionOf(harness.ship()).orElseThrow()
                .allocation().achieved().forceNewtons().z() > 0.0);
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

    private static HelmIntent forward() {
        return new HelmIntent(
                FORWARD, ModelVector.ZERO, Optional.empty(), Optional.empty(),
                1.0, AssistFlags.NONE, false);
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
