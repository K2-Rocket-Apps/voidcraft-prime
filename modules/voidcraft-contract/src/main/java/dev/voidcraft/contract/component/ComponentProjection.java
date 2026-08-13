package dev.voidcraft.contract.component;

import dev.voidcraft.model.component.CapabilityId;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.space.BlockCell;
import java.util.Objects;
import java.util.Set;

/**
 * What one entitled observer may see of one component.
 *
 * <p>Extension payloads are never included. Health, type, placement, and capabilities are core
 * state for owners and allies. Unauthorized observers receive no projection at all — not a
 * redacted row that still names the component.
 *
 * @param token the opaque identifier for this observer
 * @param typeId the component type
 * @param capabilities the type's capabilities
 * @param cell the ship-local cell
 * @param health remaining and maximum integrity
 * @param operatingState operating state
 */
public record ComponentProjection(
        ComponentToken token,
        ComponentTypeId typeId,
        Set<CapabilityId> capabilities,
        BlockCell cell,
        ComponentHealth health,
        ComponentOperatingState operatingState) {

    public ComponentProjection {
        Objects.requireNonNull(token, "token");
        Objects.requireNonNull(typeId, "typeId");
        Objects.requireNonNull(capabilities, "capabilities");
        capabilities = Set.copyOf(capabilities);
        Objects.requireNonNull(cell, "cell");
        Objects.requireNonNull(health, "health");
        Objects.requireNonNull(operatingState, "operatingState");
    }
}
