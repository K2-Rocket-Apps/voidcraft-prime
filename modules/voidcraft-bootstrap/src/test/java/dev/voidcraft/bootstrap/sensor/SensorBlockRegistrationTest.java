package dev.voidcraft.bootstrap.sensor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.damage.ProductionMaterialCatalog;
import dev.voidcraft.domain.sensor.SensorTypes;
import dev.voidcraft.model.damage.MaterialId;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The registration joins that make Issue #133's physical arrays reachable in a real game. */
class SensorBlockRegistrationTest {

    @Test
    @DisplayName("the composition root registers arrays, discovery, and their existing system damage profile")
    void physicalArraysReachTheAuthoritativeSensorPath() {
        String source = compositionRootSource();

        assertTrue(source.contains("SensorRegistrations.registerAll()"),
                "without Fabric registration a player cannot place either sensor array");
        // c93293e5d: the rules are in the one list the composition root composes from.
        dev.voidcraft.bootstrap.ProductionWiring.assertTheRootComposesFromTheOneList(source);
        dev.voidcraft.bootstrap.ProductionWiring.assertDiscovered(SensorTypes.SEARCH_ARRAY_BLOCK, SensorTypes.SEARCH_ARRAY,
                "without discovery registration a placed search array remains a decorative cube");
        dev.voidcraft.bootstrap.ProductionWiring.assertDiscovered(SensorTypes.SURVEY_ARRAY_BLOCK, SensorTypes.SURVEY_ARRAY,
                "without discovery registration a placed survey array remains a decorative cube");
        dev.voidcraft.bootstrap.ProductionWiring.assertDiscovered(SensorTypes.FIRE_CONTROL_ARRAY_BLOCK, SensorTypes.FIRE_CONTROL_ARRAY,
                "without discovery registration a placed fire-control array remains a decorative cube");
        dev.voidcraft.bootstrap.ProductionWiring.assertDiscovered(SensorTypes.STRUCTURAL_SCANNER_BLOCK, SensorTypes.STRUCTURAL_SCANNER,
                "without discovery registration a placed structural scanner remains a decorative cube");

        MaterialId system = new MaterialId("voidcraft", "ship_system");
        var materials = ProductionMaterialCatalog.create();
        assertEquals(system, materials.profileOf(SensorTypes.SEARCH_ARRAY_BLOCK).id(),
                "the search-array block must degrade through the same component-damage path as its peers");
        assertEquals(system, materials.profileOf(SensorTypes.SURVEY_ARRAY_BLOCK).id(),
                "the survey-array block must degrade through the same component-damage path as its peers");
        assertEquals(system, materials.profileOf(SensorTypes.FIRE_CONTROL_ARRAY_BLOCK).id(),
                "the fire-control-array block must degrade through the same component-damage path as its peers");
        assertEquals(system, materials.profileOf(SensorTypes.STRUCTURAL_SCANNER_BLOCK).id(),
                "the structural-scanner block must degrade through the same component-damage path as its peers");
    }

    private static String compositionRootSource() {
        Path candidate = classRoot();
        Path relative = Path.of(
                "modules", "voidcraft-bootstrap", "src", "main", "java",
                "dev", "voidcraft", "bootstrap", "VoidcraftBootstrap.java");
        while (candidate != null) {
            Path source = candidate.resolve(relative);
            if (Files.isRegularFile(source)) {
                try {
                    return Files.readString(source, StandardCharsets.UTF_8);
                } catch (IOException error) {
                    throw new UncheckedIOException(error);
                }
            }
            candidate = candidate.getParent();
        }
        throw new IllegalStateException("could not locate " + relative);
    }

    private static Path classRoot() {
        try {
            return Path.of(SensorBlockRegistrationTest.class.getProtectionDomain()
                    .getCodeSource().getLocation().toURI());
        } catch (URISyntaxException error) {
            throw new IllegalStateException("cannot locate compiled test classes", error);
        }
    }
}
