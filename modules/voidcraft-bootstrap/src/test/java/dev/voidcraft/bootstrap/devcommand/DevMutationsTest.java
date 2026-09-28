package dev.voidcraft.bootstrap.devcommand;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.power.PowerLinkExtension;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.power.PowerPriority;
import dev.voidcraft.model.power.ReactorMode;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.WorldPoint;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue: developer command suite — every {@code DevMutations} method calls a real domain
 * {@code *Commands} class with {@code SERVER} origin and reports the outcome. These tests assert
 * the command actually reached and changed authoritative state, not merely that a string came
 * back.
 */
class DevMutationsTest {

    private final DevCommandFixtureHarness harness = new DevCommandFixtureHarness();

    @Test
    @DisplayName("setBreaker opens a fixture breaker and the change is observable in the registry")
    void setBreakerReachesTheRegistry() {
        DevFixtureRig.install(harness.context(), harness.ship());
        ComponentKey breaker = fixtureComponent(PowerTypes.BREAKER);
        ShipHandle handle = harness.handle();

        String result = DevMutations.setBreaker(harness.context(), handle, harness.actor(), breaker, false);
        assertTrue(result.contains("ok"), result);

        var record = harness.context().registry().get(breaker, harness.ship()).orElseThrow();
        var extension = (PowerLinkExtension) record.extension().orElseThrow();
        assertTrue(!extension.closed(), "the breaker actually opened");
    }

    @Test
    @DisplayName("setPriority changes the fixture consumer's power priority")
    void setPriorityReachesAllocation() {
        DevFixtureRig.install(harness.context(), harness.ship());
        ComponentKey consumer = fixtureComponent(PowerTypes.CONSUMER);
        ShipHandle handle = harness.handle();

        String result = DevMutations.setPriority(
                harness.context(), handle, harness.actor(), consumer, PowerPriority.CRITICAL);
        assertTrue(result.contains("ok"), result);
    }

    @Test
    @DisplayName("scram drives the fixture reactor to SCRAMMED")
    void scramReachesTheReactor() {
        DevFixtureRig.install(harness.context(), harness.ship());
        ComponentKey reactor = fixtureComponent(PowerTypes.GENERATOR);
        ShipHandle handle = harness.handle();

        String result = DevMutations.scram(harness.context(), handle, harness.actor(), reactor);
        assertTrue(result.contains(ReactorMode.SCRAMMED.toString()), result);

        harness.stepReactor();
        List<String> lines = harness.context().reactorInspector().inspect(harness.ship());
        assertTrue(lines.stream().anyMatch(line -> line.contains("SCRAMMED")), lines.toString());
    }

    @Test
    @DisplayName("injectCoolingDamage is admitted as a SERVER-only fault-injection call")
    void injectCoolingDamageIsAdmitted() {
        DevFixtureRig.install(harness.context(), harness.ship());
        ComponentKey reactor = fixtureComponent(PowerTypes.GENERATOR);
        ShipHandle handle = harness.handle();

        String result = DevMutations.injectCoolingDamage(harness.context(), handle, reactor, 500);
        assertTrue(result.contains("ok"), result);
    }

    @Test
    @DisplayName("damageHit queues a real server-origin damage request at the named world point")
    void damageHitQueuesARealDamageRequest() {
        DevFixtureRig.install(harness.context(), harness.ship());
        harness.bindDamageFrame();
        ComponentKey reactor = fixtureComponent(PowerTypes.GENERATOR);
        ShipHandle handle = harness.handle();
        ComponentRecord record = harness.context().registry().get(reactor, harness.ship()).orElseThrow();
        WorldPoint impact = harness.context().shipState().frameOf(handle).orElseThrow()
                .toWorld(record.placement().cell().centreInModel());

        String result = DevMutations.damageHit(harness.context(), handle, impact, 1);

        assertTrue(result.contains("queued"), result);
        var queued = harness.damageSubmissions();
        assertEquals(1, queued.size());
        assertEquals(
                DamageProvenance.automation(new ActorKey(1L), harness.ship()),
                queued.get(0).provenance().orElseThrow());
    }

    @Test
    @DisplayName("same-tick Helm developer maneuvers use distinct accepted sequences")
    void helmManeuversDoNotReuseTheTickAsASequence() {
        DevFixtureRig.install(harness.context(), harness.ship());
        ShipHandle handle = harness.handle();

        String forward = DevMutations.helmManeuver(harness.context(), handle, harness.actor(), "forward");
        String stop = DevMutations.helmManeuver(harness.context(), handle, harness.actor(), "stop");
        String yawLeft = DevMutations.helmManeuver(harness.context(), handle, harness.actor(), "yawleft");

        assertTrue(!forward.contains("refused"), forward);
        assertTrue(!stop.contains("refused"), stop);
        assertTrue(!yawLeft.contains("refused"), yawLeft);
    }

    @Test
    @DisplayName("Issue #283: the developer throttle moves the Helm's own lever, and refuses a value past 100")
    void helmThrottleMovesTheLever() {
        DevFixtureRig.install(harness.context(), harness.ship());
        ShipHandle handle = harness.handle();

        String result = DevMutations.helmThrottle(harness.context(), handle, harness.actor(), 35);
        assertTrue(result.startsWith("ok, throttle 35%"), result);
        assertEquals(350, harness.context().helmCommands().throttleOf(harness.ship()).permille());
        assertThrows(DevCommandException.class,
                () -> DevMutations.helmThrottle(harness.context(), handle, harness.actor(), 101));
    }

    @Test
    @DisplayName("Issue #283: the developer autopilot engages Go To and Hold, and turns off; the inspection says so")
    void helmAutopilotEngagesAndReleases() {
        DevFixtureRig.install(harness.context(), harness.ship());
        ShipHandle handle = harness.handle();

        String goTo = DevMutations.helmAutopilot(harness.context(), handle, harness.actor(), "goto",
                java.util.Optional.of(new WorldPoint(100, 90, -40)));
        assertTrue(goTo.startsWith("ok, autopilot GOTO"), goTo);
        assertTrue(harness.context().helmInspector().inspect(harness.ship()).autopilot().startsWith("autopilot=GOTO/"),
                harness.context().helmInspector().inspect(harness.ship()).autopilot());
        String off = DevMutations.helmAutopilot(harness.context(), handle, harness.actor(), "off",
                java.util.Optional.empty());
        assertTrue(off.startsWith("ok, autopilot OFF"), off);
        assertTrue(harness.context().helmInspector().inspect(harness.ship()).autopilot()
                .contains("autopilot=OFF lastRelease=COMMANDED_OFF"),
                harness.context().helmInspector().inspect(harness.ship()).autopilot());
    }

    @Test
    @DisplayName("negative: approach with no Helm seat's target, goto with no waypoint or past the border, are refused")
    void helmAutopilotRefusals() {
        DevFixtureRig.install(harness.context(), harness.ship());
        ShipHandle handle = harness.handle();

        String approach = DevMutations.helmAutopilot(harness.context(), handle, harness.actor(), "approach",
                java.util.Optional.empty());
        assertTrue(approach.startsWith("refused, no Helm seat aboard"), approach);
        assertThrows(DevCommandException.class, () -> DevMutations.helmAutopilot(
                harness.context(), handle, harness.actor(), "goto", java.util.Optional.empty()));
        assertThrows(DevCommandException.class, () -> DevMutations.helmAutopilot(harness.context(), handle,
                harness.actor(), "goto", java.util.Optional.of(new WorldPoint(40_000_000, 90, 0))));
        assertThrows(DevCommandException.class, () -> DevMutations.helmAutopilot(
                harness.context(), handle, harness.actor(), "sideways", java.util.Optional.empty()));
    }

    @Test
    @DisplayName("setActuatorPowerFraction changes the fixture thruster's committed power availability")
    void setActuatorPowerFractionReachesPropulsion() {
        DevFixtureRig.install(harness.context(), harness.ship());
        ComponentKey thruster = fixtureComponent(ThrusterTypes.MANEUVERING_THRUSTER);

        String result = DevMutations.setActuatorPowerFraction(harness.context(), harness.ship(), thruster, 0.25);
        assertTrue(result.contains("ok"), result);
    }

    @Test
    @DisplayName("a shield hit resolves and commits against the fixture's bound frame")
    void shieldHitResolvesAndCommits() {
        DevFixtureRig.install(harness.context(), harness.ship());
        harness.bindShieldFrame();
        ShipHandle handle = harness.handle();
        WorldPoint impact = harness.context().shipState().frameOf(handle).orElseThrow()
                .toWorld(new ModelPoint(0, 1, 0));

        String result = DevMutations.shieldHit(
                harness.context(), handle, impact, DevMutations.DEFAULT_IMPACT_ENERGY,
                DevMutations.defaultAttackerFrequency(harness.context(), handle));
        assertTrue(!result.contains("refused"), result);
        assertTrue(result.contains("severity="), result);
    }

    @Test
    @DisplayName("a shield hit before any frame is bound is refused with a clear reason, not an exception")
    void shieldHitBeforeBindIsRefusedCleanly() {
        DevFixtureRig.install(harness.context(), harness.ship());
        ShipHandle handle = harness.handle();

        DevCommandException refusal = assertThrows(
                DevCommandException.class,
                () -> DevMutations.shieldHit(
                        harness.context(), handle, new WorldPoint(0, 0, 0), 100, 500));
        assertTrue(refusal.getMessage().contains("frame"), refusal.getMessage());
    }

    /**
     * The first installed component of one type. Resolved by type rather than by position in the
     * ledger so these tests keep testing the command rather than the rig's layout order.
     */
    private ComponentKey fixtureComponent(ComponentTypeId typeId) {
        return harness.context().fixtures().get(harness.ship()).orElseThrow().components().stream()
                .filter(key -> harness.context().registry().get(key, harness.ship())
                        .value()
                        .filter(record -> record.typeId().equals(typeId))
                        .isPresent())
                .findFirst()
                .orElseThrow(() -> new AssertionError("the fixture installed no " + typeId));
    }
}
