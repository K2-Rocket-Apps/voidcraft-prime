package dev.voidcraft.model.warp;

import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldVector;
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
        RETURN,
        /**
         * The Captain's emergency warp override (ADR-0171 Amendment 5): arm the confirmed route's warp leg, or switch
         * a warp already being prepared, into emergency mode. It overrides the drive's procedural restrictions
         * (Engineering's confirmation, critical condition, damaged coils, reactor heat warnings) for this one warp
         * attempt and never its physical ones. Appended, so no intent's wire number moves.
         */
        EMERGENCY;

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
        NO_ROUTE("no warp route is armed", "pick a planet or another star on the star map: GO THERE \u00b7 WARP"),
        ROUTE_STALE("the confirmed route is stale", "confirm the route again on the star map"),
        ROUTE_SUPERSEDED("the route changed since it was reviewed", "review and confirm the route again"),
        NO_WARP_LEG("the route has no warp jump from here: it is flown, not warped",
                "pick a planet farther off, or another star, on the star map"),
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
        BLOCKED("a system holds state that cannot go to warp",
                "release it (tractor, transport, kept course), or wait for the planet crossing"),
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
        NOTHING_ARMED("no warp is armed", "arm one from the Helm"),
        /**
         * ADR-0171 Amendment 5: she is mission killed (ADR-0121), not destroyed. Ordinary warp is refused as
         * {@link #DESTROYED}; an emergency warp overrides it. Appended, so no refusal's wire number moves.
         */
        MISSION_KILLED("the ship is mission killed", "repair her, or authorise an emergency warp"),
        /**
         * ADR-0171 Amendment 5: an emergency warp needs at least one working coil; the coils she has are all damaged
         * or not operating. Appended, so no refusal's wire number moves.
         */
        NO_FUNCTIONAL_COIL("no warp coil is working", "repair at least one warp coil");

        /**
         * ADR-0171 Amendment 5's classification of every restriction: whether an emergency warp overrides it. An
         * overridable restriction is a procedure, a safety margin or someone's sign-off; its physical consequence
         * (heat, a scram, a lost coil) is still simulated. Everything else is physical, or the server's and the game
         * mode's, and holds an emergency warp exactly as it holds an ordinary one. The switch names every value, so a
         * new one cannot be added without deciding which it is.
         *
         * @return whether an emergency warp overrides this restriction
         */
        public boolean overridable() {
            return switch (this) {
                // Procedural: a sign-off, a condition alarm, a safety margin, a mission kill, a cooldown threshold.
                case NOT_CONFIRMED, UNSAFE_CONDITION, MISSION_KILLED, COIL_DAMAGED, CORE_OVERHEATED, COOLING_FAILED,
                        COOLDOWN -> true;
                // Physical, the server's or the game mode's: they hold an emergency warp too.
                case NONE, DISABLED, UNAVAILABLE, NO_ROUTE, ROUTE_STALE, ROUTE_SUPERSEDED, NO_WARP_LEG,
                        NOT_AT_LEG_START, NO_DRIVE, COIL_OVERHEATED, CORE_OFFLINE, INSUFFICIENT_POWER,
                        NAVIGATION_LOST, DESTROYED, DESTINATION_UNAVAILABLE, BLOCKED, POLICY, TOO_FAST,
                        IN_GRAVITY_WELL, NOT_IN_SPACE, NOT_CHARGED, BUBBLE_FULL, BUSY, NOTHING_TO_ABORT,
                        NOTHING_TO_RESUME, TOO_LATE, NOT_AUTHORISED, NOTHING_ARMED, NO_FUNCTIONAL_COIL -> false;
            };
        }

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
     * @param emergency whether this warp attempt runs under the Captain's emergency override (ADR-0171 Amendment 5)
     * @param coils her warp coils that still count as coils (not destroyed or inoperative), at most {@link #MAX_COILS}
     * @param functionalCoils of those, the coils that can drive a warp (operational, full health)
     * @param emergencyBlock the first physical restriction that would stop an emergency warp from here, or
     *     {@link Refusal#NONE} when one is physically possible; never an {@link Refusal#overridable() overridable} one
     * @param overridden the procedural restrictions failing now that an emergency warp overrides (or would), at most
     *     {@link #MAX_OVERRIDES}, each {@link Refusal#overridable() overridable}
     */
    public record Progress(long request, State state, Refusal refusal, DropCause dropCause, String fromName,
            String toName, int chargePermille, int coilHeatPermille, int progressPermille, long etaTicks,
            boolean confirmed, float headingX, float headingZ, List<Check> checks, boolean emergency, int coils,
            int functionalCoils, Refusal emergencyBlock, List<Refusal> overridden) {

        /** The longest system name sent. */
        public static final int MAX_NAME = 40;
        /** The most checklist lines sent. */
        public static final int MAX_CHECKS = 16;
        /** The most a coil heat reading reports (it may run past the limit). */
        public static final int MAX_HEAT_PERMILLE = 2000;
        /** The most overridden restrictions sent. */
        public static final int MAX_OVERRIDES = 8;
        /** The most coils a count reports (a count past it is sent as this). */
        public static final int MAX_COILS = 0xFFFF;

        public Progress {
            Objects.requireNonNull(state, "state");
            Objects.requireNonNull(refusal, "refusal");
            Objects.requireNonNull(dropCause, "dropCause");
            Objects.requireNonNull(fromName, "fromName");
            Objects.requireNonNull(toName, "toName");
            Objects.requireNonNull(emergencyBlock, "emergencyBlock");
            checks = List.copyOf(Objects.requireNonNull(checks, "checks"));
            overridden = List.copyOf(Objects.requireNonNull(overridden, "overridden"));
            if (request < 0 || fromName.length() > MAX_NAME || toName.length() > MAX_NAME
                    || chargePermille < 0 || chargePermille > 1000 || coilHeatPermille < 0
                    || coilHeatPermille > MAX_HEAT_PERMILLE || progressPermille < 0 || progressPermille > 1000
                    || etaTicks < 0 || checks.size() > MAX_CHECKS
                    || !Float.isFinite(headingX) || !Float.isFinite(headingZ)
                    || Math.abs(headingX) > 1.01f || Math.abs(headingZ) > 1.01f
                    || coils < 0 || coils > MAX_COILS || functionalCoils < 0 || functionalCoils > coils
                    || emergencyBlock.overridable() || overridden.size() > MAX_OVERRIDES
                    || overridden.stream().anyMatch(r -> !r.overridable())) {
                throw new IllegalArgumentException("invalid warp progress");
            }
        }

        /** The record as it was before ADR-0171 Amendment 5: no emergency, no coil counts, nothing overridden. */
        public Progress(long request, State state, Refusal refusal, DropCause dropCause, String fromName,
                String toName, int chargePermille, int coilHeatPermille, int progressPermille, long etaTicks,
                boolean confirmed, float headingX, float headingZ, List<Check> checks) {
            this(request, state, refusal, dropCause, fromName, toName, chargePermille, coilHeatPermille,
                    progressPermille, etaTicks, confirmed, headingX, headingZ, checks, false, 0, 0, Refusal.NONE,
                    List.of());
        }

        /** @return the record for a ship whose drive has never been armed (nothing known: no route is armed) */
        public static Progress idle() {
            return new Progress(0, State.IDLE, Refusal.NONE, DropCause.NONE, "", "", 0, 0, 0, 0, false, 0f, 0f,
                    List.of(), false, 0, 0, Refusal.NO_ROUTE, List.of());
        }

        /** @return whether an emergency warp is physically possible from here, as far as the server can tell now */
        public boolean emergencyPossible() {
            return emergencyBlock == Refusal.NONE;
        }
    }

    /**
     * What one player's client is told about warp (ADR-0171 Amendment 7): which ship's drive it is about, and whether
     * they are aboard her. A client holds one of these at a time. A report about another ship replaces it whole,
     * because request numbers are counted per ship and two ships' records do not compare; one that says the player is
     * no longer {@code aboard} ends everything the client shows from inside her.
     *
     * @param ship the ship, by the engine's id, which is how a client names a ship it draws (never a {@code ShipKey});
     *     {@link #UNKNOWN_SHIP} for a record from before Amendment 7, which named none
     * @param aboard whether the player is aboard her
     * @param progress her drive's progress; {@link Progress#idle()} when the player is not aboard, so that nothing
     *     about her drive reaches someone who has left her
     */
    public record CrewReport(long ship, boolean aboard, Progress progress) {

        /** The ship of a record that named none. */
        public static final long UNKNOWN_SHIP = -1;
        /** Server ticks between two reports of a drive that is busy but unchanged: four a second. */
        public static final int RENEW_TICKS = 5;

        public CrewReport {
            Objects.requireNonNull(progress, "progress");
            if (ship < UNKNOWN_SHIP || !aboard && !progress.equals(Progress.idle())) {
                throw new IllegalArgumentException("invalid warp crew report");
            }
        }

        /** @return the report to someone aboard a ship */
        public static CrewReport aboard(long ship, Progress progress) {
            return new CrewReport(ship, true, progress);
        }

        /** @return the report to someone who is no longer aboard a ship */
        public static CrewReport left(long ship) {
            return new CrewReport(ship, false, Progress.idle());
        }
    }

    /**
     * A hull as someone outside her sees her (ADR-0171 Amendment 9): where she is, how large and which way she points.
     *
     * @param x world x of the centre of her box
     * @param y world y
     * @param z world z
     * @param halfBeam half her box from port to starboard, metres
     * @param halfHeight half her box from keel to top, metres
     * @param halfLength half her box from bow to stern, metres
     * @param attitude how she lies in the world: it turns {@code +z}, her bow, to where she points
     * @param velocityX how fast she moves, metres a second
     * @param velocityY the same, upward
     * @param velocityZ the same, world z
     */
    public record Sighting(double x, double y, double z, float halfBeam, float halfHeight, float halfLength,
            Rotation attitude, float velocityX, float velocityY, float velocityZ) {

        /** The largest half of a box, metres. */
        public static final float MAX_HALF = 1_024;

        public Sighting {
            Objects.requireNonNull(attitude, "attitude");
            if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z) || !half(halfBeam)
                    || !half(halfHeight) || !half(halfLength) || !Float.isFinite(velocityX)
                    || !Float.isFinite(velocityY) || !Float.isFinite(velocityZ)) {
                throw new IllegalArgumentException("invalid sighting of a warping ship");
            }
        }

        private static boolean half(float value) {
            return value > 0 && value <= MAX_HALF;
        }

        /** @return how far the box's corners are from its centre, metres */
        public float radius() {
            return (float) Math.sqrt(halfBeam * halfBeam + halfHeight * halfHeight + halfLength * halfLength);
        }
    }

    /**
     * What someone near a warping ship is told (ADR-0171 D8, Amendment 9): what they can see there. It says nothing of
     * her route, her destination, her name or the engine's id of her.
     *
     * @param kind what is seen
     * @param show which picture this belongs to: the cage that builds round a ship and the shot that ends it have the
     *     same number, and no two pictures share one. It says nothing about the ship
     * @param ship the hull that is seen, or that will be: she comes and goes along her bow
     * @param emergency whether she goes by the emergency override, or was thrown out of her warp
     * @param moment how far on the picture is: for {@link EventKind#FORMING} how full her field is, permille; for every
     *     other kind the ticks since it began
     */
    public record Event(EventKind kind, long show, Sighting ship, boolean emergency, int moment) {

        /** The largest {@link #moment}. */
        public static final int MAX_MOMENT = 1_000;
        /** The ship an event of only a bubble's radius stands for: how her beam, height and length share it. */
        private static final double[] SHARES = {43, 46, 150};
        private static final double SHARED = Math.sqrt(43 * 43 + 46 * 46 + 150 * 150);

        public Event {
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(ship, "ship");
            if (moment < 0 || moment > MAX_MOMENT) {
                throw new IllegalArgumentException("invalid warp event");
            }
        }

        /**
         * An event that says how large the bubble was and which way it went, and nothing of the hull in it: all a
         * version 1 record holds, and all her own crew need of turbulence.
         *
         * @param radius the bubble's radius, metres, 1 to 512
         * @param headingX the direction of travel's x, a unit vector in the horizontal plane with {@code headingZ}
         * @param headingZ the direction of travel's z
         */
        public Event(EventKind kind, double x, double y, double z, float radius, float headingX, float headingZ) {
            this(kind, 0, bubble(x, y, z, radius, headingX, headingZ), kind == EventKind.DROP_OUT, 0);
        }

        private static Sighting bubble(double x, double y, double z, float radius, float headingX, float headingZ) {
            if (!(radius >= 1 && radius <= 512) || !Float.isFinite(headingX) || !Float.isFinite(headingZ)
                    || Math.abs(headingX * headingX + headingZ * headingZ - 1) > 0.01f) {
                throw new IllegalArgumentException("invalid warp event");
            }
            return new Sighting(x, y, z, (float) (radius * SHARES[0] / SHARED), (float) (radius * SHARES[1] / SHARED),
                    (float) (radius * SHARES[2] / SHARED), Rotation.ofAxisAngle(0, 1, 0, Math.atan2(headingX,
                            headingZ)), 0, 0, 0);
        }

        /** @return world x of where it is */
        public double x() {
            return ship.x();
        }

        /** @return world y of where it is */
        public double y() {
            return ship.y();
        }

        /** @return world z of where it is */
        public double z() {
            return ship.z();
        }

        /** @return how large it is: from the middle of her box to its corners, metres */
        public float radius() {
            return ship.radius();
        }

        /** @return the way she goes or comes, unit length: where her bow points */
        public WorldVector course() {
            return ship.attitude().rotate(new ModelVector(0, 0, 1));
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
        TURBULENCE,
        /** ADR-0171 Amendment 9: a ship's field charges, and the blocks of her cage come together round her. */
        FORMING,
        /** She holds still while her drive spins up: the seconds before {@link #DEPART}. */
        SPINNING_UP,
        /** A door opens where a ship is about to come out: the seconds before {@link #ARRIVE} or {@link #DROP_OUT}. */
        OPENING,
        /** Nothing came of it, or this player may no longer see it: that picture ends. */
        OVER;

        /** @return whether this is the moment she goes or comes, rather than the wait for it or its end */
        public boolean shot() {
            return this == DEPART || this == ARRIVE || this == DROP_OUT;
        }

        /** @return whether it is of a ship that comes, rather than one that goes */
        public boolean coming() {
            return this == ARRIVE || this == DROP_OUT || this == OPENING;
        }

        /** @return whether it is the wait for a shot that has not come yet */
        public boolean waiting() {
            return this == FORMING || this == SPINNING_UP || this == OPENING;
        }
    }
}
