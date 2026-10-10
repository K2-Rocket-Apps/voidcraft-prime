package dev.voidcraft.domain.content;

import dev.voidcraft.model.celestial.CelestialKey;
import java.util.Comparator;

/**
 * Placer policies for tests: nobody is in the way, and the queue is served in an order the test chooses.
 * Production has one policy (the activation manager's), which has to answer who is in the way, and nothing in
 * it can be left to default to "nobody".
 */
final class TestPolicy {

    private TestPolicy() {
    }

    /** @return the jobs in the order they were queued, nobody in the way */
    static BudgetedPlacer.Policy queueOrder() {
        return ordering((first, second) -> 0);
    }

    /**
     * @param order the order to serve the jobs in
     * @return a policy with that order and nobody in the way
     */
    static BudgetedPlacer.Policy ordering(Comparator<CelestialKey> order) {
        return new BudgetedPlacer.Policy() {
            @Override
            public Comparator<CelestialKey> order() {
                return order;
            }

            @Override
            public BudgetedPlacer.Occupancy occupancyWithin(int minX, int minY, int minZ, int maxX, int maxY,
                    int maxZ) {
                return BudgetedPlacer.Occupancy.NONE;
            }
        };
    }
}
