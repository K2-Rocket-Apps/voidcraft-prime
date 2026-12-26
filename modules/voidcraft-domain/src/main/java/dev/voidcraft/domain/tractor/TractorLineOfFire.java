package dev.voidcraft.domain.tractor;

import dev.voidcraft.domain.ship.ShieldFieldLookup;
import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.domain.ship.ShipLocatorPort;
import dev.voidcraft.domain.ship.ShipSegmentSweep;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.domain.weapon.WeaponRaycast;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.block.OpenCells;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.thread.CalledIn;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.thread.TickPhase;
import dev.voidcraft.model.tractor.TractorFaultCode;
import java.util.Objects;
import java.util.Optional;

/**
 * What a tractor beam's line meets, in the order {@code WeaponSystem} already asks it (ADR-0072 D8).
 *
 * <p>Three walks, composed exactly as a beam weapon's shot is so that a tractor and a gun can never
 * disagree about what stood in the way: the firing ship's own cells ship-locally with
 * {@link WeaponRaycast#trace} (which starts outside the emitter's own cell), then the world segment to
 * wherever that stopped against every other hull with {@link ShipSegmentSweep#firstContact}, then the
 * shield fields on that segment with {@link ShipSegmentSweep#firstField}, holding faces only. The
 * firing ship is excluded from both sweeps, so <b>your own shields never block your own beam</b>, and
 * a path that starts inside a field ignores that field — the sweep's own point-blank rule.
 *
 * <p>The verdicts, for an engage:
 * <ul>
 *   <li>the firing ship's own hull first → {@code OWN_HULL_OCCLUDED};
 *   <li>a holding shield face first → {@code TARGET_SHIELDED} when it is the target's (or, in
 *       boresight, the first ship on the line), {@code LINE_OCCLUDED} when it is a third party's;
 *   <li>another ship's hull first → a latch on that cell in boresight, a latch when it is the
 *       designated target, and {@code LINE_OCCLUDED} when it is anybody else — a beam never grabs a
 *       bystander;
 *   <li>nothing within range → {@code NO_HULL_ON_LINE}: a decoy, a stale position, or open space.
 *       Validation stays spatial (ADR-0041): a believed position with no hull behind it grabs nothing.
 * </ul>
 *
 * <p>A held link's re-check asks the same questions of the segment from its emitter to its latched
 * cell, and additionally whether that cell is still solid (see {@link #relatch}).
 *
 * <p><b>Bounded.</b> Every walk is capped by its own segment length (at most the break range), and
 * {@code TractorSystem} spends at most {@code lineChecksPerTick} of these per tick, server-wide.
 */
@CalledOn(ThreadRole.GAME)
public final class TractorLineOfFire {

    /** A re-check over a beam shorter than this has nothing between its ends to find. */
    static final double MIN_CHECKED_LENGTH_METRES = 0.5;

    private final ShipBlockPort blocks;
    private final ShipLocatorPort locator;
    private final ShipStatePort state;
    private final ShieldFieldLookup fields;

    /**
     * @param blocks every ship's cell reads
     * @param locator the world-to-ship lookup
     * @param state every ship's live frame
     * @param fields every ship's shield field
     */
    public TractorLineOfFire(
            ShipBlockPort blocks, ShipLocatorPort locator, ShipStatePort state, ShieldFieldLookup fields) {
        this.blocks = Objects.requireNonNull(blocks, "blocks");
        this.locator = Objects.requireNonNull(locator, "locator");
        this.state = Objects.requireNonNull(state, "state");
        this.fields = Objects.requireNonNull(fields, "fields");
    }

    /**
     * Where an engage latched.
     *
     * @param target the ship latched onto
     * @param cell the latched cell, in the target's model space
     * @param point that cell's centre, in world space
     * @param distance metres from the emitter to where the line entered the cell
     */
    public record Latch(ShipHandle target, BlockCell cell, WorldPoint point, double distance) {
        public Latch {
            Objects.requireNonNull(target, "target");
            Objects.requireNonNull(cell, "cell");
            Objects.requireNonNull(point, "point");
        }
    }

    /**
     * An engage's answer: a latch or a named refusal.
     *
     * @param latch where it latched
     * @param refusal why it did not
     */
    public record Outcome(Optional<Latch> latch, Optional<TractorFaultCode> refusal) {
        public Outcome {
            Objects.requireNonNull(latch, "latch");
            Objects.requireNonNull(refusal, "refusal");
            if (latch.isPresent() == refusal.isPresent()) {
                throw new IllegalArgumentException("an engage latches or is refused, never both");
            }
        }

        static Outcome latched(Latch latch) {
            return new Outcome(Optional.of(latch), Optional.empty());
        }

        static Outcome refused(TractorFaultCode code) {
            return new Outcome(Optional.empty(), Optional.of(code));
        }
    }

    /**
     * Walks an engage's line from the emitter.
     *
     * @param source the firing ship
     * @param frame its frame this tick
     * @param emitter the emitter's cell centre, source model space
     * @param direction the line's direction, source model axes, non-zero
     * @param rangeMetres how far to look
     * @param designated the target the line must reach, or empty for boresight
     * @return a latch or a refusal
     */
    @CalledIn(TickPhase.P7_RESOLVE_INTERACTIONS)
    public Outcome engage(
            ShipHandle source,
            ShipFrame frame,
            ModelPoint emitter,
            ModelVector direction,
            double rangeMetres,
            Optional<ShipKey> designated) {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(frame, "frame");
        Objects.requireNonNull(emitter, "emitter");
        Objects.requireNonNull(direction, "direction");
        Objects.requireNonNull(designated, "designated");
        double length = direction.length();
        if (!(length > 0.0)) {
            throw new IllegalArgumentException("direction must be non-zero");
        }
        ModelVector unit = direction.scaled(1.0 / length);
        WeaponRaycast.Trace own = WeaponRaycast.trace(blocks, source, frame, emitter, unit, rangeMetres);
        if (!own.readable()) {
            // A cell of the firing ship that could not be read is not a clear path out of it.
            return Outcome.refused(TractorFaultCode.OWN_HULL_OCCLUDED);
        }
        ModelPoint ownEnd = own.hit().map(WeaponRaycast.Hit::localImpact)
                .orElseGet(() -> emitter.plus(unit.scaled(rangeMetres)));
        WorldPoint from = frame.toWorld(emitter);
        WorldPoint to = frame.toWorld(ownEnd);
        double segment = to.distanceTo(from);
        Optional<ShipSegmentSweep.Contact> foreign = ShipSegmentSweep.firstContact(
                locator, state, blocks, frame.dimension(), from, to, candidate -> !candidate.equals(source.ship()));
        Optional<ShipSegmentSweep.FieldContact> field = ShipSegmentSweep.firstField(
                        locator, state, fields, frame.dimension(), from, to,
                        candidate -> !candidate.equals(source.ship()))
                .filter(ShipSegmentSweep.FieldContact::holding)
                .filter(contact -> foreign.map(block -> contact.entry() <= block.entry()).orElse(true));
        if (field.isPresent()) {
            ShipKey shielded = field.get().ship().ship();
            return designated.isPresent() && !designated.get().equals(shielded)
                    ? Outcome.refused(TractorFaultCode.LINE_OCCLUDED)
                    : Outcome.refused(TractorFaultCode.TARGET_SHIELDED);
        }
        if (foreign.isPresent()) {
            ShipSegmentSweep.Contact contact = foreign.get();
            if (designated.isPresent() && !designated.get().equals(contact.ship().ship())) {
                return Outcome.refused(TractorFaultCode.LINE_OCCLUDED);
            }
            return Outcome.latched(
                    new Latch(contact.ship(), contact.cell(), contact.point(), contact.entry() * segment));
        }
        if (own.hit().isPresent()) {
            return Outcome.refused(TractorFaultCode.OWN_HULL_OCCLUDED);
        }
        return Outcome.refused(TractorFaultCode.NO_HULL_ON_LINE);
    }

    /**
     * Re-checks a held link's line from its emitter to its latched cell.
     *
     * @param source the firing ship
     * @param sourceFrame its frame now
     * @param emitter the emitter's cell centre, source model space
     * @param target the ship held
     * @param attachment the latched cell's centre, world space, now
     * @return the fault on the line, or empty when it is clear
     */
    @CalledIn(TickPhase.P7_RESOLVE_INTERACTIONS)
    public Optional<TractorFaultCode> recheck(
            ShipHandle source, ShipFrame sourceFrame, ModelPoint emitter, ShipHandle target, WorldPoint attachment) {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(sourceFrame, "sourceFrame");
        Objects.requireNonNull(emitter, "emitter");
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(attachment, "attachment");
        WorldPoint from = sourceFrame.toWorld(emitter);
        WorldVector line = attachment.minus(from);
        double length = line.length();
        if (!(length > MIN_CHECKED_LENGTH_METRES)) {
            return Optional.empty();
        }
        ModelVector direction = sourceFrame.toModel(line.scaled(1.0 / length));
        WeaponRaycast.Trace own = WeaponRaycast.trace(blocks, source, sourceFrame, emitter, direction, length);
        if (!own.readable()) {
            return Optional.of(TractorFaultCode.OWN_HULL_OCCLUDED);
        }
        if (own.hit().isPresent()) {
            return Optional.of(TractorFaultCode.OWN_HULL_OCCLUDED);
        }
        Optional<ShipSegmentSweep.Contact> foreign = ShipSegmentSweep.firstContact(
                locator, state, blocks, sourceFrame.dimension(), from, attachment,
                candidate -> !candidate.equals(source.ship()));
        Optional<ShipSegmentSweep.FieldContact> field = ShipSegmentSweep.firstField(
                        locator, state, fields, sourceFrame.dimension(), from, attachment,
                        candidate -> !candidate.equals(source.ship()))
                .filter(ShipSegmentSweep.FieldContact::holding)
                .filter(contact -> foreign.map(block -> contact.entry() <= block.entry()).orElse(true));
        if (field.isPresent()) {
            return Optional.of(field.get().ship().ship().equals(target.ship())
                    ? TractorFaultCode.TARGET_SHIELDED
                    : TractorFaultCode.LINE_OCCLUDED);
        }
        if (foreign.isPresent() && !foreign.get().ship().ship().equals(target.ship())) {
            return Optional.of(TractorFaultCode.LINE_OCCLUDED);
        }
        return Optional.empty();
    }

    /**
     * Whether a held link's latched cell still holds a block.
     *
     * @param target the ship held
     * @param cell the latched cell
     * @return true when it does; an unreadable cell is not treated as gone, and water in the cell is no hold
     */
    public boolean attachmentSolid(ShipHandle target, BlockCell cell) {
        ShipResult<BlockSample> sample = blocks.sample(target, cell);
        return !sample.isAvailable() || OpenCells.holdsBlock(sample.orElseThrow());
    }

    /**
     * Finds a new latch cell after the old one was destroyed: the first cell of the target on the
     * old line, extended past the old point by the re-latch radius, if it lies within that radius of
     * the old point.
     *
     * @param source the firing ship
     * @param sourceFrame its frame now
     * @param emitter the emitter's cell centre, source model space
     * @param target the ship held
     * @param oldAttachment the destroyed cell's centre, world space
     * @param radiusMetres how far the new cell may be from the old
     * @return the new latch, or empty for {@code ATTACHMENT_LOST}
     */
    public Optional<Latch> relatch(
            ShipHandle source, ShipFrame sourceFrame, ModelPoint emitter, ShipHandle target,
            WorldPoint oldAttachment, double radiusMetres) {
        WorldPoint from = sourceFrame.toWorld(emitter);
        WorldVector line = oldAttachment.minus(from);
        double length = line.length();
        if (!(length > 0.0)) {
            return Optional.empty();
        }
        WorldPoint to = from.plus(line.scaled((length + radiusMetres) / length));
        double segment = to.distanceTo(from);
        return ShipSegmentSweep.firstContact(locator, state, blocks, sourceFrame.dimension(), from, to,
                        candidate -> candidate.equals(target.ship()))
                .filter(contact -> contact.point().distanceTo(oldAttachment) <= radiusMetres)
                .map(contact -> new Latch(contact.ship(), contact.cell(), contact.point(), contact.entry() * segment));
    }
}
