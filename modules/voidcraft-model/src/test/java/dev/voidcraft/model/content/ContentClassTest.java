package dev.voidcraft.model.content;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.celestial.CelestialKind;
import dev.voidcraft.model.celestial.SkyAppearance;
import java.util.Arrays;
import java.util.List;
import java.util.OptionalLong;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ContentClassTest {

    @Test
    @DisplayName("the order is pinned and append only: ASTEROID, STATION, DERELICT")
    void orderIsPinned() {
        assertEquals(List.of("ASTEROID", "STATION", "DERELICT"),
                Arrays.stream(ContentClass.values()).map(Enum::name).toList());
    }

    @Test
    @DisplayName("each class is told to a client as the celestial kind of the same name")
    void celestialKind() {
        assertEquals(CelestialKind.ASTEROID, ContentClass.ASTEROID.celestialKind());
        assertEquals(CelestialKind.STATION, ContentClass.STATION.celestialKind());
        assertEquals(CelestialKind.DERELICT, ContentClass.DERELICT.celestialKind());
    }

    @Test
    @DisplayName("a station or derelict needs 16 m to hold its own ring, a rock needs one metre")
    void minimumRadius() {
        assertEquals(1, ContentClass.ASTEROID.minimumRadiusMetres());
        assertEquals(16, ContentClass.STATION.minimumRadiusMetres());
        assertEquals(16, ContentClass.DERELICT.minimumRadiusMetres());
    }

    @Test
    @DisplayName("a type whose smallest object is below its class's minimum is refused")
    void typeBelowClassMinimum() {
        CelestialKey key = new CelestialKey("voidcraft", "t");
        assertThrows(IllegalArgumentException.class, () -> new ContentType(
                key, ContentClass.STATION, 15, 40, SkyAppearance.STATION_STEEL, 4_000, OptionalLong.empty()));
        assertThrows(IllegalArgumentException.class, () -> new ContentType(
                key, ContentClass.DERELICT, 8, 40, SkyAppearance.DERELICT_RUST, 4_000, OptionalLong.empty()));
        assertEquals(16, new ContentType(key, ContentClass.STATION, 16, 40, SkyAppearance.STATION_STEEL, 4_000,
                OptionalLong.empty())
                .minRadiusMetres());
        assertTrue(new ContentType(key, ContentClass.ASTEROID, 1, 4, SkyAppearance.ROCK_DARK, 4_000,
                OptionalLong.empty())
                .minRadiusMetres() == 1);
    }

    @Test
    @DisplayName("a loot stack names an item and one to 64 of it")
    void lootStack() {
        assertEquals(64, new LootStack("minecraft:iron_ingot", 64).count());
        assertThrows(IllegalArgumentException.class, () -> new LootStack("minecraft:iron_ingot", 0));
        assertThrows(IllegalArgumentException.class, () -> new LootStack("minecraft:iron_ingot", 65));
        assertThrows(IllegalArgumentException.class, () -> new LootStack("iron_ingot", 1));
        assertThrows(NullPointerException.class, () -> new LootStack(null, 1));
    }
}
