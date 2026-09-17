package dev.voidcraft.domain.sensor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.sensor.Confidence;
import dev.voidcraft.model.sensor.ContactEstimate;
import dev.voidcraft.model.sensor.DecayPolicy;
import dev.voidcraft.model.sensor.DisclosedValue;
import dev.voidcraft.model.sensor.DisclosureMatrix;
import dev.voidcraft.model.sensor.KnowledgeBudget;
import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.sensor.Provenance;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SpoofOverlayTest {

    private static Observation genuine(ScanTier tier, long tick) {
        return Observation.genuine(
                SensorFixtures.TARGET,
                tier,
                Confidence.FULL,
                SensorFixtures.estimate(),
                Provenance.OWN_SENSORS,
                TruthReduction.reduce(SensorFixtures.truth(), SensorFixtures.estimate(),
                        SensorFixtures.geometry(), tier,
                        SensorFixtures.science(1L).grants()),
                new TickStamp(tick));
    }

    @Test
    @DisplayName("a spoof changes what is believed and leaves the truth object untouched")
    void truthIsNotCorrupted() {
        ShipTruth before = SensorFixtures.truth();
        SpoofOverlay overlay = new SpoofOverlay();
        overlay.apply(new SpoofEffect(
                SensorFixtures.OWN_SHIP,
                SensorFixtures.TARGET,
                ScanTier.BASIC,
                Optional.of(new ContactEstimate(new WorldPoint(0.0, 0.0, 0.0),
                        WorldVector.ZERO, 400.0, 40.0, 12.0)),
                new Confidence(200),
                Set.of(KnowledgeField.SHIELD_FREQUENCY_EXACT),
                new TickStamp(100L)));

        Observation distorted = overlay.distort(SensorFixtures.OWN_SHIP, genuine(ScanTier.DEEP, 1));
        assertEquals(ScanTier.BASIC, distorted.tier());
        assertTrue(distorted.spoofed());
        assertNotEquals(SensorFixtures.estimate(), distorted.estimate());
        assertEquals(new Confidence(200), distorted.confidence());

        // The truth object is a value the overlay was never handed and cannot reach.
        assertEquals(before, SensorFixtures.truth());
    }

    @Test
    @DisplayName("a genuine return passes through untouched when nothing is in force")
    void noEffectIsNoChange() {
        SpoofOverlay overlay = new SpoofOverlay();
        Observation genuine = genuine(ScanTier.DEEP, 1);
        assertSame(genuine, overlay.distort(SensorFixtures.OWN_SHIP, genuine));
        assertFalse(genuine.spoofed());
    }

    @Test
    @DisplayName("an expired effect stops applying and can be swept")
    void effectsExpire() {
        SpoofOverlay overlay = new SpoofOverlay();
        overlay.apply(new SpoofEffect(SensorFixtures.OWN_SHIP, SensorFixtures.TARGET, ScanTier.BASIC, Optional.empty(),
                Confidence.FULL, Set.of(), new TickStamp(10L)));
        assertTrue(overlay.effectOn(SensorFixtures.OWN_SHIP, SensorFixtures.TARGET, new TickStamp(10L)).isPresent());
        assertTrue(overlay.effectOn(SensorFixtures.OWN_SHIP, SensorFixtures.TARGET, new TickStamp(11L)).isEmpty());
        assertEquals(ScanTier.DEEP, overlay.distort(SensorFixtures.OWN_SHIP, genuine(ScanTier.DEEP, 11)).tier());
        assertEquals(1, overlay.expire(new TickStamp(11L)));
        assertEquals(0, overlay.expire(new TickStamp(12L)));
    }

    @Test
    @DisplayName("a suppressed field is absent from the belief, not zeroed")
    void suppressionRemovesRatherThanZeroes() {
        SpoofOverlay overlay = new SpoofOverlay();
        overlay.apply(new SpoofEffect(SensorFixtures.OWN_SHIP, SensorFixtures.TARGET, ScanTier.DEEP, Optional.empty(),
                Confidence.FULL, Set.of(KnowledgeField.SHIELD_FREQUENCY_EXACT,
                        KnowledgeField.CREW_COUNT), new TickStamp(100L)));
        Observation distorted = overlay.distort(SensorFixtures.OWN_SHIP, genuine(ScanTier.DEEP, 1));
        assertTrue(distorted.believed().stream()
                .noneMatch(field -> field.field() == KnowledgeField.SHIELD_FREQUENCY_EXACT));
        assertTrue(distorted.believed().stream()
                .noneMatch(field -> field.field() == KnowledgeField.CREW_COUNT));
        assertTrue(distorted.believed().stream()
                .anyMatch(field -> field.field() == KnowledgeField.CARGO_MANIFEST));
    }

    @Test
    @DisplayName("the ledger marks a spoofed contact server-side, and the flag stays server-side")
    void ledgerRecordsTheDeception() {
        SpoofOverlay overlay = new SpoofOverlay();
        overlay.apply(new SpoofEffect(SensorFixtures.OWN_SHIP, SensorFixtures.TARGET, ScanTier.BASIC, Optional.empty(),
                new Confidence(300), Set.of(), new TickStamp(100L)));
        KnowledgeLedger ledger = new KnowledgeLedger(KnowledgeBudget.PATROL, DecayPolicy.DEFAULT);
        ObserverContext observer = SensorFixtures.science(1L);
        ObserverKnowledge knowledge = ledger.register(observer);

        ledger.observe(observer.id(), overlay.distort(SensorFixtures.OWN_SHIP, genuine(ScanTier.DEEP, 1)));
        ContactRecord record = knowledge.of(SensorFixtures.TARGET).orElseThrow();
        assertTrue(record.spoofed());
        assertEquals(ScanTier.BASIC, record.tier());
        assertTrue(record.believed().stream()
                .noneMatch(field -> field.field() == KnowledgeField.SHIELD_FREQUENCY_EXACT));
    }

    @Test
    @DisplayName("a decoy moves the disclosed position, not just the server-side estimate")
    void decoyMovesWhatIsDisclosed() {
        ContactEstimate decoy = new ContactEstimate(new WorldPoint(-5000.0, 200.0, 7000.0),
                new WorldVector(-40.0, 0.0, 8.0), 300.0, 30.0, 96.0);
        SpoofOverlay overlay = new SpoofOverlay();
        overlay.apply(new SpoofEffect(SensorFixtures.OWN_SHIP, SensorFixtures.TARGET, ScanTier.DEEP, Optional.of(decoy),
                Confidence.FULL, Set.of(), new TickStamp(100L)));

        Observation distorted = overlay.distort(SensorFixtures.OWN_SHIP, genuine(ScanTier.DEEP, 1));
        DisclosedValue.Vector position = (DisclosedValue.Vector) distorted.believed().stream()
                .filter(field -> field.field() == KnowledgeField.ESTIMATED_POSITION)
                .findFirst().orElseThrow().value();
        DisclosedValue.Vector velocity = (DisclosedValue.Vector) distorted.believed().stream()
                .filter(field -> field.field() == KnowledgeField.ESTIMATED_VELOCITY)
                .findFirst().orElseThrow().value();

        // The believed field is what a client plots. Rewriting only the estimate would leave the
        // true coordinates on the wire and make the decoy theatre.
        assertEquals(-500_000L, position.x());
        assertEquals(700_000L, position.z());
        assertEquals(-4000L, velocity.x());
        assertNotEquals(123_456L, position.x(), "the true position must not survive a decoy");
    }

    @Test
    @DisplayName("a decoy is quantised to the precision the tier grants, like any other value")
    void decoyRespectsPrecision() {
        ContactEstimate decoy = new ContactEstimate(new WorldPoint(-5000.0, 200.0, 7000.0),
                new WorldVector(-40.0, 0.0, 8.0), 300.0, 30.0, 96.0);
        SpoofOverlay overlay = new SpoofOverlay();
        overlay.apply(new SpoofEffect(SensorFixtures.OWN_SHIP, SensorFixtures.TARGET,
                ScanTier.BETTER, Optional.of(decoy),
                Confidence.FULL, Set.of(), new TickStamp(100L)));
        Observation distorted = overlay.distort(SensorFixtures.OWN_SHIP, genuine(ScanTier.DEEP, 1));
        DisclosedValue.Vector position = (DisclosedValue.Vector) distorted.believed().stream()
                .filter(field -> field.field() == KnowledgeField.ESTIMATED_POSITION)
                .findFirst().orElseThrow().value();
        assertEquals(DisclosureMatrix.BANDED_QUANTUM_CENTIMETRES, position.quantum());
        assertEquals(0L, position.x() % DisclosureMatrix.BANDED_QUANTUM_CENTIMETRES);
    }

    @Test
    @DisplayName("a total blackout is the absence of a return, not a return capped at nothing")
    void noneCapRefused() {
        assertThrows(IllegalArgumentException.class,
                () -> new SpoofEffect(SensorFixtures.OWN_SHIP, SensorFixtures.TARGET, ScanTier.NONE, Optional.empty(),
                        Confidence.FULL, Set.of(), new TickStamp(100L)));
    }

    @Test
    @DisplayName("registering a second effect replaces the first rather than stacking")
    void effectsDoNotStack() {
        SpoofOverlay overlay = new SpoofOverlay();
        overlay.apply(new SpoofEffect(SensorFixtures.OWN_SHIP, SensorFixtures.TARGET, ScanTier.BASIC, Optional.empty(),
                Confidence.FULL, Set.of(KnowledgeField.CREW_COUNT), new TickStamp(100L)));
        overlay.apply(new SpoofEffect(SensorFixtures.OWN_SHIP, SensorFixtures.TARGET, ScanTier.BETTER, Optional.empty(),
                Confidence.FULL, Set.of(), new TickStamp(100L)));
        Observation distorted = overlay.distort(SensorFixtures.OWN_SHIP, genuine(ScanTier.DEEP, 1));
        assertEquals(ScanTier.BETTER, distorted.tier());
        overlay.clear(new SpoofEffect.Link(SensorFixtures.OWN_SHIP, SensorFixtures.TARGET));
        assertEquals(ScanTier.DEEP, overlay.distort(SensorFixtures.OWN_SHIP, genuine(ScanTier.DEEP, 2)).tier());
    }
}
