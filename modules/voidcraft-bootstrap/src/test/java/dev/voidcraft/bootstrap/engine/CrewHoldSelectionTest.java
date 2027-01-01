package dev.voidcraft.bootstrap.engine;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.ModelPoint;
import java.util.Optional;
import net.minecraft.server.level.ServerPlayer;
import org.junit.jupiter.api.Test;

final class CrewHoldSelectionTest {

    private final CrewHold support = new CrewHold() {
        @Override
        public Optional<ShipKey> shipHolding(ServerPlayer player) {
            throw new AssertionError();
        }

        @Override
        public Optional<ModelPoint> feetAboard(ServerPlayer player) {
            throw new AssertionError();
        }

        @Override
        public String lastReason(ServerPlayer player) {
            throw new AssertionError();
        }

        @Override
        public void putAboard(ServerPlayer player, ShipKey ship, ModelPoint feet) {
            throw new AssertionError();
        }

        @Override
        public boolean holds(ServerPlayer player) {
            throw new AssertionError();
        }
    };

    private CrewHold forbidden() {
        throw new AssertionError("the separate gravity hook must not start");
    }

    @Test
    void onlyOneAuthorityCanMoveAPlayer() {
        assertSame(support, CrewHold.select(true, Optional.of(support), this::forbidden));
        assertSame(support, CrewHold.select(false, Optional.empty(), () -> support));
        assertThrows(IllegalStateException.class, () -> CrewHold.select(true, Optional.empty(), this::forbidden));
        assertThrows(IllegalStateException.class,
                () -> CrewHold.select(false, Optional.of(support), this::forbidden));
    }
}
