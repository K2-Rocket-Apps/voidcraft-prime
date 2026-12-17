package dev.voidcraft.domain.collision;

import dev.voidcraft.model.collision.EpisodeId;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.space.ModelVector;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

/**
 * Issue #685 (E3): what one committed collision slice did to one hull, in the words a Helm seat is answered with, in
 * the manner of a fire result (ADR-0067): {@code IMPACT: FWD HULL 12.4 m/s}, or {@code SCRAPE: PORT HULL 29.9 m/s} for
 * a slide's track. The side is the face of the hull the blow came through: the dominant axis of the patch's outward
 * normal on her own model axes, ties broken as {@link ShieldRegion#DEFAULT_TIE_ORDER} breaks them. The speed is the
 * closing speed along the normal for an impact and the slip along the surface for a scrape. Only committed work is
 * reported; a refused or rolled-back slice reports nothing.
 *
 * @param ship the hull that took the slice
 * @param episode its contact episode
 * @param side the face of the hull the blow came through
 * @param layer the innermost layer that took work
 * @param scrape whether it was a slide's surface track
 * @param speed closing speed (impact) or slip (scrape), m/s
 * @param joules the work the slice consumed on this hull
 * @param cells the cells it crushed
 * @param tick the committing tick
 */
public record ImpactReport(ShipKey ship, EpisodeId episode, ShieldRegion side, Layer layer, boolean scrape,
        double speed, long joules, int cells, long tick) {

    /** What took the blow. */
    public enum Layer { HULL, SHIELD, FIELD }

    public ImpactReport {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(episode, "episode");
        Objects.requireNonNull(side, "side");
        Objects.requireNonNull(layer, "layer");
        if (!Double.isFinite(speed) || speed < 0) {
            throw new IllegalArgumentException("speed must be finite and not negative");
        }
    }

    /**
     * @param contact a committed slice's plan
     * @param joules what the slice consumed on its hull
     * @param tick the committing tick
     * @return its report, or empty when the patch has no usable normal
     */
    public static Optional<ImpactReport> of(ContactDamagePlan contact, long joules, long tick) {
        ContactPatch patch = contact.patch();
        Optional<ShieldRegion> side = side(patch.inwardNormal().scaled(-1));
        if (side.isEmpty()) {
            return Optional.empty();
        }
        double speed = patch.scrape() ? patch.tangentialVelocity().length() : patch.closingSpeed();
        if (!Double.isFinite(speed)) {
            return Optional.empty();
        }
        Layer layer = !contact.absorption().isEmpty() && contact.materialWork().value() == 0
                ? Layer.FIELD : Layer.HULL;
        return Optional.of(new ImpactReport(patch.target().ship(), patch.episode(), side.get(), layer,
                patch.scrape(), Math.abs(speed), Math.max(0, joules), contact.crushedCells().size(), tick));
    }

    /**
     * @param outward a direction on the ship's model axes
     * @return the face it leaves through, or empty for a zero or non-finite vector
     */
    static Optional<ShieldRegion> side(ModelVector outward) {
        double length = outward.length();
        if (!(length > 1e-9) || !Double.isFinite(length)) {
            return Optional.empty();
        }
        ShieldRegion best = null;
        double bestDot = Double.NEGATIVE_INFINITY;
        for (ShieldRegion region : ShieldRegion.DEFAULT_TIE_ORDER) {
            ModelVector axis = region.outwardAxis();
            double dot = (outward.x() * axis.x() + outward.y() * axis.y() + outward.z() * axis.z()) / length;
            if (dot > bestDot + 1e-9) {
                best = region;
                bestDot = dot;
            }
        }
        return Optional.ofNullable(best);
    }

    /** @return the answer's words, e.g. {@code IMPACT: FWD HULL 12.4 m/s} */
    public String words() {
        return String.format(Locale.ROOT, "%s: %s %s %.1f m/s", scrape ? "SCRAPE" : "IMPACT", abbreviation(side),
                layer, speed);
    }

    /** @return the Helm's short name of a face */
    public static String abbreviation(ShieldRegion side) {
        return switch (side) {
            case FORWARD -> "FWD";
            case AFT -> "AFT";
            case PORT -> "PORT";
            case STARBOARD -> "STBD";
            case DORSAL -> "DORSAL";
            case VENTRAL -> "VENTRAL";
        };
    }
}
