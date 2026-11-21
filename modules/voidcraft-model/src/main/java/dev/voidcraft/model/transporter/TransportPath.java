package dev.voidcraft.model.transporter;

import dev.voidcraft.model.shield.ShieldBoundary;
import dev.voidcraft.model.shield.ShieldBubbleShape;
import dev.voidcraft.model.shield.ShieldClassification;
import dev.voidcraft.model.shield.ShieldClassifier;
import dev.voidcraft.model.shield.ShieldFieldGeometry;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.shield.ShieldResult;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import java.util.Objects;
import java.util.Optional;

/**
 * Which shield region a transporter beam crosses on one ship (ADR-0156 D1), from the same geometry weapons use.
 *
 * <p>The beam is the segment from the source slot to the destination slot in world space at the evaluation tick. Three
 * questions, one per kind of ship on the path:
 *
 * <ul>
 *   <li>{@link #entry}: the destination ship's region the beam enters through (the destination is inside her field);
 *   <li>{@link #exit}: the source ship's region it leaves through (the source is inside her field box);
 *   <li>{@link #passThrough}: an intervening ship's region it enters through when both ends are outside her field.
 * </ul>
 *
 * A segment that starts and ends inside the same field crosses nothing, so a transport within one ship is never
 * blocked by that ship's own shields.
 */
public final class TransportPath {

    private TransportPath() {
    }

    /**
     * The region a beam enters a ship's field through, when it ends inside that field.
     *
     * @param geometry the ship's active field, ship-local
     * @param frame the ship's frame at the evaluation tick
     * @param from where the beam comes from, world space
     * @param to where it ends, world space
     * @return the entered region, empty when the beam does not enter from outside; or the shield fault for a frame that
     *     cannot be classified (a non-unit scale)
     */
    public static ShieldResult<Optional<ShieldRegion>> entry(ShieldFieldGeometry geometry, ShipFrame frame,
            WorldPoint from, WorldPoint to) {
        Objects.requireNonNull(geometry, "geometry");
        Objects.requireNonNull(frame, "frame");
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
        return ShieldBoundary.externalCrossing(geometry, frame, from, to).map(TransportPath::regionOf);
    }

    /**
     * The region a beam leaves a ship's field through. The source must be inside her visible bubble (a pad aboard
     * her, or a passenger standing in the band between her hull and the bubble's skin); a source outside the bubble
     * is outside her field by {@link ShieldBoundary}'s rule, and the beam leaves nothing.
     *
     * @param geometry the ship's active field, ship-local
     * @param frame the ship's frame at the evaluation tick
     * @param from where the beam starts, world space
     * @param to where it ends, world space
     * @return the region left through, empty when the beam does not leave the field
     */
    public static ShieldResult<Optional<ShieldRegion>> exit(ShieldFieldGeometry geometry, ShipFrame frame,
            WorldPoint from, WorldPoint to) {
        Objects.requireNonNull(geometry, "geometry");
        Objects.requireNonNull(frame, "frame");
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
        if (frame.isUnitScale() && !ShieldBubbleShape.around(geometry).contains(frame.toModel(from))) {
            return ShieldResult.of(Optional.empty());
        }
        return entry(geometry, frame, to, from);
    }

    /**
     * The region a beam enters an intervening ship's field through, when both its ends are outside that field's
     * bubble: the first point where the segment meets the bubble, classified as a weapon's entry would be.
     *
     * @param geometry the ship's active field, ship-local
     * @param frame the ship's frame at the evaluation tick
     * @param from where the beam starts, world space
     * @param to where it ends, world space
     * @return the region first crossed, empty when the beam misses the field or an end is inside it
     */
    public static ShieldResult<Optional<ShieldRegion>> passThrough(ShieldFieldGeometry geometry, ShipFrame frame,
            WorldPoint from, WorldPoint to) {
        Objects.requireNonNull(geometry, "geometry");
        Objects.requireNonNull(frame, "frame");
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
        if (!frame.isUnitScale()) {
            return ShieldBoundary.externalCrossing(geometry, frame, from, to).map(TransportPath::regionOf);
        }
        ShieldBubbleShape bubble = ShieldBubbleShape.around(geometry);
        ModelPoint localFrom = frame.toModel(from);
        ModelPoint localTo = frame.toModel(to);
        if (bubble.contains(localFrom) || bubble.contains(localTo)) {
            return ShieldResult.of(Optional.empty());
        }
        Optional<double[]> span = bubble.segmentSpan(localFrom, localTo);
        if (span.isEmpty()) {
            return ShieldResult.of(Optional.empty());
        }
        double t = span.orElseThrow()[0];
        if (!(t > 0.0) || t >= 1.0) {
            return ShieldResult.of(Optional.empty());
        }
        WorldPoint crossing = new WorldPoint(from.x() + (to.x() - from.x()) * t, from.y() + (to.y() - from.y()) * t,
                from.z() + (to.z() - from.z()) * t);
        return ShieldClassifier.classify(geometry, frame, crossing, Optional.of(to.minus(from)), Optional.empty())
                .map(classification -> Optional.of(classification.region()));
    }

    private static Optional<ShieldRegion> regionOf(Optional<ShieldClassification> crossing) {
        return crossing.map(ShieldClassification::region);
    }
}
