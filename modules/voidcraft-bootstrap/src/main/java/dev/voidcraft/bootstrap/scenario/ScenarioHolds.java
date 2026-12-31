package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.bootstrap.engine.ShipMoves;
import dev.voidcraft.model.collision.ContactAuthorization.Cause;
import dev.voidcraft.model.hull.HoldOwner;
import dev.voidcraft.model.ship.ShipKey;
import java.util.function.BiConsumer;

/** Apply a scenario hold on the server thread. Only a real release lets her settle onto a support. */
public final class ScenarioHolds {

    private ScenarioHolds() {
    }

    /** @return whether the engine could apply this request */
    public static boolean set(ShipMoves engine, ShipKey ship, HoldOwner owner, boolean still,
            BiConsumer<ShipKey, Cause> supported) {
        boolean releasing = !still && engine.heldStill(ship);
        boolean applied = engine.holdStill(ship, owner, still);
        if (applied && releasing && !engine.heldStill(ship)) {
            supported.accept(ship, owner == HoldOwner.DRYDOCK ? Cause.DRYDOCK : Cause.SPAWN_PAD);
        }
        return applied;
    }
}
