package dev.voidcraft.domain.ewar;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.ewar.SpoofTuning;
import dev.voidcraft.model.sensor.Confidence;
import dev.voidcraft.model.sensor.ContactEstimate;
import dev.voidcraft.model.ewar.DecoyIdentity;
import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.sensor.ScanThresholds;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import java.lang.reflect.RecordComponent;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Issue #36: a decoy is bounded on every axis a player could push on, and it cannot name a ship a
 * weapon could shoot at.
 */
class SpoofProjectionStoreTest {

    private static final SpoofTuning TUNING = SpoofTuning.DEFAULT;
    private static final ObserverId SEAT = new ObserverId(11L);
    private static final ObserverId OTHER_SEAT = new ObserverId(12L);
    private static final ShipKey EMITTER = new ShipKey(100L);
    private static final ShipKey OTHER_EMITTER = new ShipKey(101L);
    private static final TickStamp NOW = new TickStamp(40L);

    private static long nextPhantom;

    private static SpoofProjection projection(ObserverId observer, ShipKey emitter, TickStamp at) {
        return SpoofProjection.launched(
                DecoyIdentity.ofSequence(nextPhantom++),
                observer,
                emitter,
                new ContactEstimate(
                        new WorldPoint(0, 64, -400), WorldVector.ZERO, 40.0, 5.0, 48.0),
                TUNING,
                at);
    }

    private static SpoofProjectionStore store() {
        return new SpoofProjectionStore(TUNING);
    }

    @Nested
    @DisplayName("a projection is bounded in what it can ever become")
    class Boundedness {

        @Test
        @DisplayName("a decoy imitates a signal that can be classified and never analysed")
        void theSignalIsClassifiableAndNeverAnalysable() {
            int signal = projection(SEAT, EMITTER, NOW).signalPermille();
            assertTrue(signal >= ScanThresholds.DEFAULT.betterFloorPermille(),
                    "a decoy below the classification floor could never be locked, so nobody "
                            + "would ever have to answer one");
            assertTrue(signal < ScanThresholds.DEFAULT.deepFloorPermille(),
                    "a decoy at or above the analysis floor would have to report subsystems it "
                            + "does not have");
        }

        @Test
        @DisplayName("a decoy carries no confidence of its own, because that number would be a tell")
        void aDecoyCarriesNoConfidenceOfItsOwn() {
            for (RecordComponent component : SpoofProjection.class.getRecordComponents()) {
                assertNotEquals(Confidence.class, component.getType(),
                        "component '" + component.getName() + "' gives a decoy a confidence of its "
                                + "own. Every honest contact's confidence comes from "
                                + "ScanProgression.disclosedConfidence, so any other value is a "
                                + "number no real contact can report and separates every decoy in "
                                + "a plot with one integer comparison on the wire");
            }
        }

        @Test
        @DisplayName("a decoy stops being believed once its lifetime has run out")
        void aDecoyExpires() {
            SpoofProjection decoy = projection(SEAT, EMITTER, NOW);
            assertTrue(decoy.activeAt(new TickStamp(NOW.tick() + TUNING.lifetimeTicks())));
            assertTrue(!decoy.activeAt(new TickStamp(NOW.tick() + TUNING.lifetimeTicks() + 1)));
        }

        /**
         * The issue's central safety property, asserted structurally rather than argued.
         *
         * <p>An earlier revision asserted that a projection named no ship at all, and called that
         * the safety property. It was one, and it also made a decoy something no crew could see,
         * designate or waste a round on — which is to say, not a decoy. A decoy now wears a real
         * key, so every store and index in the sensor stack handles it as a contact; what keeps it
         * safe is that the key comes from a band no adapter mints, and that a round damages
         * whatever hull occupies the space it reaches rather than whatever it was aimed at.
         *
         * <p>So the property to hold still is: every ship key a projection carries is either the
         * real emitter, recorded for server-side accounting, or a reserved key that resolves to
         * nothing. If a future edit adds a third, this fails — which is the point.
         */
        @Test
        @DisplayName("a projection names no ordinary hull except the emitter that launched it")
        void aProjectionNamesNoOrdinaryHullButItsEmitter() {
            List<String> shipKeys = new ArrayList<>();
            for (RecordComponent component : SpoofProjection.class.getRecordComponents()) {
                if (component.getType().equals(ShipKey.class)) {
                    shipKeys.add(component.getName());
                }
            }
            assertEquals(List.of("phantom", "emittingShip"), shipKeys,
                    "a decoy that named a third ship could put a round onto a hull nobody aimed at");

            SpoofProjection decoy = projection(SEAT, EMITTER, NOW);
            assertTrue(DecoyIdentity.isDecoy(decoy.phantom()),
                    "the projected thing must be a reserved key, or it is a real hull and a round "
                            + "following the decoy is a round following that hull");
            assertTrue(!DecoyIdentity.isDecoy(decoy.emittingShip()),
                    "and the emitter must be a real hull, because it is one");
        }

        @Test
        @DisplayName("a projection wearing a real hull's key is refused at construction")
        void aProjectionCannotWearARealHullsKey() {
            assertThrows(IllegalArgumentException.class, () -> new SpoofProjection(
                    EMITTER,
                    SEAT,
                    EMITTER,
                    new ContactEstimate(
                            new WorldPoint(0, 64, -400), WorldVector.ZERO, 40.0, 5.0, 48.0),
                    TUNING.signalPermille(),
                    NOW,
                    NOW),
                    "a decoy wearing a hull's key would make every round aimed at it a round aimed "
                            + "at that hull, which is spoofing damaging a real ship");
        }
    }

    @Nested
    @DisplayName("the store enforces every cap the tuning declares")
    class Caps {

        @Test
        @DisplayName("a projection an observer can believe is held for that observer alone")
        void anAcceptedProjectionIsHeldPerObserver() {
            SpoofProjectionStore store = store();
            assertEquals(SpoofProjectionStore.Admission.ACCEPTED,
                    store.accept(projection(SEAT, EMITTER, NOW), 0));
            assertEquals(1, store.countOf(SEAT));
            assertEquals(0, store.countOf(OTHER_SEAT));
        }

        @Test
        @DisplayName("one emitter cannot sustain more projections than its own allowance")
        void thePerEmitterCapRefusesRatherThanCycles() {
            SpoofProjectionStore store = store();
            for (int launch = 0; launch < TUNING.maxPerEmitter(); launch++) {
                assertEquals(SpoofProjectionStore.Admission.ACCEPTED,
                        store.accept(projection(SEAT, EMITTER, NOW), 0));
            }
            assertEquals(SpoofProjectionStore.Admission.EMITTER_SATURATED,
                    store.accept(projection(SEAT, EMITTER, NOW), 0));
            assertEquals(TUNING.maxPerEmitter(), store.countFrom(SEAT, EMITTER));
        }

        @Test
        @DisplayName("a second emitter is a separate allowance up to the observer's own limit")
        void aSecondEmitterHasItsOwnAllowance() {
            SpoofProjectionStore store = store();
            for (int launch = 0; launch < TUNING.maxPerEmitter(); launch++) {
                store.accept(projection(SEAT, EMITTER, NOW), 0);
                store.accept(projection(SEAT, OTHER_EMITTER, NOW), 0);
            }
            assertEquals(TUNING.maxPerEmitter(), store.countFrom(SEAT, OTHER_EMITTER));
            assertTrue(store.countOf(SEAT) <= TUNING.maxPerObserver());
        }

        @Test
        @DisplayName("an observer at their limit loses the oldest projection, not the newest")
        void thePerObserverCapEvictsTheOldest() {
            SpoofProjectionStore store = store();
            List<SpoofProjection> launched = new ArrayList<>();
            for (int launch = 0; launch < TUNING.maxPerObserver(); launch++) {
                SpoofProjection decoy = projection(
                        SEAT, launch % 2 == 0 ? EMITTER : OTHER_EMITTER, NOW);
                launched.add(decoy);
                store.accept(decoy, 0);
            }
            assertEquals(TUNING.maxPerObserver(), store.countOf(SEAT));
            SpoofProjection newest = projection(SEAT, new ShipKey(102L), NOW);
            assertEquals(SpoofProjectionStore.Admission.ACCEPTED, store.accept(newest, 0));
            assertEquals(TUNING.maxPerObserver(), store.countOf(SEAT));
            assertTrue(store.of(SEAT).contains(newest));
            assertTrue(!store.of(SEAT).contains(launched.get(0)));
        }
    }

    @Nested
    @DisplayName("the store is emptied by time, by discrimination, and by retirement")
    class Emptying {

        @Test
        @DisplayName("expiry drops what an observer can no longer believe")
        void expiryDropsStaleProjections() {
            SpoofProjectionStore store = store();
            store.accept(projection(SEAT, EMITTER, NOW), 0);
            assertEquals(0, store.expire(NOW));
            assertEquals(1, store.expire(new TickStamp(NOW.tick() + TUNING.lifetimeTicks() + 1)));
            assertEquals(0, store.size());
        }

        /**
         * Counter-detection is a policy rather than a flag: nothing here records that a contact was
         * a decoy, and nothing tells the observer they were fooled. A good operator simply stops
         * accepting new ones.
         */
        @Test
        @DisplayName("an observer whose suite clears the threshold accepts nothing new")
        void aGoodSuiteStopsBeingFooled() {
            SpoofProjectionStore store = store();
            assertEquals(SpoofProjectionStore.Admission.DISCRIMINATED,
                    store.accept(projection(SEAT, EMITTER, NOW),
                            TUNING.discriminationThresholdPermille()));
            assertEquals(0, store.countOf(SEAT));
            assertEquals(SpoofProjectionStore.Admission.ACCEPTED,
                    store.accept(projection(SEAT, EMITTER, NOW),
                            TUNING.discriminationThresholdPermille() - 1));
        }

        @Test
        @DisplayName("retiring one observer forgets their projections and nobody else's")
        void retiringAnObserverDropsOnlyTheirs() {
            SpoofProjectionStore store = store();
            store.accept(projection(SEAT, EMITTER, NOW), 0);
            store.accept(projection(OTHER_SEAT, EMITTER, NOW), 0);
            assertEquals(1, store.retire(SEAT));
            assertEquals(0, store.countOf(SEAT));
            assertEquals(1, store.countOf(OTHER_SEAT));
            assertEquals(0, store.retire(SEAT), "retiring twice is not a second leak");
        }

        @Test
        @DisplayName("a suite quality outside the permille range is refused")
        void anOutOfRangeQualityIsRefused() {
            SpoofProjectionStore store = store();
            assertThrows(IllegalArgumentException.class,
                    () -> store.accept(projection(SEAT, EMITTER, NOW), 1001));
        }
    }
}
