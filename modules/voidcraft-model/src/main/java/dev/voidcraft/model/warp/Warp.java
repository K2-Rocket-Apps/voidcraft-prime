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

    /** Which way she goes to warp: what her crew and those outside see and hear, and how fast. Set by her crew. */
    public enum Kind {
        /** The ordinary warp: her bubble forms, the strings are drawn and let go. */
        NORMAL,
        /** Space cracks into blocks, a hole drags her in, and a tunnel carries her, faster than an ordinary warp. */
        TRANSWARP,
        /** Light wraps her hull, and she dives into space as if it were water. */
        RIPTIDE;

        public String word() {
            return name().toLowerCase(Locale.ROOT);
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
        EMERGENCY,
        /** Go by an ordinary warp ({@link Kind#NORMAL}). Appended, with the two after it, so no wire number moves. */
        NORMAL,
        /** Go by transwarp ({@link Kind#TRANSWARP}). */
        TRANSWARP,
        /** Go by Riptide ({@link Kind#RIPTIDE}). */
        RIPTIDE;

        /** @return the kind of warp this order picks, or null for an order that picks none */
        public Kind kind() {
            return switch (this) {
                case NORMAL -> Kind.NORMAL;
                case TRANSWARP -> Kind.TRANSWARP;
                case RIPTIDE -> Kind.RIPTIDE;
                case ARM, CONFIRM, ENGAGE, ABORT, RESUME, RETURN, EMERGENCY -> null;
            };
        }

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
        NO_FUNCTIONAL_COIL("no warp coil is working", "repair at least one warp coil"),
        /**
         * ADR-0171 Amendment 7: her field is full or filling, and it is still turning her onto her lane. Appended, so
         * no refusal's wire number moves.
         */
        NOT_LINED_UP("she is still coming about onto her lane", "wait for her bow"),
        /**
         * ADR-0185: the drive her crew chose needs its core (a Transwarp or Riptide core), and she has none that works
         * and is served. Appended, so no refusal's wire number moves.
         */
        NO_DRIVE_CORE("she has no working core for that drive", "fit and power its core, or choose Warp"),
        /** ADR-0185: the factor asked for is past what her coils, or her drive's core, can reach. Appended. */
        FACTOR_TOO_HIGH("her coils or core cannot reach that factor", "choose a lower factor"),
        /**
         * ADR-0186: INTERCEPT named a field her warp scanner no longer reads (it went, left range, or was never
         * there). Appended, so no refusal's wire number moves.
         */
        NO_WARP_READING("that warp field is no longer read", "intercept a field your warp scanner reads now"),
        /** ADR-0186: her crew's warp scanner reads the field forming but not where its lane goes. */
        LANE_NOT_READ("your warp scanner does not read her lane", "fit a capital warp scanner or better"),
        /** ADR-0186: the lane she is lined up on ends in the system you are in. */
        ALREADY_THERE("her lane ends in the system you are in", "hold here and wait for her"),
        /** ADR-0186: no route from your own charts reaches the end of her lane. */
        NO_INTERCEPT_ROUTE("no route you have charted reaches the end of her lane", "chart it on the star map"),
        /**
         * ADR-0187: SLIPSTREAM catches only a ship whose chase factor is lower than yours (Warp counts one higher in a
         * chase). Appended, as every refusal after it, so no refusal's wire number moves.
         */
        NOT_FASTER("her warp is as high as yours", "raise your warp factor"),
        /**
         * ADR-0187 D20: she is at the end of her lane before you could reach her. A catch any time before that is a
         * catch: her arrival waits for the break-in.
         */
        CATCH_TOO_LATE("she reaches the end of her lane before you could reach her",
                "INTERCEPT her at her arrival instead"),
        /** ADR-0187: your chase factor is the higher, but on this lane her drive is the faster (Transwarp). */
        SHE_IS_FASTER("her drive is faster than yours on this lane", "INTERCEPT her at her arrival instead"),
        /** ADR-0187: you are already further down her lane than she is, so you never come up behind her. */
        AHEAD_OF_HER("you are ahead of her on her lane", "INTERCEPT her at her arrival instead"),
        /**
         * The master plan's section 7: her field is forming and her factor is read, lower than yours, but she has not
         * gone; when and where you would catch her is reckoned once she is in her lane. Appended.
         */
        NOT_GONE_YET("she has not gone to warp yet: the catch is reckoned when she goes",
                "SLIPSTREAM her now and you follow her when she goes"),
        /**
         * ADR-0187: at her tear the ship whose bubble she caught had already left warp (her place's ground was still
         * loading), so there was nothing to join. Appended, as every refusal after it.
         */
        HOST_LEFT_WARP("the ship you caught has left warp", "INTERCEPT her at her arrival instead"),
        /** ADR-0187: at her tear the ship she caught was being recovered by the server, so she could not be joined. */
        HOST_RECOVERING("the ship you caught is being recovered by the server", "wait, then SLIPSTREAM her again"),
        /** ADR-0187: at her tear her own warp had ended or moved on (an abort, a drop-out, a new warp). */
        OWN_WARP_ENDED("your own warp ended before the break-in", "go to warp and SLIPSTREAM her again"),
        /**
         * ADR-0194: the lane is one only Transwarp flies (the lane to Andromeda), and she is not set to Transwarp or
         * has no working Transwarp core. Physical: no emergency warp overrides it. Appended.
         */
        NEEDS_TRANSWARP("this lane is flown only by Transwarp, with a working Transwarp core",
                "repair or fit a Transwarp core, and choose Transwarp");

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
                        NOTHING_TO_RESUME, TOO_LATE, NOT_AUTHORISED, NOTHING_ARMED, NO_FUNCTIONAL_COIL,
                        NOT_LINED_UP, NO_DRIVE_CORE, FACTOR_TOO_HIGH, NO_WARP_READING, LANE_NOT_READ, ALREADY_THERE,
                        NO_INTERCEPT_ROUTE, NOT_FASTER, CATCH_TOO_LATE, SHE_IS_FASTER, AHEAD_OF_HER,
                        NOT_GONE_YET, HOST_LEFT_WARP, HOST_RECOVERING, OWN_WARP_ENDED, NEEDS_TRANSWARP -> false;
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
        DESTINATION_LOST,
        /** ADR-0185: the Transwarp or Riptide core carrying her was destroyed or damaged. Appended. */
        DRIVE_CORE_LOST,
        /** ADR-0187: she rode another ship's bubble as his guest, and it is gone. Appended. */
        HOST_DROPPED,
        /** The master plan's section 9: she flew past the edge of the bubble she rode, and came out alone. Appended. */
        LEFT_BUBBLE
    }

    /**
     * What a move of hers is waiting for, said to her crew once it has waited long enough to notice (ADR-0171
     * Amendment 13's wait for her ground). Ordinals are wire order (append only).
     */
    public enum Waiting {
        /** Nothing worth saying. */
        NONE(""),
        /** Her next place's ground is not built yet, and she is never moved without it. */
        DESTINATION_LOADING("waiting for the destination to load");

        private final String text;

        Waiting(String text) {
            this.text = text;
        }

        /** @return the words for the Helm's strip; empty for {@link #NONE} */
        public String text() {
            return text;
        }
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
     * @param legMetres the length of the leg she is on, metres, 0 when no leg is in hand: with the progress and the
     *     eta it is what her sensors read as the speed and the distance going by in transit
     * @param kind which way she goes: the crew's choice, or Warp for an emergency warp whose drive has no working core
     * @param factor the warp factor she flies at (ADR-0185), 1 to 9; 0 from a sender that said none (version 4)
     * @param topFactor the highest factor her chosen drive reaches now, 1 to 9; 0 from a sender that said none
     * @param drives which drives she can choose now, a bitmask by {@link Kind} ordinal: bit 0 Warp (always), bit 1
     *     Transwarp, bit 2 Riptide (a working core for each)
     */
    public record Progress(long request, State state, Refusal refusal, DropCause dropCause, String fromName,
            String toName, int chargePermille, int coilHeatPermille, int progressPermille, long etaTicks,
            boolean confirmed, float headingX, float headingZ, List<Check> checks, boolean emergency, int coils,
            int functionalCoils, Refusal emergencyBlock, List<Refusal> overridden, double legMetres, Kind kind,
            int factor, int topFactor, int drives, Waiting waiting) {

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
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(waiting, "waiting");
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
                    || overridden.stream().anyMatch(r -> !r.overridable())
                    || !Double.isFinite(legMetres) || legMetres < 0
                    || factor < 0 || factor > WarpFactors.MAX || topFactor < 0 || topFactor > WarpFactors.MAX
                    || (topFactor > 0 && factor > topFactor) || drives < 0 || drives >= 1 << Kind.values().length) {
                throw new IllegalArgumentException("invalid warp progress");
            }
        }

        /** The record before her wait was said (wire version 5): waiting for nothing worth saying. */
        public Progress(long request, State state, Refusal refusal, DropCause dropCause, String fromName,
                String toName, int chargePermille, int coilHeatPermille, int progressPermille, long etaTicks,
                boolean confirmed, float headingX, float headingZ, List<Check> checks, boolean emergency, int coils,
                int functionalCoils, Refusal emergencyBlock, List<Refusal> overridden, double legMetres, Kind kind,
                int factor, int topFactor, int drives) {
            this(request, state, refusal, dropCause, fromName, toName, chargePermille, coilHeatPermille,
                    progressPermille, etaTicks, confirmed, headingX, headingZ, checks, emergency, coils,
                    functionalCoils, emergencyBlock, overridden, legMetres, kind, factor, topFactor, drives,
                    Waiting.NONE);
        }

        /**
         * @param now what her move is waiting for
         * @return this record saying so
         */
        public Progress waitingFor(Waiting now) {
            return new Progress(request, state, refusal, dropCause, fromName, toName, chargePermille,
                    coilHeatPermille, progressPermille, etaTicks, confirmed, headingX, headingZ, checks, emergency,
                    coils, functionalCoils, emergencyBlock, overridden, legMetres, kind, factor, topFactor, drives,
                    now);
        }

        /** The record before ADR-0185 (wire version 4): no factor said, and Warp the only drive offered. */
        public Progress(long request, State state, Refusal refusal, DropCause dropCause, String fromName,
                String toName, int chargePermille, int coilHeatPermille, int progressPermille, long etaTicks,
                boolean confirmed, float headingX, float headingZ, List<Check> checks, boolean emergency, int coils,
                int functionalCoils, Refusal emergencyBlock, List<Refusal> overridden, double legMetres, Kind kind) {
            this(request, state, refusal, dropCause, fromName, toName, chargePermille, coilHeatPermille,
                    progressPermille, etaTicks, confirmed, headingX, headingZ, checks, emergency, coils,
                    functionalCoils, emergencyBlock, overridden, legMetres, kind, 0, 0, 1);
        }

        /**
         * @param way a drive
         * @return whether she can choose it now
         */
        public boolean offers(Kind way) {
            return (drives & 1 << way.ordinal()) != 0;
        }

        /** The record of an ordinary warp (wire versions 1 to 3). */
        public Progress(long request, State state, Refusal refusal, DropCause dropCause, String fromName,
                String toName, int chargePermille, int coilHeatPermille, int progressPermille, long etaTicks,
                boolean confirmed, float headingX, float headingZ, List<Check> checks, boolean emergency, int coils,
                int functionalCoils, Refusal emergencyBlock, List<Refusal> overridden, double legMetres) {
            this(request, state, refusal, dropCause, fromName, toName, chargePermille, coilHeatPermille,
                    progressPermille, etaTicks, confirmed, headingX, headingZ, checks, emergency, coils,
                    functionalCoils, emergencyBlock, overridden, legMetres, Kind.NORMAL);
        }

        /** The record without the leg's length (wire versions 1 and 2): her sensors then read no speed. */
        public Progress(long request, State state, Refusal refusal, DropCause dropCause, String fromName,
                String toName, int chargePermille, int coilHeatPermille, int progressPermille, long etaTicks,
                boolean confirmed, float headingX, float headingZ, List<Check> checks, boolean emergency, int coils,
                int functionalCoils, Refusal emergencyBlock, List<Refusal> overridden) {
            this(request, state, refusal, dropCause, fromName, toName, chargePermille, coilHeatPermille,
                    progressPermille, etaTicks, confirmed, headingX, headingZ, checks, emergency, coils,
                    functionalCoils, emergencyBlock, overridden, 0);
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
     * @param way which way she goes to warp, so those outside see the right one
     * @param seed a {@link EventKind#TURBULENCE}'s own number, so every client draws its blows from the same sides;
     *     zero for every other kind (wire version 3)
     */
    public record Event(EventKind kind, double x, double y, double z, float radius, float headingX, float headingZ,
            Kind way, long seed) {

        /** An ordinary warp's event (wire version 1). */
        public Event(EventKind kind, double x, double y, double z, float radius, float headingX, float headingZ) {
            this(kind, x, y, z, radius, headingX, headingZ, Kind.NORMAL);
        }

        /** An event with no seed (wire version 2). */
        public Event(EventKind kind, double x, double y, double z, float radius, float headingX, float headingZ,
                Kind way) {
            this(kind, x, y, z, radius, headingX, headingZ, way, 0);
        }

        public Event {
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(way, "way");
            if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z) || !(radius >= 1 && radius <= 512)
                    || !Float.isFinite(headingX) || !Float.isFinite(headingZ)
                    || Math.abs(headingX * headingX + headingZ * headingZ - 1) > 0.01f) {
                throw new IllegalArgumentException("invalid warp event");
            }
        }
    }

    /**
     * One ship of a group that goes to warp as one (the owner's order of 2026-12-29), as her crew are told it.
     *
     * @param ship the ship, by the engine id the client knows her by
     * @param place her place in the group, 0 the leader, to 6
     * @param beatSeconds how long after the leader she snaps into the lane, seconds, to a float's precision
     * @param side ADR-0187: the side a guest broke into the bubble on (0 behind, 1 above, 2 below, as
     *     {@code BubbleSlots.Side}), or {@link #FORMATION} for a ship that went to warp with the group
     */
    public record Mate(long ship, int place, double beatSeconds, int side) {
        /** The most places a group has. */
        public static final int PLACES = 7;
        /** The side of a ship that went to warp with her group rather than breaking into it. */
        public static final int FORMATION = 255;

        /** A ship that went to warp with her group. */
        public Mate(long ship, int place, double beatSeconds) {
            this(ship, place, beatSeconds, FORMATION);
        }

        public Mate {
            if (place < 0 || place >= PLACES || !Double.isFinite(beatSeconds) || beatSeconds < 0
                    || beatSeconds > 60 || (side != FORMATION && (side < 0 || side > 2))) {
                throw new IllegalArgumentException("invalid warp group mate");
            }
            // Told as a float: held as one, so what is sent is what is read.
            beatSeconds = (float) beatSeconds;
        }

        /** @return whether she broke into the bubble as a guest */
        public boolean guest() {
            return side != FORMATION;
        }
    }

    /** ADR-0187: how a break-in stands, in a crew's cue. Ordinals are wire order; new stages go last. */
    public enum BreachStage {
        /** A chaser's catch is solved: the crew of the ship she chases, if their scanner reads, are told she comes. */
        CLOSING,
        /** The tear is locked and told ahead: {@link Breach#tearInTicks()} until the wall rips. */
        BREAKING_IN,
        /** The wall rips now: the film's q = 0, sent when the chaser's move is really made. */
        TEAR,
        /** She is in the bubble, at her place. */
        JOINED,
        /** The break-in will not happen: what was told of it is let go. */
        FAILED,
        /**
         * The Movie's lost: a chase told (closing, or its tear locked and not yet made) ended because the ship chased
         * outran it while both were still in warp. Told once, to the crews it was told to, in place of FAILED.
         */
        GOT_AWAY,
        /**
         * Her tear is held: its tick came and the ground of her place in the bubble is not built, and she is never
         * moved without it. Told once, to the crews told of the tear, when the join passes its tick still waiting; a
         * film waits at the wall instead of ripping it early or giving her up as late. The real tear comes as
         * {@link #TEAR} when she is moved. Appended: a version 3 cue ({@code WarpCodec}).
         */
        HELD,
        /**
         * Her lead is over (ADR-0187 D13): her Helm answers again inside the bubble. Told once, the tick the server
         * lets her fly, to her own crew only, and only for a ship that did join. Appended: a version 3 cue.
         */
        FREE
    }

    /** ADR-0187: where a chaser's pursuit stands, as her Helm shows it. Sent by ordinal: appended only. */
    public enum ChaseJoin {
        /** No pursuit. */
        NONE,
        /** Pursuing: solved and waiting to catch her. */
        PURSUING,
        /** The tear is told: the wall gives on its tick. */
        BREAKING_IN,
        /** In her bubble, a guest. */
        IN_BUBBLE,
        /** It came to nothing, and says why. */
        FAILED
    }

    /** ADR-0187: whose crew a cue is for. Ordinals are wire order. */
    public enum BreachRole {
        /** The chaser's own: they break in. */
        CHASER,
        /** The bubble's: a ship breaks into theirs. */
        HOST,
        /**
         * Another ship already in that bubble, a formation mate or an earlier guest: they feel it too, at
         * {@link Breach#MATE_SHARE_PERMILLE} of the shake.
         */
        MATE
    }

    /**
     * ADR-0187 C7: one cue of a break-in, told to one crew. The shake is a strength and a length only: nothing here
     * names a place or an offset, so nobody is moved by it, and a client with reduced motion can drop it whole.
     *
     * @param stage how it stands
     * @param role whose crew this is
     * @param host the bubble's ship, by the engine id the client knows her by
     * @param guest the chaser, likewise
     * @param side the side she comes in on: 0 behind, 1 above, 2 below
     * @param tearInTicks for {@link BreachStage#BREAKING_IN}, ticks until the tear; for {@link BreachStage#CLOSING},
     *     ticks until she is on them; 0 otherwise
     * @param shakePermille how hard the shake is, 0 to 1000
     * @param shakeTicks how long it lasts from this cue, ticks
     * @param berth the Movie's berth she comes in at and flies in, 0 to 4 ({@link ChaseBerths#of})
     * @param order her turn among those who tear in together, from 0
     * @param together how many tear in together, 1 to {@link ChaseBerths#MOST}
     * @param longest the longest of them as the Movie measures a ship ({@link ChaseBerths#length}), metres rounded up
     */
    public record Breach(BreachStage stage, BreachRole role, long host, long guest, int side, int tearInTicks,
            int shakePermille, int shakeTicks, int berth, int order, int together, int longest) {
        /** The strain that builds against the wall before the tear: the film's 0.45. */
        public static final int STRAIN_PERMILLE = 450;
        /** The tear's one hard knock. */
        public static final int TEAR_PERMILLE = 1_000;
        /** How long the knock is felt: the film runs 4.4 s past the tear. */
        public static final int TEAR_SHAKE_TICKS = 88;
        /** The longest shake a cue may carry. */
        public static final int MAX_SHAKE_TICKS = 400;
        /** How hard a mate feels a shake, permille of the chaser's and the host's: farther from the wall. */
        public static final int MATE_SHARE_PERMILLE = 400;

        public Breach {
            Objects.requireNonNull(stage, "stage");
            Objects.requireNonNull(role, "role");
            if (side < 0 || side > 2 || tearInTicks < 0 || tearInTicks > 0xFFFF || shakePermille < 0
                    || shakePermille > 1_000 || shakeTicks < 0 || shakeTicks > MAX_SHAKE_TICKS) {
                throw new IllegalArgumentException("invalid warp breach cue");
            }
            if (berth < 0 || berth >= ChaseBerths.MOST || together < 1 || together > ChaseBerths.MOST || order < 0
                    || order >= together || longest < 0 || longest > 0xFFFF) {
                throw new IllegalArgumentException("invalid warp breach staging");
            }
        }

        /**
         * A cue with no staging of its own: the first and only one to come in, at her side's first berth.
         */
        public Breach(BreachStage stage, BreachRole role, long host, long guest, int side, int tearInTicks,
                int shakePermille, int shakeTicks) {
            this(stage, role, host, guest, side, tearInTicks, shakePermille, shakeTicks, ChaseBerths.of(side, 0), 0,
                    1, 0);
        }

        /**
         * @param berthIn her berth
         * @param orderIn her turn
         * @param togetherIn how many come together
         * @param longestIn the longest of them, metres
         * @return this cue with that staging
         */
        public Breach staged(int berthIn, int orderIn, int togetherIn, int longestIn) {
            return new Breach(stage, role, host, guest, side, tearInTicks, shakePermille, shakeTicks, berthIn,
                    orderIn, togetherIn, longestIn);
        }

        /**
         * @return the cue of the tear itself: q = 0, and its one hard knock
         */
        public static Breach tear(BreachRole role, long host, long guest, int side) {
            return new Breach(BreachStage.TEAR, role, host, guest, side, 0, TEAR_PERMILLE, TEAR_SHAKE_TICKS);
        }

        /**
         * @param to who is told
         * @return this cue as told to a crew of that role: a mate's shake at {@link #MATE_SHARE_PERMILLE}, as long;
         *     the chaser's and the host's whole
         */
        public Breach toldTo(BreachRole to) {
            Objects.requireNonNull(to, "to");
            int shake = to == BreachRole.MATE ? shakePermille * MATE_SHARE_PERMILLE / 1000 : shakePermille;
            return new Breach(stage, to, host, guest, side, tearInTicks, shake, shakeTicks, berth, order, together,
                    longest);
        }
    }

    /**
     * The group the ship a crew is aboard goes to warp in: every ship of it, herself included, in place order; empty
     * when she goes alone.
     *
     * @param ship the ship they are aboard, by her engine id
     * @param mates the group's ships, at most {@link Mate#PLACES}
     */
    public record Group(long ship, List<Mate> mates) {
        public Group {
            mates = List.copyOf(Objects.requireNonNull(mates, "mates"));
            if (mates.size() > Mate.PLACES) {
                throw new IllegalArgumentException("a warp group is at most " + Mate.PLACES + " ships");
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
        TURBULENCE,
        /**
         * A ship began her spin-up (the Movie's normal warp: her bubble forms and the strings gather before she goes),
         * told to those outside her so they see it coming.
         */
        ENGAGE,
        /**
         * A spin-up those outside were told of came to nothing: her bow is let down and she stays. New kinds go last,
         * so the kinds before them keep their numbers on the wire.
         */
        CANCEL,
        /**
         * A ship is about to come out of transwarp or Riptide here: space opens for her a little before she does. An
         * ordinary warp's arrival is told only as it happens.
         */
        OPENING
    }
}
