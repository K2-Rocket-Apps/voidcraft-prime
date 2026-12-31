package dev.voidcraft.bootstrap.tractor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.tractor.TractorIds;
import dev.voidcraft.bootstrap.ProductionWiring;
import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.damage.ProductionMaterialCatalog;
import dev.voidcraft.domain.tractor.TractorDiscoveryRules;
import dev.voidcraft.domain.tractor.TractorTypes;
import dev.voidcraft.model.damage.MaterialId;
import dev.voidcraft.model.topology.InvalidationTopic;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The join between the registered {@code voidcraft:tractor_emitter} block and the emitter component a
 * placed one becomes (ADR-0072, issue #274), in the pattern of {@code ThrusterBlockRegistrationTest}.
 *
 * <p>Three strings have to agree for a placed emitter to reach anything: the Minecraft id it registers
 * under, the {@code BlockTypeId} discovery matches, and the asset paths the client loads.
 * {@code ClientAssetCompletenessTest} covers the third; this covers the first two, that both halves are
 * wired into the composition root, and that the block takes its facing the way the beam axis rule
 * assumes. Source text rather than reflection where a real {@code Block} would have to be constructed,
 * for the reason that test states: outside Fabric Loader's launch it cannot be.
 */
class TractorBlockRegistrationTest {

    @Test
    @DisplayName("the id the block registers under is the id the discovery pass looks for")
    void theTwoSidesAgreeOnTheSameString() {
        assertEquals(TractorIds.TRACTOR_EMITTER.getNamespace(), TractorTypes.EMITTER_BLOCK.namespace());
        assertEquals(TractorIds.TRACTOR_EMITTER.getPath(), TractorTypes.EMITTER_BLOCK.path(),
                "paths differ, so discovery would never match a placed emitter");
    }

    @Test
    @DisplayName("the light and capital ids are the domain's graded variants, and each is registered (ADR-0081 D1)")
    void theClassIdsAgreeWithTheDomain() {
        assertEquals(TractorIds.TRACTOR_EMITTER_LIGHT.getPath(), TractorTypes.EMITTER_LIGHT_BLOCK.path());
        assertEquals(TractorIds.TRACTOR_EMITTER_CAPITAL.getPath(), TractorTypes.EMITTER_CAPITAL_BLOCK.path());
        assertEquals(TractorIds.TRACTOR_EMITTER_LIGHT.getNamespace(), TractorTypes.EMITTER_LIGHT_BLOCK.namespace());
        assertEquals(TractorIds.TRACTOR_EMITTER_CAPITAL.getNamespace(),
                TractorTypes.EMITTER_CAPITAL_BLOCK.namespace());
        String registrations = sourceOf("modules", "voidcraft-adapter-fabric", "src", "main", "java",
                "dev", "voidcraft", "adapter", "fabric", "tractor", "TractorRegistrations.java");
        assertTrue(registrations.contains("Registry.register(BuiltInRegistries.BLOCK, "
                + "TractorIds.TRACTOR_EMITTER_LIGHT, TRACTOR_EMITTER_LIGHT_BLOCK)"), "no light emitter to place");
        assertTrue(registrations.contains("Registry.register(BuiltInRegistries.BLOCK, "
                + "TractorIds.TRACTOR_EMITTER_CAPITAL, TRACTOR_EMITTER_CAPITAL_BLOCK)"), "no capital emitter to place");
        for (String grade : List.of("LIGHT", "STANDARD", "CAPITAL", "SUPERCAPITAL", "STRATEGIC")) {
            assertTrue(registrations.contains("ComponentClassStats.tractorEmitter(ComponentGrade." + grade + ")"),
                    "each class's item quotes its own class's tuning: " + grade);
        }
    }

    @Test
    @DisplayName("a placed emitter takes ship-system damage, like the weapon mounts beside it")
    void theMaterialCatalogPricesIt() {
        assertEquals(new MaterialId("voidcraft", "ship_system"),
                ProductionMaterialCatalog.create().profileOf(TractorTypes.EMITTER_BLOCK).id());
        assertEquals(new MaterialId("voidcraft", "ship_system"),
                ProductionMaterialCatalog.create().profileOf(TractorTypes.EMITTER_LIGHT_BLOCK).id());
        assertEquals(new MaterialId("voidcraft", "ship_system"),
                ProductionMaterialCatalog.create().profileOf(TractorTypes.EMITTER_CAPITAL_BLOCK).id());
    }

    @Test
    @DisplayName("placing one authors an emitter on the power and component-index topics")
    void placingOneAuthorsAnEmitter() {
        ComponentDiscoveryCatalog catalog = new ComponentDiscoveryCatalog();
        TractorDiscoveryRules.registerInto(catalog);
        var entry = catalog.find(TractorTypes.EMITTER_BLOCK).orElseThrow(
                () -> new AssertionError("no discovery rule, so placing an emitter does nothing"));
        assertEquals(TractorTypes.EMITTER, entry.componentType());
        assertTrue(entry.topics().contains(InvalidationTopic.POWER_TOPOLOGY),
                "the power allocator must learn a load appeared");
        assertTrue(entry.topics().contains(InvalidationTopic.COMPONENT_INDEX),
                "the tractor system finds emitters by capability query");
    }

    @Test
    @DisplayName("the composition root registers the block, its rule and its type, or none reaches a game")
    void theCompositionRootWiresAllThree() {
        String source = sourceOf("modules", "voidcraft-bootstrap", "src", "main", "java",
                "dev", "voidcraft", "bootstrap", "VoidcraftBootstrap.java");
        assertTrue(source.contains("TractorRegistrations.registerAll()"),
                "without this no player can place an emitter");
        // c93293e5d: the rules and type are in the one list the composition root composes from.
        ProductionWiring.assertTheRootComposesFromTheOneList(source);
        for (var block : java.util.List.of(TractorTypes.EMITTER_BLOCK, TractorTypes.EMITTER_LIGHT_BLOCK,
                TractorTypes.EMITTER_CAPITAL_BLOCK)) {
            ProductionWiring.assertDiscovered(block, TractorTypes.EMITTER,
                    "without this a placed " + block + " is a decorative cube the domain never sees");
        }
        ProductionWiring.assertRegistered(TractorTypes.EMITTER,
                "without this the registry refuses the component the rule authors");
    }

    @Test
    @DisplayName("the block is six-way, points where its placer looked, and turns with its structure")
    void theBlockCarriesTheSixWayFacingUnopposed() {
        String registrations = sourceOf("modules", "voidcraft-adapter-fabric", "src", "main", "java",
                "dev", "voidcraft", "adapter", "fabric", "tractor", "TractorRegistrations.java");
        assertTrue(registrations.contains("Registry.register(BuiltInRegistries.BLOCK, "
                        + "TractorIds.TRACTOR_EMITTER, TRACTOR_EMITTER_BLOCK)"),
                "no player could place an emitter");
        assertTrue(registrations.contains(".noOcclusion()"),
                "its block is a thin plate, so without this the hull beside it would not be drawn");
        String block = sourceOf("modules", "voidcraft-adapter-fabric", "src", "main", "java",
                "dev", "voidcraft", "adapter", "fabric", "tractor", "TractorEmitterBlock.java");
        assertTrue(block.contains("BlockStateProperties.FACING"),
                "an emitter that could only face horizontally could never reach a ship above");
        assertTrue(block.contains("setValue(FACING, context.getNearestLookingDirection())"),
                "the beam must leave the way its placer was looking");
        assertFalse(block.contains("getNearestLookingDirection().getOpposite()"),
                "an emitter is not a nozzle: its facing is the beam, not the reaction to it");
        assertTrue(block.contains("state.setValue(FACING, rotation.rotate(state.getValue(FACING)))"),
                "a rotated structure would leave its beam pointing at the old heading");
        assertTrue(block.contains("state.rotate(mirror.getRotation(state.getValue(FACING)))"),
                "a mirrored structure would leave its beam pointing at the old heading");
    }

    @Test
    @DisplayName("each facing has the variant that puts the lens on the face it names")
    void everyFacingCarriesTheRightRotation() {
        // The same table vanilla `observer` and the thruster use: `block/orientable` puts `#front`
        // on the model's north face, so up is x:270 and down is x:90.
        String blockstate = sourceOf("modules", "voidcraft-client", "src", "main", "resources",
                "assets", "voidcraft", "blockstates", "tractor_emitter.json").replaceAll("\\s+", "");
        String model = "voidcraft:block/tractor_emitter";
        assertVariant(blockstate, "north", "{\"model\":\"" + model + "\"}");
        assertVariant(blockstate, "east", "{\"model\":\"" + model + "\",\"y\":90}");
        assertVariant(blockstate, "south", "{\"model\":\"" + model + "\",\"y\":180}");
        assertVariant(blockstate, "west", "{\"model\":\"" + model + "\",\"y\":270}");
        assertVariant(blockstate, "up", "{\"model\":\"" + model + "\",\"x\":270}");
        assertVariant(blockstate, "down", "{\"model\":\"" + model + "\",\"x\":90}");
        for (String variant : new String[] {"tractor_emitter_light", "tractor_emitter_capital"}) {
            String graded = sourceOf("modules", "voidcraft-client", "src", "main", "resources",
                    "assets", "voidcraft", "blockstates", variant + ".json").replaceAll("\\s+", "");
            String gradedModel = "voidcraft:block/" + variant;
            assertVariant(graded, "north", "{\"model\":\"" + gradedModel + "\"}");
            assertVariant(graded, "up", "{\"model\":\"" + gradedModel + "\",\"x\":270}");
            assertVariant(graded, "down", "{\"model\":\"" + gradedModel + "\",\"x\":90}");
        }
    }

    private static void assertVariant(String collapsed, String facing, String expected) {
        assertTrue(collapsed.contains("\"facing=" + facing + "\":" + expected),
                "variant facing=" + facing + " must be " + expected + "; the blockstate is " + collapsed);
    }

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
            return Path.of(TractorBlockRegistrationTest.class.getProtectionDomain()
                    .getCodeSource().getLocation().toURI());
        } catch (URISyntaxException e) {
            throw new IllegalStateException("cannot locate compiled test classes", e);
        }
    }
}
