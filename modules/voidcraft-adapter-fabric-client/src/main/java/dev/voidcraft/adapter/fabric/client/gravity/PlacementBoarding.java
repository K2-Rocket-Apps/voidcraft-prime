package dev.voidcraft.adapter.fabric.client.gravity;

import dev.voidcraft.client.gravity.PlacedFeet;
import dev.voidcraft.model.space.ModelPoint;
import java.util.Objects;
import java.util.Optional;

/**
 * Whether the local player can board a ship at the point of her frame the server placed them at, with the view of her
 * this client has now (ADR-0171: a warp move).
 *
 * <p>The server moves her and her crew on one tick, but the crew's placement and her new transform reach the client
 * some ticks apart, the placement first (seen live 2026-11-21, and again 2026-12-28 with the jump key held). Boarded
 * through her old transform, the placed feet are thousands of kilometres from where the server put the player. Not
 * boarded at all, a player in voidcraft:space is weightless, and one who was in the air when she was moved keeps rising
 * off her for good. So while the placed feet and the server's placement are that far apart, the player is held still
 * where the server put them, for at most {@link #WAIT_TICKS}, and boards the moment her new transform arrives.
 *
 * <p>Pure: no Minecraft type. {@link Pending} is the one placement a client carries, which {@code CrewGravityClient}
 * keeps and its tests drive (final review 2, finding 1).
 */
public final class PlacementBoarding {

    /**
     * How far apart, in metres, the placed feet seen through her transform and the server's placement may be and still
     * be boarded: a teleport, not motion (the same distance Valkyrien Skies' drag guard reads as her teleport).
     */
    public static final double STALE_METRES = 2_000;

    /**
     * The longest a placement waits for her new transform, ticks: the server's own grace for a hold it has no report
     * for ({@code CrewHoldDecision.UNKNOWN_GRACE_EVALUATIONS} evaluations of two ticks), so neither side waits on the
     * other longer than the other does. A 300 ms round trip is six of them.
     */
    public static final int WAIT_TICKS = 20;

    /** What to do with a placement this tick. */
    public enum Step {
        /** Board at the placed feet. */
        BOARD,
        /** Hold the player still where the server put them: her new transform has not arrived. */
        WAIT,
        /** Waited long enough: forget the placement and board, if at all, from where they are. */
        GIVE_UP
    }

    private PlacementBoarding() {
    }

    /**
     * @param metresApart how far the placed feet's eye, through her transform now, is from the player's eye where the
     *     server put them
     * @param waited ticks this placement has already waited
     * @return what to do this tick
     */
    public static Step step(double metresApart, int waited) {
        if (!(metresApart > STALE_METRES)) {
            return Step.BOARD;
        }
        return waited < WAIT_TICKS ? Step.WAIT : Step.GIVE_UP;
    }

    /** Carrying must never move a player to the old transform and thereby make it appear current. */
    static boolean canCarry(double metresApart) {
        return step(metresApart, 0) == Step.BOARD;
    }

    /**
     * Where the server last put this client's player in a ship's own frame, until they board there or it is dropped,
     * and how long it has waited for her transform. Not thread safe; the client thread owns it.
     */
    public static final class Pending {

        private final PlacedFeet feet = new PlacedFeet();
        private int waited;

        /**
         * The server's word on whether a field holds the player.
         *
         * @param held whether a field holds them
         * @param ship the ship that does
         * @param placedAt where it put their feet in her frame, when it moved them
         */
        public void onPayload(boolean held, long ship, Optional<ModelPoint> placedAt) {
            Objects.requireNonNull(placedAt, "placedAt");
            if (placedAt.isPresent()) {
                // A move's packet arrives before this one, so the placement is the latest word, and waits afresh.
                feet.put(ship, placedAt.orElseThrow());
                waited = 0;
            } else if (!held) {
                onTeleport();
            }
        }

        /** The server moved the player: a placement named before the move no longer describes where they are. */
        public void onTeleport() {
            feet.forget();
            waited = 0;
        }

        /** A disconnect: nothing is carried. */
        public void forget() {
            feet.arrived();
            waited = 0;
        }

        /**
         * @param serverShip the ship the server says holds them
         * @return where to board her, when the server placed them on her
         */
        public Optional<ModelPoint> on(long serverShip) {
            return feet.on(serverShip);
        }

        /** The deck wait survives a server release and reacquisition, independently of the short warp wait. */
        boolean waitForShip(long serverShip) {
            return feet.step(serverShip, false, false) == PlacedFeet.Step.WAIT;
        }

        /** Only called after the transform has passed the warp distance check. */
        boolean waitForDeck(long serverShip, boolean ready) {
            return feet.step(serverShip, true, ready) == PlacedFeet.Step.CARRY;
        }

        /** Expiring the wait frees the player. It cannot make the missing half of a deck safe to stand on. */
        Step deck(long serverShip, boolean ready) {
            if (waitForDeck(serverShip, ready)) {
                return Step.WAIT;
            }
            return ready ? Step.BOARD : Step.GIVE_UP;
        }

        /** A login placement may need to be carried with a moving deck before its chunks arrive. */
        Optional<ModelPoint> carried(long serverShip) {
            return feet.carried(serverShip);
        }

        /**
         * One tick's boarding at the placement {@link #on} named. {@link Step#WAIT} holds the player still where the
         * server put them: the client zeroes their velocity and skips vanilla travel. {@link Step#GIVE_UP} forgets the
         * placement. {@link Step#BOARD} boards there, after which the client calls {@link #spent}.
         *
         * @param metresApart how far the placed feet's eye, through her transform now, is from the player's eye
         * @return what to do this tick
         */
        public Step tick(double metresApart) {
            Step step = step(metresApart, waited);
            // A correction restarts the short warp wait. The same ship still has one boarding deadline
            // across missing transforms, stale transforms and absent deck chunks.
            if (step == Step.WAIT && !feet.waitForTransform()) {
                step = Step.GIVE_UP;
            }
            switch (step) {
                case WAIT -> waited++;
                case GIVE_UP -> onTeleport();
                case BOARD -> waited = 0;
            }
            return step;
        }

        /** A boarding was tried, from the placement or from where they are: the placement is used up. */
        public void spent() {
            feet.forget();
        }

        /** @return how many ticks the placement has waited */
        public int waited() {
            return waited;
        }
    }
}
