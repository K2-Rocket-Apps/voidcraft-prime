package dev.voidcraft.client.navigation;

import dev.voidcraft.contract.navigation.NavMapView;
import dev.voidcraft.model.warp.Warp;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * The star map's warp layer (the master plan's section 8, last row; B10's PLAN layer), as the screen draws it: one
 * mark for each field and wake the server put in the view, with the words its label shows. Nothing is worked out
 * here but the words and how bright a mark is: where each lies, and on which lane, is the server's.
 */
public final class NavWarpLayer {

    /** How bright the oldest trace a scanner keeps is drawn, against 1 for one read now. */
    public static final double FAINTEST = 0.3;

    private NavWarpLayer() {
    }

    /**
     * One mark of the layer.
     *
     * @param at where, in the view's frame
     * @param kind what it is
     * @param line its label: what it is, how old, which sensor read it
     * @param drive which drive made it, or "" where the scanner does not read that
     * @param freshness how bright to draw it, {@link #FAINTEST} to 1
     * @param lane the index of the lane it lies on in the view's lanes, or -1
     */
    public record Mark(NavMapView.MapPoint at, NavMapView.WarpTraceKind kind, String line, String drive,
            double freshness, int lane) {
        public Mark {
            Objects.requireNonNull(at, "at");
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(line, "line");
            Objects.requireNonNull(drive, "drive");
        }

        /** @return whether it is drawn on a lane rather than at a place */
        public boolean onLane() {
            return lane >= 0;
        }
    }

    /**
     * @param traces a view's warp layer
     * @return its marks, in the view's order
     */
    public static List<Mark> of(List<NavMapView.MapWarpTrace> traces) {
        return traces.stream().map(trace -> new Mark(trace.at(), trace.kind(),
                what(trace.kind()) + " \u00b7 " + age(trace) + " \u00b7 "
                        + trace.sensor().name().toLowerCase(Locale.ROOT) + " warp scanner",
                trace.drive().map(NavWarpLayer::drive).orElse(""), freshness(trace.ageTicks()), trace.lane()))
                .toList();
    }

    /**
     * @param ageTicks how long ago a trace was read
     * @return how bright to draw it: 1 now, falling evenly to {@link #FAINTEST} at the oldest a scanner keeps
     */
    public static double freshness(int ageTicks) {
        double old = Math.max(0, Math.min(NavMapView.MAX_TRACE_AGE_TICKS, ageTicks))
                / (double) NavMapView.MAX_TRACE_AGE_TICKS;
        return 1.0 - old * (1.0 - FAINTEST);
    }

    private static String what(NavMapView.WarpTraceKind kind) {
        return switch (kind) {
            case FIELD -> "Warp field";
            case DEPARTED -> "Departed wake";
            case ARRIVED -> "Arrival wake";
        };
    }

    private static String age(NavMapView.MapWarpTrace trace) {
        if (trace.kind() == NavMapView.WarpTraceKind.FIELD) {
            return "read now";
        }
        int seconds = trace.ageTicks() / 20;
        return seconds < 60 ? seconds + " s old" : seconds / 60 + " min old";
    }

    private static String drive(Warp.Kind kind) {
        String name = kind.name().toLowerCase(Locale.ROOT);
        return Character.toUpperCase(name.charAt(0)) + name.substring(1);
    }
}
