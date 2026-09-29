package dev.voidcraft.model.component;

/**
 * System-specific state owned by a component type, not by the registry.
 *
 * <p>The registry stores this value opaquely and never inspects its fields. A type that needs
 * extra state implements this interface and registers a codec; a type that does not uses an empty
 * optional on the record. That is the extension point Issue #9 requires, and it is why the
 * registry is not an untyped map of blobs.
 */
public interface ComponentExtension {

    /**
     * The type this payload belongs to.
     *
     * @return the type id, never null
     */
    ComponentTypeId typeId();

    /**
     * The schema version of this payload, used by the type's codec to migrate or refuse.
     *
     * @return a positive schema version
     */
    int schemaVersion();

    /**
     * A bounded diagnostic phrase, never a dump of the payload.
     *
     * @return a short summary suitable for inspection
     */
    default String diagnosticSummary() {
        return typeId().toString();
    }

    /**
     * This payload, freshly authored by discovery for a block that replaced a same-class predecessor in the
     * same cell — a rotation — with whatever of the predecessor's state the type keeps across that turn.
     * Discovery re-authors a turned block as a new component, because placement is immutable; what the
     * rule authors wins by default, which is right for state that follows the axis (a main engine's
     * alignment cone), and wrong for state a turn must not erase (a tractor emitter's heat and trip).
     *
     * @param predecessor the displaced component's payload, of the same type
     * @return the payload to register; this one unless the type overrides it
     */
    default ComponentExtension reauthoredFrom(ComponentExtension predecessor) {
        return this;
    }
}
