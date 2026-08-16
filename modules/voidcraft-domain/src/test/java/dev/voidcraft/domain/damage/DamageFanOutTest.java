package dev.voidcraft.domain.damage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.BoundedInvalidationQueue;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.damage.DamageCommit;
import dev.voidcraft.model.damage.DamageHit;
import dev.voidcraft.model.damage.DamageKind;
import dev.voidcraft.model.damage.DamageOccupant;
import dev.voidcraft.model.damage.DamageOrigin;
import dev.voidcraft.model.damage.DamagePlan;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.topology.InvalidationSource;
import dev.voidcraft.model.topology.InvalidationTopic;
import dev.voidcraft.model.topology.TopologyInvalidation;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Topology fan-out: which typed topics a committed plan obliges, and that the obligation is a
 * versioned ship-local <em>region</em> on the existing bounded, coalescing queue rather than a
 * bare topic set nobody consumes.
 */
class DamageFanOutTest {

    private static final WorldPoint CENTRE = new WorldPoint(0.5, 0.5, 0.5);

    @Test
    @DisplayName("a shield-only absorption dirties shield state and damage topology, nothing else")
    void shieldOnly() {
        DamageFixture.Fixture fx = DamageFixture.tierS();
        fx.hull().put(new BlockCell(0, 0, 0), DamageFixture.THIN);
        DamagePlan plan = fx.commands().resolve(
                DamageOrigin.SERVER,
                new DamageHit(fx.handle(), 1L, CENTRE, Optional.empty(),
                        12, 12, 0, DamageKind.RAY, 0, "absorbed", 1L)).orElseThrow();
        assertEquals(
                Set.of(InvalidationTopic.DAMAGE_TOPOLOGY, InvalidationTopic.SHIELD_STATE),
                DamageFanOut.topics(plan));
    }

    @Test
    @DisplayName("a block mutation reaches discovery, index, power, atmosphere, sensors, and crew")
    void blockMutationTopics() {
        DamageFixture.Fixture fx = DamageFixture.tierS();
        fx.hull().put(new BlockCell(0, 0, 0), DamageFixture.THIN);
        DamagePlan plan = fx.commands().resolve(
                DamageOrigin.SERVER, DamageFixture.ray(fx.handle(), 1L, CENTRE, 1)).orElseThrow();
        assertEquals(Set.of(
                InvalidationTopic.DAMAGE_TOPOLOGY,
                InvalidationTopic.COMPONENT_DISCOVERY,
                InvalidationTopic.COMPONENT_INDEX,
                InvalidationTopic.POWER_TOPOLOGY,
                InvalidationTopic.ATMOSPHERE_TOPOLOGY,
                InvalidationTopic.SENSOR_TOPOLOGY,
                InvalidationTopic.STATION_STATE), DamageFanOut.topics(plan));
    }

    @Test
    @DisplayName("a component strike adds propulsion and shield state without block discovery")
    void componentStrikeTopics() {
        DamageFixture.Fixture fx = DamageFixture.tierS();
        BlockCell cell = new BlockCell(0, 0, 0);
        fx.hull().put(cell, DamageFixture.THICK);
        fx.hull().placeOccupant(
                new DamageOccupant(new ComponentKey(1L), cell, new ComponentHealth(9, 9)));
        DamagePlan plan = fx.commands().resolve(
                DamageOrigin.SERVER,
                DamageFixture.ray(fx.handle(), 1L, CENTRE, new WorldVector(1, 0, 0), 26))
                .orElseThrow();
        assertTrue(plan.mutations().isEmpty());
        Set<InvalidationTopic> topics = DamageFanOut.topics(plan);
        assertEquals(Set.of(
                InvalidationTopic.DAMAGE_TOPOLOGY,
                InvalidationTopic.COMPONENT_INDEX,
                InvalidationTopic.POWER_TOPOLOGY,
                InvalidationTopic.PROPULSION_STATE,
                InvalidationTopic.SHIELD_STATE,
                InvalidationTopic.SENSOR_TOPOLOGY,
                InvalidationTopic.STATION_STATE), topics);
        assertFalse(topics.contains(InvalidationTopic.COMPONENT_DISCOVERY));
    }

    @Test
    @DisplayName("a plan that changed nothing still names damage topology, never an empty set")
    void alwaysAtLeastDamageTopology() {
        DamageFixture.Fixture fx = DamageFixture.tierS();
        fx.hull().put(new BlockCell(0, 0, 0), DamageFixture.THICK);
        DamagePlan plan = fx.commands().resolve(
                DamageOrigin.SERVER,
                DamageFixture.ray(fx.handle(), 1L, CENTRE, new WorldVector(1, 0, 0), 5))
                .orElseThrow();
        assertEquals(Set.of(InvalidationTopic.DAMAGE_TOPOLOGY), DamageFanOut.topics(plan));
        // A commit must always be able to name a topic; an empty set is refused by DamageCommit.
        DamageCommit committed = fx.commands()
                .commit(DamageOrigin.SERVER, plan, new TickStamp(1L)).orElseThrow();
        assertFalse(committed.topics().isEmpty());
    }

    @Test
    @DisplayName("the obligation is a versioned ship-local region, and it coalesces on the queue")
    void invalidationIsARegionAndCoalesces() {
        DamageFixture.Fixture fx = DamageFixture.tierS();
        for (int x = 0; x < 6; x++) {
            fx.hull().put(new BlockCell(x, 0, 0), DamageFixture.THIN);
        }
        BoundedInvalidationQueue queue = new BoundedInvalidationQueue(8);

        DamagePlan first = fx.commands().resolve(
                DamageOrigin.SERVER,
                DamageFixture.ray(fx.handle(), 1L, CENTRE, new WorldVector(1, 0, 0), 3))
                .orElseThrow();
        DamageCommit firstCommit = fx.commands()
                .commit(DamageOrigin.SERVER, first, new TickStamp(1L)).orElseThrow();
        TopologyInvalidation obligation = fx.pipeline().invalidationFor(firstCommit).orElseThrow();
        assertEquals(fx.handle().ship(), obligation.ship());
        assertEquals(InvalidationSource.COMMITTED_BLOCK_MUTATION, obligation.source());
        assertFalse(obligation.wholeShip());
        assertEquals(
                Optional.of(BlockRegion.between(new BlockCell(0, 0, 0), new BlockCell(2, 0, 0))),
                obligation.region());
        assertEquals(firstCommit.topics(), obligation.topics());
        assertEquals(1L, obligation.version());
        assertEquals(Optional.of(1L).map(Long::longValue).orElseThrow(),
                obligation.parentSequence().orElseThrow());
        assertEquals(BoundedInvalidationQueue.OfferResult.ADDED, queue.offer(obligation));

        DamagePlan second = fx.commands().resolve(
                DamageOrigin.SERVER,
                DamageFixture.ray(fx.handle(), 2L, new WorldPoint(3.5, 0.5, 0.5),
                        new WorldVector(1, 0, 0), 3)).orElseThrow();
        DamageCommit secondCommit = fx.commands()
                .commit(DamageOrigin.SERVER, second, new TickStamp(1L)).orElseThrow();
        TopologyInvalidation next = fx.pipeline().invalidationFor(secondCommit).orElseThrow();
        assertEquals(2L, next.version());
        // Two damage obligations for one ship collapse into one, which is the coalescing rule the
        // burst-shaped damage workload is exactly the reason for.
        assertEquals(BoundedInvalidationQueue.OfferResult.COALESCED, queue.offer(next));
        assertEquals(1, queue.size());
        assertEquals(2L, queue.snapshot(fx.handle().ship(), 4).get(0).causeCount());
    }

    @Test
    @DisplayName("an older commit cannot be stamped with a newer commit's invalidation version")
    void onlyTheMostRecentCommitIsAnswerable() {
        DamageFixture.Fixture fx = DamageFixture.tierS();
        for (int x = 0; x < 6; x++) {
            fx.hull().put(new BlockCell(x, 0, 0), DamageFixture.THIN);
        }
        DamageCommit first = fx.commands().commit(
                DamageOrigin.SERVER,
                fx.commands().resolve(DamageOrigin.SERVER,
                        DamageFixture.ray(fx.handle(), 1L, CENTRE, new WorldVector(1, 0, 0), 2))
                        .orElseThrow(),
                new TickStamp(1L)).orElseThrow();
        fx.commands().commit(
                DamageOrigin.SERVER,
                fx.commands().resolve(DamageOrigin.SERVER,
                        DamageFixture.ray(fx.handle(), 2L, new WorldPoint(4.5, 0.5, 0.5), 1))
                        .orElseThrow(),
                new TickStamp(1L)).orElseThrow();
        org.junit.jupiter.api.Assertions.assertThrows(
                IllegalArgumentException.class, () -> fx.pipeline().invalidationFor(first));
    }

    @Test
    @DisplayName("a plan that dirtied no cell obliges nothing downstream")
    void noRegionNoObligation() {
        DamageFixture.Fixture fx = DamageFixture.tierS();
        fx.hull().put(new BlockCell(0, 0, 0), DamageFixture.THICK);
        DamagePlan plan = fx.commands().resolve(
                DamageOrigin.SERVER,
                DamageFixture.ray(fx.handle(), 1L, CENTRE, new WorldVector(1, 0, 0), 5))
                .orElseThrow();
        DamageCommit committed = fx.commands()
                .commit(DamageOrigin.SERVER, plan, new TickStamp(1L)).orElseThrow();
        assertTrue(fx.pipeline().invalidationFor(committed).isEmpty());
    }
}
