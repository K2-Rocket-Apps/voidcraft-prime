package dev.voidcraft.domain.tractor;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.model.tractor.TractorEmitterPhase;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class TractorGroupPlannerTest {

    private static TractorGroupPlanner.Candidate candidate(long key, TractorEmitterPhase phase, boolean warmOnTarget,
            double distance, double heat) {
        return new TractorGroupPlanner.Candidate(key, phase, warmOnTarget, distance, heat, 100_000.0);
    }

    @Test
    @DisplayName("ranked warm on this hull, then READY, then COLD; then nearest, coolest, lowest key")
    void ranking() {
        List<TractorGroupPlanner.Candidate> ranked = TractorGroupPlanner.rank(List.of(
                candidate(5, TractorEmitterPhase.COLD, false, 10.0, 0.0),
                candidate(4, TractorEmitterPhase.READY, false, 40.0, 0.0),
                candidate(3, TractorEmitterPhase.WARM, true, 60.0, 500.0),
                candidate(2, TractorEmitterPhase.COLD, false, 10.0, 0.0),
                candidate(1, TractorEmitterPhase.COLD, false, 10.0, 50.0),
                candidate(6, TractorEmitterPhase.WARM, false, 5.0, 0.0)));
        assertEquals(List.of(3L, 4L, 2L, 5L, 1L, 6L), ranked.stream().map(TractorGroupPlanner.Candidate::key)
                .toList(), "x");
    }

    @Test
    @DisplayName("the fewest beams whose combined cap covers the need with 20% headroom, one to six")
    void linkedCount() {
        double[] caps = {100.0, 100.0, 100.0, 100.0, 100.0, 100.0, 100.0};
        assertEquals(1, TractorGroupPlanner.linkedCount(0.0, caps, 0.8, 6), "no need: the lead alone");
        assertEquals(1, TractorGroupPlanner.linkedCount(80.0, caps, 0.8, 6));
        assertEquals(2, TractorGroupPlanner.linkedCount(80.1, caps, 0.8, 6));
        assertEquals(3, TractorGroupPlanner.linkedCount(240.0, caps, 0.8, 6));
        assertEquals(6, TractorGroupPlanner.linkedCount(10_000.0, caps, 0.8, 6), "never more than six");
        assertEquals(2, TractorGroupPlanner.linkedCount(10_000.0, new double[] {100.0, 100.0}, 0.8, 6),
                "never more than are eligible");
        assertEquals(0, TractorGroupPlanner.linkedCount(10.0, new double[0], 0.8, 6));
    }

    @Test
    @DisplayName("each beam's share is its cap over the group's, and the shares add to one")
    void shares() {
        assertArrayEquals(new double[] {0.5, 0.25, 0.25}, TractorGroupPlanner.shares(new double[] {200, 100, 100}),
                1e-12);
        assertArrayEquals(new double[] {1.0}, TractorGroupPlanner.shares(new double[] {0.0}), 1e-12,
                "a lone beam with no cap yet still carries the whole ask");
        assertArrayEquals(new double[] {0.5, 0.5}, TractorGroupPlanner.shares(new double[] {0.0, 0.0}), 1e-12);
    }

    @Test
    @DisplayName("no cascade: just after a snap the others gain strain at half the rate, and never lose more")
    void damped() {
        assertEquals(4.0, TractorGroupPlanner.damped(2.0, 6.0, 0.5), 1e-12, "the gain is halved");
        assertEquals(1.0, TractorGroupPlanner.damped(2.0, 1.0, 0.5), 1e-12, "relaxing is not slowed");
        assertEquals(6.0, TractorGroupPlanner.damped(2.0, 6.0, 1.0), 1e-12, "a factor of one is no damping");
    }
}
