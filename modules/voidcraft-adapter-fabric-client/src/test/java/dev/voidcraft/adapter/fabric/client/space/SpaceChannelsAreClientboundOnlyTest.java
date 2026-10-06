package dev.voidcraft.adapter.fabric.client.space;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0108 D13: Issue #38 adds no client-to-server channel for space content, so that adding one is a
 * visible decision and not something that slips in. A client may eventually be allowed to <i>request</i> a
 * scan or an action; it never dictates discovery, existence, coordinates, activation or an outcome. This
 * is a source-scanning tripwire for that, not a proof: the space packages may send to a client and receive
 * from the server, and may not register a server-side receiver or send from the client, however the call is
 * spelled across lines or imported. A channel registered from another package would not be seen.
 */
class SpaceChannelsAreClientboundOnlyTest {

    private static final List<String> SPACE_SOURCES = List.of(
            "modules/voidcraft-adapter-fabric/src/main/java/dev/voidcraft/adapter/fabric/space",
            "modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/space",
            "modules/voidcraft-bootstrap/src/main/java/dev/voidcraft/bootstrap/space");

    private static final List<String> STATIC_MEMBERS = List.of("registerGlobalReceiver", "registerReceiver", "send",
            "createC2SPacket");

    private static final List<String> SERVERBOUND = List.of(
            "ServerPlayNetworking.registerGlobalReceiver(",
            "ServerPlayNetworking.registerReceiver(",
            "ClientPlayNetworking.send(",
            "ClientPlayNetworking.createC2SPacket(");

    @Test
    @DisplayName("no space source registers a serverbound receiver or sends from the client")
    void noServerboundChannel() throws IOException {
        Set<String> offenders = new TreeSet<>();
        for (String directory : SPACE_SOURCES) {
            Path root = repositoryRoot().resolve(directory);
            try (Stream<Path> sources = Files.walk(root)) {
                for (Path source : sources.filter(path -> path.toString().endsWith(".java")).toList()) {
                    // Whitespace is dropped so a call split across lines is still a call.
                    String text = Files.readString(source).replaceAll("\\s+", "");
                    for (String call : SERVERBOUND) {
                        if (text.contains(call)) {
                            offenders.add(root.relativize(source) + " uses " + call);
                        }
                    }
                    for (String networking : List.of("ServerPlayNetworking", "ClientPlayNetworking")) {
                        if (text.contains("importstaticnet.fabricmc.fabric.api.")) {
                            for (String member : STATIC_MEMBERS) {
                                if (text.contains(networking + "." + member + ";")) {
                                    offenders.add(root.relativize(source) + " statically imports " + networking
                                            + "." + member);
                                }
                            }
                        }
                    }
                }
            }
        }
        assertEquals(Set.of(), offenders, "a client-to-server space channel is a decision, not an accident (D13)");
    }

    @Test
    @DisplayName("the scan finds the clientbound sky channel, so it cannot pass by looking in the wrong place")
    void theScanSeesTheRealChannel() throws IOException {
        String send = Files.readString(repositoryRoot().resolve(SPACE_SOURCES.get(0) + "/SkyProjectionSend.java"));
        String receive = Files.readString(
                repositoryRoot().resolve(SPACE_SOURCES.get(1) + "/SkyProjectionClientNetworking.java"));
        assertTrue(send.contains("ServerPlayNetworking.send("), "the server sends the sky");
        assertTrue(receive.contains("ClientPlayNetworking.registerGlobalReceiver("), "the client receives it");
    }

    /** The repository root, from the working directory Gradle runs tests in. */
    private static Path repositoryRoot() {
        Path here = Path.of("").toAbsolutePath();
        while (here != null && !Files.exists(here.resolve("settings.gradle"))) {
            here = here.getParent();
        }
        if (here == null) {
            throw new IllegalStateException("could not find the repository root from " + Path.of("").toAbsolutePath());
        }
        return here;
    }
}
