package dev.voidcraft.domain.atmosphere;

import dev.voidcraft.model.atmosphere.DecompressionShipView;
import dev.voidcraft.model.ship.ShipKey;
import java.util.Optional;

/** Narrow read surface for replication, bridge alerts, and diagnostics. */
public interface DecompressionViewSource {

    Optional<DecompressionShipView> last(ShipKey ship);
}
