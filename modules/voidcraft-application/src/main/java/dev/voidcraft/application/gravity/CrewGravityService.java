package dev.voidcraft.application.gravity;

import dev.voidcraft.domain.gravity.ArtificialGravity;
import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.model.block.BlockCollisionBox;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.gravity.DeckSupport;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKinematics;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Whether one crew member stands in their ship's artificial gravity (ADR-0079).
 *
 * <p>Two things must both hold, because a field's reach is not the same as being aboard:
 * <ol>
 *   <li>their feet, carried into the ship's own frame, are inside a live generator's field; and</li>
 *   <li>the player's collision footprint overlaps a collision top of that ship within
 *       {@value #DECK_SEARCH_CELLS} blocks along the ship's own down.</li>
 * </ol>
 * The second is ADR-0006's claim-is-not-occupancy rule applied to gravity. A player hovering
 * beside a hull, within a generator's radius but over nothing, stays under the world's gravity.
 *
 * <p>The feet are found from the eye, not from the entity's position. A player the field holds
 * stands along the ship's up, so their eye is {@code eyeHeight} above their feet in ship space,
 * whatever the ship's attitude. The entity position the platform reports is the world point below
 * that eye along the world's up, which is only the same point while the ship is level.
 *
 * <p><b>Issue #513.</b> Every answer is a {@link Verdict}, not a boolean, so a release names its cause, and
 * so a frame or block read that is <i>unavailable</i> is told apart from one that is <i>confirmed</i>
 * empty: the first is transient and the caller may hold on through it for a bounded grace, the second is
 * a real release. A held player's feet come from their own client in her frame ({@link #poseAgrees}), not
 * from their world position re-read against her current transform: that world position was placed by the
 * client against its own, older view of her, and under way the difference is her speed times the round
 * trip, which put a walker off her deck at 50 m/s.
 *
 * <p>A read. It moves nobody, and one question costs at most sixteen cell collision-shape reads
 * and one pass over that ship's generators.
 */
public final class CrewGravityService {

    /** How far below the feet, along the ship's down, a deck is looked for. */
    public static final int DECK_SEARCH_CELLS = DeckSupport.SEARCH_CELLS;

    /**
     * How far, in metres, a client's reported world position may sit from where her current frame puts the
     * feet it reports, beyond what her motion over {@link #POSE_LAG_SECONDS} explains.
     */
    public static final double POSE_SLACK_METRES = 16.0;

    /** How much of her motion a client's view of a ship may lag the server's: a generous round trip. */
    public static final double POSE_LAG_SECONDS = 2.0;

    /** How far outside her block extent, in cells, reported feet may be: a deck's edge and the deck search below. */
    public static final int POSE_EXTENT_MARGIN_CELLS = DECK_SEARCH_CELLS + 2;

    /** Why a crew member is, or is not, held. */
    public enum Verdict {
        /** In a live field and over her deck. */
        HELD,
        /** No live generator's field reaches the feet: none in range, unpowered or destroyed. */
        NO_FIELD,
        /** Every cell under the footprint was read, and no collision top supports it. */
        NO_DECK,
        /** Her frame could not be read this tick. Transient. */
        FRAME_UNAVAILABLE,
        /** No support was found under the footprint, and at least one cell was unreadable. Transient. */
        DECK_UNREADABLE,
        /**
         * Over her deck, inside a generator's reach, but her power is not known yet
         * ({@link ArtificialGravity#awaitingPower}): no solve has read her topology since a lifecycle fence, which
         * every warp move runs. Transient.
         */
        POWER_UNKNOWN;

        /** @return whether the crew member is held */
        public boolean held() {
            return this == HELD;
        }

        /** @return whether the answer is "not known this tick" rather than a confirmed release */
        public boolean transientUnknown() {
            return this == FRAME_UNAVAILABLE || this == DECK_UNREADABLE || this == POWER_UNKNOWN;
        }
    }

    /**
     * Whether a client's word on where a crew member's feet are in a ship's frame agrees with where the
     * server has them in the world.
     *
     * @param verdict the answer
     * @param distanceMetres how far apart the two are, NaN when unknown
     * @param allowedMetres how far apart they may be, NaN when unknown
     */
    public record PoseCheck(PoseVerdict verdict, double distanceMetres, double allowedMetres) {

        public PoseCheck {
            Objects.requireNonNull(verdict, "verdict");
        }
    }

    /** What {@link #poseAgrees} found. */
    public enum PoseVerdict {
        /** Within her motion over the lag allowance. */
        AGREES,
        /** Farther apart than any lag explains: the pose is not believed. */
        DISAGREES,
        /** Her frame or motion could not be read. */
        UNKNOWN
    }

    private final ShipStatePort state;
    private final ShipBlockPort blocks;
    private final ArtificialGravity gravity;

    /**
     * @param state the ship's live frame
     * @param blocks the ship's blocks, for the deck under the feet
     * @param gravity where each ship's field reaches
     */
    public CrewGravityService(ShipStatePort state, ShipBlockPort blocks, ArtificialGravity gravity) {
        this.state = Objects.requireNonNull(state, "state");
        this.blocks = Objects.requireNonNull(blocks, "blocks");
        this.gravity = Objects.requireNonNull(gravity, "gravity");
    }

    /**
     * Whether a crew member aboard a ship is held by its gravity.
     *
     * @param ship the ship the platform says is carrying them
     * @param eye their eye, in world space
     * @param eyeHeight how far their eye is above their feet
     * @return true when their feet are in a live field and over that ship's deck
     */
    public boolean held(ShipHandle ship, WorldPoint eye, double eyeHeight) {
        return judge(ship, eye, eyeHeight).held();
    }

    /**
     * Why a crew member aboard a ship is, or is not, held by its gravity, from their world eye.
     *
     * @param ship the ship the platform says is carrying them
     * @param eye their eye, in world space
     * @param eyeHeight how far their eye is above their feet
     * @return the verdict
     */
    public Verdict judge(ShipHandle ship, WorldPoint eye, double eyeHeight) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(eye, "eye");
        Optional<ModelPoint> feet = feetFromEye(ship, eye, eyeHeight);
        return feet.isEmpty() ? Verdict.FRAME_UNAVAILABLE : judgeAt(ship, feet.get());
    }

    /**
     * Where a world eye puts the feet in a ship's own frame.
     *
     * @param ship the ship
     * @param eye the eye, in world space
     * @param eyeHeight how far the eye is above the feet
     * @return the feet, empty when her frame cannot be read
     */
    public Optional<ModelPoint> feetFromEye(ShipHandle ship, WorldPoint eye, double eyeHeight) {
        ShipResult<ShipFrame> frame = state.frameOf(Objects.requireNonNull(ship, "ship"));
        if (!frame.isAvailable()) {
            return Optional.empty();
        }
        ModelPoint localEye = frame.orElseThrow().toModel(Objects.requireNonNull(eye, "eye"));
        return Optional.of(new ModelPoint(localEye.x(), localEye.y() - eyeHeight / frame.orElseThrow().scale(),
                localEye.z()));
    }

    /**
     * Whether a crew member whose feet the server has just put at a point of the ship's own frame
     * (a turbolift arrival) stands in its gravity there.
     *
     * @param ship the ship
     * @param feet their feet, in the ship's own frame
     * @return true when those feet are in a live field and over that ship's deck
     */
    public boolean heldAt(ShipHandle ship, ModelPoint feet) {
        return judgeAt(ship, feet).held();
    }

    /**
     * Why a crew member whose feet are at a point of the ship's own frame is, or is not, held there.
     *
     * @param ship the ship
     * @param feet their feet, in the ship's own frame
     * @return the verdict
     */
    public Verdict judgeAt(ShipHandle ship, ModelPoint feet) {
        return judgeAt(ship, feet, DECK_SEARCH_CELLS);
    }

    /**
     * Why a crew member whose feet are at a point of the ship's own frame is, or is not, held there, with how far
     * below them a deck counts ({@link DeckSupport#reach}).
     *
     * @param ship the ship
     * @param feet their feet, in the ship's own frame
     * @param reach how far below the feet, along the ship's down, a deck counts, in blocks
     * @return the verdict
     */
    public Verdict judgeAt(ShipHandle ship, ModelPoint feet, double reach) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(feet, "feet");
        boolean field = gravity.sourceAt(ship.ship(), feet).isPresent();
        if (!field && !gravity.awaitingPower(ship.ship(), feet)) {
            return Verdict.NO_FIELD;
        }
        Verdict deck = deckBelow(ship, feet, reach).verdict();
        return !field && deck == Verdict.HELD ? Verdict.POWER_UNKNOWN : deck;
    }

    /**
     * Why a crew member is, or is not, held, by who they are to her field ({@link DeckSupport#reach}): one it does not
     * hold yet is caught within {@link DeckSupport#CATCH_REACH} of her deck out in the open, and within
     * {@link DeckSupport#SEARCH_CELLS} under her own ceiling (inside her: an airlock); one it holds who is flying is
     * let go past {@link DeckSupport#SEARCH_CELLS}, as before; one it holds who is not flying stays held over any of
     * her deck within {@link DeckSupport#FALL_REACH} below, and even when the jump has carried their feet out of the
     * field, so long as the deck they will come down on is in it. Seen live (2026-12-28): a player who jumped on her
     * roof was let go in mid-air and drifted off into space.
     *
     * @param ship the ship
     * @param feet their feet, in the ship's own frame
     * @param held whether her field holds them now
     * @param flying whether they are flying of their own accord
     * @return the verdict
     */
    public Verdict judge(ShipHandle ship, ModelPoint feet, boolean held, boolean flying) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(feet, "feet");
        boolean field = gravity.sourceAt(ship.ship(), feet).isPresent();
        // Her power not known yet (a warp move has just run her lifecycle fence) is not her field gone.
        boolean unknown = !field && gravity.awaitingPower(ship.ship(), feet);
        boolean falling = held && !flying;
        if (!field && !unknown && !falling) {
            return Verdict.NO_FIELD;
        }
        Deck deck = deckBelow(ship, feet, DeckSupport.reach(held, flying, !held && covered(ship, feet)));
        if (field || unknown || deck.verdict() == Verdict.DECK_UNREADABLE) {
            // Out of the field in a jump over a deck that cannot be read this moment: waited out, as anywhere else.
            return unknown && deck.verdict() == Verdict.HELD ? Verdict.POWER_UNKNOWN : deck.verdict();
        }
        if (deck.verdict() != Verdict.HELD) {
            return Verdict.NO_FIELD;
        }
        ModelPoint landing = new ModelPoint(feet.x(), deck.top(), feet.z());
        if (gravity.sourceAt(ship.ship(), landing).isPresent()) {
            return Verdict.HELD;
        }
        return gravity.awaitingPower(ship.ship(), landing) ? Verdict.POWER_UNKNOWN : Verdict.NO_FIELD;
    }

    /** Whether her own blocks are over the head: they are inside her. Unreadable cells are no ceiling. */
    private boolean covered(ShipHandle ship, ModelPoint feet) {
        BlockRegion region = DeckSupport.ceilingRegion(feet);
        for (int x = region.min().x(); x <= region.max().x(); x++) {
            for (int z = region.min().z(); z <= region.max().z(); z++) {
                for (int y = region.min().y(); y <= region.max().y(); y++) {
                    BlockCell cell = new BlockCell(x, y, z);
                    ShipResult<List<BlockCollisionBox>> shape = blocks.collisionShape(ship, cell);
                    if (shape.isAvailable()) {
                        for (BlockCollisionBox box : shape.orElseThrow()) {
                            if (DeckSupport.ceiling(feet, cell, box)) {
                                return true;
                            }
                        }
                    }
                }
            }
        }
        return false;
    }

    /**
     * Where, in the world, her current frame puts a crew member whose feet are at a point of her frame: the
     * world point below their eye, as their client places them (ADR-0079).
     *
     * @param ship the ship
     * @param feet the feet, in her frame
     * @param eyeHeight how far the eye is above the feet
     * @return the entity position, empty when her frame cannot be read
     */
    public Optional<WorldPoint> positionAt(ShipHandle ship, ModelPoint feet, double eyeHeight) {
        ShipResult<ShipFrame> frame = state.frameOf(Objects.requireNonNull(ship, "ship"));
        if (!frame.isAvailable()) {
            return Optional.empty();
        }
        ShipFrame live = frame.orElseThrow();
        WorldPoint eye = live.toWorld(new ModelPoint(feet.x(), feet.y() + eyeHeight / live.scale(), feet.z()));
        return Optional.of(new WorldPoint(eye.x(), eye.y() - eyeHeight, eye.z()));
    }

    /**
     * Whether a client's word on where a crew member's feet are in her frame agrees with the world position
     * the server has for them. The feet must lie within her block extent, padded by
     * {@value #POSE_EXTENT_MARGIN_CELLS} cells. The client placed that world position against its own view of her,
     * which lags the server's by the round trip, so the two may differ by her fastest motion anywhere on her (her
     * linear speed, and her turn times the distance from her centre of mass to her padded extent's farthest
     * corner, a lever no report can lengthen) over {@link #POSE_LAG_SECONDS}, plus {@link #POSE_SLACK_METRES}. A
     * pose farther than that is not believed, and one whose extent or motion cannot be read is
     * {@link PoseVerdict#UNKNOWN}, which a caller must not believe either. It is no new trust: the server already
     * takes the client's world position as it comes (Valkyrien Skies turns movement checks off), and the hold is
     * still decided by {@link #judgeAt} at those feet.
     *
     * @param ship the ship
     * @param feet the feet the client reports, in her frame
     * @param eyeHeight how far the eye is above the feet
     * @param reported the world position the server has for them
     * @return the check
     */
    public PoseCheck poseAgrees(ShipHandle ship, ModelPoint feet, double eyeHeight, WorldPoint reported) {
        Objects.requireNonNull(reported, "reported");
        Optional<WorldPoint> predicted = positionAt(ship, feet, eyeHeight);
        ShipResult<ShipKinematics> motion = state.kinematicsOf(ship);
        ShipResult<BlockRegion> extent = blocks.extentOf(ship);
        if (predicted.isEmpty() || !motion.isAvailable() || !extent.isAvailable()) {
            return new PoseCheck(PoseVerdict.UNKNOWN, Double.NaN, Double.NaN);
        }
        BlockRegion cells = extent.orElseThrow();
        double lowX = cells.min().x() - POSE_EXTENT_MARGIN_CELLS;
        double lowY = cells.min().y() - POSE_EXTENT_MARGIN_CELLS;
        double lowZ = cells.min().z() - POSE_EXTENT_MARGIN_CELLS;
        double highX = cells.max().x() + 1 + POSE_EXTENT_MARGIN_CELLS;
        double highY = cells.max().y() + 1 + POSE_EXTENT_MARGIN_CELLS;
        double highZ = cells.max().z() + 1 + POSE_EXTENT_MARGIN_CELLS;
        if (feet.x() < lowX || feet.x() > highX || feet.y() < lowY || feet.y() > highY || feet.z() < lowZ
                || feet.z() > highZ) {
            return new PoseCheck(PoseVerdict.DISAGREES, Double.NaN, Double.NaN);
        }
        ShipKinematics kinematics = motion.orElseThrow();
        ModelPoint centre = kinematics.mass().centreOfMassInModel();
        double reachX = Math.max(Math.abs(centre.x() - lowX), Math.abs(centre.x() - highX));
        double reachY = Math.max(Math.abs(centre.y() - lowY), Math.abs(centre.y() - highY));
        double reachZ = Math.max(Math.abs(centre.z() - lowZ), Math.abs(centre.z() - highZ));
        double lever = Math.sqrt(reachX * reachX + reachY * reachY + reachZ * reachZ);
        double fastest = kinematics.linearVelocityMetresPerSecond().length()
                + kinematics.angularVelocityRadiansPerSecond().length() * lever;
        double allowed = POSE_SLACK_METRES + fastest * POSE_LAG_SECONDS;
        double distance = predicted.get().distanceTo(reported);
        return new PoseCheck(distance <= allowed ? PoseVerdict.AGREES : PoseVerdict.DISAGREES, distance, allowed);
    }

    /**
     * Why her power is not known, for a release's log line (final review 2, finding 4).
     *
     * @param ship the ship
     * @return in words; "known" when it is
     */
    public String powerUnknownBecause(ShipHandle ship) {
        return gravity.powerUnknownBecause(Objects.requireNonNull(ship, "ship").ship());
    }

    /**
     * Her speed, in metres a second, for diagnostics.
     *
     * @param ship the ship
     * @return her linear speed, NaN when it cannot be read
     */
    public double speedOf(ShipHandle ship) {
        ShipResult<ShipKinematics> motion = state.kinematicsOf(Objects.requireNonNull(ship, "ship"));
        return motion.isAvailable() ? motion.orElseThrow().linearVelocityMetresPerSecond().length() : Double.NaN;
    }

    /** What is below the feet: a deck (and the height of its highest top), or why none counts. */
    private record Deck(Verdict verdict, double top) {
    }

    private Deck deckBelow(ShipHandle ship, ModelPoint feet, double reach) {
        BlockRegion region = DeckSupport.searchRegion(feet, reach);
        boolean unreadable = false;
        double top = Double.NEGATIVE_INFINITY;
        for (int x = region.min().x(); x <= region.max().x(); x++) {
            for (int z = region.min().z(); z <= region.max().z(); z++) {
                // Top down: the first support in a column is the highest there, so the column's search stops at it.
                columns:
                for (int y = region.max().y(); y >= region.min().y(); y--) {
                    BlockCell cell = new BlockCell(x, y, z);
                    ShipResult<List<BlockCollisionBox>> shape = blocks.collisionShape(ship, cell);
                    if (!shape.isAvailable()) {
                        unreadable = true;
                    } else {
                        for (BlockCollisionBox box : shape.orElseThrow()) {
                            if (DeckSupport.supports(feet, cell, box, reach)) {
                                top = Math.max(top, DeckSupport.top(cell, box));
                                break columns;
                            }
                        }
                    }
                }
            }
        }
        if (top != Double.NEGATIVE_INFINITY) {
            return new Deck(Verdict.HELD, top);
        }
        return new Deck(unreadable ? Verdict.DECK_UNREADABLE : Verdict.NO_DECK, Double.NaN);
    }
}
