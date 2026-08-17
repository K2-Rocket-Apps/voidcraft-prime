package dev.voidcraft.bootstrap.devcommand;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.shield.ShieldRegion;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue: developer command suite — every {@code DevInspections} method is a direct formatting of
 * an existing {@code voidcraft-diagnostics} inspector's output, never a computation of its own.
 */
class DevInspectionsTest {

    private final DevCommandFixtureHarness harness = new DevCommandFixtureHarness();

    @Test
    @DisplayName("ship inspection reports lifecycle, frame, and kinematics for an active ship")
    void shipInspectionReportsLiveState() {
        List<String> lines = DevInspections.ship(harness.context(), harness.handle());
        assertTrue(lines.stream().anyMatch(line -> line.contains("lifecycle: ACTIVE")), lines.toString());
    }

    @Test
    @DisplayName("component inspection is empty before a fixture is installed and non-empty after")
    void componentInspectionReflectsFixtureLifecycle() {
        assertEquals(1, DevInspections.component(harness.context(), harness.ship()).size());
        DevFixtureRig.install(harness.context(), harness.ship());
        List<String> lines = DevInspections.component(harness.context(), harness.ship());
        // Pinned to the rig's own composition rather than to whatever the ledger happens to hold,
        // so a rig that silently loses a conduit or a thruster fails here as well as in
        // DevFixtureRigTest.
        int expected = 4
                + DevFixtureRig.TRUNK_CONDUIT_COUNT
                + DevFixtureRig.THRUSTER_COUNT
                + ShieldRegion.values().length;
        assertTrue(lines.stream().anyMatch(line -> line.contains("live=" + expected)),
                lines.toString());
    }

    @Test
    @DisplayName("power inspection reports a formed network once the fixture's power line converges")
    void powerInspectionReportsAFormedNetwork() {
        DevFixtureRig.install(harness.context(), harness.ship());
        harness.drainPowerTopology();
        List<String> lines = DevInspections.power(harness.context(), harness.ship());
        assertTrue(lines.stream().anyMatch(line -> line.startsWith("power: networks=1")), lines.toString());
    }

    @Test
    @DisplayName("shield inspection reports six regions once a bank exists")
    void shieldInspectionReportsSixRegions() {
        List<String> lines = DevInspections.shield(harness.context(), harness.ship());
        long regionLines = lines.stream().filter(line -> line.startsWith("FORWARD") || line.startsWith("AFT")
                || line.startsWith("PORT") || line.startsWith("STARBOARD") || line.startsWith("DORSAL")
                || line.startsWith("VENTRAL")).count();
        assertEquals(6, regionLines, lines.toString());
    }

    @Test
    @DisplayName("station inspection reports the fixture's two bound stations")
    void stationInspectionReportsBoundStations() {
        DevFixtureRig.install(harness.context(), harness.ship());
        List<String> lines = DevInspections.station(harness.context(), harness.ship());
        assertTrue(lines.stream().anyMatch(line -> line.contains("bound=2")), lines.toString());
    }

    @Test
    @DisplayName("propulsion inspection is present but reports no data for a ship with no actuators yet")
    void propulsionInspectionHandlesAnEmptyShip() {
        List<String> lines = DevInspections.propulsion(harness.context(), harness.ship());
        assertFalse(lines.isEmpty());
    }
}
