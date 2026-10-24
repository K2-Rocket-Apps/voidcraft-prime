package dev.voidcraft.client.lumen.voice;

import java.util.Arrays;

/**
 * A clip of 16-bit mono audio and the rate it was sampled at: what the microphone hands the recognizer and what the
 * synthesizer hands the speaker (ADR-0136 D11).
 *
 * <p>It is immutable, so a clip can be passed between the capture thread, a helper process's worker and the playback
 * thread without anyone being able to change what another is reading. The samples are copied in and out for that
 * reason; the package reads them in place through {@link #array()}, which never escapes it.
 */
public final class Pcm {

    /** The lowest rate a clip may claim. Below it no speech survives, so a lower rate is a corrupt header. */
    public static final int MIN_SAMPLE_RATE = 4_000;

    /** The highest rate a clip may claim; no capture or synthesis here produces more. */
    public static final int MAX_SAMPLE_RATE = 192_000;

    private final int sampleRate;
    private final short[] samples;

    /**
     * Makes a clip from a copy of the samples.
     *
     * @param sampleRate samples a second, {@value #MIN_SAMPLE_RATE} to {@value #MAX_SAMPLE_RATE}
     * @param samples signed 16-bit mono samples
     */
    public Pcm(int sampleRate, short[] samples) {
        this(samples.clone(), sampleRate);
    }

    private Pcm(short[] owned, int sampleRate) {
        if (sampleRate < MIN_SAMPLE_RATE || sampleRate > MAX_SAMPLE_RATE) {
            throw new IllegalArgumentException("sample rate " + sampleRate + " Hz is outside " + MIN_SAMPLE_RATE
                    + " to " + MAX_SAMPLE_RATE + " Hz");
        }
        this.sampleRate = sampleRate;
        this.samples = owned;
    }

    /**
     * Wraps an array this package has just made and will not touch again, without copying it.
     *
     * @param sampleRate samples a second
     * @param owned the samples, handed over
     * @return the clip
     */
    static Pcm wrap(int sampleRate, short[] owned) {
        return new Pcm(owned, sampleRate);
    }

    /**
     * An empty clip, what a capture that heard nothing returns.
     *
     * @param sampleRate samples a second
     * @return a clip of no samples
     */
    public static Pcm empty(int sampleRate) {
        return wrap(sampleRate, new short[0]);
    }

    /** @return samples a second */
    public int sampleRate() {
        return sampleRate;
    }

    /** @return how many samples the clip holds */
    public int length() {
        return samples.length;
    }

    /** @return whether the clip holds no samples */
    public boolean isEmpty() {
        return samples.length == 0;
    }

    /**
     * One sample.
     *
     * @param index which, from 0
     * @return its value
     */
    public short sample(int index) {
        return samples[index];
    }

    /** @return a copy of the samples */
    public short[] samples() {
        return samples.clone();
    }

    /** The samples in place, for this package's codecs; never handed out or written to. */
    short[] array() {
        return samples;
    }

    /** @return how long the clip plays, in milliseconds, rounded down */
    public long durationMillis() {
        return samples.length * 1000L / sampleRate;
    }

    /** @return how long the clip plays, in seconds */
    public double durationSeconds() {
        return samples.length / (double) sampleRate;
    }

    /** @return the root-mean-square level, 0 for silence to 1 for a full-scale square wave */
    public double rms() {
        return rms(samples, 0, samples.length);
    }

    /** @return the largest absolute sample, 0 to 32768 */
    public int peak() {
        int peak = 0;
        for (short sample : samples) {
            peak = Math.max(peak, Math.abs((int) sample));
        }
        return peak;
    }

    /**
     * The root-mean-square level of part of an array, the one measure the capture meter and the silence check share.
     *
     * @param samples the samples
     * @param from the first index
     * @param to one past the last index
     * @return 0 to 1
     */
    static double rms(short[] samples, int from, int to) {
        if (to <= from) {
            return 0.0;
        }
        double sum = 0.0;
        for (int i = from; i < to; i++) {
            double value = samples[i] / 32768.0;
            sum += value * value;
        }
        return Math.sqrt(sum / (to - from));
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof Pcm pcm && pcm.sampleRate == sampleRate && Arrays.equals(pcm.samples, samples);
    }

    @Override
    public int hashCode() {
        return 31 * sampleRate + Arrays.hashCode(samples);
    }

    @Override
    public String toString() {
        return "Pcm[" + samples.length + " samples at " + sampleRate + " Hz, " + durationMillis() + " ms]";
    }
}
