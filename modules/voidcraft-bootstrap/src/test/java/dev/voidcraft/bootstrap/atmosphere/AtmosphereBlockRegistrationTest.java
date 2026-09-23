package dev.voidcraft.bootstrap.atmosphere;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Regression tests for the atmosphere block registration seam and Issue #129's airlock. */
class AtmosphereBlockRegistrationTest {

    @Test
    @DisplayName("the composition root registers the atmosphere block family")
    void compositionRootRegistersAtmosphereBlocks() {
        String source = sourceOf(
                "modules", "voidcraft-bootstrap", "src", "main", "java",
                "dev", "voidcraft", "bootstrap", "VoidcraftBootstrap.java");

        assertTrue(source.contains("AtmosphereRegistrations.registerAll()"),
                "the atmosphere blocks cannot be placed unless common initialization registers them");
    }

    @Test
    @DisplayName("the composition root wires the airlock cycle into the tick and the station bus")
    void compositionRootWiresTheAirlockCycle() {
        String source = sourceOf(
                "modules", "voidcraft-bootstrap", "src", "main", "java",
                "dev", "voidcraft", "bootstrap", "VoidcraftBootstrap.java");

        assertTrue(source.contains("new AirlockSystem("),
                "an airlock_controller block authors a component nothing would advance");
        assertTrue(source.contains("airlocks().declareDemand("),
                "the pump must reserve its watts in P3, before the allocation solve");
        assertTrue(source.contains("airlocks().solve("),
                "the cycle must advance in P6");
        assertTrue(source.contains("airlocks().commit("),
                "the cycle's phase must reach the registry through the P8 commit");
        assertTrue(source.contains("new AirlockCycleHandler("),
                "cycling must be reachable through the one station command surface");
        assertTrue(source.contains("new AirlockOverrideHandler("),
                "so must the manual override, with its own audited kind");
    }

    @Test
    @DisplayName("door openness is projected from committed component state")
    void doorProjectionIsComposedAsTheOnlyVisibleStateWriter() {
        String bootstrap = sourceOf(
                "modules", "voidcraft-bootstrap", "src", "main", "java",
                "dev", "voidcraft", "bootstrap", "VoidcraftBootstrap.java");
        String projection = sourceOf(
                "modules", "voidcraft-bootstrap", "src", "main", "java",
                "dev", "voidcraft", "bootstrap", "atmosphere",
                "AtmosphereDoorStateProjection.java");
        String queue = sourceOf(
                "modules", "voidcraft-bootstrap", "src", "main", "java",
                "dev", "voidcraft", "bootstrap", "atmosphere",
                "AtmosphereDoorProjectionQueue.java");

        assertTrue(bootstrap.contains("AtmosphereDoorStateProjection"),
                "bootstrap must compose the authoritative door-state projection");
        assertTrue(bootstrap.contains("registry.addCommitListener(atmosphereDoorProjection)"),
                "the projection must not queue a state that a vetoed mutation rolled back");
        assertTrue(queue.contains("DoorExtension"),
                "the projection must read committed DoorExtension state");
        assertTrue(projection.contains("runProjectedStateMutation"),
                "projected block state must not re-enter authored structure discovery");
    }

    @Test
    @DisplayName("the atmosphere registration class owns all seven ids")
    void registrationOwnsEveryId() {
        String source = sourceOf(
                "modules", "voidcraft-adapter-fabric", "src", "main", "java",
                "dev", "voidcraft", "adapter", "fabric", "atmosphere",
                "AtmosphereRegistrations.java");

        for (String id : new String[] {
            "PRESSURE_DOOR", "BLAST_DOOR", "LIFE_SUPPORT_UNIT",
            "BULKHEAD_PLATING", "VIEWPORT_PANEL", "ATMOSPHERE_VENT",
            "AIRLOCK_CONTROLLER"
        }) {
            assertTrue(source.contains("AtmosphereIds." + id),
                    "registration is missing the " + id + " id");
        }
        assertTrue(source.contains("new BlockItem"),
                "each registered block must have a placeable BlockItem");
        assertTrue(source.contains("CreativeModeTabs.REDSTONE_BLOCKS"),
                "the atmosphere family must be discoverable from a creative tab");
    }

    @Test
    @DisplayName("every id has complete blockstate/model/item assets")
    void everyIdHasClientAssets() {
        for (String id : new String[] {
            "pressure_door", "blast_door", "life_support_unit",
            "bulkhead_plating", "viewport_panel", "atmosphere_vent",
            "airlock_controller"
        }) {
            assertRegularFile("modules", "voidcraft-client", "src", "main", "resources",
                    "assets", "voidcraft", "blockstates", id + ".json");
            assertRegularFile("modules", "voidcraft-client", "src", "main", "resources",
                    "assets", "voidcraft", "models", "block", id + ".json");
            assertRegularFile("modules", "voidcraft-client", "src", "main", "resources",
                    "assets", "voidcraft", "models", "item", id + ".json");
        }
    }

    private static void assertRegularFile(String... parts) {
        Path source = sourcePath(parts);
        assertTrue(Files.isRegularFile(source), "missing atmosphere asset " + source);
    }

    private static String sourceOf(String... parts) {
        try {
            return Files.readString(sourcePath(parts), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static Path sourcePath(String... parts) {
        try {
            Path candidate = Path.of(AtmosphereBlockRegistrationTest.class
                    .getProtectionDomain().getCodeSource().getLocation().toURI());
            Path relative = Path.of(parts[0], java.util.Arrays.copyOfRange(parts, 1, parts.length));
            while (candidate != null) {
                Path source = candidate.resolve(relative);
                if (Files.exists(source)) {
                    return source;
                }
                candidate = candidate.getParent();
            }
            throw new IllegalStateException("could not locate " + relative);
        } catch (URISyntaxException e) {
            throw new IllegalStateException("could not locate repository root", e);
        }
    }
}
