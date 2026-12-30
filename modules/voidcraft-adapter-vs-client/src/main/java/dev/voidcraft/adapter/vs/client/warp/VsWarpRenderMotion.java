package dev.voidcraft.adapter.vs.client.warp;

import dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.Optional;
import java.util.function.LongSupplier;
import net.minecraft.world.level.Level;
import org.joml.Matrix4dc;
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
         *     along her bow, 1 to draw her or 0 to hide her, and her roll about her bow in radians; with two more, how
         *     far her bow is swung toward her model {@code x} and up; with three more, her middle in her model, which
         *     she is then turned about; or null when the motion is over
         */
        double[] at(long nanos);

        /** @return whether her hull is held where she was when her transform jumps (her departure) */
        boolean holdsThroughJump();
    }

    private static LongSupplier clock = System::nanoTime;

    private static final Map<Long, Provider> PROVIDERS = new HashMap<>();
    /** How long a moving ship may be missing before her motion is dropped, client ticks. */
    private static final int GONE_TICKS = 40;

    private VsWarpRenderMotion() {
    }

    /** @param frame the time each picture is drawn for: the one the camera and the light round a ship are drawn by */
    public static void clock(LongSupplier frame) {
        clock = frame;
    }

    private static long keptShip = -1;
    private static ShipTransform kept;

    /**
     * Once a tick while a ship the player is aboard is about to jump: remembers where she is, so that one who does not
     * go with her sees her go from there, even when her jump is told of first.
     *
     * @param level the client level
     * @param shipId the ship
     */
    public static void remember(Level level, long shipId) {
        Ship ship = level == null ? null : ValkyrienSkies.getShipById(level, shipId);
        if (!(ship instanceof ClientShip client)) {
            return;
        }
        ShipTransform at = client.getTransform();
        if (keptShip != shipId || kept == null
                || kept.getPositionInWorld().distance(at.getPositionInWorld()) <= JUMP_METRES) {
            keptShip = shipId;
            kept = at;
        }
    }

    /** She is not about to jump any more. */
    public static void forgetPlace() {
        keptShip = -1;
        kept = null;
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
        if (mine == null || client.getTransformProvider() != mine.given) {
            ClientShipTransformProvider before = client.getTransformProvider();
            Provider ours = ours(before);
            mine = new Provider(ours != null ? ours.before : before);
            client.setTransformProvider(mine.given);
            PROVIDERS.put(shipId, mine);
        }
        mine.motion = motion;
        mine.held = keptShip == shipId ? kept : null;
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
     * Where a ship is this frame before anything her motion does to her: what Valkyrien Skies would have drawn her
     * with. Her tick transform steps twenty times a second; a camera, a light or a tunnel that followed that while her
     * hull is drawn between the ticks would shake against her.
     *
     * @param level the client level
     * @param shipId the ship
     * @return her model-to-world matrix, empty when she is not loaded
     */
    public static Optional<Matrix4dc> restShipToWorld(Level level, long shipId) {
        Provider p = PROVIDERS.get(shipId);
        Matrix4dc rest = p == null ? null : p.rest();
        if (rest == null) {
            return VsClientShipTransforms.renderShipToWorld(level, shipId);
        }
        Ship ship = level == null ? null : ValkyrienSkies.getShipById(level, shipId);
        return ship instanceof ClientShip ? Optional.of(rest) : Optional.empty();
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
                boolean hers = ship instanceof ClientShip c && c.getTransformProvider() == e.getValue().given;
                e.getValue().gone = hers ? 0 : e.getValue().gone + 1;
                if (e.getValue().gone < GONE_TICKS) {
                    continue;
                }
                e.getValue().motion = null;
            }
            if (ship instanceof ClientShip client && client.getTransformProvider() == e.getValue().given) {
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

    /** The provider behind one this class gave a ship, or null when it is another's. */
    private static Provider ours(ClientShipTransformProvider given) {
        return given != null && Proxy.isProxyClass(given.getClass())
                && Proxy.getInvocationHandler(given) instanceof Provider p ? p : null;
    }

    /** One of Valkyrien Skies' interfaces, answered by a handler: its types then stay out of every public signature. */
    private static <T> T answering(Class<T> type, InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, handler));
    }

    private static Object call(Object target, Method method, Object[] args) throws Throwable {
        try {
            return method.invoke(target, args);
        } catch (InvocationTargetException failure) {
            throw failure.getCause();
        }
    }

    /** The wrapping provider: Valkyrien Skies' own interpolation (or the wrapped one's), then the motion on top. */
    static final class Provider implements InvocationHandler {
        /** What Valkyrien Skies is given, which answers through this. */
        private final ClientShipTransformProvider given = answering(ClientShipTransformProvider.class, this);
        private final ClientShipTransformProvider before;
        private volatile Motion motion;
        private ShipTransform held;
        /** Where she was this frame before her motion, null while she has none. */
        private volatile Matrix4dc rest;
        /** Client ticks since she was last seen with this provider. */
        private int gone;

        Provider(ClientShipTransformProvider before) {
            this.before = before;
        }

        /** @return where she is before her motion, null when she has none running */
        Matrix4dc rest() {
            return motion == null ? null : rest;
        }

        void move(Motion by) {
            motion = by;
        }

        @Override
        public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
            if (method.getDeclaringClass() == Object.class) {
                return switch (method.getName()) {
                    case "equals" -> proxy == args[0];
                    case "hashCode" -> System.identityHashCode(proxy);
                    default -> "VsWarpRenderMotion.Provider";
                };
            }
            if (method.getName().equals("provideNextRenderTransform")) {
                return render((ShipTransform) args[0], (ShipTransform) args[1], (double) args[2]);
            }
            return before == null ? null : call(before, method, args);
        }

        BodyTransform render(ShipTransform previous, ShipTransform current, double partialTick) {
            Motion m = motion;
            BodyTransform base = (before != null ? before : DEFAULT)
                    .provideNextRenderTransform(previous, current, partialTick);
            if (m == null || !(base instanceof ShipTransform drawn)) {
                held = null;
                rest = null;
                return base;
            }
            // Before the motion is asked: it is worked out round where she is in this frame.
            rest = drawn.getShipToWorld();
            double[] o;
            try {
                o = m.at(clock.getAsLong());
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
        // The same pieces as the far hulls' matrix (WarpRenderMatrix.toWorld), so both draw a warping ship alike.
        Quaterniondc rotation = t.getShipToWorldRotation();
        Vector3dc scaling = t.getShipToWorldScaling();
        Vector3d position = WarpRenderMatrix.position(t.getPositionInWorld(), t.getPositionInShip(), rotation, scaling,
                o, new Vector3d());
        Vector3d scale = WarpRenderMatrix.scaling(scaling, o, new Vector3d());
        ShipTransform base = t.copy(position, t.getPositionInShip(), WarpRenderMatrix.rotation(rotation, o), scale);
        return WarpRenderMatrix.stretched(o)
                ? answering(ShipTransform.class, new Stretched(base, WarpRenderMatrix.about(
                        t.getPositionInShip(), o), WarpRenderMatrix.stretch(o))) : base;
    }

    /** One transform, its matrices stretched along her bow; everything else is the transform's own. */
    private static final class Stretched implements InvocationHandler {
        private final ShipTransform base;
        private final org.joml.Matrix4d toWorld;
        private final org.joml.Matrix4d toModel;

        Stretched(ShipTransform base, Vector3dc pivot, double stretch) {
            this.base = base;
            this.toWorld = WarpRenderMatrix.stretch(new org.joml.Matrix4d(base.getShipToWorld()), pivot, stretch);
            this.toModel = new org.joml.Matrix4d(toWorld).invert();
        }

        @Override
        public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
            if (method.isDefault()) {
                // The interface's own, worked out from the matrices below.
                return InvocationHandler.invokeDefault(proxy, method, args);
            }
            return switch (method.getName()) {
                case "getToWorld" -> toWorld;
                case "getToModel" -> toModel;
                default -> call(base, method, args);
            };
        }
    }
}
