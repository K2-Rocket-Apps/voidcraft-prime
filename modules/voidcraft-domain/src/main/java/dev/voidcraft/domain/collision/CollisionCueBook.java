package dev.voidcraft.domain.collision;

import dev.voidcraft.model.collision.CollisionCue;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Issue #683 (E1): the committed collision cues of one tick, waiting for the presentation sender.
 *
 * <p>The crash drivers offer a cue only after a slice committed, so a rolled-back, refused or protected plan is never
 * shown. The book holds at most {@link #MAX_PER_TICK}: past it a decorative cue ({@link CollisionCue.Kind#decorative})
 * is dropped first, then the newest cue, and every drop is counted (master plan section 15.4). Nothing here is
 * gameplay state: a dropped cue changes nothing but what a player sees.
 */
@CalledOn(ThreadRole.GAME)
public final class CollisionCueBook {
    /** The most cues one tick holds. */
    public static final int MAX_PER_TICK = 64;
    /** The longest scrape track a cue draws, in metres. */
    public static final double MAX_TRACK = 6;

    private final List<CollisionCue> pending = new ArrayList<>();
    private record Pulse(ContactPatch patch, long joules, long tick) { }
    private final ArrayDeque<Pulse> recent = new ArrayDeque<>();

    /** Draw at the new fracture. Rate severity over a quarter second of committed work on this hull. */
    void committed(ContactDamagePlan contact, long joules, long tick, CollisionCue.Against against) {
        var patch = contact.patch();
        while (!recent.isEmpty() && (tick - recent.getFirst().tick() >= 5 || tick < recent.getFirst().tick()
                || recent.size() >= 5 * MAX_PER_TICK)) {
            recent.removeFirst();
        }
        long total = joules;
        if (!patch.scrape()) {
            for (var pulse : recent) {
                if (pulse.patch().episode().equals(patch.episode()) && pulse.patch().target().equals(patch.target())) {
                    total += pulse.joules();
                }
            }
            recent.addLast(new Pulse(patch, joules, tick));
        }
        of(contact, total, tick, against).ifPresent(this::offer);
    }

    private long offered;
    private long dropped;
    private long drained;

    /**
     * @param cue a committed outcome
     * @return whether it was kept
     */
    public boolean offer(CollisionCue cue) {
        Objects.requireNonNull(cue, "cue");
        offered++;
        if (pending.size() < MAX_PER_TICK) {
            pending.add(cue);
            return true;
        }
        if (!cue.kind().decorative()) {
            for (int i = 0; i < pending.size(); i++) {
                if (pending.get(i).kind().decorative()) {
                    pending.set(i, cue);
                    dropped++;
                    return true;
                }
            }
        }
        dropped++;
        return false;
    }

    /** @return this tick's cues, oldest first; the book is empty afterwards */
    public List<CollisionCue> drain() {
        List<CollisionCue> out = List.copyOf(pending);
        drained += out.size();
        pending.clear();
        return out;
    }

    /** @return {@code cues: offered= dropped= drained=} */
    public String describe() {
        return "collision cues #683: offered=" + offered + " dropped=" + dropped + " drained=" + drained
                + " pending=" + pending.size();
    }

    /**
     * The cue of one committed slice on one hull.
     *
     * @param contact the committed plan
     * @param joules the joules it committed
     * @param tick the commit tick
     * @return the cue, or empty when the plan names nothing to draw
     */
    public static Optional<CollisionCue> of(ContactDamagePlan contact, long joules, long tick) {
        return of(contact, joules, tick, CollisionCue.Against.SHIP);
    }

    /**
     * The cue of one committed slice on one hull.
     *
     * @param contact the committed plan
     * @param joules the joules it committed
     * @param tick the commit tick
     * @param against what the hull met
     * @return the cue, or empty when the plan names nothing to draw
     */
    public static Optional<CollisionCue> of(ContactDamagePlan contact, long joules, long tick,
            CollisionCue.Against against) {
        Objects.requireNonNull(against, "against");
        ContactPatch patch = contact.patch();
        ModelVector inward = patch.inwardNormal();
        double length = inward.length();
        if (!(length > 1e-9)) {
            return Optional.empty();
        }
        ModelVector outward = inward.scaled(-1 / length);
        ModelPoint anchor = patch.localCentroid();
        List<BlockCell> cells = contact.crushedCells();
        if (!cells.isEmpty()) {
            double x = 0;
            double y = 0;
            double z = 0;
            for (BlockCell cell : cells) {
                x += cell.x() + 0.5;
                y += cell.y() + 0.5;
                z += cell.z() + 0.5;
            }
            anchor = new ModelPoint(x / cells.size(), y / cells.size(), z / cells.size());
        }
        CollisionCue.Band band = CollisionCue.Band.of(Math.max(0, joules));
        if (patch.scrape()) {
            // The patch keeps the intruder's slip relative to the target; the track runs the way the target slid.
            WorldVector slide = patch.tangentialVelocity().scaled(-1);
            ModelVector along = patch.frame().toModel(slide);
            double speed = along.length();
            Optional<ModelPoint> end = Optional.of(speed > 1e-9
                    ? anchor.plus(along.scaled(Math.min(MAX_TRACK, speed / 20) / speed))
                    : anchor);
            return Optional.of(new CollisionCue(patch.target().ship(), patch.episode(), CollisionCue.Kind.SCRAPE,
                    anchor, outward, band, end, tick, against));
        }
        return Optional.of(new CollisionCue(patch.target().ship(), patch.episode(), CollisionCue.Kind.CRUSH, anchor,
                outward, band, Optional.empty(), tick, against));
    }
}
