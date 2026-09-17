package dev.voidcraft.model.ewar;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class EwarMathTest {

    private static final EwarEmitterTuning TUNING =
            new EwarEmitterTuning(1500, 200, 900, 250, 12, 17, 400, 90, 250);

    @Nested
    @DisplayName("an emitter is silent for four independent reasons")
    class Silence {

        @Test
        @DisplayName("standby emits nothing however healthy, powered and cool it is")
        void standby() {
            assertEquals(0, EwarMath.radiatedStrengthPermille(
                    TUNING, EwarMode.STANDBY, 1000, 1000, 0, true));
        }

        @Test
        @DisplayName("an unpowered emitter emits nothing")
        void unpowered() {
            assertEquals(0, EwarMath.radiatedStrengthPermille(
                    TUNING, EwarMode.BARRAGE, 1000, TUNING.powerDrawWatts() - 1, 0, true));
            assertTrue(EwarMath.radiatedStrengthPermille(
                    TUNING, EwarMode.BARRAGE, 1000, TUNING.powerDrawWatts(), 0, true) > 0);
        }

        @Test
        @DisplayName("an emitter damaged past its floor emits nothing")
        void damaged() {
            assertEquals(0, EwarMath.radiatedStrengthPermille(
                    TUNING, EwarMode.BARRAGE, TUNING.minimumHealthPermille() - 1, 1000, 0, true));
        }

        @Test
        @DisplayName("a saturated emitter emits nothing")
        void overheated() {
            assertEquals(0, EwarMath.radiatedStrengthPermille(
                    TUNING, EwarMode.BARRAGE, 1000, 1000, TUNING.heatLimit(), true));
        }

        @Test
        @DisplayName("an inoperative emitter emits nothing")
        void inoperative() {
            assertEquals(0, EwarMath.radiatedStrengthPermille(
                    TUNING, EwarMode.BARRAGE, 1000, 1000, 0, false));
        }
    }

    @Nested
    @DisplayName("strength")
    class Strength {

        @Test
        @DisplayName("a targeted beam radiates harder than barrage noise from the same hardware")
        void modesDiffer() {
            int barrage = EwarMath.radiatedStrengthPermille(
                    TUNING, EwarMode.BARRAGE, 1000, 1000, 0, true);
            int targeted = EwarMath.radiatedStrengthPermille(
                    TUNING, EwarMode.TARGETED, 1000, 1000, 0, true);
            assertTrue(targeted > barrage);
        }

        @Test
        @DisplayName("damage scales strength rather than switching it off, until the floor")
        void damageScales() {
            int healthy = EwarMath.radiatedStrengthPermille(
                    TUNING, EwarMode.BARRAGE, 1000, 1000, 0, true);
            int hurt = EwarMath.radiatedStrengthPermille(
                    TUNING, EwarMode.BARRAGE, 500, 1000, 0, true);
            assertTrue(hurt > 0 && hurt < healthy);
        }
    }

    @Nested
    @DisplayName("geometry")
    class Geometry {

        @Test
        @DisplayName("range falls linearly to nothing, and out of range is nothing rather than a floor")
        void range() {
            assertEquals(1000, EwarMath.rangeFalloffPermille(0.0, 1000));
            assertEquals(500, EwarMath.rangeFalloffPermille(500.0, 1000));
            assertEquals(0, EwarMath.rangeFalloffPermille(1000.0, 1000));
            assertEquals(0, EwarMath.rangeFalloffPermille(5000.0, 1000));
            assertEquals(0, EwarMath.rangeFalloffPermille(1.0, 0));
        }

        @Test
        @DisplayName("aspect falls from full on the boresight to the edge fraction, then to nothing")
        void aspect() {
            assertEquals(1000, EwarMath.aspectFalloffPermille(0.0, 200, 250));
            assertEquals(250, EwarMath.aspectFalloffPermille(100.0, 200, 250));
            assertEquals(0, EwarMath.aspectFalloffPermille(101.0, 200, 250));
            assertEquals(1000, EwarMath.aspectFalloffPermille(179.0, 360, 250),
                    "a full sphere has no boresight to be off");
        }
    }

    @Nested
    @DisplayName("combining sources")
    class Combining {

        @Test
        @DisplayName("landed interference is the product of strength and both falloffs")
        void landed() {
            assertEquals(250, EwarMath.landedPermille(1000, 500, 500));
            assertEquals(0, EwarMath.landedPermille(1000, 0, 1000));
        }

        @Test
        @DisplayName("sources diminish rather than add, so the sixth jammer is never free")
        void diminishing() {
            int one = EwarMath.combine(0, 500);
            int two = EwarMath.combine(one, 500);
            int three = EwarMath.combine(two, 500);
            assertEquals(500, one);
            assertEquals(750, two);
            assertEquals(875, three);
            assertTrue(three < 1000, "no finite number of sources reaches total interference");
        }

        @Test
        @DisplayName("combining is never more than complete")
        void saturates() {
            assertEquals(1000, EwarMath.combine(1000, 1000));
            assertEquals(1000, EwarMath.combine(0, 1000));
        }
    }

    @Nested
    @DisplayName("tuning invariants")
    class Tunings {

        @Test
        @DisplayName("an emitter stronger at its edge than on its axis is refused")
        void edgeStrength() {
            assertThrows(IllegalArgumentException.class,
                    () -> new EwarEmitterTuning(1500, 200, 300, 900, 12, 14, 400, 90, 250));
        }

        @Test
        @DisplayName("mode multipliers apply to range, arc and heat")
        void modeMultipliers() {
            assertEquals(0, TUNING.rangeMetresIn(EwarMode.STANDBY));
            assertEquals(1500, TUNING.rangeMetresIn(EwarMode.BARRAGE));
            assertEquals(2100, TUNING.rangeMetresIn(EwarMode.TARGETED));
            assertEquals(360, TUNING.arcDegreesIn(EwarMode.BARRAGE),
                    "barrage is wide-area noise and takes any base cone to a full sphere; a noise "
                            + "floor that existed only in the hemisphere an emitter happened to be "
                            + "bolted facing is not wide-area noise, and it made a placed jammer "
                            + "useless against anything at its own altitude");
            assertEquals(50, TUNING.arcDegreesIn(EwarMode.TARGETED),
                    "a beam is still a beam, and is still meant to be aimed");
            assertEquals(0, TUNING.heatPerTickIn(EwarMode.STANDBY));
        }

        @Test
        @DisplayName("the duty cycle closes for every emitting mode, so nothing shuts itself off")
        void sustainable() {
            for (EwarMode mode : EwarMode.values()) {
                assertTrue(TUNING.sustainable(mode),
                        mode + " must not out-produce its own cooling");
            }
        }

        @Test
        @DisplayName("cooling tuned against the nominal mode leaves the hottest mode diverging")
        void sustainabilityCanFail() {
            EwarEmitterTuning tunedAgainstBarrage =
                    new EwarEmitterTuning(1500, 200, 900, 250, 12, 12, 400, 90, 250);
            assertTrue(tunedAgainstBarrage.sustainable(EwarMode.BARRAGE));
            assertTrue(!tunedAgainstBarrage.sustainable(EwarMode.TARGETED),
                    "this is the tuning defect the invariant exists to catch");
        }

        @Test
        @DisplayName("an arc is capped at a full sphere however generous the multiplier")
        void arcCap() {
            EwarEmitterTuning wide = new EwarEmitterTuning(1500, 360, 900, 250, 12, 14, 400, 90, 250);
            assertEquals(360, wide.arcDegreesIn(EwarMode.BARRAGE));
        }
    }

    @Nested
    @DisplayName("interference bands")
    class Bands {

        @Test
        @DisplayName("bands are coarse, monotonic, and cover the whole range")
        void bands() {
            assertEquals(InterferenceBand.NONE, InterferenceBand.of(0));
            assertEquals(InterferenceBand.NONE, InterferenceBand.of(99));
            assertEquals(InterferenceBand.LIGHT, InterferenceBand.of(100));
            assertEquals(InterferenceBand.MODERATE, InterferenceBand.of(350));
            assertEquals(InterferenceBand.SEVERE, InterferenceBand.of(700));
            assertEquals(InterferenceBand.SEVERE, InterferenceBand.of(1000));
            assertEquals(InterferenceBand.BAND_COUNT, InterferenceBand.values().length);
        }

        @Test
        @DisplayName("a band never decreases as interference rises")
        void monotonic() {
            InterferenceBand previous = InterferenceBand.of(0);
            for (int permille = 0; permille <= 1000; permille++) {
                InterferenceBand band = InterferenceBand.of(permille);
                assertTrue(band.ordinal() >= previous.ordinal(), "band fell at " + permille);
                previous = band;
            }
        }

        @Test
        @DisplayName("an interference outside permille is refused rather than clamped")
        void outOfRange() {
            assertThrows(IllegalArgumentException.class, () -> InterferenceBand.of(-1));
            assertThrows(IllegalArgumentException.class, () -> InterferenceBand.of(1001));
        }
    }
}
