package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.contract.sensor.ContactProjection;
import dev.voidcraft.contract.sensor.ScanProgressProjection;
import dev.voidcraft.model.sensor.ContactState;
import dev.voidcraft.model.sensor.ScanTier;
import java.util.List;

/** Coordinates the display with the seat's report. A request cannot supply a silhouette or scan depth. */
final class TacticalReveal {
    private static final long REQUEST_MS = 1000;
    private static final long PROJECTOR_MS = 250;
    private long from;
    private long wanted;
    private long at = -1;
    private long selectionAt = -1;

    /** Zero denotes NEXT, for which only the server knows the next contact. */
    void request(long current, long expected, long now) {
        from = current;
        wanted = expected;
        at = now;
        selectionAt = now;
    }

    void clear() {
        at = selectionAt = -1;
    }

    private boolean matches(long disclosed) {
        return disclosed > 0 && disclosed != from && (wanted == 0 || wanted == disclosed);
    }

    // Sim.designate sounds once on a real change. Hull delivery and audio can arrive in either order.
    boolean takeSelection(ContactProjection contact, int held, long now) {
        long token = contact.token().value();
        return current(wanted == 0 ? token : wanted, token, contact.state(), contact.ageTicks(), held)
                && takeSelection(token, now);
    }

    boolean takeSelection(long disclosed, long now) {
        if (selectionAt < 0 || now < selectionAt || now - selectionAt > REQUEST_MS || !matches(disclosed)) {
            return false;
        }
        selectionAt = -1;
        return true;
    }

    /** The empty projector can start moving while the seat still has the previous echo. */
    long warming(long disclosed, long now, boolean reduced) {
        long elapsed = now - at;
        // An explicit selection can outlive the projector swing. Hold the last empty frame
        // until the reply or request expiry, without exposing the previous contact's fire controls.
        long window = wanted > 0 ? REQUEST_MS : PROJECTOR_MS;
        return !reduced && at >= 0 && from != wanted && (disclosed == from || disclosed <= 0)
                && elapsed >= 0 && elapsed <= window ? Math.min(elapsed, PROJECTOR_MS) : -1;
    }

    /** A map pick can identify an existing contact before it becomes a designation. NEXT cannot. */
    long preview(long disclosed, long now) {
        return warming(disclosed, now, false) >= 0 ? wanted : 0;
    }

    static boolean current(long wanted, long token, ContactState state, int age, int held) {
        return wanted > 0 && wanted == token && state == ContactState.TRACKED
                && held >= 0 && held <= 40 && age >= 0 && age <= 40 - held;
    }

    /**
     * Show where a DEEP report just added coverage. This is a one-shot highlight of the
     * received cells. It never predicts the next region or changes the scan reading.
     */
    static final class Discovery {
        // Sense.step uses the unfocused first-look rate for each newly found third.
        private static final double THIRD_MS = 1000 / (.34 * 3);
        private long contact;
        private int known, pending, third = -1;
        private double started;

        void clear() {
            contact = 0;
            known = pending = 0;
            third = -1;
        }

        boolean following(long token) {
            return token > 0 && token == contact;
        }

        private void start(double at) {
            // Each third has two bits, one per vertical half.
            third = pending == 0 ? -1 : (31 - Integer.numberOfLeadingZeros(pending)) / 2;
            started = at;
        }

        void observe(long token, int regions, long now) {
            if (token <= 0 || token != contact) {
                clear();
                contact = token;
                known = regions;
                return;
            }
            position(now);
            pending = (pending | (regions & ~known)) & regions;
            known = regions;
            if (third < 0 || (pending & (3 << (2 * third))) == 0) {
                start(now);
            }
        }

        double position(long now) {
            while (third >= 0 && now >= started) {
                double phase = (now - started) / THIRD_MS;
                if (phase < 1) {
                    return (2 * third - 1 - 2 * phase) / 3;
                }
                pending &= ~(3 << (2 * third));
                start(started + THIRD_MS);
            }
            return Double.NaN;
        }
    }

    /** Tac.scanline travels from the bow to the centre at BASIC, then to the stern at BETTER. */
    static double scanPlane(long wanted, ContactProjection report, List<ScanProgressProjection> progress, int held) {
        if (report == null || !current(wanted, report.token().value(), report.state(), report.ageTicks(), held)) {
            return Double.NaN;
        }
        for (var scan : progress) {
            if (!scan.contact().equals(report.token()) || scan.tier() != report.tier()) {
                continue;
            }
            double fraction = scan.progressPermille() * .001;
            if (scan.tier() == ScanTier.BASIC && (scan.deepestReachable() == ScanTier.BETTER
                    || scan.deepestReachable() == ScanTier.DEEP)) {
                return 1 - fraction;
            }
            if (scan.tier() == ScanTier.BETTER && scan.deepestReachable() == ScanTier.DEEP) {
                return -fraction;
            }
        }
        return Double.NaN;
    }

    static ScanTier previewTier(long wanted, List<ContactProjection> reports, int held) {
        for (var report : reports) {
            if (current(wanted, report.token().value(), report.state(), report.ageTicks(), held)) {
                return report.tier();
            }
        }
        return null;
    }

    /** Credit a short round trip once, leaving the assembly visible even after a stall. */
    long lead(long disclosed, long now, boolean reduced) {
        if (at < 0 || !matches(disclosed)) {
            return 0;
        }
        long elapsed = now - at;
        at = -1;
        return reduced || elapsed > REQUEST_MS ? 0 : Math.max(0, Math.min(elapsed, PROJECTOR_MS));
    }
}
