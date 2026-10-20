package dev.voidcraft.client.seat.holo;

import dev.voidcraft.client.hud.OverlayContact;
import dev.voidcraft.client.sensor.ContactPlotPresentation;
import dev.voidcraft.model.lock.LockState;
import dev.voidcraft.model.sensor.IffRelation;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * The radar globe's picture (ADR-0131 D6, plan §5.1 G): where each contact the seat's own report holds stands on a
 * sphere about the ship, in seat-local axes, so the globe's front is the way the chair faces.
 *
 * <p><b>Only what was disclosed.</b> A contact with a believed position stands at that position, scaled by the
 * globe's range, with a stalk down to the equator. One with only a bearing sector and a range band is a strobe on
 * the globe at the middle of its sector, as far out as its band, on the equator: nothing claims an elevation it was
 * not told. One with neither is not drawn, and neither is one whose state carries no plotted estimate (a LOST track),
 * as the 2D plot and the overlay leave it out. Its relation colours it only when the relation was disclosed; a decoy
 * reported as a contact is drawn exactly as a contact with the same fields is (ADR-0041). Each blip carries the 2D
 * plot's fade for the observation's age and whether its track is degraded or stale, so the globe dims what the plot
 * dims.
 *
 * <p><b>Range.</b> The smallest of {@link #RANGES} that holds every positioned contact; a contact past the largest
 * is pinned to the shell and marked {@link Blip#beyond}.
 */
public final class RadarGlobe {

    /** The globe's range steps, metres. */
    public static final double[] RANGES = {250.0, 500.0, 1_000.0, 2_000.0, 5_000.0, 10_000.0};

    /** The most blips a globe draws, nearest the selected and the locked first. */
    public static final int MAX_BLIPS = 64;

    private RadarGlobe() {
    }

    /** How a blip was placed. */
    public enum Kind {
        /** At a believed position. */
        POSITIONED,
        /** On the equator at a bearing sector's middle, as far out as a range band. */
        BEARING
    }

    /**
     * One contact on the globe.
     *
     * @param x seat-local right, in globe radii (-1 to 1)
     * @param y seat-local up, in globe radii
     * @param z seat-local forward, in globe radii
     * @param kind how it was placed
     * @param relation its disclosed relation, empty when unknown
     * @param selected whether it is the seat's designated target
     * @param lock the state of the lock the seat holds on it, empty when it holds none
     * @param beyond whether it is further than the globe's range and pinned to its shell
     * @param fade the 2D plot's fade for the observation's age, {@code ContactPlotPresentation.fadeOf}
     * @param dashed whether the track is degraded or stale, which the plot and the overlay dash
     */
    public record Blip(double x, double y, double z, Kind kind, Optional<IffRelation> relation, boolean selected,
            Optional<LockState> lock, boolean beyond, double fade, boolean dashed) {

        public Blip {
            Objects.requireNonNull(relation, "relation");
            Objects.requireNonNull(lock, "lock");
        }

        /**
         * @return whether the seat holds a lock record on it: acquiring, locked, degraded or broken, never unlocked or
         *     released, which hold none
         */
        public boolean locked() {
            return lock.map(RadarGlobe::held).orElse(false);
        }
    }

    /**
     * The globe's picture.
     *
     * @param rangeMetres the range its shell stands for
     * @param blips what it shows
     */
    public record Picture(double rangeMetres, List<Blip> blips) {

        /** An empty globe at its shortest range. */
        public static final Picture EMPTY = new Picture(RANGES[0], List.of());
    }

    /**
     * Places the report's contacts.
     *
     * @param contacts the seat's own contacts, as {@code OverlayContacts} read them from its report
     * @param eyeX the eye's world x (east)
     * @param eyeY the eye's world y
     * @param eyeZ the eye's world z (south)
     * @param worldToSeat the rotation from world axes to seat-local axes, row-major 3x3
     * @return the picture
     */
    public static Picture of(List<OverlayContact> contacts, double eyeX, double eyeY, double eyeZ,
            double[] worldToSeat) {
        Objects.requireNonNull(contacts, "contacts");
        if (worldToSeat.length != 9) {
            throw new IllegalArgumentException("a 3x3 rotation");
        }
        double farthest = 0.0;
        List<OverlayContact> plotted = new ArrayList<>();
        for (OverlayContact contact : contacts) {
            if (contact.state().plotted()) {
                plotted.add(contact);
            }
        }
        for (OverlayContact contact : plotted) {
            if (contact.positioned()) {
                double dx = contact.positionX() - eyeX;
                double dy = contact.positionY() - eyeY;
                double dz = contact.positionZ() - eyeZ;
                farthest = Math.max(farthest, Math.sqrt(dx * dx + dy * dy + dz * dz));
            }
        }
        double range = RANGES[RANGES.length - 1];
        for (double step : RANGES) {
            if (farthest <= step) {
                range = step;
                break;
            }
        }
        List<OverlayContact> ordered = plotted;
        ordered.sort((a, b) -> Integer.compare(rank(a), rank(b)));
        List<Blip> blips = new ArrayList<>();
        double[] world = new double[3];
        double[] seat = new double[3];
        for (OverlayContact contact : ordered) {
            if (blips.size() == MAX_BLIPS) {
                break;
            }
            Optional<LockState> lock = contact.lock();
            double fade = ContactPlotPresentation.fadeOf(Math.max(0, contact.ageTicks()));
            if (contact.positioned()) {
                world[0] = (contact.positionX() - eyeX) / range;
                world[1] = (contact.positionY() - eyeY) / range;
                world[2] = (contact.positionZ() - eyeZ) / range;
                rotate(worldToSeat, world, seat);
                double length = Math.sqrt(seat[0] * seat[0] + seat[1] * seat[1] + seat[2] * seat[2]);
                boolean beyond = length > 1.0;
                if (beyond) {
                    seat[0] /= length;
                    seat[1] /= length;
                    seat[2] /= length;
                }
                blips.add(new Blip(seat[0], seat[1], seat[2], Kind.POSITIONED, contact.relation(), contact.selected(),
                        lock, beyond, fade, contact.dashed()));
            } else if (contact.bearing() && contact.ranged() && contact.rangeBucketCount() > 0) {
                double bearing = Math.toRadians((contact.bearingFromDegrees() + contact.bearingToDegrees()) / 2.0);
                double out = Math.max(0.3, Math.min(1.0, (contact.rangeBucket() + 0.5) / contact.rangeBucketCount()));
                // Clockwise from north (-z) on a level plane.
                world[0] = Math.sin(bearing);
                world[1] = 0.0;
                world[2] = -Math.cos(bearing);
                rotate(worldToSeat, world, seat);
                double flat = Math.sqrt(seat[0] * seat[0] + seat[2] * seat[2]);
                if (flat < 1e-6) {
                    continue;
                }
                blips.add(new Blip(seat[0] / flat * out, 0.0, seat[2] / flat * out, Kind.BEARING,
                        contact.relation(), contact.selected(), lock, false, fade, contact.dashed()));
            }
        }
        return new Picture(range, List.copyOf(blips));
    }

    /** The selected contact first, then locked ones, then the rest in the report's order. */
    private static int rank(OverlayContact contact) {
        if (contact.selected()) {
            return 0;
        }
        return contact.lock().map(RadarGlobe::held).orElse(false) ? 1 : 2;
    }

    /**
     * @param state a lock state
     * @return whether it is a lock record the seat holds: not {@code UNLOCKED} and not {@code RELEASED}, the two
     *     states that hold none
     */
    public static boolean held(LockState state) {
        return state != LockState.RELEASED && state != LockState.UNLOCKED;
    }

    private static void rotate(double[] m, double[] in, double[] out) {
        out[0] = m[0] * in[0] + m[1] * in[1] + m[2] * in[2];
        out[1] = m[3] * in[0] + m[4] * in[1] + m[5] * in[2];
        out[2] = m[6] * in[0] + m[7] * in[1] + m[8] * in[2];
    }
}
