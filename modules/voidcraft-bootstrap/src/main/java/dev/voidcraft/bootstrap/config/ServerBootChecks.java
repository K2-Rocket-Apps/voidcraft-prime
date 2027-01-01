package dev.voidcraft.bootstrap.config;

import dev.voidcraft.bootstrap.engine.ShipLoadDistances;
import dev.voidcraft.bootstrap.match.MatchDefinition;
import dev.voidcraft.bootstrap.match.MatchHull;
import dev.voidcraft.model.space.BlockRegion;
import java.util.List;
import java.util.Locale;
import java.util.function.Supplier;

/** Dedicated-server preflight. The ship engine supplies the distances it is running with. */
public final class ServerBootChecks {

    private static final long GIB = 1L << 30;

    private ServerBootChecks() {
    }

    public record Check(boolean warning, String message) {
    }

    public static List<Check> environment(Supplier<ShipLoadDistances> engine, long heap, MatchDefinition roster,
            boolean devCommands, boolean production) {
        return environment(engine, heap, roster, devCommands, production, false);
    }

    public static List<Check> environment(Supplier<ShipLoadDistances> engine, long heap, MatchDefinition roster,
            boolean devCommands, boolean production, boolean ownEngine) {
        List<MatchHull> hulls = roster.sides().values().stream().flatMap(List::stream).distinct().toList();
        int largest = hulls.stream().map(MatchHull::bounds).mapToInt(ServerBootChecks::longestAxis).max().orElseThrow();
        // One GiB for the server plus one GiB per side's hull pair (two or four realized ships).
        long recommendedHeap = (1L + 2L * roster.shipsPerSide()) * GIB;
        return environment(engine, heap, largest, recommendedHeap, devCommands, production, ownEngine);
    }

    static List<Check> environment(Supplier<ShipLoadDistances> engine, long heap, int largestHull, long recommendedHeap,
            boolean devCommands, boolean production) {
        return environment(engine, heap, largestHull, recommendedHeap, devCommands, production, false);
    }

    private static List<Check> environment(Supplier<ShipLoadDistances> engine, long heap, int largestHull,
            long recommendedHeap, boolean devCommands, boolean production, boolean ownEngine) {
        ShipLoadDistances distances = engine.get();
        double load = distances.loadMetres();
        double unload = distances.unloadMetres();
        boolean shortDistance = !Double.isFinite(load) || load < largestHull;
        boolean shortUnload = !Double.isFinite(unload) || unload < load;
        return List.of(new Check(shortDistance || shortUnload, String.format(Locale.ROOT,
                        "%s check shipLoadDistance=%.1f m shipUnloadDistance=%.1f m largestRosterHull=%d m%s%s",
                        ownEngine ? "Ship engine" : "VS", load, unload, largestHull,
                        shortDistance ? "; increase shipLoadDistance for this roster" : "",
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
