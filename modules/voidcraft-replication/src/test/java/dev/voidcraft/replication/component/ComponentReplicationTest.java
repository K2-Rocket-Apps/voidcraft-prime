package dev.voidcraft.replication.component;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.component.ComponentProjection;
import dev.voidcraft.contract.component.ObserverRelation;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.fixture.ProbeExtension;
import dev.voidcraft.domain.component.fixture.ProbeTypes;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ComponentReplicationTest {

    @Test
    @DisplayName("unauthorized observers receive no component projections at all")
    void unauthorizedObserversSeeNothing() {
        ComponentRegistry registry = populated();
        ShipKey ship = new ShipKey(1L);
        ComponentProjector projector = new ComponentProjector();
        List<ComponentProjection> owner = projector.project(registry, ship, ObserverRelation.OWNER);
        List<ComponentProjection> enemy = projector.project(registry, ship, ObserverRelation.UNAUTHORIZED);
        assertEquals(1, owner.size());
        assertTrue(enemy.isEmpty());
        assertEquals(ProbeTypes.PROBE, owner.get(0).typeId());
        assertEquals(10, owner.get(0).health().current());
    }

    @Test
    @DisplayName("allied observers receive the same core state as owners")
    void alliedObserversSeeCoreState() {
        ComponentRegistry registry = populated();
        ShipKey ship = new ShipKey(1L);
        ComponentProjector projector = new ComponentProjector();
        List<ComponentProjection> owner = projector.project(registry, ship, ObserverRelation.OWNER);
        List<ComponentProjection> allied = projector.project(registry, ship, ObserverRelation.ALLIED);
        assertEquals(owner, allied);
    }

    private static ComponentRegistry populated() {
        ComponentRegistry registry = new ComponentRegistry(ProbeTypes.catalog());
        registry.register(
                new ShipKey(1L),
                ProbeTypes.PROBE,
                new ComponentPlacement(new BlockCell(0, 0, 0), new ModelVector(1, 0, 0)),
                new ComponentHealth(10, 10),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(new ProbeExtension(1)),
                ComponentCause.FIXTURE,
                new TickStamp(0L)).orElseThrow();
        return registry;
    }
}
