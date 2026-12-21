package dev.voidcraft.adapter.vs.client;

import com.google.gson.JsonParser;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

class VsClientDeliveryTest {
    @Test
    void clientConfigRegistersTheGuard() throws Exception {
        Path config = Path.of("modules/voidcraft-adapter-vs-client/src/main/resources/voidcraft.vs.client.mixins.json");
        var names = JsonParser.parseString(Files.readString(config)).getAsJsonObject().getAsJsonArray("client");
        assertTrue(names.contains(new com.google.gson.JsonPrimitive("VsPacketClientThreadMixin")));
    }
}
