package dev.voidcraft.bootstrap.devcommand;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.helm.HelmIntent;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue: developer command suite — {@code smoke run} exercises every subsystem through the same
 * fixture, mutation, and inspection paths the standalone commands use. Every check must actually
 * pass on a correctly wired fixture: a smoke test that always reports green regardless of state
 * would be worse than none.
 */
class DevSmokeTestTest {

    private final DevCommandFixtureHarness harness = new DevCommandFixtureHarness();

    @Test
    @DisplayName("every check passes on a freshly wired fixture once topology and the shield frame have settled")
    void allChecksPassOnAHealthyFixture() {
        DevFixtureRig.install(harness.context(), harness.ship());
        harness.drainPowerTopology();
        // One whole tick, because the checks that matter here read what the live loop produced:
        // the served power fraction P5 writes and the feasible set P6 reduces. A smoke run in the
        // same tick as the install is reading state no phase has computed yet, which is exactly
        // what the walkthrough tells a developer to wait for.
        harness.runTick(HelmIntent.IDLE);
        harness.bindShieldFrame();

        List<DevSmokeTest.SmokeCheck> checks =
                DevSmokeTest.run(harness.context(), harness.handle(), harness.actor());

        long failed = checks.stream().filter(check -> !check.passed()).count();
        assertEquals(0, failed, checks.toString());
        assertTrue(checks.size() >= 8, "the smoke run should exercise at least one check per subsystem");
    }

    @Test
    @DisplayName("the power-topology check fails honestly when topology has not been drained yet")
    void powerCheckFailsBeforeTopologyConverges() {
        List<DevSmokeTest.SmokeCheck> checks =
                DevSmokeTest.run(harness.context(), harness.handle(), harness.actor());

        DevSmokeTest.SmokeCheck powerCheck = checks.stream()
                .filter(check -> check.name().equals("power topology formed a network"))
                .findFirst()
                .orElseThrow(() -> new AssertionError("power-topology check did not run: " + checks));
        assertTrue(!powerCheck.passed(), "topology was never drained, so the network cannot have formed yet");
    }

    @Test
    @DisplayName("running smoke again reuses the already-installed fixture rather than refusing")
    void secondRunReusesTheExistingFixture() {
        harness.drainPowerTopology();
        harness.bindShieldFrame();
        DevSmokeTest.run(harness.context(), harness.handle(), harness.actor());
        int installedAfterFirstRun =
                harness.context().fixtures().get(harness.ship()).orElseThrow().components().size();

        List<DevSmokeTest.SmokeCheck> secondRun =
                DevSmokeTest.run(harness.context(), harness.handle(), harness.actor());

        int installedAfterSecondRun =
                harness.context().fixtures().get(harness.ship()).orElseThrow().components().size();
        assertEquals(installedAfterFirstRun, installedAfterSecondRun);
        assertTrue(secondRun.stream().anyMatch(DevSmokeTest.SmokeCheck::passed));
    }
}
