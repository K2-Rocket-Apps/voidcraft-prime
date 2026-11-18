package dev.voidcraft.adapter.fabric;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.loader.api.SemanticVersion;
import org.junit.jupiter.api.Test;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VoidcraftBuildIdentityTest {
    @Test
    void packagedModMetadataCarriesTheBuildNumberAndSourceCommit() throws Exception {
        String version = voidcraftModMetadata().get("version").getAsString();
        assertTrue(version.matches("\\d+\\.\\d+\\.\\d+\\+build\\.\\d+\\.[0-9a-f]{40}"), version);
        assertEquals(version, SemanticVersion.parse(version).getFriendlyString());
    }

    private JsonObject voidcraftModMetadata() throws Exception {
        var resources = getClass().getClassLoader().getResources("fabric.mod.json");
        for (var resource : Collections.list(resources)) {
            try (var reader = new InputStreamReader(resource.openStream(), StandardCharsets.UTF_8)) {
                JsonObject mod = JsonParser.parseReader(reader).getAsJsonObject();
                if (mod.get("id").getAsString().equals("voidcraft")) {
                    return mod;
                }
            }
        }
        throw new AssertionError("Voidcraft metadata missing from the runtime classpath");
    }
}
