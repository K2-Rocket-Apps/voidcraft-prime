package dev.voidcraft.adapter.fabric.client.gravity;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.adapter.fabric.appearance.VanillaRegistries;
import dev.voidcraft.adapter.fabric.client.ship.ClientShipEngine;
import dev.voidcraft.adapter.fabric.client.ship.ClientShips;
import dev.voidcraft.adapter.fabric.gravity.CrewGravityPacket;
import dev.voidcraft.model.space.ModelPoint;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Optional;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4d;
import org.joml.Matrix4dc;
import org.joml.Vector3d;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * A warp takes a hull and her crew thousands of kilometres in one tick of the server, and a client hears of the two a
 * tick or more apart. What carries somebody with a ship whose deck is on its way (ADR-0079) may not take them back to
 * where she was (ADR-0171 Amendment 8).
 */
class CrewGravityJumpTest {

    private static final long SHIP = 6;
    /** Her bridge in the shipyard, and a pilot on it. */
    private static final ModelPoint PILOT = new ModelPoint(-28_669_951.5, 130, 12_290_061.5);
    private static final Matrix4d AT_SOL = hull(600, 70, 40_051);
    private static final Matrix4d IN_THE_BORE = hull(5_600_000.5, 128.5, 5_600_000.5);

    private static final sun.misc.Unsafe UNSAFE = unsafe();

    private Matrix4dc hull = AT_SOL;
    private Pilot pilot;
    private Class<?> client;

    static {
        VanillaRegistries.bootstrap();
    }

    @BeforeEach
    void aClientWithAShip() throws ReflectiveOperationException {
        ClassLoader game = new OfTheirOwn();
        Object engine = Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] {ClientShipEngine.class},
                (proxy, method, arguments) -> {
                    assertEquals("tickShipToWorld", method.getName(), "the only thing asked of the engine");
                    return Optional.of(hull);
                });
        Field constant = Class.forName(ClientShips.class.getName(), true, game).getDeclaredField("ENGINE");
        UNSAFE.putObject(UNSAFE.staticFieldBase(constant), UNSAFE.staticFieldOffset(constant), engine);
        client = Class.forName(CrewGravityClient.class.getName(), true, game);
        pilot = (Pilot) UNSAFE.allocateInstance(Pilot.class);
    }

    @Test
    void whoIsInTheBoreIsNotCarriedBackToWhereTheirShipWas() {
        standsOnHerBridge();
        serverPuts(IN_THE_BORE);
        for (int tick = 0; tick < 3; tick++) {
            carryToPlace();
            assertEquals(0, pilot.from(on(IN_THE_BORE)), 1e-6, "she is still at Sol here, tick " + tick);
        }
        hull = IN_THE_BORE;
        carryToPlace();
        assertEquals(0, pilot.from(on(IN_THE_BORE)), 1e-6, "she has come");
    }

    @Test
    void whoLogsInAboardFliesWithHerThoughSheIsFarOnByNow() {
        serverPuts(AT_SOL);
        hull = hull(600, 70, 41_051);
        carryToPlace();
        assertEquals(0, pilot.from(on(hull)), 1e-6);
    }

    private static Matrix4d hull(double x, double y, double z) {
        return new Matrix4d().translate(x, y, z).translate(28_669_951.56, -132.37, -12_290_050.48);
    }

    private static Vector3d on(Matrix4dc hull) {
        return hull.transformPosition(new Vector3d(PILOT.x(), PILOT.y(), PILOT.z()));
    }

    /** As after a few ticks of her field holding them. */
    private void standsOnHerBridge() {
        call("onServerState", new CrewGravityPacket.Payload(true, SHIP, Optional.empty()));
        set("active", true);
        set("ship", SHIP);
        ((Vector3d) get("feet")).set(PILOT.x(), PILOT.y(), PILOT.z());
        pilot.stand(on(hull));
    }

    /** The server's position packet, and its word which point of her that is. */
    private void serverPuts(Matrix4dc whereSheIsThere) {
        call("onServerPositionPacket");
        pilot.stand(on(whereSheIsThere));
        call("onServerState", new CrewGravityPacket.Payload(true, SHIP, Optional.of(PILOT)));
    }

    private void carryToPlace() {
        call("carryToPlace", pilot);
    }

    private void call(String name, Object... arguments) {
        for (Method method : client.getDeclaredMethods()) {
            if (method.getName().equals(name) && method.getParameterCount() == arguments.length) {
                try {
                    method.invoke(null, arguments);
                    return;
                } catch (ReflectiveOperationException failed) {
                    throw new AssertionError(name, failed);
                }
            }
        }
        throw new AssertionError("no " + name);
    }

    private Object get(String name) {
        try {
            return field(name).get(null);
        } catch (IllegalAccessException impossible) {
            throw new AssertionError(impossible);
        }
    }

    private void set(String name, Object value) {
        try {
            field(name).set(null, value);
        } catch (IllegalAccessException impossible) {
            throw new AssertionError(impossible);
        }
    }

    private Field field(String name) {
        try {
            Field field = client.getDeclaredField(name);
            field.setAccessible(true);
            return field;
        } catch (NoSuchFieldException gone) {
            throw new AssertionError(name, gone);
        }
    }

    private static sun.misc.Unsafe unsafe() {
        try {
            Field field = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
            field.setAccessible(true);
            return (sun.misc.Unsafe) field.get(null);
        } catch (ReflectiveOperationException impossible) {
            throw new AssertionError(impossible);
        }
    }

    /** The local player as far as being carried goes, made without a game. */
    static final class Pilot extends LocalPlayer {

        private static final long POSITION = offset();

        private Pilot() {
            super(null, null, null, null, null, false, false);
        }

        @Override
        public void setPos(double x, double y, double z) {
            UNSAFE.putObject(this, POSITION, new Vec3(x, y, z));
        }

        void stand(Vector3d at) {
            setPos(at.x(), at.y(), at.z());
        }

        double from(Vector3d place) {
            return place.distance(getX(), getY(), getZ());
        }

        private static long offset() {
            try {
                return UNSAFE.objectFieldOffset(Entity.class.getDeclaredField("position"));
            } catch (NoSuchFieldException gone) {
                throw new AssertionError(gone);
            }
        }

        @Override
        public Level level() {
            return null;
        }

        @Override
        public boolean isSpectator() {
            return false;
        }

        @Override
        public boolean isFallFlying() {
            return false;
        }

        @Override
        public boolean isSleeping() {
            return false;
        }
    }

    /** The hold's classes and the choice of the engine, loaded anew, so that no other test sees what is set here. */
    private static final class OfTheirOwn extends ClassLoader {

        private static final String HOLD = CrewGravityClient.class.getPackageName() + ".";
        private static final String SHIPS = ClientShips.class.getPackageName() + ".";

        private OfTheirOwn() {
            super(CrewGravityJumpTest.class.getClassLoader());
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            boolean own = (name.startsWith(HOLD) || name.startsWith(SHIPS))
                    && !name.startsWith(ClientShipEngine.class.getName());
            if (!own) {
                return super.loadClass(name, resolve);
            }
            Class<?> loaded = findLoadedClass(name);
            if (loaded != null) {
                return loaded;
            }
            try (InputStream in = getResourceAsStream(name.replace('.', '/') + ".class")) {
                byte[] code = in.readAllBytes();
                return defineClass(name, code, 0, code.length);
            } catch (IOException failed) {
                throw new ClassNotFoundException(name, failed);
            }
        }
    }
}
