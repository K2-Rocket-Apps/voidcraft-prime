package dev.voidcraft.domain.transit;

import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.component.ComponentTypeDescriptor;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.CapabilityId;
import dev.voidcraft.model.component.ComponentTypeId;
import java.util.Objects;
import java.util.Set;

/**
 * The turbolift pad (Issue #281, ADR-0075): one placed block a crew member stands on and rides to
 * any other pad of the same ship.
 *
 * <p>A pad is a component so that it has what every other part of a ship has: a stable key a
 * destination list can name, integrity that damage takes away, and discovery that notices it being
 * placed or broken without anyone scanning for it. It draws no power; see ADR-0075 for why.
 */
public final class TurboliftTypes {

    /** The component one placed pad authors. */
    public static final ComponentTypeId TURBOLIFT = new ComponentTypeId("voidcraft", "transit/turbolift");

    /** Capability the per-ship stop list is read through, so no pad is ever found by scanning. */
    public static final CapabilityId TURBOLIFT_CAPABILITY = new CapabilityId("voidcraft", "transit/turbolift");

    /** The block that authors a pad. */
    public static final BlockTypeId TURBOLIFT_BLOCK = new BlockTypeId("voidcraft", "turbolift");

    private TurboliftTypes() {
    }

    /** @return the pad's descriptor, with no private extension payload */
    public static ComponentTypeDescriptor descriptor() {
        return ComponentTypeDescriptor.withoutExtension(TURBOLIFT, Set.of(TURBOLIFT_CAPABILITY));
    }

    /**
     * Adds the pad descriptor to a shared catalog.
     *
     * @param catalog component catalog owned by the composition root
     */
    public static void registerInto(ComponentTypeCatalog catalog) {
        Objects.requireNonNull(catalog, "catalog").register(descriptor());
    }
}
