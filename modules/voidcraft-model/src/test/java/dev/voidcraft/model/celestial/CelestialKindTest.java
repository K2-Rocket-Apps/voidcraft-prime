package dev.voidcraft.model.celestial;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class CelestialKindTest {

    @Test
    @DisplayName("the order is pinned: space.dat and the sky wire write the ordinal, so append only")
    void orderIsPinned() {
        assertEquals(
                List.of("STAR", "PLANET", "MOON", "FIELD", "STATION", "WAYPOINT", "ASTEROID", "DERELICT",
                        "ANOMALY", "VESSEL"),
                Arrays.stream(CelestialKind.values()).map(Enum::name).toList());
    }
}
