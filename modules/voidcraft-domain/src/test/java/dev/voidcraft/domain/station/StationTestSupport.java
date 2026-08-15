package dev.voidcraft.domain.station;

import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Shared fixtures for the station protocol tests.
 */
final class StationTestSupport {

    static final ShipKey SHIP_KEY = new ShipKey(1);
    static final ShipHandle SHIP = new ShipHandle(SHIP_KEY, ShipEpoch.INITIAL);
    static final BlockCell BRIDGE = new BlockCell(0, 0, 0);
    static final BlockCell ENGINE_ROOM = new BlockCell(0, 0, 20);

    private StationTestSupport() {
    }

    /** An operator locator whose answers a test can move between calls. */
    static final class MovableLocator implements OperatorLocator {

        private final Map<ActorKey, BlockCell> positions = new LinkedHashMap<>();

        void place(ActorKey actor, BlockCell cell) {
            positions.put(actor, cell);
        }

        void remove(ActorKey actor) {
            positions.remove(actor);
        }

        @Override
        public Optional<BlockCell> cellOf(ActorKey actor, ShipKey ship) {
            return Optional.ofNullable(positions.get(actor));
        }
    }
}
