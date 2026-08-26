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
        double severity,
        DamageControlTaskContext context) {

    public DamageControlTask {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(cell, "cell");
        Objects.requireNonNull(connection, "connection");
        Objects.requireNonNull(component, "component");
        Objects.requireNonNull(context, "context");
        if (!Double.isFinite(severity) || severity < 0.0 || severity > 1.0) {
            throw new IllegalArgumentException("task severity must be in [0, 1], got " + severity);
        }
    }

    /** Compatibility constructor for existing task sources with no additional context. */
    public DamageControlTask(
            DamageControlTaskKind kind,
            BlockCell cell,
            Optional<ConnectionId> connection,
            Optional<ComponentKey> component,
            double severity) {
        this(kind, cell, connection, component, severity, DamageControlTaskContext.unspecified());
    }
}
