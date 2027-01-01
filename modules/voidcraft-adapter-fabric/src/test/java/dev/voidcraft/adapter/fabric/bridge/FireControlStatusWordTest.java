package dev.voidcraft.adapter.fabric.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.sensor.SensorMode;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0192: the one status word that tells every Tactical console how many fire-control arrays the ship has and which
 * mode they share, so its keys can light the mode in force.
 */
class FireControlStatusWordTest {

    @Test
    @DisplayName("no array reads as none, one or more agreeing arrays as their count and mode, a mix as no mode")
    void countAndSharedMode() {
        FireControlStatusWord none = FireControlStatusWord.decode(FireControlStatusWord.encode(List.of()));
        assertEquals(0, none.count());
        assertTrue(none.mode().isEmpty());

        FireControlStatusWord two = FireControlStatusWord.decode(
                FireControlStatusWord.encode(List.of(SensorMode.FOCUSED, SensorMode.FOCUSED)));
        assertEquals(2, two.count());
        assertEquals(Optional.of(SensorMode.FOCUSED), two.mode());

        FireControlStatusWord mixed = FireControlStatusWord.decode(
                FireControlStatusWord.encode(List.of(SensorMode.PASSIVE, SensorMode.ACTIVE)));
        assertEquals(2, mixed.count());
        assertTrue(mixed.mode().isEmpty(), "arrays in different modes light no key");
    }

    @Test
    @DisplayName("the word fits a signed short whatever the count")
    void fitsAShort() {
        List<SensorMode> many = java.util.Collections.nCopies(10_000, SensorMode.ACTIVE);
        int word = FireControlStatusWord.encode(many);
        assertTrue(word >= Short.MIN_VALUE && word <= Short.MAX_VALUE);
        assertEquals(FireControlStatusWord.MAX_COUNT, FireControlStatusWord.decode(word).count());
        assertEquals(Optional.of(SensorMode.ACTIVE), FireControlStatusWord.decode(word).mode());
    }
}
