package dev.voidcraft.diagnostics.sensor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.sensor.KnowledgeLedger;
import dev.voidcraft.domain.sensor.Observation;
import dev.voidcraft.domain.sensor.ObservationGeometry;
import dev.voidcraft.domain.sensor.ObserverContext;
import dev.voidcraft.domain.sensor.ShipTruth;
import dev.voidcraft.domain.sensor.SpoofEffect;
import dev.voidcraft.domain.sensor.SpoofOverlay;
import dev.voidcraft.domain.sensor.TruthReduction;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.sensor.Confidence;
import dev.voidcraft.model.sensor.ContactEstimate;
import dev.voidcraft.model.sensor.DecayPolicy;
import dev.voidcraft.model.sensor.KnowledgeBudget;
import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.sensor.KnowledgeRefusal;
import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.sensor.Provenance;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.sensor.SharePolicy;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.station.StationPermissions;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.time.TickStamp;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PermissionedKnowledgeInspectorTest {

    private static final DecayPolicy POLICY = DecayPolicy.DEFAULT;
    private static final ShipKey TARGET = new ShipKey(4242L);
    private static final ShipKey OWN_SHIP = new ShipKey(11L);
    private static final String OPERATOR = "operator";

    private static ObserverContext science(long id) {
        return ObserverContext.seated(new ObserverId(id), new ActorKey(id), OWN_SHIP,
                StationRoles.SCIENCE, 0L, StationPermissions.standard(), SharePolicy.CREW);
    }

    private static Observation observation(ObserverContext observer, long tick) {
        ShipTruth truth = ShipTruth.of(TARGET, new WorldPoint(50.0, 10.0, -20.0),
                        new WorldVector(1.0, 0.0, 0.0), 30.0)
                .scalar(KnowledgeField.SHIELD_FREQUENCY_EXACT, 937L, 1024L)
                .build();
        ContactEstimate estimate = new ContactEstimate(new WorldPoint(50.0, 10.0, -20.0),
                new WorldVector(1.0, 0.0, 0.0), 2.0, 0.25, 30.0);
        return Observation.genuine(TARGET, ScanTier.DEEP, Confidence.FULL, estimate,
                Provenance.OWN_SENSORS,
                TruthReduction.reduce(truth, estimate,
                        new ObservationGeometry(60.0, 15.0, true), ScanTier.DEEP,
                        observer.grants()),
                new TickStamp(tick));
    }

    private static KnowledgeLedger ledgerWithContact(ObserverContext observer) {
        KnowledgeLedger ledger = new KnowledgeLedger(KnowledgeBudget.PATROL, POLICY);
        ledger.register(observer);
        ledger.observe(observer.id(), observation(observer, 1));
        return ledger;
    }

    @Test
    @DisplayName("a permitted operator sees the target and the deception the observer cannot")
    void permittedInspection() {
        ObserverContext observer = science(1L);
        SpoofOverlay overlay = new SpoofOverlay();
        overlay.apply(new SpoofEffect(OWN_SHIP, TARGET, ScanTier.BETTER, Optional.empty(), Confidence.FULL,
                Set.of(), new TickStamp(100L)));
        KnowledgeLedger ledger = new KnowledgeLedger(KnowledgeBudget.PATROL, POLICY);
        ledger.register(observer);
        ledger.observe(observer.id(), overlay.distort(OWN_SHIP, observation(observer, 1)));

        PermissionedKnowledgeInspector inspector = new PermissionedKnowledgeInspector(
                ledger, principal -> principal.equals(OPERATOR), 4, 4, 8);
        KnowledgeInspection inspection =
                inspector.inspect(OPERATOR, observer.id(), new TickStamp(1))
                        .inspection().orElseThrow();
        assertEquals(1, inspection.contacts().size());
        KnowledgeInspection.ContactRow row = inspection.contacts().get(0);
        assertEquals(TARGET, row.target(), "the inspector is the one view that names the target");
        assertTrue(row.spoofed(), "and the one view that says the values are a deception");
        assertEquals(ScanTier.BETTER, row.tier());
    }

    @Test
    @DisplayName("an unpermitted caller cannot tell a real observer from an invented one")
    void unpermittedLearnsNothing() {
        ObserverContext observer = science(1L);
        KnowledgeLedger ledger = ledgerWithContact(observer);
        PermissionedKnowledgeInspector inspector = new PermissionedKnowledgeInspector(
                ledger, principal -> principal.equals(OPERATOR), 4, 4, 8);

        KnowledgeRefusal real = inspector.inspect("intruder", observer.id(), new TickStamp(1))
                .refusal().orElseThrow();
        KnowledgeRefusal invented = inspector.inspect("intruder", new ObserverId(9_999L),
                new TickStamp(1)).refusal().orElseThrow();
        assertEquals(real, invented);
        assertEquals(0, inspector.trackedPrincipals(),
                "an unpermitted caller allocates no rate state");
        assertTrue(inspector.audit().isEmpty(), "a refused read is not an audited disclosure");
    }

    @Test
    @DisplayName("every admitted inspection is audited, and the trail is bounded")
    void auditIsRecordedAndBounded() {
        ObserverContext observer = science(1L);
        KnowledgeLedger ledger = ledgerWithContact(observer);
        PermissionedKnowledgeInspector inspector = new PermissionedKnowledgeInspector(
                ledger, principal -> true, 8, 4, 3);

        for (long tick = 1L; tick <= 5L; tick++) {
            inspector.inspect(OPERATOR, observer.id(), new TickStamp(tick));
        }
        assertEquals(3, inspector.audit().size(), "the trail drops oldest rather than growing");
        KnowledgeAuditEntry latest = inspector.audit().get(inspector.audit().size() - 1);
        assertEquals(OPERATOR, latest.principal());
        assertEquals(observer.id(), latest.observer());
        assertEquals(5L, latest.tick());
        assertEquals(1, latest.contacts());
    }

    @Test
    @DisplayName("a permitted operator is still rate-limited, per tick and per principal count")
    void permittedIsStillLimited() {
        ObserverContext observer = science(1L);
        KnowledgeLedger ledger = ledgerWithContact(observer);
        PermissionedKnowledgeInspector inspector = new PermissionedKnowledgeInspector(
                ledger, principal -> true, 2, 1, 8);

        assertTrue(inspector.inspect(OPERATOR, observer.id(), new TickStamp(1))
                .inspection().isPresent());
        assertTrue(inspector.inspect(OPERATOR, observer.id(), new TickStamp(1))
                .inspection().isPresent());
        assertEquals(KnowledgeRefusal.RATE_LIMITED,
                inspector.inspect(OPERATOR, observer.id(), new TickStamp(1))
                        .refusal().orElseThrow());
        assertEquals(KnowledgeRefusal.RATE_LIMITED,
                inspector.inspect("second-operator", observer.id(), new TickStamp(1))
                        .refusal().orElseThrow());
        inspector.release(OPERATOR);
        assertEquals(0, inspector.trackedPrincipals());
    }

    @Test
    @DisplayName("replaying an earlier tick does not reopen an exhausted budget")
    void aReplayedTickDoesNotReopenTheWindow() {
        ObserverContext observer = science(1L);
        KnowledgeLedger ledger = ledgerWithContact(observer);
        PermissionedKnowledgeInspector inspector = new PermissionedKnowledgeInspector(
                ledger, principal -> true, 1, 4, 64);

        assertTrue(inspector.inspect(OPERATOR, observer.id(), new TickStamp(10))
                .inspection().isPresent(), "the first read of tick ten is within budget");
        assertEquals(KnowledgeRefusal.RATE_LIMITED,
                inspector.inspect(OPERATOR, observer.id(), new TickStamp(10))
                        .refusal().orElseThrow(),
                "the second read of the same tick is over budget, as it always was");
        assertEquals(KnowledgeRefusal.RATE_LIMITED,
                inspector.inspect(OPERATOR, observer.id(), new TickStamp(9))
                        .refusal().orElseThrow(),
                "and so is a read that claims an earlier tick: the budget belongs to the "
                        + "inspector, not to whichever tick the caller chooses to name");
    }

    @Test
    @DisplayName("alternating between two ticks cannot outrun the budget")
    void alternatingTicksCannotOutrunTheBudget() {
        ObserverContext observer = science(1L);
        KnowledgeLedger ledger = ledgerWithContact(observer);
        PermissionedKnowledgeInspector inspector = new PermissionedKnowledgeInspector(
                ledger, principal -> true, 1, 4, 256);

        int admitted = 0;
        for (int attempt = 0; attempt < 40; attempt++) {
            long tick = attempt % 2 == 0 ? 100L : 101L;
            if (inspector.inspect(OPERATOR, observer.id(), new TickStamp(tick))
                    .inspection().isPresent()) {
                admitted++;
            }
        }
        assertEquals(2, admitted,
                "forty attempts alternating between two ticks admitted " + admitted + " reads; "
                        + "a budget of one per tick over two distinct ticks is two, and anything "
                        + "more means the window reopens on replay");
    }

    @Test
    @DisplayName("a forward tick still opens a fresh window, and a first read always may")
    void aForwardTickStillOpensAFreshWindow() {
        ObserverContext observer = science(1L);
        KnowledgeLedger ledger = ledgerWithContact(observer);
        PermissionedKnowledgeInspector inspector = new PermissionedKnowledgeInspector(
                ledger, principal -> true, 1, 4, 64);

        assertTrue(inspector.inspect(OPERATOR, observer.id(), new TickStamp(10))
                .inspection().isPresent());
        assertEquals(KnowledgeRefusal.RATE_LIMITED,
                inspector.inspect(OPERATOR, observer.id(), new TickStamp(10))
                        .refusal().orElseThrow());
        assertTrue(inspector.inspect(OPERATOR, observer.id(), new TickStamp(11))
                .inspection().isPresent(), "the next tick is a new budget, as it always was");
        assertTrue(inspector.inspect("late-arrival", observer.id(), new TickStamp(5))
                .inspection().isPresent(),
                "a principal with no window yet is not replaying anything, so its first read "
                        + "is admitted whatever tick it names");
    }

    @Test
    @DisplayName("a refused replay is not an audited disclosure, because nothing was disclosed")
    void aRefusedReplayIsNotAudited() {
        ObserverContext observer = science(1L);
        KnowledgeLedger ledger = ledgerWithContact(observer);
        PermissionedKnowledgeInspector inspector = new PermissionedKnowledgeInspector(
                ledger, principal -> true, 1, 4, 64);

        inspector.inspect(OPERATOR, observer.id(), new TickStamp(10));
        inspector.inspect(OPERATOR, observer.id(), new TickStamp(9));
        assertEquals(1, inspector.audit().size(),
                "the trail records what left the server, so a refusal adds no entry");
    }

    @Test
    @DisplayName("the inspector refuses to be built without real limits")
    void limitsAreRequired() {
        KnowledgeLedger ledger = new KnowledgeLedger(KnowledgeBudget.PATROL, POLICY);
        assertThrows(IllegalArgumentException.class, () -> new PermissionedKnowledgeInspector(
                ledger, principal -> true, 0, 4, 8));
        assertThrows(IllegalArgumentException.class, () -> new PermissionedKnowledgeInspector(
                ledger, principal -> true, 4, 0, 8));
        assertThrows(IllegalArgumentException.class, () -> new PermissionedKnowledgeInspector(
                ledger, principal -> true, 4, 4, 0));
    }
}
