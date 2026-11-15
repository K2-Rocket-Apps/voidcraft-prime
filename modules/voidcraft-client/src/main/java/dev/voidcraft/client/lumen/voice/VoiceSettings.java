package dev.voidcraft.client.lumen.voice;

/**
 * How the player wants Lumen to sound (ADR-0136 D11): whether it speaks at all, which Kokoro voice, how fast, how
 * loud, and whether spoken sentences are captioned.
 *
 * <p>Speech is off by default because it needs the sherpa-onnx runtime and the Kokoro model, which are downloaded only
 * when the player approves them (D10); a fresh install that tried to speak would only report a missing program. The
 * defaults otherwise are {@value VoiceCatalog#DEFAULT_VOICE_ID} at normal speed and {@value #DEFAULT_VOLUME} volume,
 * with captions on.
 *
 * @param enabled whether replies are spoken
 * @param voiceId a {@link VoiceCatalog} voice
 * @param speed {@value #MIN_SPEED} to {@value #MAX_SPEED}, 1 being Kokoro's own pace
 * @param volume 0 (silent) to 1 (the clip as synthesized)
 * @param subtitles whether each spoken sentence is sent to the caption listener as it starts
 */
public record VoiceSettings(boolean enabled, String voiceId, double speed, double volume, boolean subtitles) {

    /** The slowest speech offered: half Kokoro's pace, a length scale of 2. */
    public static final double MIN_SPEED = 0.5;

    /** The fastest speech offered: twice Kokoro's pace, a length scale of 0.5. */
    public static final double MAX_SPEED = 2.0;

    /** The volume a fresh install plays at, leaving headroom below the game's own sounds. */
    public static final double DEFAULT_VOLUME = 0.8;

    public VoiceSettings {
        if (VoiceCatalog.byId(voiceId).isEmpty()) {
            throw new IllegalArgumentException("no Kokoro voice named '" + voiceId + "'");
        }
        if (!Double.isFinite(speed) || speed < MIN_SPEED || speed > MAX_SPEED) {
            throw new IllegalArgumentException("speed " + speed + " is outside " + MIN_SPEED + " to " + MAX_SPEED);
        }
        if (!Double.isFinite(volume) || volume < 0.0 || volume > 1.0) {
            throw new IllegalArgumentException("volume " + volume + " is outside 0 to 1");
        }
    }

    /**
     * The settings a fresh install starts with.
     *
     * @return speech off, {@value VoiceCatalog#DEFAULT_VOICE_ID}, speed 1, volume {@value #DEFAULT_VOLUME}, captions on
     */
    public static VoiceSettings defaults() {
        return new VoiceSettings(false, VoiceCatalog.DEFAULT_VOICE_ID, 1.0, DEFAULT_VOLUME, true);
    }

    /** @return the voice these settings name */
    public VoiceCatalog.Voice voice() {
        return VoiceCatalog.byId(voiceId).orElseThrow();
    }

    /**
     * Kokoro's {@code --kokoro-length-scale}: how long each sound lasts, so the reciprocal of the speed (a faster
     * voice has shorter sounds).
     *
     * @return {@code 1 / speed}
     */
    public double lengthScale() {
        return 1.0 / speed;
    }

    /**
     * @param value whether replies are spoken
     * @return these settings with that changed
     */
    public VoiceSettings withEnabled(boolean value) {
        return new VoiceSettings(value, voiceId, speed, volume, subtitles);
    }

    /**
     * @param value a {@link VoiceCatalog} voice id
     * @return these settings with that changed
     */
    public VoiceSettings withVoice(String value) {
        return new VoiceSettings(enabled, value, speed, volume, subtitles);
    }

    /**
     * @param value the speed
     * @return these settings with that changed
     */
    public VoiceSettings withSpeed(double value) {
        return new VoiceSettings(enabled, voiceId, value, volume, subtitles);
    }

    /**
     * @param value the volume
     * @return these settings with that changed
     */
    public VoiceSettings withVolume(double value) {
        return new VoiceSettings(enabled, voiceId, speed, value, subtitles);
    }

    /**
     * @param value whether sentences are captioned
     * @return these settings with that changed
     */
    public VoiceSettings withSubtitles(boolean value) {
        return new VoiceSettings(enabled, voiceId, speed, volume, value);
    }
}
