package dev.voidcraft.model.tractor;

/**
 * The tractor wire's limits (tractor v2), in one place both ends read.
 *
 * <p>{@link TractorBeamStyle#MAX_BEAMS_PER_SHIP} is the picture's own drawing cap and is left to it; what the
 * server sends and a client accepts is bounded here.
 */
public final class TractorWire {

    /** The most beams one ship's beam packet carries: twelve, two groups of six on two hulls. */
    public static final int MAX_BEAMS_PER_SHIP = 12;

    /** The most emitters one ship's emitter-state packet carries; further ones read as cold. */
    public static final int MAX_EMITTERS_PER_SHIP = 32;

    /** How often a ship with any emitter not cold is sent again although nothing changed, ticks. */
    public static final int EMITTER_REFRESH_TICKS = 40;

    /** How long a client keeps a ship's emitter states with no packet, ticks: three refreshes. */
    public static final int EMITTER_STALE_TICKS = 3 * EMITTER_REFRESH_TICKS;

    private TractorWire() {
    }
}
