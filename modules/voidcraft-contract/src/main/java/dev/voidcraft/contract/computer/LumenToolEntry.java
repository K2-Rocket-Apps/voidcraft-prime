package dev.voidcraft.contract.computer;

import dev.voidcraft.model.computer.LumenToolKind;
import java.util.Objects;

/**
 * One tool in the catalog the server offers a caller now (ADR-0136 D5).
 *
 * @param name the tool's name
 * @param description what it does, for a model
 * @param kind whether it reads or acts
 * @param available whether this caller may use it from where they are now
 * @param unavailableReason why not, when not; empty when available
 * @param parametersJson the JSON schema of its arguments
 */
public record LumenToolEntry(String name, String description, LumenToolKind kind, boolean available,
        String unavailableReason, String parametersJson) {

    public LumenToolEntry {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(description, "description");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(unavailableReason, "unavailableReason");
        Objects.requireNonNull(parametersJson, "parametersJson");
        if (available != unavailableReason.isEmpty()) {
            throw new IllegalArgumentException("an unavailable tool names its reason, and only then");
        }
    }
}
