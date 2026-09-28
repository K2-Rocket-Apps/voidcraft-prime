package dev.voidcraft.model.tractor;

/**
 * When a ship's tractor beams are worth a packet, and how long a client keeps one it stopped hearing
 * about (ADR-0073 D2). The server's publisher and the client's store must agree about these, so they
 * live in one table, as {@code ThrusterPlumeCadence}'s do.
 *
 * <ul>
 *   <li><b>Immediate</b> on a latch, a break, a release, or a mode change: those are the moments a
 *       watcher must see as they happen, and they are rare.
 *   <li><b>A strain-band change</b> at most every {@link #MIN_BAND_INTERVAL_TICKS}: strain moves every
 *       tick, a band rarely, and a flickering band must not become a packet storm. Half a second, not
 *       the plan's four ticks: a band is the one change on this channel that can repeat, and at four
 *       ticks a tier of six ships holding four beams each would cost an observer 7.9 KiB/s — nearly
 *       the whole high-rate-presentation share ADR-0003 gives every such channel together. At ten it
 *       is 3.2 KiB/s, which {@code TractorBeamBandwidthTest} measures (ADR-0073 D2).
 *   <li><b>A keep-alive</b> every {@link #HEARTBEAT_TICKS} while any beam holds, so a dropped packet
 *       heals and a watcher arriving mid-tow sees the beam within a second.
 *   <li><b>A cut</b> rides {@link #CUT_PUBLICATIONS} publications — the one that announces it and
 *       two heartbeats after — so a watcher who drifted out of range before it and back in after
 *       still sees the beam end, and then the server goes quiet about the ship.
 * </ul>
 *
 * <p>A client expires a ship it has not heard about for {@link #CLIENT_STALE_TICKS}, three
 * heartbeats, and fades an ended or expired beam over {@link #CLIENT_FADE_TICKS}.
 */
public final class TractorBeamCadence {

    /** The shortest gap between two publications driven only by a strain-band change, server ticks. */
    public static final int MIN_BAND_INTERVAL_TICKS = 10;

    /** How long a held set goes before it is republished anyway, server ticks. */
    public static final int HEARTBEAT_TICKS = 20;

    /** How many publications an ended beam rides: the cut, and two repeats. */
    public static final int CUT_PUBLICATIONS = 3;

    /** How long a client keeps a ship's beams without hearing about them again, client ticks. */
    public static final int CLIENT_STALE_TICKS = 60;

    /** How long an ended or expired beam takes to fade out, client ticks. */
    public static final int CLIENT_FADE_TICKS = 6;

    private TractorBeamCadence() {
    }

    /**
     * How much of an ended or expired beam is left to draw.
     *
     * @param ticksSinceEnd how long since it ended or went stale; negative reads as the moment it did
     * @param partialTick the fraction of the current tick already elapsed
     * @return {@code 1} at the end, falling linearly to {@code 0} at {@link #CLIENT_FADE_TICKS}
     */
    public static double fade(long ticksSinceEnd, double partialTick) {
        double partial = Double.isFinite(partialTick) ? Math.max(0.0, Math.min(1.0, partialTick)) : 0.0;
        double elapsed = Math.max(0L, ticksSinceEnd) + partial;
        return Math.max(0.0, Math.min(1.0, 1.0 - elapsed / CLIENT_FADE_TICKS));
    }
}
