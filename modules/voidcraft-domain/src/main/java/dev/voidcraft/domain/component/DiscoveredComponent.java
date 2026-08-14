package dev.voidcraft.domain.component;

import dev.voidcraft.model.component.ComponentExtension;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentTypeId;
import java.util.Objects;
import java.util.Optional;

/** The complete registry input produced by one physical-block discovery rule. */
public record DiscoveredComponent(
        ComponentTypeId typeId,
        ComponentPlacement placement,
        ComponentHealth health,
        ComponentOperatingState operatingState,
        Optional<ComponentExtension> extension) {

    public DiscoveredComponent {
        Objects.requireNonNull(typeId, "typeId");
        Objects.requireNonNull(placement, "placement");
        Objects.requireNonNull(health, "health");
        Objects.requireNonNull(operatingState, "operatingState");
        Objects.requireNonNull(extension, "extension");
    }
}
