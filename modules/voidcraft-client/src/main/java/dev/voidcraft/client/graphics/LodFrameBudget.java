package dev.voidcraft.client.graphics;

/** Render-thread policy for work that may be deferred without changing simulation or current coverage. */
public final class LodFrameBudget {
    private static final long WINDOW_NS = 500_000_000L;
    private static final long MAX_FRAME_GAP_NS = 1_000_000_000L;
    private static final int RECOVERY_WINDOWS = 6;
    private static final int MAX_PRESSURE = 3;
    private static final double PRESSURE_THRESHOLD = 1.08;
    private static final Decision FULL = new Decision(0, 0, Bottleneck.MEASURING);

    private long windowStart;
    private long previousFrame;
    private double cpuTotal;
    private double gpuTotal;
    private int frames;
    private int gpuFrames;
    private int healthyWindows;
    private Decision last = FULL;

    /** A negative GPU time denotes a missing timestamp. CPU cost excludes swap and frame pacing. */
    public Decision sample(int targetFps, long now, long cpuNanos, long gpuNanos) {
        if (targetFps <= 0) {
            return reset();
        }
        if (cpuNanos <= 0 || (previousFrame != 0 && now - previousFrame > MAX_FRAME_GAP_NS)) {
            abandonWindow();
            healthyWindows = 0;
        }
        previousFrame = now;
        if (cpuNanos <= 0) {
            return last;
        }
        if (frames == 0) {
            windowStart = now;
        }
        cpuTotal += cpuNanos;
        frames++;
        if (gpuNanos > 0) {
            gpuTotal += gpuNanos;
            gpuFrames++;
        }
        if (now - windowStart < WINDOW_NS) {
            return last;
        }

        double target = 1_000_000_000.0 / targetFps;
        double cpu = cpuTotal / frames / target;
        boolean gpuMeasured = gpuFrames > 0 && gpuFrames >= (frames + 1) / 2;
        double gpu = gpuMeasured ? gpuTotal / gpuFrames / target : 0;
        int cpuPressure = last.cpuPressure();
        int gpuPressure = last.gpuPressure();
        Bottleneck bottleneck;
        if (Math.max(cpu, gpu) > PRESSURE_THRESHOLD) {
            if (gpu > PRESSURE_THRESHOLD && (cpu <= PRESSURE_THRESHOLD || gpu >= cpu * 0.95)) {
                gpuPressure = Math.min(MAX_PRESSURE, gpuPressure + 1);
                bottleneck = Bottleneck.GPU;
            } else {
                cpuPressure = Math.min(MAX_PRESSURE, cpuPressure + 1);
                bottleneck = gpuMeasured ? Bottleneck.CPU : Bottleneck.UNRESOLVED;
            }
            healthyWindows = 0;
        } else if (cpu < 0.78 && (!gpuMeasured || gpu < 0.78)) {
            if (++healthyWindows >= RECOVERY_WINDOWS) {
                cpuPressure = Math.max(0, cpuPressure - 1);
                if (gpuMeasured) {
                    gpuPressure = Math.max(0, gpuPressure - 1);
                }
                healthyWindows = 0;
            }
            bottleneck = gpuMeasured ? Bottleneck.HEADROOM : Bottleneck.UNRESOLVED;
        } else {
            healthyWindows = 0;
            bottleneck = gpuMeasured ? Bottleneck.BALANCED : Bottleneck.UNRESOLVED;
        }
        last = new Decision(cpuPressure, gpuPressure, bottleneck);
        abandonWindow();
        return last;
    }

    public Decision reset() {
        abandonWindow();
        previousFrame = 0;
        healthyWindows = 0;
        last = FULL;
        return last;
    }

    private void abandonWindow() {
        frames = 0;
        gpuFrames = 0;
        cpuTotal = 0;
        gpuTotal = 0;
    }

    public enum Bottleneck {
        MEASURING, CPU, GPU, UNRESOLVED, BALANCED, HEADROOM
    }

    public record Decision(int cpuPressure, int gpuPressure, Bottleneck bottleneck) {
        public int uploads(int ceiling) {
            return Math.max(1, ceiling >> gpuPressure);
        }

        public int pending(int ceiling) {
            return Math.min(ceiling, Math.max(4, ceiling >> cpuPressure));
        }

        public int duty(int ceiling) {
            return Math.max(1, ceiling / (cpuPressure + 1));
        }

        public boolean prefetch() {
            return cpuPressure < 2;
        }

        public int draws(int ceiling, int coverageRoots) {
            int reserved = Math.min(ceiling, coverageRoots);
            return reserved + ((ceiling - reserved) >> gpuPressure);
        }
    }
}
