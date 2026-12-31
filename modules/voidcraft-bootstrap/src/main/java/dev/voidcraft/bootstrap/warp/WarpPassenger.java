package dev.voidcraft.bootstrap.warp;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import java.util.Optional;

/** The server's seat and accepted deck pose at the instant the warp reads a player. */
record WarpPassenger(boolean alive, Optional<ShipKey> seat, Optional<ShipKey> held, Optional<ModelPoint> feet) {

    ModelPoint local(ShipKey ship, ShipFrame frame, WorldPoint at, double eyeHeight) {
        if (seat.isEmpty() && held.filter(ship::equals).isPresent() && feet.isPresent()) {
            return feet.orElseThrow();
        }
        return WarpRuntime.logoutFeet(frame, at, eyeHeight);
    }

    Optional<ShipKey> owner() {
        return seat.or(() -> held);
    }

    boolean aboard(ShipKey ship, BlockRegion extent, ModelPoint local) {
        return alive && owner().map(ship::equals).orElseGet(() -> WarpRuntime.inBubble(extent, local));
    }

    WarpPassenger supportedBy(Optional<ShipKey> carrier) {
        if (owner().isPresent() || carrier.isEmpty()) {
            return this;
        }
        return new WarpPassenger(alive, seat, carrier, Optional.empty());
    }

    boolean deathOnDeck(ShipKey ship) {
        return !alive && owner().filter(ship::equals).isPresent();
    }

    boolean dismount() {
        return seat.isEmpty();
    }

    static boolean carryVehicle(boolean saved, boolean carryingRider) {
        // Vanilla omits vehicles with player passengers from ordinary chunk saves.
        return saved || carryingRider;
    }
}
