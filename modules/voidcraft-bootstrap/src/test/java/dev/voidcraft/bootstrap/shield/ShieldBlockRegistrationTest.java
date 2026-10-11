package dev.voidcraft.bootstrap.shield;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonParser;
import dev.voidcraft.adapter.fabric.shield.ShieldIds;
import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.damage.ProductionMaterialCatalog;
import dev.voidcraft.domain.shield.ShieldDiscoveryRules;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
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
 * The join between the registered shield emitter block and the component a placed one becomes.
 *
 * <p>Mirrors {@code ThrusterBlockRegistrationTest}. Two strings have to agree for a placed emitter
 * to be reachable at all: the Minecraft id it registers under and the {@code BlockTypeId} the
 * discovery catalog looks for. {@code ClientAssetCompletenessTest} covers the client-asset half.
 * There is no facing/rotation half to cover here — unlike Issue #130's thruster blocks, the
 * emitter carries no {@code FACING} property, because which region it
 * serves comes from its position, not from which way it is turned (see ADR-0047).
 */
class ShieldBlockRegistrationTest {

    @Test
    @DisplayName("the id the block registers under is the id the discovery pass looks for")
    void theTwoSidesAgreeOnTheSameString() {
        assertEquals(ShieldIds.SHIELD_EMITTER.getNamespace(),
                ShieldEmitterTypes.EMITTER_BLOCK.namespace(),
                "namespaces differ, so the discovery pass will never match a placed block");
        assertEquals(ShieldIds.SHIELD_EMITTER.getPath(), ShieldEmitterTypes.EMITTER_BLOCK.path(),
                "paths differ, so the discovery pass will never match a placed block");
    }

    @Test
    @DisplayName("the emitter block reuses the id the damage model already prices")
    void theEmitterIdIsTheOneTheMaterialCatalogAlreadyNames() {
        // ProductionMaterialCatalog has registered voidcraft:shield_emitter as a ship_system since
        // Issue #24. Minting a parallel id would have left that entry pointing at nothing and
        // given the real block the unknown-material fallback instead.
        assertEquals("shield_emitter", ShieldEmitterTypes.EMITTER_BLOCK.path());
        MaterialCatalog catalog = ProductionMaterialCatalog.create();
        MaterialId shipSystem = new MaterialId("voidcraft", "ship_system");
        assertEquals(shipSystem,
                catalog.profileOf(ShieldEmitterTypes.EMITTER_BLOCK).id(),
                "a placed emitter would not take ship-system damage");
    }

    @Test
    @DisplayName("placing the block authors an emitter on the topics its consumers read")
    void placingTheBlockAuthorsAnEmitter() {
        ComponentDiscoveryCatalog catalog = new ComponentDiscoveryCatalog();
        ShieldDiscoveryRules.registerInto(catalog);

        var entry = catalog.find(ShieldEmitterTypes.EMITTER_BLOCK).orElseThrow(
                () -> new AssertionError("shield_emitter has no discovery rule"));
        assertEquals(ShieldEmitterTypes.EMITTER, entry.componentType());
        assertTrue(entry.topics().contains(InvalidationTopic.SHIELD_STATE));
        assertTrue(entry.topics().contains(InvalidationTopic.POWER_TOPOLOGY));
    }

    @Test
    @DisplayName("the composition root registers the block, its rule, and its type, or none reach a game")
    void theCompositionRootWiresEveryHalf() {
        String source = compositionRootSource();
        assertTrue(source.contains("ShieldRegistrations.registerAll()"),
                "without this no player can place a shield emitter at all");
        assertTrue(source.contains("ShieldDiscoveryRules.registerInto(discoveryCatalog)"),
                "without this a placed emitter is a decorative cube the domain never sees");
        assertTrue(source.contains("ShieldEmitterTypes.emitterDescriptor()"),
                "without this the registry refuses the component the rule authors");
        assertTrue(source.contains("registry.addListener(shields)"),
                "without this ShieldSystem never learns a placed emitter appeared, so it is never "
                        + "associated with a region");
    }

    @Test
    @DisplayName("registerAll actually registers the block and its item")
    void theBlockIsActuallyRegistered() {
        String source = sourceOf(
                "modules", "voidcraft-adapter-fabric", "src", "main", "java",
                "dev", "voidcraft", "adapter", "fabric", "shield", "ShieldRegistrations.java");
        assertTrue(source.contains(
                        "Registry.register(BuiltInRegistries.BLOCK, ShieldIds.SHIELD_EMITTER, "
                                + "SHIELD_EMITTER_BLOCK)"),
                "no player could place a shield emitter");
        assertTrue(source.contains("new BlockItem(SHIELD_EMITTER_BLOCK"),
                "no player could hold a shield emitter in their inventory");
    }

    @Test
    @DisplayName("every emitter class has exactly three condition variants and carries no facing")
    void theBlockstateHasNoFacingVariants() {
        for (String id : new String[] {"shield_emitter", "shield_emitter_light",
                "shield_emitter_capital"}) {
            var variants = JsonParser.parseString(blockstateSource(
                    new ResourceLocation("voidcraft", id))).getAsJsonObject()
                    .getAsJsonObject("variants");
            assertEquals(3, variants.size(), id + " must carry only scalar condition selectors");
            for (String condition : new String[] {"active", "offline", "damaged"}) {
                String suffix = condition.equals("active") ? "" : "_" + condition;
                assertEquals(JsonParser.parseString("{\"model\":\"voidcraft:block/"
                                + id + suffix + "\"}"),
                        variants.get("condition=" + condition),
                        id + " region comes from position and must not carry facing or rotation");
            }
        }
    }

    private static String blockstateSource(ResourceLocation id) {
        return sourceOf("modules", "voidcraft-client", "src", "main", "resources",
                "assets", "voidcraft", "blockstates", id.getPath() + ".json");
    }

    private static String compositionRootSource() {
        return sourceOf(
                "modules", "voidcraft-bootstrap", "src", "main", "java",
                "dev", "voidcraft", "bootstrap", "VoidcraftBootstrap.java");
    }

    /**
     * One source file, located from the compiled classes rather than a relative path. Source text
     * rather than reflection: {@code ClientAssetCompletenessTest} deliberately never calls {@code
     * Field#get}, because constructing a real {@code Block} outside Fabric Loader's launch
     * crashes, so nothing can reach the body of {@code registerAll}.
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
            return Path.of(ShieldBlockRegistrationTest.class.getProtectionDomain()
                    .getCodeSource().getLocation().toURI());
        } catch (URISyntaxException e) {
            throw new IllegalStateException("cannot locate compiled test classes", e);
        }
    }
}
