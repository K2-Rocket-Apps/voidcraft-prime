package dev.voidcraft.client.transporter;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;

/**
 * The client's Transporter settings (plan section 14.6), {@code config/voidcraft-transporter-client.json}: how much of
 * a transport is drawn. Each honours the accessibility switches too: reduced flashes and reduced motion are on when
 * either this page or the accessibility page asks for them.
 *
 * @param intensity FULL, REDUCED or MINIMAL; MINIMAL fades the passenger instead of dissolving them
 * @param reducedFlashes no luminance peak, a softened source flash
 * @param reducedMotion no ribbon rotation, no vignette
 * @param particleDensity 100, 50 or 20 percent of the motes and sparks
 * @param firstPerson whether the passenger's own view shimmers and flashes at all
 * @param colourSafe shape and brightness carry state, not hue alone
 */
public record TransporterVisualSettings(Intensity intensity, boolean reducedFlashes, boolean reducedMotion,
        int particleDensity, boolean firstPerson, boolean colourSafe) {

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    /** How much of a transport is drawn. */
    public enum Intensity {
        /** Everything. */
        FULL,
        /** The beam and the dissolve at half brightness, half the ribbons. */
        REDUCED,
        /** The fade fallback, the column and no ribbons. */
        MINIMAL
    }

    /** The densities offered, percent. */
    public static final int[] DENSITIES = {100, 50, 20};

    public TransporterVisualSettings {
        intensity = intensity == null ? Intensity.FULL : intensity;
        if (particleDensity != 100 && particleDensity != 50 && particleDensity != 20) {
            particleDensity = 100;
        }
    }

    /** @return everything on, as a fresh client has it */
    public static TransporterVisualSettings defaults() {
        return new TransporterVisualSettings(Intensity.FULL, false, false, 100, true, false);
    }

    /**
     * @param accessibility the client's accessibility switches
     * @return whether flashes are reduced: here or there
     */
    public boolean flashesReduced(AccessibilityConfig accessibility) {
        return reducedFlashes || accessibility.flashReduced();
    }

    /**
     * @param accessibility the client's accessibility switches
     * @return whether motion is reduced: here or there
     */
    public boolean motionReduced(AccessibilityConfig accessibility) {
        return reducedMotion || accessibility.motionReduced();
    }

    /**
     * @param accessibility the client's accessibility switches
     * @return whether the palette is colour-safe: here or there
     */
    public boolean coloursSafe(AccessibilityConfig accessibility) {
        return colourSafe || accessibility.colorSafePalette();
    }

    /** @return the share of particles drawn, 0.2 to 1 */
    public double particleShare() {
        return particleDensity / 100.0;
    }

    /** @return whether the passenger dissolves through the shader (FULL or REDUCED) rather than fading */
    public boolean shaderDissolve() {
        return intensity != Intensity.MINIMAL;
    }

    /** @return the beam's brightness: 1 FULL, 0.6 REDUCED, 0.4 MINIMAL */
    public double brightness() {
        return switch (intensity) {
            case FULL -> 1.0;
            case REDUCED -> 0.6;
            case MINIMAL -> 0.4;
        };
    }

    /** @return how many of the six ribbons are drawn: 6, 3 or none */
    public int ribbons() {
        return switch (intensity) {
            case FULL -> 6;
            case REDUCED -> 3;
            case MINIMAL -> 0;
        };
    }

    /**
     * @param path the file
     * @return the settings saved there, or the defaults when there are none or they cannot be read
     */
    public static TransporterVisualSettings load(Path path) {
        Objects.requireNonNull(path, "path");
        if (!Files.isRegularFile(path)) {
            return defaults();
        }
        try {
            TransporterVisualSettings loaded = GSON.fromJson(Files.readString(path, StandardCharsets.UTF_8),
                    TransporterVisualSettings.class);
            return loaded == null ? defaults() : loaded;
        } catch (IOException | RuntimeException unreadable) {
            return defaults();
        }
    }

    /**
     * @param path the file
     * @throws IOException when it cannot be written
     */
    public void save(Path path) throws IOException {
        Files.createDirectories(path.getParent());
        Files.writeString(path, GSON.toJson(this), StandardCharsets.UTF_8);
    }
}
