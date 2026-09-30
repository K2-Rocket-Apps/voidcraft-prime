package dev.voidcraft.adapter.fabric.client.viewscreen;

import dev.voidcraft.adapter.fabric.client.mixin.MinecraftProfilerAccessor;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.util.profiling.ActiveProfiler;
import net.minecraft.util.profiling.ProfileResults;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraft.util.profiling.ResultField;
import org.slf4j.Logger;

/**
 * Says where one hull-camera pass's time goes (ADR-0092).
 *
 * <p>The pass is timed as a whole on every run; that number said the owner's laptop spent about 30 ms on
 * each one, and nothing said on what. Every ten seconds, and only with
 * {@code -Dvoidcraft.bridgeDiagnostics=true}, one pass is run under an {@link ActiveProfiler} swapped into
 * the game in place of its own and put back as soon as the pass ends. {@code LevelRenderer.renderLevel}
 * already names each of its stages to whatever profiler the level reports, and the viewscreen names its
 * own ({@link #SECTION}'s {@code visibility}, {@code cull_frustum}, {@code overlay} and {@code finish}), so
 * the log line lists the stages that took the pass's time: {@code terrain}, {@code entities},
 * {@code compilechunks} and so on. The sections are CPU time on the render thread; a GPU that is still
 * drawing shows up only where a call waits for it.
 *
 * <p>Not thread-safe: the render thread's only.
 */
final class ViewscreenPassBreakdown {

    /** The profiler section a pass runs under, in the game's own profiler (the F3 pie chart) as well. */
    static final String SECTION = "voidcraft_viewscreen";

    private static final long INTERVAL_NANOS = 10_000_000_000L;
    private static final int TOP_SECTIONS = 8;
    private static final double NESTED_SHARE_PERCENT = 15.0;
    private static final int TOP_NESTED = 3;

    private final Logger logger;
    private final boolean enabled;
    private long lastSampleNanos = Long.MIN_VALUE;
    private ActiveProfiler sampling;
    private ProfilerFiller gameProfiler;

    ViewscreenPassBreakdown(Logger logger, boolean enabled) {
        this.logger = logger;
        this.enabled = enabled;
    }

    /**
     * Swaps the sampling profiler in if a sample is due. Always pair with {@link #end}.
     *
     * @param now this frame's clock
     */
    void begin(long now) {
        if (!enabled || sampling != null
                || (lastSampleNanos != Long.MIN_VALUE && now - lastSampleNanos < INTERVAL_NANOS)) {
            return;
        }
        lastSampleNanos = now;
        MinecraftProfilerAccessor game = (MinecraftProfilerAccessor) Minecraft.getInstance();
        gameProfiler = game.voidcraft$profiler();
        sampling = new ActiveProfiler(System::nanoTime, () -> 0, false);
        sampling.startTick();
        game.voidcraft$setProfiler(sampling);
    }

    /**
     * Puts the game's own profiler back and, if this pass was sampled, logs where its time went.
     *
     * @param passNanos the pass's own measured duration, or 0 when it drew nothing
     */
    void end(long passNanos) {
        if (sampling == null) {
            return;
        }
        ActiveProfiler finished = sampling;
        sampling = null;
        ((MinecraftProfilerAccessor) Minecraft.getInstance()).voidcraft$setProfiler(gameProfiler);
        gameProfiler = null;
        finished.endTick();
        if (passNanos > 0L) {
            logger.info("viewscreen pass breakdown, one pass of {} ms (render-thread CPU time): {}",
                    String.format(Locale.ROOT, "%.2f", passNanos / 1_000_000.0),
                    describe(finished.getResults(), passNanos));
        }
    }

    private static String describe(ProfileResults results, long passNanos) {
        String path = "root" + ProfileResults.PATH_SEPARATOR + SECTION;
        List<ResultField> sections = results.getTimes(path);
        StringBuilder line = new StringBuilder();
        int listed = 0;
        // The first field is the section itself, at 100%.
        for (int i = 1; i < sections.size() && listed < TOP_SECTIONS; i++, listed++) {
            ResultField section = sections.get(i);
            if (listed > 0) {
                line.append(", ");
            }
            line.append(section.name).append(' ').append(millis(section.percentage, passNanos)).append(" ms");
            if (section.percentage >= NESTED_SHARE_PERCENT && !"unspecified".equals(section.name)) {
                nested(line, results.getTimes(path + ProfileResults.PATH_SEPARATOR + section.name),
                        section.percentage, passNanos);
            }
        }
        return listed == 0 ? "no sections were recorded" : line.toString();
    }

    private static void nested(StringBuilder line, List<ResultField> inner, double parentPercent, long passNanos) {
        int listed = 0;
        for (int i = 1; i < inner.size() && listed < TOP_NESTED; i++) {
            ResultField section = inner.get(i);
            if ("unspecified".equals(section.name)) {
                continue;
            }
            line.append(listed == 0 ? " [" : ", ").append(section.name).append(' ')
                    .append(millis(parentPercent * section.percentage / 100.0, passNanos)).append(" ms");
            listed++;
        }
        if (listed > 0) {
            line.append(']');
        }
    }

    private static String millis(double percent, long passNanos) {
        return String.format(Locale.ROOT, "%.2f", percent / 100.0 * passNanos / 1_000_000.0);
    }
}
