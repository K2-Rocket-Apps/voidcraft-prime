package dev.voidcraft.domain.component;

import dev.voidcraft.model.component.ComponentTypeId;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * The authoritative set of component types this process knows how to construct and persist.
 *
 * <p>Empty at construction. Gameplay types arrive with the issue that implements them; Issue #9
 * registers only the non-gameplay fixture types in tests and the fake adapter. Registering a
 * duplicate type id is a caller defect and is thrown rather than overwritten, so a later subsystem
 * cannot silently replace another type's schema.
 *
 * <p>The live catalog is not thread-safe. ADR-0002 confines registration to the game thread;
 * {@link #frozenCopy()} owns the schema set for background persistence without consulting that live map.
 */
public final class ComponentTypeCatalog {

    private final Map<ComponentTypeId, ComponentTypeDescriptor> byType;

    public ComponentTypeCatalog() { byType = new LinkedHashMap<>(); }

    private ComponentTypeCatalog(Map<ComponentTypeId, ComponentTypeDescriptor> byType) { this.byType = byType; }

    /**
     * Capture the registered immutable descriptors on the game thread before handing a codec to a worker.
     * Later registration cannot change the captured schema set. Extension codecs must remain stateless.
     */
    public ComponentTypeCatalog frozenCopy() { return new ComponentTypeCatalog(Map.copyOf(byType)); }

    /**
     * Adds a type. Refuses a second descriptor for the same id.
     *
     * @param descriptor the type to add
     */
    public void register(ComponentTypeDescriptor descriptor) {
        Objects.requireNonNull(descriptor, "descriptor");
        ComponentTypeDescriptor previous = byType.putIfAbsent(descriptor.typeId(), descriptor);
        if (previous != null) {
            throw new IllegalArgumentException("duplicate component type " + descriptor.typeId());
        }
    }

    /**
     * The descriptor for a type, if this catalog has one.
     *
     * @param typeId the type
     * @return the descriptor or empty
     */
    public Optional<ComponentTypeDescriptor> find(ComponentTypeId typeId) {
        Objects.requireNonNull(typeId, "typeId");
        return Optional.ofNullable(byType.get(typeId));
    }

    /**
     * Whether this catalog can construct and persist the type.
     *
     * @param typeId the type
     * @return true when a descriptor is registered
     */
    public boolean contains(ComponentTypeId typeId) {
        Objects.requireNonNull(typeId, "typeId");
        return byType.containsKey(typeId);
    }
}
