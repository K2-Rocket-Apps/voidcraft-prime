package dev.voidcraft.adapter.vs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Comparator;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class BoundedSpatialSelectionTest {

    @Test
    void denseSpatialQueryAbortsAfterOneOverflowCandidate() {
        AtomicInteger visited = new AtomicInteger();

        BoundedSpatialSelection.Result<Integer> selected =
                BoundedSpatialSelection.<Integer>select(
                consumer -> {
                    for (int value = 10_000; value > 0; value--) {
                        visited.incrementAndGet();
                        if (consumer.accept(value).shouldAbort()) {
                            return;
                        }
                    }
                },
                ignored -> true,
                Comparator.naturalOrder(),
                64);

        assertEquals(65, visited.get());
        assertEquals(64, selected.values().size());
        assertTrue(selected.exhausted());
        assertEquals(9_936, selected.values().get(0));
    }

    @Test
    void excludedEntitiesAlsoConsumeTheRawSpatialBudget() {
        AtomicInteger visited = new AtomicInteger();

        BoundedSpatialSelection.Result<Integer> selected =
                BoundedSpatialSelection.<Integer>select(
                        consumer -> {
                            for (int value = 0; value < 10_000; value++) {
                                visited.incrementAndGet();
                                if (consumer.accept(value).shouldAbort()) {
                                    return;
                                }
                            }
                        },
                        ignored -> false,
                        Comparator.naturalOrder(),
                        64);

        assertEquals(65, visited.get());
        assertTrue(selected.values().isEmpty());
        assertTrue(selected.exhausted());
    }

    @Test
    void obstructionSelectionFailsClosedAfterItsRawVisitBudget() {
        AtomicInteger visited = new AtomicInteger();

        BoundedSpatialSelection.Result<Integer> selected =
                BoundedSpatialSelection.<Integer>select(
                        consumer -> {
                            for (int value = 0; value < 10_000; value++) {
                                visited.incrementAndGet();
                                if (consumer.accept(value).shouldAbort()) {
                                    return;
                                }
                            }
                        },
                        ignored -> false,
                        Comparator.naturalOrder(),
                        1);

        assertTrue(selected.values().isEmpty());
        assertTrue(selected.exhausted());
        assertEquals(2, visited.get());
    }
}
