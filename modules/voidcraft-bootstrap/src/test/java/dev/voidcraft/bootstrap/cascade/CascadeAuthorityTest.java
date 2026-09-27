package dev.voidcraft.bootstrap.cascade;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.atmosphere.DecompressionShipProjection;
import dev.voidcraft.contract.component.ObserverRelation;
import dev.voidcraft.model.atmosphere.CompartmentGasRecord;
import dev.voidcraft.replication.atmosphere.DecompressionProjector;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The authority half of Issue #31: who may learn what the cascade produced, whether the same shot
 * produces the same outcome twice, and whether the outcome survives a save and reload.
 *
 * <p>Every outcome the cascade produces is server-owned. These cases prove that the parts of it a
 * client may be told are decided by role and permission rather than by proximity, that the run is
 * reproducible rather than incidentally right once, and that a reload rebuilds the same
 * authoritative gas state rather than a plausible-looking substitute.
 */
class CascadeAuthorityTest {

    private static final DecompressionProjector PROJECTOR = new DecompressionProjector();

    @Test
    @DisplayName("the same shot against the same ship produces the same outcome twice")
    void theCascadeIsDeterministicAcrossRuns() {
        CascadeRun first = CascadeRun.armed();
        CascadeRun second = CascadeRun.armed();

        assertEquals(first.detonationTick(), second.detonationTick(),
                "the round must arrive on the same tick both times");
        assertEquals(first.energy(), second.energy(),
                "and the committed energy ledger must be identical");
        assertEquals(
                first.committedPlans.get(0).mutations(),
                second.committedPlans.get(0).mutations(),
                "the same cells must be removed, in the same order");
        assertEquals(
                first.topologyVersionAfter() - first.topologyVersionBefore(),
                second.topologyVersionAfter() - second.topologyVersionBefore(),
                "the topology must advance by the same number of versions");
        assertEquals(
                first.harness.deliveredWatts(first.harness.starboardThruster),
                second.harness.deliveredWatts(second.harness.starboardThruster),
                "and the starboard thruster must end up served the same watts");
        assertEquals(first.taskKindsSeen(), second.taskKindsSeen(),
                "the same damage-control work must be raised");
    }

    @Test
    @DisplayName("an owner with Damage Control sees the breach; the same owner without it does not")
    void damageControlPermissionGatesTheBreachDetail() {
        CascadeRun run = CascadeRun.armed();

        DecompressionShipProjection permitted = PROJECTOR.project(
                run.harness.decompression, run.harness.ship, ObserverRelation.OWNER, true);
        assertTrue(permitted.available(), "an entitled owner must receive the projection");
        assertTrue(permitted.topologyVersion() > 0L,
                "and must be told which authoritative topology it describes");

        DecompressionShipProjection unpermitted = PROJECTOR.project(
                run.harness.decompression, run.harness.ship, ObserverRelation.OWNER, false);
        assertFalse(unpermitted.available(),
                "the same owner without Damage Control must be told nothing at all");
        assertEquals(0L, unpermitted.topologyVersion(),
                "not even the version, which would leak that something changed");
    }

    @Test
    @DisplayName("an unauthorized observer learns nothing about the interior, not even that it is breached")
    void anUnauthorizedObserverIsOmittedEntirely() {
        CascadeRun run = CascadeRun.armed();

        DecompressionShipProjection projection = PROJECTOR.project(
                run.harness.decompression, run.harness.ship, ObserverRelation.UNAUTHORIZED, true);

        assertFalse(projection.available(),
                "an unauthorized observer must be omitted even holding Damage Control elsewhere");
        assertEquals(0L, projection.topologyVersion(),
                "must receive no version, which would leak that something changed");
        assertEquals(0, projection.sources().size(),
                "must receive no aperture, cell, or gradient");
        assertEquals(0, projection.tasks().size(),
                "must receive no damage-control work");
        assertEquals(0, projection.affectedEntityCount(),
                "and must not even learn how many people the breach reached");
    }

    @Test
    @DisplayName("the vented and the sealed compartments both survive a save and reload")
    void theOutcomeSurvivesASaveAndReload() {
        CascadeRun run = CascadeRun.armed();
        double ventedBefore = run.harness.pressureAt(CascadeShip.DECK_6_STARBOARD_SAMPLE);
        double sealedBefore = run.harness.pressureAt(CascadeShip.DECK_6_PORT_SAMPLE);
        assertTrue(ventedBefore < 50_000.0, "the run must have left one room venting");
        assertTrue(sealedBefore > 90_000.0, "and one room holding");

        // The production save/restore shape: the authoritative gas records are read out, the ship
        // is taken through a real lifecycle epoch, and the records are installed back against the
        // topology the reload rebuilt from the same authoritative blocks.
        List<CompartmentGasRecord> saved = run.harness.gas.gasRecords(run.harness.ship);
        assertFalse(saved.isEmpty(), "there must be gas state to save");

        run.harness.world.suspend(run.harness.ship);
        run.harness.world.reload(run.harness.ship);
        run.harness.settle();
        int installed = run.harness.gas.install(run.harness.ship, saved);
        assertEquals(saved.size(), installed,
                "every saved compartment must rebind to the reloaded topology");
        run.harness.run(4);

        assertEquals(ventedBefore, run.harness.pressureAt(CascadeShip.DECK_6_STARBOARD_SAMPLE), 5_000.0,
                "the vented room must come back vented, not refilled");
        assertEquals(sealedBefore, run.harness.pressureAt(CascadeShip.DECK_6_PORT_SAMPLE), 5_000.0,
                "and the sealed room must come back holding its air");
        assertTrue(run.harness.atmosphere.breachCells(run.harness.ship).size() > 0,
                "the durable breach must still be there after the reload");
    }

    @Test
    @DisplayName("reinstalling the same saved gas twice does not duplicate or double-count it")
    void reinstallingTheSameSaveIsIdempotent() {
        CascadeRun run = CascadeRun.armed();
        List<CompartmentGasRecord> saved = run.harness.gas.gasRecords(run.harness.ship);

        run.harness.gas.install(run.harness.ship, saved);
        run.harness.run(2);
        double once = run.harness.pressureAt(CascadeShip.DECK_6_PORT_SAMPLE);
        run.harness.gas.install(run.harness.ship, saved);
        run.harness.run(2);
        double twice = run.harness.pressureAt(CascadeShip.DECK_6_PORT_SAMPLE);

        assertEquals(once, twice, 1_000.0,
                "a replayed restore must be idempotent, not additive");
        assertNotEquals(0.0, twice, "and must not have wiped the compartment either");
    }
}
