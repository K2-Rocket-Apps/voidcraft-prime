package dev.voidcraft.domain.warp;

import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.component.ComponentTypeDescriptor;
import dev.voidcraft.domain.component.DiscoveredComponent;
import dev.voidcraft.domain.component.GradedBlocks;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.CapabilityId;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.topology.InvalidationTopic;
import dev.voidcraft.model.warp.Warp;
import java.util.Collection;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * ADR-0185: the two drive cores. A Transwarp core lets her crew choose Transwarp, a Riptide core Riptide; plain Warp
 * needs neither. One placed block is one component in one of the five classes, and a core of a lower class than her
 * coils holds that drive to the core's top factor. A core is a power load that draws only what the warp drive reserves
 * for it on a tick (its drive chosen and a warp in hand), the same transient idiom the coils use, so an idle ship pays
 * nothing for it. A core works when it is operational and whole: a hit on it, or its loss, takes its drive away.
 */
public final class WarpDriveCoreTypes {

    /** The component a placed Transwarp core authors. */
    public static final ComponentTypeId TRANSWARP_CORE = new ComponentTypeId("voidcraft", "warp/transwarp_core");
    /** The component a placed Riptide core authors. */
    public static final ComponentTypeId RIPTIDE_CORE = new ComponentTypeId("voidcraft", "warp/riptide_core");

    /** The capability the drive reads her Transwarp cores through, so they are never found by scanning. */
    public static final CapabilityId TRANSWARP_CAPABILITY = new CapabilityId("voidcraft", "warp/transwarp_core");
    /** The capability the drive reads her Riptide cores through. */
    public static final CapabilityId RIPTIDE_CAPABILITY = new CapabilityId("voidcraft", "warp/riptide_core");

    /** The standard Transwarp core block; {@code _light}, {@code _capital} and the rest author the other classes. */
    public static final BlockTypeId TRANSWARP_CORE_BLOCK = new BlockTypeId("voidcraft", "transwarp_core");
    /** The standard Riptide core block. */
    public static final BlockTypeId RIPTIDE_CORE_BLOCK = new BlockTypeId("voidcraft", "riptide_core");

    /** Every class a core is built in. */
    public static final Set<ComponentGrade> GRADES = ComponentGrade.all();

    /** It is a power load, so the power view depends on it. */
    private static final Set<InvalidationTopic> TOPICS = Set.of(InvalidationTopic.POWER_TOPOLOGY);

    /** A core has no facing of its own that does anything: how it is turned is only how it looks. */
    private static final ModelVector UP = new ModelVector(0, 1, 0);

    private WarpDriveCoreTypes() {
    }

    /**
     * @param kind a drive
     * @return the capability its cores carry, or empty for plain Warp, which needs none
     */
    public static Optional<CapabilityId> capabilityOf(Warp.Kind kind) {
        return switch (Objects.requireNonNull(kind, "kind")) {
            case NORMAL -> Optional.empty();
            case TRANSWARP -> Optional.of(TRANSWARP_CAPABILITY);
            case RIPTIDE -> Optional.of(RIPTIDE_CAPABILITY);
        };
    }

    /**
     * @param record a live component
     * @return the drive it is the core of, when it is a drive core
     */
    public static Optional<Warp.Kind> kindOf(ComponentRecord record) {
        ComponentTypeId type = Objects.requireNonNull(record, "record").typeId();
        if (TRANSWARP_CORE.equals(type)) {
            return Optional.of(Warp.Kind.TRANSWARP);
        }
        return RIPTIDE_CORE.equals(type) ? Optional.of(Warp.Kind.RIPTIDE) : Optional.empty();
    }

    /**
     * @param record a live component
     * @return whether it is a drive core that works: operational and at full health
     */
    public static boolean works(ComponentRecord record) {
        return kindOf(record).isPresent() && GRADES.contains(record.grade())
                && record.operatingState() == ComponentOperatingState.OPERATIONAL
                && record.health().current() >= record.health().maximum();
    }

    /**
     * The core a drive goes by when she carries more than one: the largest class that works, and between equals the
     * lowest key, so the answer never depends on the order her components were read in.
     *
     * @param cores her live cores of one drive
     * @return the one that counts, or empty when none works
     */
    public static Optional<ComponentRecord> working(Collection<ComponentRecord> cores) {
        ComponentRecord best = null;
        for (ComponentRecord core : Objects.requireNonNull(cores, "cores")) {
            if (!works(core)) {
                continue;
            }
            if (best == null || core.grade().sizeRank() > best.grade().sizeRank()
                    || (core.grade() == best.grade() && core.key().value() < best.key().value())) {
                best = core;
            }
        }
        return Optional.ofNullable(best);
    }

    /** @return the Transwarp core's descriptor, with no private extension payload */
    public static ComponentTypeDescriptor transwarpDescriptor() {
        return ComponentTypeDescriptor.withoutExtension(TRANSWARP_CORE, Set.of(TRANSWARP_CAPABILITY))
                .withSupportedGrades(GRADES);
    }

    /** @return the Riptide core's descriptor, with no private extension payload */
    public static ComponentTypeDescriptor riptideDescriptor() {
        return ComponentTypeDescriptor.withoutExtension(RIPTIDE_CORE, Set.of(RIPTIDE_CAPABILITY))
                .withSupportedGrades(GRADES);
    }

    /**
     * Adds both cores' descriptors to a shared catalog.
     *
     * @param catalog component catalog owned by the composition root
     */
    public static void registerInto(ComponentTypeCatalog catalog) {
        Objects.requireNonNull(catalog, "catalog");
        catalog.register(transwarpDescriptor());
        catalog.register(riptideDescriptor());
    }

    /**
     * Adds both cores' discovery rules, one per class block, to a shared discovery catalog.
     *
     * @param catalog the physical component catalog
     */
    public static void registerDiscoveryInto(ComponentDiscoveryCatalog catalog) {
        register(catalog, TRANSWARP_CORE_BLOCK, TRANSWARP_CORE);
        register(catalog, RIPTIDE_CORE_BLOCK, RIPTIDE_CORE);
    }

    private static void register(ComponentDiscoveryCatalog catalog, BlockTypeId block, ComponentTypeId type) {
        GradedBlocks.register(catalog, block, GRADES, type, TOPICS,
                (sample, grade) -> Optional.of(new DiscoveredComponent(type, new ComponentPlacement(sample.cell(), UP),
                        grade.freshHealth(), ComponentOperatingState.OPERATIONAL, Optional.empty(), grade)));
    }
}
