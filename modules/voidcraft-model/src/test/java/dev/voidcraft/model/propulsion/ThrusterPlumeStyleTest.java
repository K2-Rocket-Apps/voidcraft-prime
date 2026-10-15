package dev.voidcraft.model.propulsion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ThrusterPlumeStyleTest {

    @Test
    @DisplayName("every actuator class has a style and it names itself")
    void everyClassHasAStyle() {
        for (ActuatorClass actuatorClass : ActuatorClass.values()) {
            ThrusterPlumeStyle style = ThrusterPlumeStyle.forClass(actuatorClass);
            assertSame(actuatorClass, style.actuatorClass());
        }
    }

    @Test
    @DisplayName("a main engine is heavier than a maneuvering thruster on every axis that reads")
    void mainEngineIsHeavierThanAThruster() {
        ThrusterPlumeStyle engine = ThrusterPlumeStyle.mainEngineDefaults();
        ThrusterPlumeStyle thruster = ThrusterPlumeStyle.maneuveringDefaults();

        assertTrue(engine.coreHalfWidthMetres() > thruster.coreHalfWidthMetres());
        assertTrue(engine.maxLengthMetres() > thruster.maxLengthMetres());
        assertTrue(engine.lodAggregateMetres() > thruster.lodAggregateMetres());
    }

    @Test
    @DisplayName("plume length tracks the authoritative magnitude between its bounds")
    void lengthTracksMagnitude() {
        ThrusterPlumeStyle style = ThrusterPlumeStyle.mainEngineDefaults();

        assertEquals(style.minLengthMetres(), style.lengthFor(0.0), 1e-9);
        assertEquals(style.maxLengthMetres(), style.lengthFor(1.0), 1e-9);
        assertTrue(style.lengthFor(0.25) < style.lengthFor(0.75));
    }

    @Test
    @DisplayName("an out-of-range intensity is clamped rather than producing an unbounded plume")
    void lengthClampsOutOfRangeIntensity() {
        ThrusterPlumeStyle style = ThrusterPlumeStyle.mainEngineDefaults();

        assertEquals(style.minLengthMetres(), style.lengthFor(-4.0), 1e-9);
        assertEquals(style.maxLengthMetres(), style.lengthFor(9.0), 1e-9);
        assertEquals(style.minLengthMetres(), style.lengthFor(Double.NaN), 1e-9);
    }

    @Test
    @DisplayName("the core sits inside the glow and stays the brighter layer")
    void coreSitsInsideAGlowAndStaysBrighter() {
        for (ActuatorClass actuatorClass : ActuatorClass.values()) {
            ThrusterPlumeStyle style = ThrusterPlumeStyle.forClass(actuatorClass);
            assertTrue(style.glowHalfWidthMetres() > style.coreHalfWidthMetres());
            assertTrue(style.glowAlphaScale() < style.coreAlphaScale());
        }
    }

    @Test
    @DisplayName("a style that inverts the core and the glow is refused")
    void invertedLayersAreRefused() {
        assertThrows(IllegalArgumentException.class, () -> new ThrusterPlumeStyle(
                ActuatorClass.MAIN_ENGINE, 0.5, 0.4, 0.25, 1.0, 4.0,
                0xFFFFFFFF, 0xFF7FC4FF, 0xFFFFA23C, 1.0, 0.5, 64.0));
    }

    @Test
    @DisplayName("a style whose minimum length is not below its maximum is refused")
    void invertedLengthsAreRefused() {
        assertThrows(IllegalArgumentException.class, () -> new ThrusterPlumeStyle(
                ActuatorClass.MAIN_ENGINE, 0.2, 2.0, 0.25, 4.0, 4.0,
                0xFFFFFFFF, 0xFF7FC4FF, 0xFFFFA23C, 1.0, 0.5, 64.0));
    }

    @Test
    @DisplayName("a style may not keep drawing past the radius a server tells a client about")
    void lodThresholdStaysInsideTheInterestRadius() {
        assertThrows(IllegalArgumentException.class, () -> new ThrusterPlumeStyle(
                ActuatorClass.MAIN_ENGINE, 0.2, 2.0, 0.25, 1.0, 4.0,
                0xFFFFFFFF, 0xFF7FC4FF, 0xFFFFA23C, 1.0, 0.5,
                ThrusterPlumeStyle.MAX_DRAW_METRES));
    }

    @Test
    @DisplayName("the per-frame quad ceiling is derived from the caps, so the two cannot drift")
    void quadCeilingIsDerivedFromTheCaps() {
        assertEquals(
                ThrusterPlumeStyle.MAX_PLUMES_TOTAL * ThrusterPlumeStyle.QUADS_PER_PLUME,
                ThrusterPlumeStyle.MAX_QUADS_PER_FRAME);
        assertTrue(ThrusterPlumeStyle.MAX_PLUMES_PER_SHIP < ThrusterPlumeStyle.MAX_PLUMES_TOTAL);
        assertTrue(ThrusterPlumeStyle.AGGREGATE_GLOWS_PER_SHIP
                < ThrusterPlumeStyle.MAX_PLUMES_PER_SHIP);
    }

    @Test
    @DisplayName("a plume starts clear of the block its actuator sits in")
    void plumeStartsClearOfItsBlock() {
        // Half a block plus a margin: the published position is a cell centre, and the renderer
        // disables depth writes rather than the depth test, so anything at the centre is inside
        // the block and occluded by it.
        assertTrue(ThrusterPlumeStyle.NOZZLE_OFFSET_METRES > 0.5);
        assertTrue(ThrusterPlumeStyle.NOZZLE_OFFSET_METRES
                < ThrusterPlumeStyle.maneuveringDefaults().minLengthMetres() * 2.0);
    }

    @Test
    @DisplayName("an impaired actuator is a different colour from a healthy one")
    void impairedGlowIsDistinct() {
        for (ActuatorClass actuatorClass : ActuatorClass.values()) {
            ThrusterPlumeStyle style = ThrusterPlumeStyle.forClass(actuatorClass);
            assertTrue(style.impairedGlowColorArgb() != style.glowColorArgb());
        }
    }

    @Test
    @DisplayName("the glow a plume is drawn with follows the authoritative impaired flag")
    void glowColourFollowsTheImpairedFlag() {
        ThrusterPlumeStyle style = ThrusterPlumeStyle.mainEngineDefaults();

        assertEquals(style.glowColorArgb(), style.glowColorArgb(false));
        assertEquals(style.impairedGlowColorArgb(), style.glowColorArgb(true));
    }

    @Test
    void eachPaletteHasAColoredCoreAndDistinctBody() {
        for (ThrusterPlumeStyle.Palette palette : ThrusterPlumeStyle.Palette.values()) {
            assertTrue(palette.coreColorArgb() != 0xFFFFFFFF);
            assertTrue(palette.bodyColorArgb() != 0xFFFFFFFF);
            assertTrue(palette.fringeColorArgb() != 0xFFFFFFFF);
            assertTrue(palette.flareColorArgb() != 0xFFFFFFFF);
            assertTrue(palette.coreColorArgb() != palette.bodyColorArgb());
        }
        assertSame(ThrusterPlumeStyle.Palette.PURPLE,
                ThrusterPlumeStyle.defaultPalette(ActuatorClass.MAIN_ENGINE));
        assertSame(ThrusterPlumeStyle.Palette.CYAN,
                ThrusterPlumeStyle.defaultPalette(ActuatorClass.MANEUVERING_THRUSTER));
    }
}
