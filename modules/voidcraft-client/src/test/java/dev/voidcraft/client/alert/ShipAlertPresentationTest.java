package dev.voidcraft.client.alert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.bridge.AlertPalette;
import dev.voidcraft.contract.alert.ShipAlertEntry;
import dev.voidcraft.contract.alert.ShipAlertProjection;
import dev.voidcraft.model.alert.ShipAlertKind;
import dev.voidcraft.model.alert.ShipAlertSubject;
import dev.voidcraft.model.bridge.AlertLevel;
import dev.voidcraft.model.shield.ShieldRegion;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Issue #161: {@link AccessibilityConfig} honoured once, in {@link ShipAlertPresentation}. */
class ShipAlertPresentationTest {

    private static final AccessibilityConfig DEFAULTS = AccessibilityConfig.defaults();

    @Test
    @DisplayName("the text alternative spells every row's severity, so colour is never the only channel")
    void textAlternativeSpellsSeverity() {
        ShipAlertPresentation.Frame on = new ShipAlertPresentation().frame(display(), DEFAULTS, 0L);
        assertTrue(on.rows().stream().allMatch(ShipAlertPresentation.Row::spellLevel));
        assertEquals("voidcraft.alert.critical", on.rows().get(0).levelKey());
        assertEquals("voidcraft.alert.critical", on.shipLevelKey(), "the header always carries the word");

        AccessibilityConfig off = new AccessibilityConfig(false, false, false, 1.0, false, false);
        assertFalse(new ShipAlertPresentation().frame(display(), off, 0L).rows().get(0).spellLevel());
    }

    @Test
    @DisplayName("a colour-safe viewer gets the colour-safe ramp, from the palette the consoles use")
    void colourSafePalette() {
        AccessibilityConfig safe = new AccessibilityConfig(false, false, false, 1.0, true, true);
        ShipAlertPresentation.Frame frame = new ShipAlertPresentation().frame(display(), safe, 0L);

        assertEquals(AlertPalette.levelArgb(AlertLevel.CRITICAL.ordinal(), safe), frame.rows().get(0).colorArgb());
        assertNotEquals(
                AlertPalette.levelArgb(AlertLevel.CRITICAL.ordinal(), DEFAULTS), frame.rows().get(0).colorArgb());
    }

    @Test
    @DisplayName("critical pulses; a reduced-flash viewer gets it steady at full strength, not dropped")
    void flashReducedIsSteady() {
        AccessibilityConfig reduced = new AccessibilityConfig(false, true, false, 1.0, false, true);
        double min = 1.0;
        for (long tick = 0; tick < ShipAlertPresentation.PULSE_TICKS; tick++) {
            min = Math.min(min, ShipAlertPresentation.headerIntensity(AlertLevel.CRITICAL, DEFAULTS, tick));
            assertEquals(1.0, ShipAlertPresentation.headerIntensity(AlertLevel.CRITICAL, reduced, tick));
        }
        assertTrue(min < 0.5, "the default viewer's header pulses");
        assertEquals(1.0, ShipAlertPresentation.headerIntensity(AlertLevel.WARNING, DEFAULTS, 3L));
    }

    @Test
    @DisplayName("a new row slides in; a reduced-motion viewer gets it in place at once")
    void motionReducedDoesNotSlide() {
        AccessibilityConfig still = new AccessibilityConfig(true, false, false, 1.0, false, true);
        ShipAlertPresentation moving = new ShipAlertPresentation();
        ShipAlertPresentation fixed = new ShipAlertPresentation();

        assertTrue(moving.frame(display(), DEFAULTS, 100L).rows().get(0).slidePixels() > 0);
        assertEquals(0, moving.frame(display(), DEFAULTS, 100L + ShipAlertPresentation.SLIDE_TICKS)
                .rows().get(0).slidePixels());
        assertEquals(0, fixed.frame(display(), still, 100L).rows().get(0).slidePixels());
    }

    @Test
    @DisplayName("counts, subjects and roll-ups reach the frame as data, not text")
    void countsSubjectsAndRollUps() {
        ShipAlertPresentation.Frame frame = new ShipAlertPresentation().frame(display(), DEFAULTS, 0L);

        assertEquals(ShipAlertKind.SHIELDS_HIT.translationKey(), frame.rows().get(1).kindKey());
        assertEquals(12, frame.rows().get(1).count());
        assertEquals("voidcraft.shields.region.port", frame.rows().get(1).subject().orElseThrow().key());
        assertEquals(2, frame.hidden());
    }

    @Test
    @DisplayName("an alert cue's volume goes through the one accessibility volume path")
    void cueVolumeUsesTheSingleVolumePath() {
        AccessibilityConfig quiet = new AccessibilityConfig(false, false, false, 0.25, false, true);
        for (AlertLevel level : List.of(AlertLevel.CAUTION, AlertLevel.WARNING, AlertLevel.CRITICAL)) {
            AlertCue cue = AlertCue.forLevel(level);
            assertEquals(cue.baseVolume() * 0.25, quiet.scaleVolume(cue.baseVolume()), 1e-9);
            assertTrue(cue.eventPath().startsWith("alert."));
        }
        assertTrue(AlertCue.CRITICAL_KLAXON.baseVolume() > AlertCue.CAUTION_CHIME.baseVolume());
    }

    private static ShipAlertBoard.Display display() {
        return new ShipAlertBoard.Display(ShipAlertProjection.Scope.STATION, AlertLevel.CRITICAL, List.of(
                new ShipAlertEntry(ShipAlertKind.SHIELDS_COLLAPSED, AlertLevel.CRITICAL,
                        Optional.of(ShipAlertSubject.region(ShieldRegion.AFT)), 1, true, 0),
                new ShipAlertEntry(ShipAlertKind.SHIELDS_HIT, AlertLevel.CAUTION,
                        Optional.of(ShipAlertSubject.region(ShieldRegion.PORT)), 12, false, 40)), 2);
    }
}
