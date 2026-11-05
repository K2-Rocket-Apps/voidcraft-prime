package dev.voidcraft.model.transporter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import org.junit.jupiter.api.Test;

class TransporterRulesTest {

    @Test
    void anEmptyFileIsTheDefaultsAndEveryKeyIsRead() {
        assertEquals(TransporterRules.DEFAULTS, TransporterRules.parse(Map.of()));
        TransporterRules rules = TransporterRules.parse(Map.of("version", "1", "boarding", "on",
                "boarding.match", "OPPOSING_SIDES", "involuntary", "true", "involuntary.warning_ticks", "80"));
        assertEquals(TransporterRules.Boarding.ON, rules.boarding());
        assertEquals(TransporterRules.Boarding.OPPOSING_SIDES, rules.matchBoarding());
        assertTrue(rules.involuntary());
        assertEquals(80, rules.involuntaryWarningTicks());
    }

    @Test
    void anUnknownKeyABadValueAWarningUnderTheFloorAndAnotherVersionAreRefusedByName() {
        assertTrue(assertThrows(IllegalArgumentException.class, () -> TransporterRules.parse(Map.of("boardin", "ON")))
                .getMessage().contains("boardin"));
        assertTrue(assertThrows(IllegalArgumentException.class,
                () -> TransporterRules.parse(Map.of("boarding", "sometimes"))).getMessage().contains("boarding"));
        assertThrows(IllegalArgumentException.class,
                () -> TransporterRules.parse(Map.of("involuntary.warning_ticks", "47")));
        assertThrows(IllegalArgumentException.class, () -> TransporterRules.parse(Map.of("version", "2")));
        assertThrows(IllegalArgumentException.class, () -> TransporterRules.parse(Map.of("involuntary", "maybe")));
    }
}
