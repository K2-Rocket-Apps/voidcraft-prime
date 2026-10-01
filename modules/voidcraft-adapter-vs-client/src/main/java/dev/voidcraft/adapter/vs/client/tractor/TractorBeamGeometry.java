package dev.voidcraft.adapter.vs.client.tractor;

import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.tractor.TractorBeamSample;
import dev.voidcraft.model.tractor.TractorBeamStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.joml.Matrix4dc;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/**
 * Turns one authoritative tractor beam into the world-space quads a renderer draws (ADR-0073 D4),
 * using the two hulls' current transforms and nothing else.
 *
 * <p><b>Two ships, two transforms.</b> A beam leaves one hull and holds another, and each end is
 * published in its own hull's model space. So the emitter goes through the source's transform and
 * the latch point through the target's, each exactly once, and the beam between them is whatever
 * joins the two world points this frame. That is what keeps both ends welded to their hulls while
 * either ship turns, and it is the only place ship-local space meets world space in the feature.
 *
 * <p>Every returned coordinate is measured from a caller-supplied viewpoint in {@code double}
 * before a renderer casts to {@code float}, exactly as {@code ThrusterPlumeGeometry} does and for the
 * same reason: a beam a few hundred thousand blocks from the origin must not jitter.
 *
 * <p><b>What bounds the work.</b> At most {@link TractorBeamStyle#QUADS_PER_BEAM} quads a beam: two
 * crossed glow ribbons, a core ribbon, the mode chevron (none while holding), the emitter disc and
 * the grip halo. A beam whose nearer end is beyond {@link TractorBeamStyle#SINGLE_RIBBON_BEYOND_METRES}
 * is one ribbon and nothing else.
 *
 * <p><b>Accessibility is an input.</b> {@link Look} carries the viewer's reduced-motion,
 * reduced-flash and colour-safe choices as plain booleans, so this module needs no client type and
 * every choice is testable here.
 */
public final class TractorBeamGeometry {

    /** The world origin: pass this as the viewpoint to get absolute world coordinates. */
    public static final Vector3dc ORIGIN = new Vector3d(0.0, 0.0, 0.0);

    private static final Vector3dc WORLD_UP = new Vector3d(0.0, 1.0, 0.0);
    private static final Vector3dc WORLD_EAST = new Vector3d(1.0, 0.0, 0.0);
    private static final double DEGENERATE_EPSILON = 1.0e-9;

    /** How far along the beam the chevron's wings reach behind its tip, in half-sizes. */
    private static final double CHEVRON_DEPTH = 1.0;

    /** How far the chevron's notch is behind its tip, in half-sizes. */
    private static final double CHEVRON_NOTCH = 0.45;

    private TractorBeamGeometry() {
    }

    /**
     * The viewer's presentation choices, as the geometry needs them.
     *
     * @param motionReduced no travelling sweep, the chevron parked at the middle
     * @param flashReduced no near-break flicker
     * @param colorSafe the Okabe–Ito sky blue palette
     */
    public record Look(boolean motionReduced, boolean flashReduced, boolean colorSafe) {

        /** No accessibility option set. */
        public static final Look DEFAULT = new Look(false, false, false);
    }

    /** Which part of the beam a quad draws. */
    public enum Layer {
        /** A wide, faint ribbon; two of them, crossed, give the beam volume from any angle. */
        GLOW,
        /** The bright, narrow ribbon along the beam's axis. */
        CORE,
        /** The arrowhead that shows which way the held hull is being moved. */
        CHEVRON,
        /** The glow where the beam leaves its emitter. */
        EMITTER_DISC,
        /** The glow where the beam grips its target. */
        GRIP_HALO
    }

    /**
     * One quad, in viewpoint-relative world space, with a final ARGB colour at each corner.
     *
     * @param layer which part of the beam it draws
     * @param a the first corner
     * @param b the second corner
     * @param c the third corner
     * @param d the fourth corner
     * @param argbA the first corner's colour
     * @param argbB the second corner's colour
     * @param argbC the third corner's colour
     * @param argbD the fourth corner's colour
     */
    public record Quad(
            Layer layer, Vector3d a, Vector3d b, Vector3d c, Vector3d d, int argbA, int argbB, int argbC,
            int argbD) {

        public Quad {
            Objects.requireNonNull(layer, "layer");
            Objects.requireNonNull(a, "a");
            Objects.requireNonNull(b, "b");
            Objects.requireNonNull(c, "c");
            Objects.requireNonNull(d, "d");
        }
    }

    /**
     * The two ends of a beam in world space this frame.
     *
     * @param sourceToWorld the source hull's model-to-world transform
     * @param targetToWorld the held hull's model-to-world transform
     * @param sample the authoritative beam
     * @return {@code [emitter, latch point]}, absolute world coordinates
     */
    public static Vector3d[] worldEnds(Matrix4dc sourceToWorld, Matrix4dc targetToWorld, TractorBeamSample sample) {
        Objects.requireNonNull(sourceToWorld, "sourceToWorld");
        Objects.requireNonNull(targetToWorld, "targetToWorld");
        Objects.requireNonNull(sample, "sample");
        return new Vector3d[] {position(sourceToWorld, sample.emitter()), position(targetToWorld, sample.attachment())};
    }

    /**
     * The point on a beam nearest a listener, which is where its sounds are played: whoever is near
     * either hull, or under the beam between them, hears it from the beam itself.
     *
     * @param emitter the beam's world-space emitter end
     * @param latch the beam's world-space latch end
     * @param listener the listener's world position
     * @return the nearest point on the segment, in world space
     */
    public static Vector3d nearestPointOnBeam(Vector3dc emitter, Vector3dc latch, Vector3dc listener) {
        Objects.requireNonNull(emitter, "emitter");
        Objects.requireNonNull(latch, "latch");
        Objects.requireNonNull(listener, "listener");
        Vector3d axis = new Vector3d(latch).sub(emitter);
        double lengthSquared = axis.lengthSquared();
        if (lengthSquared < DEGENERATE_EPSILON) {
            return new Vector3d(emitter);
        }
        double along = new Vector3d(listener).sub(emitter).dot(axis) / lengthSquared;
        along = Math.max(0.0, Math.min(1.0, along));
        return new Vector3d(axis).mul(along).add(emitter);
    }

    /**
     * Builds every quad one beam contributes this frame.
     *
     * @param sourceToWorld the source hull's model-to-world transform for this frame
     * @param targetToWorld the held hull's model-to-world transform for this frame
     * @param sample the authoritative beam
     * @param intensity how much of it the client store says is left, in {@code (0, 1]}
     * @param seconds a free-running presentation clock
     * @param look the viewer's presentation choices
     * @param viewpoint the world point every returned coordinate is measured from; the discs face it
     * @return at most {@link TractorBeamStyle#QUADS_PER_BEAM} quads, relative to {@code viewpoint};
     *     empty for a beam too short to draw or a transform that collapses it
     */
    public static List<Quad> build(
            Matrix4dc sourceToWorld,
            Matrix4dc targetToWorld,
            TractorBeamSample sample,
            double intensity,
            double seconds,
            Look look,
            Vector3dc viewpoint) {
        Objects.requireNonNull(look, "look");
        Objects.requireNonNull(viewpoint, "viewpoint");
        if (!Double.isFinite(intensity) || intensity <= 0.0) {
            return List.of();
        }
        double shown = Math.min(1.0, intensity);
        Vector3d[] ends = worldEnds(sourceToWorld, targetToWorld, sample);
        Vector3d emitter = ends[0].sub(viewpoint);
        Vector3d latch = ends[1].sub(viewpoint);
        Vector3d axis = new Vector3d(latch).sub(emitter);
        double length = axis.length();
        if (!Double.isFinite(length) || length <= 2.0 * TractorBeamStyle.SURFACE_OFFSET_METRES + DEGENERATE_EPSILON) {
            // The standoff keeps a held hull well clear of its emitter; a beam this short is a
            // transform caught mid-load, and one frame of nothing beats a degenerate quad.
            return List.of();
        }
        axis.div(length);
        // Both ends are published as cell centres, inside opaque blocks the depth test hides them
        // behind, so the beam starts and stops half a block out, as a thruster plume leaves its nozzle.
        Vector3d start = new Vector3d(axis).mul(TractorBeamStyle.SURFACE_OFFSET_METRES).add(emitter);
        Vector3d end = new Vector3d(axis).mul(-TractorBeamStyle.SURFACE_OFFSET_METRES).add(latch);
        Vector3d right = unitPerpendicular(axis, new Vector3d(start).add(end).mul(0.5));
        double strain = TractorBeamStyle.strainIntensity(sample.strainBand(), seconds, look.flashReduced());
        double atEmitter = shown * strain
                * TractorBeamStyle.brightnessAlong(sample.mode(), 0.0, seconds, look.motionReduced());
        double atLatch = shown * strain
                * TractorBeamStyle.brightnessAlong(sample.mode(), 1.0, seconds, look.motionReduced());
        int core = TractorBeamStyle.coreArgb(look.colorSafe());
        int glow = TractorBeamStyle.glowArgb(look.colorSafe());

        double nearest = Math.min(start.length(), end.length());
        if (nearest > TractorBeamStyle.SINGLE_RIBBON_BEYOND_METRES) {
            return List.of(ribbon(Layer.CORE, start, end, right, TractorBeamStyle.GLOW_HALF_WIDTH_METRES,
                    scaled(core, atEmitter), scaled(core, atLatch)));
        }

        List<Quad> quads = new ArrayList<>(TractorBeamStyle.QUADS_PER_BEAM);
        Vector3d across = new Vector3d(axis).cross(right).normalize();
        quads.add(ribbon(Layer.GLOW, start, end, right, TractorBeamStyle.GLOW_HALF_WIDTH_METRES,
                scaled(glow, atEmitter), scaled(glow, atLatch)));
        quads.add(ribbon(Layer.GLOW, start, end, across, TractorBeamStyle.GLOW_HALF_WIDTH_METRES,
                scaled(glow, atEmitter), scaled(glow, atLatch)));
        quads.add(ribbon(Layer.CORE, start, end, right, TractorBeamStyle.CORE_HALF_WIDTH_METRES,
                scaled(core, atEmitter), scaled(core, atLatch)));
        int direction = TractorBeamStyle.chevronDirection(sample.mode());
        if (direction != 0) {
            double along = TractorBeamStyle.chevronAlong(sample.mode(), seconds, look.motionReduced());
            Vector3d centre = new Vector3d(end).sub(start).mul(along).add(start);
            Vector3d pointing = new Vector3d(axis).mul(direction);
            double brightness = shown * strain;
            quads.add(chevron(TractorBeamStyle.chevronShape(sample.mode()), centre, pointing, right,
                    scaled(core, brightness)));
        }
        quads.add(billboard(Layer.EMITTER_DISC, start, TractorBeamStyle.EMITTER_DISC_RADIUS_METRES,
                scaled(glow, atEmitter)));
        quads.add(billboard(Layer.GRIP_HALO, end, TractorBeamStyle.GRIP_HALO_RADIUS_METRES,
                scaled(glow, atLatch)));
        return List.copyOf(quads);
    }

    /** A ribbon from {@code start} to {@code end}, widened along {@code side}, its colour set per end. */
    private static Quad ribbon(
            Layer layer, Vector3dc start, Vector3dc end, Vector3dc side, double halfWidth, int atStart,
            int atEnd) {
        Vector3d offset = new Vector3d(side).mul(halfWidth);
        return new Quad(
                layer,
                new Vector3d(start).add(offset),
                new Vector3d(end).add(offset),
                new Vector3d(end).sub(offset),
                new Vector3d(start).sub(offset),
                atStart,
                atEnd,
                atEnd,
                atStart);
    }

    /**
     * The marker that travels the beam, one quad in the shape its mode is told apart by (ADR-0081): an
     * arrowhead for a reel, a bar across the beam for a tow, a diamond for a dock.
     */
    private static Quad chevron(TractorBeamStyle.ChevronShape shape, Vector3dc centre, Vector3dc pointing,
            Vector3dc side, int argb) {
        double half = TractorBeamStyle.CHEVRON_HALF_SIZE_METRES;
        return switch (shape) {
            case BAR -> {
                // A tow bar: wide across the beam, a fifth as deep along it.
                Vector3d along = new Vector3d(pointing).mul(half * 0.2);
                Vector3d wing = new Vector3d(side).mul(half);
                yield new Quad(Layer.CHEVRON,
                        new Vector3d(centre).add(along).add(wing),
                        new Vector3d(centre).sub(along).add(wing),
                        new Vector3d(centre).sub(along).sub(wing),
                        new Vector3d(centre).add(along).sub(wing),
                        argb, argb, argb, argb);
            }
            case DIAMOND -> {
                Vector3d tip = new Vector3d(pointing).mul(half * 0.5).add(centre);
                Vector3d back = new Vector3d(pointing).mul(-half * 0.5).add(centre);
                Vector3d wing = new Vector3d(side).mul(half * 0.6);
                yield new Quad(Layer.CHEVRON, tip, new Vector3d(centre).add(wing), back,
                        new Vector3d(centre).sub(wing), argb, argb, argb, argb);
            }
            case ARROW, NONE -> arrowhead(centre, pointing, side, argb);
        };
    }

    /**
     * An arrowhead: tip, one wing, the notch, the other wing. Drawn as two triangles split on the
     * tip-to-notch diagonal, which is what makes a four-cornered quad a chevron rather than a diamond.
     */
    private static Quad arrowhead(Vector3dc centre, Vector3dc pointing, Vector3dc side, int argb) {
        double half = TractorBeamStyle.CHEVRON_HALF_SIZE_METRES;
        Vector3d tip = new Vector3d(pointing).mul(half * 0.5).add(centre);
        Vector3d back = new Vector3d(pointing).mul(-half * CHEVRON_DEPTH).add(tip);
        Vector3d notch = new Vector3d(pointing).mul(-half * CHEVRON_NOTCH).add(tip);
        Vector3d wing = new Vector3d(side).mul(half);
        return new Quad(
                Layer.CHEVRON,
                tip,
                new Vector3d(back).add(wing),
                notch,
                new Vector3d(back).sub(wing),
                argb,
                argb,
                argb,
                argb);
    }

    /** A square facing the viewpoint, which is the origin of the relative space it is built in. */
    private static Quad billboard(Layer layer, Vector3dc centre, double halfSize, int argb) {
        Vector3d toViewer = new Vector3d(centre).negate();
        Vector3d right;
        Vector3d up;
        if (toViewer.lengthSquared() < DEGENERATE_EPSILON) {
            right = new Vector3d(WORLD_EAST).mul(halfSize);
            up = new Vector3d(WORLD_UP).mul(halfSize);
        } else {
            Vector3d normal = toViewer.normalize();
            Vector3d side = new Vector3d(normal).cross(WORLD_UP);
            if (side.lengthSquared() < DEGENERATE_EPSILON) {
                side = new Vector3d(normal).cross(WORLD_EAST);
            }
            side.normalize();
            right = new Vector3d(side).mul(halfSize);
            up = new Vector3d(side).cross(normal).normalize().mul(halfSize);
        }
        return new Quad(
                layer,
                new Vector3d(centre).add(right).add(up),
                new Vector3d(centre).sub(right).add(up),
                new Vector3d(centre).sub(right).sub(up),
                new Vector3d(centre).add(right).sub(up),
                argb,
                argb,
                argb,
                argb);
    }

    /**
     * An ARGB colour with its alpha scaled, clamped to a byte. The hue is untouched: brightness in an
     * additive pass is alpha.
     */
    static int scaled(int argb, double factor) {
        double alpha = ((argb >>> 24) & 0xFF) * (Double.isFinite(factor) ? Math.max(0.0, factor) : 0.0);
        int byteAlpha = (int) Math.round(Math.min(255.0, alpha));
        return (byteAlpha << 24) | (argb & 0x00FFFFFF);
    }

    private static Vector3d position(Matrix4dc toWorld, ModelPoint point) {
        return toWorld.transformPosition(new Vector3d(point.x(), point.y(), point.z()));
    }

    /**
     * The unit vector a ribbon is widened along: perpendicular to the beam and to the line of sight,
     * so the beam shows its width from every angle but straight down its length. That case falls back
     * to a fixed world basis so the quad is never degenerate.
     */
    private static Vector3d unitPerpendicular(Vector3dc axis, Vector3dc viewpointRelative) {
        Vector3d toViewer = new Vector3d(viewpointRelative).negate();
        Vector3d candidate = new Vector3d(axis).cross(toViewer);
        if (candidate.lengthSquared() < DEGENERATE_EPSILON) {
            candidate = new Vector3d(axis).cross(WORLD_UP);
        }
        if (candidate.lengthSquared() < DEGENERATE_EPSILON) {
            candidate = new Vector3d(axis).cross(WORLD_EAST);
        }
        return candidate.normalize();
    }
}
