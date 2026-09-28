package dev.voidcraft.model.helm;

/**
 * The Helm's throttle lever: how much of a full-deflection key a pilot's stick asks for, in
 * thousandths (Issue #283, ADR-0077).
 *
 * <p>It scales the <i>stick</i> — every maneuver key's linear and angular demand, and the climb
 * rate Up and Down command under hover — and nothing else. Weight support, the levelling and
 * altitude hold hover adds, damping, heading hold, velocity match and an emergency stop are
 * assists rather than a pilot's ask, and none of them is scaled: a hull at ten per cent throttle
 * hovers, holds her altitude and stops exactly as she does at full. That split is what
 * {@link FlightController#demand(HelmIntent, dev.voidcraft.model.ship.ShipKinematics, AssistGains,
 * java.util.Optional, double)} implements.
 *
 * <p>It is not {@link HelmIntent#throttle()}. That field is part of one intent — the scale a
 * client puts on one stick — and a console key always sends it full; this lever is state the
 * server keeps for the ship's Helm between keys, and multiplies whatever stick arrives.
 *
 * @param permille the lever position, {@code [0, 1000]}
 */
public record HelmThrottle(int permille) {

    /** The lever's lowest position: the stick asks for nothing. */
    public static final int MIN_PERMILLE = 0;

    /** The lever's highest position: a key asks for its full deflection. */
    public static final int MAX_PERMILLE = 1000;

    /** Full throttle, which is what every Helm starts at so a ship nobody has touched flies as before. */
    public static final HelmThrottle FULL = new HelmThrottle(MAX_PERMILLE);

    public HelmThrottle {
        if (permille < MIN_PERMILLE || permille > MAX_PERMILLE) {
            throw new IllegalArgumentException(
                    "throttle must be in [" + MIN_PERMILLE + ", " + MAX_PERMILLE + "] permille, got " + permille);
        }
    }

    /**
     * A lever position, pinned to the lever's travel rather than refused.
     *
     * @param permille any value
     * @return the nearest position on the lever
     */
    public static HelmThrottle clamped(long permille) {
        return new HelmThrottle((int) Math.max(MIN_PERMILLE, Math.min(MAX_PERMILLE, permille)));
    }

    /**
     * The lever moved by a step, stopping at either end.
     *
     * @param deltaPermille the step; negative lowers it
     * @return the new position
     */
    public HelmThrottle stepped(int deltaPermille) {
        return clamped((long) permille + deltaPermille);
    }

    /**
     * The lever as the multiplier the flight controller puts on the stick.
     *
     * @return {@code permille / 1000}, in {@code [0, 1]}
     */
    public double fraction() {
        return permille / (double) MAX_PERMILLE;
    }

    /**
     * Whether the stick can ask for anything at all.
     *
     * @return false at zero, where every key is a centred stick
     */
    public boolean open() {
        return permille > MIN_PERMILLE;
    }
}
