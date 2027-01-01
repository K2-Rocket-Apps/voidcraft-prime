package dev.voidcraft.bootstrap.engine;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.ModelPoint;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;
import net.minecraft.server.level.ServerPlayer;

/** The one authority for a player's position on a moving deck. Accessed on the server thread. */
public interface CrewHold {

    Optional<ShipKey> shipHolding(ServerPlayer player);

    Optional<ModelPoint> feetAboard(ServerPlayer player);

    String lastReason(ServerPlayer player);

    /** Seat, lift and transporter arrivals carry the exact local point to the support authority. */
    void putAboard(ServerPlayer player, ShipKey ship, ModelPoint feet);

    /** Life support needs a settled hold, which can differ from the last hold announced to the client. */
    boolean holds(ServerPlayer player);

    /** Refuse a mismatched build before it can start two authorities for the same player. */
    static CrewHold select(boolean own, Optional<CrewHold> support, Supplier<CrewHold> gravity) {
        if (own != support.isPresent()) {
            throw new IllegalStateException("Ship support does not match the installed engine");
        }
        return Objects.requireNonNull(support.orElseGet(gravity));
    }
}
