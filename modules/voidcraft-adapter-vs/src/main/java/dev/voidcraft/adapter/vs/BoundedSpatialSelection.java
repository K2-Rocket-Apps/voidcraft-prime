package dev.voidcraft.adapter.vs;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.function.Predicate;
import net.minecraft.util.AbortableIterationConsumer;

/** Visits at most one overflow item from an abortable spatial index, then sorts bounded work. */
final class BoundedSpatialSelection {

    private BoundedSpatialSelection() {
    }

    static <T> Result<T> select(
            Scanner<T> scanner,
            Predicate<T> accepted,
            Comparator<T> order,
            int limit) {
        Objects.requireNonNull(scanner, "scanner");
        Objects.requireNonNull(accepted, "accepted");
        Objects.requireNonNull(order, "order");
        if (limit <= 0) {
            throw new IllegalArgumentException("limit must be positive");
        }
        List<T> retained = new ArrayList<>(limit + 1);
        int[] examined = {0};
        scanner.scan(value -> {
            examined[0]++;
            if (accepted.test(value)) {
                retained.add(value);
            }
            return examined[0] > limit
                    ? AbortableIterationConsumer.Continuation.ABORT
                    : AbortableIterationConsumer.Continuation.CONTINUE;
        });
        boolean exhausted = examined[0] > limit;
        retained.sort(order);
        if (retained.size() > limit) {
            retained.remove(retained.size() - 1);
        }
        return new Result<>(retained, exhausted);
    }

    @FunctionalInterface
    interface Scanner<T> {
        void scan(AbortableIterationConsumer<T> consumer);
    }

    record Result<T>(List<T> values, boolean exhausted) {

        Result {
            values = List.copyOf(values);
        }
    }
}
