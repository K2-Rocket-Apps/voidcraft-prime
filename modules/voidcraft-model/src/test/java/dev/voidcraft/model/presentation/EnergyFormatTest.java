package dev.voidcraft.model.presentation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** ADR-0174 §4: the values the five classes put on a console read whole, compact and untruncated. */
class EnergyFormatTest {

    @Test
    void smallValuesAreShownWhole() {
        assertEquals("0 W", EnergyFormat.watts(0));
        assertEquals("999 W", EnergyFormat.watts(999));
        assertEquals("9,999 EU", EnergyFormat.energy(9_999));
    }

    @Test
    void theFiveClassesLargestValuesReadCompactly() {
        // A strategic emitter's overcharged face, a ten-million-EU region, a strategic core and a 1.5 GW network.
        assertEquals("375 kEU", EnergyFormat.energy(375_000));
        assertEquals("10 MEU", EnergyFormat.energy(10_000_000));
        assertEquals("16.4 kW", EnergyFormat.watts(16_384));
        assertEquals("65.5 kW", EnergyFormat.watts(65_536));
        assertEquals("1.5 GW", EnergyFormat.watts(1_500_000_000L));
        assertEquals("2.1 GW", EnergyFormat.watts(Integer.MAX_VALUE));
    }

    @Test
    void roundingThatReachesAThousandMovesUpAUnit() {
        assertEquals("1 MW", EnergyFormat.watts(999_950));
        assertEquals("999.9 kW", EnergyFormat.watts(999_949));
        assertEquals("10 kW", EnergyFormat.watts(10_000));
    }

    @Test
    void negativeAndExtremeValuesNeverThrowOrTruncate() {
        assertEquals("-375 kEU", EnergyFormat.energy(-375_000));
        String largest = EnergyFormat.energy(Long.MAX_VALUE);
        assertEquals("9.2 EEU", largest);
        String smallest = EnergyFormat.energy(Long.MIN_VALUE);
        assertEquals("-9.2 EEU", smallest);
        for (long value = 1; value > 0 && value < Long.MAX_VALUE / 7; value *= 7) {
            String text = EnergyFormat.watts(value);
            assertTrue(text.length() <= 9, value + " formats in a console column: " + text);
        }
    }

    @Test
    void groupedSeparatesThousands() {
        assertEquals("250,000", EnergyFormat.grouped(250_000));
        assertEquals("-1,024", EnergyFormat.grouped(-1_024));
    }
}
