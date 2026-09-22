package dev.voidcraft.adapter.fabric.client.weapon;

/**
 * The layout of the {@code voidcraft:textures/effect/weapon_flash.png} texture
 * {@link WeaponBeamRenderer} samples for the muzzle and impact billboards, and the mapping from a
 * {@code dev.voidcraft.adapter.vs.client.weapon.WeaponTracerGeometry.Billboard} corner into it.
 *
 * <p>Plain constants and arithmetic with no Minecraft type, so the test that opens the committed
 * PNG can pin the same layout the renderer assumes without a client. The texture is authored by
 * {@code scripts/render-weapon-flash-texture.py}; its docstring, this class, and
 * {@code WeaponFlashTextureTest} describe one layout and must change together.
 *
 * <p>One square tile, unlike {@code ShieldFieldAtlas}'s two: a flash billboard only ever needs the
 * one effect this texture has, a soft radial falloff — opaque at the centre, transparent at the
 * rim — so there is no second tile to lay out or gutter between. Every texel is white: the renderer
 * tints by vertex colour, so one texture serves every weapon kind and every fade.
 *
 * <p>The billboard's four corners are wound {@code bottomLeft, topLeft, topRight, bottomRight} —
 * see {@code WeaponTracerGeometry.Layered#billboardQuad} — which {@link #u(int)} and {@link
 * #v(int)} map onto the whole tile.
 */
public final class WeaponFlashAtlas {

    /** Path under {@code assets/voidcraft/}. */
    public static final String TEXTURE_PATH = "textures/effect/weapon_flash.png";

    /** Width and height of the texture, in texels: one square tile. */
    public static final int SIZE = 64;

    private WeaponFlashAtlas() {
    }

    /**
     * The texture {@code u} for a billboard corner.
     *
     * @param corner the billboard corner, {@code 0..3}, wound {@code bottomLeft, topLeft, topRight,
     *     bottomRight}
     * @return the texture {@code u}: {@code 0} on the left edge, {@code 1} on the right
     */
    public static float u(int corner) {
        return corner == 2 || corner == 3 ? 1.0f : 0.0f;
    }

    /**
     * The texture {@code v} for a billboard corner.
     *
     * @param corner the billboard corner, {@code 0..3}, wound {@code bottomLeft, topLeft, topRight,
     *     bottomRight}
     * @return the texture {@code v}: {@code 0} on the top edge, {@code 1} on the bottom
     */
    public static float v(int corner) {
        return corner == 1 || corner == 2 ? 0.0f : 1.0f;
    }
}
