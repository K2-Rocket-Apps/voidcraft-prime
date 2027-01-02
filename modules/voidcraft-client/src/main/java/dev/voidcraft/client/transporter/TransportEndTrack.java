package dev.voidcraft.client.transporter;

import dev.voidcraft.model.space.WorldPoint;
import java.util.Objects;

/**
 * Where one end of a beam is drawn between the server's updates (#1114): the server sends each end's place every
 * {@value #SPAN_TICKS} ticks, and a beam drawn at the last place it was told would step along a moving deck. From each
 * place it is told, the end moves to it over the next {@value #SPAN_TICKS} ticks from where it was drawn then, so it
 * never jumps and never runs ahead of what it was told. A place more than {@value #SNAP_METRES} m from the last is
 * taken at once: a jump or a warp is not slid across. Pure; client thread only.
 */
public final class TransportEndTrack {

    /** Ticks between the server's updates of a running transport ({@code TransportCycleBroadcaster}). */
    public static final int SPAN_TICKS = 2;

    /** How far a place may be from the last before it is taken at once. */
    public static final double SNAP_METRES = 16.0;

    private WorldPoint from;
    private WorldPoint to;
    private long heardAt;

    /**
     * @param at the first place told
     * @param tick the client tick it was heard on
     */
    public TransportEndTrack(WorldPoint at, long tick) {
        this.from = Objects.requireNonNull(at, "at");
        this.to = at;
        this.heardAt = tick;
    }

    /**
     * Takes a new place the server told.
     *
     * @param at the place
     * @param tick the client tick it was heard on
     */
    public void heard(WorldPoint at, long tick) {
        Objects.requireNonNull(at, "at");
        from = at.distanceTo(to) > SNAP_METRES ? at : at(tick, 0.0f);
        to = at;
        heardAt = tick;
    }

    /**
     * @param tick the client tick
     * @param partialTick the frame's fraction of it
     * @return where the end is drawn
     */
    public WorldPoint at(long tick, float partialTick) {
        double share = Math.max(0.0, Math.min(1.0, (tick - heardAt + partialTick) / SPAN_TICKS));
        if (share >= 1.0) {
            return to;
        }
        return new WorldPoint(from.x() + (to.x() - from.x()) * share, from.y() + (to.y() - from.y()) * share,
                from.z() + (to.z() - from.z()) * share);
    }

    /** @return the client tick the last place was heard on */
    public long heardAt() {
        return heardAt;
    }
}
