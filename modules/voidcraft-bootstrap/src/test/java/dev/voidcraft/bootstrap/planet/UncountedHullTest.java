package dev.voidcraft.bootstrap.planet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.appearance.VanillaRegistries;
import dev.voidcraft.bootstrap.engine.ShipMoves;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.planet.PlanetTransferPorts.Progress;
import dev.voidcraft.domain.planet.PlanetTransferPorts.Usage;
import dev.voidcraft.domain.planet.PlanetTransferPorts.WorkBudget;
import dev.voidcraft.domain.planet.PlanetTransitionRequests.Ask;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.ship.ShipTransferPort;
import dev.voidcraft.domain.ship.ShipTransferPort.Inspection;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.fault.FaultCode;
import dev.voidcraft.model.fault.ShipFault;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.planet.PlanetBinding;
import dev.voidcraft.model.planet.PlanetTransfer.Direction;
import dev.voidcraft.model.planet.PlanetTransfer.Fault;
import dev.voidcraft.model.planet.PlanetTransfer.Id;
import dev.voidcraft.model.planet.PlanetTransfer.Request;
import dev.voidcraft.model.planet.PlanetTransition.Intent;
import dev.voidcraft.model.planet.PlanetTransition.Phase;
import dev.voidcraft.model.planet.PlanetTransition.Refusal;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.time.TickStamp;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.dedicated.DedicatedServer;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.storage.WorldData;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * A ship on her way into orbit whose blocks cannot all be counted (ADR-0170 A8): she is refused by name while there is
 * still sky around her, and the entry is over, not begun again on the next tick.
 */
class UncountedHullTest {

    private static final ShipKey SHIP = new ShipKey(41);
    private static final ShipHandle HANDLE = new ShipHandle(SHIP, new ShipEpoch(1));
    private static final Id TRANSFER = new Id(new UUID(0, 41), 1);
    private static final PlanetBinding EARTH = new PlanetBinding(new CelestialKey("voidcraft", "sol/earth"), 1,
            new DimensionKey("minecraft", "overworld"), 145_000, 5_800, 0, 0);

    private static final Inspection UNFINISHED = new Inspection(TRANSFER, HANDLE, Progress.PENDING, Optional.empty(),
            Optional.empty(), "", 0, 0, "", new Usage(WorkBudget.MAX_CELLS, 0, 0), Fault.NONE);

    static {
        VanillaRegistries.bootstrap();
    }

    @TempDir
    Path world;

    private final List<Id> released = new ArrayList<>();
    private PlanetRuntime planets;

    @BeforeEach
    void anArmedApproach() throws ReflectiveOperationException {
        MinecraftServer server = bare(DedicatedServer.class);
        set(MinecraftServer.class, server, "worldData", nothing(WorldData.class, new WorldOptions(39, true, false)));
        set(MinecraftServer.class, server, "levels", Map.of());
        ShipTransferPort counted = (ShipTransferPort) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[] {ShipTransferPort.class}, (proxy, method, arguments) -> {
                    if (method.getName().equals("release")) { released.add((Id) arguments[0]); return null; }
                    assertEquals("inspect", method.getName());
                    return UNFINISHED;
                });
        planets = PlanetRuntime.start(server, nothing(ShipMoves.class, counted), bare(ComponentRegistry.class),
                bare(PowerNetworkSystem.class), (body, tick) -> Optional.empty(), world);
    }

    @Test
    void sheIsRefusedByNameAndTheEntryIsOver() throws ReflectiveOperationException {
        arm();
        int refusedAt = -1;
        for (int tick = 1; tick <= 400 && refusedAt < 0; tick++) {
            planets.p8(new TickStamp(tick));
            if (planets.latestProgress(SHIP).filter(told -> told.phase() == Phase.REFUSED).isPresent()) {
                refusedAt = tick;
            }
        }
        assertTrue(refusedAt > 0, "not refused in 20 seconds");
        var told = planets.latestProgress(SHIP).orElseThrow();
        assertEquals(Refusal.UNAVAILABLE, told.refusal());
        assertTrue(told.detail().contains("could not be counted"), told.detail());
        assertFalse(planets.approaching(SHIP), "the next tick arms her again");
        assertFalse(planets.holds(SHIP), "nothing has her any more");
        assertEquals(List.of(TRANSFER), released);
    }

    @Test
    void anEntryCancelledWhileSheIsCountedIsOver() throws ReflectiveOperationException {
        Ask entry = arm();
        planets.p8(new TickStamp(1));
        assertTrue(planets.request(new Ask(HANDLE, Intent.CANCEL, entry.body(), Optional.empty(), "the Helm", "cancel",
                new TickStamp(1))).accepted());
        assertFalse(planets.approaching(SHIP), "the next tick arms her again");
        assertEquals(List.of(TRANSFER), released);
    }

    @Test
    void theSameGoesForAHullThatChangesAfterHerFirstCount() throws ReflectiveOperationException {
        arm();
        Request request = bare(Request.class);
        Object transfer = get(PlanetRuntime.class, planets, "transfer");
        set(transfer.getClass(), transfer, "survey", UNFINISHED);
        set(transfer.getClass(), transfer, "request", request);
        int tick = 1;
        while (tick <= 400 && planets.prepare(request, WorkBudget.standard(), new TickStamp(tick)).progress()
                == Progress.PENDING) { tick++; }
        assertTrue(tick <= 400, "still being counted after 20 seconds");
    }

    /** What {@code arm} leaves behind once the journal has written the transfer down. */
    private Ask arm() throws ReflectiveOperationException {
        Ask entry = new Ask(HANDLE, Intent.ENTER_ORBIT, EARTH.body(), Optional.empty(), "the Helm", "entry",
                new TickStamp(0));
        Class<?> approachType = Class.forName(PlanetRuntime.class.getName() + "$Approach");
        Object approach = unsafe().allocateInstance(approachType);
        set(approachType, approach, "ship", SHIP);
        set(approachType, approach, "binding", EARTH);
        set(approachType, approach, "ask", entry);
        set(approachType, approach, "armed", true);
        @SuppressWarnings("unchecked")
        Map<ShipKey, Object> approaches = (Map<ShipKey, Object>) get(PlanetRuntime.class, planets, "approaches");
        approaches.put(SHIP, approach);
        Constructor<?> made = Class.forName(PlanetRuntime.class.getName() + "$Transfer").getDeclaredConstructors()[0];
        made.setAccessible(true);
        Object transfer = made.newInstance(SHIP, EARTH, Direction.DESCEND, HANDLE);
        set(transfer.getClass(), transfer, "id", TRANSFER);
        set(transfer.getClass(), transfer, "ask", Optional.of(entry));
        set(transfer.getClass(), transfer, "approach", true);
        set(PlanetRuntime.class, planets, "transfer", transfer);
        return entry;
    }

    /** Answers with what it is given where that fits, and with nothing everywhere else. */
    private static <T> T nothing(Class<T> type, Object... given) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type},
                (proxy, method, arguments) -> {
                    Class<?> asked = method.getReturnType();
                    for (Object answer : given) {
                        if (asked.isInstance(answer)) { return answer; }
                    }
                    if (asked == Optional.class) { return Optional.empty(); }
                    if (asked == ShipResult.class) {
                        return ShipResult.unavailable(ShipFault.of(FaultCode.SHIP_UNKNOWN, HANDLE));
                    }
                    return asked.isInterface() ? nothing(asked, given) : null;
                }));
    }

    /** One nobody asks anything here. */
    private static <T> T bare(Class<T> type) throws ReflectiveOperationException {
        return type.cast(unsafe().allocateInstance(type));
    }

    private static Object get(Class<?> in, Object on, String name) throws ReflectiveOperationException {
        Field field = in.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(on);
    }

    private static void set(Class<?> in, Object on, String name, Object value) throws ReflectiveOperationException {
        Field field = in.getDeclaredField(name);
        long at = unsafe().objectFieldOffset(field);
        if (value instanceof Boolean flag && field.getType() == boolean.class) {
            unsafe().putBoolean(on, at, flag);
        } else {
            unsafe().putObject(on, at, value);
        }
    }

    private static sun.misc.Unsafe unsafe() throws ReflectiveOperationException {
        Field field = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
        field.setAccessible(true);
        return (sun.misc.Unsafe) field.get(null);
    }
}
