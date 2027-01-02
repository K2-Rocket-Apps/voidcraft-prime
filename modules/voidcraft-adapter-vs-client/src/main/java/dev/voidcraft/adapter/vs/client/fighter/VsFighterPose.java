package dev.voidcraft.adapter.vs.client.fighter;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import net.minecraft.world.level.Level;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.valkyrienskies.core.api.ships.ClientShip;
import org.valkyrienskies.core.api.ships.ClientShipTransformProvider;
import org.valkyrienskies.core.api.ships.properties.ShipTransform;
import org.valkyrienskies.mod.api.ValkyrienSkies;

/**
 * Draws one client ship at a pose of Voidcraft's own, through Valkyrien Skies' per-ship hook
 * ({@link ClientShip#setTransformProvider}), as {@code VsWarpRenderMotion} does for a warping one. Only the picture
 * moves: her tick transform, collision and everything the server decides are untouched. Render thread only.
 */
public final class VsFighterPose {

    /** Where to draw her this frame. */
    @FunctionalInterface
    public interface Pose {
        /**
         * @param centreOfMass her centre of mass in her model space
         * @param position filled with where it is in the world
         * @param rotation filled with model to world
         * @return false to draw her where Valkyrien Skies has her
         */
        boolean at(Vector3dc centreOfMass, Vector3d position, Quaterniond rotation);
    }

    private static final ClientShipTransformProvider DEFAULT = org.valkyrienskies.core.impl.shadow.Eg.INSTANCE;

    private static ClientShip ship;
    private static ClientShipTransformProvider before;
    private static ClientShipTransformProvider ours;

    private VsFighterPose() {
    }

    /**
     * Draws a ship at a pose until {@link #release}.
     *
     * @param level the client level
     * @param id the ship
     * @param pose where to draw her, asked each frame
     * @return whether she is loaded
     */
    public static boolean hold(Level level, long id, Pose pose) {
        if (!(ValkyrienSkies.getShipById(level, id) instanceof ClientShip found)) {
            return false;
        }
        if (found == ship && found.getTransformProvider() == ours) {
            return true;
        }
        release();
        ship = found;
        before = found.getTransformProvider();
        ours = (ClientShipTransformProvider) Proxy.newProxyInstance(VsFighterPose.class.getClassLoader(),
                new Class<?>[] {ClientShipTransformProvider.class}, new Provider(before, pose));
        found.setTransformProvider(ours);
        return true;
    }

    /** Gives her back to Valkyrien Skies. */
    public static void release() {
        if (ship != null && ship.getTransformProvider() == ours) {
            ship.setTransformProvider(before);
        }
        ship = null;
        before = null;
        ours = null;
    }

    private record Provider(ClientShipTransformProvider wrapped, Pose pose) implements InvocationHandler {

        @Override
        public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
            if (method.getDeclaringClass() == Object.class) {
                return switch (method.getName()) {
                    case "equals" -> proxy == args[0];
                    case "hashCode" -> System.identityHashCode(proxy);
                    default -> "VsFighterPose.Provider";
                };
            }
            if (method.getName().equals("provideNextRenderTransform")) {
                Object base = (wrapped != null ? wrapped : DEFAULT).provideNextRenderTransform(
                        (ShipTransform) args[0], (ShipTransform) args[1], (double) args[2]);
                if (!(base instanceof ShipTransform drawn)) {
                    return base;
                }
                Vector3d position = new Vector3d(drawn.getPositionInWorld());
                Quaterniond rotation = new Quaterniond(drawn.getShipToWorldRotation());
                return pose.at(drawn.getPositionInShip(), position, rotation)
                        ? drawn.copy(position, drawn.getPositionInShip(), rotation, drawn.getShipToWorldScaling())
                        : base;
            }
            try {
                return wrapped == null ? null : method.invoke(wrapped, args);
            } catch (InvocationTargetException failure) {
                throw failure.getCause();
            }
        }
    }
}
