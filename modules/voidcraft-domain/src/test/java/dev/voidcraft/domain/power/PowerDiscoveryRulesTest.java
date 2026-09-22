package dev.voidcraft.domain.power;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.component.DiscoveredComponent;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.power.PowerRating;
import dev.voidcraft.model.power.ReactorTuning;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.topology.InvalidationTopic;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * What each of Issue #127's placed power blocks becomes, and how {@code reactor_core} relates to
 * {@code power_generator} rather than inventing a sixth power node role.
 */
class PowerDiscoveryRulesTest {

    private static final BlockCell CELL = new BlockCell(4, 71, -9);

    @Test
    @DisplayName("every power block registers on POWER_TOPOLOGY, at the component type it claims")
    void everyBlockRegistersWithPowerTopology() {
        ComponentDiscoveryCatalog catalog = catalog();
        assertEquals(PowerTypes.CONDUIT, entry(catalog, PowerTypes.CONDUIT_BLOCK).componentType());
        assertEquals(PowerTypes.CONDUIT, entry(catalog, PowerTypes.EMERGENCY_CABLE_BLOCK).componentType());
        assertEquals(PowerTypes.BREAKER, entry(catalog, PowerTypes.BREAKER_BLOCK).componentType());
        assertEquals(PowerTypes.GENERATOR, entry(catalog, PowerTypes.GENERATOR_BLOCK).componentType());
        assertEquals(PowerTypes.STORAGE, entry(catalog, PowerTypes.STORAGE_BLOCK).componentType());
        assertEquals(PowerTypes.CONSUMER, entry(catalog, PowerTypes.CONSUMER_BLOCK).componentType());
        assertEquals(PowerTypes.GENERATOR, entry(catalog, PowerTypes.REACTOR_CORE_BLOCK).componentType());
        for (BlockTypeId block : new BlockTypeId[] {
                PowerTypes.CONDUIT_BLOCK, PowerTypes.EMERGENCY_CABLE_BLOCK, PowerTypes.BREAKER_BLOCK,
                PowerTypes.GENERATOR_BLOCK, PowerTypes.STORAGE_BLOCK, PowerTypes.CONSUMER_BLOCK,
                PowerTypes.REACTOR_CORE_BLOCK}) {
            assertTrue(entry(catalog, block).topics().contains(InvalidationTopic.POWER_TOPOLOGY),
                    block + " must tell the power graph its topology changed");
        }
    }

    @Test
    @DisplayName("a freshly placed breaker is closed, so placing a switch never cuts a live network")
    void freshlyPlacedBreakerIsClosed() {
        PowerLinkExtension extension = extensionOf(discover(PowerTypes.BREAKER_BLOCK));
        assertTrue(extension.closed(), "a freshly placed breaker must start closed");
        assertEquals(0, extension.declaredCapacity(), "a breaker has no capacity of its own");
        assertEquals(PowerDiscoveryRules.DEFAULT_LINK_CAPACITY, extension.linkCapacity());
    }

    @Test
    @DisplayName("a freshly placed generator declares Issue #15's uniform generation capacity")
    void generatorAuthorsDefaultGenerationCapacity() {
        PowerLinkExtension extension = extensionOf(discover(PowerTypes.GENERATOR_BLOCK));
        assertEquals(PowerDiscoveryRules.DEFAULT_GENERATION_CAPACITY, extension.declaredCapacity());
        assertEquals(PowerTypes.GENERATOR, extension.typeId());
        assertTrue(extension.closed());
    }

    @Test
    @DisplayName("a freshly placed storage block declares Issue #15's uniform storage capacity")
    void storageAuthorsDefaultStorageCapacity() {
        PowerLinkExtension extension = extensionOf(discover(PowerTypes.STORAGE_BLOCK));
        assertEquals(PowerDiscoveryRules.DEFAULT_STORAGE_CAPACITY, extension.declaredCapacity());
    }

    @Test
    @DisplayName("a freshly placed consumer declares Issue #15's uniform demand")
    void consumerAuthorsDefaultDemand() {
        PowerLinkExtension extension = extensionOf(discover(PowerTypes.CONSUMER_BLOCK));
        assertEquals(PowerDiscoveryRules.DEFAULT_CONSUMER_DEMAND, extension.declaredCapacity());
    }

    @Test
    @DisplayName("an emergency cable is a conduit rated below the standard, so it is metered")
    void emergencyCableIsAMeteredConduit() {
        PowerLinkExtension extension = extensionOf(discover(PowerTypes.EMERGENCY_CABLE_BLOCK));
        assertEquals(PowerTypes.CONDUIT, extension.typeId());
        assertEquals(PowerDiscoveryRules.EMERGENCY_CABLE_LINK_CAPACITY, extension.linkCapacity());
        assertTrue(extension.linkCapacity() < PowerRating.STANDARD_LINK_CAPACITY,
                "a cable below the standard rating is what ADR-0012 D6's metering amendment keys off");
    }

    @Test
    @DisplayName("reactor_core is a generator, not a sixth power node role")
    void reactorCoreIsAGeneratorNotASixthRole() {
        DiscoveredComponent authored = discover(PowerTypes.REACTOR_CORE_BLOCK);
        assertEquals(PowerTypes.GENERATOR, authored.typeId(),
                "ADR-0017 D1 gives generation ratings a ramped ceiling by role, not by a "
                        + "reactor-specific component type; reactor_core must author the same "
                        + "type power_generator does");
        PowerLinkExtension extension = extensionOf(authored);
        assertEquals(PowerDiscoveryRules.DEFAULT_REACTOR_CAPACITY, extension.declaredCapacity());
        assertTrue(extension.closed());
    }

    @Test
    @DisplayName("a placed reactor core clears the warp-core tuning threshold, not just the default")
    void reactorCoreCapacityClearsTheWarpCoreThreshold() {
        int threshold = ReactorTuning.defaults().warpCoreThresholdWatts();
        assertTrue(PowerDiscoveryRules.DEFAULT_REACTOR_CAPACITY >= threshold,
                "DEFAULT_REACTOR_CAPACITY (" + PowerDiscoveryRules.DEFAULT_REACTOR_CAPACITY
                        + ") must be at least the shipped warpCoreThresholdWatts (" + threshold
                        + ") or a placed reactor core silently runs the small auxiliary profile");
        assertTrue(PowerDiscoveryRules.DEFAULT_REACTOR_CAPACITY
                        > PowerDiscoveryRules.DEFAULT_GENERATION_CAPACITY,
                "a reactor core must declare strictly more capacity than an ordinary generator, "
                        + "or the two blocks are indistinguishable in play");
    }

    @Test
    @DisplayName("a power rule never refuses: none of the six blocks read orientation")
    void noPowerRuleRefusesAnUnorientedSample() {
        ComponentDiscoveryCatalog catalog = catalog();
        for (BlockTypeId block : new BlockTypeId[] {
                PowerTypes.CONDUIT_BLOCK, PowerTypes.EMERGENCY_CABLE_BLOCK, PowerTypes.BREAKER_BLOCK,
                PowerTypes.GENERATOR_BLOCK, PowerTypes.STORAGE_BLOCK, PowerTypes.CONSUMER_BLOCK,
                PowerTypes.REACTOR_CORE_BLOCK}) {
            // Unlike ThrusterDiscoveryRules, no power rule reads BlockSample#facing: a conduit,
            // breaker, generator, storage, or consumer conducts the same way regardless of which
            // way it faces, so there is no orientation a rule could fail to know. This is the
            // negative half of that same invariant, pinned so a future rule that does add
            // orientation-sensitive behaviour changes this test rather than silently starting to
            // refuse blocks a player placed correctly.
            boolean authored = entry(catalog, block).rule()
                    .discover(new BlockSample(CELL, block, true))
                    .isPresent();
            assertTrue(authored, block + " must author unconditionally; it has no facing to be missing");
        }
    }

    @Test
    @DisplayName("a rule may not move its own sample")
    void ruleDoesNotMoveTheCell() {
        for (BlockTypeId block : new BlockTypeId[] {
                PowerTypes.BREAKER_BLOCK, PowerTypes.GENERATOR_BLOCK, PowerTypes.REACTOR_CORE_BLOCK}) {
            assertEquals(CELL, discover(block).placement().cell());
        }
    }

    @Test
    @DisplayName("every authored component starts operational at full, uniform health")
    void authoredComponentsStartOperationalAndHealthy() {
        for (BlockTypeId block : new BlockTypeId[] {
                PowerTypes.STORAGE_BLOCK, PowerTypes.CONSUMER_BLOCK, PowerTypes.REACTOR_CORE_BLOCK}) {
            DiscoveredComponent authored = discover(block);
            assertEquals(ComponentOperatingState.OPERATIONAL, authored.operatingState());
            assertEquals(PowerDiscoveryRules.DEFAULT_HEALTH, authored.health());
        }
    }

    private static ComponentDiscoveryCatalog catalog() {
        ComponentDiscoveryCatalog catalog = new ComponentDiscoveryCatalog();
        PowerDiscoveryRules.registerInto(catalog);
        return catalog;
    }

    private static ComponentDiscoveryCatalog.Entry entry(ComponentDiscoveryCatalog catalog, BlockTypeId block) {
        return catalog.find(block).orElseThrow(
                () -> new AssertionError(block + " has no discovery rule, so placing one does nothing"));
    }

    private static DiscoveredComponent discover(BlockTypeId block) {
        ComponentDiscoveryCatalog catalog = catalog();
        return entry(catalog, block).rule()
                .discover(new BlockSample(CELL, block, true))
                .orElseThrow(() -> new AssertionError(block + " authored nothing"));
    }

    private static PowerLinkExtension extensionOf(DiscoveredComponent authored) {
        Object extension = authored.extension().orElseThrow(
                () -> new AssertionError("every power node type requires an extension"));
        assertSame(PowerLinkExtension.class, extension.getClass());
        return (PowerLinkExtension) extension;
    }
}
