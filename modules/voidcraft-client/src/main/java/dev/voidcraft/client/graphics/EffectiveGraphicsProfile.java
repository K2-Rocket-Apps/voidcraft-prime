package dev.voidcraft.client.graphics;

import dev.voidcraft.client.viewscreen.ViewscreenImage;
import java.util.Objects;

/** Immutable currently effective controls, distinct from pending selected targets. */
public record EffectiveGraphicsProfile(int viewscreenWidth, int viewscreenHeight, int workSharePercent,
        boolean motes, boolean sunlight, boolean shaderFallback) {
    /** Rechecks shader activation at the pass boundary, even between cached updates. */
    public static boolean sunlightAllowedNow(boolean cachedSunlight, boolean shaderPackActive) {
        return cachedSunlight && !shaderPackActive;
    }

    /** Resolves the current renderer limits, startup overrides and shader-pack fallback. */
    public static EffectiveGraphicsProfile resolve(GraphicsProfile profile, boolean motesProperty,
            boolean sunlightProperty, boolean shaderPackActive) {
        return resolve(profile, motesProperty, sunlightProperty, shaderPackActive, ViewscreenImage.MAX_WIDTH);
    }

    /** Resolves the selected cap against the maximum texture width reported by the GPU. */
    public static EffectiveGraphicsProfile resolve(GraphicsProfile profile, boolean motesProperty,
            boolean sunlightProperty, boolean shaderPackActive, int maxTextureSize) {
        Objects.requireNonNull(profile, "profile");
        int safeWidth = Math.max(512, Math.min(profile.viewscreenWidth(), maxTextureSize));
        safeWidth = maxTextureSize < profile.viewscreenWidth()
                ? ViewscreenImage.supportedWidth(maxTextureSize) : safeWidth;
        safeWidth = safeWidth / 16 * 16;
        return new EffectiveGraphicsProfile(safeWidth, safeWidth / 16 * 9,
                profile.workSharePercent(), profile.effectiveMotes(motesProperty),
                profile.effectiveSunlight(sunlightProperty, shaderPackActive), shaderPackActive);
    }
}
