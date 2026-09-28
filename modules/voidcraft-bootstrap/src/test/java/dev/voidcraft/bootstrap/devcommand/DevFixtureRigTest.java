package dev.voidcraft.bootstrap.devcommand;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.diagnostics.component.ComponentInspector;
import dev.voidcraft.domain.power.PowerLinkExtension;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue: developer command suite — {@code fixture install/remove/reset} attach and detach a
 * deterministic component and station rig entirely through {@code ComponentCommands} and
 * {@code StationRegistry}, the real authoritative registration paths.
 */
class DevFixtureRigTest {

    private final DevCommandFixtureHarness harness = new DevCommandFixtureHarness();

    /**
     * Generator, storage, consumer, breaker and every trunk and riser conduit, plus every
     * thruster, one emitter per shield region, and Issue #26's launcher/magazine/point-defense
     * ordnance fixture. Spelled out as a sum rather than as a literal so a layout change has to say
     * which part of the rig grew — the conduit term reads
     * {@link DevFixtureRig#totalConduitCountFor} rather than {@code TRUNK_CONDUIT_COUNT} alone
     * because the vertical and lateral banks' risers are hull-dependent, not a fixed constant;
     * see that method's Javadoc.
     */
    private int rigComponents() {
        return 4
                + DevFixtureRig.totalConduitCountFor(harness.context(), harness.ship())
                + DevFixtureRig.THRUSTER_COUNT
                + ShieldRegion.values().length
                + DevFixtureRig.ORDNANCE_FIXTURE_COMPONENT_COUNT
                + DevFixtureRig.TRACTOR_FIXTURE_COMPONENT_COUNT;
    }

    @Test
    @DisplayName("install registers the full rig: every trunk node, thruster, emitter, and station")
    void installRegistersTheFullRig() {
        int expected = rigComponents();
        DevFixtureRig.install(harness.context(), harness.ship());

        ComponentInspector.ShipInspection inspection =
                harness.context().componentInspector().inspectShip(harness.ship());
        assertEquals(expected, inspection.liveCount());

        var installed = harness.context().fixtures().get(harness.ship()).orElseThrow();
        assertEquals(expected, installed.components().size());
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
    @DisplayName("installing on a hull with a placed power component is refused")
    void installOnAHullWithPlacedPowerIsRefused() {
        // Issue #127: a placed power_generator (or any of the five power blocks) is exactly what
        // this refusal exists for — installing the rig's own trunk beside it would double-count
        // generation. Authored directly, the way a discovery rule would author it from a placed
        // block, so this does not depend on the Fabric registration this module cannot construct.
        harness.context().registry().register(
                harness.ship(),
                PowerTypes.GENERATOR,
                new ComponentPlacement(new BlockCell(50, 50, 50), new ModelVector(0, 1, 0)),
                new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(new PowerLinkExtension(PowerTypes.GENERATOR, 64, 32, true)),
                ComponentCause.DISCOVERY,
                harness.context().tick());

        DevCommandException refusal = assertThrows(
                DevCommandException.class, () -> DevFixtureRig.install(harness.context(), harness.ship()));
        assertTrue(refusal.getMessage().contains("power component"),
                "the refusal must name what blocked the install: " + refusal.getMessage());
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
        int expected = rigComponents();
        DevFixtureRig.install(harness.context(), harness.ship());
        var firstRecord = harness.context().fixtures().get(harness.ship()).orElseThrow();

        if (harness.context().fixtures().isInstalled(harness.ship())) {
            DevFixtureRig.remove(harness.context(), harness.ship());
        }
        DevFixtureRig.install(harness.context(), harness.ship());

        var secondRecord = harness.context().fixtures().get(harness.ship()).orElseThrow();
        assertEquals(expected, secondRecord.components().size());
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
