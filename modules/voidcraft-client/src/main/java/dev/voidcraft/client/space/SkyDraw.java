package dev.voidcraft.client.space;

import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.celestial.BodyPresentation;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.celestial.CelestialKind;
import java.util.Objects;
import java.util.Optional;

/**
 * One thing to draw on the sky shell (ADR-0109 D14): a unit direction and an angle, never a position,
 * so nothing here can need more precision than a {@code float}.
 *
 * <p>The renderer turns each into camera-facing geometry on a sphere of its own choosing.
 */
public sealed interface SkyDraw {

    /**
     * A point of light: a star, a speck of dust, or a body too small to be a disc.
     *
     * @param direction a unit vector from the observer
     * @param radiusRadians the angular radius, at least three quarters of a pixel
     * @param rgb the colour, {@code 0xRRGGBB}
     * @param alpha the opacity in {@code (0, 1]}
     * @param twinkle whether the renderer may let it flicker; false when the player asked for less motion
     *     or less flashing
     */
    record Point(WorldVector direction, double radiusRadians, int rgb, float alpha, boolean twinkle)
            implements SkyDraw {

        public Point {
            Objects.requireNonNull(direction, "direction");
        }
    }

    /**
     * A disc: a body large enough to show a shape.
     *
     * @param direction a unit vector from the observer
     * @param radiusRadians the angular radius, at least three quarters of a pixel
     * @param rgb the colour, {@code 0xRRGGBB}
     * @param alpha the opacity in {@code (0, 1]}
     * @param glow whether it is a star, drawn with a corona instead of a lit side
     * @param lightDirection where the nearest star is, so the renderer can light one side; empty for a
     *     star, for an anomaly and for a sky with none
     * @param pulses whether the renderer swings its opacity slowly (an anomaly's field); false when the player
     *     asked for less motion or less flashing, and for everything that is not an anomaly
     */
    record Disc(WorldVector direction, double radiusRadians, int rgb, float alpha, boolean glow,
            Optional<WorldVector> lightDirection, boolean pulses) implements SkyDraw {

        /** Radians per second of the pulse: a period of about seven seconds, far under the three flashes a second
         * accessibility guidance allows. */
        static final double PULSE_RATE = 0.9;

        public Disc {
            Objects.requireNonNull(direction, "direction");
            Objects.requireNonNull(lightDirection, "lightDirection");
        }

        /**
         * @param seconds the sky's clock
         * @return what the renderer multiplies this disc's opacity by now: {@code 0.75 + 0.25 sin(0.9 t)} when it
         *     pulses, and exactly 1 otherwise
         */
        public double opacityFactor(double seconds) {
            return pulses ? 0.75 + 0.25 * Math.sin(PULSE_RATE * seconds) : 1.0;
        }
    }

    /**
     * A star, planet or moon drawn as itself (ADR-0126 D4): an oriented cube with its own surface, atmosphere,
     * clouds and ring, lit from its star. The renderer draws it with the space shaders, and falls back to
     * {@link #fallback} when they are unavailable.
     *
     * @param key which body, for its surface map and for smoothing its motion
     * @param kind what it is
     * @param direction a unit vector from the observer
     * @param radiusRadians the angular radius of its inscribed sphere, as the server reports it
     * @param rgb its palette colour, {@code 0xRRGGBB}
     * @param presentation how it is drawn and turned
     * @param fallback the plain disc drawn in its place without shaders
     */
    record Celestial(CelestialKey key, CelestialKind kind, WorldVector direction, double radiusRadians, int rgb,
            BodyPresentation presentation, Disc fallback) implements SkyDraw {

        public Celestial {
            Objects.requireNonNull(key, "key");
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(direction, "direction");
            Objects.requireNonNull(presentation, "presentation");
            Objects.requireNonNull(fallback, "fallback");
        }

        /** @return whether it is a star, drawn as emitted light */
        public boolean star() {
            return kind == CelestialKind.STAR;
        }
    }
}
