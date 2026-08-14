package dev.voidcraft.domain.power;

import java.util.Objects;
import java.util.concurrent.TimeUnit;

/**
 * ADR-0003 topology-job bounds, plus the per-tick visit budget this prototype uses on the game
 * thread. Absolute millisecond claims remain blocked on {@code ref-server}.
 *
 * @param tierId specification id
 * @param workers async worker cap
 * @param jobWallNanos wall bound for one job
 * @param maxInput maximum nodes+edges in one snapshot
 * @param maxOutput maximum node-assignment updates in one result
 * @param dirtyRegionsPerTick dirty ships or regions examined in P4
 * @param syncVisitBudget game-thread BFS visits per P4 pump
 */
public record PowerTopologyBudgets(
        String tierId,
        int workers,
        long jobWallNanos,
        int maxInput,
        int maxOutput,
        int dirtyRegionsPerTick,
        int syncVisitBudget) {

    public PowerTopologyBudgets {
        Objects.requireNonNull(tierId, "tierId");
        if (workers < 1
                || jobWallNanos < 1L
                || maxInput < 1
                || maxOutput < 1
                || dirtyRegionsPerTick < 1
                || syncVisitBudget < 1) {
            throw new IllegalArgumentException("topology budgets must be positive");
        }
    }

    public static PowerTopologyBudgets tierS() {
        return new PowerTopologyBudgets(
                "tier-s-patrol",
                1,
                TimeUnit.MILLISECONDS.toNanos(4),
                8_192,
                4_096,
                32,
                8_192);
    }

    public static PowerTopologyBudgets tierL() {
        return new PowerTopologyBudgets(
                "tier-l-capital",
                2,
                TimeUnit.MILLISECONDS.toNanos(8),
                65_536,
                16_384,
                96,
                65_536);
    }

    public static PowerTopologyBudgets tierM() {
        return new PowerTopologyBudgets(
                "tier-m-mega",
                3,
                TimeUnit.MILLISECONDS.toNanos(12),
                262_144,
                65_536,
                192,
                262_144);
    }

    public static PowerTopologyBudgets tierFleet() {
        return new PowerTopologyBudgets(
                "tier-fleet",
                3,
                TimeUnit.MILLISECONDS.toNanos(8),
                65_536,
                16_384,
                160,
                65_536);
    }
}
