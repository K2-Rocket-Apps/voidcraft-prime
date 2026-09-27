package dev.voidcraft.application.devcommand;

import dev.voidcraft.model.space.BlockCell;
import java.util.Objects;
import java.util.Optional;

/** One deterministic finding, optionally anchored to a ship-local cell. */
public record ShipLintFinding(
        ShipLintSeverity severity, String code, String message, Optional<BlockCell> cell) {

    public ShipLintFinding {
        Objects.requireNonNull(severity, "severity");
        Objects.requireNonNull(code, "code");
        Objects.requireNonNull(message, "message");
        Objects.requireNonNull(cell, "cell");
        if (!code.matches("[a-z0-9][a-z0-9._-]*")) {
            throw new IllegalArgumentException("invalid lint code: " + code);
        }
        if (message.isBlank()) {
            throw new IllegalArgumentException("lint message must not be blank");
        }
    }

    /** Human report line, with an explicit ship-local coordinate when available. */
    public String humanLine() {
        return "[" + severity + "] " + code + ": " + message
                + cell.map(c -> " at ship-local (" + c.x() + "," + c.y() + "," + c.z() + ")")
                        .orElse("");
    }
}
