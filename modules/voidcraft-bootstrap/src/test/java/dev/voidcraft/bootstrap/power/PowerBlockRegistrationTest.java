package dev.voidcraft.bootstrap.power;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.power.PowerIds;
import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.damage.ProductionMaterialCatalog;
import dev.voidcraft.domain.power.PowerDiscoveryRules;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.damage.MaterialCatalog;
import dev.voidcraft.model.damage.MaterialId;
import dev.voidcraft.model.topology.InvalidationTopic;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The join between Issue #127's five registered power blocks and the components a placed one
 * becomes.
 *
 * <p>Two strings have to agree for a placed power block to join a network: the Minecraft id it
 * registers under, and the {@code BlockTypeId} {@code PowerDiscoveryRules} looks for. {@code
 * ClientAssetCompletenessTest} covers a third (asset paths). This covers the first two, that both
 * halves are wired into the composition root, and that {@code reactor_core} is what ADR-0017 D1
 * says it is: the same {@code power/generator} type {@code power_generator} authors, not a sixth
 * component type nobody registered.
 */
class PowerBlockRegistrationTest {

    @Test
    @DisplayName("the id each block registers under is the id the discovery pass looks for")
    void theTwoSidesAgreeOnTheSameString() {
        assertSamePath(PowerIds.BREAKER, PowerTypes.BREAKER_BLOCK);
        assertSamePath(PowerIds.GENERATOR, PowerTypes.GENERATOR_BLOCK);
        assertSamePath(PowerIds.STORAGE, PowerTypes.STORAGE_BLOCK);
        assertSamePath(PowerIds.CONSUMER, PowerTypes.CONSUMER_BLOCK);
        assertSamePath(PowerIds.REACTOR_CORE, PowerTypes.REACTOR_CORE_BLOCK);
    }

    @Test
    @DisplayName("every power block reuses the ship_system material profile the damage model already prices")
    void everyPowerBlockIsPriced() {
        MaterialCatalog catalog = ProductionMaterialCatalog.create();
        MaterialId shipSystem = new MaterialId("voidcraft", "ship_system");
        for (BlockTypeId block : new BlockTypeId[] {
                PowerTypes.BREAKER_BLOCK, PowerTypes.GENERATOR_BLOCK, PowerTypes.STORAGE_BLOCK,
                PowerTypes.CONSUMER_BLOCK, PowerTypes.REACTOR_CORE_BLOCK}) {
            assertEquals(shipSystem, catalog.profileOf(block).id(),
                    block + " would take the unknown-material fallback instead of ship-system damage");
        }
    }

    @Test
    @DisplayName("placing any of the five blocks authors the component its consumers read")
    void placingEachAuthorsTheExpectedComponent() {
        ComponentDiscoveryCatalog catalog = new ComponentDiscoveryCatalog();
        PowerDiscoveryRules.registerInto(catalog);

        assertAuthors(catalog, PowerTypes.BREAKER_BLOCK, PowerTypes.BREAKER);
        assertAuthors(catalog, PowerTypes.GENERATOR_BLOCK, PowerTypes.GENERATOR);
        assertAuthors(catalog, PowerTypes.STORAGE_BLOCK, PowerTypes.STORAGE);
        assertAuthors(catalog, PowerTypes.CONSUMER_BLOCK, PowerTypes.CONSUMER);
        assertAuthors(catalog, PowerTypes.REACTOR_CORE_BLOCK, PowerTypes.GENERATOR);
    }

    @Test
    @DisplayName("the composition root registers the blocks, or no player can place one")
    void theCompositionRootRegistersTheBlocks() {
        String source = compositionRootSource();
        assertTrue(source.contains("PowerRegistrations.registerAll()"),
                "without this no player can place a power block at all");
        // Wired since Issue #15; still asserted here, because a regression in either line would
        // leave a placed power block a decorative cube the domain never sees, which is exactly
        // this issue's failure mode.
        // c93293e5d: the rules and types are in the one list the composition root composes from.
        dev.voidcraft.bootstrap.ProductionWiring.assertTheRootComposesFromTheOneList(source);
        dev.voidcraft.bootstrap.ProductionWiring.assertDiscovered(PowerTypes.BREAKER_BLOCK, PowerTypes.BREAKER,
                "without this a placed power block is a decorative cube the domain never sees");
        dev.voidcraft.bootstrap.ProductionWiring.assertDiscovered(PowerTypes.GENERATOR_BLOCK, PowerTypes.GENERATOR, "a placed generator");
        dev.voidcraft.bootstrap.ProductionWiring.assertDiscovered(PowerTypes.STORAGE_BLOCK, PowerTypes.STORAGE, "a placed battery");
        dev.voidcraft.bootstrap.ProductionWiring.assertDiscovered(PowerTypes.CONSUMER_BLOCK, PowerTypes.CONSUMER, "a placed consumer");
        dev.voidcraft.bootstrap.ProductionWiring.assertDiscovered(PowerTypes.REACTOR_CORE_BLOCK, PowerTypes.GENERATOR, "a placed reactor core");
        for (var type : java.util.List.of(PowerTypes.BREAKER, PowerTypes.GENERATOR, PowerTypes.STORAGE,
                PowerTypes.CONSUMER)) {
            dev.voidcraft.bootstrap.ProductionWiring.assertRegistered(type, "without " + type
                    + " the registry refuses the component the rule authors");
        }
    }

    @Test
    @DisplayName("registerAll actually registers all five blocks, not just some of them")
    void allFiveBlocksAreActuallyRegistered() {
        String source = sourceOf(
                "modules", "voidcraft-adapter-fabric", "src", "main", "java",
                "dev", "voidcraft", "adapter", "fabric", "power", "PowerRegistrations.java");
        assertTrue(source.contains("registerBlock(PowerIds.BREAKER, BREAKER_BLOCK)"));
        assertTrue(source.contains("registerBlock(PowerIds.GENERATOR, GENERATOR_BLOCK)"));
        assertTrue(source.contains("registerBlock(PowerIds.STORAGE, STORAGE_BLOCK)"));
        assertTrue(source.contains("registerBlock(PowerIds.CONSUMER, CONSUMER_BLOCK)"));
        assertTrue(source.contains("registerBlock(PowerIds.REACTOR_CORE, REACTOR_CORE_BLOCK)"));
        assertTrue(source.contains("BuiltInRegistries.BLOCK_ENTITY_TYPE"),
                "the breaker needs a registered block entity type to present its own state");
    }

    @Test
    @DisplayName("the breaker's blockstate has both an open and a closed variant")
    void breakerHasBothSwitchVariants() {
        String blockstate = sourceOf("modules", "voidcraft-client", "src", "main", "resources",
                "assets", "voidcraft", "blockstates", PowerIds.BREAKER.getPath() + ".json");
        assertTrue(blockstate.contains("\"open=false\""),
                "no blockstate variant for a closed breaker; every freshly placed one would render as missing");
        assertTrue(blockstate.contains("\"open=true\""),
                "no blockstate variant for an open breaker; opening one in play would render as missing");
    }

    private static void assertSamePath(ResourceLocation registered, BlockTypeId discovered) {
        assertEquals(registered.getNamespace(), discovered.namespace(),
                "namespaces differ, so the discovery pass will never match a placed block");
        assertEquals(registered.getPath(), discovered.path(),
                "paths differ, so the discovery pass will never match a placed block");
    }

    private static void assertAuthors(
            ComponentDiscoveryCatalog catalog, BlockTypeId block, ComponentTypeId expected) {
        var entry = catalog.find(block).orElseThrow(
                () -> new AssertionError(block + " has no discovery rule, so placing one does nothing at all"));
        assertEquals(expected, entry.componentType());
        assertTrue(entry.topics().contains(InvalidationTopic.POWER_TOPOLOGY),
                block + " must tell the power graph its topology changed");
    }

    private static String compositionRootSource() {
        return sourceOf(
                "modules", "voidcraft-bootstrap", "src", "main", "java",
                "dev", "voidcraft", "bootstrap", "VoidcraftBootstrap.java");
    }

    /**
     * One source file, located from the compiled classes rather than a relative path.
     *
     * <p>Source text rather than reflection: {@code ClientAssetCompletenessTest} deliberately
     * never calls {@code Field#get} on a {@code *Registrations} class, because constructing a real
     * {@code Block} outside Fabric Loader's launch crashes, so nothing can reach the body of
     * {@code registerAll}, and deleting one of its registrations would leave every test in the
     * repository green while making a block unplaceable.
     *
     * @param parts the path segments below the repository root
     * @return the file's text
     */
    private static String sourceOf(String... parts) {
        Path candidate = classRoot();
        Path relative = Path.of(parts[0], Arrays.copyOfRange(parts, 1, parts.length));
        while (candidate != null) {
            Path source = candidate.resolve(relative);
            if (Files.isRegularFile(source)) {
                try {
                    return Files.readString(source, StandardCharsets.UTF_8);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }
            candidate = candidate.getParent();
        }
        throw new IllegalStateException("could not locate " + relative);
    }

    private static Path classRoot() {
        try {
            return Path.of(PowerBlockRegistrationTest.class.getProtectionDomain()
                    .getCodeSource().getLocation().toURI());
        } catch (URISyntaxException e) {
            throw new IllegalStateException("cannot locate compiled test classes", e);
        }
    }
}
