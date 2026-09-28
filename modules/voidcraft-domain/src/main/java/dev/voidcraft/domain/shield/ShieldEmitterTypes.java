package dev.voidcraft.domain.shield;

import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.component.ComponentTypeDescriptor;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.CapabilityId;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentTypeId;
import java.util.Set;

/**
 * The shield-emitter component type Issue #20 registers so a region can name physical emitters
 * through {@link dev.voidcraft.model.component.ComponentKey}.
 *
 * <p>The type has no extension payload. Association lives on the shield bank, not on the
 * component, so an emitter's ship-local placement can move without rewriting region state.
 */
public final class ShieldEmitterTypes {

    /** Physical shield emitter. */
    public static final ComponentTypeId EMITTER = new ComponentTypeId("voidcraft", "shield/emitter");

    /** Declared by shield emitters. */
    public static final CapabilityId SHIELD_EMITTER = new CapabilityId("voidcraft", "shield/emitter");

    /**
     * The block a placed shield emitter is.
     *
     * <p>{@code voidcraft:shield_emitter} rather than a new id: {@code ProductionMaterialCatalog}
     * has priced a {@code voidcraft:shield_emitter} as a ship system since Issue #24, and Issue
     * #131 reuses that id rather than minting a parallel one beside it.
     */
    public static final BlockTypeId EMITTER_BLOCK = new BlockTypeId("voidcraft", "shield_emitter");

    /**
     * The classes an emitter is built in (Issue #271): all three. Its class is its weight in the
     * region it supports — {@code ShieldEmitterSupport.weightPermille}.
     */
    public static final Set<ComponentGrade> GRADES = ComponentGrade.all();

    private ShieldEmitterTypes() {
    }

    /**
     * The emitter descriptor: no extension, locatable by capability query.
     *
     * @return the descriptor
     */
    public static ComponentTypeDescriptor emitterDescriptor() {
        return ComponentTypeDescriptor.withoutExtension(EMITTER, Set.of(SHIELD_EMITTER)).withSupportedGrades(GRADES);
    }

    /**
     * A catalog containing the emitter type.
     *
     * @return a new catalog
     */
    public static ComponentTypeCatalog catalog() {
        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        catalog.register(emitterDescriptor());
        return catalog;
    }
}
