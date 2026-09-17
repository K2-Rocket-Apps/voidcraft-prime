package dev.voidcraft.replication.lock;

import java.util.Set;
import java.util.HashSet;
import dev.voidcraft.model.lock.LockProgression;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.lock.LockProjection;
import dev.voidcraft.domain.lock.LockRecord;
import dev.voidcraft.domain.lock.LockRegistry;
import dev.voidcraft.model.ewar.InterferenceBand;
import dev.voidcraft.model.lock.LockCause;
import dev.voidcraft.model.lock.LockCycle;
import dev.voidcraft.model.lock.LockState;
import dev.voidcraft.model.lock.LockTuning;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #36: turning the server's lock registry into the narrow view one seat is shown of its own
 * locks, and turning a measured interference strength into the band a crew may be told.
 */
class LockProjectorTest {

    private static final ObserverId SCIENCE = new ObserverId(1L);
    private static final ObserverId TACTICAL = new ObserverId(2L);

    private final LockProjector projector = new LockProjector();

    private static LockRecord record(
            ObserverId observer, long target, long token, LockState state, int delivered,
            int interference, long changedAt) {
        int progress = state == LockState.LOCKED ? 1000 : 400;
        return new LockRecord(
                observer,
                new ShipKey(target),
                new ContactToken(token),
                new LockCycle(state, progress, 20, 10),
                interference,
                delivered,
                Optional.empty(),
                LockCause.SUSTAINED,
                new TickStamp(1L),
                new TickStamp(changedAt),
                3L);
    }

    private static LockRegistry registryOf(int perObserver, LockRecord... records) {
        LockTuning tuning = new LockTuning(420, 300, 120, 30, 50, 40, 100, 600, 600, 500, perObserver);
        LockRegistry registry = new LockRegistry(tuning);
        for (LockRecord record : records) {
            registry.put(record);
        }
        return registry;
    }

    @Test
    @DisplayName("one seat's own lock becomes one projection carrying its own numbers")
    void aLockBecomesItsOwnProjection() {
        LockRegistry registry = registryOf(4,
                record(SCIENCE, 900L, 11L, LockState.LOCKED, 820, 420, 5L));

        List<LockProjection> projected = projector.project(registry, SCIENCE);

        assertEquals(1, projected.size());
        LockProjection lock = projected.get(0);
        assertEquals(new ContactToken(11L), lock.contact());
        assertEquals(LockState.LOCKED, lock.state());
        assertEquals(LockCause.SUSTAINED, lock.cause());
        assertEquals(800, lock.deliveredQualityPermille(),
                "the delivered quality is disclosed in hundredths, so 820 publishes as 800; the "
                        + "exact number divided back into the jamming strength beside it");
        assertEquals(1000, lock.progressPermille());
        assertEquals(InterferenceBand.MODERATE, lock.interference());
    }

    @Test
    @DisplayName("a seat is shown its own locks and nobody else's")
    void anotherSeatsLocksAreNotProjected() {
        LockRegistry registry = registryOf(4,
                record(SCIENCE, 900L, 11L, LockState.LOCKED, 820, 0, 5L),
                record(TACTICAL, 901L, 22L, LockState.LOCKED, 700, 0, 5L));

        assertEquals(List.of(new ContactToken(11L)),
                projector.project(registry, SCIENCE).stream().map(LockProjection::contact).toList());
        assertEquals(List.of(new ContactToken(22L)),
                projector.project(registry, TACTICAL).stream().map(LockProjection::contact).toList());
        assertTrue(projector.project(registry, new ObserverId(99L)).isEmpty());
    }

    @Test
    @DisplayName("the order is guiding locks first and then the observer's own token, not designation order")
    void orderingIsDeterministic() {
        LockRegistry designatedInOneOrder = registryOf(4,
                record(SCIENCE, 903L, 44L, LockState.ACQUIRING, 0, 0, 9L),
                record(SCIENCE, 901L, 22L, LockState.LOCKED, 820, 0, 7L),
                record(SCIENCE, 902L, 33L, LockState.DEGRADED, 500, 0, 8L),
                record(SCIENCE, 900L, 11L, LockState.BROKEN, 0, 0, 6L));
        LockRegistry designatedInAnother = registryOf(4,
                record(SCIENCE, 900L, 11L, LockState.BROKEN, 0, 0, 6L),
                record(SCIENCE, 902L, 33L, LockState.DEGRADED, 500, 0, 8L),
                record(SCIENCE, 903L, 44L, LockState.ACQUIRING, 0, 0, 9L),
                record(SCIENCE, 901L, 22L, LockState.LOCKED, 820, 0, 7L));

        List<ContactToken> expected = List.of(
                new ContactToken(22L), new ContactToken(33L),
                new ContactToken(11L), new ContactToken(44L));
        assertEquals(expected,
                projector.project(designatedInOneOrder, SCIENCE).stream()
                        .map(LockProjection::contact).toList());
        assertEquals(expected,
                projector.project(designatedInAnother, SCIENCE).stream()
                        .map(LockProjection::contact).toList());
    }

    @Test
    @DisplayName("a seat tuned above what the format carries keeps the locks it is shooting with")
    void moreLocksThanTheFormatCarriesAreCappedByValue() {
        LockRecord[] records = new LockRecord[LockProjection.MAXIMUM_PER_OBSERVER + 2];
        // The two lowest tokens are the two that are not guiding, so a cap that dropped by token
        // order rather than by value would keep exactly the wrong two.
        records[0] = record(SCIENCE, 800L, 1L, LockState.ACQUIRING, 0, 0, 5L);
        records[1] = record(SCIENCE, 801L, 2L, LockState.BROKEN, 0, 0, 5L);
        for (int index = 2; index < records.length; index++) {
            records[index] = record(SCIENCE, 900L + index, 100L + index, LockState.LOCKED, 800, 0, 5L);
        }
        LockRegistry registry = registryOf(records.length, records);

        List<LockProjection> projected = projector.project(registry, SCIENCE);

        assertEquals(LockProjection.MAXIMUM_PER_OBSERVER, projected.size());
        for (LockProjection lock : projected) {
            assertTrue(lock.guiding(), "a capped list keeps the locks a crew is actually shooting with");
        }
    }

    @Test
    @DisplayName("a measured strength becomes a band and nothing finer")
    void interferenceBecomesABand() {
        assertEquals(InterferenceBand.NONE, projector.bandOf(0));
        assertEquals(InterferenceBand.NONE, projector.bandOf(99));
        assertEquals(InterferenceBand.LIGHT, projector.bandOf(100));
        assertEquals(InterferenceBand.MODERATE, projector.bandOf(350));
        assertEquals(InterferenceBand.SEVERE, projector.bandOf(1000));
        assertThrows(IllegalArgumentException.class, () -> projector.bandOf(1001));
        assertThrows(IllegalArgumentException.class, () -> projector.bandOf(-1));
    }

    @Test
    @DisplayName("a registry and an observer are both required")
    void nullsAreRefused() {
        LockRegistry registry = registryOf(4);
        assertThrows(NullPointerException.class, () -> projector.project(null, SCIENCE));
        assertThrows(NullPointerException.class, () -> projector.project(registry, null));
    }

    /**
     * Regression for the exact-recovery leak an adversarial review demonstrated: a seat receives a
     * lock's delivered quality and, in the same report on the same tick, the pre-interference
     * quality of the solution that fed it. One division recovered the jamming strength to a single
     * permille — the absolute strength the band exists to withhold.
     */
    @Test
    @DisplayName("the published quality is too coarse to divide back into a jamming strength")
    void deliveredQualityCannotBeInvertedToAStrength() {
        for (int raw = 100; raw <= 1000; raw += 20) {
            Set<Integer> distinct = new HashSet<>();
            for (int jamming = 0; jamming <= 1000; jamming++) {
                distinct.add(LockProjector.quantise(
                        LockProgression.effectiveQualityPermille(raw, jamming)));
            }
            assertTrue(distinct.size() <= 11,
                    "raw " + raw + " left " + distinct.size() + " distinguishable qualities across "
                            + "the whole jamming range; at most eleven buckets may survive");
        }
    }

    @Test
    @DisplayName("quantising collapses a band's worth of quality onto one published value")
    void quantiseCollapses() {
        assertEquals(600, LockProjector.quantise(600));
        assertEquals(600, LockProjector.quantise(640));
        assertEquals(600, LockProjector.quantise(699));
        assertEquals(700, LockProjector.quantise(700));
        assertEquals(0, LockProjector.quantise(0));
        assertEquals(1000, LockProjector.quantise(1000));
    }
}
