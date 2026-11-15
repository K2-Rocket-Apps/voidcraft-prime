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
        assertTrue(TransporterRules.DEFAULTS.noTransportReactorRooms(), "D-12: a reactor room is no_transport");
        org.junit.jupiter.api.Assertions.assertFalse(TransporterRules.parse(Map.of(
                "boarding.no_transport_reactor_rooms", "false")).noTransportReactorRooms());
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

    @org.junit.jupiter.api.Test
    @org.junit.jupiter.api.DisplayName("involuntary is off in and out of a match, and into vacuum, unless turned on")
    void involuntaryByMode() {
        org.junit.jupiter.api.Assertions.assertFalse(TransporterRules.DEFAULTS.involuntaryNow(false));
        org.junit.jupiter.api.Assertions.assertFalse(TransporterRules.DEFAULTS.involuntaryNow(true));
        org.junit.jupiter.api.Assertions.assertFalse(TransporterRules.DEFAULTS.involuntaryVacuum());
        TransporterRules rules = TransporterRules.parse(java.util.Map.of("involuntary", "true",
                "involuntary.match", "true", "involuntary.vacuum", "true"));
        org.junit.jupiter.api.Assertions.assertTrue(rules.involuntaryNow(false));
        org.junit.jupiter.api.Assertions.assertTrue(rules.involuntaryNow(true));
        org.junit.jupiter.api.Assertions.assertTrue(rules.involuntaryVacuum());
        org.junit.jupiter.api.Assertions.assertFalse(TransporterRules.parse(java.util.Map.of("involuntary", "true"))
                .involuntaryNow(true), "on outside a match does not turn it on in one");
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> TransporterRules.parse(java.util.Map.of("involuntary.vacuum", "yes")));
    }
}
