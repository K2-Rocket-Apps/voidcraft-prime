package dev.voidcraft.domain.hangar;

import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.component.ComponentTypeDescriptor;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.CapabilityId;
import dev.voidcraft.model.component.ComponentTypeId;
import java.util.Objects;
import java.util.Set;

/**
 * The hangar console (ADR-0076): the placed block a crew member uses to launch, board and recover
 * the craft of the hangar bay beside it.
 *
 * <p>A console is a component for the reasons a turbolift pad is (ADR-0075 D1): a stable key, an
 * integrity that damage takes away, and discovery that notices it placed or broken without anybody
 * scanning for it. The bay a console serves is not part of the component: bays are registered by
 * the scenario that built the carrier, and a console serves the registered bay nearest it. It draws
 * no power, for the turbolift's reason: it is how a crew gets off a ship that has lost it.
 */
public final class HangarConsoleTypes {

    /** The component one placed console authors. */
    public static final ComponentTypeId CONSOLE = new ComponentTypeId("voidcraft", "hangar/console");

    /** The capability a console is found through, by cell, so nothing scans for one. */
    public static final CapabilityId CONSOLE_CAPABILITY = new CapabilityId("voidcraft", "hangar/console");

    /** The block that authors a console. */
    public static final BlockTypeId CONSOLE_BLOCK = new BlockTypeId("voidcraft", "hangar_console");

    private HangarConsoleTypes() {
    }

    /** @return the console's descriptor, with no private extension payload */
    public static ComponentTypeDescriptor descriptor() {
        return ComponentTypeDescriptor.withoutExtension(CONSOLE, Set.of(CONSOLE_CAPABILITY));
    }

    /**
     * Adds the console descriptor to a shared catalog.
     *
     * @param catalog component catalog owned by the composition root
     */
    public static void registerInto(ComponentTypeCatalog catalog) {
        Objects.requireNonNull(catalog, "catalog").register(descriptor());
    }
}
