package dev.voidcraft.bootstrap.space;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.voidcraft.model.content.ObjectGeneration;
import dev.voidcraft.model.content.SlabBand;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** ADR-0113: the dimension the mod ships agrees with the newest band, and cannot silently corrupt a saved world. */
class SpaceDimensionTypeTest {

    /**
     * Every dimension type {@code voidcraft:space} has shipped, including the one this build ships, as {minY, height}.
     * A change to the type adds the new one here in the same commit; the entry equal to the shipped type is skipped by
     * the tests that compare the shipped type with the others.
     */
    private static final List<int[]> SHIPPED_TYPES = List.of(new int[] {-64, 384}, new int[] {-384, 1_024});

    private static JsonObject shipped() throws IOException {
        try (InputStream in = SpaceDimensionTypeTest.class
                .getResourceAsStream("/data/voidcraft/dimension_type/space.json")) {
            return JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }

    /** The longs one chunk's heightmap packs into: 256 values of ceil(log2(height + 1)) bits, none spanning a long. */
    private static int packedLongs(int height) {
        int bits = 32 - Integer.numberOfLeadingZeros(height);
        return (256 + (64 / bits) - 1) / (64 / bits);
    }

    @Test
    @DisplayName("the shipped type is exactly the newest band: min_y, height and logical_height")
    void agreesWithTheNewestBand() throws IOException {
        SlabBand latest = SlabBand.forGeneration(ObjectGeneration.LATEST).orElseThrow();
        JsonObject type = shipped();
        assertEquals(latest.minY(), type.get("min_y").getAsInt());
        assertEquals(latest.height(), type.get("height").getAsInt());
        assertEquals(latest.height(), type.get("logical_height").getAsInt());
    }

    @Test
    @DisplayName("every implemented generation's band lies inside the shipped dimension, so no saved world is cut")
    void everyBandFits() throws IOException {
        JsonObject type = shipped();
        int minY = type.get("min_y").getAsInt();
        int top = minY + type.get("height").getAsInt();
        for (int generation = 1; generation <= ObjectGeneration.LATEST; generation++) {
            SlabBand band = SlabBand.forGeneration(generation).orElseThrow();
            assertTrue(band.containedIn(minY, top), band.describe() + " is not inside y " + minY + " to " + (top - 1));
        }
        for (int[] earlier : SHIPPED_TYPES) {
            assertTrue(earlier[0] >= minY && earlier[0] + earlier[1] <= top,
                    "an earlier dimension type (y " + earlier[0] + ", height " + earlier[1]
                            + ") is not inside this one");
        }
    }

    @Test
    @DisplayName("Minecraft 1.20.1's rules for a dimension type hold, as booted: multiples of 16, ranges, sum")
    void minecraftAcceptsIt() throws IOException {
        JsonObject type = shipped();
        int minY = type.get("min_y").getAsInt();
        int height = type.get("height").getAsInt();
        assertEquals(0, minY % 16);
        assertEquals(0, height % 16);
        assertTrue(height >= 16 && height <= 4_064);
        assertTrue(minY >= -2_032 && minY <= 2_031);
        assertTrue(minY + height <= 2_032);
        assertTrue(type.get("logical_height").getAsInt() <= height);
    }

    @Test
    @DisplayName("savedHeightmapsCannotBeMisread: the packed length differs from every earlier type's")
    void savedHeightmapsCannotBeMisread() throws IOException {
        JsonObject type = shipped();
        int height = type.get("height").getAsInt();
        int minY = type.get("min_y").getAsInt();
        boolean listed = false;
        for (int[] earlier : SHIPPED_TYPES) {
            if (earlier[0] == minY && earlier[1] == height) {
                listed = true;
                continue;
            }
            assertNotEquals(packedLongs(earlier[1]), packedLongs(height),
                    "height " + height + " packs a chunk's heightmap into the same " + packedLongs(height)
                            + " longs as height " + earlier[1] + ". Minecraft then reads the old bytes as if they were"
                            + " the new ones, without a warning, and every saved height is wrong (ADR-0113 D5:"
                            + " 1,024 to 2,047 and 2,048 to 4,064 both pack to 52 longs at different widths). Choose a"
                            + " height with another length, or ship a heightmap re-prime with the change.");
        }
        assertTrue(listed, "the shipped type (min_y " + minY + ", height " + height + ") is not in SHIPPED_TYPES:"
                + " add it"
                + " in the same commit, so the next change is compared with it");
    }

    @Test
    @DisplayName("the packing formula agrees with what the server measured: 37 longs at 384 and 52 at 1,024")
    void formulaMatchesTheMeasurement() {
        assertEquals(37, packedLongs(384));
        assertEquals(52, packedLongs(1_024));
        assertEquals(52, packedLongs(2_096));
    }
}
