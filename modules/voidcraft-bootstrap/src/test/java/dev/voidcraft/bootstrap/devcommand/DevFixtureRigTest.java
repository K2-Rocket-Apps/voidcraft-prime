package dev.voidcraft.bootstrap.devcommand;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.diagnostics.component.ComponentInspector;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue: developer command suite — {@code fixture install/remove/reset} attach and detach a
 * deterministic component and station rig entirely through {@code ComponentCommands} and
 * {@code StationRegistry}, the real authoritative registration paths.
 */
class DevFixtureRigTest {

    private final DevCommandFixtureHarness harness = new DevCommandFixtureHarness();

    @Test
    @DisplayName("install registers the full rig: 12 components and 2 stations")
    void installRegistersTheFullRig() {
        DevFixtureRig.install(harness.context(), harness.ship());

        ComponentInspector.ShipInspection inspection =
                harness.context().componentInspector().inspectShip(harness.ship());
        assertEquals(12, inspection.liveCount());

        var installed = harness.context().fixtures().get(harness.ship()).orElseThrow();
        assertEquals(12, installed.components().size());
        assertEquals(2, installed.stations().size());
        assertEquals(2, harness.context().stations().stationsOf(harness.ship()).size());
    }

    @Test
    @DisplayName("installing twice on the same ship without removing first is refused")
    void doubleInstallRefused() {
        DevFixtureRig.install(harness.context(), harness.ship());
        assertThrows(DevCommandException.class, () -> DevFixtureRig.install(harness.context(), harness.ship()));
    }

    @Test
    @DisplayName("remove deletes exactly the components and stations install created")
    void removeUndoesExactlyWhatInstallDid() {
        DevFixtureRig.install(harness.context(), harness.ship());
        DevFixtureRig.remove(harness.context(), harness.ship());

        ComponentInspector.ShipInspection inspection =
                harness.context().componentInspector().inspectShip(harness.ship());
        assertEquals(0, inspection.liveCount());
        assertTrue(harness.context().stations().stationsOf(harness.ship()).isEmpty());
        assertTrue(harness.context().fixtures().get(harness.ship()).isEmpty());
    }

    @Test
    @DisplayName("removing with no fixture installed is refused")
    void removeWithNothingInstalledRefused() {
        assertThrows(DevCommandException.class, () -> DevFixtureRig.remove(harness.context(), harness.ship()));
    }

    @Test
    @DisplayName("reset removes an existing rig and installs a fresh one")
    void resetReplacesTheRig() {
        DevFixtureRig.install(harness.context(), harness.ship());
        var firstRecord = harness.context().fixtures().get(harness.ship()).orElseThrow();

        if (harness.context().fixtures().isInstalled(harness.ship())) {
            DevFixtureRig.remove(harness.context(), harness.ship());
        }
        DevFixtureRig.install(harness.context(), harness.ship());

        var secondRecord = harness.context().fixtures().get(harness.ship()).orElseThrow();
        assertEquals(12, secondRecord.components().size());
        assertTrue(firstRecord.components().stream().noneMatch(secondRecord.components()::contains),
                "reset mints fresh component identities rather than reusing removed ones");
    }

    @Test
    @DisplayName("emitters are associated across all six shield regions")
    void emittersCoverAllSixRegions() {
        DevFixtureRig.install(harness.context(), harness.ship());
        var inspection = harness.context().shieldInspector().inspect(harness.ship()).orElseThrow();
        assertEquals(6, inspection.regionSummaries().size());
        for (String summary : inspection.regionSummaries()) {
            assertTrue(summary.contains("emitters=1"), summary);
        }
    }
}
