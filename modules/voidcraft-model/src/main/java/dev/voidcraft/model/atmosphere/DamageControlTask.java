package dev.voidcraft.model.atmosphere;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.space.BlockCell;
import java.util.Objects;
import java.util.Optional;

/** A bounded, localized task hook derived from authoritative decompression outcomes. */
public record DamageControlTask(
        DamageControlTaskKind kind,
        BlockCell cell,
        Optional<ConnectionId> connection,
        Optional<ComponentKey> component,
        double severity) {

    public DamageControlTask {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(cell, "cell");
        Objects.requireNonNull(connection, "connection");
        Objects.requireNonNull(component, "component");
        if (!Double.isFinite(severity) || severity < 0.0 || severity > 1.0) {
            throw new IllegalArgumentException("task severity must be in [0, 1], got " + severity);
        }
    }
}
