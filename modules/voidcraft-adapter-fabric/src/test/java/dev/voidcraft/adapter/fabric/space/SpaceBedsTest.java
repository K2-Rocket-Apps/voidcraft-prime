package dev.voidcraft.adapter.fabric.space;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.voidcraft.adapter.fabric.appearance.VanillaRegistries;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * ADR-0107 D4. Vanilla refuses to sleep in a world whose type is not {@code natural}, and says nothing. So every such
 * world of ours needs an answer of its own, read here from the shipped data rather than from a list in the test.
 */
class SpaceBedsTest {

    private static final Path TYPES =
            Path.of("modules/voidcraft-bootstrap/src/main/resources/data/voidcraft/dimension_type");
    private static final Path LANG =
            Path.of("modules/voidcraft-client/src/main/resources/assets/voidcraft/lang/en_us.json");

    @BeforeAll
    static void bootstrap() {
        VanillaRegistries.bootstrap();
    }

    @Test
    void aBedAnswersInEveryWorldOfOursWhereNobodyCanSleep() throws IOException {
        JsonObject words = json(LANG);
        List<String> silent = new ArrayList<>();
        int worlds = 0;
        try (Stream<Path> types = Files.list(TYPES)) {
            for (Path type : types.sorted().toList()) {
                if (json(type).get("natural").getAsBoolean()) {
                    continue;
                }
                worlds++;
                String name = type.getFileName().toString().replace(".json", "");
                Optional<String> refusal = SpaceBeds.refusal(new ResourceLocation("voidcraft", name));
                if (refusal.isEmpty() || !words.has(refusal.get())) {
                    silent.add(name);
                }
                assertTrue(json(type).get("bed_works").getAsBoolean(), name + ": a bed must never explode here");
            }
        }
        assertTrue(worlds >= 3, "space, Luna and Mars");
        assertEquals(List.of(), silent, "a bed does nothing and says nothing in these worlds");
    }

    @Test
    void vanillaWorldsKeepVanillaBeds() {
        for (String world : List.of("overworld", "the_nether", "the_end")) {
            assertFalse(SpaceBeds.refusal(new ResourceLocation(world)).isPresent(), world);
        }
    }

    private static JsonObject json(Path file) throws IOException {
        return JsonParser.parseString(Files.readString(file)).getAsJsonObject();
    }
}
