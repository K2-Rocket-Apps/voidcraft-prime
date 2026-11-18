package dev.voidcraft.adapter.fabric.client.defense;

import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.util.Arrays;
import java.util.Locale;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Issue #600's measurement of ADR-0148's client cost, off unless {@code -Dvoidcraft.defense.renderProfile=true}: every
 * {@value #WINDOW_SECONDS} seconds it logs, for the frames of that window, the whole frame's time (p50/p95/p99, as the
 * gap between two frames' last world-render callback) and FPS, the hull-field pass's own CPU time (p50/p95/p99), the
 * faces it put on the GPU and the CPU quads it wrote, its draw calls, the bytes it uploaded, the snapshot sections it
 * read, the render thread's allocation a frame, the collector's runs and pauses, and the heap. One line a window,
 * prefixed {@code ADR-0148 profile}, so a run's log is its evidence.
 *
 * <p>Render thread only. Nothing is measured, kept or logged while it is off; when on it keeps two fixed arrays.
 */
public final class HullFieldProfile {

    /** Whether the profile runs. */
    public static final boolean ENABLED = Boolean.getBoolean("voidcraft.defense.renderProfile");
    /** Seconds a window. */
    public static final int WINDOW_SECONDS = 10;

    private static final Logger LOG = LoggerFactory.getLogger("voidcraft/hull-field");
    private static final int CAPACITY = 1 << 14;
    private static final com.sun.management.ThreadMXBean THREADS = threads();

    private static final double[] FRAMES = new double[CAPACITY];
    private static final double[] PASSES = new double[CAPACITY];
    private static int frames;
    private static int passes;
    private static long lastFrame;
    private static long windowStart;
    private static long gpuFaces;
    private static long cpuQuads;
    private static long draws;
    private static long uploaded;
    private static long sections;
    private static long allocatedAtWindow;
    private static long gcCountAtWindow;
    private static long gcMillisAtWindow;
    private static String label = "";

    private HullFieldProfile() {
    }

    /** Registers the frame hook when the profile is on; once, at client start. */
    static void register() {
        if (!ENABLED) {
            return;
        }
        WorldRenderEvents.LAST.register(context -> frame());
        LOG.info("ADR-0148 profile on: one line every {} s", WINDOW_SECONDS);
    }

    /**
     * Names what the next windows measure (the ships drawn and their states), so a log reads on its own.
     *
     * @param what a short label
     */
    static void label(String what) {
        if (ENABLED) {
            label = what;
        }
    }

    /** @return the render thread's allocated bytes so far, or 0 when the VM cannot say */
    static long allocated() {
        if (!ENABLED || THREADS == null) {
            return 0L;
        }
        return THREADS.getThreadAllocatedBytes(Thread.currentThread().getId());
    }

    /**
     * One run of the hull-field pass.
     *
     * @param nanos its CPU time
     * @param faces faces it drew on the GPU
     * @param quads quads it wrote on the CPU
     * @param drawCalls draw calls it made
     * @param uploadedBytes bytes it uploaded
     * @param sectionsRead snapshot sections it read
     */
    static void pass(long nanos, long faces, long quads, long drawCalls, long uploadedBytes, long sectionsRead) {
        if (!ENABLED) {
            return;
        }
        if (passes < CAPACITY) {
            PASSES[passes++] = nanos / 1e6;
        }
        gpuFaces += faces;
        cpuQuads += quads;
        draws += drawCalls;
        uploaded += uploadedBytes;
        sections += sectionsRead;
    }

    private static void frame() {
        long now = System.nanoTime();
        if (lastFrame != 0L && frames < CAPACITY) {
            FRAMES[frames++] = (now - lastFrame) / 1e6;
        }
        lastFrame = now;
        if (windowStart == 0L) {
            start(now);
            return;
        }
        if (now - windowStart < WINDOW_SECONDS * 1_000_000_000L) {
            return;
        }
        long gcCount = 0;
        long gcMillis = 0;
        for (GarbageCollectorMXBean bean : ManagementFactory.getGarbageCollectorMXBeans()) {
            gcCount += Math.max(0, bean.getCollectionCount());
            gcMillis += Math.max(0, bean.getCollectionTime());
        }
        double seconds = (now - windowStart) / 1e9;
        int n = Math.max(1, frames);
        Runtime runtime = Runtime.getRuntime();
        LOG.info(String.format(Locale.ROOT, "ADR-0148 profile [%s]: frames=%d fps=%.1f frame_ms p50=%.2f p95=%.2f "
                + "p99=%.2f max=%.2f | hull_pass_ms p50=%.3f p95=%.3f p99=%.3f | gpu_faces/frame=%d cpu_quads/frame=%d "
                + "draws/frame=%.1f uploaded=%dB snapshot_sections=%d | render_alloc/frame=%dKB gc=%d (%dms) "
                + "heap=%dMB", label, frames, frames / seconds, percentile(FRAMES, frames, 0.50),
                percentile(FRAMES, frames, 0.95), percentile(FRAMES, frames, 0.99), percentile(FRAMES, frames, 1.0),
                percentile(PASSES, passes, 0.50), percentile(PASSES, passes, 0.95), percentile(PASSES, passes, 0.99),
                gpuFaces / n, cpuQuads / n, (double) draws / n, uploaded, sections,
                (allocated() - allocatedAtWindow) / n / 1024, gcCount - gcCountAtWindow, gcMillis - gcMillisAtWindow,
                (runtime.totalMemory() - runtime.freeMemory()) / (1024 * 1024)));
        start(now);
        gcCountAtWindow = gcCount;
        gcMillisAtWindow = gcMillis;
    }

    private static void start(long now) {
        windowStart = now;
        frames = 0;
        passes = 0;
        gpuFaces = 0;
        cpuQuads = 0;
        draws = 0;
        uploaded = 0;
        sections = 0;
        allocatedAtWindow = allocated();
    }

    private static double percentile(double[] values, int count, double p) {
        if (count == 0) {
            return 0.0;
        }
        double[] sorted = Arrays.copyOf(values, count);
        Arrays.sort(sorted);
        int index = (int) Math.min(count - 1, Math.max(0, Math.ceil(p * count) - 1));
        return sorted[index];
    }

    private static com.sun.management.ThreadMXBean threads() {
        try {
            if (ManagementFactory.getThreadMXBean() instanceof com.sun.management.ThreadMXBean bean
                    && bean.isThreadAllocatedMemorySupported()) {
                bean.setThreadAllocatedMemoryEnabled(true);
                return bean;
            }
        } catch (RuntimeException | LinkageError unsupported) {
            return null;
        }
        return null;
    }
}
