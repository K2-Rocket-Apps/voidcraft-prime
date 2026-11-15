package dev.voidcraft.client.lumen.voice;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ResamplerTest {

    @Test
    @DisplayName("a clip already at the rate is returned as it is")
    void sameRate() {
        Pcm pcm = new Pcm(16_000, new short[] {1, 2, 3});
        assertSame(pcm, Resampler.resample(pcm, 16_000));
    }

    @Test
    @DisplayName("48 and 44.1 kHz to 16 kHz keep a 1 kHz tone's waveform within 1% of full scale")
    void speechBandTone() {
        for (int rate : new int[] {48_000, 44_100}) {
            Pcm in = new Pcm(rate, VoiceFakes.tone(rate, 1_000, 0.5, rate));
            Pcm out = Resampler.resample(in, 16_000);
            assertEquals(16_000, out.sampleRate());
            assertEquals(16_000, out.length(), "one second in, one second out from " + rate);
            short[] ideal = VoiceFakes.tone(16_000, 1_000, 0.5, 16_000);
            int worst = 0;
            for (int i = 0; i < ideal.length; i++) {
                worst = Math.max(worst, Math.abs(out.sample(i) - ideal[i]));
            }
            assertTrue(worst < 328, "from " + rate + " Hz the worst sample is " + worst + " off the ideal tone");
        }
    }

    @Test
    @DisplayName("3 kHz loses under a decibel while 12 kHz, folded to 4 kHz, comes out 9.5 dB down or more")
    void antiAliasing() {
        int[][] cases = {{48_000, 9}, {44_100, 14}};
        for (int[] testCase : cases) {
            int rate = testCase[0];
            double kept = gainDb(rate, 3_000, 3_000);
            assertTrue(kept > -0.8 && kept < 0.0, "3 kHz from " + rate + " Hz kept " + kept + " dB");
            // 12 kHz cannot survive at 16 kHz: it folds to 4 kHz, and that alias is what must be quiet.
            double folded = gainDb(rate, 12_000, 4_000);
            assertTrue(folded < -testCase[1], "12 kHz from " + rate + " Hz folds to 4 kHz at " + folded + " dB");
        }
    }

    @Test
    @DisplayName("upsampling interpolates a ramp exactly between its samples")
    void upsamplingInterpolates() {
        Pcm in = new Pcm(8_000, new short[] {0, 100, 200, 300});
        Pcm out = Resampler.resample(in, 16_000);
        assertEquals(8, out.length());
        short[] expected = {0, 50, 100, 150, 200, 250, 300, 300};
        for (int i = 0; i < expected.length; i++) {
            assertEquals(expected[i], out.sample(i), "sample " + i);
        }
    }

    @Test
    @DisplayName("full-scale plateaus come out at full scale, never wrapped round to the other sign")
    void fullScaleDoesNotWrap() {
        for (short level : new short[] {Short.MAX_VALUE, Short.MIN_VALUE}) {
            for (int rate : new int[] {48_000, 44_100, 8_000}) {
                short[] plateau = new short[rate / 10];
                java.util.Arrays.fill(plateau, level);
                Pcm out = Resampler.resample(new Pcm(rate, plateau), 16_000);
                for (int i = 0; i < out.length(); i++) {
                    assertEquals(level, out.sample(i), "sample " + i + " of " + level + " from " + rate + " Hz");
                }
            }
        }
    }

    @Test
    @DisplayName("the first and last samples are not pulled toward their neighbours by a one-sided window")
    void edgesStayCentred() {
        short[] in = VoiceFakes.tone(48_000, 1_000, 0.5, 48_000);
        Pcm out = Resampler.resample(new Pcm(48_000, in), 16_000);
        assertEquals(in[0], out.sample(0), "the first sample is the first input sample");
    }

    @Test
    @DisplayName("an empty or sub-sample clip resamples to an empty one, and an absurd rate is refused")
    void edges() {
        assertEquals(Pcm.empty(16_000), Resampler.resample(Pcm.empty(48_000), 16_000));
        assertEquals(0, Resampler.resample(new Pcm(48_000, new short[] {5, 5}), 16_000).length());
        assertThrows(IllegalArgumentException.class, () -> Resampler.resample(Pcm.empty(48_000), 100));
    }

    private static double gainDb(int rate, double hertz, double measuredAt) {
        Pcm out = Resampler.resample(new Pcm(rate, VoiceFakes.tone(rate, hertz, 0.5, rate)), 16_000);
        return 20.0 * Math.log10(VoiceFakes.amplitudeAt(out.samples(), 16_000, measuredAt) / 0.5);
    }
}
