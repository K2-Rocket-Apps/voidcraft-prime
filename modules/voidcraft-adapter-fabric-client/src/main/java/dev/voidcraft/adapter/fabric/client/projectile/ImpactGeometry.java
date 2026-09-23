package dev.voidcraft.adapter.fabric.client.projectile;

import dev.voidcraft.model.projectile.ImpactDetail;
import dev.voidcraft.model.projectile.ImpactEffectStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/**
 * Turns one impact sequence's committed anchor into the billboards Issue #155's layered
 * presentation draws — and nothing else.
 *
 * <p>The billboard itself is built exactly the way {@code TorpedoTrailGeometry.buildLaunchFlash}
 * and {@code ProjectileBodyGeometry}'s engine glow are: a camera-facing square whose viewpoint-
 * relative centre already <em>is</em> the line of sight to it, so no camera type is needed to face
 * one, with the same degenerate-direction fallback in the same order. It returns {@code
 * TorpedoTrailGeometry.Billboard} rather than a second, identical record, since both classes live
 * in this package and a billboard is exactly the same shape wherever it is built.
 */
public final class ImpactGeometry {

    private static final Vector3dc WORLD_UP = new Vector3d(0.0, 1.0, 0.0);
    private static final Vector3dc WORLD_EAST = new Vector3d(1.0, 0.0, 0.0);
    private static final double DEGENERATE_EPSILON = 1.0e-9;

    private ImpactGeometry() {
    }

    /**
     * A square, camera-facing billboard centred on a point.
     *
     * @param viewpointRelativeCentre the billboard's centre, already measured from the viewpoint
     * @param halfSizeMetres half the square's edge, in metres; zero or negative builds a degenerate
     *     (invisible) quad rather than throwing, since a layer whose progress has decayed a radius
     *     to zero should draw nothing, not fail
     * @return the billboard, relative to the viewpoint, or empty when it is past {@link
     *     ImpactEffectStyle#MAX_DRAW_RANGE_METRES} or at a coordinate that cannot be drawn
     */
    public static Optional<TorpedoTrailGeometry.Billboard> buildBillboard(
            Vector3dc viewpointRelativeCentre, double halfSizeMetres) {
        Objects.requireNonNull(viewpointRelativeCentre, "viewpointRelativeCentre");
        if (!drawable(viewpointRelativeCentre)) {
            return Optional.empty();
        }
        double safeHalfSize = Math.max(0.0, halfSizeMetres);
        Vector3d toViewer = new Vector3d(viewpointRelativeCentre).negate();
        Vector3d right;
        Vector3d up;
        if (toViewer.lengthSquared() < DEGENERATE_EPSILON) {
            right = new Vector3d(WORLD_EAST);
            up = new Vector3d(WORLD_UP);
        } else {
            Vector3d normal = toViewer.normalize();
            right = new Vector3d(normal).cross(WORLD_UP);
            if (right.lengthSquared() < DEGENERATE_EPSILON) {
                right = new Vector3d(normal).cross(WORLD_EAST);
            }
            right.normalize();
            up = new Vector3d(right).cross(normal).normalize();
        }
        right.mul(safeHalfSize);
        up.mul(safeHalfSize);
        return Optional.of(new TorpedoTrailGeometry.Billboard(new Vector3d(viewpointRelativeCentre), right, up));
    }

    /**
     * Deterministic unit offset directions for one sequence's spark/debris burst, seeded by the
     * round's own visual id so the same round always scatters the same way. That makes the burst
     * reproducible for tests and, unlike a caller-seeded {@code java.util.Random}, requires nothing
     * to be stored between frames: a caller can regenerate this exact list every frame at no cost
     * beyond {@link ImpactEffectStyle#SPARK_COUNT} cheap integer steps.
     *
     * @param projectileVisualId the round whose terminal event created the sequence
     * @param count how many directions to generate, non-negative
     * @return {@code count} unit vectors, roughly spread across the sphere
     */
    public static List<Vector3dc> sparkDirections(long projectileVisualId, int count) {
        if (count < 0) {
            throw new IllegalArgumentException("count must not be negative, got " + count);
        }
        List<Vector3dc> out = new ArrayList<>(count);
        long state = projectileVisualId ^ 0x9E3779B97F4A7C15L;
        if (state == 0L) {
            // xorshift64* is fixed at the all-zero state; a round id that happens to cancel the
            // salt exactly would otherwise generate the same direction forever.
            state = 1L;
        }
        for (int i = 0; i < count; i++) {
            state = nextState(state);
            double theta = unitFraction(state) * Math.PI * 2.0;
            state = nextState(state);
            double z = unitFraction(state) * 2.0 - 1.0;
            double planarRadius = Math.sqrt(Math.max(0.0, 1.0 - z * z));
            out.add(new Vector3d(planarRadius * Math.cos(theta), z, planarRadius * Math.sin(theta)));
        }
        return List.copyOf(out);
    }

    /**
     * A finite coordinate is not the same as a drawable one: a wire value of {@code 1e39} survives
     * every check on the way in and becomes {@code Infinity} the moment a renderer casts it to
     * {@code float}. Mirrors {@code TorpedoTrailGeometry.drawable} exactly, against this feature's
     * own range constants.
     */
    private static boolean drawable(Vector3dc relativeToViewer) {
        double range = relativeToViewer.length();
        return Double.isFinite(range)
                && range <= ImpactEffectStyle.MAX_DRAW_RANGE_METRES
                && range <= ImpactDetail.MAX_DRAWABLE_RANGE_METRES;
    }

    /** One xorshift64* step: deterministic and dependency-free, which is all a scatter direction needs. */
    private static long nextState(long state) {
        state ^= state >>> 12;
        state ^= state << 25;
        state ^= state >>> 27;
        return state;
    }

    /** The top 53 bits of a generator state as a value in {@code [0, 1)}. */
    private static double unitFraction(long state) {
        return ((state >>> 11) & ((1L << 53) - 1)) / (double) (1L << 53);
    }
}
