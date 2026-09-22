package dev.voidcraft.bootstrap.propulsion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.propulsion.PropulsionIds;
import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.propulsion.ThrusterDiscoveryRules;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentTypeId;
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
 * The join between a registered thruster block and the actuator a placed one becomes.
 *
 * <p>Three strings have to agree for a placed thruster to move a ship: the Minecraft id it
 * registers under, the {@code BlockTypeId} the discovery catalog looks for, and the asset paths
 * the client loads. A typo in any of them compiles, registers, places, and produces a decorative
 * cube that no system in this repository can see. {@code ClientAssetCompletenessTest} covers the
 * third. This covers the first two, and that both halves are actually wired into the composition
 * root — which is the difference between a mod that can be built into a flyable ship and one that
 * cannot.
 */
class ThrusterBlockRegistrationTest {

    @Test
    @DisplayName("the id each block registers under is the id the discovery pass looks for")
    void theTwoSidesAgreeOnTheSameString() {
        assertSamePath(PropulsionIds.THRUSTER, ThrusterTypes.MANEUVERING_THRUSTER_BLOCK);
        assertSamePath(PropulsionIds.MAIN_ENGINE, ThrusterTypes.MAIN_ENGINE_BLOCK);
    }

    @Test
    @DisplayName("the maneuvering thruster reuses the id the damage model already prices")
    void theThrusterIdIsTheOneTheMaterialCatalogAlreadyNames() {
        // ProductionMaterialCatalog has registered voidcraft:thruster as a ship_system since
        // Issue #24. Minting a parallel id would have left that entry pointing at nothing and
        // given the real block the unknown-material fallback instead.
        assertEquals("thruster", ThrusterTypes.MANEUVERING_THRUSTER_BLOCK.path());
        assertTrue(materialCatalogSource().contains("\"thruster\""),
                "the damage material table no longer names the thruster block this registers");
        assertTrue(materialCatalogSource().contains("\"main_engine\""),
                "a main engine would take structural-steel damage rather than ship-system damage");
    }

    @Test
    @DisplayName("placing either block authors an actuator on the topics its consumers read")
    void placingOneAuthorsAnActuator() {
        ComponentDiscoveryCatalog catalog = new ComponentDiscoveryCatalog();
        ThrusterDiscoveryRules.registerInto(catalog);

        assertAuthors(catalog,
                ThrusterTypes.MANEUVERING_THRUSTER_BLOCK, ThrusterTypes.MANEUVERING_THRUSTER);
        assertAuthors(catalog, ThrusterTypes.MAIN_ENGINE_BLOCK, ThrusterTypes.MAIN_ENGINE);
    }

    @Test
    @DisplayName("the composition root registers the blocks and their rule, or neither reaches a game")
    void theCompositionRootWiresBothHalves() {
        String source = compositionRootSource();
        assertTrue(source.contains("PropulsionRegistrations.registerAll()"),
                "without this no player can place a thruster at all");
        assertTrue(source.contains("ThrusterDiscoveryRules.registerInto(discoveryCatalog)"),
                "without this a placed thruster is a decorative cube the domain never sees");
        assertTrue(source.contains("ThrusterTypes.registerInto(componentTypes)"),
                "without this the registry refuses the component the rule authors");
    }

    @Test
    @DisplayName("registerAll actually registers both blocks, not just one of them")
    void bothBlocksAreActuallyRegistered() {
        String source = sourceOf(
                "modules", "voidcraft-adapter-fabric", "src", "main", "java",
                "dev", "voidcraft", "adapter", "fabric", "propulsion", "PropulsionRegistrations.java");
        assertTrue(source.contains("registerBlock(PropulsionIds.THRUSTER, THRUSTER_BLOCK)"),
                "no player could place a maneuvering thruster");
        assertTrue(source.contains("registerBlock(PropulsionIds.MAIN_ENGINE, MAIN_ENGINE_BLOCK)"),
                "no player could place a main engine");
    }

    @Test
    @DisplayName("both blocks are the six-way directional block, not a fixed or horizontal one")
    void bothBlocksCarryTheSixWayFacing() {
        String source = sourceOf(
                "modules", "voidcraft-adapter-fabric", "src", "main", "java",
                "dev", "voidcraft", "adapter", "fabric", "propulsion", "ThrusterBlock.java");
        assertTrue(source.contains("BlockStateProperties.FACING"),
                "a thruster that could only face horizontally could never push a ship up");
        assertTrue(source.contains("getNearestLookingDirection().getOpposite()"),
                "the nozzle must point back at the player who placed it, so the hull is shoved "
                        + "away from them");
        assertTrue(source.contains("rotate(state.getValue(FACING))"),
                "a rotated structure would leave its nozzles pointing at the old heading");
    }

    @Test
    @DisplayName("every facing has a blockstate variant, so no facing renders as a missing model")
    void everyFacingHasABlockstateVariant() {
        for (ResourceLocation id : new ResourceLocation[] {
                PropulsionIds.THRUSTER, PropulsionIds.MAIN_ENGINE}) {
            String blockstate = sourceOf("modules", "voidcraft-client", "src", "main", "resources",
                    "assets", "voidcraft", "blockstates", id.getPath() + ".json");
            for (String facing
                    : new String[] {"north", "south", "east", "west", "up", "down"}) {
                assertTrue(blockstate.contains("\"facing=" + facing + "\""),
                        id + " has no blockstate variant for facing=" + facing
                                + ", so a player who points it that way sees the missing-model cube");
            }
        }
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
                () -> new AssertionError(block + " has no discovery rule, so placing one does "
                        + "nothing at all"));
        assertEquals(expected, entry.componentType());
        assertTrue(entry.topics().contains(InvalidationTopic.PROPULSION_STATE),
                block + " must tell the propulsion system its actuator set changed");
        assertTrue(entry.topics().contains(InvalidationTopic.POWER_TOPOLOGY),
                block + " must tell the power graph a load appeared");
    }

    private static String materialCatalogSource() {
        return sourceOf(
                "modules", "voidcraft-domain", "src", "main", "java",
                "dev", "voidcraft", "domain", "damage", "ProductionMaterialCatalog.java");
    }

    private static String compositionRootSource() {
        return sourceOf(
                "modules", "voidcraft-bootstrap", "src", "main", "java",
                "dev", "voidcraft", "bootstrap", "VoidcraftBootstrap.java");
    }

    /**
     * One source file, located from the compiled classes rather than a relative path.
     *
     * <p>Source text rather than reflection, for the reason {@code EwarBlockRegistrationTest}
     * states: {@code ClientAssetCompletenessTest} deliberately never calls {@code Field#get},
     * because constructing a real {@code Block} outside Fabric Loader's launch crashes, so
     * nothing can reach the body of {@code registerAll}, and deleting one of its registrations
     * would leave every test in the repository green while making a block unplaceable.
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
            return Path.of(ThrusterBlockRegistrationTest.class.getProtectionDomain()
                    .getCodeSource().getLocation().toURI());
        } catch (URISyntaxException e) {
            throw new IllegalStateException("cannot locate compiled test classes", e);
        }
    }
}
