package dev.voidcraft.client.lumen.voice;

/**
 * Changes a clip's sample rate by linear interpolation: what turns a microphone that will only open at 44.1 or 48 kHz
 * into the 16 kHz the recognizer is given (ADR-0136 D11).
 *
 * <p>Linear interpolation is enough for speech going down to 16 kHz, whose content sits well under the new 8 kHz
 * Nyquist limit; it is not a mastering-grade converter and does not try to be one. One thing is added: when the rate
 * falls by two or more, the input first passes through a centred moving average as wide as the ratio (three taps for
 * 48 or 44.1 to 16 kHz). Without it a microphone's hiss and sibilance above 8 kHz would fold straight down into the
 * band the recognizer listens to. From 48 kHz a 12 kHz tone, which can only reappear folded to 4 kHz, comes out
 * 9.5 dB down, while the 3 kHz where speech is still loud loses 0.45 dB; from 44.1 kHz the figures are 14.5 dB and
 * 0.67 dB, interpolation included. {@code ResamplerTest} measures both.
 */
public final class Resampler {

    private Resampler() {
    }

    /**
     * Resamples a clip.
     *
     * @param in the clip
     * @param targetRate the rate wanted, within {@link Pcm}'s bounds
     * @return the clip at that rate, the same clip when it already is
     */
    public static Pcm resample(Pcm in, int targetRate) {
        if (targetRate < Pcm.MIN_SAMPLE_RATE || targetRate > Pcm.MAX_SAMPLE_RATE) {
            throw new IllegalArgumentException("target rate " + targetRate + " Hz is outside " + Pcm.MIN_SAMPLE_RATE
                    + " to " + Pcm.MAX_SAMPLE_RATE + " Hz");
        }
        int sourceRate = in.sampleRate();
        if (sourceRate == targetRate) {
            return in;
        }
        short[] source = in.array();
        int outLength = (int) ((long) source.length * targetRate / sourceRate);
        if (outLength == 0) {
            return Pcm.empty(targetRate);
        }
        double ratio = sourceRate / (double) targetRate;
        double[] smoothed = smooth(source, ratio >= 2.0 ? 2 * (int) (ratio / 2.0) + 1 : 1);
        short[] out = new short[outLength];
        int last = source.length - 1;
        for (int i = 0; i < outLength; i++) {
            double position = i * ratio;
            int index = (int) position;
            double fraction = position - index;
            double left = smoothed[Math.min(index, last)];
            double right = smoothed[Math.min(index + 1, last)];
            out[i] = clamp(left + (right - left) * fraction);
        }
        return Pcm.wrap(targetRate, out);
    }

    /**
     * A centred moving average of an odd width; width 1 copies the samples. Near either end the window narrows on both
     * sides at once, so it stays centred: a one-sided window would shift the first and last samples toward their
     * neighbours.
     */
    private static double[] smooth(short[] source, int width) {
        double[] out = new double[source.length];
        int half = width / 2;
        for (int i = 0; i < source.length; i++) {
            int reach = Math.min(half, Math.min(i, source.length - 1 - i));
            double sum = 0.0;
            for (int j = i - reach; j <= i + reach; j++) {
                sum += source[j];
            }
            out[i] = sum / (2 * reach + 1);
        }
        return out;
    }

    private static short clamp(double value) {
        long rounded = Math.round(value);
        return (short) Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, rounded));
    }
}
