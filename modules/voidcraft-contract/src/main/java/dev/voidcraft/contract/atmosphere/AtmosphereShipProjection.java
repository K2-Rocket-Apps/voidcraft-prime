package dev.voidcraft.contract.atmosphere;

import java.util.List;
import java.util.Objects;

/**
 * One ship's atmosphere summary for one observer, on the ADR-0003 {@code topology-summary} stream
 * class.
 *
 * <p>An unauthorized observer receives {@link #omitted()}: no compartments, no counts, no version,
 * and — the field that matters most — no breach flag. "The enemy has a hull breach" is targeting
 * information, and a redacted row that still carried it would be the disclosure this projection
 * exists to prevent, so the row does not exist.
 *
 * <p>The compartment list is bounded by the projector and {@code omittedCompartmentCount} says how
 * many rooms exist beyond the bound, so a truncated view never claims to be complete. The degrade
 * reason travels with it so a bridge can say a readout is stale rather than showing a confidently
 * wrong number.
 *
 * @param available whether the observer is entitled to this projection at all
 * @param topologyVersion the compartment view this solve read, zero when omitted
 * @param degraded whether the last solve refused to run
 * @param degradeReason why, or an empty string when it ran
 * @param compartments bounded per-compartment summaries, largest first
 * @param breachedCount how many of this ship's rooms are open to space
 * @param omittedCompartmentCount rooms beyond the projector's bound
 */
public record AtmosphereShipProjection(
        boolean available,
        long topologyVersion,
        boolean degraded,
        String degradeReason,
        List<CompartmentAtmosphereProjection> compartments,
        int breachedCount,
        int omittedCompartmentCount) {

    public AtmosphereShipProjection {
        Objects.requireNonNull(compartments, "compartments");
        Objects.requireNonNull(degradeReason, "degradeReason");
        compartments = List.copyOf(compartments);
        if (!available
                && (!compartments.isEmpty()
                        || topologyVersion != 0L
                        || degraded
                        || !degradeReason.isEmpty()
                        || breachedCount != 0
                        || omittedCompartmentCount != 0)) {
            throw new IllegalArgumentException("an omitted projection cannot carry any field");
        }
        if (topologyVersion < 0L) {
            throw new IllegalArgumentException(
                    "topology version must not be negative, got " + topologyVersion);
        }
        if (breachedCount < 0 || omittedCompartmentCount < 0) {
            throw new IllegalArgumentException("counts must not be negative");
        }
    }

    /**
     * An omitted projection: unauthorized observers receive this, not redacted rows.
     *
     * @return no compartments, no counts, no version, no breach flag
     */
    public static AtmosphereShipProjection omitted() {
        return new AtmosphereShipProjection(false, 0L, false, "", List.of(), 0, 0);
    }

    /**
     * Whether an observer already holding {@code previous} needs this payload at all.
     *
     * <p>ADR-0003 requires unchanged observers to produce no payload, and an equilibrated ship is
     * the common case rather than the exception: a sealed capital ship at rest changes nothing tick
     * after tick. Record equality is the whole test, which is why every field here is a value.
     *
     * @param previous what the observer was last sent, or {@code null} if nothing
     * @return true when this projection differs from what the observer already has
     */
    public boolean changedFrom(AtmosphereShipProjection previous) {
        return !this.equals(previous);
    }
}
