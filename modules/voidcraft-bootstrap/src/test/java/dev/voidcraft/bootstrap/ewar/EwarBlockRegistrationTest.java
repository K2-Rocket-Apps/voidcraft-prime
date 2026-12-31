package dev.voidcraft.bootstrap.ewar;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.ewar.EwarIds;
import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.ewar.EwarDiscoveryRules;
import dev.voidcraft.domain.ewar.EwarTypes;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.ewar.EwarExtension;
import dev.voidcraft.model.ewar.EwarMode;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The join between a registered emitter block and the component a placed one becomes.
 *
 * <p>Three strings have to agree for a placed jammer to do anything: the Minecraft id it registers
 * under, the {@code BlockTypeId} the discovery catalog looks for, and the asset paths the client
 * loads. A typo in any of them compiles, registers, places, and produces a decorative cube that no
 * system in this repository can see. {@code ClientAssetCompletenessTest} covers the third. This
 * covers the first two, which nothing did.
 */
class EwarBlockRegistrationTest {

    @Test
    @DisplayName("the id a block registers under is the id the discovery pass looks for")
    void theTwoSidesAgreeOnTheSameString() {
        assertSamePath(EwarIds.JAMMER_ARRAY, EwarTypes.JAMMER_ARRAY_BLOCK);
        assertSamePath(EwarIds.DECOY_LAUNCHER, EwarTypes.DECOY_LAUNCHER_BLOCK);
    }

    @Test
    @DisplayName("placing either block authors an emitter component, standing by rather than hot")
    void placingOneAuthorsAnEmitter() {
        ComponentDiscoveryCatalog catalog = new ComponentDiscoveryCatalog();
        EwarDiscoveryRules.registerInto(catalog);

        assertAuthors(catalog, EwarTypes.JAMMER_ARRAY_BLOCK, EwarTypes.JAMMER_ARRAY);
        assertAuthors(catalog, EwarTypes.DECOY_LAUNCHER_BLOCK, EwarTypes.DECOY_LAUNCHER);
    }

    @Test
    @DisplayName("the composition root registers the blocks and their rule, or neither reaches a game")
    void theCompositionRootWiresBothHalves() {
        String source = compositionRootSource();
        assertTrue(source.contains("EwarRegistrations.registerAll()"),
                "without this no player can place an emitter at all");
        // c93293e5d: the rules are in the one list the composition root composes from.
        dev.voidcraft.bootstrap.ProductionWiring.assertTheRootComposesFromTheOneList(source);
        dev.voidcraft.bootstrap.ProductionWiring.assertDiscovered(EwarTypes.JAMMER_ARRAY_BLOCK, EwarTypes.JAMMER_ARRAY,
                "without this a placed jammer is a decorative cube the domain never sees");
        dev.voidcraft.bootstrap.ProductionWiring.assertDiscovered(EwarTypes.DECOY_LAUNCHER_BLOCK, EwarTypes.DECOY_LAUNCHER,
                "without this a placed decoy launcher is a decorative cube the domain never sees");
    }

    @Test
    @DisplayName("registerAll actually registers both blocks, not just one of them")
    void bothBlocksAreActuallyRegistered() {
        String source = sourceOf(
                "modules", "voidcraft-adapter-fabric", "src", "main", "java",
                "dev", "voidcraft", "adapter", "fabric", "ewar", "EwarRegistrations.java");
        assertTrue(source.contains("registerBlock(EwarIds.JAMMER_ARRAY, JAMMER_ARRAY_BLOCK)"),
                "no player could place a jammer array");
        assertTrue(source.contains("registerBlock(EwarIds.DECOY_LAUNCHER, DECOY_LAUNCHER_BLOCK)"),
                "no player could place a decoy launcher");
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
        assertTrue(!entry.topics().isEmpty(),
                "a rule with no invalidation topic never tells anything downstream it appeared");
    }

    private static String compositionRootSource() {
        return sourceOf(
                "modules", "voidcraft-bootstrap", "src", "main", "java",
                "dev", "voidcraft", "bootstrap", "VoidcraftBootstrap.java");
    }

    /**
     * One source file, located from the compiled classes rather than a relative path.
     *
     * <p>Source text rather than reflection, and for a reason the review that asked for this made
     * plain: {@code ClientAssetCompletenessTest} deliberately reads only field metadata and never
     * {@code Field#get}, because constructing a real {@code Block} outside Fabric Loader's launch
     * crashes. So nothing could reach the body of {@code registerAll}, and deleting one of its two
     * registrations left every test in the repository green while making one of the blocks
     * unplaceable.
     *
     * @param parts the path segments below the repository root
     * @return the file's text
     */
    private static String sourceOf(String... parts) {
        Path candidate = classRoot();
        Path relative = Path.of(parts[0], java.util.Arrays.copyOfRange(parts, 1, parts.length));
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
            return Path.of(EwarBlockRegistrationTest.class.getProtectionDomain()
                    .getCodeSource().getLocation().toURI());
        } catch (URISyntaxException e) {
            throw new IllegalStateException("cannot locate compiled test classes", e);
        }
    }
}
