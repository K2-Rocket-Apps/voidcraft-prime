package dev.voidcraft.adapter.fabric.farhull;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The block colour file is read line by line, and nothing in it can stop the far hulls: a damaged line falls back to
 * the map's colour for its block alone, and a file that is missing or cannot be read to the map's for every block.
 */
@DisplayName("the far hulls' block colour file")
class FabricFarHullColourFileTest {

    private static InputStream file(String text) {
        return new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    @DisplayName("gives each block its colour, and leaves out comments and blank lines")
    void goodLines() {
        List<String> fellBack = new ArrayList<>();
        Map<String, Integer> colours = FabricFarHullTints.colours(file("# a comment\n\nminecraft\\:stone=7e7e7e\n"
                + "voidcraft\\:hull_plate = 5d6067 \r\n"), fellBack);
        assertEquals(Map.of("minecraft:stone", 0x7e7e7e, "voidcraft:hull_plate", 0x5d6067), colours);
        assertEquals(List.of(), fellBack);
    }

    @Test
    @DisplayName("skips a damaged line and keeps the rest, and names it")
    void damagedLines() {
        List<String> fellBack = new ArrayList<>();
        Map<String, Integer> colours = FabricFarHullTints.colours(file("minecraft\\:stone=7e7e7e\n"
                + "minecraft\\:dirt=brown\n" + "minecraft\\:sand\n" + "minecraft\\:gravel=\n"
                + "minecraft\\:clay=ffffffffff\n" + "=123456\n" + "minecraft\\:\\uZZZZ=101010\n"
                + "minecraft\\:snow=f0f0f0\n"), fellBack);
        assertEquals(Map.of("minecraft:stone", 0x7e7e7e, "minecraft:snow", 0xf0f0f0), colours);
        assertEquals(6, fellBack.size(), "each damaged line is named: " + fellBack);
        assertTrue(fellBack.get(0).contains("line 2"), fellBack.get(0));
    }

    @Test
    @DisplayName("keeps a colour to its 24 bits, so a long one cannot light a block")
    void masked() {
        Map<String, Integer> colours = FabricFarHullTints.colours(file("minecraft\\:stone=17e7e7e\n"),
                new ArrayList<>());
        assertEquals(0x7e7e7e, colours.get("minecraft:stone"));
    }

    @Test
    @DisplayName("is empty when the file is missing, and says so")
    void missing() {
        List<String> fellBack = new ArrayList<>();
        assertEquals(Map.of(), FabricFarHullTints.colours(null, fellBack));
        assertEquals(1, fellBack.size());
    }

    @Test
    @DisplayName("is empty when the file cannot be read, and says so")
    void unreadable() {
        List<String> fellBack = new ArrayList<>();
        InputStream broken = new InputStream() {
            private int given;

            @Override
            public int read() throws IOException {
                if (given < 24) {
                    return "minecraft\\:stone=7e7e7e\n".charAt(given++);
                }
                throw new IOException("the disk went away");
            }
        };
        assertEquals(Map.of(), FabricFarHullTints.colours(broken, fellBack));
        assertEquals(1, fellBack.size());
        assertTrue(fellBack.get(0).contains("the disk went away"), fellBack.get(0));
    }

    @Test
    @DisplayName("the file that ships reads with no line refused")
    void theShippedFile() {
        List<String> fellBack = new ArrayList<>();
        Map<String, Integer> colours = FabricFarHullTints.colours(
                FabricFarHullTints.class.getResourceAsStream("/voidcraft/far-hull-colours.properties"), fellBack);
        assertEquals(List.of(), fellBack);
        assertTrue(colours.size() > 1_000, "blocks read: " + colours.size());
    }
}
