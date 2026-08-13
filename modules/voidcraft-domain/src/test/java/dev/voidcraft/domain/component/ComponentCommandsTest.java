package dev.voidcraft.domain.component;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.fixture.ProbeExtension;
import dev.voidcraft.domain.component.fixture.ProbeTypes;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentFaultCode;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentResult;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ComponentCommandsTest {

    private static final ShipKey SHIP = new ShipKey(1L);
    private static final TickStamp T0 = new TickStamp(0L);
    private static final ComponentHealth FULL = new ComponentHealth(10, 10);
    private static final ComponentPlacement ORIGIN =
            new ComponentPlacement(new BlockCell(0, 0, 0), new ModelVector(1, 0, 0));

    @Test
    @DisplayName("a client-origin update is refused and leaves the live record unchanged")
    void clientOriginCannotMutate() {
        ComponentRegistry registry = new ComponentRegistry(ProbeTypes.catalog());
        ComponentRecord live = registry.register(
                SHIP,
                ProbeTypes.PROBE,
                ORIGIN,
                FULL,
                ComponentOperatingState.OPERATIONAL,
                Optional.of(new ProbeExtension(1)),
                ComponentCause.FIXTURE,
                T0).orElseThrow();
        ComponentCommands commands = new ComponentCommands(registry);

        ComponentResult<ComponentRecord> refused = commands.update(
                ComponentCommandOrigin.CLIENT,
                live.key(),
                SHIP,
                live.revision(),
                new ComponentHealth(1, 10),
                ComponentOperatingState.DEGRADED,
                Optional.of(new ProbeExtension(99)),
                ComponentCause.EXPLICIT_MUTATION,
                T0);
        assertEquals(ComponentFaultCode.UNAUTHORIZED_ORIGIN, refused.fault().orElseThrow().code());
        assertEquals(live, registry.get(live.key()).orElseThrow());

        ComponentRecord after = commands.update(
                ComponentCommandOrigin.SERVER,
                live.key(),
                SHIP,
                live.revision(),
                new ComponentHealth(1, 10),
                ComponentOperatingState.DEGRADED,
                Optional.of(new ProbeExtension(99)),
                ComponentCause.EXPLICIT_MUTATION,
                T0).orElseThrow();
        assertNotEquals(live.health(), after.health());
        assertEquals(after, registry.get(live.key()).orElseThrow());
        assertTrue(commands.register(
                ComponentCommandOrigin.CLIENT,
                SHIP,
                ProbeTypes.MARKER,
                ORIGIN,
                FULL,
                ComponentOperatingState.OPERATIONAL,
                Optional.empty(),
                ComponentCause.EXPLICIT_MUTATION,
                T0).fault().isPresent());
        assertEquals(1, registry.size());
    }
}
