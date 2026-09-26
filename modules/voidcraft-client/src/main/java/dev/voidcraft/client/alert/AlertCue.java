package dev.voidcraft.client.alert;

import dev.voidcraft.model.bridge.AlertLevel;
import java.util.Objects;

/**
 * Issue #161's audio cue per alert severity: defined here for the combat audio pass to fill.
 *
 * <p>Each cue names the {@code voidcraft:} sound event id it will play and its base volume, and the
 * cue is raised through an {@link AlertCueSink} exactly as Issue #163 raises {@code LockCue}. No
 * sound event is registered for any of them yet, deliberately: a registered cue needs a real,
 * captioned Ogg, the asset gate fails until it has one, and sound assets are outside Issue #161's
 * scope. The sink the combat audio pass installs plays the cue through
 * {@link dev.voidcraft.client.bridge.AccessibilityConfig#scaleVolume}, the single volume path.
 */
public enum AlertCue {

    /** A single soft chime: something is worth a look. */
    CAUTION_CHIME("alert.caution", 0.35),

    /** A two-tone alert: a system is degrading. */
    WARNING_TONE("alert.warning", 0.6),

    /** The klaxon: the ship is in danger now. */
    CRITICAL_KLAXON("alert.critical", 0.9);

    private final String eventPath;
    private final double baseVolume;

    AlertCue(String eventPath, double baseVolume) {
        this.eventPath = eventPath;
        this.baseVolume = baseVolume;
    }

    /** @return the {@code voidcraft:} sound event path the audio pass registers for this cue */
    public String eventPath() {
        return eventPath;
    }

    /** @return the cue's volume before the viewer's own volume setting */
    public double baseVolume() {
        return baseVolume;
    }

    /**
     * The cue a severity sounds.
     *
     * @param level a non-nominal level
     * @return its cue
     */
    public static AlertCue forLevel(AlertLevel level) {
        return switch (Objects.requireNonNull(level, "level")) {
            case NOMINAL -> throw new IllegalArgumentException("a nominal ship sounds nothing");
            case CAUTION -> CAUTION_CHIME;
            case WARNING -> WARNING_TONE;
            case CRITICAL -> CRITICAL_KLAXON;
        };
    }
}
