package dev.voidcraft.client.bridge;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;

/**
 * Client-side accessibility settings for bridge presentation.
 *
 * <p>Every field here is a real gate an actual presentation effect reads before it runs — not a
 * declared-but-unused flag. {@link #flashReduced} disables pulsing alert borders in the console
 * screens and the target lock indicator's pulse. {@link #motionReduced} is read by the shield
 * ripple and by the lock indicator's easing, settle, and decay ({@code LockMotion}).
 * {@link #shakeReduced} is declared for the camera-shake effects a later issue's exterior/damage
 * presentation adds, so those effects have somewhere to check on arrival rather than needing a
 * second settings surface; {@link #volumeScale} and {@link #colorSafePalette} are the same kind of
 * forward-declared hook for Issue #19's alarm audio and color-blind-safe alert palette, both
 * explicitly named in the issue's scope. Engine-agnostic on purpose: nothing here names a
 * Minecraft type, so it is testable without a client.
 *
 * @param motionReduced holds the shield ripple at its final size and removes the lock indicator's
 *     easing, settle, and decay, so the published value is shown at once; it also steadies pulses
 * @param flashReduced disables pulsing/blinking alert presentation; a steady color is used instead
 * @param shakeReduced dampens screen-shake-style effects when a later issue adds them
 * @param volumeScale alarm/alert audio scale in {@code [0, 1]}, for when audio cues are added
 * @param colorSafePalette prefers a color-blind-safe alert palette over the default one
 * @param textAlternatives shows a text label alongside color-coded alert state, never color alone
 */
public record AccessibilityConfig(
        boolean motionReduced,
        boolean flashReduced,
        boolean shakeReduced,
        double volumeScale,
        boolean colorSafePalette,
        boolean textAlternatives) {

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    public AccessibilityConfig {
        if (!Double.isFinite(volumeScale) || volumeScale < 0.0 || volumeScale > 1.0) {
            throw new IllegalArgumentException("volumeScale must be in [0, 1], got " + volumeScale);
        }
    }

    /**
     * The default configuration: no reduction, full volume, default palette, text alternatives on.
     *
     * <p>{@link #textAlternatives} defaults true because color-only status is never this project's
     * only channel — the console screens already draw the alert level as text, not merely a color,
     * so this default costs nothing and helps by default rather than requiring an opt-in.
     *
     * @return the default settings
     */
    public static AccessibilityConfig defaults() {
        return new AccessibilityConfig(false, false, false, 1.0, false, true);
    }

    /**
     * Scales one cue's base volume by this viewer's configured volume.
     *
     * <p>This is the single accessibility volume path: the shield impact cue reaches it through
     * {@code ShieldImpactPresentation#audioVolume}, and every Issue #168 combat cue and the engine
     * sounds reach it through {@code CombatAudio} and {@code EngineSoundController}, and the tractor
     * beam's hum through {@code TractorLoopController}. A new audio cue
     * calls this rather than reading {@link #volumeScale} itself, so the setting cannot be honoured
     * by some cues and forgotten by others.
     *
     * @param baseVolume the cue's volume before the viewer's setting, in {@code [0, 1]}
     * @return {@code baseVolume} damped by {@link #volumeScale}; zero when the viewer has muted audio
     */
    public double scaleVolume(double baseVolume) {
        return baseVolume * volumeScale;
    }

    /**
     * Loads settings from a JSON file, falling back to defaults when the file is absent or
     * unreadable.
     *
     * @param path the settings file
     * @return the loaded or default settings
     */
    public static AccessibilityConfig load(Path path) {
        Objects.requireNonNull(path, "path");
        if (!Files.isRegularFile(path)) {
            return defaults();
        }
        try {
            String json = Files.readString(path, StandardCharsets.UTF_8);
            AccessibilityConfig loaded = GSON.fromJson(json, AccessibilityConfig.class);
            return loaded == null ? defaults() : loaded;
        } catch (IOException | RuntimeException malformedOrUnreadable) {
            return defaults();
        }
    }

    /**
     * Writes these settings to a JSON file, creating parent directories as needed.
     *
     * @param path the settings file
     * @throws IOException if the file cannot be written
     */
    public void save(Path path) throws IOException {
        Objects.requireNonNull(path, "path");
        if (path.getParent() != null) {
            Files.createDirectories(path.getParent());
        }
        Files.writeString(path, GSON.toJson(this), StandardCharsets.UTF_8);
    }
}
