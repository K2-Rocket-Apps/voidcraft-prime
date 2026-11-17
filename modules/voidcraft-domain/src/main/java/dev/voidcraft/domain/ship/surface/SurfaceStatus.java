package dev.voidcraft.domain.ship.surface;

import dev.voidcraft.model.ship.ShipKey;
import java.util.Objects;

/**
 * What the hull surface index (Issue #661) holds for one hull, for {@code inspect surface}: coverage, staleness,
 * memory and cost. Interior layout in aggregate only, never a cell.
 *
 * @param ship the hull
 * @param boxSections sections in her extent's section box
 * @param readSections sections read and held
 * @param unreadSections sections not read yet
 * @param absentSections sections whose last read was refused as not resident, waiting for a retry
 * @param dirtySections sections a committed change has made stale, waiting to be read again
 * @param airNodes air pockets in her air graph
 * @param openNodes air pockets not yet proven inside or outside (they touch an unread section); -1 while a rebuild
 *     is put off
 * @param bytes an estimate of the heap her index holds
 * @param revision committed changes read into the index
 * @param observedRevision committed changes the index has been told of
 * @param heldSince the tick she was first demanded
 * @param lastDemand the last tick somebody demanded her
 * @param completedTick the tick every section of her extent was first read, or -1
 * @param sectionsRead sections read for her, every read and re-read
 * @param rebuilds times her air graph was rebuilt after a change
 * @param reopens times a section read again with only cells emptied was joined into her air graph in place
 * @param lastTickNanos the time her last tick of work took
 * @param maxTickNanos the longest tick of work she has cost
 * @param lastRebuildNanos the time her last air-graph rebuild took
 */
public record SurfaceStatus(ShipKey ship, int boxSections, int readSections, int unreadSections, int absentSections,
        int dirtySections, int airNodes, int openNodes, long bytes, long revision, long observedRevision,
        long heldSince, long lastDemand, long completedTick, long sectionsRead, long rebuilds, long reopens,
        long lastTickNanos, long maxTickNanos, long lastRebuildNanos) {

    /** Checks its key. */
    public SurfaceStatus {
        Objects.requireNonNull(ship, "ship");
    }
}
