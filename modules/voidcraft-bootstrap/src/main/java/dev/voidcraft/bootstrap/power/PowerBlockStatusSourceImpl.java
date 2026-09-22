package dev.voidcraft.bootstrap.power;

import dev.voidcraft.adapter.fabric.power.PowerBlockStatusSource;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.power.PowerLinkExtension;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentResult;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * The composition root's {@link PowerBlockStatusSource}: reads a breaker component's already
 * committed {@link PowerLinkExtension#closed()} exactly as {@code inspect component} and the
 * discovery reconciler do (a bounded single-cell {@link ComponentRegistry#inRegion} query),
 * rather than decoding anything new. This class exists only here for the same reason {@code
 * BridgeStatusSourceImpl} does: only {@code voidcraft-bootstrap} is allowed to see both the
 * domain registry and the transport module that needs it read (ADR-0002 Decision D1).
 */
public final class PowerBlockStatusSourceImpl implements PowerBlockStatusSource {

    private final ComponentRegistry components;

    /**
     * @param components the component registry
     */
    public PowerBlockStatusSourceImpl(ComponentRegistry components) {
        this.components = Objects.requireNonNull(components, "components");
    }

    @Override
    public Optional<Boolean> breakerClosed(ShipKey ship, BlockCell cell) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(cell, "cell");
        ComponentResult<List<ComponentRecord>> at = components.inRegion(ship, BlockRegion.of(cell));
        if (!at.isAvailable()) {
            return Optional.empty();
        }
        for (ComponentRecord record : at.orElseThrow()) {
            if (record.typeId().equals(PowerTypes.BREAKER) && record.extension().isPresent()) {
                return Optional.of(((PowerLinkExtension) record.extension().orElseThrow()).closed());
            }
        }
        return Optional.empty();
    }
}
