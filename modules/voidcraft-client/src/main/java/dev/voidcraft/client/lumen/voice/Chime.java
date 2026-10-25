package dev.voidcraft.client.lumen.voice;

/**
 * Lumen's activation chime (Issue #526): the short rising two-note chirp a starship's computer answers its name with,
 * played the moment the wake word is heard and when push-to-talk opens. It is made here, sample by sample, rather than
 * read from a sound file, so it carries no asset and no licence of its own.
 *
 * <p><b>The sound.</b> E6 (1318.5 Hz) for {@value #FIRST_MILLIS} ms, then B6 (1975.5 Hz), a fifth above, for
 * {@value #SECOND_MILLIS} ms, starting {@value #OVERLAP_MILLIS} ms before the first has died away. Each note is a pure
 * sine with a sixth of its second harmonic for a little glass, rises in {@value #ATTACK_MILLIS} ms on a raised cosine
 * (no click) and decays exponentially; the last {@value #FADE_MILLIS} ms fade to exactly zero, so the line's next
 * sound does not start on a step. The loudest sample is half of full scale (-6 dBFS) before the player's voice volume
 * is applied, which is where Kokoro's own clips peak.
 *
 * <p>At {@value #SAMPLE_RATE} Hz, Kokoro's own rate, so the speaker's line stays open from the chime into the
 * acknowledgement without reopening at another rate.
 */
public final class Chime {

    /** The rate the chime is made at: Kokoro's. */
    public static final int SAMPLE_RATE = SherpaKokoroSynthesizer.SAMPLE_RATE;

    /** The first note's length. */
    static final int FIRST_MILLIS = 80;

    /** The second note's length. */
    static final int SECOND_MILLIS = 140;

    /** How long the second note overlaps the first. */
    static final int OVERLAP_MILLIS = 10;

    /** How long each note takes to rise. */
    static final int ATTACK_MILLIS = 4;

    /** The fade to silence at the very end. */
    static final int FADE_MILLIS = 25;

    /** The first note's pitch, E6. */
    static final double FIRST_HZ = 1318.51;

    /** The second note's pitch, B6. */
    static final double SECOND_HZ = 1975.53;

    /** The loudest sample, as a fraction of full scale. */
    static final double PEAK = 0.5;

    private static final Pcm CLIP = make();

    private Chime() {
    }

    /** @return the chime, {@value #FIRST_MILLIS} + {@value #SECOND_MILLIS} - {@value #OVERLAP_MILLIS} ms long */
    public static Pcm clip() {
        return CLIP;
    }

    private static Pcm make() {
        int total = SAMPLE_RATE * (FIRST_MILLIS + SECOND_MILLIS - OVERLAP_MILLIS) / 1000;
        double[] mix = new double[total];
        note(mix, 0, SAMPLE_RATE * FIRST_MILLIS / 1000, FIRST_HZ, 0.035);
        note(mix, SAMPLE_RATE * (FIRST_MILLIS - OVERLAP_MILLIS) / 1000, SAMPLE_RATE * SECOND_MILLIS / 1000,
                SECOND_HZ, 0.060);
        int fade = SAMPLE_RATE * FADE_MILLIS / 1000;
        for (int i = 0; i < fade; i++) {
            mix[total - 1 - i] *= 0.5 - 0.5 * Math.cos(Math.PI * i / fade);
        }
        double loudest = 0;
        for (double value : mix) {
            loudest = Math.max(loudest, Math.abs(value));
        }
        short[] samples = new short[total];
        double gain = loudest == 0 ? 0 : PEAK * Short.MAX_VALUE / loudest;
        for (int i = 0; i < total; i++) {
            samples[i] = (short) Math.round(mix[i] * gain);
        }
        return Pcm.wrap(SAMPLE_RATE, samples);
    }

    /**
     * Adds one note: a raised-cosine rise, an exponential decay with time constant {@code decaySeconds}, and a
     * raised-cosine release over its last {@value #ATTACK_MILLIS} ms so it stops without a click.
     */
    private static void note(double[] mix, int start, int length, double hertz, double decaySeconds) {
        int attack = SAMPLE_RATE * ATTACK_MILLIS / 1000;
        for (int i = 0; i < length && start + i < mix.length; i++) {
            double t = (double) i / SAMPLE_RATE;
            double envelope = i < attack ? 0.5 - 0.5 * Math.cos(Math.PI * i / attack)
                    : Math.exp(-(t - (double) attack / SAMPLE_RATE) / decaySeconds);
            int left = length - 1 - i;
            if (left < attack) {
                envelope *= 0.5 - 0.5 * Math.cos(Math.PI * left / attack);
            }
            double phase = 2 * Math.PI * hertz * t;
            mix[start + i] += envelope * (Math.sin(phase) + Math.sin(2 * phase) / 6);
        }
    }
}
