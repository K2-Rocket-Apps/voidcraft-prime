package dev.voidcraft.bootstrap.devcommand;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.helm.AssistFlags;
import dev.voidcraft.model.helm.HelmIntent;
import dev.voidcraft.model.physics.FlightProbeSample;
import dev.voidcraft.model.physics.Wrench;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.WorldVector;
import java.util.List;
import java.util.Optional;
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
        // Pinned to the rig's own composition rather than to whatever the ledger happens to hold,
        // so a rig that silently loses a conduit or a thruster fails here as well as in
        // DevFixtureRigTest. Read before install: totalConduitCountFor only needs the ship's live
        // kinematics, which the harness already provides.
        int expected = 4
                + DevFixtureRig.totalConduitCountFor(harness.context(), harness.ship())
                + DevFixtureRig.THRUSTER_COUNT
                + ShieldRegion.values().length
                + DevFixtureRig.ORDNANCE_FIXTURE_COMPONENT_COUNT
                + DevFixtureRig.TRACTOR_FIXTURE_COMPONENT_COUNT;
        DevFixtureRig.install(harness.context(), harness.ship());
        List<String> lines = DevInspections.component(harness.context(), harness.ship());
        assertTrue(lines.stream().anyMatch(line -> line.contains("live=" + expected)),
                lines.toString());
    }

    @Test
    @DisplayName("a type-filtered component listing shows every component of that type, and only that type")
    void componentsOfTypeListsOneTypeUncapped() {
        DevFixtureRig.install(harness.context(), harness.ship());
        int conduits = DevFixtureRig.totalConduitCountFor(harness.context(), harness.ship());
        List<String> lines = DevInspections.componentsOfType(
                harness.context(), harness.ship(), "voidcraft:power/conduit");

        // Every conduit, which the unfiltered listing's 64-line cap would cut on this rig.
        assertTrue(conduits > 0);
        assertEquals("components of voidcraft:power/conduit: live=" + conduits + " shown=" + conduits
                + " truncated=false", lines.get(0));
        assertEquals(conduits, lines.size() - 1, lines.toString());
        assertTrue(lines.stream().skip(1).allMatch(line -> line.contains(" voidcraft:power/conduit ")),
                lines.toString());
    }

    @Test
    @DisplayName("a type the ship has none of names the types it does have, so a typo is not an empty ship")
    void componentsOfAnAbsentTypeNamesThePresentOnes() {
        DevFixtureRig.install(harness.context(), harness.ship());
        List<String> lines = DevInspections.componentsOfType(
                harness.context(), harness.ship(), "voidcraft:power/condiut");

        assertEquals("components of voidcraft:power/condiut: live=0 shown=0 truncated=false", lines.get(0));
        assertEquals(2, lines.size(), lines.toString());
        assertTrue(lines.get(1).startsWith("types on this ship: "), lines.toString());
        assertTrue(lines.get(1).contains("voidcraft:power/conduit"), lines.toString());
    }

    @Test
    @DisplayName("flight inspection walks the whole chain and names the link that has no answer")
    void flightInspectionWalksTheChain() {
        DevFixtureRig.install(harness.context(), harness.ship());
        harness.drainPowerTopology();
        harness.runTick(HelmIntent.IDLE);
        harness.runTick(new HelmIntent(
                new ModelVector(0, 0, 1), ModelVector.ZERO, Optional.empty(), Optional.empty(),
                1.0, AssistFlags.NONE, false));

        List<String> lines = DevInspections.flight(harness.context(), harness.handle());
        // The order is the order a Forward press travels, and each line's prefix is what a
        // developer reads down. A missing or renamed link is the whole value of the command.
        assertTrue(lines.get(0).startsWith("1 helm:"), lines.toString());
        assertTrue(lines.get(0).contains("stick:t=(0.000,0.000,1.000)"), lines.toString());
        assertTrue(lines.stream().anyMatch(line -> line.startsWith("2 demand:")), lines.toString());
        assertTrue(lines.stream().anyMatch(line -> line.startsWith("3 allocation:")), lines.toString());
        assertTrue(lines.stream().anyMatch(line -> line.startsWith("4 achieved:")), lines.toString());
        assertTrue(lines.stream().anyMatch(line -> line.startsWith("5 published:v")), lines.toString());
        // The harness has no physics probe source, and the command has to say so rather than
        // simply omitting the two lines — an absent link that reads as a missing line is exactly
        // the ambiguity this command exists to remove.
        assertTrue(lines.stream().anyMatch(line -> line.startsWith("6-7 physics:")), lines.toString());
        assertTrue(lines.stream().anyMatch(line -> line.startsWith("8 kinematicsOf:")), lines.toString());
    }

    @Test
    @DisplayName("flight inspection reports the physics thread's own account when there is one")
    void flightInspectionReportsThePhysicsProbe() {
        DevCommandFixtureHarness probed = new DevCommandFixtureHarness(
                ship -> Optional.of(new FlightProbeSample(
                        ship, 77L, new ModelPoint(8, 6.5, 8), 12L,
                        new Wrench(new ModelVector(0, 0, 5000), ModelVector.ZERO),
                        true, true, false,
                        new Wrench(new ModelVector(0, 0, 4000), ModelVector.ZERO),
                        new WorldVector(0, 0, 1), new WorldVector(0, 0, 3), 1.0 / 60.0, 900L)));
        List<String> lines = DevInspections.flight(probed.context(), probed.handle());

        assertTrue(lines.stream().anyMatch(line -> line.startsWith("6 physics consumed: engineShip=77")),
                lines.toString());
        assertTrue(lines.stream().anyMatch(line -> line.contains("frame=v12 applied=true")),
                lines.toString());
        // A body the backend has pinned discards every applied force in silence, so the command
        // must not leave that as one flag among many.
        assertTrue(lines.stream().anyMatch(line -> line.contains("static=true")), lines.toString());
        assertTrue(lines.stream().anyMatch(line -> line.contains("pinned static")), lines.toString());
        assertTrue(lines.stream().anyMatch(line -> line.contains("1.0000 -> 3.0000")), lines.toString());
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
