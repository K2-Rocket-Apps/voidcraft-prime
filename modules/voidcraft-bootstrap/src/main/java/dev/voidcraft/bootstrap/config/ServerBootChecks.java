package dev.voidcraft.bootstrap.config;

import dev.voidcraft.adapter.vs.VsServerSettings;
import dev.voidcraft.bootstrap.match.MatchDefinition;
import dev.voidcraft.bootstrap.match.MatchHull;
import dev.voidcraft.model.space.BlockRegion;
import java.util.List;
import java.util.Locale;
import java.util.function.Supplier;

/** Dedicated-server preflight. The VS adapter supplies the active engine values. */
public final class ServerBootChecks {

    private static final long GIB = 1L << 30;

    private ServerBootChecks() {
    }

    public record Check(boolean warning, String message) {
    }

    public static List<Check> environment(Supplier<VsServerSettings> vs, long heap, MatchDefinition roster,
            boolean devCommands, boolean production) {
        List<MatchHull> hulls = roster.sides().values().stream().flatMap(List::stream).distinct().toList();
        int largest = hulls.stream().map(MatchHull::bounds).mapToInt(ServerBootChecks::longestAxis).max().orElseThrow();
        // One GiB for the server plus one GiB per side's hull pair (two or four realized ships).
        long recommendedHeap = (1L + 2L * roster.shipsPerSide()) * GIB;
        return environment(vs, heap, largest, recommendedHeap, devCommands, production);
    }

    static List<Check> environment(Supplier<VsServerSettings> vs, long heap, int largestHull, long recommendedHeap,
            boolean devCommands, boolean production) {
        VsServerSettings settings = vs.get();
        double load = settings.shipLoadDistance();
        double unload = settings.shipUnloadDistance();
        boolean shortDistance = !Double.isFinite(load) || load < largestHull;
        boolean shortUnload = !Double.isFinite(unload) || unload < load;
        return List.of(new Check(shortDistance || shortUnload, String.format(Locale.ROOT,
                        "VS check shipLoadDistance=%.1f m shipUnloadDistance=%.1f m largestRosterHull=%d m%s%s",
                        load, unload, largestHull, shortDistance ? "; increase shipLoadDistance for this roster" : "",
                        shortUnload ? "; shipUnloadDistance must be at least shipLoadDistance" : "")),
                new Check(heap < recommendedHeap, String.format(Locale.ROOT,
                        "heap check maximum=%.2f GiB recommended=%.2f GiB%s", heap / (double) GIB,
                        recommendedHeap / (double) GIB,
                        heap < recommendedHeap ? "; increase the server JVM -Xmx" : "")),
                new Check(devCommands && production, devCommands && production
                        ? "PRODUCTION SERVER HAS devCommands=true. Developer commands are enabled for level-4 "
                                + "operators."
                        : "profile check production=" + production + " devCommands=" + devCommands));
    }

    private static int longestAxis(BlockRegion bounds) {
        return 1 + Math.max(bounds.max().x() - bounds.min().x(),
                Math.max(bounds.max().y() - bounds.min().y(), bounds.max().z() - bounds.min().z()));
    }
}
