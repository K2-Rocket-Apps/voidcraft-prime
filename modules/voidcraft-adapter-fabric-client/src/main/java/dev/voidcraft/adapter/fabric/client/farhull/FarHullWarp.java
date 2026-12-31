package dev.voidcraft.adapter.fabric.client.farhull;

import dev.voidcraft.adapter.fabric.client.ship.ClientShipEngine;
import dev.voidcraft.adapter.fabric.client.ship.ClientShips;
import dev.voidcraft.contract.warp.WarpRenderMotion;
import java.util.Optional;
import net.minecraft.client.Minecraft;
import net.minecraft.world.level.Level;
import org.joml.Matrix4dc;
import org.joml.Vector3d;

/**
 * A warp seen from 2 to 16 km off, where this client holds only the ship's far hull (Issue #999 with ADR-0171): the
 * seam the warp's outside picture ({@code MovieOutside}) uses for such a ship as it uses
 * {@code ClientShips.engine().shipAt}, {@code WarpHull.of} and {@link ClientShipEngine#startWarp} for one the engine
 * holds. The client thread and the render thread only (the same thread).
 *
 * <ul>
 *   <li>{@link #find}: the far hull where an event says she is, by place alone.</li>
 *   <li>{@link #hull}: her hull, unmoved, at any later moment (held through her jump).</li>
 *   <li>{@link #start}: her motion, given to the engine for its copy of her and to the far pass for its own; exactly
 *       one of the two draws her, and she is handed between them in mid-motion when the engine loads her or lets her
 *       go.</li>
 * </ul>
 * See {@link FarHullWarps} for what holds at each moment.
 */
public final class FarHullWarp {

    private FarHullWarp() {
    }

    /**
     * One hull as the warp draws round her, as {@code WarpHull} holds one: her middle in the world, her own three axes
     * (right, up, and her bow, her model {@code +z}), unit, and her breadth, height and length in metres. Make a
     * {@code WarpHull} with {@code new WarpHull(h.centre(), h.right(), h.up(), h.bow(), h.size())}.
     *
     * @param id her engine id (the same id the engine knows her by)
     * @param centre her middle, world
     * @param right her model x, world, unit
     * @param up her model y, world, unit
     * @param bow her model z, world, unit
     * @param size her breadth, height and length, metres
     */
    public record Hull(long id, double[] centre, double[] right, double[] up, double[] bow, double[] size) {

        /**
         * Her hull from a ship-to-world matrix and her extent in model space: {@code WarpHull.of}'s arithmetic, which
         * the far hull uses with her far pose and her finest level's grid, so the two give the same hull for the same
         * ship.
         *
         * @param id her engine id
         * @param shipToWorld model space onto the world
         * @param minX her extent's least corner, model
         * @param minY her extent's least corner, model
         * @param minZ her extent's least corner, model
         * @param sizeX her extent's size, metres along her model x (a block extent's {@code max - min + 1})
         * @param sizeY along her model y
         * @param sizeZ along her model z
         * @return her hull
         */
        public static Hull of(long id, Matrix4dc shipToWorld, double minX, double minY, double minZ, double sizeX,
                double sizeY, double sizeZ) {
            Vector3d c = shipToWorld.transformPosition(new Vector3d(minX + sizeX / 2, minY + sizeY / 2,
                    minZ + sizeZ / 2));
            double[][] axes = new double[3][];
            double[][] unit = {{1, 0, 0}, {0, 1, 0}, {0, 0, 1}};
            for (int a = 0; a < 3; a++) {
                Vector3d d = shipToWorld.transformDirection(new Vector3d(unit[a][0], unit[a][1], unit[a][2]));
                double l = d.length();
                axes[a] = l > 1e-9 ? new double[] {d.x / l, d.y / l, d.z / l} : unit[a].clone();
            }
            return new Hull(id, new double[] {c.x, c.y, c.z}, axes[0], axes[1], axes[2],
                    new double[] {sizeX, sizeY, sizeZ});
        }
    }

    private static FarHullWarps warps;

    /** @return the far hulls' warp state, made at first use */
    static FarHullWarps warps() {
        if (warps == null) {
            warps = new FarHullWarps(FarHullClient.store(), new FarHullWarps.Engine() {
                @Override
                public boolean loaded(long id) {
                    return ClientShips.engine().nearHullLoaded(Minecraft.getInstance().level, id);
                }

                @Override
                public double coverage(long id) {
                    return ClientShips.engine().nearHullCoverage(Minecraft.getInstance().level, id);
                }

                @Override
                public boolean moving(long id) {
                    return ClientShips.engine().warpMoving(id);
                }

                @Override
                public boolean start(long id, WarpRenderMotion motion) {
                    return ClientShips.engine().startWarp(Minecraft.getInstance().level, id, motion);
                }

                @Override
                public boolean hides(long id) {
                    return ClientShips.engine().hides(id);
                }

                @Override
                public boolean farPassDraws() {
                    return FarHullPass.drawing();
                }
            });
        }
        return warps;
    }

    /**
     * The far hull where a warp event says a ship is, when the engine holds no ship there: the hull whose extent holds
     * the point (her anchor, where every event is told), the nearest of those. Never a neighbour whose radius only
     * reaches the point, one her stealth field hides from this player, or one with no shape yet.
     *
     * <p>Ask with {@code arriving} for an ARRIVE or DROP_OUT, every frame the arrival waits for her: a hull that comes
     * to that place is then not drawn at rest until her arrival's motion {@link #start starts}, for at most half a
     * second after the last such call.
     *
     * @param x the event's point, world
     * @param y the event's point, world
     * @param z the event's point, world
     * @param arriving whether the event is an arrival
     * @return her hull, unmoved, or empty
     */
    public static Optional<Hull> find(double x, double y, double z, boolean arriving) {
        return warps().find(x, y, z, arriving, System.nanoTime());
    }

    /**
     * @param id her engine id, as {@link #find} gave it
     * @return her hull, unmoved: where she is, or for a motion that holds through her jump where she was; empty when
     *     no far hull of hers can be drawn, or her stealth field hides her
     */
    public static Optional<Hull> hull(long id) {
        return warps().hull(id, System.nanoTime());
    }

    /**
     * Starts (or replaces) her motion, for both the engine's copy of her and the far hull: call it in place of
     * {@link ClientShipEngine#startWarp}. The far hull is drawn with exactly the engine's transform
     * ({@code ClientShips.engine().warpToWorld}) and, for a motion that {@link WarpRenderMotion#holdsThroughJump holds
     * through her jump}, is held where she was until the motion ends.
     *
     * @param level the client level
     * @param id her engine id
     * @param motion what she does; it ends when {@link WarpRenderMotion#at} returns null
     * @return whether either can draw her now: the engine took it or a far hull of hers is held; when neither, call it
     *     again later
     */
    public static boolean start(Level level, long id, WarpRenderMotion motion) {
        boolean engineTook = ClientShips.engine().startWarp(level, id, motion);
        return warps().start(id, motion, engineTook, System.nanoTime());
    }

    /**
     * How near her sphere at rest comes to the eye while the far pass draws her moving: put the warp's light round her
     * past the end of the view exactly when this is past 95% of it ({@link FarHullPass#wholly}), as the far pass puts
     * her hull there.
     *
     * @param id her engine id
     * @param x the eye, world
     * @param y the eye, world
     * @param z the eye, world
     * @return metres, or empty when the far pass does not draw her moving (then the warp's own event decides)
     */
    public static java.util.OptionalDouble nearest(long id, double x, double y, double z) {
        return warps().nearest(id, x, y, z, System.nanoTime());
    }

    /**
     * @param id her engine id
     * @return whether a far motion runs for her
     */
    public static boolean moving(long id) {
        return warps != null && warps.moving(id);
    }
}
