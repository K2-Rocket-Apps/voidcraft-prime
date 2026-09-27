package dev.voidcraft.bootstrap.devcommand;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.application.devcommand.ShipLintReport;
import dev.voidcraft.application.devcommand.ShipLintSeverity;
import dev.voidcraft.application.time.SimulationClock;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.component.ComponentCommandOrigin;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.helm.HelmIntent;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class ShipLintIntegrationTest {

    @Test
    void damagedDeveloperFixtureStillFailsARealLostManeuver() {
        DevCommandFixtureHarness harness = new DevCommandFixtureHarness();
        DevFixtureRig.install(harness.context(), harness.ship());
        var forward = harness.context().propulsion().readOnlySamplesOf(harness.ship()).stream()
                .filter(sample -> sample.descriptor().thrustDirection().z() > 0.5).toList();
        assertEquals(2, forward.size());
        for (var sample : forward) {
            var key = sample.descriptor().key();
            var live = harness.context().registry().get(key, harness.ship()).orElseThrow();
            assertTrue(harness.context().componentCommands().remove(
                    ComponentCommandOrigin.SERVER, key, harness.ship(), live.revision(),
                    ComponentCause.FIXTURE, harness.currentTick()).isAvailable());
        }

        ShipLintReport report = gateway(harness)
                .lint(harness.handle(), Optional.empty());

        assertTrue(report.findings().stream().anyMatch(f ->
                f.code().equals("propulsion.axis_unavailable")
                        && f.severity() == ShipLintSeverity.FAIL
                        && f.message().contains("forward")), report.findings().toString());
    }

    @Test
    void classComparisonCountsPresentWeaponMountsInsteadOfCallingThemUnknown() {
        DevCommandFixtureHarness harness = new DevCommandFixtureHarness();
        DevFixtureRig.install(harness.context(), harness.ship());

        ShipLintReport report = gateway(harness)
                .lint(harness.handle(), Optional.of("ship-patrol"));

        assertTrue(report.findings().stream().anyMatch(f ->
                f.code().equals("class.system.weapon-mount")
                        && f.severity() == ShipLintSeverity.FAIL
                        && f.message().contains("found 0")), report.findings().toString());
    }

    @Test
    void classCountsFromDirtyTopologyCannotClaimAComparison() {
        DevCommandFixtureHarness harness = new DevCommandFixtureHarness();
        DevFixtureRig.install(harness.context(), harness.ship());
        harness.drainPowerTopology();
        var generator = harness.context().registry().recordsOf(harness.ship()).stream()
                .filter(record -> record.typeId().equals(PowerTypes.GENERATOR))
                .findFirst().orElseThrow();
        assertTrue(harness.context().componentCommands().remove(
                ComponentCommandOrigin.SERVER, generator.key(), harness.ship(),
                generator.revision(), ComponentCause.FIXTURE,
                harness.currentTick()).isAvailable());
        assertTrue(harness.context().compartmentTopology().register(
                harness.handle(), harness.currentTick()));
        assertTrue(harness.context().powerTopology().dirty(harness.ship()));
        assertTrue(harness.context().compartmentTopology().dirty(harness.ship()));

        ShipLintReport report = gateway(harness)
                .lint(harness.handle(), Optional.of("ship-patrol"));

        assertTrue(report.findings().stream().anyMatch(f ->
                f.code().equals("class.system.power-network")
                        && f.severity() == ShipLintSeverity.WARN), report.findings().toString());
        assertTrue(report.findings().stream().anyMatch(f ->
                f.code().equals("class.compartments")
                        && f.severity() == ShipLintSeverity.WARN), report.findings().toString());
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
        var componentPersistence = harness.context().registry().persistenceTarget(harness.ship());
        boolean powerDirty = harness.context().powerTopology().dirty(harness.ship());
        boolean atmosphereDirty = harness.context().compartmentTopology().dirty(harness.ship());
        var journalDetails = harness.journal().details(harness.ship());
        var journalAggregates = harness.journal().aggregates(harness.ship());
        var journalCurrentTick = harness.journal().currentTickEntries();
        long journalDropped = harness.journal().droppedFacts();
        assertTrue(!journalDetails.isEmpty(), "fixture should produce real causal evidence");
        AtomicInteger events = new AtomicInteger();
        harness.context().registry().addCommitListener(event -> events.incrementAndGet());

        ShipLintReport report = gateway(harness)
                .lint(harness.handle(), Optional.empty());

        assertTrue(report.findings().stream()
                .noneMatch(f -> f.severity() == ShipLintSeverity.FAIL), report.findings().toString());
        assertEquals(components, harness.context().registry().recordsOf(harness.ship()));
        assertEquals(power, harness.power().published(harness.ship()));
        assertEquals(rooms, harness.context().compartmentTopology().published(harness.ship()));
        assertEquals(stations, harness.context().stations().stationsOf(harness.ship()));
        assertEquals(componentPersistence,
                harness.context().registry().persistenceTarget(harness.ship()));
        assertEquals(powerDirty, harness.context().powerTopology().dirty(harness.ship()));
        assertEquals(atmosphereDirty,
                harness.context().compartmentTopology().dirty(harness.ship()));
        assertEquals(journalDetails, harness.journal().details(harness.ship()));
        assertEquals(journalAggregates, harness.journal().aggregates(harness.ship()));
        assertEquals(journalCurrentTick, harness.journal().currentTickEntries());
        assertEquals(journalDropped, harness.journal().droppedFacts());
        assertEquals(0, events.get());
        assertTrue(report.elapsedNanos() < 50_000_000L,
                "fixture lint exceeded one 50 ms tick: " + report.elapsedNanos());
    }

    private static DevCommandGatewayImpl gateway(DevCommandFixtureHarness harness) {
        return new DevCommandGatewayImpl(
                harness.context(), DevScenarioControl.NONE, new SimulationClock());
    }
}
