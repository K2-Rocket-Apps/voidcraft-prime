package dev.voidcraft.model.planet;

import dev.voidcraft.model.celestial.CelestialKey;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

/**
 * Issue #41, ADR-0170: the vocabulary of a production planet transition request and of what its crew is told about
 * it. A request names an intent and a body; the server decides the rest from committed state, never from coordinates
 * or a dimension a client supplies.
 */
public final class PlanetTransition {
    /** Requests a ship may hold at once (one per ship) and requests queued behind the one transfer in flight. */
    public static final int MAX_QUEUED = 8;

    private PlanetTransition() { }

    /** What the crew asked for. The route stage it needs is checked against where the ship is. */
    public enum Intent {
        /** From space within the body's rendezvous range: be inserted into upper orbit. */
        ENTER_ORBIT,
        /** From the body's surface world, in upper orbit: be released back into space now. */
        LEAVE_ORBIT,
        /** Withdraw a queued request, or cancel the ship's transfer before its native move. */
        CANCEL;

        public String word() { return name().toLowerCase(Locale.ROOT).replace('_', '-'); }
    }

    /**
     * Why a request was refused. Every refusal has a name the crew and the operator can read; no request is silently
     * dropped. Ordinals are wire order (append only).
     */
    public enum Refusal {
        NONE("accepted"),
        DISABLED("planet transitions are switched off on this server"),
        UNKNOWN_BODY("no such body in this world's sky"),
        NOT_BOUND("the body has no surface world bound"),
        WRONG_DIMENSION("the ship is neither in space nor on this body's surface world"),
        OUT_OF_RANGE("the ship is outside the body's rendezvous range"),
        WRONG_REGION("the ship is not in upper orbit"),
        TARGET_OUTSIDE_CHART("the landing target is outside the body's chart"),
        SHIP_NOT_ACTIVE("the ship is not active"),
        STALE_EPOCH("the request names an older incarnation of the ship"),
        SHIP_DESTROYED("the ship is destroyed"),
        POLICY("the ship may not leave its present engagement or scenario"),
        CREW("the crew or passengers aboard exceed what a crossing carries"),
        INCOMPATIBLE_STATE("the ship holds state that cannot cross"),
        BUSY("the ship already has a transition in hand"),
        QUEUE_FULL("too many transitions are waiting"),
        NOTHING_TO_CANCEL("the ship has no transition to cancel"),
        TOO_LATE("the transfer is past its native move and can no longer be cancelled"),
        HULL_LIMIT("the hull is larger than a crossing moves"),
        OBSTRUCTED("no clear arrival was found at the destination"),
        UNAVAILABLE("the planet runtime is unavailable or recovering");

        private final String text;

        Refusal(String text) { this.text = text; }

        public String text() { return text; }
    }

    /** An explicit chart point to be inserted above, on the body's current mapping revision. */
    public record Target(CubeFace face, double u, double v) {
        public Target {
            Objects.requireNonNull(face, "face");
            if (!Double.isFinite(u) || !Double.isFinite(v)) {
                throw new IllegalArgumentException("target coordinates must be finite");
            }
        }
    }

    /** Where in its lifecycle a request is, as its crew is told. Ordinals are wire order (append only). */
    public enum Phase {
        QUEUED, SURVEYING, PREPARING, FENCED, CROSSING, ARRIVING, ARRIVED, RETURNED, CANCELLED, REFUSED, QUARANTINED
    }

    /**
     * One crew-facing progress record, a projection of committed server state. {@code done}/{@code total} is the
     * current stage's bounded work (census cells, chunk tickets); {@code queuePosition} is 0 when not queued.
     */
    public record Progress(long request, CelestialKey body, Intent intent, Phase phase, Refusal refusal,
            int queuePosition, int done, int total, PlanetRegion region, String detail) {
        public static final int MAX_DETAIL = 160;

        public Progress {
            Objects.requireNonNull(body, "body");
            Objects.requireNonNull(intent, "intent");
            Objects.requireNonNull(phase, "phase");
            Objects.requireNonNull(refusal, "refusal");
            Objects.requireNonNull(region, "region");
            Objects.requireNonNull(detail, "detail");
            if (request < 0 || queuePosition < 0 || queuePosition > MAX_QUEUED || done < 0 || total < 0
                    || done > total || detail.length() > MAX_DETAIL) {
                throw new IllegalArgumentException("invalid planet transition progress");
            }
            if ((phase == Phase.REFUSED) != (refusal != Refusal.NONE)) {
                throw new IllegalArgumentException("a refusal and the REFUSED phase go together");
            }
        }

        /** Terminal phases end the presentation; nothing later from the same request is shown. */
        public boolean terminal() {
            return phase == Phase.ARRIVED || phase == Phase.RETURNED || phase == Phase.CANCELLED
                    || phase == Phase.REFUSED || phase == Phase.QUARANTINED;
        }

        public Optional<Integer> percent() {
            return total == 0 ? Optional.empty() : Optional.of((int) Math.round(100.0 * done / total));
        }
    }
}
