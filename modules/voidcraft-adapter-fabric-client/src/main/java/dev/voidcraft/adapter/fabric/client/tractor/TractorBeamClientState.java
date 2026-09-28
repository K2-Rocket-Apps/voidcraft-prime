package dev.voidcraft.adapter.fabric.client.tractor;

import dev.voidcraft.adapter.fabric.client.projectile.ProjectileClientState;
import dev.voidcraft.client.tractor.TractorBeamEffects;

/**
 * The client's one live {@link TractorBeamEffects} store and its clocks, mirroring
 * {@code ThrusterPlumeClientState}: private counters rather than {@code Level#getGameTime}, so a
 * beam always ages — and always fades out — even when the world's own game time is frozen.
 *
 * <p><b>Two clocks.</b> {@link #tick()} is the one the store's staleness and fades are counted in, and
 * it mirrors server-side Voidcraft ticks: while the server's developer timescale (ADR-0059) has slowed
 * the simulation it advances at the same fraction, as {@code ProjectileClientState}'s does, because
 * the server's keep-alive is counted in simulation ticks and a beam must not go stale between two of
 * them in slow motion. {@link #seconds} is a free-running presentation clock for the sweep, the
 * chevron and the flicker, which run at the frame rate whatever the timescale.
 *
 * <p>Client-thread confined. The network receiver hands its work over with {@code execute} rather
 * than touching the store from the netty thread.
 */
public final class TractorBeamClientState {

    private static final TractorBeamEffects EFFECTS = new TractorBeamEffects();

    private static long clientTick;
    private static long frameTicks;

    /** Thousandths of a clock tick accumulated toward the next one while slowed. */
    private static int carried;

    private TractorBeamClientState() {
    }

    /**
     * The live beam store.
     *
     * @return the store
     */
    public static TractorBeamEffects effects() {
        return EFFECTS;
    }

    /**
     * The store's clock: one per client tick at the default timescale, and the timescale's fraction
     * of one while slowed.
     *
     * @return a monotonically increasing count of clock ticks since launch
     */
    public static long tick() {
        return clientTick;
    }

    /**
     * How far through the current store clock tick a frame is.
     *
     * @param framePartialTick the frame's partial client tick, in {@code [0, 1]}
     * @return the partial clock tick, in {@code [0, 1]}
     */
    public static double partialTick(double framePartialTick) {
        int scale = ProjectileClientState.timescaleThousandths();
        if (scale >= 1000) {
            return framePartialTick;
        }
        return Math.min(1.0, (carried + framePartialTick * scale) / 1000.0);
    }

    /**
     * A free-running presentation clock for the beam's animation, in seconds.
     *
     * @param framePartialTick the fraction of the current client tick already elapsed
     * @return seconds since launch, at the client's nominal twenty ticks a second
     */
    public static double seconds(double framePartialTick) {
        return (frameTicks + framePartialTick) / 20.0;
    }

    /** Advances both clocks by one client tick. Called once per client tick. */
    public static void advanceTick() {
        frameTicks++;
        carried += ProjectileClientState.timescaleThousandths();
        if (carried >= 1000) {
            carried -= 1000;
            clientTick++;
        }
    }

    /**
     * Drops every ship's beams, on disconnect and on joining a world: a reconnecting client must not
     * keep a beam anchored to Valkyrien Skies ids the server may have re-minted while it was away.
     */
    public static void reset() {
        EFFECTS.clear();
        carried = 0;
    }
}
