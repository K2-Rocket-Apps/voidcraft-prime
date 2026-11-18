package dev.voidcraft.client.audio;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Finds the vents that are new in a ship's decompression report, so each opening to vacuum is heard once.
 *
 * <p>The server reports every connection a compartment is venting through, with an id that is stable while it
 * vents. A connection the client has not been told of before is an opening; one that leaves the report and later
 * returns is a new opening.
 */
public final class DecompressionCues {

    /**
     * One reported vent.
     *
     * @param connectionId its id
     * @param toVacuum whether it opens to vacuum
     * @param severity how hard it is venting, in {@code [0, 1]}
     */
    public record Vent(long connectionId, boolean toVacuum, double severity) {
    }

    private final Map<Long, Set<Long>> venting = new HashMap<>();

    /**
     * Applies one ship's report.
     *
     * @param shipId the ship
     * @param vents every vent the report lists
     * @return the vents to vacuum this client had not been told of
     */
    public List<Vent> opened(long shipId, List<Vent> vents) {
        Set<Long> before = venting.getOrDefault(shipId, Set.of());
        Set<Long> now = new HashSet<>();
        List<Vent> fresh = new ArrayList<>();
        for (Vent vent : vents) {
            if (!vent.toVacuum()) {
                continue;
            }
            if (now.add(vent.connectionId()) && !before.contains(vent.connectionId())) {
                fresh.add(vent);
            }
        }
        if (now.isEmpty()) {
            venting.remove(shipId);
        } else {
            venting.put(shipId, now);
        }
        return fresh;
    }

    /**
     * Forgets a ship whose report was cleared.
     *
     * @param shipId the ship
     */
    public void clear(long shipId) {
        venting.remove(shipId);
    }

    /** Forgets every ship. */
    public void reset() {
        venting.clear();
    }
}
