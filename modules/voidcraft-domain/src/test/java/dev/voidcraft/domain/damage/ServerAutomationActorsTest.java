package dev.voidcraft.domain.damage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.domain.ship.ShipDirectory;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.ship.LifecycleReason;
import dev.voidcraft.model.time.TickStamp;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class ServerAutomationActorsTest {

    @Test
    void onlyRegisteredCurrentServerAutomationStateCanAuthorAPrincipal() {
        ShipHandle source = new ShipHandle(new ShipKey(12L), new ShipEpoch(7L));
        AtomicReference<ShipHandle> current = new AtomicReference<>(source);
        ShipDirectory directory = new ShipDirectory() {
            @Override
            public ShipResult<ShipHandle> resolve(ShipKey ship) {
                return ShipResult.of(current.get());
            }

            @Override
            public ShipResult<ShipLifecycleState> stateOf(ShipKey ship) {
                return ShipResult.of(ShipLifecycleState.ACTIVE);
            }

            @Override
            public Set<ShipHandle> activeShips() {
                return Set.of(current.get());
            }
        };
        ServerAutomationActors actors = new ServerAutomationActors(directory);
        assertTrue(actors.provenanceFor(source).isEmpty());

        actors.register(source, new ActorKey(71L));
        assertEquals(DamageProvenance.automation(new ActorKey(71L), source.ship()),
                actors.provenanceFor(source).orElseThrow());
        ShipHandle superseded = new ShipHandle(source.ship(), new ShipEpoch(8L));
        assertThrows(IllegalArgumentException.class, () ->
                actors.register(superseded, new ActorKey(72L)));
        current.set(superseded);
        assertTrue(actors.provenanceFor(source).isEmpty());
        actors.onLifecycleTransition(new ShipLifecycleTransition(source, superseded,
                ShipLifecycleState.ACTIVE, ShipLifecycleState.QUIESCING,
                LifecycleReason.ABSENT_FROM_LOADED_SET, new TickStamp(1L)));
        current.set(source);
        assertTrue(actors.provenanceFor(source).isEmpty());
    }
}
