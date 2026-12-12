package dev.voidcraft.contract.bridge;

import dev.voidcraft.model.shield.ShieldRegion;
import java.util.Locale;
import java.util.Objects;

/**
 * Issue #685 (E3): the last collision her own hull took, as her Helm is answered, in the manner of a fire result
 * (ADR-0067): {@code IMPACT: FWD HULL 12.4 m/s}, or {@code SCRAPE: ...} for a slide's track. It names only her own
 * hull's face, never the other body, and rides only inside a Helm projection a FLIGHT-holding seat already receives.
 * The server sends it for 10 s after the slice committed.
 *
 * @param scrape whether it was a slide's track rather than an impact
 * @param side the face of her hull the blow came through
 * @param layer what took it
 * @param speedDecis closing speed (or slip, for a scrape) in tenths of a metre a second, at most {@link #MAX_DECIS}
 * @param cells the cells it crushed, at most {@link #MAX_CELLS}
 */
public record HelmImpactProjection(boolean scrape, ShieldRegion side, Layer layer, int speedDecis, int cells) {

    /** The largest speed carried, in tenths: 6,553.5 m/s. */
    public static final int MAX_DECIS = 65_535;
    /** The largest cell count carried. */
    public static final int MAX_CELLS = 65_535;

    /** What took the blow; ordinals are wire values, append only. */
    public enum Layer { HULL, SHIELD, FIELD }

    public HelmImpactProjection {
        Objects.requireNonNull(side, "side");
        Objects.requireNonNull(layer, "layer");
        if (speedDecis < 0 || speedDecis > MAX_DECIS) {
            throw new IllegalArgumentException("speed is outside 0.." + MAX_DECIS + " tenths: " + speedDecis);
        }
        if (cells < 0 || cells > MAX_CELLS) {
            throw new IllegalArgumentException("cells is outside 0.." + MAX_CELLS + ": " + cells);
        }
    }

    /**
     * @param speed metres a second, clamped into what the wire carries
     * @return tenths of a metre a second
     */
    public static int decis(double speed) {
        if (!Double.isFinite(speed) || speed <= 0) {
            return 0;
        }
        return (int) Math.min(MAX_DECIS, Math.round(speed * 10));
    }

    /** @return the Helm's words, e.g. {@code IMPACT: FWD HULL 12.4 m/s} */
    public String words() {
        String face = switch (side) {
            case FORWARD -> "FWD";
            case AFT -> "AFT";
            case PORT -> "PORT";
            case STARBOARD -> "STBD";
            case DORSAL -> "DORSAL";
            case VENTRAL -> "VENTRAL";
        };
        return String.format(Locale.ROOT, "%s: %s %s %d.%d m/s", scrape ? "SCRAPE" : "IMPACT", face, layer,
                speedDecis / 10, speedDecis % 10);
    }
}
