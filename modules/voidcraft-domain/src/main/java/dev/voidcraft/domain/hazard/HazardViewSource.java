package dev.voidcraft.domain.hazard;

import dev.voidcraft.model.hazard.HazardShipView;
import dev.voidcraft.model.ship.ShipKey;
import java.util.Optional;

/** Narrow read surface for server-derived hazard presentation and diagnostics. */
public interface HazardViewSource {

    Optional<HazardShipView> last(ShipKey ship);
}
