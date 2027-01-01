package dev.voidcraft.adapter.vs;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.domain.gravity.CrewFooting;
import dev.voidcraft.model.ship.LifecycleReason;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.time.TickStamp;
import java.io.PrintStream;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;
import net.minecraft.SharedConstants;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.dedicated.DedicatedServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.animal.Cow;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4d;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.joml.primitives.AABBd;
import org.joml.primitives.AABBi;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.valkyrienskies.core.api.ships.LoadedServerShip;
import org.valkyrienskies.core.api.ships.QueryableShipData;
import org.valkyrienskies.core.api.ships.Ship;
import org.valkyrienskies.core.api.ships.properties.ShipTransform;
import org.valkyrienskies.core.api.world.ServerShipWorld;
import org.valkyrienskies.mod.api.VsApi;
import org.valkyrienskies.mod.common.util.EntityDraggingInformation;
import org.valkyrienskies.mod.common.util.IEntityDraggingInformationProvider;

/**
 * Who a ship has aboard, as the crew's gravity and a crash ask it: every ship around a player, the mobs that feel what
 * one ship does, and where the engine itself carries a player.
 *
 * <p>A capital 40 metres long stands at the origin with a shuttle parked on her deck. The adapter is the real one; the
 * engine is a stand-in that knows these two ships, who sits in them and what stands on them.
 */
class VsCrewAboardTest {

    private static final long CAPITAL = 7L;
    private static final long SHUTTLE = 9L;
    private static final ShipKey CAPITAL_KEY = new ShipKey(1L);
    private static final ShipKey SHUTTLE_KEY = new ShipKey(2L);

    private final Ship capital = ship(CAPITAL, new AABBi(-20, 0, -20, 20, 10, 20));
    private final Ship shuttle = ship(SHUTTLE, new AABBi(0, 1, 0, 5, 4, 5));
    /** Who sits in a ship's seat. */
    private boolean capitalIndexed = true;
    private final Map<Entity, Ship> seated = new java.util.IdentityHashMap<>();
    private StandInEngine engine;
    private DedicatedServer server;
    private StandInLevel level;
    private VsShipAdapter adapter;

    @BeforeAll
    static void minecraft() {
        PrintStream out = System.out;
        PrintStream err = System.err;
        try {
            SharedConstants.tryDetectVersion();
            Bootstrap.bootStrap();
        } finally {
            System.setOut(out);
            System.setErr(err);
        }
    }

    @BeforeEach
    void twoShips() throws ReflectiveOperationException {
        List<Ship> ships = List.of(capital, shuttle);
        QueryableShipData<?> data = known(ships);
        ServerShipWorld world = StandInEngine.answering(ServerShipWorld.class,
                Map.of("getAllShips", data, "getLoadedShips", data));
        engine = StandInEngine.install((VsApi) Proxy.newProxyInstance(VsApi.class.getClassLoader(),
                new Class<?>[] {VsApi.class}, (self, method, args) -> switch (method.getName()) {
                    case "getShipMountedTo" -> seated.get(args[0]);
                    case "getServerShipWorld", "getShipWorld" -> world;
                    case "getDimensionId" -> "minecraft:overworld";
                    case "getShipsIntersecting" -> ships.stream()
                            .filter(ship -> capitalIndexed || ship != capital)
                            .filter(ship -> ship.getWorldAABB().intersectsAABB((AABBd) args[1])).toList();
                    default -> null;
                }));
        server = StandInEngine.allocate(DedicatedServer.class);
        level = StandInEngine.allocate(StandInLevel.class);
        level.server = server;
        level.entities = new ArrayList<>();
        StandInEngine.set(MinecraftServer.class, server, "levels", Map.of(Level.OVERWORLD, level));
        StandInEngine.set(MinecraftServer.class, server, "serverThread", Thread.currentThread());
        adapter = StandInEngine.adapter(server);
        track(CAPITAL_KEY, CAPITAL);
        track(SHUTTLE_KEY, SHUTTLE);
    }

    @AfterEach
    void realEngine() {
        engine.close();
    }

    @Test
    void aWallOnTheShuttleCannotBeBuiltThroughSomebodyOnARolledCapital() {
        Crew player = player(new Vec3(1.62, -1.62, 0));
        CrewFooting held = new CrewFooting(CAPITAL, Optional.of(new ModelPoint(0, 0, 0)));
        VsHeldCrew.heldBy(one -> Optional.of(held), server -> { }, (one, ship, feet) -> { });
        try {
            AABB legs = new AABB(-0.5, -0.5, -0.5, 0.5, 0.5, 0.5);
            AABB phantom = new AABB(1, -2, -0.5, 2, -1, 0.5);
            assertEquals(true, VsShipObstruction.inTheWay(shuttle, legs, player));
            assertEquals(false, VsShipObstruction.inTheWay(shuttle, phantom, player));
        } finally {
            VsHeldCrew.clear();
        }
    }

    @Test
    void theLargerShipCanCarryCrewBeforeTheSpatialIndexCatchesUp() {
        capitalIndexed = false;
        assertEquals(List.of(SHUTTLE_KEY, CAPITAL_KEY), adapter.shipsCarrying(player(new Vec3(6, 1, 6))));
    }

    @Test
    void aPlayerBesideAShuttleParkedOnACapitalIsAboardBothTheSmallerFirst() {
        assertEquals(List.of(SHUTTLE_KEY, CAPITAL_KEY), adapter.shipsCarrying(player(new Vec3(6, 1, 6))));
        assertEquals(List.of(CAPITAL_KEY), adapter.shipsCarrying(player(new Vec3(-15, 1, -15))),
                "far from the shuttle");
        assertEquals(List.of(), adapter.shipsCarrying(player(new Vec3(300, 1, 0))), "far from both");
    }

    @Test
    void theShipSheRidesInComesFirstHoweverLargeSheIs() {
        ServerPlayer pilot = player(new Vec3(6, 1, 6));
        seated.put(pilot, capital);
        assertEquals(List.of(CAPITAL_KEY, SHUTTLE_KEY), adapter.shipsCarrying(pilot));
    }

    @Test
    void aShipThatIsNotActiveCarriesNobody() {
        record(SHUTTLE_KEY).transitionTo(ShipLifecycleState.QUIESCING, LifecycleReason.ABSENT_FROM_LOADED_SET,
                new TickStamp(1L));
        assertEquals(List.of(CAPITAL_KEY), adapter.shipsCarrying(player(new Vec3(6, 1, 6))));
        cow(new Vec3(3, 1, 3), SHUTTLE);
        assertEquals(List.of(), adapter.mobsAboard(SHUTTLE_KEY));
    }

    @Test
    void aShipHasTheMobsOnHerDeckAndInHerSeatsAboard() {
        Animal standing = cow(new Vec3(-10, 10, -10), CAPITAL);
        Animal sitting = cow(new Vec3(-12, 10, -10), null);
        seated.put(sitting, capital);
        Animal passenger = cow(new Vec3(-10, 11, -10), null);
        StandInEngine.set(Entity.class, passenger, "vehicle", standing);
        Animal dead = cow(new Vec3(-10, 10, -10), CAPITAL);
        dead.alive = false;
        cow(new Vec3(-10, 10, -10), null);
        cow(new Vec3(3, 4, 3), SHUTTLE);
        Animal inTheShuttle = cow(new Vec3(3, 4, 3), CAPITAL);
        seated.put(inTheShuttle, shuttle);

        assertEquals(List.of(standing, sitting, passenger), adapter.mobsAboard(CAPITAL_KEY),
                "not the dead one, nor the one in the air, nor either of the shuttle's");
        assertEquals(List.of(), adapter.mobsAboard(new ShipKey(99L)), "a ship nobody knows");
    }

    @Test
    void aNativeDragDoesNotEraseTheAcceptedFeetAtLogout() {
        Crew walker = player(new Vec3(-10, 10, -10));
        walker.dragging = standsOn(CAPITAL);
        ModelPoint accepted = new ModelPoint(9.25, 10, -9.5);
        VsHeldCrew.heldBy(one -> Optional.of(new CrewFooting(CAPITAL, Optional.of(accepted))), one -> { },
                (one, ship, at) -> { });
        CompoundTag saved = new CompoundTag();
        saved.putLong("LastShipId", CAPITAL);
        saved.putDouble("RelativeShipX", 10);
        try {
            VsHeldCrew.save(walker, saved);
        } finally {
            VsHeldCrew.clear();
        }
        assertEquals(true, saved.getBoolean("voidcraft:on_deck"));
        assertEquals(CAPITAL, saved.getLong("LastShipId"));
        assertEquals(accepted, new ModelPoint(saved.getDouble("RelativeShipX"), saved.getDouble("RelativeShipY"),
                saved.getDouble("RelativeShipZ")));
    }

    @Test
    void theEngineSaysWhereItCarriesAPlayer() {
        Crew walker = player(new Vec3(-10, 10, -10));
        assertEquals(Optional.empty(), VsEntityDragging.footing(walker), "on no deck");
        walker.dragging = standsOn(CAPITAL);
        assertEquals(Optional.of(new CrewFooting(CAPITAL, Optional.empty())), VsEntityDragging.footing(walker),
                "before their client has said where");
        walker.dragging.setServerRelativePlayerPosition(new Vector3d(-10, 10, -9.5));
        assertEquals(Optional.of(new CrewFooting(CAPITAL, Optional.of(new ModelPoint(-10, 10, -9.5)))),
                VsEntityDragging.footing(walker));
        walker.dragging = standsOn(1234L);
        assertEquals(Optional.empty(), VsEntityDragging.footing(walker), "on a ship that is gone");
    }

    private Crew player(Vec3 feet) {
        Crew player = StandInEngine.allocate(Crew.class);
        StandInEngine.set(Entity.class, player, "level", level);
        StandInEngine.set(Entity.class, player, "position", feet);
        player.setBoundingBox(around(feet));
        player.dragging = new EntityDraggingInformation();
        return player;
    }

    /** A living cow in the level, carried by a ship or by none. */
    private Animal cow(Vec3 feet, Long carrier) {
        Animal cow = StandInEngine.allocate(Animal.class);
        cow.alive = true;
        cow.setBoundingBox(around(feet));
        cow.dragging = carrier == null ? new EntityDraggingInformation() : standsOn(carrier);
        level.entities.add(cow);
        return cow;
    }

    private static EntityDraggingInformation standsOn(long ship) {
        EntityDraggingInformation dragging = new EntityDraggingInformation();
        dragging.setLastShipStoodOn(ship);
        dragging.setTicksSinceStoodOnShip(0);
        return dragging;
    }

    private static AABB around(Vec3 feet) {
        return new AABB(feet.x - 0.3, feet.y, feet.z - 0.3, feet.x + 0.3, feet.y + 1.8, feet.z + 0.3);
    }

    /** A ship at rest whose own axes are the world's. */
    private static Ship ship(long id, AABBi blocks) {
        ShipTransform transform = StandInEngine.answering(ShipTransform.class, Map.of("getPosition", new Vector3d(),
                "getPositionInModel", new Vector3d(), "getRotation", new Quaterniond(),
                "getScaling", new Vector3d(1, 1, 1)));
        AABBd box = new AABBd(blocks.minX, blocks.minY, blocks.minZ, blocks.maxX, blocks.maxY, blocks.maxZ);
        return StandInEngine.answering(LoadedServerShip.class, Map.of("getId", id, "getShipAABB", blocks,
                "getTransform", transform, "getWorldAABB", box, "getChunkClaimDimension", "minecraft:overworld",
                "getShipToWorld", new Matrix4d().rotateZ(id == CAPITAL ? -Math.PI / 2 : 0),
                "getWorldToShip", new Matrix4d().rotateZ(id == CAPITAL ? Math.PI / 2 : 0)));
    }

    private static QueryableShipData<?> known(List<Ship> ships) {
        return (QueryableShipData<?>) Proxy.newProxyInstance(QueryableShipData.class.getClassLoader(),
                new Class<?>[] {QueryableShipData.class}, (self, method, args) -> switch (method.getName()) {
                    case "iterator" -> ships.iterator();
                    case "getById" -> ships.stream().filter(ship -> ship.getId() == (long) args[0]).findAny()
                            .orElse(null);
                    default -> null;
                });
    }

    private void track(ShipKey key, long engineId) throws ReflectiveOperationException {
        VsShipRecord record = new VsShipRecord(key, engineId, new DimensionKey("minecraft", "overworld"), 2,
                new TickStamp(0L));
        record.transitionTo(ShipLifecycleState.DISCOVERED, LifecycleReason.APPEARED_IN_LOADED_SET, new TickStamp(0L));
        record.transitionTo(ShipLifecycleState.ACTIVE, LifecycleReason.INDEX_BUILD_PUBLISHED, new TickStamp(0L));
        this.<ShipKey>records("byKey").put(key, record);
        this.<Long>records("byEngineId").put(engineId, record);
    }

    private VsShipRecord record(ShipKey key) {
        try {
            return this.<ShipKey>records("byKey").get(key);
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException(failure);
        }
    }

    @SuppressWarnings("unchecked")
    private <K> Map<K, VsShipRecord> records(String name) throws ReflectiveOperationException {
        Field field = VsShipAdapter.class.getDeclaredField(name);
        field.setAccessible(true);
        return (Map<K, VsShipRecord>) field.get(adapter);
    }

    /** What the engine mixes into every entity. */
    private interface Dragged extends IEntityDraggingInformationProvider {

        /** Its engine type is named here alone: a class of this module names none in what it shows. */
        Object dragging();

        @Override
        default EntityDraggingInformation getDraggingInformation() {
            return (EntityDraggingInformation) dragging();
        }

        @Override
        default boolean vs$shouldDrag() {
            return true;
        }

        @Override
        default void vs$dragImmediately(Ship ship) {
        }
    }

    /** Never constructed: {@link StandInEngine#allocate}. */
    private static final class Crew extends ServerPlayer implements Dragged {
        private EntityDraggingInformation dragging;

        private Crew() {
            super(null, null, null);
        }

        @Override
        public net.minecraft.world.entity.Pose getPose() {
            return net.minecraft.world.entity.Pose.STANDING;
        }

        @Override
        public Object dragging() {
            return dragging;
        }
    }

    /** Never constructed: {@link StandInEngine#allocate}. */
    private static final class Animal extends Cow implements Dragged {
        private boolean alive;
        private EntityDraggingInformation dragging;

        private Animal() {
            super(null, null);
        }

        @Override
        public boolean isAlive() {
            return alive;
        }

        @Override
        public Object dragging() {
            return dragging;
        }
    }

    /** Never constructed: {@link StandInEngine#allocate}. */
    private static final class StandInLevel extends ServerLevel {
        private MinecraftServer server;
        private List<Animal> entities;

        private StandInLevel() {
            super(null, null, null, null, null, null, null, false, 0L, null, false, null);
        }

        @Override
        public MinecraftServer getServer() {
            return server;
        }

        @Override
        public ResourceKey<Level> dimension() {
            return Level.OVERWORLD;
        }

        @Override
        public <T extends Entity> List<T> getEntities(EntityTypeTest<Entity, T> type, AABB box,
                Predicate<? super T> which) {
            return entities.stream().filter(entity -> entity.getBoundingBox().intersects(box)).map(type::tryCast)
                    .filter(which).toList();
        }
    }
}
