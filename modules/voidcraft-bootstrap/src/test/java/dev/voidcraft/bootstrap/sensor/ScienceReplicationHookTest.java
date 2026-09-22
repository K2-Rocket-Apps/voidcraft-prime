package dev.voidcraft.bootstrap.sensor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.sensor.ScienceHudPresentation;
import dev.voidcraft.contract.lock.LockProjection;
import dev.voidcraft.contract.pointdefense.PointDefenseProjection;
import dev.voidcraft.contract.sensor.ScienceProjection;
import dev.voidcraft.domain.lock.LockRecord;
import dev.voidcraft.domain.lock.LockRegistry;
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
import dev.voidcraft.model.ewar.InterferenceBand;
import dev.voidcraft.model.lock.LockCause;
import dev.voidcraft.model.lock.LockCycle;
import dev.voidcraft.model.lock.LockState;
import dev.voidcraft.model.lock.LockTuning;
import dev.voidcraft.model.pointdefense.PointDefenseModeCounts;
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
import dev.voidcraft.model.station.CommandDomain;
import dev.voidcraft.model.station.StationPermissions;
import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.replication.lock.LockProjector;
import dev.voidcraft.replication.sensor.ContactProjector;
import dev.voidcraft.replication.sensor.ScienceProjector;
import dev.voidcraft.replication.sensor.ScienceReportCadence;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.function.ToIntFunction;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #35: the composition-root computation that turns authoritative knowledge into the one
 * report a Science or Tactical observer is owed each tick — the piece the issue's reopen named as
 * the whole outstanding gap.
 *
 * <p>Issue #36 adds two sections to the same report, and the same rule governs them: a seat is
 * published its own locks and its own suite's interference band, and never another seat's.
 */
class ScienceReplicationHookTest {

    private static final ShipKey OBSERVER_SHIP = new ShipKey(1L);
    private static final ShipKey TARGET_SHIP = new ShipKey(2L);
    private static final ContactProjector CONTACT_PROJECTOR = new ContactProjector(DecayPolicy.DEFAULT);
    private static final ScienceProjector SCIENCE_PROJECTOR = new ScienceProjector(ScanThresholds.DEFAULT);
    private static final LockProjector LOCK_PROJECTOR = new LockProjector();
    private static final Optional<LockRegistry> NO_LOCKS = Optional.empty();
    private static final ToIntFunction<ShipKey> NO_INTERFERENCE = ship -> 0;
    private static final Function<ShipKey, PointDefenseModeCounts> NO_POINT_DEFENSE =
            ship -> PointDefenseModeCounts.NONE;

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
                CONTACT_PROJECTOR, SCIENCE_PROJECTOR, LOCK_PROJECTOR, solutions,
                new TargetDesignationRegistry(), NO_LOCKS, ship -> Optional.empty(),
                NO_INTERFERENCE, NO_POINT_DEFENSE, knowledge, new TickStamp(10L),
                TargetSolutionTuning.DEFAULT.analysisFreshTicks());

        assertTrue(report.knowledge().contacts().isEmpty());
        assertTrue(report.progress().isEmpty());
        assertTrue(report.solution().isEmpty());
        assertTrue(report.locks().isEmpty());
        assertEquals(InterferenceBand.NONE, report.interference());
    }

    @Test
    @DisplayName("the report a seat that stood up is sent last is vacant, so its HUD stops drawing a picture")
    void theRetirementReportIsVacant() {
        assertTrue(ScienceHudPresentation.vacant(ScienceReplicationHook.VACANT),
                "the client must read the last report as holding nothing");
        assertTrue(ScienceReplicationHook.VACANT.knowledge().contacts().isEmpty());
        assertTrue(ScienceReplicationHook.VACANT.locks().isEmpty(),
                "every lock the seat held is released on the client too");
    }

    @Test
    @DisplayName("a seat that stood up is sent the vacant report once; an active or offline one is not")
    void onlyRetiredOnlineSeatsAreToldOnce() {
        ScienceReportCadence cadence = new ScienceReportCadence();
        cadence.sent(1L, ScienceReplicationHook.VACANT, 10L);
        cadence.sent(2L, ScienceReplicationHook.VACANT, 10L);
        cadence.sent(3L, ScienceReplicationHook.VACANT, 10L);
        Map<Long, String> online = Map.of(1L, "stood-up", 2L, "still-seated");
        List<String> delivered = new ArrayList<>();

        Set<Long> told = ScienceReplicationHook.notifyRetired(cadence, Set.of(2L), online::get,
                (player, report) -> delivered.add(player + (ScienceHudPresentation.vacant(report) ? ":vacant" : "")));

        assertEquals(Set.of(1L), told, "the seated actor is not told, and the offline one cannot be");
        assertEquals(List.of("stood-up:vacant"), delivered);
        assertEquals(Set.of(), ScienceReplicationHook.notifyRetired(cadence, Set.of(2L), online::get,
                (player, report) -> delivered.add(player)), "a seat is told it stood up once, not every tick");
    }

    @Test
    @DisplayName("a vacant report the client could not take is not counted as told")
    void anUndeliveredVacantReportIsNotCounted() {
        ScienceReportCadence cadence = new ScienceReportCadence();
        cadence.sent(1L, ScienceReplicationHook.VACANT, 10L);

        assertEquals(Set.of(), ScienceReplicationHook.notifyRetired(cadence, Set.of(), actor -> "player",
                (player, report) -> false));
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
                CONTACT_PROJECTOR, SCIENCE_PROJECTOR, LOCK_PROJECTOR, solutions,
                new TargetDesignationRegistry(), NO_LOCKS, ship -> Optional.of(suite),
                NO_INTERFERENCE, NO_POINT_DEFENSE, knowledge, new TickStamp(10L),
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
                CONTACT_PROJECTOR, SCIENCE_PROJECTOR, LOCK_PROJECTOR, solutions, designations,
                NO_LOCKS, ship -> Optional.empty(), NO_INTERFERENCE, NO_POINT_DEFENSE, knowledge,
                new TickStamp(10L),
                TargetSolutionTuning.DEFAULT.analysisFreshTicks());

        assertTrue(report.solution().isEmpty());
    }

    @Test
    @DisplayName("an unchanged report is not sent again, but a changed one is")
    void theHooksCadenceDedupesByEquality() {
        ScienceReportCadence cadence = new ScienceReportCadence();
        ScienceProjection first = new ScienceProjection(
                dev.voidcraft.contract.sensor.KnowledgeProjection.empty(), List.of(), Optional.empty(),
                List.of(), InterferenceBand.NONE,
                Optional.empty());
        ScienceProjection changed = new ScienceProjection(
                new dev.voidcraft.contract.sensor.KnowledgeProjection(1L, List.of()), List.of(),
                Optional.empty(), List.of(), InterferenceBand.NONE,
                Optional.empty());

        assertTrue(cadence.due(5L, first, 100L), "nothing has been sent to this actor yet");
        cadence.sent(5L, first, 100L);
        assertFalse(cadence.due(5L, first, 200L), "an identical report must not be resent");
        assertTrue(cadence.due(5L, changed, 200L), "a changed report must be sent");
    }

    @Test
    @DisplayName("a seat's own locks and its own suite's interference band are published to it")
    void ownLocksAndInterferenceArePublished() {
        ObserverContext tactical = observer(1L, 100L);
        ObserverContext other = observer(2L, 200L);
        KnowledgeLedger ledger = ledgerOf(tactical, other);
        observe(ledger, tactical, new TickStamp(10L));
        ObserverKnowledge knowledge = ledger.knowledgeOf(tactical.id()).orElseThrow();
        TargetSolutionService solutions = new TargetSolutionService(
                ledger, new DiscoveredSubsystems(8), TargetSolutionTuning.DEFAULT);
        LockRegistry locks = new LockRegistry(LockTuning.DEFAULT);
        locks.put(lock(tactical.id(), TARGET_SHIP, 41L, LockState.LOCKED, 820));
        locks.put(lock(other.id(), new ShipKey(3L), 77L, LockState.LOCKED, 900));

        ScienceProjection report = ScienceReplicationHook.reportOf(
                CONTACT_PROJECTOR, SCIENCE_PROJECTOR, LOCK_PROJECTOR, solutions,
                new TargetDesignationRegistry(), Optional.of(locks), ship -> Optional.empty(),
                ship -> 420, NO_POINT_DEFENSE, knowledge, new TickStamp(10L),
                TargetSolutionTuning.DEFAULT.analysisFreshTicks());

        assertEquals(1, report.locks().size(), "a seat is shown its own locks and nobody else's");
        LockProjection projected = report.locks().get(0);
        assertEquals(new ContactToken(41L), projected.contact());
        assertEquals(LockState.LOCKED, projected.state());
        assertEquals(800, projected.deliveredQualityPermille(),
                "quality is published in hundredths: the exact number divided back into the "
                        + "jamming strength beside it in the same report");
        assertEquals(InterferenceBand.MODERATE, report.interference());
    }

    @Test
    @DisplayName("a seat that may command point defense is shown how its own array is set")
    void anEntitledSeatIsShownItsPointDefenseArray() {
        ObserverContext tactical = seatedAs(StationRoles.TACTICAL, 1L, 100L);

        ScienceProjection report = reportFor(tactical, ship -> new PointDefenseModeCounts(1, 3, 2));

        assertEquals(Optional.of(new PointDefenseProjection(1, 3, 2)), report.pointDefense());
    }

    @Test
    @DisplayName("a seat with no WEAPONS domain is shown nothing, and the array is never even read for it")
    void aSeatWithoutTheWeaponsDomainIsShownNothing() {
        for (StationRole role : List.of(
                StationRoles.HELM, StationRoles.SCIENCE, StationRoles.ENGINEERING,
                StationRoles.CAPTAIN, StationRoles.DAMAGE_CONTROL)) {
            ObserverContext seat = seatedAs(role, 1L, 100L);
            int[] reads = {0};

            ScienceProjection report = reportFor(seat, ship -> {
                reads[0]++;
                return new PointDefenseModeCounts(0, 4, 0);
            });

            assertTrue(report.pointDefense().isEmpty(),
                    role + " may not command point defense, so it may not read how it is set");
            assertEquals(0, reads[0], role + " must not cause the array to be read");
        }
    }

    @Test
    @DisplayName("the gate is the seat's grants, not its role's name: swapping WEAPONS between roles moves the readout")
    void theGateIsTheGrantsAndNotTheRoleName() {
        // Science may now command weapons and Tactical may not. A gate written as "is this the Tactical
        // seat" passes every other test in this file and fails this one.
        StationPermissions swapped = StationPermissions.standard()
                .with(StationRoles.SCIENCE, Set.of(CommandDomain.SENSORS, CommandDomain.WEAPONS))
                .with(StationRoles.TACTICAL, Set.of(CommandDomain.SHIELDS));
        int[] tacticalReads = {0};

        ScienceProjection science = reportFor(
                seatedWith(StationRoles.SCIENCE, 1L, 100L, swapped), ship -> new PointDefenseModeCounts(0, 4, 0));
        ScienceProjection tactical = reportFor(seatedWith(StationRoles.TACTICAL, 2L, 101L, swapped), ship -> {
            tacticalReads[0]++;
            return new PointDefenseModeCounts(0, 4, 0);
        });

        assertEquals(Optional.of(new PointDefenseProjection(0, 4, 0)), science.pointDefense());
        assertTrue(tactical.pointDefense().isEmpty());
        assertEquals(0, tacticalReads[0]);
    }

    @Test
    @DisplayName("a hull with no operational point-defense mount has no point-defense section")
    void aHullWithNoMountsHasNoSection() {
        ObserverContext tactical = seatedAs(StationRoles.TACTICAL, 1L, 100L);

        ScienceProjection report = reportFor(tactical, ship -> PointDefenseModeCounts.NONE);

        assertTrue(report.pointDefense().isEmpty());
    }

    @Test
    @DisplayName("the array read is the observer's own ship's, not another hull's")
    void theArrayReadIsTheObserversOwnShips() {
        ObserverContext tactical = seatedAs(StationRoles.TACTICAL, 1L, 100L);
        PointDefenseModeCounts own = new PointDefenseModeCounts(0, 2, 0);
        PointDefenseModeCounts enemy = new PointDefenseModeCounts(9, 0, 0);

        ScienceProjection report =
                reportFor(tactical, ship -> ship.equals(OBSERVER_SHIP) ? own : enemy);

        assertEquals(Optional.of(new PointDefenseProjection(0, 2, 0)), report.pointDefense());
    }

    @Test
    @DisplayName("a mount changing mode changes the report and so re-sends it; an unchanged array does not")
    void aModeChangeResendsTheReport() {
        ObserverContext tactical = seatedAs(StationRoles.TACTICAL, 1L, 100L);
        ScienceReportCadence cadence = new ScienceReportCadence();
        ScienceProjection before = reportFor(tactical, ship -> new PointDefenseModeCounts(0, 4, 0));
        ScienceProjection unchanged = reportFor(tactical, ship -> new PointDefenseModeCounts(0, 4, 0));
        ScienceProjection after = reportFor(tactical, ship -> new PointDefenseModeCounts(1, 3, 0));

        assertTrue(cadence.due(5L, before, 100L));
        cadence.sent(5L, before, 100L);
        assertFalse(cadence.due(5L, unchanged, 104L), "an array nobody touched must not be resent");
        assertTrue(cadence.due(5L, after, 104L),
                "one mount switched off is structural and reaches the console at the first interval");
    }

    private static ObserverContext seatedAs(StationRole role, long id, long actor) {
        return seatedWith(role, id, actor, StationPermissions.standard());
    }

    private static ObserverContext seatedWith(StationRole role, long id, long actor, StationPermissions permissions) {
        return ObserverContext.seated(
                new ObserverId(id), new ActorKey(actor), OBSERVER_SHIP, role, 0L, permissions, SharePolicy.CREW);
    }

    private static ScienceProjection reportFor(
            ObserverContext seat, Function<ShipKey, PointDefenseModeCounts> pointDefense) {
        KnowledgeLedger ledger = ledgerOf(seat);
        ObserverKnowledge knowledge = ledger.knowledgeOf(seat.id()).orElseThrow();
        TargetSolutionService solutions = new TargetSolutionService(
                ledger, new DiscoveredSubsystems(8), TargetSolutionTuning.DEFAULT);
        return ScienceReplicationHook.reportOf(
                CONTACT_PROJECTOR, SCIENCE_PROJECTOR, LOCK_PROJECTOR, solutions,
                new TargetDesignationRegistry(), NO_LOCKS, ship -> Optional.empty(),
                NO_INTERFERENCE, pointDefense, knowledge, new TickStamp(10L),
                TargetSolutionTuning.DEFAULT.analysisFreshTicks());
    }

    private static LockRecord lock(
            ObserverId observer, ShipKey target, long token, LockState state, int delivered) {
        return new LockRecord(
                observer,
                target,
                new ContactToken(token),
                new LockCycle(state, 1000, 20, 30),
                0,
                delivered,
                Optional.empty(),
                LockCause.SUSTAINED,
                new TickStamp(1L),
                new TickStamp(5L),
                2L);
    }
}
