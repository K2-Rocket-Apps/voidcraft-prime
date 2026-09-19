package dev.voidcraft.adapter.fabric.client.pointdefense;

import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.client.VoidcraftClientBootstrap;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The client entry point must register everything that makes point-defense presentation reach a
 * screen.
 *
 * <p><b>Why this reads source text instead of driving an object.</b> {@code
 * VoidcraftClientBootstrap.onInitializeClient} needs a running Minecraft client, and the wiring is the
 * one thing no other test can see. It is also the failure that hides best: the server gates every
 * send on {@code ServerPlayNetworking.canSend}, which is true only for a client that has declared a
 * receiver on the channel, so a missing receiver makes the whole feature inert while every store,
 * geometry, and packet test still passes — {@code ProjectileClientNetworking}'s own javadoc records
 * exactly this. Deleting a call fails this test; nothing else in the repository would.
 */
class PointDefenseClientWiringTest {

    @Test
    @DisplayName("the client entry point registers the fire receiver, the renderer, and the clock tick")
    void theClientEntryPointRegistersPointDefensePresentation() {
        // Each is a whole statement on a line of its own, so a call that has been commented out does not
        // count.
        List<String> lines = clientBootstrapSource().lines().map(String::strip).toList();

        assertTrue(lines.contains("PointDefenseClientNetworking.registerAll();"),
                "without a receiver declared on the channel the server never sends a volley, and no mount's "
                        + "fire is ever drawn");
        assertTrue(lines.contains("PointDefenseRenderer.registerAll();"),
                "without the renderer the stores fill and nothing is drawn: a torpedo vanishes with no "
                        + "visible cause and no kill flash");
        int tickCallback = lines.indexOf("ClientTickEvents.END_CLIENT_TICK.register(client -> {");
        int clock = lines.indexOf("PointDefenseClientState.advanceTick();");
        assertTrue(tickCallback >= 0 && clock > tickCallback,
                "the clock must advance inside the client tick callback: without it a burst never ages and "
                        + "never expires, and would be drawn frozen forever");
    }

    private static String clientBootstrapSource() {
        Path candidate = classRootOf(VoidcraftClientBootstrap.class);
        Path relative = Path.of(
                "modules", "voidcraft-adapter-fabric-client", "src", "main", "java",
                "dev", "voidcraft", "adapter", "fabric", "client", "VoidcraftClientBootstrap.java");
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
        throw new IllegalStateException(
                "could not locate " + relative + " above " + classRootOf(VoidcraftClientBootstrap.class));
    }

    private static Path classRootOf(Class<?> type) {
        try {
            return Path.of(type.getProtectionDomain().getCodeSource().getLocation().toURI());
        } catch (URISyntaxException e) {
            throw new IllegalStateException("cannot locate compiled classes for " + type, e);
        }
    }
}
