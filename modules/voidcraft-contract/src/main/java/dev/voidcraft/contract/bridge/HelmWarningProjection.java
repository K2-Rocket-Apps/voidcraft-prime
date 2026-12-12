package dev.voidcraft.contract.bridge;

import java.util.Locale;
import java.util.Objects;

/**
 * Issue #685 (E3): the Helm's collision warning, as the server computed it from what her own ship knows: a contact her
 * crew's sensors hold or the ground along her velocity. It never names the contact; a cloaked ship is never in her
 * picture, so it never warns. Rides only inside a Helm projection a FLIGHT-holding seat already receives.
 *
 * @param band how grave
 * @param terrain whether it is the ground rather than a contact (meaningful when not {@link Band#CLEAR})
 * @param secondsDecis time to contact, tenths of a second, at most {@link #MAX_DECIS}
 * @param closingDecis closing speed, tenths of a metre a second, at most {@link #MAX_DECIS}
 * @param terrainNoData whether the ground probe met unloaded terrain before any solid ground
 */
public record HelmWarningProjection(Band band, boolean terrain, int secondsDecis, int closingDecis,
        boolean terrainNoData) {

    /** The largest tenths carried. */
    public static final int MAX_DECIS = 65_535;

    /** How grave a warning is; ordinals are wire values, append only. */
    public enum Band { CLEAR, CAUTION, COLLISION }

    public HelmWarningProjection {
        Objects.requireNonNull(band, "band");
        if (secondsDecis < 0 || secondsDecis > MAX_DECIS || closingDecis < 0 || closingDecis > MAX_DECIS) {
            throw new IllegalArgumentException("tenths are outside 0.." + MAX_DECIS);
        }
    }

    /**
     * @param value a non-negative quantity
     * @return it in tenths, clamped into what the wire carries
     */
    public static int decis(double value) {
        if (!Double.isFinite(value) || value <= 0) {
            return 0;
        }
        return (int) Math.min(MAX_DECIS, Math.round(value * 10));
    }

    /** @return whether there is anything for the Helm to show */
    public boolean shown() {
        return band != Band.CLEAR || terrainNoData;
    }

    /** @return the Helm's words, e.g. {@code COLLISION CONTACT 4.8 s 40.0 m/s} or {@code TERRAIN NO DATA} */
    public String words() {
        if (band == Band.CLEAR) {
            return terrainNoData ? "TERRAIN NO DATA" : "";
        }
        return String.format(Locale.ROOT, "%s %s %d.%d s %d.%d m/s", band, terrain ? "TERRAIN" : "CONTACT",
                secondsDecis / 10, secondsDecis % 10, closingDecis / 10, closingDecis % 10);
    }
}
