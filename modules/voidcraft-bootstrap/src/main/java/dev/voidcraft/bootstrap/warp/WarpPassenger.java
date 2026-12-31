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
        return frame.toModel(at);
    }

    boolean aboard(ShipKey ship, BlockRegion extent, ModelPoint local) {
        return WarpRuntime.inBubble(extent, local);
    }

    boolean dismount() {
        return false;
    }

    static boolean carryVehicle(boolean saved, boolean carryingRider) {
        return saved;
    }
}
