package dev.voidcraft.domain.power;

import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.component.ComponentTypeDescriptor;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.CapabilityId;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.power.PowerNodeRole;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * The connection-capable power component types Issue #15 registers.
 *
 * <p>Five types, one capability: every power node — conduit, breaker, generator, storage, or
 * consumer — is found by the same {@link #POWER_CONNECTABLE} capability query and mapped onto the
 * ADR-0012 graph by the same adjacency rule. What separates the roles is data: the
 * {@link PowerLinkExtension} payload and the {@link PowerNodeRole} the type maps to, not a second
 * discovery path. Declared capacities are watts of generation or demand, or watt-ticks of
 * storage; Issue #16 allocates those watts. Heat remains Issue #17.
 *
 * <p>All five types require their extension: a conduit without a link rating cannot form a
 * capacity-bearing edge, and {@code extensionRequired} makes the registry refuse the registration
 * rather than let a rating-less link conduct an undefined amount.
 */
public final class PowerTypes {

    /** A conducting path segment. */
    public static final ComponentTypeId CONDUIT = new ComponentTypeId("voidcraft", "power/conduit");

    /** A switch whose incident links open and close together. */
    public static final ComponentTypeId BREAKER = new ComponentTypeId("voidcraft", "power/breaker");

    /** Declared generation capacity; Issue #16 allocates real output. */
    public static final ComponentTypeId GENERATOR =
            new ComponentTypeId("voidcraft", "power/generator");

    /** Declared storage capacity; Issue #16 charges and discharges it. */
    public static final ComponentTypeId STORAGE = new ComponentTypeId("voidcraft", "power/storage");

    /** Declared consumer demand; Issue #16 may shed this load. */
    public static final ComponentTypeId CONSUMER =
            new ComponentTypeId("voidcraft", "power/consumer");

    /** Declared by every power node type; the topology system's capability query. */
    public static final CapabilityId POWER_CONNECTABLE =
            new CapabilityId("voidcraft", "power/connectable");

    /** The block that authors a conduit component. */
    public static final BlockTypeId CONDUIT_BLOCK = new BlockTypeId("voidcraft", "power_conduit");

    /** A visible, temporary, low-capacity conduit authored by the repair system. */
    public static final BlockTypeId EMERGENCY_CABLE_BLOCK = new BlockTypeId("voidcraft", "emergency_cable");

    /** The block that authors a breaker component. */
    public static final BlockTypeId BREAKER_BLOCK = new BlockTypeId("voidcraft", "power_breaker");

    /** The block that authors a generator component. */
    public static final BlockTypeId GENERATOR_BLOCK =
            new BlockTypeId("voidcraft", "power_generator");

    /** The block that authors a storage component. */
    public static final BlockTypeId STORAGE_BLOCK = new BlockTypeId("voidcraft", "power_storage");

    /** The block that authors a consumer component. */
    public static final BlockTypeId CONSUMER_BLOCK = new BlockTypeId("voidcraft", "power_consumer");

    /**
     * A large, warp-core-profile generator.
     *
     * <p>Issue #17 (ADR-0017 D1) never registered a distinct reactor component type: every {@link
     * #GENERATOR} node is a reactor, and {@code ReactorTuning.profileFor} selects the warp-core
     * profile purely from declared capacity. This block authors the same {@link #GENERATOR} type
     * {@link #GENERATOR_BLOCK} does, at a higher default capacity — the same relationship {@link
     * #EMERGENCY_CABLE_BLOCK} already has to {@link #CONDUIT_BLOCK}, a second block for the same
     * component type at a different rating.
     */
    public static final BlockTypeId REACTOR_CORE_BLOCK = new BlockTypeId("voidcraft", "reactor_core");

    /**
     * The classes a reactor core and a storage block are built in (Issue #271): all three, and so
     * the classes the generator and storage component types admit. Conduits, breakers, consumers
     * and the auxiliary generator block stay standard only.
     */
    public static final Set<ComponentGrade> GRADED_BLOCK_GRADES = ComponentGrade.all();

    /**
     * The classes the power trunk (conduit) is built in (ADR-0174 D7): the plain conduit and the two heavy trunks
     * a supercapital or strategic plant needs. No light or capital trunk exists; nothing needs one.
     */
    public static final Set<ComponentGrade> TRUNK_GRADES = java.util.Collections.unmodifiableSet(
            java.util.EnumSet.of(ComponentGrade.STANDARD, ComponentGrade.SUPERCAPITAL, ComponentGrade.STRATEGIC));

    /** The supercapital trunk's block, {@code voidcraft:power_conduit_supercapital}. */
    public static final BlockTypeId CONDUIT_SUPERCAPITAL_BLOCK =
            dev.voidcraft.domain.component.GradedBlocks.variant(CONDUIT_BLOCK, ComponentGrade.SUPERCAPITAL);

    /** The strategic trunk's block, {@code voidcraft:power_conduit_strategic}. */
    public static final BlockTypeId CONDUIT_STRATEGIC_BLOCK =
            dev.voidcraft.domain.component.GradedBlocks.variant(CONDUIT_BLOCK, ComponentGrade.STRATEGIC);

    private static final Map<ComponentTypeId, PowerNodeRole> ROLES = Map.of(
            CONDUIT, PowerNodeRole.CONDUIT,
            BREAKER, PowerNodeRole.BREAKER,
            GENERATOR, PowerNodeRole.GENERATOR,
            STORAGE, PowerNodeRole.STORAGE,
            CONSUMER, PowerNodeRole.CONSUMER);

    private PowerTypes() {
    }

    /**
     * The graph role a power component type maps onto.
     *
     * @param typeId the component type
     * @return the role, or empty when the type is not a power node type
     */
    public static Optional<PowerNodeRole> roleOf(ComponentTypeId typeId) {
        return Optional.ofNullable(ROLES.get(typeId));
    }

    /**
     * Whether a component type participates in the power graph.
     *
     * @param typeId the component type
     * @return true for the five power node types
     */
    public static boolean isPowerType(ComponentTypeId typeId) {
        return ROLES.containsKey(typeId);
    }

    /**
     * The descriptor for one power node type: required extension, locatable by capability query.
     *
     * @param typeId one of the five power node types
     * @return the descriptor
     */
    public static ComponentTypeDescriptor descriptor(ComponentTypeId typeId) {
        if (!ROLES.containsKey(typeId)) {
            throw new IllegalArgumentException(typeId + " is not a power node type");
        }
        ComponentTypeDescriptor descriptor = ComponentTypeDescriptor.withRequiredExtension(
                typeId, Set.of(POWER_CONNECTABLE), new PowerLinkExtensionCodec(typeId));
        if (CONDUIT.equals(typeId)) {
            return descriptor.withSupportedGrades(TRUNK_GRADES);
        }
        return GENERATOR.equals(typeId) || STORAGE.equals(typeId)
                ? descriptor.withSupportedGrades(GRADED_BLOCK_GRADES)
                : descriptor;
    }

    /**
     * A catalog containing all five power node types.
     *
     * @return a new catalog
     */
    public static ComponentTypeCatalog catalog() {
        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        registerInto(catalog);
        return catalog;
    }

    /**
     * Registers all five power node types into an existing catalog.
     *
     * @param catalog the catalog to extend
     */
    public static void registerInto(ComponentTypeCatalog catalog) {
        catalog.register(descriptor(CONDUIT));
        catalog.register(descriptor(BREAKER));
        catalog.register(descriptor(GENERATOR));
        catalog.register(descriptor(STORAGE));
        catalog.register(descriptor(CONSUMER));
    }
}
