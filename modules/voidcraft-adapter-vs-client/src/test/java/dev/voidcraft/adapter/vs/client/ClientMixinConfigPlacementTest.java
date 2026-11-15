package dev.voidcraft.adapter.vs.client;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Every client mixin config sits in a client source set's resources (ADR-0065 D1). Loom stamps each mixin config with
 * the refmap of the source set whose resources hold it; a client config left in the main resources is given the main
 * refmap, which names none of its targets, so the development client starts and a production client crashes
 * (2026-11-03: {@code SoundEngineHideMixin} could not find {@code play} in {@code class_1140}).
 */
class ClientMixinConfigPlacementTest {

    private static final Path MAIN_RESOURCES = Path.of("modules/voidcraft-bootstrap/src/main/resources");
    private static final List<Path> CLIENT_RESOURCES = List.of(
            Path.of("modules/voidcraft-client/src/main/resources"),
            Path.of("modules/voidcraft-adapter-fabric-client/src/main/resources"),
            Path.of("modules/voidcraft-adapter-vs-client/src/main/resources"));

    @Test
    void everyClientMixinConfigIsInAClientSourceSetAndNoneIsInTheMainOne() throws IOException {
        JsonObject mod = JsonParser.parseString(Files.readString(MAIN_RESOURCES.resolve("fabric.mod.json")))
                .getAsJsonObject();
        List<String> client = new ArrayList<>();
        for (JsonElement entry : mod.getAsJsonArray("mixins")) {
            if (entry.isJsonObject() && "client".equals(entry.getAsJsonObject().get("environment").getAsString())) {
                client.add(entry.getAsJsonObject().get("config").getAsString());
            }
        }
        assertFalse(client.isEmpty(), "fabric.mod.json names client mixin configs");
        for (String config : client) {
            assertFalse(Files.exists(MAIN_RESOURCES.resolve(config)),
                    config + " is in the main resources, where Loom gives it the main refmap");
            assertTrue(CLIENT_RESOURCES.stream().anyMatch(dir -> Files.exists(dir.resolve(config))),
                    config + " is in no client source set's resources");
        }
    }
}
