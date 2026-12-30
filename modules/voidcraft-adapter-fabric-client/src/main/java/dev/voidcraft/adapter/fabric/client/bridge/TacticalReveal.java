package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.contract.sensor.ContactProjection;
import dev.voidcraft.model.sensor.ContactState;
import dev.voidcraft.model.sensor.ScanTier;
import java.util.List;

/** Local timing only. A request cannot initiate a reveal or supply a silhouette. */
final class TacticalReveal {
    private long from;
    private long wanted;
    private long at = -1;

    /** Zero denotes NEXT, for which only the server knows the next contact. */
    void request(long current, long expected, long now) {
        from = current;
        wanted = expected;
        at = now;
    }

    /** The empty projector can start moving while the seat still has the previous echo. */
    long warming(long disclosed, long now, boolean reduced) {
        long elapsed = now - at;
        return !reduced && at >= 0 && from != wanted && (disclosed == from || disclosed <= 0)
                && elapsed >= 0 && elapsed <= 250 ? elapsed : -1;
    }

    /** A map pick can identify an existing contact before it becomes a designation. NEXT cannot. */
    long preview(long disclosed, long now) {
        return warming(disclosed, now, false) >= 0 ? wanted : 0;
    }

    static ScanTier previewTier(long wanted, List<ContactProjection> reports, int held) {
        for (var report : reports) {
            if (report.token().value() == wanted && report.state() == ContactState.TRACKED
                    && held >= 0 && held <= 40 && report.ageTicks() <= 40 - held) {
                return report.tier();
            }
        }
        return null;
    }

    /** Credit a short round trip once, leaving the assembly visible even after a stall. */
    long lead(long disclosed, long now, boolean reduced) {
        if (at < 0 || disclosed <= 0 || disclosed == from || wanted != 0 && wanted != disclosed) {
            return 0;
        }
        long elapsed = now - at;
        at = -1;
        return reduced || elapsed > 1000 ? 0 : Math.max(0, Math.min(elapsed, 250));
    }
}
