package dev.voidcraft.adapter.fabric.client.farhull;

import dev.voidcraft.model.farhull.FarHullLevel;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/**
 * What draws far hulls (Issue #999): the narrow interface between the far-hull logic, which decides which hull is
 * drawn, at what level, where and in which depth range ({@link FarHullPass}), and how she looks. Everything a hull
 * looks like (shading, lighting by the sun, haze, fading, lit windows and engines) belongs to the implementation;
 * nothing about which hull is drawn does. {@link LitFarHullRenderer} is the one in use; {@link PlainFarHullRenderer}
 * is the plain one it falls back on.
 *
 * <p>Every method is called on the render thread. {@link #upload} may be called in any frame; {@link #begin},
 * {@link #draw} and {@link #end} are called as one group, once per depth range per view per frame, with GL state as
 * the pass found it on entry and expected back on exit (depth test on, depth writes on, culling on, blending off).
 */
public interface FarHullRenderer {

    /** One level of one hull on the GPU. */
    interface Mesh {
        /** @return the GPU bytes it holds now, for diagnostics; it may change while the mesh is held */
        long bytes();

        /**
         * @return whether it was made for a look that no longer holds (a shader that came or went since), so that
         *     uploading the level again would draw it as meant; it is still drawn as well as it can be until then
         */
        default boolean stale() {
            return false;
        }

        /** Frees it; called once, when the level is no longer drawn. */
        void close();
    }

    /**
     * What a group of draws shares.
     *
     * @param projection the projection for this depth range (the view's own, or one fitted to the far hulls)
     * @param space whether the view is in {@code voidcraft:space} (no air between the eye and the hull)
     * @param skyColour the sky's colour at the horizon this frame, red, green, blue 0 to 1, for haze
     * @param sun what lights them
     * @param secondary whether this is a secondary view (a viewscreen), which may be drawn more cheaply
     * @param lighting who lights them
     */
    record Frame(Matrix4f projection, boolean space, Vector3f skyColour, Sun sun, boolean secondary,
            Lighting lighting) { }

    /** Who lights the hulls of a group, so that one looks the same as the ships drawn by the engine beside her. */
    enum Lighting {
        /** The renderer alone: nothing drawn later touches them. */
        OWN,
        /** The space sunlight pass near by, handing over to the renderer from its fade's start to its end. */
        SHARED,
        /** Nobody near by, where the ships beside them are unlit too, and the renderer farther off. */
        FAR_ONLY,
        /** Nobody: the ships beside them are unlit at every distance. */
        NONE;

        /**
         * @param space whether the view is in space; elsewhere the renderer lights them alone
         * @param secondary whether it is a viewscreen's, which the sunlight pass leaves alone
         * @param beyond whether they are past the view's far plane, whose depth the sunlight pass does not see
         * @param pass whether the sunlight pass lights the main view in this frame
         */
        static Lighting of(boolean space, boolean secondary, boolean beyond, boolean pass) {
            if (!space) {
                return OWN;
            }
            if (!pass) {
                return NONE;
            }
            return secondary ? FAR_ONLY : beyond ? OWN : SHARED;
        }
    }

    /**
     * The light of a view.
     *
     * @param direction the direction towards the sun in view space, unit, or zero when there is none
     * @param colour its light's colour, red, green, blue 0 to 1
     * @param visible how much of it shows, 0 to 1
     * @param day how light the sky makes everything, 0 to 1
     */
    record Sun(Vector3f direction, Vector3f colour, float visible, float day) { }

    /**
     * One hull drawn.
     *
     * @param id her engine id
     * @param level the level drawn, 0 to 2
     * @param distance metres from the eye to her centre
     * @param radius her radius, metres
     * @param modelView ship-local level-grid metres to view space: the mesh's vertices are in metres from the level's
     *     origin, along her own axes
     * @param alpha 0 to 1; the pass sends 1 (a fade belongs to the look, and must not show a see-through hull when
     *     the engine hands her over)
     * @param passing what a warp she is in does to her, or null
     */
    record Draw(long id, int level, double distance, double radius, Matrix4f modelView, float alpha,
            Passing passing) {
        /** One in no warp. */
        public Draw(long id, int level, double distance, double radius, Matrix4f modelView, float alpha) {
            this(id, level, distance, radius, modelView, alpha, null);
        }
    }

    /**
     * What a warp does to a hull going through it, in view space.
     *
     * @param cut the plane she goes through: what of her has {@code dot(xyz, p) + w > 0} is not to be seen
     * @param lamp where the warp's light on her is
     * @param light that light, red, green, blue
     */
    record Passing(org.joml.Vector4f cut, Vector3f lamp, Vector3f light) { }

    /**
     * @param level one level of one hull's outer surface
     * @return its mesh
     */
    Mesh upload(FarHullLevel level);

    /** Starts a group of draws. */
    void begin(Frame frame);

    /** Draws one hull. */
    void draw(Mesh mesh, Draw draw);

    /** Ends the group, leaving GL state as {@link #begin} found it. */
    void end();
}
