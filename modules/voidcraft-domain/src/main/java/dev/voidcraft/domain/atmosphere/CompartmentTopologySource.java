package dev.voidcraft.domain.atmosphere;

import dev.voidcraft.model.atmosphere.CompartmentPublishedView;
import dev.voidcraft.model.ship.ShipKey;
import java.util.Optional;

/**
 * The single read Issue #29's gas simulation needs from Issue #28's topology.
 *
 * <p>{@link CompartmentTopologySystem} is the production implementation and this is the whole of
 * what atmosphere asks of it: never the live mirror, never the scheduler, never a member walk. The
 * narrowness is the point — it is the compiler's copy of ADR-0032 D6's rule that later phases read
 * the cached view and nothing else, and it means a gas test can state the compartment graph it
 * means instead of arranging block edits that happen to produce one.
 */
public interface CompartmentTopologySource {

    /**
     * The cached view for one ship.
     *
     * @param ship the ship
     * @return the published view, or empty when the ship has no topology at all
     */
    Optional<CompartmentPublishedView> published(ShipKey ship);
}
