package dev.voidcraft.replication.bridge;

import dev.voidcraft.contract.bridge.HelmImpactProjection;
import dev.voidcraft.domain.collision.ImpactReport;
import dev.voidcraft.model.collision.EpisodeId;
import dev.voidcraft.model.ship.ShipKey;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/**
 * Issue #685 (E3): each hull's last committed collision, kept for {@link #HOLD_TICKS} server ticks so its Helm is
 * answered with it in the manner of a fire result. One entry a hull, replaced by the next slice and dropped once
 * stale, so it never grows past the hulls that crashed in the last ten seconds.
 */
public final class RecentImpacts {

    /** How long a Helm shows an impact: ten seconds of server ticks. */
    public static final long HOLD_TICKS = 200;

    private record Entry(EpisodeId episode, HelmImpactProjection impact, long at) { }

    private final Map<ShipKey, Entry> last = new ConcurrentHashMap<>();
    private final LongSupplier serverTick;

    /**
     * @param serverTick the server's own tick count, which advances even while the simulation is slowed
     */
    public RecentImpacts(LongSupplier serverTick) {
        this.serverTick = Objects.requireNonNull(serverTick, "serverTick");
    }

    /**
     * Records one committed slice's report for its hull.
     *
     * @param report the report
     */
    public void accept(ImpactReport report) {
        Objects.requireNonNull(report, "report");
        HelmImpactProjection.Layer layer = HelmImpactProjection.Layer.valueOf(report.layer().name());
        long now = serverTick.getAsLong();
        last.compute(report.ship(), (key, previous) -> {
            long cells = report.cells();
            if (previous != null && previous.episode().equals(report.episode())
                    && previous.impact().scrape() == report.scrape() && previous.impact().layer() == layer
                    && now >= previous.at() && now - previous.at() < HOLD_TICKS) {
                cells += previous.impact().cells();
            }
            var impact = new HelmImpactProjection(report.scrape(), report.side(), layer,
                    HelmImpactProjection.decis(report.speed()), (int) Math.min(HelmImpactProjection.MAX_CELLS, cells));
            return new Entry(report.episode(), impact, now);
        });
    }

    /**
     * @param ship a hull
     * @return its last impact while it is recent, else empty (and the stale entry is dropped)
     */
    public Optional<HelmImpactProjection> of(ShipKey ship) {
        Entry entry = last.get(ship);
        if (entry == null) {
            return Optional.empty();
        }
        long age = serverTick.getAsLong() - entry.at();
        if (age < 0 || age >= HOLD_TICKS) {
            last.remove(ship, entry);
            return Optional.empty();
        }
        return Optional.of(entry.impact());
    }

    /** Forgets every hull, as a server stop does. */
    public void clear() {
        last.clear();
    }
}
