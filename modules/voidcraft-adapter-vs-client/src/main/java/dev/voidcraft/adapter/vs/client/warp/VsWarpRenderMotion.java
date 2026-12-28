package dev.voidcraft.adapter.vs.client.warp;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import net.minecraft.world.level.Level;
import org.joml.Quaterniond;
import org.joml.Quaterniondc;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.valkyrienskies.core.api.bodies.properties.BodyTransform;
import org.valkyrienskies.core.api.ships.ClientShip;
import org.valkyrienskies.core.api.ships.ClientShipTransformProvider;
import org.valkyrienskies.core.api.ships.Ship;
import org.valkyrienskies.core.api.ships.properties.ShipTransform;
import org.valkyrienskies.mod.api.ValkyrienSkies;

/**
 * A render-only offset of a client ship's hull (the Movie's warp: her crouch and shake before the snap, her stretch and
 * shot off down the lane, her stretched arrival and the net's bounce), through Valkyrien Skies 2.4.11's own per-ship
 * hook, {@link ClientShip#setTransformProvider}: each frame Valkyrien Skies asks the provider for the ship's render
 * transform, and this one returns the transform it would have had, moved along her own axes and stretched along her
 * bow. Her physics, her tick transform, collision and everything the server decides are untouched; only where her
 * blocks are drawn moves. A provider another mod set is kept and wrapped, and put back when the motion ends.
 *
 * <p>Ship space is her model space: {@code +z} is her bow, as the server turns her to face her lane at ENGAGE. Offsets
 * are metres in that space, before her scale.
 *
 * <p><b>Through her jump.</b> At the snap the server moves her hull into its subspace corridor: her transform jumps
 * thousands of metres. A motion that {@link Motion#holdsThroughJump holds} keeps drawing her where she was until it
 * ends, for as long as her client ship is still loaded, so she is seen to stretch and go rather than vanish.
 *
 * <p>Only the client thread calls this; Valkyrien Skies calls the provider on the render thread, which is the same.
 * No Valkyrien Skies type appears in a public signature.
 */
public final class VsWarpRenderMotion {

    /** A transform that moves further than this between frames has jumped (the teleport threshold of Issue #791). */
    public static final double JUMP_METRES = 2_000;

    /** What one ship's hull does, frame by frame. */
    public interface Motion {
        /**
         * @param nanos the frame's clock
         * @return {x, y, z, stretch, shown, roll}: metres along her own model axes ({@code z} her bow), her stretch
         *     along her bow, 1 to draw her or 0 to hide her, and her roll about her bow in radians; or null when the
         *     motion is over
         */
        double[] at(long nanos);

        /** @return whether her hull is held where she was when her transform jumps (her departure) */
        boolean holdsThroughJump();
    }

    private static final Map<Long, Provider> PROVIDERS = new HashMap<>();
    /** How long a moving ship may be missing before her motion is dropped, client ticks. */
    private static final int GONE_TICKS = 40;

    private VsWarpRenderMotion() {
    }

    /**
     * Starts (or replaces) one ship's motion.
     *
     * @param level the client level
     * @param shipId the ship
     * @param motion what she does
     * @return whether she is loaded and the motion was set
     */
    public static boolean start(Level level, long shipId, Motion motion) {
        if (level == null || motion == null) {
            return false;
        }
        Ship ship = ValkyrienSkies.getShipById(level, shipId);
        if (!(ship instanceof ClientShip client)) {
            return false;
        }
        Provider mine = PROVIDERS.get(shipId);
        if (mine == null || client.getTransformProvider() != mine) {
            ClientShipTransformProvider before = client.getTransformProvider();
            mine = new Provider(before instanceof Provider p ? p.before : before);
            client.setTransformProvider(mine);
            PROVIDERS.put(shipId, mine);
        }
        mine.motion = motion;
        mine.held = null;
        mine.gone = 0;
        return true;
    }

    /**
     * @param shipId the ship
     * @return whether she has a motion still running
     */
    public static boolean moving(long shipId) {
        Provider p = PROVIDERS.get(shipId);
        return p != null && p.motion != null;
    }

    /**
     * Puts back the providers of ships whose motion has ended. Called once a client tick.
     *
     * @param level the client level
     */
    public static void tidy(Level level) {
        for (Iterator<Map.Entry<Long, Provider>> it = PROVIDERS.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<Long, Provider> e = it.next();
            Ship ship = level == null ? null : ValkyrienSkies.getShipById(level, e.getKey());
            if (e.getValue().motion != null) {
                // A jump leaves her nowhere for a few frames; one gone for longer has been unloaded in mid-motion.
                boolean hers = ship instanceof ClientShip c && c.getTransformProvider() == e.getValue();
                e.getValue().gone = hers ? 0 : e.getValue().gone + 1;
                if (e.getValue().gone < GONE_TICKS) {
                    continue;
                }
                e.getValue().motion = null;
            }
            if (ship instanceof ClientShip client && client.getTransformProvider() == e.getValue()) {
                client.setTransformProvider(e.getValue().before);
            }
            it.remove();
        }
    }

    /** Ends every motion and puts every provider back: a disconnect, a dimension change. */
    public static void clear(Level level) {
        for (Provider p : PROVIDERS.values()) {
            p.motion = null;
        }
        tidy(level);
        PROVIDERS.clear();
    }

    /** The wrapping provider: Valkyrien Skies' own interpolation (or the wrapped one's), then the motion on top. */
    private static final class Provider implements ClientShipTransformProvider {
        private final ClientShipTransformProvider before;
        private volatile Motion motion;
        private ShipTransform held;
        /** Client ticks since she was last seen with this provider. */
        private int gone;

        Provider(ClientShipTransformProvider before) {
            this.before = before;
        }

        @Override
        public BodyTransform provideNextTransform(ShipTransform previous, ShipTransform current,
                ShipTransform network) {
            return before == null ? null : before.provideNextTransform(previous, current, network);
        }

        @Override
        public BodyTransform provideNextRenderTransform(ShipTransform previous, ShipTransform current,
                double partialTick) {
            Motion m = motion;
            BodyTransform base = (before != null ? before : DEFAULT)
                    .provideNextRenderTransform(previous, current, partialTick);
            if (m == null || !(base instanceof ShipTransform drawn)) {
                held = null;
                return base;
            }
            double[] o;
            try {
                o = m.at(System.nanoTime());
            } catch (RuntimeException failure) {
                o = null;
            }
            if (o == null) {
                motion = null;
                held = null;
                return base;
            }
            ShipTransform from = drawn;
            if (m.holdsThroughJump()) {
                if (held != null && held.getPositionInWorld().distance(drawn.getPositionInWorld()) > JUMP_METRES) {
                    from = held;
                } else {
                    held = drawn;
                }
            }
            try {
                return moved(from, o);
            } catch (RuntimeException failure) {
                // Whatever Valkyrien Skies will not take ends the motion; she is drawn where she is.
                motion = null;
                held = null;
                return base;
            }
        }
    }

    /**
     * Valkyrien Skies' own client interpolation (its default provider, which the teleport snap of Issue #791 hooks).
     */
    private static final ClientShipTransformProvider DEFAULT = org.valkyrienskies.core.impl.shadow.Eg.INSTANCE;

    /**
     * A transform moved along its own axes and stretched along its bow; hidden by shrinking it to nothing.
     *
     * <p>Valkyrien Skies refuses to build a transform with non-uniform scaling, so the move and the hiding go through
     * its own {@link ShipTransform#copy} (uniform), and the stretch is a {@link Stretched} view of that: the same
     * transform, but with a ship-to-world matrix stretched along her model {@code z} about her centre of mass. Her hull
     * is drawn, and her render bound taken, from that matrix.
     */
    static ShipTransform moved(ShipTransform t, double[] o) {
        Quaterniondc rotation = t.getShipToWorldRotation();
        Vector3dc scaling = t.getShipToWorldScaling();
        Vector3d offset = new Vector3d(o[0] * scaling.x(), o[1] * scaling.y(), o[2] * scaling.z());
        rotation.transform(offset);
        Vector3d position = new Vector3d(t.getPositionInWorld()).add(offset);
        boolean shown = o.length <= 4 || o[4] > 0.5;
        Vector3d scale = shown ? new Vector3d(scaling) : new Vector3d(scaling).mul(1e-4);
        Quaterniondc turned = o.length > 5 && o[5] != 0 ? new Quaterniond(rotation).rotateZ(o[5]) : rotation;
        ShipTransform base = t.copy(position, t.getPositionInShip(), turned, scale);
        double stretch = Math.max(0.05, o[3]);
        return shown && Math.abs(stretch - 1) > 1e-4 ? new Stretched(base, stretch) : base;
    }

    /** One transform, its matrices stretched along her bow; everything else is the transform's own. */
    static final class Stretched implements ShipTransform {
        private final ShipTransform base;
        private final org.joml.Matrix4d toWorld;
        private final org.joml.Matrix4d toModel;

        Stretched(ShipTransform base, double stretch) {
            this.base = base;
            Vector3dc pivot = base.getPositionInShip();
            this.toWorld = new org.joml.Matrix4d(base.getShipToWorld())
                    .translate(pivot.x(), pivot.y(), pivot.z())
                    .scale(1, 1, stretch)
                    .translate(-pivot.x(), -pivot.y(), -pivot.z());
            this.toModel = new org.joml.Matrix4d(toWorld).invert();
        }

        @Override
        public Vector3dc getPosition() {
            return base.getPosition();
        }

        @Override
        public Quaterniondc getRotation() {
            return base.getRotation();
        }

        @Override
        public Vector3dc getScaling() {
            return base.getScaling();
        }

        @Override
        public Vector3dc getPositionInModel() {
            return base.getPositionInModel();
        }

        @Override
        public org.joml.Matrix4dc getToWorld() {
            return toWorld;
        }

        @Override
        public org.joml.Matrix4dc getToModel() {
            return toModel;
        }

        @Override
        public org.joml.Matrix4dc getShipToWorld() {
            return toWorld;
        }

        @Override
        public org.joml.Matrix4dc getWorldToShip() {
            return toModel;
        }

        @Override
        public org.valkyrienskies.core.api.bodies.properties.BodyKinematics withVelocity(Vector3dc velocity,
                Vector3dc omega) {
            return base.withVelocity(velocity, omega);
        }

        @Override
        public BodyTransform.Builder toBuilder() {
            return base.toBuilder();
        }

        @Override
        public void writeTransform(java.io.DataOutput out) {
            // Never sent anywhere: a render transform. Written as the transform it views, should anything ask.
            base.writeTransform(out);
        }
    }
}
