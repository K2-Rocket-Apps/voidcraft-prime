package dev.voidcraft.domain.component;

import dev.voidcraft.model.component.ComponentExtension;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentTypeId;
import java.util.Objects;
import java.util.Optional;

/**
 * The complete registry input produced by one physical-block discovery rule.
 *
 * @param typeId the type the block authors
 * @param placement the sampled cell and the forward axis the rule derived for it
 * @param health the health a freshly placed component of this grade starts with
 * @param operatingState the initial operating state
 * @param extension type-owned extra state
 * @param grade the class the placed block names (Issue #271); a rule that predates classes
 *     authors {@link ComponentGrade#STANDARD}
 */
public record DiscoveredComponent(
        ComponentTypeId typeId,
        ComponentPlacement placement,
        ComponentHealth health,
        ComponentOperatingState operatingState,
        Optional<ComponentExtension> extension,
        ComponentGrade grade) {

    public DiscoveredComponent {
        Objects.requireNonNull(typeId, "typeId");
        Objects.requireNonNull(placement, "placement");
        Objects.requireNonNull(health, "health");
        Objects.requireNonNull(operatingState, "operatingState");
        Objects.requireNonNull(extension, "extension");
        Objects.requireNonNull(grade, "grade");
    }

    /**
     * A {@link ComponentGrade#STANDARD} discovery, the only kind there was before Issue #271.
     *
     * @param typeId the type the block authors
     * @param placement the sampled cell and forward axis
     * @param health the initial health
     * @param operatingState the initial operating state
     * @param extension type-owned extra state
     */
    public DiscoveredComponent(
            ComponentTypeId typeId,
            ComponentPlacement placement,
            ComponentHealth health,
            ComponentOperatingState operatingState,
            Optional<ComponentExtension> extension) {
        this(typeId, placement, health, operatingState, extension, ComponentGrade.STANDARD);
    }
}
