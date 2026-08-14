package dev.voidcraft.domain.component;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.block.StructureChangeKind;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.telemetry.CausalConsumer;
import dev.voidcraft.model.telemetry.CausalEntry;
import dev.voidcraft.model.telemetry.CausalKind;
import dev.voidcraft.model.telemetry.CausalOutcome;
import dev.voidcraft.model.telemetry.CausalSeverity;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.topology.InvalidationTopic;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

class BoundedCausalJournalTest {

    @Test
    void alternatingEvictionsAggregateIndependentlyOfAdjacencyAndHoldEveryCap() {
        BoundedCausalJournal journal =
                new BoundedCausalJournal(new CausalJournalLimits(2, 2, 2, 2, 8));
        ShipKey ship = new ShipKey(1L);

        for (int i = 0; i < 20; i++) {
            journal.append(draft(ship, i, i % 2));
        }

        assertEquals(2, journal.detailCount());
        assertTrue(journal.aggregateCount() <= 2);
        assertEquals(0L, journal.droppedFacts());
        long represented = journal.aggregates(ship).stream()
                .mapToLong(CausalAggregate::count)
                .sum();
        assertEquals(18L, represented);
    }

    @Test
    void parentContextBuildsAComponentExplanationRootFirst() {
        BoundedCausalJournal journal =
                new BoundedCausalJournal(new CausalJournalLimits(8, 4, 8, 4, 8));
        ShipKey ship = new ShipKey(1L);
        CausalEntry root = journal.append(draft(ship, 0, 0));
        ComponentKey component = new ComponentKey(9L);
        CausalEntry child = journal.withParent(ship, root.sequence(), () -> journal.append(
                new BoundedCausalJournal.Draft(
                        ship,
                        new TickStamp(0L),
                        CausalKind.COMPONENT_MUTATION,
                        "discovery",
                        InvalidationTopic.COMPONENT_INDEX,
                        Optional.of(BlockRegion.of(new BlockCell(0, 0, 0))),
                        Optional.of(component),
                        0L,
                        1L,
                        new CausalOutcome.Structure(StructureChangeKind.BLOCKS_ADDED),
                        Set.of(CausalConsumer.DIAGNOSTIC),
                        CausalSeverity.INFO)));

        assertEquals(root.sequence(), child.parentSequence().orElseThrow());
        assertEquals(List.of(root, child), journal.explain(component, 4));
    }

    @Test
    void perTickOverflowAggregatesDiagnosticFactsAndFlagsClientFacingLossForResync() {
        BoundedCausalJournal journal =
                new BoundedCausalJournal(new CausalJournalLimits(8, 4, 8, 4, 1));
        ShipKey ship = new ShipKey(1L);
        journal.append(draft(ship, 0, 0));
        journal.append(new BoundedCausalJournal.Draft(
                ship,
                new TickStamp(0L),
                CausalKind.QUEUE_OVERLOAD,
                "client-facing-overflow",
                InvalidationTopic.DAMAGE_TOPOLOGY,
                Optional.empty(),
                Optional.empty(),
                1L,
                2L,
                new CausalOutcome.Structure(StructureChangeKind.BLOCKS_REMOVED),
                Set.of(CausalConsumer.ALERT),
                CausalSeverity.CRITICAL));

        assertTrue(journal.resyncRequired().contains(ship));
        assertEquals(1, journal.currentTickEntries().size());
        assertEquals(1L, journal.aggregatedDetail());
        assertEquals(0L, journal.droppedFacts());
    }

    private static BoundedCausalJournal.Draft draft(ShipKey ship, int tick, int region) {
        return new BoundedCausalJournal.Draft(
                ship,
                new TickStamp(tick),
                CausalKind.STRUCTURE_OBSERVED,
                "structure-" + tick,
                InvalidationTopic.COMPONENT_DISCOVERY,
                Optional.of(BlockRegion.of(new BlockCell(region, 0, 0))),
                Optional.empty(),
                tick,
                tick + 1L,
                new CausalOutcome.Structure(StructureChangeKind.BLOCKS_REPLACED),
                Set.of(CausalConsumer.DIAGNOSTIC),
                CausalSeverity.INFO);
    }
}
