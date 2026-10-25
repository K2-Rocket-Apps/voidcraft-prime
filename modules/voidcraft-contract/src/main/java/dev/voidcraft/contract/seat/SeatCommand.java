package dev.voidcraft.contract.seat;

import java.util.Objects;

/**
 * One request from a seated player's client (ADR-0130 D4): what the {@code voidcraft:seat_command} channel carries.
 *
 * <p>A request names nothing but itself. The server resolves the sender's own seat, session, station and ship;
 * a client can never name another seat, another session or another ship. Ship commands among these become ordinary
 * station envelopes through the same ten stages a console's do. {@link Stand} and {@link Release} are not ship
 * commands at all: they are the seat's own lifecycle, which nothing about the ship may refuse (ADR-0129 D6).
 */
public sealed interface SeatCommand {

    /** The largest magnitude an analog axis byte carries; it maps to full deflection. */
    int AXIS_FULL = 127;

    /**
     * A console button, answered by that console's own button logic under the seat's session.
     *
     * @param page whose button
     * @param button the console's button id, a signed byte as the console menus send it
     */
    record Button(SeatPage page, int button) implements SeatCommand {
        public Button {
            Objects.requireNonNull(page, "page");
            if (button < Byte.MIN_VALUE || button > Byte.MAX_VALUE) {
                throw new IllegalArgumentException("a console button id is a signed byte");
            }
        }
    }

    /**
     * The analog stick: translation and rotation in ship-local axes (ADR-0062), each in
     * {@code [-AXIS_FULL, AXIS_FULL]}. All zeros is a centred stick.
     *
     * @param translateX port (+) or starboard (-)
     * @param translateY up (+) or down (-)
     * @param translateZ forward (+) or back (-)
     * @param pitch about +X
     * @param yaw about +Y, positive swings the bow to port
     * @param roll about +Z
     */
    record Stick(int translateX, int translateY, int translateZ, int pitch, int yaw, int roll)
            implements SeatCommand {

        /** A centred stick. */
        public static final Stick CENTRED = new Stick(0, 0, 0, 0, 0, 0);

        public Stick {
            axis(translateX);
            axis(translateY);
            axis(translateZ);
            axis(pitch);
            axis(yaw);
            axis(roll);
        }

        private static void axis(int value) {
            if (value < -AXIS_FULL || value > AXIS_FULL) {
                throw new IllegalArgumentException("an axis is in [-" + AXIS_FULL + ", " + AXIS_FULL + "]");
            }
        }

        /**
         * @param value an axis byte
         * @return its deflection in {@code [-1, 1]}
         */
        public static double deflection(int value) {
            return value / (double) AXIS_FULL;
        }
    }

    /**
     * The throttle lever set outright.
     *
     * @param permille the lever, 0 to 1000
     */
    record Throttle(int permille) implements SeatCommand {
        public Throttle {
            if (permille < 0 || permille > 1000) {
                throw new IllegalArgumentException("the throttle lever is 0 to 1000 permille");
            }
        }
    }

    /**
     * Held fighter input through the same ship-local stick, with independent physical assists.
     *
     * @param stick bounded ship-local axes
     * @param stabilization oppose angular velocity without levelling attitude
     * @param velocityDamping oppose linear velocity
     * @param brake ignore held axes and damp both velocities, preserving weight support
     */
    record FlightStick(Stick stick, boolean stabilization, boolean velocityDamping, boolean brake)
            implements SeatCommand {
        public FlightStick {
            Objects.requireNonNull(stick, "stick");
        }
    }

    /** Designate one contact this seat holds, by the token its own report names it with. */
    record Designate(long contactToken) implements SeatCommand {
        public Designate {
            if (contactToken <= 0) {
                throw new IllegalArgumentException("a contact token is positive");
            }
        }
    }

    /** Stand up: release control and leave the seat. Never refused (ADR-0129 D6). */
    record Stand() implements SeatCommand {
    }

    /** Release control and stay seated (ADR-0129 D6). Never refused. */
    record Release() implements SeatCommand {
    }

    /** Take control again while seated, after a release or a lost lease: an ordinary seating attempt. */
    record Take() implements SeatCommand {
    }

    /**
     * A Captain taking, or handing back, one console's controls from the command chair (ADR-0132). It becomes a
     * {@code voidcraft:command.claim_console} envelope; the pipeline decides whether this seat may.
     *
     * @param console whose controls: the page names the console role
     * @param take true to take them, false to hand them back
     */
    record Claim(SeatPage console, boolean take) implements SeatCommand {
        public Claim {
            Objects.requireNonNull(console, "console");
        }
    }
}
