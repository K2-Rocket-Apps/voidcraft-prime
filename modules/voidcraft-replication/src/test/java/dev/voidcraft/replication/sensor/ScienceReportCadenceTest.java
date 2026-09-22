package dev.voidcraft.replication.sensor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.lock.LockProjection;
import dev.voidcraft.contract.sensor.ContactProjection;
import dev.voidcraft.contract.sensor.KnowledgeProjection;
import dev.voidcraft.contract.sensor.ScanProgressProjection;
import dev.voidcraft.contract.sensor.ScienceProjection;
import dev.voidcraft.contract.sensor.TargetSolutionProjection;
import dev.voidcraft.model.bridge.BridgeReadoutCadence;
import dev.voidcraft.model.ewar.InterferenceBand;
import dev.voidcraft.model.lock.LockCause;
import dev.voidcraft.model.lock.LockState;
import dev.voidcraft.model.sensor.Confidence;
import dev.voidcraft.model.sensor.ContactState;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.DisclosedField;
import dev.voidcraft.model.sensor.DisclosedValue;
import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.sensor.Provenance;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.station.CommandDomain;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #162: a Science report that has only aged is not re-sent every tick, and one that has
 * changed goes out at the first interval.
 */
class ScienceReportCadenceTest {

    private static final long OBSERVER = 9L;
    private static final int INTERVAL = BridgeReadoutCadence.MIN_PUBLISH_INTERVAL_TICKS;

    private static ScienceProjection report(int age, int confidence, int bearingBucket, LockState lock) {
        return report(1L, age, confidence, bearingBucket, lock);
    }

    private static ScienceProjection report(
            long version, int age, int confidence, int bearingBucket, LockState lock) {
        ContactProjection contact = new ContactProjection(new ContactToken(3L), ContactState.TRACKED, ScanTier.BASIC,
                new Confidence(confidence), age, Provenance.OWN_SENSORS, Set.of(CommandDomain.WEAPONS), List.of(
                        new DisclosedField(KnowledgeField.PRESENCE, DisclosedValue.Existence.PRESENT),
                        new DisclosedField(KnowledgeField.BEARING, new DisclosedValue.Bucket(bearingBucket, 4))));
        return new ScienceProjection(new KnowledgeProjection(version, List.of(contact)),
                List.of(new ScanProgressProjection(contact.token(), ScanTier.BASIC, ScanTier.DEEP, age % 1000, 3, 5)),
                Optional.of(new TargetSolutionProjection(contact.token(), ScanTier.BASIC, 900 - age, age,
                        OptionalInt.empty(), Optional.empty(), false)),
                List.of(new LockProjection(contact.token(), lock, LockCause.PROGRESS, 0, 300, InterferenceBand.NONE)),
                InterferenceBand.NONE, Optional.empty());
    }

    @Test
    @DisplayName("the first report goes out at once; an identical one never does")
    void firstAndIdentical() {
        ScienceReportCadence cadence = new ScienceReportCadence();
        ScienceProjection first = report(0, 900, 1, LockState.ACQUIRING);
        assertTrue(cadence.due(OBSERVER, first, 100L));
        cadence.sent(OBSERVER, first, 100L);
        assertFalse(cadence.due(OBSERVER, first, 100L + 10L * ScienceReportCadence.DRIFT_REFRESH_TICKS));
    }

    @Test
    @DisplayName("a report that has only aged waits a second instead of going out every tick")
    void driftWaitsForTheRefresh() {
        ScienceReportCadence cadence = new ScienceReportCadence();
        cadence.sent(OBSERVER, report(0, 900, 1, LockState.ACQUIRING), 100L);
        for (int tick = 1; tick < ScienceReportCadence.DRIFT_REFRESH_TICKS; tick++) {
            assertFalse(cadence.due(OBSERVER, report(tick, 900 - tick, 1, LockState.ACQUIRING), 100L + tick),
                    "aged by " + tick + " ticks is not news");
        }
        int refresh = ScienceReportCadence.DRIFT_REFRESH_TICKS;
        assertTrue(cadence.due(OBSERVER, report(refresh, 900 - refresh, 1, LockState.ACQUIRING), 100L + refresh));
    }

    @Test
    @DisplayName("a sweep that re-observes a contact without changing it bumps the version and is still drift")
    void reobservationIsDrift() {
        ScienceReportCadence cadence = new ScienceReportCadence();
        cadence.sent(OBSERVER, report(1L, 0, 900, 1, LockState.ACQUIRING), 100L);
        for (int tick = INTERVAL; tick < ScienceReportCadence.DRIFT_REFRESH_TICKS; tick += INTERVAL) {
            assertFalse(cadence.due(OBSERVER, report(1L + tick, 0, 900, 1, LockState.ACQUIRING), 100L + tick),
                    "a refresh at tick " + tick + " changed nothing disclosed");
        }
    }

    @Test
    @DisplayName("a structural change goes out at the first interval, and never inside it")
    void structuralChangeAtTheInterval() {
        ScienceReportCadence cadence = new ScienceReportCadence();
        cadence.sent(OBSERVER, report(0, 900, 1, LockState.ACQUIRING), 100L);
        assertFalse(cadence.due(OBSERVER, report(1, 900, 1, LockState.LOCKED), 101L), "inside the interval");
        assertTrue(cadence.due(OBSERVER, report(INTERVAL, 900, 1, LockState.LOCKED), 100L + INTERVAL),
                "a lock moving is structural");
        assertTrue(cadence.due(OBSERVER, report(INTERVAL, 900, 2, LockState.ACQUIRING), 100L + INTERVAL),
                "a disclosed value moving is structural");
    }

    @Test
    @DisplayName("settling pins only drift: age, confidence, scan progress, and the solution's age and quality")
    void settledPinsOnlyDrift() {
        assertEquals(ScienceReportCadence.settled(report(0, 900, 1, LockState.ACQUIRING)),
                ScienceReportCadence.settled(report(37, 420, 1, LockState.ACQUIRING)));
        assertFalse(ScienceReportCadence.settled(report(0, 900, 1, LockState.ACQUIRING))
                .equals(ScienceReportCadence.settled(report(0, 900, 1, LockState.LOCKED))));
    }

    @Test
    @DisplayName("a forgotten observer is sent its report at once on return")
    void retainForgets() {
        ScienceReportCadence cadence = new ScienceReportCadence();
        cadence.sent(OBSERVER, report(0, 900, 1, LockState.ACQUIRING), 100L);
        cadence.retain(Set.of());
        assertTrue(cadence.due(OBSERVER, report(1, 900, 1, LockState.ACQUIRING), 101L));
    }

    @Test
    @DisplayName("retaining reports exactly the observers that had been sent a report and stood up")
    void retainReportsWhoStoodUp() {
        ScienceReportCadence cadence = new ScienceReportCadence();
        cadence.sent(OBSERVER, report(0, 900, 1, LockState.ACQUIRING), 100L);
        cadence.sent(OBSERVER + 1, report(0, 900, 1, LockState.ACQUIRING), 100L);

        assertEquals(Set.of(OBSERVER + 1), cadence.retain(Set.of(OBSERVER, OBSERVER + 7)),
                "an observer never sent anything is not told it left");
        assertEquals(Set.of(), cadence.retain(Set.of(OBSERVER)), "a retired observer is reported once");
    }
}
