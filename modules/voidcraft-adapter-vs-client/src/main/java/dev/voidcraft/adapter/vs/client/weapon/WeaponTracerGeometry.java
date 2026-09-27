package dev.voidcraft.adapter.vs.client.weapon;

import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.weapon.WeaponBeamDetail;
import dev.voidcraft.model.weapon.WeaponTracerStyle;
import java.util.List;
import java.util.Objects;
import org.joml.Matrix4dc;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/**
 * Turns one ship-local beam shot into the world-space geometry a renderer draws, using the ship's
 * current transform and nothing else.
 *
 * <p>Mirrors {@code ShieldBubbleGeometry}'s coordinate-space discipline: a <b>point</b> goes
 * through {@link Matrix4dc#transformPosition}, a <b>direction</b> goes through
 * {@link Matrix4dc#transformDirection}, and every returned coordinate is measured relative to a
 * caller-supplied viewpoint in {@code double} before a renderer casts to {@code float}, so a tracer
 * on a ship a few hundred thousand blocks from the origin stays welded to the hull instead of
 * jittering as the camera moves. Everything fed in here is a point — the mount's firing position
 * and the ray's terminus — and the only direction the class needs, the beam's own, is the
 * difference of two already-transformed positions, which carries the ship's rotation for free and
 * cannot pick up its translation.
 *
 * <p>This is the whole coordinate-space boundary of the weapon effect, and Issue #149 deliberately
 * kept it that way: the layered discharge is built <i>here</i>, by
 * {@link #buildLayered(Matrix4dc, ModelPoint, ModelPoint, WeaponTracerStyle, Vector3dc)}, rather
 * than in a second geometry class, so there stays exactly one tested pure function between
 * ship-local space and the vertex buffer. Nothing downstream of it may rotate anything again.
 *
 * <p>Every quad here faces the viewer. A <i>flash</i> is a square billboard square to the line of
 * sight to its centre; a <i>ribbon</i> cannot pivot about the beam it is drawn on, so it is widened
 * along the one direction that is perpendicular to both the beam and that line of sight, which is
 * the closest a ribbon gets to face-on and is enough to stop it collapsing. Neither needs a camera
 * type: the caller already passes the viewpoint every coordinate is measured from, so a
 * viewpoint-relative point is itself the line of sight to it. The degenerate cases — a beam fired
 * straight at the viewer, and one aligned with world-up — fall back to a fixed basis rather than
 * to a zero-length cross.
 */
public final class WeaponTracerGeometry {

    /** The world origin: pass this as the viewpoint to get absolute world coordinates. */
    public static final Vector3dc ORIGIN = new Vector3d(0.0, 0.0, 0.0);

    private static final Vector3dc WORLD_UP = new Vector3d(0.0, 1.0, 0.0);
    private static final Vector3dc WORLD_EAST = new Vector3d(1.0, 0.0, 0.0);
    private static final double DEGENERATE_EPSILON = 1.0e-9;

    private WeaponTracerGeometry() {
    }

    /**
     * Builds the whole layered discharge for one tracer: an outer glow, the hot core inside it, the
     * single ribbon the far-field fallback draws, and a camera-facing flash at each end.
     *
     * <p>All three ribbons share one centreline and one perpendicular — computed once and scaled,
     * not built three times — so the core cannot drift out of the glow it is meant to sit inside at
     * any transform.
     *
     * <p>Equivalent to {@link #buildLayered(Matrix4dc, ModelPoint, ModelPoint, WeaponTracerStyle,
     * Vector3dc, ScreenSpaceFloor)} with a {@code null} floor: the far-field ribbon is exactly
     * {@link WeaponTracerStyle#distantHalfWidthMetres()}, unwidened. Kept as its own overload so
     * every caller with no camera in hand — every test in this class among them — is not made to
     * invent one.
     *
     * @param shipToWorld the ship's model-to-world transform for this frame
     * @param originModel the mount's ship-local firing point
     * @param endpointModel the shot's ship-local terminus, hit or max-range miss
     * @param style the firing kind's presentation constants
     * @param viewpoint the world point every returned coordinate is measured from; for a renderer
     *     this is the camera, and the flashes face it
     * @return the layered discharge, relative to {@code viewpoint}
     */
    public static Layered buildLayered(
            Matrix4dc shipToWorld, ModelPoint originModel, ModelPoint endpointModel,
            WeaponTracerStyle style, Vector3dc viewpoint) {
        return buildLayered(shipToWorld, originModel, endpointModel, style, viewpoint, null);
    }

    /**
     * Builds the whole layered discharge for one tracer, holding the far-field ribbon to a minimum
     * apparent width on screen when {@code screenSpaceFloor} is given.
     *
     * <p>Issue #149's far-field fallback conserved the pre-layering colour and width, and Issue
     * #187's evidence showed why width alone does not stay legible: at 120m a turret's 12cm
     * fallback subtends about one pixel ({@code verification/issue-149-beam-vfx/09-both-at-120m.png}),
     * which keeps the colour honest but not visible. {@code screenSpaceFloor}, when not {@code
     * null}, widens the far-field ribbon with range so it never thins below a floor measured in
     * pixels rather than metres — see {@link ScreenSpaceFloor} for why that conserves fill rather
     * than spending more of it.
     *
     * @param shipToWorld the ship's model-to-world transform for this frame
     * @param originModel the mount's ship-local firing point
     * @param endpointModel the shot's ship-local terminus, hit or max-range miss
     * @param style the firing kind's presentation constants
     * @param viewpoint the world point every returned coordinate is measured from; for a renderer
     *     this is the camera, and the flashes face it
     * @param screenSpaceFloor the camera parameters to widen the far-field ribbon by, or {@code
     *     null} to draw it at exactly {@link WeaponTracerStyle#distantHalfWidthMetres()}
     * @return the layered discharge, relative to {@code viewpoint}
     */
    public static Layered buildLayered(
            Matrix4dc shipToWorld, ModelPoint originModel, ModelPoint endpointModel,
            WeaponTracerStyle style, Vector3dc viewpoint, ScreenSpaceFloor screenSpaceFloor) {
        Objects.requireNonNull(shipToWorld, "shipToWorld");
        Objects.requireNonNull(originModel, "originModel");
        Objects.requireNonNull(endpointModel, "endpointModel");
        Objects.requireNonNull(style, "style");
        Objects.requireNonNull(viewpoint, "viewpoint");
        Vector3d origin = position(shipToWorld, originModel).sub(viewpoint);
        Vector3d endpoint = position(shipToWorld, endpointModel).sub(viewpoint);
        Vector3d unitRight = unitPerpendicular(origin, endpoint);
        // ADR-0067: the near-field layers hold a pixel floor too. A turret's glow is about a metre
        // across, which at 90 m through a 512-by-288 viewscreen is a texel and a half: a beam a
        // gunner cannot see is not a beam. The floor widens only what would otherwise vanish, and is
        // read from whichever target and projection this frame is drawn into.
        double far = Math.max(origin.length(), endpoint.length());
        Tracer core = ribbonAt(origin, endpoint, unitRight,
                floored(style.coreHalfWidthMetres(), far, screenSpaceFloor,
                        WeaponTracerStyle.MIN_CORE_HALF_WIDTH_PIXELS));
        double glowHalfWidth = floored(style.glowHalfWidthMetres(), far, screenSpaceFloor,
                WeaponTracerStyle.MIN_GLOW_HALF_WIDTH_PIXELS);
        Tracer glow = ribbonAt(origin, endpoint, unitRight, glowHalfWidth);
        Tracer halo = ribbonAt(origin, endpoint, unitRight,
                Math.max(style.haloHalfWidthMetres(), glowHalfWidth));
        Tracer distant = ribbonAt(
                origin, endpoint, unitRight,
                distantHalfWidthMetres(style, origin, endpoint, screenSpaceFloor));
        Billboard muzzle = billboard(origin, floored(style.muzzleFlashHalfSizeMetres(), origin.length(),
                screenSpaceFloor, WeaponTracerStyle.MIN_FLASH_HALF_SIZE_PIXELS));
        Billboard impact = billboard(endpoint, floored(style.impactFlashHalfSizeMetres(), endpoint.length(),
                screenSpaceFloor, WeaponTracerStyle.MIN_FLASH_HALF_SIZE_PIXELS));
        return new Layered(core, glow, halo, distant, muzzle, impact);
    }

    /**
     * A layer's natural half width, raised to hold a pixel floor at a range when a floor is given.
     *
     * @param natural the style's own half width, metres
     * @param distance how far away the layer is drawn, metres
     * @param screenSpaceFloor this frame's projection, or null for no floor
     * @param minPixels the floor, in pixels
     * @return the half width to draw, metres
     */
    static double floored(double natural, double distance, ScreenSpaceFloor screenSpaceFloor, double minPixels) {
        if (screenSpaceFloor == null) {
            return natural;
        }
        return Math.max(natural, screenSpaceFloor.minHalfWidthMetres(distance) * minPixels
                / screenSpaceFloor.minHalfWidthPixels());
    }

    /**
     * The far-field ribbon's half width for one discharge: the style's own pre-layering width,
     * widened to a screen-space floor when one is given.
     *
     * <p>Widened by whichever end is <i>farther</i> from the viewpoint, not the nearer end the
     * level-of-detail decision uses: a ribbon has one width along its whole length, so the floor
     * has to hold at the end hardest to see, or the far tip would still thin out below it.
     */
    private static double distantHalfWidthMetres(
            WeaponTracerStyle style, Vector3dc origin, Vector3dc endpoint,
            ScreenSpaceFloor screenSpaceFloor) {
        double natural = style.distantHalfWidthMetres();
        if (screenSpaceFloor == null) {
            return natural;
        }
        double distance = Math.max(origin.length(), endpoint.length());
        return Math.max(natural, screenSpaceFloor.minHalfWidthMetres(distance));
    }

    private static Tracer ribbonAt(
            Vector3dc origin, Vector3dc endpoint, Vector3dc unitRight, double halfWidthMetres) {
        return new Tracer(
                new Vector3d(origin),
                new Vector3d(endpoint),
                new Vector3d(unitRight).mul(halfWidthMetres));
    }

    private static Vector3d position(Matrix4dc shipToWorld, ModelPoint point) {
        return shipToWorld.transformPosition(new Vector3d(point.x(), point.y(), point.z()));
    }

    /**
     * The unit perpendicular the ribbon is widened along: across the beam <i>and</i> across the
     * line of sight to it, so the quad presents its face to the viewer wherever they stand.
     *
     * <p>{@code origin} and {@code endpoint} are already measured from the viewpoint, so their
     * midpoint <i>is</i> the line of sight to the beam and no camera type is needed to face one —
     * the same trick {@link #billboard} uses.
     *
     * <p>The first cut crossed against world-up instead, which put every ribbon in a horizontal
     * plane. Screenshots of a real client are what showed the cost: a viewer level with a
     * horizontal beam saw the quad edge-on, where 18cm of turret glow projects to well under a
     * pixel and the whole discharge thins to a stipple. A beam that is invisible from one quarter
     * does not satisfy "visible against both empty space and a lit hull", and at the level-of-detail
     * ranges, where the single far-field ribbon is all there is, it is the difference between a
     * readable shot and nothing at all.
     *
     * <p>Two fallbacks, in order, and neither can be reached with anything finite in hand: a beam
     * fired straight down the line of sight has a degenerate camera-facing cross and keeps the old
     * world-up basis; a beam that is also aligned with world-up takes world-east.
     */
    private static Vector3d unitPerpendicular(Vector3dc origin, Vector3dc endpoint) {
        Vector3d beam = new Vector3d(endpoint).sub(origin);
        if (beam.lengthSquared() < DEGENERATE_EPSILON) {
            // A zero-length shot (a hit at the mount's own cell) has no direction to be
            // perpendicular to; drawing something narrow and fixed beats refusing to draw at all.
            return new Vector3d(WORLD_EAST);
        }
        Vector3d beamDir = beam.normalize();
        Vector3d lineOfSight = new Vector3d(origin).add(endpoint).mul(0.5);
        if (lineOfSight.lengthSquared() >= DEGENERATE_EPSILON) {
            Vector3d facing = new Vector3d(beamDir).cross(lineOfSight.normalize());
            if (facing.lengthSquared() >= DEGENERATE_EPSILON) {
                return facing.normalize();
            }
        }
        Vector3d candidate = new Vector3d(beamDir).cross(WORLD_UP);
        if (candidate.lengthSquared() < DEGENERATE_EPSILON) {
            candidate = new Vector3d(beamDir).cross(WORLD_EAST);
        }
        return candidate.normalize();
    }

    /**
     * A square billboard at a viewpoint-relative centre, square to the line of sight to it.
     *
     * <p>{@code centre} is already measured from the viewpoint, so it <i>is</i> the vector from the
     * viewer to the flash and no camera type is needed to face one. A flash that lands exactly on
     * the viewpoint has no line of sight to be square to and falls back to a fixed world basis,
     * which keeps the quad non-degenerate in the one frame that can happen.
     */
    private static Billboard billboard(Vector3dc centre, double halfSizeMetres) {
        Vector3d toViewer = new Vector3d(centre).negate();
        if (toViewer.lengthSquared() < DEGENERATE_EPSILON) {
            return new Billboard(
                    new Vector3d(centre),
                    new Vector3d(WORLD_EAST).mul(halfSizeMetres),
                    new Vector3d(WORLD_UP).mul(halfSizeMetres));
        }
        Vector3d normal = toViewer.normalize();
        Vector3d right = new Vector3d(normal).cross(WORLD_UP);
        if (right.lengthSquared() < DEGENERATE_EPSILON) {
            right = new Vector3d(normal).cross(WORLD_EAST);
        }
        right.normalize();
        Vector3d up = new Vector3d(right).cross(normal).normalize();
        return new Billboard(
                new Vector3d(centre), right.mul(halfSizeMetres), up.mul(halfSizeMetres));
    }

    /**
     * Which layer of the discharge a quad belongs to, and therefore how it is coloured and on which
     * clock it fades.
     *
     * <p>The mapping lives here, beside the geometry, rather than in the renderer: a colour table
     * inside a GL pass is a table no test can read, and this one carries a decision worth pinning —
     * that the far-field ribbon keeps the firing kind's own colour instead of the core's white.
     * Each answer is read straight out of {@link WeaponTracerStyle}; nothing is invented here.
     */
    public enum Layer {
        /**
         * The widest, faintest layer: a bloom of the kind's colour either side of the glow, drawn
         * feathered so it has no edge. What makes a beam read as light rather than as a line.
         */
        HALO,
        /**
         * The wide, dim, coloured outer ribbon, drawn feathered from its centreline to nothing at its
         * edge. Emitted after the halo only so a reader meets the layers in the order they are
         * conceived; the renderer's additive blend is order-independent, so nothing depends on it.
         */
        GLOW,
        /**
         * The bright, near-white inner ribbon, drawn only at {@link WeaponBeamDetail#FULL}. A 6cm
         * filament at 48m is about one pixel, which is why it is not what distance degrades to.
         */
        CORE,
        /**
         * The single ribbon {@link WeaponBeamDetail#CORE_ONLY} degrades to: the pre-layering beam,
         * in the pre-layering width and the firing kind's own colour.
         */
        DISTANT,
        /** The flash at the mount. */
        MUZZLE_FLASH,
        /** The flash where the shot lands. */
        IMPACT_FLASH;

        /**
         * This layer's packed ARGB colour for one firing kind.
         *
         * @param style the firing kind's presentation constants
         * @return the packed ARGB a renderer should give every vertex of such a quad
         */
        public int colorArgb(WeaponTracerStyle style) {
            Objects.requireNonNull(style, "style");
            return switch (this) {
                case CORE -> style.coreColorArgb();
                case DISTANT -> style.distantColorArgb();
                case HALO, GLOW, MUZZLE_FLASH, IMPACT_FLASH -> style.glowColorArgb();
            };
        }

        /**
         * This layer's share of whichever fade it rides, in {@code (0, 1]}.
         *
         * <p>The two flashes take their whole brightness from their own clock and so scale by one;
         * the ribbons each take a fixed share of the beam's, which is what keeps the glow the
         * dimmer layer at every point in a fade rather than only at the start of one.
         *
         * @param style the firing kind's presentation constants
         * @return the multiplier to apply to this layer's clock
         */
        public double alphaScale(WeaponTracerStyle style) {
            Objects.requireNonNull(style, "style");
            return switch (this) {
                case CORE -> style.coreAlphaScale();
                case GLOW -> style.glowAlphaScale();
                case HALO -> style.haloAlphaScale();
                case DISTANT -> style.distantAlphaScale();
                case MUZZLE_FLASH, IMPACT_FLASH -> 1.0;
            };
        }

        /**
         * Whether this layer fades on the flashes' own shorter clock rather than the beam's.
         *
         * @return {@code true} for the two flashes only
         */
        public boolean fadesOnTheFlashClock() {
            return this == MUZZLE_FLASH || this == IMPACT_FLASH;
        }
    }

    /**
     * The camera parameters needed to hold the far-field ribbon to a minimum apparent width, in
     * pixels, however far away a discharge is.
     *
     * <p>{@code verticalProjectionScale} is a perspective projection matrix's own {@code m11}: the
     * cotangent of half the vertical field of view. Reading it from the frame's own projection
     * matrix, rather than from a settings FOV, is what keeps this correct under a zoom effect or
     * any other FOV change without this class needing to know one exists. {@code
     * viewportHeightPixels} is the real framebuffer height the same matrix projects into, not a
     * GUI-scaled one.
     *
     * <p><b>Why a pixel floor conserves fill rather than spending more of it.</b> A discharge's
     * on-screen <i>length</i> shrinks with range regardless of any width floor, so the ribbon's
     * screen area — width in pixels times length in pixels — falls with range in both regimes: as
     * the inverse square of distance while the natural width still exceeds the floor, and as the
     * plain inverse of distance once the floor takes over, because the pixel width the floor holds
     * is by definition constant while the length still shrinks. Area is therefore greatest at the
     * <i>nearest</i> range a floored ribbon is ever drawn — the level-of-detail threshold where the
     * near-field core and glow stop being drawn and this ribbon takes over — which is exactly the
     * point a continuous transition compares it against what full detail already costs at that same
     * range. {@code WeaponTracerGeometryTest}'s Issue #187 section measures that comparison for both
     * kinds at the resolution and field of view {@code verification/issue-149-beam-vfx} was captured
     * at.
     *
     * @param verticalProjectionScale the projection matrix's {@code m11}; finite and positive
     * @param viewportHeightPixels the real framebuffer height, in pixels; positive
     * @param minHalfWidthPixels the ribbon's half-width floor, in screen pixels; finite and
     *     positive
     */
    public record ScreenSpaceFloor(
            double verticalProjectionScale, int viewportHeightPixels, double minHalfWidthPixels) {

        public ScreenSpaceFloor {
            if (!Double.isFinite(verticalProjectionScale) || verticalProjectionScale <= 0.0) {
                throw new IllegalArgumentException(
                        "verticalProjectionScale must be finite and positive, got "
                                + verticalProjectionScale);
            }
            if (viewportHeightPixels <= 0) {
                throw new IllegalArgumentException(
                        "viewportHeightPixels must be positive, got " + viewportHeightPixels);
            }
            if (!Double.isFinite(minHalfWidthPixels) || minHalfWidthPixels <= 0.0) {
                throw new IllegalArgumentException(
                        "minHalfWidthPixels must be finite and positive, got " + minHalfWidthPixels);
            }
        }

        /**
         * The world half-width, in metres, that projects to exactly {@link #minHalfWidthPixels} at
         * {@code distanceMetres}.
         *
         * <p>Inverts the small-angle projection a perspective camera applies to an object square to
         * the view direction: {@code pixels = metres * verticalProjectionScale *
         * viewportHeightPixels / (2 * distanceMetres)}.
         *
         * @param distanceMetres how far the ribbon is from the camera; a non-positive or
         *     non-finite value is treated as the smallest positive distance representable, so a
         *     degenerate range never divides by zero or propagates a NaN
         * @return the metre half-width that holds the floor at that range
         */
        public double minHalfWidthMetres(double distanceMetres) {
            double distance = Double.isFinite(distanceMetres) && distanceMetres > 0.0
                    ? distanceMetres : Double.MIN_NORMAL;
            return minHalfWidthPixels * 2.0 * distance
                    / (verticalProjectionScale * viewportHeightPixels);
        }
    }

    /**
     * One quad to draw, in the winding order a renderer should emit its vertices.
     *
     * @param layer which layer this quad belongs to
     * @param a the first corner
     * @param b the second corner
     * @param c the third corner
     * @param d the fourth corner
     * @param feathered whether {@code c} and {@code d} are an outer edge the renderer draws at zero
     *     alpha, so the quad fades from its {@code a}–{@code b} edge to nothing: half of a ribbon
     *     with a soft edge rather than a hard one
     */
    public record Quad(Layer layer, Vector3d a, Vector3d b, Vector3d c, Vector3d d, boolean feathered) {

        public Quad {
            Objects.requireNonNull(layer, "layer");
            Objects.requireNonNull(a, "a");
            Objects.requireNonNull(b, "b");
            Objects.requireNonNull(c, "c");
            Objects.requireNonNull(d, "d");
        }

        /**
         * An unfeathered quad: every corner at the layer's own alpha.
         *
         * @param layer which layer this quad belongs to
         * @param a the first corner
         * @param b the second corner
         * @param c the third corner
         * @param d the fourth corner
         */
        public Quad(Layer layer, Vector3d a, Vector3d b, Vector3d c, Vector3d d) {
            this(layer, a, b, c, d, false);
        }
    }

    /**
     * A square, camera-facing quad centred on a point.
     *
     * @param centre the quad's centre, relative to the caller's viewpoint
     * @param right the half-edge offset across the view, already scaled
     * @param up the half-edge offset up the view, already scaled
     */
    public record Billboard(Vector3d centre, Vector3d right, Vector3d up) {

        public Billboard {
            Objects.requireNonNull(centre, "centre");
            Objects.requireNonNull(right, "right");
            Objects.requireNonNull(up, "up");
        }

        /** The corner on the {@code -right}, {@code -up} side. */
        public Vector3d bottomLeft() {
            return new Vector3d(centre).sub(right).sub(up);
        }

        /** The corner on the {@code +right}, {@code -up} side. */
        public Vector3d bottomRight() {
            return new Vector3d(centre).add(right).sub(up);
        }

        /** The corner on the {@code +right}, {@code +up} side. */
        public Vector3d topRight() {
            return new Vector3d(centre).add(right).add(up);
        }

        /** The corner on the {@code -right}, {@code +up} side. */
        public Vector3d topLeft() {
            return new Vector3d(centre).sub(right).add(up);
        }
    }

    /**
     * One discharge's whole geometry: three concentric ribbons, a far-field fallback, and two
     * flashes.
     *
     * @param core the hot inner ribbon
     * @param glow the coloured ribbon around it, sharing the core's centreline
     * @param halo the faint bloom around the glow, sharing the same centreline
     * @param distant the single ribbon the far-field fallback draws
     * @param muzzleFlash the flash at the mount
     * @param impactFlash the flash at the terminus
     */
    public record Layered(
            Tracer core, Tracer glow, Tracer halo, Tracer distant, Billboard muzzleFlash,
            Billboard impactFlash) {

        public Layered {
            Objects.requireNonNull(core, "core");
            Objects.requireNonNull(glow, "glow");
            Objects.requireNonNull(halo, "halo");
            Objects.requireNonNull(distant, "distant");
            Objects.requireNonNull(muzzleFlash, "muzzleFlash");
            Objects.requireNonNull(impactFlash, "impactFlash");
        }

        /**
         * Every quad this discharge contributes at one detail level.
         *
         * <p>This is the one place the per-frame cost of the effect is decided, which is why the
         * headroom test can assert a bound on it without a client running: at
         * {@link WeaponBeamDetail#FULL} it is at most
         * {@link WeaponTracerStyle#QUADS_PER_TRACER} quads — the halo and glow as two feathered
         * halves each, the core, and two flashes — at {@link WeaponBeamDetail#CORE_ONLY} one, and
         * at {@link WeaponBeamDetail#CULLED} none.
         *
         * <p><b>Why {@code hit} is a parameter.</b> An impact flash on a shot that hit nothing is a
         * bright bloom hanging in vacuum that looks exactly like a hull strike, and this project's
         * rule is that visual feedback derives from authoritative outcomes. The flag arrives on the
         * wire already committed by the server; dropping the quad here rather than fading it in the
         * renderer makes the miss case structurally unable to draw one. A miss is therefore one
         * quad fewer at {@code FULL} than a hit.
         *
         * @param detail how much of the effect to draw
         * @param hit whether the server resolved this shot as finding a solid cell
         * @return the quads, in draw order
         */
        public List<Quad> quads(WeaponBeamDetail detail, boolean hit) {
            Objects.requireNonNull(detail, "detail");
            if (!detail.drawsCore()) {
                return List.of();
            }
            if (!detail.drawsGlowAndFlashes()) {
                // The far-field fallback is the pre-layering ribbon, not the bare core: see
                // WeaponTracerStyle#distantHalfWidthMetres and #distantColorArgb.
                return List.of(ribbon(Layer.DISTANT, distant));
            }
            List<Quad> quads = new java.util.ArrayList<>(WeaponTracerStyle.QUADS_PER_TRACER);
            feathered(quads, Layer.HALO, halo);
            feathered(quads, Layer.GLOW, glow);
            quads.add(ribbon(Layer.CORE, core));
            quads.add(billboardQuad(Layer.MUZZLE_FLASH, muzzleFlash));
            if (hit) {
                quads.add(billboardQuad(Layer.IMPACT_FLASH, impactFlash));
            }
            return List.copyOf(quads);
        }

        /**
         * A ribbon as two halves, each running from the beam's centreline — at the layer's alpha —
         * out to one edge at zero, so the layer has no visible edge: it fades into the dark the way
         * light does. Culling is disabled for this pass; both halves face the viewer anyway, being
         * built on the same camera-facing perpendicular as every other ribbon.
         */
        private static void feathered(List<Quad> quads, Layer layer, Tracer tracer) {
            // Each half keeps the rotational sense of the whole ribbon's winding (originLeft,
            // endpointLeft, endpointRight, originRight), starting from its centreline edge, so both
            // present their front face to the viewer as the whole ribbon does.
            quads.add(new Quad(layer, new Vector3d(tracer.endpoint()), new Vector3d(tracer.origin()),
                    tracer.originLeft(), tracer.endpointLeft(), true));
            quads.add(new Quad(layer, new Vector3d(tracer.origin()), new Vector3d(tracer.endpoint()),
                    tracer.endpointRight(), tracer.originRight(), true));
        }

        /**
         * A ribbon's quad, wound so its face points at the viewer.
         *
         * <p>Since the perpendicular became {@code beamDirection × lineOfSight}, the winding is no
         * longer camera-independent: walking the corners origin-first gives a normal of
         * {@code lineOfSight} minus its beam-parallel part, which points <i>away</i> from the
         * camera at every viewpoint rather than at half of them. Culling is disabled for this pass
         * so nothing renders differently today, but a quad whose only face points backwards is a
         * trap for whoever next turns culling on, and the flashes beside it are already wound
         * deliberately front-facing. Walking the near edge first turns it around for free.
         */
        private static Quad ribbon(Layer layer, Tracer tracer) {
            return new Quad(
                    layer,
                    tracer.originLeft(),
                    tracer.endpointLeft(),
                    tracer.endpointRight(),
                    tracer.originRight());
        }

        /**
         * A flash's quad, wound so its face points at the viewer.
         *
         * <p>{@code right} and {@code up} form a left-handed pair about the line of sight — their
         * cross product points away from the camera — so the corners are walked up-edge first.
         * Culling is disabled for this pass either way, but a quad whose only face points backwards
         * is a trap for whoever next turns culling on.
         */
        private static Quad billboardQuad(Layer layer, Billboard flash) {
            return new Quad(
                    layer,
                    flash.bottomLeft(),
                    flash.topLeft(),
                    flash.topRight(),
                    flash.bottomRight());
        }
    }

    /**
     * One tracer's world-space geometry: a flat ribbon from {@code origin} to {@code endpoint},
     * offset by {@code right} on either side.
     *
     * @param origin the ribbon's start, relative to the caller's viewpoint
     * @param endpoint the ribbon's end, relative to the caller's viewpoint
     * @param right the perpendicular half-width offset, already scaled
     */
    public record Tracer(Vector3d origin, Vector3d endpoint, Vector3d right) {

        public Tracer {
            Objects.requireNonNull(origin, "origin");
            Objects.requireNonNull(endpoint, "endpoint");
            Objects.requireNonNull(right, "right");
        }

        /** The start edge on the {@code -right} side. */
        public Vector3d originLeft() {
            return new Vector3d(origin).sub(right);
        }

        /** The start edge on the {@code +right} side. */
        public Vector3d originRight() {
            return new Vector3d(origin).add(right);
        }

        /** The end edge on the {@code -right} side. */
        public Vector3d endpointLeft() {
            return new Vector3d(endpoint).sub(right);
        }

        /** The end edge on the {@code +right} side. */
        public Vector3d endpointRight() {
            return new Vector3d(endpoint).add(right);
        }
    }
}
