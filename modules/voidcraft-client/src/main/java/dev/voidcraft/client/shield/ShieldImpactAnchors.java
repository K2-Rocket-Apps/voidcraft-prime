package dev.voidcraft.client.shield;

import dev.voidcraft.model.shield.ShieldColour;
import dev.voidcraft.model.shield.ShieldFeedbackTuning;
import dev.voidcraft.model.shield.ShieldImpactSeverity;
import dev.voidcraft.model.shield.ShieldImpactSurface;
import dev.voidcraft.model.shield.ShieldPresentationTransition;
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

    /**
     * The largest ripple radius this client will accept from any server: the shipped tuning's own
     * absolute ceiling. A server may tune a <i>smaller</i> cap and this client honours it; it may
     * not tune a larger one and have this client draw it.
     */
    private static final double MAX_TRUSTED_CAP_METRES =
            ShieldFeedbackTuning.defaults().maxRippleRadiusMetres();

    /**
     * The largest shield-field face half-extent this client will accept. Far above any plausible
     * ship — a 4 km face — and finite, which is the point: it turns "trust the wire" into "trust
     * the wire inside a bound".
     */
    private static final double MAX_TRUSTED_FACE_HALF_EXTENT_METRES = 2_048.0;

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
        if (!Double.isFinite(localX) || !Double.isFinite(localY) || !Double.isFinite(localZ)
                || !Double.isFinite(rippleRadiusCapMetres) || !Double.isFinite(halfExtentU)
                || !Double.isFinite(halfExtentV)) {
            return Optional.empty();
        }
        // ShieldSurfaceAnchor's own invariant is relative — cap < min(halfU, halfV) — which an
        // infinite or absurd half-extent satisfies trivially. A receiver must not let a value it
        // did not compute decide how large a "localized" effect may be, so the absolute ceiling
        // the sender was bound by is re-applied here rather than assumed.
        if (rippleRadiusCapMetres > MAX_TRUSTED_CAP_METRES
                || halfExtentU > MAX_TRUSTED_FACE_HALF_EXTENT_METRES
                || halfExtentV > MAX_TRUSTED_FACE_HALF_EXTENT_METRES) {
            return Optional.empty();
        }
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

    /**
     * The bubble colour a received id names (ADR-0060 D13).
     *
     * <p>Unlike a region or a severity, an id this client does not know does not drop the event: the
     * impact is still real and still where the server said, and only its colour is unknown, so it is
     * drawn in the default colour rather than not at all.
     *
     * @param wireId the colour's wire id
     * @return the colour, or {@link ShieldColour#DEFAULT} when this client has no such colour
     */
    public static ShieldColour colour(int wireId) {
        return ShieldColour.fromWire(wireId).orElse(ShieldColour.DEFAULT);
    }

    /**
     * The presentation transition an ordinal names.
     *
     * @param ordinal the ordinal
     * @return the transition, empty when this client has no such constant
     */
    public static Optional<ShieldPresentationTransition> transition(int ordinal) {
        ShieldPresentationTransition[] values = ShieldPresentationTransition.values();
        return ordinal < 0 || ordinal >= values.length
                ? Optional.empty()
                : Optional.of(values[ordinal]);
    }
}
