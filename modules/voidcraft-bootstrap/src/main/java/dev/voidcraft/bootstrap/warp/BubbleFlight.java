package dev.voidcraft.bootstrap.warp;

import dev.voidcraft.domain.warp.WarpJournal;
import dev.voidcraft.domain.warp.WarpRecord;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.station.CommandDomain;
import dev.voidcraft.model.warp.ChaseBerths;
import dev.voidcraft.model.warp.Warp;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Flying and fighting inside a warp bubble (the master plan's section 9, step 5, and B10's "Inside"). Once her break-in
 * is over ({@link ChaseBerths#LED_TICKS}) a guest has her Helm and thrusters back and flies relative to her host, who
 * is the bubble's middle and flies the lane. Every ship with another in her bubble may fire; a ship alone in warp may
 * not, and no tractor or transporter reaches across the field. Past {@link #EDGE_METRES} from his middle she drops out
 * alone. Nobody flies through another hull: within {@link #KEEP_OUT_METRES} of one, and closing, she is given a
 * one-time push back out ({@link #keepOut}). Pure.
 */
public final class BubbleFlight {

    /** How far from her host's middle (box centre to box centre) a guest may fly before she drops out alone, metres. */
    public static final double EDGE_METRES = 1_500;
    /**
     * The shell round every other hull of the bubble a flying guest is kept out of, metres: half the room between two
     * berths ({@link ChaseBerths#ROOM}), so a guest at her berth is never pushed.
     */
    public static final double KEEP_OUT_METRES = ChaseBerths.ROOM / 2;
    /** How fast she is opened out of the shell for each metre she is in it, metres a second. */
    public static final double OPENING_PER_SECOND = 0.5;
    /** The fastest she is opened out, metres a second: a push, never a throw her riders would feel. */
    public static final double MOST_OPENING = 4.0;
    /** How often one crew is told the same held domain's words, ticks. */
    static final long TELL_TICKS = 100;

    /** Where a ship in transit is, for what she may do there. */
    public enum Place {
        /** Alone in her bubble. */
        ALONE,
        /** With other ships in her bubble, not a guest: a host, or one of a formation. */
        WITH_OTHERS,
        /** A guest the break-in film is still leading in. */
        LED,
        /** A guest past her break-in: she flies. */
        FREE
    }

    private BubbleFlight() {
    }

    /**
     * @param guest whether she rides another's bubble as his guest
     * @param joinedAt the tick her break-in began to lead her; ignored for a ship that is no guest
     * @param now the server tick
     * @param shipsInGroup how many ships her bubble holds, her among them
     * @return where she is
     */
    static Place placeOf(boolean guest, long joinedAt, long now, int shipsInGroup) {
        if (guest) {
            return now - joinedAt >= ChaseBerths.LED_TICKS ? Place.FREE : Place.LED;
        }
        return shipsInGroup > 1 ? Place.WITH_OTHERS : Place.ALONE;
    }

    /**
     * @param now the tick a restart took a guest back into her host's bubble
     * @return when her break-in is counted as begun: long enough ago that she is not led again
     */
    static long restarted(long now) {
        return now - ChaseBerths.LED_TICKS;
    }

    /**
     * @param domain a command's domain
     * @param place where she is in her bubble
     * @return whether the domain is held on a ship in transit there
     */
    public static boolean held(CommandDomain domain, Place place) {
        return switch (domain) {
            case FLIGHT -> place != Place.FREE;
            case WEAPONS -> place == Place.ALONE;
            case TRACTOR, TRANSPORTER -> true;
            default -> false;
        };
    }

    /**
     * @param domain a command's domain
     * @param place where she is in her bubble
     * @return what her crew is told of a held command, when there is something to tell: nothing for what is not held,
     *     nor for the Helm and weapons of a ship alone in warp, which were always held there
     */
    public static Optional<String> words(CommandDomain domain, Place place) {
        if (!held(domain, place)) {
            return Optional.empty();
        }
        return switch (domain) {
            case TRACTOR -> Optional.of("No tractor beam reaches across a warp bubble: the field would tear it."
                    + " Hold it until you are out of warp.");
            case TRANSPORTER -> Optional.of("No transport crosses a warp bubble: a pattern would not hold in the"
                    + " field. Wait until you are out of warp.");
            case FLIGHT -> place == Place.LED ? Optional.of("The slipstream is still carrying her in: the Helm is"
                    + " yours when she is through.") : Optional.empty();
            default -> Optional.empty();
        };
    }

    /** What a flying guest's tick comes to at her bubble's edge (ADR-0187 D6, D20). */
    enum Edge {
        /**
         * Her host has left the bubble (his drop comes a beat before hers, or he is being moved out): she is no more
         * judged by his distance and rides out by her own transit, at her place beside him.
         */
        RIDES_OUT,
        /** Inside his bubble: she flies on. */
        INSIDE,
        /** Past its edge while he holds it: she drops out alone, where she is in the lane. */
        PAST
    }

    /**
     * The one decision {@code WarpRuntime.fly} makes for a flying guest at the edge: her host is the one her own
     * record names, and his state, move and distance decide it.
     *
     * @param mine her drive; she is a guest ({@link WarpRecord#bubble()} names her host)
     * @param recordOf each ship's drive, null for one the runtime holds none of
     * @param stageOf each ship's journal move stage
     * @param movePending whether a move of a ship's is waiting to be made
     * @param middleOf each ship's box middle in the lane frame, for her and her host
     * @return what her tick comes to
     */
    static Edge edge(WarpRecord mine, Function<ShipKey, WarpRecord> recordOf,
            Function<ShipKey, WarpJournal.Stage> stageOf, Predicate<ShipKey> movePending,
            Function<ShipKey, double[]> middleOf) {
        ShipKey host = mine.bubble().orElseThrow(() -> new IllegalArgumentException("no guest: " + mine.ship()))
                .host();
        WarpRecord his = recordOf.apply(host);
        if (his == null || !hostHoldsHisBubble(his.state(), stageOf.apply(host), movePending.test(host))) {
            return Edge.RIDES_OUT;
        }
        return pastEdge(middleOf.apply(mine.ship()), middleOf.apply(host)) ? Edge.PAST : Edge.INSIDE;
    }

    /**
     * Whether her host still holds the bubble she flies in, so that its edge is his distance from her. A guest drops a
     * beat after him ({@link WarpGroups#dropBeatTicks}): in that beat his move out is in hand, or he has gone out of
     * the corridor, and his distance says nothing of her bubble; she rides out at her place beside him.
     *
     * @param his his warp's state
     * @param hisStage his journal's move stage
     * @param hisMovePending whether a move of his is waiting to be made
     * @return whether her edge is judged against him now
     */
    static boolean hostHoldsHisBubble(Warp.State his, WarpJournal.Stage hisStage, boolean hisMovePending) {
        return his == Warp.State.TRANSIT && hisStage == WarpJournal.Stage.IN_CORRIDOR && !hisMovePending;
    }

    /**
     * @param guestMiddle her box's middle, in the lane frame
     * @param hostMiddle his, in the same frame
     * @return whether she is past the bubble's edge
     */
    static boolean pastEdge(double[] guestMiddle, double[] hostMiddle) {
        return distance(guestMiddle, hostMiddle) > EDGE_METRES;
    }

    /**
     * The keep-out: when her box is inside the {@link #KEEP_OUT_METRES} shell round another's, she is pushed out along
     * the axis she is least far in on, so that she opens at {@link #OPENING_PER_SECOND} a second for each metre she is
     * in, at most {@link #MOST_OPENING}. A guest opening as fast already, or outside the shell, is left alone.
     *
     * @param guest her box, in the lane frame (right, up, forward)
     * @param guestVelocity her velocity in the same frame, metres a second
     * @param other the other hull's box
     * @param otherVelocity its velocity
     * @param massKg her mass
     * @return the impulse to give her, in the lane frame, newton seconds; empty when none is needed
     */
    static Optional<double[]> keepOut(WarpChaseRules.Hull guest, double[] guestVelocity, WarpChaseRules.Hull other,
            double[] otherVelocity, double massKg) {
        double[] gc = guest.centre();
        double[] gs = guest.size();
        double[] oc = other.centre();
        double[] os = other.size();
        int axis = -1;
        double depth = Double.MAX_VALUE;
        for (int a = 0; a < 3; a++) {
            double overlap = Math.min(gc[a] + gs[a] / 2, oc[a] + os[a] / 2 + KEEP_OUT_METRES)
                    - Math.max(gc[a] - gs[a] / 2, oc[a] - os[a] / 2 - KEEP_OUT_METRES);
            if (overlap <= 0) {
                return Optional.empty();
            }
            if (overlap < depth) {
                depth = overlap;
                axis = a;
            }
        }
        double sign = gc[axis] >= oc[axis] ? 1 : -1;
        double opening = (guestVelocity[axis] - otherVelocity[axis]) * sign;
        double wanted = Math.min(MOST_OPENING, OPENING_PER_SECOND * depth);
        if (opening >= wanted) {
            return Optional.empty();
        }
        double[] impulse = new double[3];
        impulse[axis] = sign * Math.max(0, massKg) * (wanted - opening);
        return Optional.of(impulse);
    }

    /**
     * Where she comes out, from the lane point, when the warp ends with her flying: his own place coming out, moved by
     * where she is from him now (anchor to anchor), so she comes out where she is relative to him. Her berth's spread
     * arrival place is not used once she flies: it would stretch a berth she has left.
     *
     * @param hisOut his own place coming out, from the lane point
     * @param her her anchor now
     * @param him his anchor now
     * @return her place coming out, from the lane point
     */
    static WorldVector liveOffset(WorldVector hisOut, WorldPoint her, WorldPoint him) {
        return new WorldVector(hisOut.x() + her.x() - him.x(), hisOut.y() + her.y() - him.y(),
                hisOut.z() + her.z() - him.z());
    }

    /**
     * @param vector a world vector
     * @param forward the lane's direction, level
     * @return it in the lane frame: right, up, forward
     */
    static double[] lane(WorldVector vector, WorldVector forward) {
        return new double[] {vector.x() * -forward.z() + vector.z() * forward.x(), vector.y(),
            vector.x() * forward.x() + vector.z() * forward.z()};
    }

    /**
     * @param lane a lane-frame vector: right, up, forward
     * @param forward the lane's direction, level
     * @return it in the world
     */
    static WorldVector world(double[] lane, WorldVector forward) {
        return new WorldVector(-forward.z() * lane[0] + forward.x() * lane[2], lane[1],
                forward.x() * lane[0] + forward.z() * lane[2]);
    }

    static double distance(double[] a, double[] b) {
        double dx = a[0] - b[0];
        double dy = a[1] - b[1];
        double dz = a[2] - b[2];
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }
}
