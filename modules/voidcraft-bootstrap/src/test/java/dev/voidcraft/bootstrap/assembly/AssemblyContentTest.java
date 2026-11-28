package dev.voidcraft.bootstrap.assembly;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonParser;
import dev.voidcraft.adapter.fabric.assembly.AssemblyIds;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class AssemblyContentTest {
    @Test void recipeProducesOneRegisteredCoreFromSurvivalMaterials() throws Exception {
        var stream = getClass().getClassLoader().getResourceAsStream("data/voidcraft/recipes/ship_assembly_core.json");
        assertNotNull(stream);
        var json = JsonParser.parseString(new String(stream.readAllBytes(), StandardCharsets.UTF_8))
                .getAsJsonObject();
        assertEquals("minecraft:crafting_shaped", json.get("type").getAsString());
        assertEquals(AssemblyIds.SHIP_ASSEMBLY_CORE.toString(),
                json.getAsJsonObject("result").get("item").getAsString());
        assertEquals(1, json.getAsJsonObject("result").get("count").getAsInt());
        assertTrue(json.getAsJsonObject("key").toString().contains("minecraft:iron_ingot"));
    }
    @Test void bootstrapReferencesCoreRegistration() throws Exception {
        var stream = getClass().getClassLoader()
                .getResourceAsStream("dev/voidcraft/bootstrap/VoidcraftBootstrap.class");
        assertNotNull(stream);
        assertTrue(new String(stream.readAllBytes(), StandardCharsets.ISO_8859_1)
                .contains("dev/voidcraft/adapter/fabric/assembly/AssemblyRegistrations"));
    }
}
