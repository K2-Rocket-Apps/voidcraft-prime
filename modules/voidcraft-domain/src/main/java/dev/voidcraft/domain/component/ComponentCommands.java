package dev.voidcraft.domain.component;

import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentExtension;
import dev.voidcraft.model.component.ComponentFault;
import dev.voidcraft.model.component.ComponentFaultCode;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentResult;
import dev.voidcraft.model.component.ComponentRevision;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;
import java.util.Optional;

/**
 * The command pipeline in front of {@link ComponentRegistry}.
 *
 * <p>Every mutation names a {@link ComponentCommandOrigin}. A CLIENT origin is refused with
 * {@link ComponentFaultCode#UNAUTHORIZED_ORIGIN} and never reaches the registry, even when the
 * caller presents a real {@link ComponentKey}. Fixture code and tests that already sit on the
 * game thread may still call the registry directly.
 */
public final class ComponentCommands {

    private final ComponentRegistry registry;
    private final ComponentCommandAuthority authority;

    /**
     * @param registry the authoritative live set
     */
    public ComponentCommands(ComponentRegistry registry) {
        this(registry, new ComponentCommandAuthority());
    }

    /**
     * @param registry the authoritative live set
     * @param authority the origin gate
     */
    public ComponentCommands(ComponentRegistry registry, ComponentCommandAuthority authority) {
        this.registry = Objects.requireNonNull(registry, "registry");
        this.authority = Objects.requireNonNull(authority, "authority");
    }

    /**
     * Registers a component if {@code origin} is allowed to mutate.
     *
     * @param origin where the command came from
     * @param ship the owning ship
     * @param typeId the catalog type
     * @param placement ship-local placement
     * @param health initial health
     * @param operatingState initial operating state
     * @param extension type-owned extra state
     * @param cause why it is being registered
     * @param tick the committing tick
     * @return the live record, or a named fault
     */
    public ComponentResult<ComponentRecord> register(
            ComponentCommandOrigin origin,
            ShipKey ship,
            ComponentTypeId typeId,
            ComponentPlacement placement,
            ComponentHealth health,
            ComponentOperatingState operatingState,
            Optional<ComponentExtension> extension,
            ComponentCause cause,
            TickStamp tick) {
        Optional<ComponentFault> refusal = refusal(origin);
        if (refusal.isPresent()) {
            return ComponentResult.unavailable(refusal.get());
        }
        return registry.register(
                ship, typeId, placement, health, operatingState, extension, cause, tick);
    }

    /**
     * Registers a component of an explicit class if {@code origin} is allowed to mutate.
     *
     * @param origin where the command came from
     * @param ship the owning ship
     * @param typeId the catalog type
     * @param grade the class (Issue #271)
     * @param placement ship-local placement
     * @param health initial health
     * @param operatingState initial operating state
     * @param extension type-owned extra state
     * @param cause why it is being registered
     * @param tick the committing tick
     * @return the live record, or a named fault
     */
    public ComponentResult<ComponentRecord> registerGraded(
            ComponentCommandOrigin origin,
            ShipKey ship,
            ComponentTypeId typeId,
            ComponentGrade grade,
            ComponentPlacement placement,
            ComponentHealth health,
            ComponentOperatingState operatingState,
            Optional<ComponentExtension> extension,
            ComponentCause cause,
            TickStamp tick) {
        Optional<ComponentFault> refusal = refusal(origin);
        if (refusal.isPresent()) {
            return ComponentResult.unavailable(refusal.get());
        }
        return registry.registerGraded(
                ship, typeId, grade, placement, health, operatingState, extension, cause, tick);
    }

    /**
     * Updates health, operating state, and extension if {@code origin} is allowed to mutate.
     *
     * @param origin where the command came from
     * @param key the component
     * @param ship the ship the caller believes owns it
     * @param expectedRevision the revision last observed
     * @param health the new health
     * @param operatingState the new operating state
     * @param extension the new extension
     * @param cause why it is changing
     * @param tick the committing tick
     * @return the updated record, or a named fault
     */
    public ComponentResult<ComponentRecord> update(
            ComponentCommandOrigin origin,
            ComponentKey key,
            ShipKey ship,
            ComponentRevision expectedRevision,
            ComponentHealth health,
            ComponentOperatingState operatingState,
            Optional<ComponentExtension> extension,
            ComponentCause cause,
            TickStamp tick) {
        Optional<ComponentFault> refusal = refusal(origin, key);
        if (refusal.isPresent()) {
            return ComponentResult.unavailable(refusal.get());
        }
        return registry.update(
                key, ship, expectedRevision, health, operatingState, extension, cause, tick);
    }

    /**
     * Relocates a component if {@code origin} is allowed to mutate.
     *
     * @param origin where the command came from
     * @param key the component
     * @param ship the ship the caller believes owns it
     * @param expectedRevision the revision last observed
     * @param placement the new placement
     * @param cause why it is moving
     * @param tick the committing tick
     * @return the updated record, or a named fault
     */
    public ComponentResult<ComponentRecord> relocate(
            ComponentCommandOrigin origin,
            ComponentKey key,
            ShipKey ship,
            ComponentRevision expectedRevision,
            ComponentPlacement placement,
            ComponentCause cause,
            TickStamp tick) {
        Optional<ComponentFault> refusal = refusal(origin, key);
        if (refusal.isPresent()) {
            return ComponentResult.unavailable(refusal.get());
        }
        return registry.relocate(key, ship, expectedRevision, placement, cause, tick);
    }

    /**
     * Removes a component if {@code origin} is allowed to mutate.
     *
     * @param origin where the command came from
     * @param key the component
     * @param ship the ship the caller believes owns it
     * @param expectedRevision the revision last observed
     * @param cause why it is being removed
     * @param tick the committing tick
     * @return the removed record, or a named fault
     */
    public ComponentResult<ComponentRecord> remove(
            ComponentCommandOrigin origin,
            ComponentKey key,
            ShipKey ship,
            ComponentRevision expectedRevision,
            ComponentCause cause,
            TickStamp tick) {
        Optional<ComponentFault> refusal = refusal(origin, key);
        if (refusal.isPresent()) {
            return ComponentResult.unavailable(refusal.get());
        }
        return registry.remove(key, ship, expectedRevision, cause, tick);
    }

    private Optional<ComponentFault> refusal(ComponentCommandOrigin origin) {
        if (!authority.allowsMutation(origin)) {
            return Optional.of(ComponentFault.of(ComponentFaultCode.UNAUTHORIZED_ORIGIN));
        }
        return Optional.empty();
    }

    private Optional<ComponentFault> refusal(ComponentCommandOrigin origin, ComponentKey key) {
        if (!authority.allowsMutation(origin, key)) {
            return Optional.of(new ComponentFault(
                    ComponentFaultCode.UNAUTHORIZED_ORIGIN, Optional.of(key), Optional.empty()));
        }
        return Optional.empty();
    }
}
