package dev.voidcraft.domain.collision;

import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;

/**
 * Issue #685 (E3): the Helm's collision warning, computed on the server for one seated Helm from what her own ship
 * knows: the contacts her crew's sensors disclose (a cloaked ship is never passed in, so it gives no warning) and a
 * bounded terrain probe along her velocity, whose unloaded samples are "no data", never "clear".
 *
 * <p>A contact is two spheres moving straight: the closest point of approach is at
 * {@code t = -(r . v) / |v|^2}, clamped into {@code [0, horizon]}, with {@code r} the contact's position and {@code v}
 * its velocity relative to her own; where the spheres would touch, the time given is to first contact. It warns when
 * the spheres would come within their combined radius plus a margin (CAUTION) or touch (COLLISION), within the
 * horizon (CAUTION) or the short horizon (COLLISION). Terrain warns at the
 * first solid sample along her path, by the time she takes to reach it at her current speed.
 *
 * <p>Pure and allocation-light: bounded by the caller's contact list (at most {@link #MAX_CONTACTS}) and probe length
 * (at most {@link #MAX_SAMPLES}).
 */
public final class CollisionWarning {

    /** The most contacts one Helm's warning considers; the caller passes the nearest. */
    public static final int MAX_CONTACTS = 32;
    /** The most terrain samples one probe holds. */
    public static final int MAX_SAMPLES = 64;
    /** How far ahead a CAUTION looks, in seconds. */
    public static final double HORIZON_SECONDS = 15.0;
    /** How far ahead a COLLISION looks, in seconds. */
    public static final double SHORT_HORIZON_SECONDS = 5.0;
    /** The clearance beyond the combined radius that still draws a CAUTION, in metres. */
    public static final double MARGIN_METRES = 10.0;
    /** Below this closing speed nothing warns: a ship parked beside another is not about to hit it. */
    public static final double MIN_CLOSING_SPEED = 0.5;

    /** How grave a warning is. */
    public enum Band { CLEAR, CAUTION, COLLISION }

    /** What a warning is about. */
    public enum Source { CONTACT, TERRAIN }

    /** What one terrain sample along her path found. */
    public enum Ground { CLEAR, SOLID, UNKNOWN }

    /**
     * One contact her sensors hold.
     *
     * @param token the seat's own token for it (never a server ship key)
     * @param position its centre
     * @param velocity its velocity
     * @param radius its bounding radius, metres
     */
    public record Contact(long token, WorldPoint position, WorldVector velocity, double radius) {
        public Contact {
            Objects.requireNonNull(position, "position");
            Objects.requireNonNull(velocity, "velocity");
            if (!(radius >= 0) || !Double.isFinite(radius)) {
                throw new IllegalArgumentException("radius must be finite and not negative");
            }
        }
    }

    /**
     * One terrain sample along her velocity.
     *
     * @param distance metres from her hull's leading edge along her path
     * @param ground what is there
     */
    public record Sample(double distance, Ground ground) {
        public Sample {
            Objects.requireNonNull(ground, "ground");
            if (!(distance >= 0) || !Double.isFinite(distance)) {
                throw new IllegalArgumentException("distance must be finite and not negative");
            }
        }
    }

    /**
     * The warning one Helm is shown.
     *
     * @param band how grave
     * @param source what it is about, empty when clear
     * @param seconds time to the closest approach or to the ground, when not clear
     * @param closingSpeed closing speed, m/s, when not clear
     * @param contact the seat's token for the contact, when it is one
     * @param terrainNoData whether the probe met unloaded terrain before any solid sample
     */
    public record Result(Band band, Optional<Source> source, double seconds, double closingSpeed,
            OptionalLong contact, boolean terrainNoData) {

        /** Nothing ahead. */
        public static Result clear(boolean terrainNoData) {
            return new Result(Band.CLEAR, Optional.empty(), 0, 0, OptionalLong.empty(), terrainNoData);
        }
    }

    private CollisionWarning() {
    }

    /**
     * @param position her centre
     * @param velocity her velocity
     * @param radius her bounding radius, metres
     * @param contacts the contacts her sensors disclose, at most {@link #MAX_CONTACTS}
     * @param probe terrain samples along her velocity, nearest first, at most {@link #MAX_SAMPLES}
     * @return the gravest warning, ties going to the soonest
     */
    public static Result assess(WorldPoint position, WorldVector velocity, double radius, List<Contact> contacts,
            List<Sample> probe) {
        Objects.requireNonNull(position, "position");
        Objects.requireNonNull(velocity, "velocity");
        if (contacts.size() > MAX_CONTACTS || probe.size() > MAX_SAMPLES) {
            throw new IllegalArgumentException("contacts or probe exceed their bounds");
        }
        Result best = null;
        for (Contact contact : contacts) {
            Optional<Result> warning = contact(position, velocity, radius, contact);
            if (warning.isPresent() && graver(warning.get(), best)) {
                best = warning.get();
            }
        }
        boolean noData = false;
        double speed = velocity.length();
        for (Sample sample : probe) {
            if (sample.ground() == Ground.UNKNOWN) {
                noData = true;
                break;
            }
            if (sample.ground() == Ground.SOLID) {
                if (speed >= MIN_CLOSING_SPEED) {
                    double seconds = sample.distance() / speed;
                    Band band = seconds <= SHORT_HORIZON_SECONDS ? Band.COLLISION
                            : seconds <= HORIZON_SECONDS ? Band.CAUTION : Band.CLEAR;
                    if (band != Band.CLEAR) {
                        Result terrain = new Result(band, Optional.of(Source.TERRAIN), seconds, speed,
                                OptionalLong.empty(), false);
                        if (graver(terrain, best)) {
                            best = terrain;
                        }
                    }
                }
                break;
            }
        }
        if (best == null) {
            return Result.clear(noData);
        }
        return new Result(best.band(), best.source(), best.seconds(), best.closingSpeed(), best.contact(), noData);
    }

    private static Optional<Result> contact(WorldPoint position, WorldVector velocity, double radius,
            Contact contact) {
        WorldVector r = contact.position().minus(position);
        WorldVector v = contact.velocity().minus(velocity);
        double distance = r.length();
        double closing = distance > 0 ? -r.dot(v) / distance : v.length();
        if (closing < MIN_CLOSING_SPEED) {
            return Optional.empty();
        }
        double vv = v.dot(v);
        double t = vv > 0 ? Math.max(0, Math.min(HORIZON_SECONDS, -r.dot(v) / vv)) : 0;
        double miss = r.plus(v.scaled(t)).length();
        double touch = radius + contact.radius();
        // Where the spheres would touch, the warning gives the time to first contact, not to the closest approach.
        double seconds = miss <= touch && vv > 0
                ? Math.max(0, t - Math.sqrt(touch * touch - miss * miss) / Math.sqrt(vv)) : t;
        Band band;
        if (miss <= touch && seconds <= SHORT_HORIZON_SECONDS) {
            band = Band.COLLISION;
        } else if (miss <= touch + MARGIN_METRES) {
            band = Band.CAUTION;
        } else {
            return Optional.empty();
        }
        return Optional.of(new Result(band, Optional.of(Source.CONTACT), seconds, closing,
                OptionalLong.of(contact.token()), false));
    }

    private static boolean graver(Result candidate, Result best) {
        if (best == null) {
            return true;
        }
        int order = Integer.compare(candidate.band().ordinal(), best.band().ordinal());
        return order > 0 || (order == 0 && candidate.seconds() < best.seconds());
    }
}
