package dev.voidcraft.bootstrap.viewscreen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.bridge.BridgeIds;
import dev.voidcraft.bootstrap.VoidcraftBootstrap;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The common entrypoint owns both physical content registrations.
 *
 * <p>This test reads registration source rather than constructing the block instances. Plain Gradle
 * test execution is not Fabric Loader's transformed registry lifecycle, so constructing a real
 * {@code Block} after Minecraft's bootstrap rejects intrusive holders. The asset-completeness gate
 * likewise uses registration metadata; this test additionally makes a missing registration line or
 * composition-root call fail.</p>
 */
class ViewscreenBlockRegistrationTest {

    @Test
    @DisplayName("hull camera, viewscreen and viewscreen console have stable content ids and block declarations")
    void physicalViewContentIsDeclared() {
        assertEquals("voidcraft:hull_camera", BridgeIds.HULL_CAMERA.toString());
        assertEquals("voidcraft:viewscreen", BridgeIds.VIEWSCREEN.toString());
        String registrations = sourceOf(
                "modules", "voidcraft-adapter-fabric", "src", "main", "java",
                "dev", "voidcraft", "adapter", "fabric", "bridge", "BridgeRegistrations.java");
        assertTrue(registrations.contains("Registry.register(BuiltInRegistries.BLOCK, BridgeIds.HULL_CAMERA,"),
                "the physical camera must be registered as a placeable block");
        assertTrue(registrations.contains("Registry.register(BuiltInRegistries.BLOCK, BridgeIds.VIEWSCREEN,"),
                "the physical screen must be registered as a placeable block");
        // ADR-0078 D8: the main viewer's own console.
        assertEquals("voidcraft:viewscreen_console", BridgeIds.VIEWSCREEN_CONSOLE.toString());
        assertTrue(registrations.contains(
                "Registry.register(BuiltInRegistries.BLOCK, BridgeIds.VIEWSCREEN_CONSOLE, VIEWSCREEN_CONSOLE_BLOCK);"),
                "the viewscreen console must be registered as a placeable block");
        assertTrue(registrations.contains("BridgeIds.VIEWSCREEN_CONSOLE, ViewscreenConsoleMenu::new"),
                "the viewscreen console must open its own menu");
        assertTrue(sourceOf(
                "modules", "voidcraft-bootstrap", "src", "main", "java",
                "dev", "voidcraft", "bootstrap", "VoidcraftBootstrap.java")
                .contains("BridgeRegistrations.registerAll()"),
                "the common entrypoint must invoke the physical-content registration");
    }

    private static String sourceOf(String... parts) {
        Path candidate;
        try {
            candidate = Path.of(ViewscreenBlockRegistrationTest.class.getProtectionDomain()
                    .getCodeSource().getLocation().toURI());
        } catch (URISyntaxException exception) {
            throw new IllegalStateException("cannot locate compiled test classes", exception);
        }
        Path relative = Path.of(parts[0], java.util.Arrays.copyOfRange(parts, 1, parts.length));
        while (candidate != null) {
            Path source = candidate.resolve(relative);
            if (Files.isRegularFile(source)) {
                try {
                    return Files.readString(source, StandardCharsets.UTF_8);
                } catch (IOException exception) {
                    throw new UncheckedIOException(exception);
                }
            }
            candidate = candidate.getParent();
        }
        throw new IllegalStateException("could not locate " + relative);
    }
}
