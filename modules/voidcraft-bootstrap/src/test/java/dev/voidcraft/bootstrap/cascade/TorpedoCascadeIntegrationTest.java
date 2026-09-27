package dev.voidcraft.bootstrap.cascade;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.atmosphere.CompartmentConnection;
import dev.voidcraft.model.atmosphere.CompartmentId;
import dev.voidcraft.model.atmosphere.CompartmentPublishedView;
import dev.voidcraft.model.atmosphere.DamageControlTaskKind;
import dev.voidcraft.model.atmosphere.DoorControlMode;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.helm.ControlAuthoritySnapshot;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.power.PowerNetworkId;
import dev.voidcraft.model.damage.EnergyAccount;
import dev.voidcraft.model.propulsion.ActuatorExclusionReason;
import dev.voidcraft.model.propulsion.AllocationOutcome;
import dev.voidcraft.model.propulsion.AllocationResult;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.atmosphere.DecompressionEntityKey;
import dev.voidcraft.model.space.ModelVector;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #31's defining scenario: one torpedo, and the whole causal chain it drives.
 *
 * <p>Every stage below is read from committed authoritative state, never from a re-derivation: the
 * shield's own impact record, the Ship API's own block samples, the component registry's own
 * membership, the power allocator's own served watts, the propulsion solution's own achieved
 * wrench, the published compartment topology's own connections, the gas solve's own pressures, and
 * the decompression view's own sources, bulkhead decisions, and damage-control tasks.
 */
class TorpedoCascadeIntegrationTest {

    private CascadeRun run;

    @BeforeEach
    void setUp() {
        run = CascadeRun.armed();
    }

    @Test
    @DisplayName("the torpedo is launched, flies, and detonates against the target's starboard flank")
    void theTorpedoReachesTheStarboardFlankThroughTheProductionPath() {
        assertTrue(run.launched(), "the production launch path must have spawned a real round");

        assertTrue(run.detonated(), "the round must have detonated against the hull");
        assertEquals(0, run.harness.projectiles.size(),
                "a detonated round must leave the real projectile registry");
    }

    @Test
    void claimReloadDeniesTheSameRealTorpedoWithoutAPhantomShieldOrHullImpact() {
        CascadeRun denied = CascadeRun.armed(CascadeShip.IMPACT_ARMOUR_CELL, harness -> {
            try {
                java.nio.file.Files.writeString(harness.protection.file(),
                        "ship." + harness.ship.value() + "=actor:72\n");
            } catch (java.io.IOException failed) {
                throw new AssertionError(failed);
            }
            assertTrue(harness.protection.reload());
        });
        assertTrue(denied.launched());
        assertEquals(0, denied.harness.projectiles.size());
        assertFalse(denied.detonated(), "a denied hit cannot produce a committed damage plan");
        assertTrue(denied.solid(CascadeShip.IMPACT_ARMOUR_CELL));
        assertTrue(denied.impact().isEmpty());
    }

    @Test
    @DisplayName("the authoritative shield logs the impact against the port region and passes energy on")
    void theShieldAbsorbsWhatItCanAndPassesTheRestOn() {
        assertTrue(run.impact().isPresent(), "the shield must have recorded a real impact");
        assertEquals(ShieldRegion.STARBOARD, run.impact().orElseThrow().region(),
                "a hit on the starboard flank must classify into the starboard region");

        // The committed energy ledger, not a re-derivation: what the region absorbed and what
        // survived it are both recorded on the plan the engine actually committed.
        EnergyAccount energy = run.energy();
        assertTrue(energy.incoming() > 0, "the warhead must have delivered real energy");
        assertTrue(energy.residual() > 0,
                "an undercharged emitter must let real energy through to the hull; ledger was " + energy);
        assertEquals(energy.incoming(), energy.shieldAbsorbed() + energy.residual(),
                "the ledger must account for every joule: " + energy);
    }

    @Test
    @DisplayName("remaining energy removes the layered flank and opens Deck 6 starboard to vacuum")
    void theHullOpensAndDeckSixStarboardMeetsVacuum() {
        assertFalse(run.solid(CascadeShip.IMPACT_ARMOUR_CELL),
                "the outer armour layer must be gone");
        assertFalse(run.solid(CascadeShip.IMPACT_PLATING_CELL),
                "the inner plating layer must be gone");

        CompartmentPublishedView after = run.published();
        CompartmentId deck6Starboard = run.deck6Starboard();
        Optional<CompartmentConnection> vacuum = after.connections().values().stream()
                .filter(CompartmentConnection::vacuum)
                .filter(connection -> connection.endpoints().contains(deck6Starboard))
                .findFirst();
        assertTrue(vacuum.isPresent(),
                "Deck 6 starboard must be joined to vacuum by a real connection; connections were "
                        + after.connections().values());
        assertTrue(after.compartments().get(deck6Starboard).breached(),
                "and the compartment itself must report that it is breached");
        assertTrue(run.harness.atmosphere.breachCells(run.harness.ship).size() > 0,
                "the topology must retain the durable breach cells that opened it");
    }

    @Test
    @DisplayName("the topology version advances rather than the compartment being replaced silently")
    void theTopologyVersionAdvances() {
        assertTrue(run.topologyVersionAfter() > run.topologyVersionBefore(),
                "a breach must publish a new topology version: "
                        + run.topologyVersionBefore() + " -> " + run.topologyVersionAfter());
    }

    @Test
    @DisplayName("the critical conduit is destroyed in place and the power graph rebuilds without it")
    void theConduitIsDestroyedAndTheGraphRebuilds() {
        assertEquals(ComponentOperatingState.OPERATIONAL,
                run.conduitBefore().orElseThrow().operatingState(),
                "the fixture must have had a working conduit at the critical cell to begin with");
        assertFalse(run.solid(CascadeShip.CRITICAL_CONDUIT_CELL),
                "the conduit's block must be gone");

        // Damage commits blocks without publishing a structure event, so discovery never hears
        // about the removal and the record is not retired: the engine strikes the component itself
        // to zero health in the same plan. That is the production mechanism, and asserting the
        // record had vanished instead would be asserting a system this repository does not have.
        ComponentRecord after =
                run.harness.powerComponentAt(CascadeShip.CRITICAL_CONDUIT_CELL).orElseThrow();
        assertEquals(ComponentOperatingState.DESTROYED, after.operatingState(),
                "the blast must have struck the conduit component itself");
        assertEquals(0, after.health().current(), "and taken its health to zero");

        assertTrue(run.powerVersionAfter() > run.powerVersionBefore(),
                "the power graph must republish after losing a node: "
                        + run.powerVersionBefore() + " -> " + run.powerVersionAfter());
    }

    @Test
    @DisplayName("an undamaged conduit downstream of the break is isolated by the graph, not by damage")
    void theDownstreamRunIsIsolatedRatherThanDestroyed() {
        ComponentRecord downstream =
                run.harness.powerComponentAt(CascadeShip.DOWNSTREAM_CONDUIT_CELL).orElseThrow();
        assertEquals(ComponentOperatingState.OPERATIONAL, downstream.operatingState(),
                "the conduit forward of the blast must be physically intact");

        assertTrue(run.downstreamSharedTrunkBefore(),
                "before the hit the forward run and the trunk must have been one network");
        // Both sides have to be named before they can be compared. This assertion used to read
        // TRUNK_TOP_CELL, which the blast did not reach until Issue #121 composed the production
        // lock provider and the footprint moved one cell forward; after that it passed because one
        // side had been blown up rather than because the graph split, which is the same green for
        // the opposite reason. Issue #174 fixed the flooring quantiser behind that shift and the
        // footprint moved back, so the old assertion would be green for the original reason again
        // — which is exactly why it is not worth restoring: it was right by accident either way.
        // Deck 1's generation is five decks below any blast, and asserting both sides are present
        // is what stops an absence standing in for a split.
        Optional<PowerNetworkId> aft =
                run.harness.networkOf(CascadeShip.DECK_1_GENERATOR_CELL);
        Optional<PowerNetworkId> forward =
                run.harness.networkOf(CascadeShip.DOWNSTREAM_CONDUIT_CELL);
        assertTrue(aft.isPresent(), "the aft half must still be on a network");
        assertTrue(forward.isPresent(), "and so must the forward half, or there is nothing to compare");
        assertNotEquals(aft, forward, "losing the middle of the run must split the graph in two");
        assertEquals(0, run.harness.generationServing(CascadeShip.DOWNSTREAM_CONDUIT_CELL),
                "and the forward half must be left with no generation at all");
    }

    @Test
    @DisplayName("the starboard thruster loses delivered power while the port thruster keeps it")
    void theStarboardThrusterIsDepoweredAndThePortOneIsNot() {
        assertEquals(8, run.starboardThrusterServedBefore(),
                "the starboard thruster must have been fully served before the hit");

        assertEquals(0, run.harness.deliveredWatts(run.harness.starboardThruster),
                "with its only feed severed the starboard thruster must be served nothing");
        assertEquals(8, run.harness.deliveredWatts(run.harness.portThruster),
                "the port thruster is on the other trunk and must be untouched");
    }

    @Test
    @DisplayName("Deck 6 starboard vents while the sealed port half holds its air")
    void deckSixStarboardVentsAndPortHolds() {
        assertTrue(run.harness.pressureAt(CascadeShip.DECK_6_STARBOARD_SAMPLE) < 50_000.0,
                "the breached room must actually be losing air, was "
                        + run.harness.pressureAt(CascadeShip.DECK_6_STARBOARD_SAMPLE));
        assertTrue(run.harness.pressureAt(CascadeShip.DECK_6_PORT_SAMPLE) > 90_000.0,
                "the sealed half must hold, was "
                        + run.harness.pressureAt(CascadeShip.DECK_6_PORT_SAMPLE));
        assertTrue(run.harness.pressureAt(CascadeShip.DECK_5_SAMPLE) > 90_000.0,
                "the stronger Deck 5 plating must keep the deck sealed, was "
                        + run.harness.pressureAt(CascadeShip.DECK_5_SAMPLE));
        assertTrue(run.harness.pressureAt(CascadeShip.DECK_1_SAMPLE) > 90_000.0,
                "and a breach on Deck 6 must never reach Deck 1");
    }

    @Test
    @DisplayName("decompression publishes a real source and the bridge raises a linked atmosphere alarm")
    void decompressionAndTheBridgeAgreeOnTheSameCause() {
        assertTrue(run.decompressionSourceSeen(),
                "the authoritative decompression view must name the breach as a source");
        assertTrue(run.atmosphereAlertSeen(),
                "and the bridge must raise an atmosphere alert linked to that same connection");
    }

    @Test
    @DisplayName("the port life-support unit starves on the same severed conduit")
    void lifeSupportStarvesOnTheSameCause() {
        ComponentKey unit = run.starboardLifeSupport();
        assertTrue(run.harness.demandedWatts(unit) > 0,
                "a venting room must give its life-support unit real work to do");
        assertEquals(0, run.harness.deliveredWatts(unit),
                "but the severed conduit must leave that demand unserved");
    }

    @Test
    @DisplayName("the allocator drops the depowered thruster and the achieved wrench changes with it")
    void theFlightEnvelopeActuallyChanges() {
        AllocationResult before = run.solutionBefore().allocation();
        assertEquals(AllocationOutcome.ACHIEVED, before.outcome(),
                "before the hit both thrusters must have answered the stick in full");
        assertTrue(run.solutionBefore().feasibility().exclusions().isEmpty(),
                "and no actuator should have been excluded: "
                        + run.solutionBefore().feasibility().exclusions());

        assertEquals(ActuatorExclusionReason.POWER_STARVED,
                run.harness.exclusionOf(run.harness.starboardThruster).orElse(null),
                "the severed conduit must take the starboard thruster out of the allocator's feasible set");
        AllocationResult after = run.harness.solution().orElseThrow().allocation();
        assertNotEquals(before.achieved(), after.achieved(),
                "the wrench the ship can actually produce must change: "
                        + before.achieved() + " -> " + after.achieved());
    }

    @Test
    @DisplayName("Helm is left with asymmetric authority, not merely less of it")
    void helmReportsAsymmetricAuthority() {
        assertEquals(4, run.authorityBefore().feasibleCount(),
                "all four thrusters must have been feasible before the hit");
        assertEquals(0, run.authorityBefore().excludedCount());

        ControlAuthoritySnapshot after = run.harness.authority().orElseThrow();
        assertEquals(3, after.feasibleCount(),
                "Helm must report one fewer usable actuator");
        assertEquals(1, after.excludedCount(),
                "and must report exactly why it lost it");

        // Reduced is not the whole story, and the difference matters to a pilot: the ship can still
        // fly straight, but only by flying lopsided. The lower pair is mirrored about the centre of
        // mass, so an intact ship answers a forward stick with equal throttles on both. With the
        // upper starboard thruster gone, the allocator has to break that symmetry to keep the torques
        // cancelling — which is exactly the asymmetric handling Issue #13 built the allocator for.
        assertEquals(0.0, run.lowerThrottleSpreadBefore(), 1.0e-9,
                "an intact ship must answer a pure forward stick symmetrically");
        assertTrue(Math.abs(run.harness.throttleOf(run.harness.lowerStarboardThruster)
                        - run.harness.throttleOf(run.harness.lowerPortThruster)) > 1.0e-6,
                "after the hit the mirrored pair must be driven asymmetrically; starboard="
                        + run.harness.throttleOf(run.harness.lowerStarboardThruster) + " port="
                        + run.harness.throttleOf(run.harness.lowerPortThruster));
    }

    @Test
    @DisplayName("the armed blast door closes itself and re-seals the port half")
    void theArmedBulkheadClosesOnTheBreach() {
        assertTrue(run.bulkheadOpenBefore(),
                "the fixture must have armed the door while it was standing open");

        assertTrue(run.bulkheadClosedAfter(),
                "an armed bulkhead must close itself when a pressure path opens across it");
        assertFalse(run.harness.door().open(),
                "and the door's own committed extension must record it as closed");
        assertEquals(DoorControlMode.AUTOMATIC, run.harness.door().controlMode(),
                "still in automatic control, not manually forced shut");
        assertTrue(run.closingStatus().orElseThrow().servedWatts() > 0,
                "the close must have been paid for with real delivered watts, was "
                        + run.closingStatus().orElseThrow());
    }

    @Test
    @DisplayName("crew see the breach as damage-control work, not just an alarm")
    void damageControlWorkIsRaisedForTheRealCells() {
        assertTrue(run.taskKindsSeen().contains(DamageControlTaskKind.SEAL_BREACH),
                "sealing the breach must be raised as work; kinds seen were " + run.taskKindsSeen());
    }

    @Test
    @DisplayName("suction pulls the crewman on the breach's high-pressure side, and only that one")
    void entitiesOnTheHighPressureSideAreMoved() {
        assertTrue(run.entityPulledTowardBreach(),
                "the authoritative solve must have applied a velocity change to a staged crewman");

        Map<DecompressionEntityKey, ModelVector> applied = run.harness.entities.applied();
        assertTrue(applied.containsKey(run.highSideCrew()),
                "the crewman on the high-pressure side must be pulled toward the aperture; "
                        + "applied=" + applied + " deck5Pressure="
                        + run.harness.pressureAt(CascadeShip.DECK_5_SAMPLE)
                        + " deck6Pressure="
                        + run.harness.pressureAt(CascadeShip.DECK_6_STARBOARD_SAMPLE));
        assertFalse(applied.containsKey(run.lowSideCrew()),
                "and the one on the low-pressure side must not be: suction has a direction, and a "
                        + "test that only asked whether anything moved would not notice if it lost it");
        assertFalse(applied.containsKey(run.sealedDeckCrew()),
                "a nearby crewman in sealed Deck 5 must not be pulled across compartment walls");
        assertTrue(applied.get(run.highSideCrew()).length() > 0.0,
                "the applied change must be a real velocity, not a zero vector");
    }

    @Test
    @DisplayName("nothing about the port half of the ship changed")
    void theUndamagedHalfIsUntouched() {
        assertTrue(run.solid(CascadeShip.PORT_THRUSTER_CELL.offset(0, 0, 0)),
                "the port thruster's mount block must still be there");
        assertNotEquals(run.deck6Starboard(),
                run.harness.compartmentAt(CascadeShip.DECK_6_PORT_SAMPLE).orElseThrow(),
                "the two halves must still be distinct compartments");
    }
}
