package dev.voidcraft.domain.component.fixture;

import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.component.ComponentTypeDescriptor;
import dev.voidcraft.model.component.CapabilityId;
import dev.voidcraft.model.component.ComponentTypeId;
import java.util.Set;

/**
 * The non-gameplay fixture types Issue #9 uses to prove the registry, indexes, persistence, and
 * extension point.
 *
 * <p>{@code voidcraft:test/probe} carries a {@link ProbeExtension} and declares both inspectable
 * and locatable. {@code voidcraft:test/marker} has no extension and declares only locatable, so a
 * capability query can return one type and not the other.
 */
public final class ProbeTypes {

    /** A probe that carries a typed integer reading. */
    public static final ComponentTypeId PROBE = ProbeExtension.TYPE;

    /** A marker with no extra state. */
    public static final ComponentTypeId MARKER = new ComponentTypeId("voidcraft", "test/marker");

    /** Declared by probes only. */
    public static final CapabilityId INSPECTABLE = new CapabilityId("voidcraft", "test/inspectable");

    /** Declared by probes and markers. */
    public static final CapabilityId LOCATABLE = new CapabilityId("voidcraft", "test/locatable");

    private ProbeTypes() {
    }

    /**
     * The probe type: required extension, inspectable and locatable.
     *
     * @return the descriptor
     */
    public static ComponentTypeDescriptor probeDescriptor() {
        return ComponentTypeDescriptor.withRequiredExtension(
                PROBE, Set.of(INSPECTABLE, LOCATABLE), new ProbeExtensionCodec());
    }

    /**
     * The marker type: no extension, locatable only.
     *
     * @return the descriptor
     */
    public static ComponentTypeDescriptor markerDescriptor() {
        return ComponentTypeDescriptor.withoutExtension(MARKER, Set.of(LOCATABLE));
    }

    /**
     * A catalog containing both fixture types and nothing else.
     *
     * @return a new catalog
     */
    public static ComponentTypeCatalog catalog() {
        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        catalog.register(probeDescriptor());
        catalog.register(markerDescriptor());
        return catalog;
    }
}
