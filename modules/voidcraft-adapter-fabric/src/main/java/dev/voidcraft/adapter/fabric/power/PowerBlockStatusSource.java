package dev.voidcraft.adapter.fabric.power;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import java.util.Optional;

/**
 * The read-only status callback {@code voidcraft-bootstrap} supplies at server start, for the one
 * placed power block whose presentation is not fixed at placement: the breaker.
 *
 * <p>This module may depend only on {@code voidcraft-model}, {@code voidcraft-contract}, and
 * {@code voidcraft-application} (ADR-0002 Decision D1): it cannot call a {@code voidcraft-domain}
 * component registry directly. Reading status is therefore a callback the composition root
 * implements, the same shape {@link dev.voidcraft.adapter.fabric.bridge.BridgeStatusSource} uses
 * for bridge consoles, applied here to one power block instead.
 */
public interface PowerBlockStatusSource {

    /**
     * Whether the breaker component at a ship-local cell currently allows flow.
     *
     * <p>This is presentation only — nothing reads a block's own state back as an input. The
     * authoritative value is {@code PowerLinkExtension.closed()}, mutated only through
     * {@code PowerNetworkSystem.setBreaker}; this is how a placed breaker's blockstate stays a
     * projection of that committed value instead of a second source of truth.
     *
     * @param ship the ship
     * @param cell the ship-local cell the breaker block occupies
     * @return the committed switch position, empty when no breaker component is discovered there
     */
    Optional<Boolean> breakerClosed(ShipKey ship, BlockCell cell);
}
