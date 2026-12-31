package dev.voidcraft.adapter.fabric.personal;

import dev.voidcraft.model.personal.AxReport;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Server-thread measurements. Packet cost counts encoded AX payload bytes before transport compression. */
final class AxMetrics {
    private static final Logger LOG = LoggerFactory.getLogger("voidcraft/ax07");
    private static long start;
    private static long window;
    private static long bytes;
    private static long shield;
    private static long armor;
    private static long field;
    private static int components;
    private static int disconnected;
    private static int damaged;
    private static int destroyed;
    private static int depth;
    private static int queued;
    private static int refused;
    private static int ticks;
    private static int stride = 1;
    private static int pressure;
    private static double peak;
    private static double total;

    private AxMetrics() {
    }

    static void start() {
        start = System.nanoTime();
        if (window == 0) {
            window = start;
        }
    }

    static void bytes(int count) {
        bytes += count;
    }

    static int stride() {
        return stride;
    }

    static void report(AxReport r) {
        damaged += r.damaged();
        destroyed += r.destroyed();
        shield += r.shield();
        field += r.field();
        armor += r.armor();
        components += r.components();
        depth = Math.max(depth, r.depth());
        disconnected += r.disconnected() ? 1 : 0;
        refused += r.refused() ? 1 : 0;
        queued = Math.max(queued, r.queued());
        if (Boolean.getBoolean("voidcraft.axTrace")) {
            LOG.info("AXSHIP target={} mode={} damaged={} removed={} shield={} field={} armor={} components={} "
                    + "depth={} split={} refused={} queue={} collapse={}", r.ship(), r.profile().mode(), r.damaged(),
                    r.destroyed(), r.shield(), r.field(), r.armor(), r.components(), r.depth(), r.disconnected(),
                    r.refused(), r.queued(), r.collapsed());
        }
    }

    static void end() {
        if (start == 0 || window == 0) {
            return;
        }
        long now = System.nanoTime();
        double ms = (now - start) / 1e6;
        total += ms;
        peak = Math.max(ms, peak);
        // Keep reducing secondary samples through the follow-up topology/lighting work.
        pressure = ms > 80 ? 20 : ms > 42 ? Math.max(pressure, 10) : Math.max(0, pressure - 1);
        stride = pressure > 10 ? 5 : pressure > 0 ? 3 : 1;
        if (++ticks >= 20) {
            double seconds = Math.max(.001, (now - window) / 1e9);
            if (bytes > 0 || queued > 0 || damaged > 0 || shield > 0 || refused > 0) {
                LOG.info("AXMETRIC damaged_s={} destroyed_s={} absorbed={} field={} armor={} maxDepth={} "
                        + "components={} disconnected={} fragments=unreported tickMeanMs={} tickMaxMs={} "
                        + "queuePeak={} refused={} payloadBytes={}", Math.round(damaged / seconds),
                        Math.round(destroyed / seconds), shield, field, armor, depth, components, disconnected,
                        total / ticks, peak, queued, refused, bytes);
            }
            resetWindow();
            window = now;
        }
    }

    static void clear() {
        resetWindow();
        start = pressure = 0;
        stride = 1;
    }

    private static void resetWindow() {
        window = bytes = armor = shield = field = 0;
        components = disconnected = damaged = destroyed = depth = queued = refused = ticks = 0;
        peak = total = 0;
    }
}
