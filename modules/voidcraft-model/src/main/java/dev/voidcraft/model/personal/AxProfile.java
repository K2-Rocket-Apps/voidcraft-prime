package dev.voidcraft.model.personal;

import dev.voidcraft.model.damage.DamageConfig;

/** Validated operator settings. Durations are server ticks, width is in tenths of a block. */
public record AxProfile(int mode, int multiplier, int width, int depth, int spread, int radius,
        int charge, int duration, int intensity, int particles, int budget, int shake) {
    public static final int SIZE = 12;
    private static final int[] MIN = {0, 1, 1, 1, 1, 1, 0, 1, 10, 0, 1, 0};
    private static final int[] MAX = {3, 65536, 90, 96, 45, DamageConfig.RADIUS_CEILING,
            80, 120, 150, 180, 250, 100};

    public AxProfile {
        int[] values = {mode, multiplier, width, depth, spread, radius, charge, duration,
                intensity, particles, budget, shake};
        for (int i = 0; i < SIZE; i++) {
            if (values[i] < MIN[i] || values[i] > MAX[i]) {
                throw new IllegalArgumentException("AX-07 field " + i);
            }
        }
    }

    public static int min(int index) {
        return MIN[index];
    }

    public static int max(int index) {
        return MAX[index];
    }

    public static AxProfile preset(int preset, int mode) {
        return switch (preset) {
            case 0 -> new AxProfile(mode, 4, 50, 12, 11, 3, 0, 25, 75, 24, 12, 30);
            case 1 -> new AxProfile(mode, 64, 50, 36, 11, 6, 0, 25, 100, 48, 48, 45);
            case 2 -> new AxProfile(mode, 4096, 50, 72, 16, 12, 0, 48, 110, 96, 120, 65);
            case 3 -> new AxProfile(mode, 65536, 50, 96, 20, 16, 0, 80, 115, 144, 250, 80);
            default -> throw new IllegalArgumentException("AX-07 preset");
        };
    }

    /** Ready to fire at maximum ship strength. The operator may select a longer scripted sweep. */
    public static AxProfile developer(int mode) {
        AxProfile max = preset(3, mode);
        return new AxProfile(mode, max.multiplier, max.width, max.depth, 11, max.radius, 0,
                mode == 3 ? 1 : mode == 2 ? 25 : 20, max.intensity, max.particles, max.budget, 45);
    }

    public int[] encode() {
        return new int[] {mode, multiplier, width, depth, spread, radius, charge, duration,
                intensity, particles, budget, shake};
    }

    public static AxProfile decode(int[] v) {
        if (v.length != SIZE) {
            throw new IllegalArgumentException("AX-07 profile length");
        }
        return new AxProfile(v[0], v[1], v[2], v[3], v[4], v[5], v[6], v[7], v[8], v[9], v[10], v[11]);
    }

    public AxProfile withMode(int next) {
        int[] values = encode();
        values[0] = next;
        return decode(values);
    }

    public int cellsPerTick() {
        return Math.min(budget, switch (mode) {
            case 0 -> 25;
            case 1 -> 100;
            default -> 250;
        });
    }

    public int totalLimit() {
        return mode == 3 ? 20000 : cellsPerTick() * duration;
    }
}
