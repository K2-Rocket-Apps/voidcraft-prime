package dev.voidcraft.bootstrap.devcommand;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.application.devcommand.ShipLintReport;
import dev.voidcraft.application.devcommand.ShipLintSeverity;
import dev.voidcraft.model.helm.HelmIntent;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class ShipLintIntegrationTest {

    @Test
    void classComparisonCountsPresentWeaponMountsInsteadOfCallingThemUnknown() {
        DevCommandFixtureHarness harness = new DevCommandFixtureHarness();
        DevFixtureRig.install(harness.context(), harness.ship());

        ShipLintReport report = new DevCommandGatewayImpl(harness.context())
                .lint(harness.handle(), Optional.of("ship-patrol"));

        assertTrue(report.findings().stream().anyMatch(f ->
                f.code().equals("class.system.weapon-mount")
                        && f.severity() == ShipLintSeverity.FAIL
                        && f.message().contains("found 0")), report.findings().toString());
    }

    @Test
    void installedFixtureIsNotFalselyMarkedBrokenAndLintIsReadOnly() {
        DevCommandFixtureHarness harness = new DevCommandFixtureHarness();
        DevFixtureRig.install(harness.context(), harness.ship());
        harness.drainPowerTopology();
        harness.runTick(HelmIntent.IDLE);
        harness.bindShieldFrame();

        var components = harness.context().registry().recordsOf(harness.ship());
        var power = harness.power().published(harness.ship());
        var rooms = harness.context().compartmentTopology().published(harness.ship());
        var stations = harness.context().stations().stationsOf(harness.ship());
        AtomicInteger events = new AtomicInteger();
        harness.context().registry().addCommitListener(event -> events.incrementAndGet());

        ShipLintReport report = new DevCommandGatewayImpl(harness.context())
                .lint(harness.handle(), Optional.empty());

        assertTrue(report.findings().stream()
                .noneMatch(f -> f.severity() == ShipLintSeverity.FAIL), report.findings().toString());
        assertEquals(components, harness.context().registry().recordsOf(harness.ship()));
        assertEquals(power, harness.power().published(harness.ship()));
        assertEquals(rooms, harness.context().compartmentTopology().published(harness.ship()));
        assertEquals(stations, harness.context().stations().stationsOf(harness.ship()));
        assertEquals(0, events.get());
        assertTrue(report.elapsedNanos() < 50_000_000L,
                "fixture lint exceeded one 50 ms tick: " + report.elapsedNanos());
    }
}
