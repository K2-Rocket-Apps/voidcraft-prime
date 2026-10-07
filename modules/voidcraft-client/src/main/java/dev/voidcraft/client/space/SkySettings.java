package dev.voidcraft.client.space;

import dev.voidcraft.client.bridge.AccessibilityConfig;
import java.util.Objects;
import java.util.OptionalDouble;

/**
 * What the sky needs to know about this frame and this player, with no Minecraft type in it
 * (ADR-0109 D14).
 *
 * @param fancy whether the graphics setting asks for the richer sky: more stars, more dust
 * @param secondaryPass whether this is the viewscreen's nested hull-camera pass, which draws the
 *     reduced sky whatever the setting, as ADR-0060 D6 asks of every pass in it
 * @param pixelAngleRadians the angle one screen pixel subtends, which is the size below which a thing
 *     cannot be seen
 * @param motionReduced whether the player asked for less motion, so nothing twinkles
 * @param flashReduced whether the player asked for less flashing, so nothing twinkles
 * @param colorSafePalette whether the player asked for the colour-blind-safe palette
 */
public record SkySettings(
        boolean fancy,
        boolean secondaryPass,
        double pixelAngleRadians,
        boolean motionReduced,
        boolean flashReduced,
        boolean colorSafePalette) {

    public SkySettings {
        if (!Double.isFinite(pixelAngleRadians) || pixelAngleRadians <= 0.0) {
            throw new IllegalArgumentException(
                    "pixelAngleRadians must be positive and finite, got " + pixelAngleRadians);
        }
    }

    /**
     * The vertical field of view of a perspective projection, read off its second diagonal element, which is
     * {@code 1 / tan(fov / 2)}.
     *
     * <p>A frame can arrive with no projection to read: the first one after a player logs in straight into the
     * space dimension has a {@code NaN} one. That is not a failure of the sky, and nothing can be drawn against
     * it, so it is an empty result and not an exception; the next frame has a real projection.
     *
     * @param projectionScale the projection matrix's {@code m11}
     * @return the field of view in radians, or empty when {@code projectionScale} is not finite and positive
     */
    public static OptionalDouble verticalFovOf(double projectionScale) {
        if (!Double.isFinite(projectionScale) || projectionScale <= 0.0) {
            return OptionalDouble.empty();
        }
        return OptionalDouble.of(2.0 * Math.atan(1.0 / projectionScale));
    }

    /**
     * Settings for one frame.
     *
     * @param accessibility the player's accessibility settings
     * @param fancy whether the graphics setting asks for the richer sky
     * @param secondaryPass whether this is the nested hull-camera pass
     * @param verticalFovRadians the vertical field of view of the camera being drawn
     * @param viewportHeightPixels the height of the target being drawn, in pixels
     * @return the settings
     * @throws IllegalArgumentException when the field of view is not positive and finite or the
     *     viewport has no height
     */
    public static SkySettings from(AccessibilityConfig accessibility, boolean fancy, boolean secondaryPass,
            double verticalFovRadians, int viewportHeightPixels) {
        Objects.requireNonNull(accessibility, "accessibility");
        if (viewportHeightPixels < 1) {
            throw new IllegalArgumentException("the viewport needs at least one pixel, got " + viewportHeightPixels);
        }
        return new SkySettings(fancy, secondaryPass, verticalFovRadians / viewportHeightPixels,
                accessibility.motionReduced(), accessibility.flashReduced(), accessibility.colorSafePalette());
    }
}
