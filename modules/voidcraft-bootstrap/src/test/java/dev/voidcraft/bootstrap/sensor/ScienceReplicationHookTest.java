package dev.voidcraft.bootstrap.sensor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.sensor.ScienceProjection;
import dev.voidcraft.domain.sensor.KnowledgeLedger;
import dev.voidcraft.domain.sensor.ObserverContext;
import dev.voidcraft.domain.sensor.ObserverKnowledge;
import dev.voidcraft.domain.sensor.DiscoveredSubsystems;
import dev.voidcraft.domain.sensor.Observation;
import dev.voidcraft.domain.targeting.TargetDesignation;
import dev.voidcraft.domain.targeting.TargetDesignationRegistry;
import dev.voidcraft.domain.targeting.TargetSolutionService;
import dev.voidcraft.domain.targeting.TargetSolutionTuning;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.sensor.Confidence;
import dev.voidcraft.model.sensor.ContactEstimate;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.DecayPolicy;
import dev.voidcraft.model.sensor.KnowledgeBudget;
import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.sensor.Provenance;
import dev.voidcraft.model.sensor.ScanThresholds;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.sensor.SensorCapability;
import dev.voidcraft.model.sensor.SharePolicy;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.station.StationPermissions;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.replication.sensor.ContactProjector;
import dev.voidcraft.replication.sensor.ScienceProjector;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #35: the composition-root computation that turns authoritative knowledge into the one
 * report a Science or Tactical observer is owed each tick — the piece the issue's reopen named as
 * the whole outstanding gap.
 */
class ScienceReplicationHookTest {

    private static final ShipKey OBSERVER_SHIP = new ShipKey(1L);
    private static final ShipKey TARGET_SHIP = new ShipKey(2L);
    private static final ContactProjector CONTACT_PROJECTOR = new ContactProjector(DecayPolicy.DEFAULT);
    private static final ScienceProjector SCIENCE_PROJECTOR = new ScienceProjector(ScanThresholds.DEFAULT);

    private static ObserverContext observer(long id, long actor) {
        return ObserverContext.seated(
                new ObserverId(id), new ActorKey(actor), OBSERVER_SHIP, StationRoles.SCIENCE, 0L,
                StationPermissions.standard(), SharePolicy.CREW);
    }

    private static KnowledgeLedger ledgerOf(ObserverContext... observers) {
        KnowledgeLedger ledger = new KnowledgeLedger(KnowledgeBudget.PATROL, DecayPolicy.DEFAULT);
        for (ObserverContext context : observers) {
            ledger.register(context);
        }
        return ledger;
    }

    private static void observe(KnowledgeLedger ledger, ObserverContext observer, TickStamp at) {
        ContactEstimate estimate = new ContactEstimate(
                new WorldPoint(0, 64, 0), new WorldVector(0, 0, 0), 10.0, 2.0, 20.0);
        ledger.observe(observer.id(), Observation.genuine(
                TARGET_SHIP, ScanTier.BASIC, new Confidence(700), estimate,
                Provenance.OWN_SENSORS, List.of(), at));
    }

    @Test
    @DisplayName("an observer with no contacts and no designation gets an empty report")
    void emptyObserverGetsAnEmptyReport() {
        ObserverContext science = observer(1L, 100L);
        KnowledgeLedger ledger = ledgerOf(science);
        ObserverKnowledge knowledge = ledger.knowledgeOf(science.id()).orElseThrow();
        TargetSolutionService solutions = new TargetSolutionService(
                ledger, new DiscoveredSubsystems(8), TargetSolutionTuning.DEFAULT);

        ScienceProjection report = ScienceReplicationHook.reportOf(
                CONTACT_PROJECTOR, SCIENCE_PROJECTOR, solutions, new TargetDesignationRegistry(),
                ship -> Optional.empty(), knowledge, new TickStamp(10L),
                TargetSolutionTuning.DEFAULT.analysisFreshTicks());

        assertTrue(report.knowledge().contacts().isEmpty());
        assertTrue(report.progress().isEmpty());
        assertTrue(report.solution().isEmpty());
    }

    @Test
    @DisplayName("a held contact is projected into both the base picture and scan progress")
    void aHeldContactAppearsInProgressToo() {
        ObserverContext science = observer(1L, 100L);
        KnowledgeLedger ledger = ledgerOf(science);
        observe(ledger, science, new TickStamp(10L));
        ObserverKnowledge knowledge = ledger.knowledgeOf(science.id()).orElseThrow();
        TargetSolutionService solutions = new TargetSolutionService(
                ledger, new DiscoveredSubsystems(8), TargetSolutionTuning.DEFAULT);
        SensorCapability suite = new SensorCapability(3200, 70, ScanTier.DEEP, 30, 2, 240);

        ScienceProjection report = ScienceReplicationHook.reportOf(
                CONTACT_PROJECTOR, SCIENCE_PROJECTOR, solutions, new TargetDesignationRegistry(),
                ship -> Optional.of(suite), knowledge, new TickStamp(10L),
                TargetSolutionTuning.DEFAULT.analysisFreshTicks());

        assertEquals(1, report.knowledge().contacts().size());
        assertEquals(1, report.progress().size());
        assertEquals(report.knowledge().contacts().get(0).token(), report.progress().get(0).contact());
        assertTrue(report.solution().isEmpty(), "no designation was made");
    }

    @Test
    @DisplayName("a designation that no longer resolves reports no solution rather than a stale one")
    void anUnresolvedDesignationReportsNoSolution() {
        ObserverContext tactical = observer(1L, 100L);
        KnowledgeLedger ledger = ledgerOf(tactical);
        ObserverKnowledge knowledge = ledger.knowledgeOf(tactical.id()).orElseThrow();
        TargetSolutionService solutions = new TargetSolutionService(
                ledger, new DiscoveredSubsystems(8), TargetSolutionTuning.DEFAULT);
        TargetDesignationRegistry designations = new TargetDesignationRegistry();
        // Designates a token this observer never actually earned, so solving it refuses.
        designations.designate(tactical.id(),
                TargetDesignation.ofHull(new ContactToken(999L), new TickStamp(10L)));

        ScienceProjection report = ScienceReplicationHook.reportOf(
                CONTACT_PROJECTOR, SCIENCE_PROJECTOR, solutions, designations,
                ship -> Optional.empty(), knowledge, new TickStamp(10L),
                TargetSolutionTuning.DEFAULT.analysisFreshTicks());

        assertTrue(report.solution().isEmpty());
    }

    @Test
    @DisplayName("an unchanged report is not sent again, but a changed one is")
    void shouldSendDedupesByEquality() {
        Map<Long, ScienceProjection> lastSent = new HashMap<>();
        ScienceProjection first = new ScienceProjection(
                dev.voidcraft.contract.sensor.KnowledgeProjection.empty(), List.of(), Optional.empty());
        ScienceProjection changed = new ScienceProjection(
                new dev.voidcraft.contract.sensor.KnowledgeProjection(1L, List.of()), List.of(), Optional.empty());

        assertTrue(ScienceReplicationHook.shouldSend(lastSent, 5L, first),
                "nothing has been sent to this actor yet");
        lastSent.put(5L, first);
        assertFalse(ScienceReplicationHook.shouldSend(lastSent, 5L, first),
                "an identical report must not be resent");
        assertTrue(ScienceReplicationHook.shouldSend(lastSent, 5L, changed),
                "a changed report must be sent");
    }
}
