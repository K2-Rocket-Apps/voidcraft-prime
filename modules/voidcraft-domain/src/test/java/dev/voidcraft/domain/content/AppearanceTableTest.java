package dev.voidcraft.domain.content;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.celestial.CelestialKind;
import dev.voidcraft.model.celestial.SkyAppearance;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class AppearanceTableTest {

    private static final CelestialKey EARTH = new CelestialKey("voidcraft", "sol/earth");
    private static final CelestialKey MARS = new CelestialKey("voidcraft", "sol/mars");

    @Test
    @DisplayName("with no entry a body gets the default look for its kind")
    void defaultsByKind() {
        AppearanceTable table = new AppearanceTable();
        assertEquals(SkyAppearance.ROCKY_GREY, table.of(EARTH, CelestialKind.PLANET));
        assertEquals(SkyAppearance.STAR_YELLOW, table.of(EARTH, CelestialKind.STAR));
    }

    @Test
    @DisplayName("an entry overrides the default, for that key only")
    void entryOverrides() {
        AppearanceTable table = new AppearanceTable();
        table.replace(Map.of(EARTH, SkyAppearance.OCEAN_BLUE));
        assertEquals(SkyAppearance.OCEAN_BLUE, table.of(EARTH, CelestialKind.PLANET));
        assertEquals(SkyAppearance.ROCKY_GREY, table.of(MARS, CelestialKind.PLANET));
    }

    @Test
    @DisplayName("replace discards the previous table, and a later edit of the argument cannot change it")
    void replaceIsWholeAndCopied() {
        AppearanceTable table = new AppearanceTable();
        Map<CelestialKey, SkyAppearance> source = new HashMap<>(Map.of(EARTH, SkyAppearance.OCEAN_BLUE));
        table.replace(source);
        source.put(MARS, SkyAppearance.ROCKY_RED);
        assertEquals(SkyAppearance.ROCKY_GREY, table.of(MARS, CelestialKind.PLANET));
        table.replace(Map.of(MARS, SkyAppearance.ROCKY_RED));
        assertEquals(SkyAppearance.ROCKY_GREY, table.of(EARTH, CelestialKind.PLANET));
        assertEquals(SkyAppearance.ROCKY_RED, table.of(MARS, CelestialKind.PLANET));
    }
}
