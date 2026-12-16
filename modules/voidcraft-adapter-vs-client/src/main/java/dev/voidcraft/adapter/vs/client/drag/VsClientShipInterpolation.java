package dev.voidcraft.adapter.vs.client.drag;

import org.valkyrienskies.core.api.bodies.properties.BodyTransform;
import org.valkyrienskies.core.api.ships.ClientShipTransformProvider;
import org.valkyrienskies.core.api.ships.properties.ShipTransform;
import org.valkyrienskies.mod.api.ValkyrienSkies;

/** Keeps the client hull at the new pose when the server teleports it. */
public final class VsClientShipInterpolation {

    private static final double JUMP_DISTANCE_SQUARED =
            VsClientDragGuard.TELEPORT_METRES * VsClientDragGuard.TELEPORT_METRES;
    private static final ClientShipTransformProvider PROVIDER = new ClientShipTransformProvider() {
        @Override
        public BodyTransform provideNextTransform(ShipTransform previous, ShipTransform current,
                ShipTransform network) {
            return afterJump(current, network);
        }

        @Override
        public BodyTransform provideNextRenderTransform(ShipTransform previous, ShipTransform current,
                double partialTick) {
            return afterJump(previous, current);
        }
    };

    private VsClientShipInterpolation() {
    }

    /** Install the fallback when a newly tracked ship has no transform provider. */
    public static void register() {
        ValkyrienSkies.api().getShipLoadEventClient().on(event -> {
            var ship = event.getShip();
            if (ship.getTransformProvider() == null) {
                ship.setTransformProvider(PROVIDER);
            }
        });
    }

    private static BodyTransform afterJump(ShipTransform before, ShipTransform after) {
        // A null result keeps VS's ordinary tick and render interpolation.
        return before.getPosition().distanceSquared(after.getPosition()) > JUMP_DISTANCE_SQUARED ? after : null;
    }
}
