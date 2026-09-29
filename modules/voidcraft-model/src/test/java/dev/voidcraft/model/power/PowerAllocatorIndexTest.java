package dev.voidcraft.model.power;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #279: a solve's per-tick work is the ship's loads and sources, not the conduits carrying the watts.
 *
 * <p>{@link PowerAllocator.Index} holds everything a solve needs of a published view's shape, so a caller
 * that solves the same view every tick builds it once. These hold it to three things: an index reused tick
 * after tick answers exactly as a fresh one does, on fixtures whose members are listed in no particular order
 * and some of which carry a rated cut link; storage still charges and discharges in node-id order whatever
 * order the view lists it in; and an index is never applied to a topology it was not built for.
 */
class PowerAllocatorIndexTest {

    private static final ShipKey SHIP = new ShipKey(3L);

    @Test
    @DisplayName("an index reused tick after tick answers exactly as a fresh one")
    void aReusedIndexAnswersAsAFreshOne() {
        Random random = new Random(279L);
        for (int fixture = 0; fixture < 120; fixture++) {
            Fixture f = fixture(random, fixture % 2 == 1);
            PowerAllocator.Index index = PowerAllocator.index(f.view);
            Map<PowerNodeId, Integer> stored = new LinkedHashMap<>();
            for (int tick = 0; tick < 12; tick++) {
                Map<PowerNodeId, PowerPriority> ranks = new LinkedHashMap<>();
                Map<PowerNodeId, Integer> extra = new LinkedHashMap<>();
                Map<PowerNodeId, Integer> ceilings = new LinkedHashMap<>();
                for (PowerNodeId node : f.view.contributions().keySet()) {
                    PowerNodeRole role = f.view.contributions().get(node).role();
                    if (role == PowerNodeRole.CONSUMER) {
                        ranks.put(node, PowerPriority.values()[random.nextInt(PowerPriority.values().length)]);
                        if (random.nextInt(3) == 0) {
                            extra.put(node, random.nextInt(9));
                        }
                    } else if (role == PowerNodeRole.GENERATOR && random.nextBoolean()) {
                        ceilings.put(node, random.nextInt(40));
                    }
                }
                List<PowerAttachedLoad> attached = new ArrayList<>();
                for (int a = 0; a < 3; a++) {
                    attached.add(new PowerAttachedLoad(new ComponentKey(900L + a),
                            new BlockCell(random.nextInt(f.length + 2) - 1, 1, 0), random.nextInt(12),
                            PowerPriority.values()[random.nextInt(PowerPriority.values().length)]));
                }
                PowerAllocationView reused = PowerAllocator.allocate(f.view, index, stored, ranks, extra, attached,
                        ceilings);
                PowerAllocationView fresh = PowerAllocator.allocate(f.view, stored, ranks, extra, attached, ceilings);
                assertEquals(fresh, reused, "fixture " + fixture + " tick " + tick);
                assertTrue(reused.conserves(), "fixture " + fixture + " tick " + tick + " conserves");
                stored = new LinkedHashMap<>(reused.storedEnergy());
            }
        }
    }

    @Test
    @DisplayName("storage charges in node-id order whatever order the view lists it in")
    void storageChargesInNodeIdOrder() {
        PowerNodeId generator = new PowerNodeId(1L);
        PowerNodeId low = new PowerNodeId(2L);
        PowerNodeId high = new PowerNodeId(5L);
        Map<PowerNodeId, PowerNodeContribution> contributions = new LinkedHashMap<>();
        contributions.put(high, contrib(PowerNodeRole.STORAGE, 4, 0));
        contributions.put(generator, contrib(PowerNodeRole.GENERATOR, 3, 1));
        contributions.put(low, contrib(PowerNodeRole.STORAGE, 4, 2));
        PowerPublishedView view = view(contributions, Map.of(new PowerNetworkId(1L), List.of(high, generator, low)),
                PowerDeliveryLimits.none());
        PowerAllocationView solved = PowerAllocator.allocate(view, Map.of(), Map.of(), Map.of(), List.of());
        assertEquals(3, solved.storedEnergy().get(low), "the lower id fills first");
        assertEquals(0, solved.storedEnergy().get(high));

        PowerAllocationView drained = PowerAllocator.allocate(view, Map.of(low, 4, high, 4), Map.of(), Map.of(),
                List.of(new PowerAttachedLoad(new ComponentKey(7L), new BlockCell(1, 1, 0), 6, PowerPriority.HIGH)));
        assertEquals(1, drained.storedEnergy().get(low), "and empties first: 3 W from the core, 3 from it");
        assertEquals(4, drained.storedEnergy().get(high));
    }

    @Test
    @DisplayName("an index is refused for a topology it was not built for, and kept by a copy of its own")
    void anIndexBelongsToOneTopology() {
        Random random = new Random(7L);
        Fixture a = fixture(random, false);
        Fixture b = fixture(random, true);
        PowerAllocator.Index index = PowerAllocator.index(a.view);
        assertTrue(index.isFor(a.view));
        assertFalse(index.isFor(b.view));
        assertThrows(IllegalArgumentException.class, () -> PowerAllocator.allocate(b.view, index, Map.of(),
                Map.of(), Map.of(), List.of(), Map.of()));
        PowerPublishedView republished = new PowerPublishedView(a.view.ship(), a.view.topologyVersion(),
                a.view.ownershipValid(), true, a.view.networkOf(), a.view.members(), a.view.aggregates(),
                a.view.isolated(), a.view.contributions(), a.view.delivery());
        assertTrue(index.isFor(republished), "a dirty-flagged copy of the same topology keeps its index");
        PowerAllocationView degraded = PowerAllocator.allocate(republished, index, Map.of(), Map.of(), Map.of(),
                List.of(), Map.of());
        assertEquals(PowerAllocator.allocate(republished, Map.of(), Map.of(), Map.of(), List.of()), degraded,
                "and degrades exactly as a fresh solve does");
    }

    @Test
    @DisplayName("a solve against a built index does not grow with the conduits carrying the watts")
    void aSolveDoesNotGrowWithConduits() {
        double small = solveMicros(1_000);
        double large = solveMicros(64_000);
        System.out.printf("PowerAllocatorIndexTest: one generator, twelve loads: p50 %.1f us over 1,000 conduits,"
                + " %.1f us over 64,000%n", small, large);
        assertTrue(large < small * 5 + 500, "64,000 conduits " + large + " us against 1,000 " + small + " us");
    }

    private static double solveMicros(int conduits) {
        Map<PowerNodeId, PowerNodeContribution> contributions = new LinkedHashMap<>();
        List<PowerNodeId> members = new ArrayList<>();
        PowerNodeId generator = new PowerNodeId(1L);
        contributions.put(generator, contrib(PowerNodeRole.GENERATOR, 1_000, 0));
        members.add(generator);
        for (int i = 1; i <= conduits; i++) {
            PowerNodeId conduit = new PowerNodeId(10L + i);
            contributions.put(conduit, contrib(PowerNodeRole.CONDUIT, 0, i));
            members.add(conduit);
        }
        List<PowerAttachedLoad> loads = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            loads.add(new PowerAttachedLoad(new ComponentKey(100L + i), new BlockCell(1 + i * (conduits / 12), 1, 0),
                    10, PowerPriority.NORMAL));
        }
        Collections.shuffle(members, new Random(conduits));
        PowerPublishedView view = view(contributions, Map.of(new PowerNetworkId(1L), members),
                PowerDeliveryLimits.none());
        PowerAllocator.Index index = PowerAllocator.index(view);
        long[] samples = new long[41];
        for (int warm = 0; warm < 200; warm++) {
            PowerAllocator.allocate(view, index, Map.of(), Map.of(), Map.of(), loads, Map.of());
        }
        for (int i = 0; i < samples.length; i++) {
            long started = System.nanoTime();
            PowerAllocator.allocate(view, index, Map.of(), Map.of(), Map.of(), loads, Map.of());
            samples[i] = System.nanoTime() - started;
        }
        Arrays.sort(samples);
        return samples[samples.length / 2] / 1_000.0;
    }

    /** A fixture: one to three networks laid along x, members listed shuffled, maybe one rated cut link. */
    private record Fixture(PowerPublishedView view, int length) {
    }

    private static Fixture fixture(Random random, boolean metered) {
        Map<PowerNodeId, PowerNodeContribution> contributions = new LinkedHashMap<>();
        Map<PowerNetworkId, List<PowerNodeId>> members = new LinkedHashMap<>();
        Map<PowerNodeId, PowerSegmentId> segments = new LinkedHashMap<>();
        List<PowerCutLink> links = new ArrayList<>();
        int networks = 1 + random.nextInt(3);
        int x = 0;
        long id = 1;
        for (int n = 1; n <= networks; n++) {
            PowerNetworkId network = new PowerNetworkId(n);
            List<PowerNodeId> line = new ArrayList<>();
            int length = 4 + random.nextInt(8);
            for (int i = 0; i < length; i++) {
                PowerNodeRole role = i == 0 ? PowerNodeRole.GENERATOR
                        : PowerNodeRole.values()[random.nextInt(4)];
                if (role == PowerNodeRole.BREAKER) {
                    role = PowerNodeRole.CONDUIT;
                }
                if (metered && n == 1 && (i == 1 || i == 2)) {
                    role = PowerNodeRole.CONDUIT;
                }
                int capacity = switch (role) {
                    case GENERATOR -> random.nextInt(40);
                    case STORAGE -> 1 + random.nextInt(20);
                    case CONSUMER -> random.nextInt(20);
                    default -> 0;
                };
                PowerNodeId node = new PowerNodeId(id++);
                contributions.put(node, contrib(role, capacity, x++));
                line.add(node);
            }
            if (metered && n == 1) {
                PowerSegmentId near = new PowerSegmentId(1L);
                PowerSegmentId far = new PowerSegmentId(2L);
                for (int i = 0; i < line.size(); i++) {
                    segments.put(line.get(i), i <= 1 ? near : far);
                }
                links.add(new PowerCutLink(new PowerEdgeId(77L), line.get(1), line.get(2), near, far,
                        1 + random.nextInt(10)));
            }
            Collections.shuffle(line, random);
            members.put(network, line);
            x++;
        }
        PowerNodeId isolated = new PowerNodeId(id);
        contributions.put(isolated, contrib(PowerNodeRole.CONSUMER, 5, x + 5));
        PowerDeliveryLimits limits = links.isEmpty() ? PowerDeliveryLimits.none()
                : new PowerDeliveryLimits(segments, links);
        Map<PowerNodeId, PowerIsolationCause> isolatedNodes = Map.of(isolated, PowerIsolationCause.values()[0]);
        return new Fixture(view(contributions, members, limits, isolatedNodes), x);
    }

    private static PowerPublishedView view(Map<PowerNodeId, PowerNodeContribution> contributions,
            Map<PowerNetworkId, List<PowerNodeId>> members, PowerDeliveryLimits limits) {
        return view(contributions, members, limits, Map.of());
    }

    private static PowerPublishedView view(Map<PowerNodeId, PowerNodeContribution> contributions,
            Map<PowerNetworkId, List<PowerNodeId>> members, PowerDeliveryLimits limits,
            Map<PowerNodeId, PowerIsolationCause> isolated) {
        Map<PowerNodeId, PowerNetworkId> networkOf = new LinkedHashMap<>();
        Map<PowerNetworkId, PowerNetworkAggregates> aggregates = new LinkedHashMap<>();
        for (Map.Entry<PowerNetworkId, List<PowerNodeId>> entry : members.entrySet()) {
            int generation = 0;
            int storage = 0;
            int demand = 0;
            int conduits = 0;
            for (PowerNodeId node : entry.getValue()) {
                networkOf.put(node, entry.getKey());
                PowerNodeContribution c = contributions.get(node);
                switch (c.role()) {
                    case GENERATOR -> generation += c.declaredCapacity();
                    case STORAGE -> storage += c.declaredCapacity();
                    case CONSUMER -> demand += c.declaredCapacity();
                    case CONDUIT -> conduits++;
                    default -> {
                    }
                }
            }
            aggregates.put(entry.getKey(), new PowerNetworkAggregates(entry.getKey(), generation, storage, demand,
                    conduits, 0, entry.getValue().size()));
        }
        return new PowerPublishedView(SHIP, 1L, true, false, networkOf, members, aggregates, isolated,
                contributions, limits);
    }

    private static PowerNodeContribution contrib(PowerNodeRole role, int capacity, int x) {
        return new PowerNodeContribution(role, capacity, new BlockCell(x, 0, 0));
    }
}
