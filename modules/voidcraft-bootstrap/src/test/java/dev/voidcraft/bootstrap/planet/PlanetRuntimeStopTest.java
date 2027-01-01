package dev.voidcraft.bootstrap.planet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.internal.UnsafeAllocator;
import com.mojang.authlib.GameProfile;
import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.bootstrap.engine.ShipMoves;
import dev.voidcraft.bootstrap.shipmove.ShipCrewCarrier;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import net.minecraft.SharedConstants;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.dedicated.DedicatedPlayerList;
import net.minecraft.server.dedicated.DedicatedServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.storage.WorldData;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * ADR-0170 D4 for a server that stops: vanilla lets the crew go only after the runtime has stopped, so no tick is left
 * to write down whose ship they were aboard. Seen live: she crossed before they came back, and they woke in space with
 * her in the Overworld. And for those who come back to a ship that has crossed.
 */
class PlanetRuntimeStopTest {

    static {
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

    private static final DimensionKey SPACE = new DimensionKey("voidcraft", "space");
    private static final ModelPoint FEET = new ModelPoint(10.5, 9, 3.5);
    private static final UUID ABOARD = new UUID(0, 1);
    private static final UUID ADRIFT = new UUID(0, 2);

    @TempDir
    private Path world;

    @Test
    void aCrouchingPlayerOnAnInvertedDeckReturnsToTheSameBlock() throws IOException {
        FakeShipWorld fleet = new FakeShipWorld();
        WorldPoint at = new WorldPoint(150_900, 100, 4_250);
        ShipKey ship = fleet.addPlateShip(SPACE, at, 1.0);
        fleet.reposition(ship, at, Rotation.ofAxisAngle(1, 0, 0, Math.PI));
        ServerLevel space = unmade(ServerLevel.class);
        set(Level.class, space, "dimension",
                ResourceKey.create(Registries.DIMENSION, new ResourceLocation("voidcraft", "space")));
        float crouched = 1.27F;
        ServerPlayer member = player(ABOARD, space, ShipCrewCarrier.standingAt(fleet.frameOf(ship), FEET, crouched));
        set(Entity.class, member, "eyeHeight", crouched);
        PlayerList players = unmade(DedicatedPlayerList.class);
        set(PlayerList.class, players, "players", List.of());
        PlanetRuntime runtime = start(server(players), fleet);
        runtime.onDisconnect(member);
        set(Entity.class, member, "eyeHeight", 1.62F);
        runtime.stop();

        Properties crew = new Properties();
        try (InputStream input = Files.newInputStream(world.resolve("voidcraft/planets/arrivals.properties"))) {
            crew.load(input);
        }
        String[] written = crew.getProperty(ABOARD.toString()).split(",");
        assertEquals(FEET.y(), Double.parseDouble(written[2]), 1e-6);
    }

    @Test
    void whoIsAboardWhenTheServerStopsIsWrittenDownAsHerCrew() throws IOException {
        FakeShipWorld fleet = new FakeShipWorld();
        ShipKey ship = fleet.addPlateShip(SPACE, new WorldPoint(150_900, 100, 4_250), 1.0);
        ServerLevel space = unmade(ServerLevel.class);
        set(Level.class, space, "dimension",
                ResourceKey.create(Registries.DIMENSION, new ResourceLocation("voidcraft", "space")));
        WorldPoint standing = ShipCrewCarrier.standingAt(fleet.frameOf(ship), FEET,
                ShipCrewCarrier.STANDING_EYE_HEIGHT);
        PlayerList players = unmade(DedicatedPlayerList.class);
        set(PlayerList.class, players, "players", List.of(player(ABOARD, space, standing),
                player(ADRIFT, space, new WorldPoint(standing.x() + 200, standing.y(), standing.z()))));
        MinecraftServer server = server(players);
        start(server, fleet).stop();

        Path file = world.resolve("voidcraft/planets/arrivals.properties");
        assertTrue(Files.exists(file), "nobody was written down");
        Properties crew = new Properties();
        try (InputStream input = Files.newInputStream(file)) {
            crew.load(input);
        }
        assertEquals(Set.of(ABOARD.toString()), crew.stringPropertyNames());
        String[] written = crew.getProperty(ABOARD.toString()).split(",");
        assertEquals(ship.value(), Long.parseLong(written[0]));
        assertEquals(FEET.x(), Double.parseDouble(written[1]), 1e-6);
        assertEquals(FEET.y(), Double.parseDouble(written[2]), 1e-6);
        assertEquals(FEET.z(), Double.parseDouble(written[3]), 1e-6);
        assertEquals("voidcraft:space", written[4]);
        assertEquals("false", written[5], "she has not crossed without them yet");
    }

    /**
     * Seen live: placed aboard with nothing to keep them there, they were 383 blocks behind her seven seconds later,
     * before their client could tell her deck was there.
     */
    @Test
    void whoComesBackToAShipThatCrossedIsKeptAboardUntilTheirClientIsReady() throws IOException {
        FakeShipWorld fleet = new FakeShipWorld();
        ShipKey ship = fleet.addPlateShip(SPACE, new WorldPoint(150_900, 100, 4_250), 1.0);
        ServerLevel space = unmade(ServerLevel.class);
        ResourceKey<Level> key = ResourceKey.create(Registries.DIMENSION, new ResourceLocation("voidcraft", "space"));
        set(Level.class, space, "dimension", key);
        PlayerList players = unmade(DedicatedPlayerList.class);
        Returning returning = unmade(Returning.class);
        named(returning, ABOARD, space, new WorldPoint(177, 200, -2_453));
        set(PlayerList.class, players, "players", List.of(returning));
        set(PlayerList.class, players, "playersByUUID", Map.of(ABOARD, returning));
        MinecraftServer server = server(players);
        set(MinecraftServer.class, server, "levels", Map.of(key, space));
        Path file = world.resolve("voidcraft/planets/arrivals.properties");
        Files.createDirectories(file.getParent());
        Files.writeString(file, ABOARD + "=" + ship.value() + ",10.5,9,3.5,minecraft:overworld,true\n");
        PlanetRuntime runtime = start(server, fleet);
        List<String> kept = new ArrayList<>();
        runtime.useCrewReturn((player, on, feet) -> kept.add(player.getUUID() + " " + on.value() + " " + feet + " at "
                + player.position()));

        runtime.onJoin(returning);
        runtime.handleJoins();

        WorldPoint standing = ShipCrewCarrier.standingAt(fleet.frameOf(ship), FEET, returning.getEyeHeight());
        Vec3 there = new Vec3(standing.x(), standing.y(), standing.z());
        assertEquals(there, returning.position(), "placed aboard");
        assertEquals(List.of(ABOARD + " " + ship.value() + " " + FEET + " at " + there), kept);
        runtime.stop();
    }

    /** A player whose client is somewhere else: the server's copy goes where it is sent. */
    private static final class Returning extends ServerPlayer {

        private Returning(MinecraftServer server, ServerLevel level, GameProfile profile) {
            super(server, level, profile);
        }

        @Override
        public void teleportTo(ServerLevel level, double x, double y, double z, float yaw, float pitch) {
            set(Entity.class, this, "position", new Vec3(x, y, z));
        }

        @Override
        public void setDeltaMovement(double x, double y, double z) {
            // Whatever they moved with is gone.
        }
    }

    private PlanetRuntime start(MinecraftServer server, FakeShipWorld fleet) {
        return PlanetRuntime.start(server, over(fleet), new ComponentRegistry(new ComponentTypeCatalog()),
                unmade(PowerNetworkSystem.class), (body, tick) -> Optional.empty(), world);
    }

    private static MinecraftServer server(PlayerList players) {
        MinecraftServer server = unmade(DedicatedServer.class);
        set(MinecraftServer.class, server, "playerList", players);
        set(MinecraftServer.class, server, "worldData", Proxy.newProxyInstance(WorldData.class.getClassLoader(),
                new Class<?>[] {WorldData.class}, (self, method, args) -> new WorldOptions(1, false, false)));
        return server;
    }

    /** The ships there are, and no move of any. */
    private static ShipMoves over(FakeShipWorld fleet) {
        return (ShipMoves) Proxy.newProxyInstance(ShipMoves.class.getClassLoader(), new Class<?>[] {ShipMoves.class},
                (self, method, args) -> switch (method.getName()) {
                    case "locator" -> fleet.locator();
                    case "state" -> fleet.state();
                    case "blocks" -> fleet.blocks();
                    case "directory" -> fleet.directory();
                    default -> null;
                });
    }

    private static ServerPlayer player(UUID id, ServerLevel level, WorldPoint at) {
        ServerPlayer player = unmade(ServerPlayer.class);
        named(player, id, level, at);
        return player;
    }

    private static void named(ServerPlayer player, UUID id, ServerLevel level, WorldPoint at) {
        set(Entity.class, player, "uuid", id);
        set(Player.class, player, "gameProfile", new GameProfile(id, "crew" + id.getLeastSignificantBits()));
        set(Entity.class, player, "level", level);
        set(Entity.class, player, "position", new Vec3(at.x(), at.y(), at.z()));
    }

    /** An object of a class no server is there to construct: every field is zero until the test sets it. */
    private static <T> T unmade(Class<T> type) {
        try {
            return UnsafeAllocator.INSTANCE.newInstance(type);
        } catch (Exception failure) {
            throw new IllegalStateException("cannot make a " + type.getName(), failure);
        }
    }

    private static void set(Class<?> owner, Object target, String name, Object value) {
        try {
            Field field = owner.getDeclaredField(name);
            field.setAccessible(true);
            field.set(target, value);
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("cannot set " + owner.getName() + "." + name, failure);
        }
    }
}
