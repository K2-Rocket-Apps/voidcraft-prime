package dev.voidcraft.model.celestial;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SkyAppearanceTest {

    @Test
    @DisplayName("the order is pinned, because the ordinal is a byte on the wire: append only")
    void orderIsPinned() {
        assertEquals(
                List.of("default", "star_yellow", "rocky_grey", "rocky_red", "cloudy_pale", "ocean_blue",
                        "gas_tan", "ice_pale", "rock_dark", "dust_grey", "station_steel", "derelict_rust",
                        "ion_current", "vessel_hull"),
                Arrays.stream(SkyAppearance.values()).map(SkyAppearance::id).toList());
    }

    @Test
    @DisplayName("every id is unique lower snake case and round-trips through fromId")
    void idsRoundTrip() {
        Set<String> seen = new HashSet<>();
        for (SkyAppearance appearance : SkyAppearance.values()) {
            assertTrue(appearance.id().matches("[a-z][a-z0-9_]*"), appearance.id());
            assertTrue(seen.add(appearance.id()), "duplicate id " + appearance.id());
            assertEquals(Optional.of(appearance), SkyAppearance.fromId(appearance.id()));
        }
    }

    @Test
    @DisplayName("an unknown id is empty, and so are a null-like or differently cased one")
    void unknownId() {
        assertEquals(Optional.empty(), SkyAppearance.fromId("nope"));
        assertEquals(Optional.empty(), SkyAppearance.fromId(""));
        assertEquals(Optional.empty(), SkyAppearance.fromId("ROCKY_GREY"));
    }

    @Test
    @DisplayName("every kind has a default look, and each is the one the ADR names")
    void defaultFor() {
        assertEquals(SkyAppearance.STAR_YELLOW, SkyAppearance.defaultFor(CelestialKind.STAR));
        assertEquals(SkyAppearance.ROCKY_GREY, SkyAppearance.defaultFor(CelestialKind.PLANET));
        assertEquals(SkyAppearance.ROCKY_GREY, SkyAppearance.defaultFor(CelestialKind.MOON));
        assertEquals(SkyAppearance.DUST_GREY, SkyAppearance.defaultFor(CelestialKind.FIELD));
        assertEquals(SkyAppearance.ROCK_DARK, SkyAppearance.defaultFor(CelestialKind.ASTEROID));
        assertEquals(SkyAppearance.STATION_STEEL, SkyAppearance.defaultFor(CelestialKind.STATION));
        assertEquals(SkyAppearance.DERELICT_RUST, SkyAppearance.defaultFor(CelestialKind.DERELICT));
        assertEquals(SkyAppearance.ION_CURRENT, SkyAppearance.defaultFor(CelestialKind.ANOMALY));
        assertEquals(SkyAppearance.VESSEL_HULL, SkyAppearance.defaultFor(CelestialKind.VESSEL));
        assertEquals(SkyAppearance.DEFAULT, SkyAppearance.defaultFor(CelestialKind.WAYPOINT));
        for (CelestialKind kind : CelestialKind.values()) {
            assertTrue(SkyAppearance.defaultFor(kind) != null, kind + " has no default look");
        }
    }
}
