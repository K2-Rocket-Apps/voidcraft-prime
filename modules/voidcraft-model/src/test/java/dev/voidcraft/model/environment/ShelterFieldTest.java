package dev.voidcraft.model.environment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ShelterFieldTest {

    private static final Shelter CRADLE = new Shelter(
            "voidcraft:cradle_field", "Cradle Field deflector screen", ShelterKind.FIELD,
            1_000.0, 0.0, 0.0, 100.0, 1_100.0, 1.0);
    private static final StellarExposure CLOSE =
            new StellarExposure(100.0, 1_000, Optional.empty(), 1.5e10);

    @Test
    @DisplayName("coverage is full inside, zero outside and eases smoothly between")
    void weight() {
        assertEquals(1.0, CRADLE.weight(1_000.0, 0.0, 0.0));
        assertEquals(1.0, CRADLE.weight(1_100.0, 0.0, 0.0));
        assertEquals(0.5, CRADLE.weight(1_600.0, 0.0, 0.0), 1.0e-9);
        assertEquals(0.0, CRADLE.weight(2_100.0, 0.0, 0.0));
        double previous = 1.0;
        for (double x = 1_100.0; x <= 2_100.0; x += 10.0) {
            double now = CRADLE.weight(x, 0.0, 0.0);
            assertTrue(now <= previous && previous - now < 0.02, "no step at " + x);
            previous = now;
        }
    }

    @Test
    @DisplayName("flux eases geometrically to the cap, and the sample says which shelter did it")
    void attenuates() {
        ShelterField field = new ShelterField(List.of(CRADLE));
        StellarExposure inside = field.attenuate(CLOSE, 1_000.0, 0.0, 0.0, 0L);
        assertEquals(1.0, inside.solarMultiples(), 1.0e-9);
        ShelterStatus status = inside.shelter().orElseThrow();
        assertEquals("voidcraft:cradle_field", status.id());
        assertEquals("Cradle Field deflector screen", status.label());
        assertEquals(1_000, status.coveragePermille());
        assertEquals(100.0, status.unshelteredSolar());
        assertEquals(CLOSE.radiationIndexPermille(), inside.radiationIndexPermille());

        StellarExposure edge = field.attenuate(CLOSE, 1_600.0, 0.0, 0.0, 0L);
        assertEquals(10.0, edge.solarMultiples(), 1.0e-6);
        assertEquals(500, edge.shelter().orElseThrow().coveragePermille());
    }

    @Test
    @DisplayName("open space and faint light are untouched")
    void untouched() {
        ShelterField field = new ShelterField(List.of(CRADLE));
        assertSame(CLOSE, field.attenuate(CLOSE, 5_000.0, 0.0, 0.0, 0L));
        StellarExposure faint = new StellarExposure(0.4, 1_000, Optional.empty(), 0.0);
        assertSame(faint, field.attenuate(faint, 1_000.0, 0.0, 0.0, 0L));
        assertSame(StellarExposure.NONE, field.attenuate(StellarExposure.NONE, 1_000.0, 0.0, 0.0, 0L));
        assertSame(CLOSE, ExposureAttenuator.NONE.attenuate(CLOSE, 1_000.0, 0.0, 0.0, 0L));
    }

    @Test
    @DisplayName("where shelters overlap, the one that screens most wins")
    void strongestWins() {
        Shelter weak = new Shelter("voidcraft:weak", "weak", ShelterKind.STATION,
                1_000.0, 0.0, 0.0, 100.0, 200.0, 20.0);
        StellarExposure result = new ShelterField(List.of(weak, CRADLE)).attenuate(CLOSE, 1_000.0, 0.0, 0.0, 0L);
        assertEquals("voidcraft:cradle_field", result.shelter().orElseThrow().id());
    }

    @Test
    @DisplayName("a shelter must have an inner radius inside its outer and a positive cap")
    void validated() {
        assertThrows(IllegalArgumentException.class,
                () -> new Shelter("a:b", "x", ShelterKind.FIELD, 0, 0, 0, 200.0, 100.0, 1.0));
        assertThrows(IllegalArgumentException.class,
                () -> new Shelter("a:b", "x", ShelterKind.FIELD, 0, 0, 0, 10.0, 100.0, 0.0));
        assertThrows(IllegalArgumentException.class,
                () -> new Shelter("", "x", ShelterKind.FIELD, 0, 0, 0, 10.0, 100.0, 1.0));
    }
}
