package dev.voidcraft.adapter.vs;

import dev.voidcraft.persistence.identity.ShipIdentitySnapshot;
import dev.voidcraft.persistence.identity.ShipIdentityStore;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.MinecraftServer;
import org.valkyrienskies.core.api.ships.Ship;
import org.valkyrienskies.mod.api.ValkyrienSkies;
import org.valkyrienskies.mod.api.VsApi;

/**
 * Valkyrien Skies for a test that needs a real {@link VsShipAdapter} and no running server: it answers which ship a
 * block belongs to (one ship, or none), and "nothing" to every other question. {@link #close()} puts back whatever
 * answered before, so the tests that share the JVM are not affected.
 */
public final class StandInEngine implements AutoCloseable {

    private final Object before;

    private StandInEngine(Object before) {
        this.before = before;
    }

    /**
     * @param everyBlock the engine id of the ship every block belongs to, or empty for a world with no ships
     * @return the engine every {@code ValkyrienSkies.api()} call now reaches
     */
    public static StandInEngine install(OptionalLong everyBlock) {
        Ship ship = everyBlock.isEmpty() ? null : answering(Ship.class, Map.of("getId", everyBlock.getAsLong()));
        return install(answering(VsApi.class, ship == null ? Map.of("getShipsIntersecting", List.of())
                : Map.of("getShipsIntersecting", List.of(ship), "getShipManagingBlock", ship)));
    }

    /**
     * @param api what answers instead of the engine
     * @return the engine every {@code ValkyrienSkies.api()} call now reaches
     */
    static StandInEngine install(VsApi api) {
        try {
            // By name: Kotlin's library is there when the tests run, and on no compile classpath of ours.
            Class<?> lazy = Class.forName("kotlin.Lazy");
            return new StandInEngine(swap(Proxy.newProxyInstance(lazy.getClassLoader(), new Class<?>[] {lazy},
                    (self, method, args) -> method.getName().equals("getValue") ? api : (Object) true)));
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("cannot stand in for the engine", failure);
        }
    }

    /**
     * @param server the server
     * @return an adapter over it that tracks no ship yet, subscribed to nothing
     */
    public static VsShipAdapter adapter(MinecraftServer server) {
        // The constructor looks for the engine's settings file, and no loader has started to say where files are.
        Object before = configDirectory(Path.of(System.getProperty("java.io.tmpdir")));
        try {
            Constructor<VsShipAdapter> make = VsShipAdapter.class.getDeclaredConstructor(MinecraftServer.class,
                    ShipIdentityStore.class, ShipIdentitySnapshot.class, boolean.class, boolean.class);
            make.setAccessible(true);
            return make.newInstance(server, answering(ShipIdentityStore.class, Map.of()), ShipIdentitySnapshot.EMPTY,
                    false, false);
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("cannot make an adapter", failure);
        } finally {
            configDirectory(before);
        }
    }

    /** Points the loader at another directory for settings files, and returns the one it had. */
    private static Object configDirectory(Object directory) {
        try {
            FabricLoader loader = FabricLoader.getInstance();
            Field held = loader.getClass().getDeclaredField("configDir");
            held.setAccessible(true);
            Object replaced = held.get(loader);
            held.set(loader, directory);
            return replaced;
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("cannot set the settings directory", failure);
        }
    }

    /**
     * An instance whose constructor never ran, for a Minecraft class that cannot be constructed without a server. Its
     * fields are all zero until the test sets them.
     *
     * @param type the class
     * @param <T> the class
     * @return the instance
     */
    public static <T> T allocate(Class<T> type) {
        return type.cast(unsafe("allocateInstance", new Class<?>[] {Class.class}, type));
    }

    /**
     * Sets a field no constructor set.
     *
     * @param owner the class that declares it
     * @param target the instance
     * @param name the field
     * @param value its value
     */
    public static void set(Class<?> owner, Object target, String name, Object value) {
        try {
            Field field = owner.getDeclaredField(name);
            field.setAccessible(true);
            field.set(target, value);
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("cannot set " + owner.getName() + "." + name, failure);
        }
    }

    @Override
    public void close() {
        swap(before);
    }

    /** An interface that gives the named answers, and nothing (null, false or zero) to every other question. */
    static <T> T answering(Class<T> type, Map<String, Object> answers) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, (self, method, args) -> {
            Object answer = answers.get(method.getName());
            if (answer != null || !method.getReturnType().isPrimitive() || method.getReturnType() == void.class) {
                return answer;
            }
            return method.getReturnType() == boolean.class ? (Object) false : (Object) 0;
        }));
    }

    /** Replaces the lazily made API that {@code ValkyrienSkies.api()} hands out, and returns what it replaced. */
    private static Object swap(Object lazy) {
        try {
            // Initialised first, or its own initialiser would run at the first call and put the real one back.
            Field held = Class.forName(ValkyrienSkies.class.getName()).getDeclaredField("vsApi$delegate");
            Object base = unsafe("staticFieldBase", new Class<?>[] {Field.class}, held);
            Object offset = unsafe("staticFieldOffset", new Class<?>[] {Field.class}, held);
            Object replaced = unsafe("getObject", new Class<?>[] {Object.class, long.class}, base, offset);
            unsafe("putObject", new Class<?>[] {Object.class, long.class, Object.class}, base, offset, lazy);
            return replaced;
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("cannot stand in for the engine", failure);
        }
    }

    /** By name: naming {@code sun.misc.Unsafe} is a compiler warning nothing can suppress. */
    private static Object unsafe(String method, Class<?>[] types, Object... arguments) {
        try {
            Field theUnsafe = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe");
            theUnsafe.setAccessible(true);
            Object unsafe = theUnsafe.get(null);
            return unsafe.getClass().getMethod(method, types).invoke(unsafe, arguments);
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException(method, failure);
        }
    }
}
