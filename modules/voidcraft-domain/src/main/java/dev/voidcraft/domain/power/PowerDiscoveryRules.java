package dev.voidcraft.domain.power;

import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.component.DiscoveredComponent;
import dev.voidcraft.domain.component.GradedBlocks;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.power.PowerBlockRatings;
import dev.voidcraft.model.power.PowerRating;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.topology.InvalidationTopic;
import java.util.Optional;
import java.util.Set;

/**
 * The physical discovery rules that author power components from placed blocks.
 *
 * <p>ADR-0010 keeps the production discovery catalog empty until the gameplay issue that owns a
 * block registers its rule; Issue #15 is that issue for the five power node types (six blocks,
 * counting {@code emergency_cable} beside {@code power_conduit}), and Issue #127 adds the seventh
 * block — {@code reactor_core}, a second block for the existing generator type at a higher default
 * capacity, exactly as {@code emergency_cable} already is for conduit. Each rule
 * names {@code POWER_TOPOLOGY} so a committed block edit reaches the power system as a typed
 * invalidation rather than a rescan.
 *
 * <p>The authored capacities are watts (generation and demand) or watt-ticks (storage) and
 * deliberately uniform: per-block ratings remain later content. A freshly placed breaker is
 * closed — placing a switch does not silently cut a live network in half.
 */
public final class PowerDiscoveryRules {

    /** Link rating every freshly placed power block starts with, in abstract units. */
    public static final int DEFAULT_LINK_CAPACITY = PowerRating.STANDARD_LINK_CAPACITY;

    /**
     * Emergency cable links deliberately carry less than a normal installed conduit.
     *
     * <p>Below {@link PowerRating#STANDARD_LINK_CAPACITY} is what makes the rating
     * {@link PowerRating#metered(int) metered}, so this is a throughput limit the allocator
     * enforces rather than a number only the inspector ever reads.
     */
    public static final int EMERGENCY_CABLE_LINK_CAPACITY = 4;

    /** Declared generation a freshly placed generator starts with, in watts. */
    public static final int DEFAULT_GENERATION_CAPACITY = 64;

    /**
     * Declared generation a freshly placed reactor core starts with, in watts.
     *
     * <p>Deliberately at least {@link dev.voidcraft.model.power.ReactorTuning#defaults()}'s
     * {@code warpCoreThresholdWatts} (512), so a placed reactor core is adopted under the
     * warp-core {@link dev.voidcraft.model.power.ReactorProfile} rather than the auxiliary one.
     * A domain test pins that relationship against the shipped defaults rather than a copied
     * literal, so a future tuning change that raises the threshold fails loudly instead of
     * silently downgrading every placed reactor core.
     */
    public static final int DEFAULT_REACTOR_CAPACITY = PowerBlockRatings.reactorCoreWatts(ComponentGrade.STANDARD);

    /** Declared storage a freshly placed storage block starts with, in watt-ticks. */
    public static final int DEFAULT_STORAGE_CAPACITY = PowerBlockRatings.storageWattTicks(ComponentGrade.STANDARD);

    /** Declared demand a freshly placed consumer starts with, in watts. */
    public static final int DEFAULT_CONSUMER_DEMAND = 8;

    /**
     * Structural hit points every freshly placed standard power block starts with; a light or
     * capital reactor core or storage block starts at its class's
     * {@link ComponentGrade#freshHealth()}.
     */
    public static final ComponentHealth DEFAULT_HEALTH = ComponentGrade.STANDARD.freshHealth();

    private static final ModelVector DEFAULT_FORWARD = new ModelVector(0, 1, 0);
    private static final Set<InvalidationTopic> TOPICS = Set.of(InvalidationTopic.POWER_TOPOLOGY);

    private PowerDiscoveryRules() {
    }

    /**
     * Registers the seven power block rules into a discovery catalog.
     *
     * @param catalog the catalog to extend
     */
    public static void registerInto(ComponentDiscoveryCatalog catalog) {
        register(catalog, new dev.voidcraft.model.block.BlockTypeId("voidcraft", "drone_bay_feed"),
                PowerTypes.CONSUMER, 2);
        // ADR-0174 D7: the plain conduit and the supercapital and strategic trunks; a graded cell declares the
        // rating it adds above plain conduit, which NetworkIndex sums into the network's carrying rating.
        GradedBlocks.register(catalog, PowerTypes.CONDUIT_BLOCK, PowerTypes.TRUNK_GRADES, PowerTypes.CONDUIT, TOPICS,
                (sample, grade) -> discovered(sample, PowerTypes.CONDUIT,
                        PowerBlockRatings.conduitRatingBonusWatts(grade), DEFAULT_LINK_CAPACITY, grade));
        register(catalog, PowerTypes.EMERGENCY_CABLE_BLOCK, PowerTypes.CONDUIT, 0,
                EMERGENCY_CABLE_LINK_CAPACITY);
        register(catalog, PowerTypes.BREAKER_BLOCK, PowerTypes.BREAKER, 0);
        register(catalog, PowerTypes.GENERATOR_BLOCK, PowerTypes.GENERATOR,
                DEFAULT_GENERATION_CAPACITY);
        // Storage in every class (Issue #271): 16, 32 or 1,024 watt-ticks.
        GradedBlocks.register(catalog, PowerTypes.STORAGE_BLOCK, PowerTypes.GRADED_BLOCK_GRADES,
                PowerTypes.STORAGE, TOPICS,
                (sample, grade) -> discovered(sample, PowerTypes.STORAGE,
                        PowerBlockRatings.storageWattTicks(grade), DEFAULT_LINK_CAPACITY, grade));
        register(catalog, PowerTypes.CONSUMER_BLOCK, PowerTypes.CONSUMER, DEFAULT_CONSUMER_DEMAND);
        // Same component type as GENERATOR_BLOCK, a higher declared capacity — the reactor core
        // is a large generator, not a sixth power node role. See ADR-0017 D1 and the javadoc on
        // DEFAULT_REACTOR_CAPACITY. Issue #271 builds it in three classes, 384, 1,024 and 4,096 W,
        // and a light or capital core runs its class's own reactor profile.
        GradedBlocks.register(catalog, PowerTypes.REACTOR_CORE_BLOCK, PowerTypes.GRADED_BLOCK_GRADES,
                PowerTypes.GENERATOR, TOPICS,
                (sample, grade) -> discovered(sample, PowerTypes.GENERATOR,
                        PowerBlockRatings.reactorCoreWatts(grade), DEFAULT_LINK_CAPACITY, grade));
    }

    /**
     * Whether a block id is a reactor core of any class.
     *
     * @param block the block id
     * @return true for {@code reactor_core}, {@code reactor_core_light} and {@code reactor_core_capital}
     */
    public static boolean isReactorCoreBlock(BlockTypeId block) {
        return GradedBlocks.isVariantOf(block, PowerTypes.REACTOR_CORE_BLOCK, PowerTypes.GRADED_BLOCK_GRADES);
    }

    /**
     * The extension a freshly authored component of one power type starts with.
     *
     * @param typeId one of the five power node types
     * @return the default payload
     */
    public static PowerLinkExtension defaultExtension(ComponentTypeId typeId) {
        int declared = switch (typeId.path()) {
            case "power/generator" -> DEFAULT_GENERATION_CAPACITY;
            case "power/storage" -> DEFAULT_STORAGE_CAPACITY;
            case "power/consumer" -> DEFAULT_CONSUMER_DEMAND;
            default -> 0;
        };
        return new PowerLinkExtension(typeId, declared, DEFAULT_LINK_CAPACITY, true);
    }

    private static void register(
            ComponentDiscoveryCatalog catalog,
            BlockTypeId block,
            ComponentTypeId type,
            int declaredCapacity) {
        catalog.register(block, type, TOPICS, sample -> Optional.of(new DiscoveredComponent(
                type,
                new ComponentPlacement(sample.cell(), DEFAULT_FORWARD),
                DEFAULT_HEALTH,
                ComponentOperatingState.OPERATIONAL,
                Optional.of(new PowerLinkExtension(
                        type, declaredCapacity, DEFAULT_LINK_CAPACITY, true)))));
    }

    private static Optional<DiscoveredComponent> discovered(
            dev.voidcraft.model.block.BlockSample sample,
            ComponentTypeId type,
            int declaredCapacity,
            int linkCapacity,
            ComponentGrade grade) {
        return Optional.of(new DiscoveredComponent(
                type,
                new ComponentPlacement(sample.cell(), DEFAULT_FORWARD),
                grade.freshHealth(),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(new PowerLinkExtension(type, declaredCapacity, linkCapacity, true)),
                grade));
    }

    private static void register(
            ComponentDiscoveryCatalog catalog,
            BlockTypeId block,
            ComponentTypeId type,
            int declaredCapacity,
            int linkCapacity) {
        catalog.register(block, type, TOPICS, sample -> Optional.of(new DiscoveredComponent(
                type,
                new ComponentPlacement(sample.cell(), DEFAULT_FORWARD),
                DEFAULT_HEALTH,
                ComponentOperatingState.OPERATIONAL,
                Optional.of(new PowerLinkExtension(type, declaredCapacity, linkCapacity, true)))));
    }
}
