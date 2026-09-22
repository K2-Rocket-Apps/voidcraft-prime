package dev.voidcraft.domain.shield;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.component.DiscoveredComponent;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.topology.InvalidationTopic;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * What a placed shield emitter block becomes.
 *
 * <p>Unlike {@code ThrusterDiscoveryRulesTest}, there is no orientation and no refusal case here:
 * {@link ShieldEmitterTypes#emitterDescriptor()} carries no extension and no facing dependency, so
 * every sample of the block authors the same bare component. Region association is deliberately
 * not this rule's job — see the class javadoc on {@link ShieldDiscoveryRules} and ADR-0047 — so it
 * is proved separately in {@code ShieldEmitterPlacementIntegrationTest}, against a live bank.
 */
class ShieldDiscoveryRulesTest {

    private static final BlockCell CELL = new BlockCell(4, -1, 9);

    @Test
    @DisplayName("the emitter block registers, naming shield state and power topology")
    void theBlockRegistersWithTheTopicsItsConsumersRead() {
        ComponentDiscoveryCatalog catalog = catalog();
        ComponentDiscoveryCatalog.Entry entry = entry(catalog);

        assertEquals(ShieldEmitterTypes.EMITTER, entry.componentType());
        assertTrue(entry.topics().contains(InvalidationTopic.SHIELD_STATE),
                "must tell the shield system a region's emitter set may have changed");
        assertTrue(entry.topics().contains(InvalidationTopic.POWER_TOPOLOGY),
                "must tell the power graph a load appeared, exactly as a fixture emitter already does");
    }

    @Test
    @DisplayName("a placed emitter is authored operational, healthy, with no extension")
    void authoredEmitterIsBareAndOperational() {
        DiscoveredComponent authored = discover(catalog());

        assertEquals(ShieldEmitterTypes.EMITTER, authored.typeId());
        assertEquals(CELL, authored.placement().cell(), "a rule may not move its own sample");
        assertEquals(ShieldDiscoveryRules.DEFAULT_HEALTH, authored.health());
        assertEquals(ComponentOperatingState.OPERATIONAL, authored.operatingState());
        assertTrue(authored.extension().isEmpty(),
                "the emitter type carries no extension; association lives on the bank");
    }

    @Test
    @DisplayName("a sample with no facing still authors an emitter; orientation is meaningless here")
    void refusesNothing() {
        ComponentDiscoveryCatalog catalog = catalog();
        DiscoveredComponent authored = entry(catalog).rule()
                .discover(new BlockSample(CELL, ShieldEmitterTypes.EMITTER_BLOCK, true))
                .orElseThrow(() -> new AssertionError(
                        "an unfaced sample must still author an emitter: it has no orientation to miss"));
        assertEquals(ShieldEmitterTypes.EMITTER, authored.typeId());
    }

    @Test
    @DisplayName("the registered block id is the one ProductionMaterialCatalog already prices")
    void blockIdMatchesTheMaterialCatalog() {
        assertEquals("shield_emitter", ShieldEmitterTypes.EMITTER_BLOCK.path());
        assertEquals("voidcraft", ShieldEmitterTypes.EMITTER_BLOCK.namespace());
    }

    private static ComponentDiscoveryCatalog catalog() {
        ComponentDiscoveryCatalog catalog = new ComponentDiscoveryCatalog();
        ShieldDiscoveryRules.registerInto(catalog);
        return catalog;
    }

    private static ComponentDiscoveryCatalog.Entry entry(ComponentDiscoveryCatalog catalog) {
        return catalog.find(ShieldEmitterTypes.EMITTER_BLOCK).orElseThrow(() -> new AssertionError(
                "shield_emitter has no discovery rule, so placing one does nothing"));
    }

    private static DiscoveredComponent discover(ComponentDiscoveryCatalog catalog) {
        return entry(catalog).rule()
                .discover(BlockSample.oriented(
                        CELL, ShieldEmitterTypes.EMITTER_BLOCK, true, BlockFacing.NORTH))
                .orElseThrow(() -> new AssertionError("shield_emitter authored nothing"));
    }
}
