package dev.voidcraft.client.shield;

import dev.voidcraft.model.shield.ShieldImpactSeverity;
import dev.voidcraft.model.shield.ShieldImpactSurface;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.shield.ShieldSurfaceAnchor;
import dev.voidcraft.model.space.ModelPoint;
import java.util.Optional;

/**
 * Rebuilds a server-committed impact anchor from the loose values a transport hands over, refusing
 * anything it cannot rebuild exactly.
 *
 * <p>Kept here — engine-agnostic and testable — rather than inside a Fabric packet handler,
 * because the interesting part is the refusal, not the decode. Region and severity travel as
 * ordinals, so a payload from a newer server naming a constant this client does not have must
 * produce "draw nothing" and never an exception escaping a network callback. That is a rule worth
 * a test, and a test worth running without a game.
 *
 * <p>The face basis is <b>recomputed</b> from the region rather than transmitted: it is a pure
 * function of the region in {@link ShieldImpactSurface}, identical on both sides, so sending it
 * would be bytes spent on a value that can be derived — and a second copy that could disagree.
 */
public final class ShieldImpactAnchors {

    private ShieldImpactAnchors() {
    }

    /**
     * Rebuilds the anchor the server computed.
     *
     * @param regionOrdinal the struck region's ordinal
     * @param localX the anchor's model-space x
     * @param localY the anchor's model-space y
     * @param localZ the anchor's model-space z
     * @param rippleRadiusCapMetres the presentation radius cap for that face
     * @param halfExtentU half the face's size along its first tangent
     * @param halfExtentV half the face's size along its second tangent
     * @return the anchor, empty when the values do not describe one this client can draw
     */
    public static Optional<ShieldSurfaceAnchor> rebuild(
            int regionOrdinal,
            double localX,
            double localY,
            double localZ,
            double rippleRadiusCapMetres,
            double halfExtentU,
            double halfExtentV) {
        Optional<ShieldRegion> region = region(regionOrdinal);
        if (region.isEmpty()) {
            return Optional.empty();
        }
        ShieldRegion face = region.get();
        try {
            return Optional.of(new ShieldSurfaceAnchor(
                    face,
                    new ModelPoint(localX, localY, localZ),
                    face.outwardAxis(),
                    ShieldImpactSurface.tangentU(face),
                    ShieldImpactSurface.tangentV(face),
                    halfExtentU,
                    halfExtentV,
                    rippleRadiusCapMetres));
        } catch (IllegalArgumentException malformed) {
            return Optional.empty();
        }
    }

    /**
     * The region an ordinal names.
     *
     * @param ordinal the ordinal
     * @return the region, empty when this client has no such constant
     */
    public static Optional<ShieldRegion> region(int ordinal) {
        ShieldRegion[] values = ShieldRegion.values();
        return ordinal < 0 || ordinal >= values.length
                ? Optional.empty()
                : Optional.of(values[ordinal]);
    }

    /**
     * The severity an ordinal names.
     *
     * @param ordinal the ordinal
     * @return the severity, empty when this client has no such constant
     */
    public static Optional<ShieldImpactSeverity> severity(int ordinal) {
        ShieldImpactSeverity[] values = ShieldImpactSeverity.values();
        return ordinal < 0 || ordinal >= values.length
                ? Optional.empty()
                : Optional.of(values[ordinal]);
    }
}
