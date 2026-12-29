package dev.voidcraft.bootstrap.planet;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.voidcraft.model.helm.AssistGains;
import dev.voidcraft.model.planet.PlanetProfile;
import dev.voidcraft.model.planet.PlanetProfiles;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

/**
 * ADR-0176 D6: {@code PlanetProfiles} is the one table. The data files Minecraft and Valkyrien Skies read for each
 * surface world must say the same thing, or ships and players would feel different gravity in one world.
 */
class PlanetDataTest {

    private static final Path DATA = Path.of("modules/voidcraft-bootstrap/src/main/resources/data");

    private static JsonObject json(Path file) throws Exception {
        return JsonParser.parseString(Files.readString(file)).getAsJsonObject();
    }

    @Test
    void valkyrienSkiesGravityMatchesEachProfile() throws Exception {
        for (PlanetProfile p : PlanetProfiles.all()) {
            JsonObject vs = json(DATA.resolve("valkyrienskies/vs_dimension_parameters/voidcraft_" + p.id() + ".json"));
            assertEquals("minecraft:dimension:voidcraft:" + p.id(), vs.get("dimensionId").getAsString());
            assertEquals(-p.gravityFactor() * AssistGains.GRAVITY_METRES_PER_SECOND_SQUARED,
                    vs.getAsJsonArray("gravity").get(1).getAsDouble(), 1e-9, p.id());
            assertEquals(0.0, vs.getAsJsonArray("gravity").get(0).getAsDouble());
            assertEquals(0.0, vs.getAsJsonArray("gravity").get(2).getAsDouble());
        }
    }

    @Test
    void eachDimensionTypeIsAsTallAsItsProfile() throws Exception {
        for (PlanetProfile p : PlanetProfiles.all()) {
            JsonObject type = json(DATA.resolve("voidcraft/dimension_type/" + p.id() + ".json"));
            assertEquals(p.minY(), type.get("min_y").getAsInt(), p.id());
            assertEquals(p.height(), type.get("height").getAsInt(), p.id());
            JsonObject dimension = json(DATA.resolve("voidcraft/dimension/" + p.id() + ".json"));
            assertEquals("voidcraft:" + p.id(), dimension.get("type").getAsString());
            JsonObject generator = dimension.getAsJsonObject("generator");
            assertEquals("voidcraft:planet", generator.get("type").getAsString());
            assertEquals(p.id(), generator.get("profile").getAsString());
        }
    }

    @Test
    void eachSurfaceHasASkyOfItsOwn() throws Exception {
        // "minecraft:overworld" brings Earth's clouds and sunrise with it. The client registers each surface's own
        // effects under the surface's own id (PlanetSurfaceEffects), and reads an id nobody registered as Earth's.
        for (PlanetProfile p : PlanetProfiles.all()) {
            JsonObject type = json(DATA.resolve("voidcraft/dimension_type/" + p.id() + ".json"));
            assertEquals("voidcraft:" + p.id(), type.get("effects").getAsString());
        }
    }

    @Test
    void everyProfileIsDrawnInSpaceAtItsProfilesDrawnHalfExtent() throws Exception {
        // ADR-0176 D1: a ship over a point in space lands on that point. Mars is drawn at its surface size; Luna is
        // drawn smaller and mapped onto her full surface (D5a, option 1).
        JsonObject pack = json(DATA.resolve("voidcraft/space/default-pack.json"));
        long compression = pack.getAsJsonArray("systems").get(0).getAsJsonObject()
                .get("metres_per_world_metre").getAsLong();
        assertEquals(PlanetProfiles.MARS.radiusBlocks(), PlanetProfiles.MARS.drawnRadius(), 0.0);
        assertEquals(1_000, PlanetProfiles.LUNA.drawnRadius(), 0.0);
        int found = 0;
        for (var element : pack.getAsJsonArray("bodies")) {
            JsonObject body = element.getAsJsonObject();
            for (var p : PlanetProfiles.all()) {
                if (body.get("id").getAsString().equals(p.body().toString())) {
                    assertEquals(p.drawnRadius() * compression, body.get("visual_radius_m").getAsDouble(), 0.0,
                            p.id());
                    found++;
                }
            }
        }
        assertEquals(PlanetProfiles.all().size(), found, "every profile's body is in the default pack");
    }
}
