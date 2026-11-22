package dev.voidcraft.model.warp;

import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * Issue #43, ADR-0171: the vocabulary of a ship's warp drive. Warp is a server-owned state machine separate from
 * ordinary propulsion (VISION D-007): it validates a confirmed route's warp leg, charges the ship's warp coils from her
 * own power, waits for her crew to confirm, carries the hull and everything inside her bubble through the subspace
 * corridor, and drops her out at the far end, or wherever along the lane she was when she had to stop. Nothing here
 * names a coordinate: positions are the runtime's, from committed state.
 *
 * <p>Every enum's ordinals are wire and save order: append only.
 */
public final class Warp {

    private Warp() {
    }

    /** Where a ship's drive is. */
    public enum State {
        /** No warp in hand. */
        IDLE,
        /** Armed: the guards are being checked before any power is drawn. */
        VALIDATING,
        /** The coils are drawing power into the field. */
        CHARGING,
        /** The field is full; waiting for the crew's confirmation and a slow enough ship. */
        READY,
        /** Spinning up: the stick is neutral, the hull held, the bubble's roster taken. */
        ENGAGING,
        /** Inside the bubble, in the corridor; progress runs on the clock. */
        TRANSIT,
        /** Leaving transit early, at the lane point the drive had reached. */
        DROPPING_OUT,
        /** Being placed at the arrival point. */
        ARRIVING,
        /** The coils are venting heat; another warp waits. */
        COOLDOWN,
        /** A restart found a warp in the journal; ownership is being observed before anything moves. */
        RECOVERING,
        /** Recovery could not prove where the hull is; nothing about her warp acts until an operator does. */
        QUARANTINED;

        /** @return whether the hull is out of ordinary space (the corridor), so ordinary actions are refused */
        public boolean inWarp() {
            return this == ENGAGING || this == TRANSIT || this == DROPPING_OUT || this == ARRIVING;
        }

        /** @return whether a request is in hand, so another arm is refused as busy */
        public boolean busy() {
            return this != IDLE && this != COOLDOWN;
        }

        public String word() {
            return name().toLowerCase(Locale.ROOT).replace('_', ' ');
        }
    }

    /** What the crew asked the drive to do. */
    public enum Intent {
        /** Validate and charge the confirmed route's warp leg from her present system. */
        ARM,
        /** Engineering's (or the Captain's) confirmation that the drive may engage. */
        CONFIRM,
        /** Engage: go to warp. */
        ENGAGE,
        /** Stand down before transit, or drop out of transit where she is. */
        ABORT,
        /** After a drop-out, warp on along the same lane to where she was going. */
        RESUME,
        /** After a drop-out, warp back along the same lane to where she came from. */
        RETURN;

        public String word() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /**
     * Why the drive refused, stood down or will not go. Every reason says what to do about it, because the crew can
     * act on a reason and cannot act on "failed".
     */
    public enum Refusal {
        NONE("accepted", ""),
        DISABLED("warp is switched off on this server", "ask the operator"),
        UNAVAILABLE("the warp runtime is unavailable or recovering", "wait for it to come back"),
        NO_ROUTE("no warp route is armed", "pick a star in another system on the star map: GO THERE \u00b7 WARP"),
        ROUTE_STALE("the confirmed route is stale", "confirm the route again on the star map"),
        ROUTE_SUPERSEDED("the route changed since it was reviewed", "review and confirm the route again"),
        NO_WARP_LEG("the route stays in this star system: it is flown, not warped",
                "warp is for other stars: UP on the star map, pick one such as Alpha Centauri"),
        NOT_AT_LEG_START("the ship is not in the system the warp leg starts from", "fly to the leg's start"),
        NO_DRIVE("the ship has no warp coils", "fit warp coils"),
        COIL_DAMAGED("a warp coil is damaged", "repair the warp coils"),
        COIL_OVERHEATED("the warp coils are too hot", "let them cool, or improve coolant"),
        CORE_OFFLINE("no reactor is producing power", "restart a reactor"),
        CORE_OVERHEATED("a reactor is overheating", "lower its target, flush coolant, or wait"),
        COOLING_FAILED("a reactor's cooling is damaged", "repair the reactor's cooling"),
        INSUFFICIENT_POWER("the coils are not getting enough power", "raise reactor output or shed other loads"),
        NAVIGATION_LOST("navigation is lost: her Helm, computer core or sensors are down", "repair them"),
        UNSAFE_CONDITION("the ship is in critical condition", "repair critical damage first"),
        DESTROYED("the ship is destroyed or mission killed", ""),
        DESTINATION_UNAVAILABLE("the destination cannot be reached now", "try again, or choose another route"),
        BLOCKED("a system holds state that cannot go to warp", "release it (tractor, transport, kept course)"),
        POLICY("the ship may not warp out of her present match or scenario", ""),
        TOO_FAST("the ship is moving too fast to form a bubble", "slow to under 40 m/s"),
        IN_GRAVITY_WELL("the ship is too close to a body", "fly clear of its approach radius"),
        NOT_IN_SPACE("the ship is not in open space", "leave orbit first"),
        NOT_CONFIRMED("Engineering has not confirmed", "Engineering or the Captain confirms"),
        NOT_CHARGED("the field is not full", "wait for the charge"),
        BUBBLE_FULL("more people and things are inside the bubble than a warp carries", "fewer aboard"),
        BUSY("a warp is already in hand", "abort it first"),
        COOLDOWN("the coils are still cooling down", "wait for them to cool"),
        NOTHING_TO_ABORT("there is no warp to abort", ""),
        NOTHING_TO_RESUME("there is no interrupted lane to resume", ""),
        TOO_LATE("the drive is already placing her; it cannot be stopped now", ""),
        NOT_AUTHORISED("that station may not do that", "use the Helm, Engineering or the Captain's chair"),
        NOTHING_ARMED("no warp is armed", "arm one from the Helm");

        private final String text;
        private final String fix;

        Refusal(String text, String fix) {
            this.text = text;
            this.fix = fix;
        }

        /** @return what is wrong, in a sentence fragment */
        public String text() {
            return text;
        }

        /** @return what the crew can do about it; empty when nothing can be done */
        public String fix() {
            return fix;
        }
    }

    /** Why a transit ended early. Ordinals are wire and save order (append only). */
    public enum DropCause {
        /** No early drop. */
        NONE,
        /** A crew member pressed ABORT in transit. */
        ABORTED,
        /** The coils' sustain power failed. */
        POWER_LOST,
        /** The coils overheated. */
        COIL_OVERHEAT,
        /** A warp coil was destroyed or the drive lost a coil it needed. */
        COIL_LOST,
        /** A reactor scrammed or every reactor stopped. */
        CORE_LOST,
        /** A hazard or interdiction hook pulled her out. */
        INTERDICTED,
        /** A restart could not continue the transit. */
        RECOVERY,
        /** The destination could not take her when she arrived (it left the registry, or nowhere was clear). */
        DESTINATION_LOST
    }

    /** One line of the guards checklist the crew sees: a check and whether it passes. */
    public record Check(Refusal check, boolean passes) {
        public Check {
            Objects.requireNonNull(check, "check");
        }
    }

    /**
     * What the crew of one ship is told about her drive, a projection of committed server state. Percentages are
     * whole permille so the record is exact on the wire.
     *
     * @param request the warp's request number, zero when none has ever been armed
     * @param state where the drive is
     * @param refusal what is holding it, or {@link Refusal#NONE}
     * @param dropCause why the last transit ended early, or {@link DropCause#NONE}
     * @param fromName the system the lane starts from, empty when idle
     * @param toName the system it leads to, empty when idle
     * @param chargePermille the field's charge, 0 to 1000
     * @param coilHeatPermille the coils' heat against their limit, 0 to 1000 (more is overheating)
     * @param progressPermille how far along the lane, 0 to 1000
     * @param etaTicks ticks to arrival in transit, or to a full field while charging; zero otherwise
     * @param confirmed whether the crew has confirmed
     * @param headingX the lane's direction of travel, x, a horizontal unit vector with {@code headingZ}; both zero when
     *     no leg is in hand (the crew's own ship's heading, for the tunnel the windows show)
     * @param headingZ the lane's direction of travel, z
     * @param checks the guards checklist, at most {@link #MAX_CHECKS}
     */
    public record Progress(long request, State state, Refusal refusal, DropCause dropCause, String fromName,
            String toName, int chargePermille, int coilHeatPermille, int progressPermille, long etaTicks,
            boolean confirmed, float headingX, float headingZ, List<Check> checks) {

        /** The longest system name sent. */
        public static final int MAX_NAME = 40;
        /** The most checklist lines sent. */
        public static final int MAX_CHECKS = 16;
        /** The most a coil heat reading reports (it may run past the limit). */
        public static final int MAX_HEAT_PERMILLE = 2000;

        public Progress {
            Objects.requireNonNull(state, "state");
            Objects.requireNonNull(refusal, "refusal");
            Objects.requireNonNull(dropCause, "dropCause");
            Objects.requireNonNull(fromName, "fromName");
            Objects.requireNonNull(toName, "toName");
            checks = List.copyOf(Objects.requireNonNull(checks, "checks"));
            if (request < 0 || fromName.length() > MAX_NAME || toName.length() > MAX_NAME
                    || chargePermille < 0 || chargePermille > 1000 || coilHeatPermille < 0
                    || coilHeatPermille > MAX_HEAT_PERMILLE || progressPermille < 0 || progressPermille > 1000
                    || etaTicks < 0 || checks.size() > MAX_CHECKS
                    || !Float.isFinite(headingX) || !Float.isFinite(headingZ)
                    || Math.abs(headingX) > 1.01f || Math.abs(headingZ) > 1.01f) {
                throw new IllegalArgumentException("invalid warp progress");
            }
        }

        /** @return the record for a ship whose drive has never been armed */
        public static Progress idle() {
            return new Progress(0, State.IDLE, Refusal.NONE, DropCause.NONE, "", "", 0, 0, 0, 0, false, 0f, 0f,
                    List.of());
        }
    }

    /**
     * What an observer near a warping ship is told (ADR-0171 D8): what happened, where, how big the bubble was and
     * which way it went. Nothing about the route, the destination or the ship's name.
     *
     * @param kind what happened
     * @param x world x of the bubble's centre
     * @param y world y
     * @param z world z
     * @param radius the bubble's radius, metres, 1 to 512
     * @param headingX the direction of travel's x, a unit vector in the horizontal plane with {@code headingZ}
     * @param headingZ the direction of travel's z
     */
    public record Event(EventKind kind, double x, double y, double z, float radius, float headingX, float headingZ) {
        public Event {
            Objects.requireNonNull(kind, "kind");
            if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z) || !(radius >= 1 && radius <= 512)
                    || !Float.isFinite(headingX) || !Float.isFinite(headingZ)
                    || Math.abs(headingX * headingX + headingZ * headingZ - 1) > 0.01f) {
                throw new IllegalArgumentException("invalid warp event");
            }
        }
    }

    /** A public, observer-facing warp event: no route, no destination, no ship name. Ordinals are wire order. */
    public enum EventKind {
        /** A ship formed her bubble and left. */
        DEPART,
        /** A ship arrived at the end of her lane. */
        ARRIVE,
        /** A ship dropped out of warp early. */
        DROP_OUT,
        /** Issue #43's hazards: the field shook in transit; told to her own crew only, for the tunnel's shudder. */
        TURBULENCE
    }
}
