package dev.voidcraft.adapter.fabric.client.navigation;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/** Issue #43: a sighted body the star map has not named yet is named from its key. */
class CelestialSightingTest {

    @Test
    void aKeyPathReadsAsAName() {
        assertEquals("Alpha Centauri", CelestialSighting.pretty("alpha_centauri"));
        assertEquals("Earth", CelestialSighting.pretty("sol/earth"));
        assertEquals("Sol", CelestialSighting.pretty("sol"));
        assertEquals("Ring Belt", CelestialSighting.pretty("sol/ring-belt"));
    }
}
