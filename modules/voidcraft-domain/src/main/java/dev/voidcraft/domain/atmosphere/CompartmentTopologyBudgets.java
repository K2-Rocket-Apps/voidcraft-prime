package dev.voidcraft.domain.atmosphere;

import java.util.Objects;
import java.util.concurrent.TimeUnit;

/**
 * ADR-0003 topology-job bounds for compartment work, plus the game-thread visit budget this
 * prototype pumps with in P4.
 *
 * <p>The numbers are ADR-0003's one topology-job table, shared with the power prototype. The
 * units differ per consumer and are declared here: compartment job input is <b>occupied
 * regions</b> in a snapshot, output is <b>compartment plus connection records</b> in a result,
 * and a visit is one cell examined or one region-graph hop. Absolute millisecond claims remain
 * blocked on the unregistered {@code ref-server}.
 *
 * @param tierId specification id
 * @param workers async worker cap
 * @param jobWallNanos wall bound for one job
 * @param maxInput maximum occupied regions in one snapshot
 * @param maxOutput maximum compartment plus connection records in one result
 * @param dirtyRegionsPerTick dirty ships examined in P4
 * @param syncVisitBudget game-thread visits per P4 pump
 */
public record CompartmentTopologyBudgets(
        String tierId,
        int workers,
        long jobWallNanos,
        int maxInput,
        int maxOutput,
        int dirtyRegionsPerTick,
        int syncVisitBudget) {

    public CompartmentTopologyBudgets {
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

    public static CompartmentTopologyBudgets tierS() {
        return new CompartmentTopologyBudgets(
                "tier-s-patrol",
                1,
                TimeUnit.MILLISECONDS.toNanos(4),
                8_192,
                4_096,
                32,
                8_192);
    }

    public static CompartmentTopologyBudgets tierL() {
        return new CompartmentTopologyBudgets(
                "tier-l-capital",
                2,
                TimeUnit.MILLISECONDS.toNanos(8),
                65_536,
                16_384,
                96,
                65_536);
    }

    public static CompartmentTopologyBudgets tierM() {
        return new CompartmentTopologyBudgets(
                "tier-m-mega",
                3,
                TimeUnit.MILLISECONDS.toNanos(12),
                262_144,
                65_536,
                192,
                262_144);
    }

    public static CompartmentTopologyBudgets tierFleet() {
        return new CompartmentTopologyBudgets(
                "tier-fleet",
                3,
                TimeUnit.MILLISECONDS.toNanos(8),
                65_536,
                16_384,
                160,
                65_536);
    }
}
