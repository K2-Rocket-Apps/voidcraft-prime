package dev.voidcraft.bootstrap.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.google.gson.internal.UnsafeAllocator;
import com.mojang.authlib.GameProfile;
import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.bootstrap.engine.ShipMoves;
import dev.voidcraft.bootstrap.presentation.WarpCoilProjection;
import dev.voidcraft.bootstrap.presentation.WarpCoreProjection;
import dev.voidcraft.bootstrap.shipmove.ShipCrewCarrier;
import dev.voidcraft.domain.warp.WarpJournal;
import dev.voidcraft.domain.warp.WarpRecord;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.persistence.warp.WarpSaveCodec;
import java.io.IOException;
import java.io.PrintStream;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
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
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** ADR-0171 D6: who logged out aboard a ship is put back aboard her if she has warped since, wherever she is by then. */
class WarpRejoinTest {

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
    private static final DimensionKey GROUND = new DimensionKey("minecraft", "overworld");
    private static final ModelPoint FEET = new ModelPoint(10.5, 9, 3.5);
    private static final UUID WHO = new UUID(0, 1);

    @TempDir
    private Path world;

    /** She warped to a planet and was taken down to it: her place is over the ground, not at those numbers in space. */
    @Test
    void whoComesBackToAShipThatWarpedAndThenLandedIsPutAboardHerThere() throws IOException {
        assertEquals("minecraft:overworld", rejoined(GROUND).in);
    }

    /** She flies on at once, and their client takes a second or more to be told of her deck. */
    @Test
    void whoIsPutAboardIsKeptThereUntilTheirClientIsReady() throws IOException {
        Returning player = rejoined(SPACE);
        assertEquals("voidcraft:space", player.in);
        assertEquals(List.of(FEET + " at " + player.position()), kept);
    }

    private final List<String> kept = new ArrayList<>();

    /** Somebody back in the game aboard a ship that made a warp move while they were away and is in {@code now}. */
    private Returning rejoined(DimensionKey now) throws IOException {
        return rejoined(now, false);
    }

    @Test
    void aNewerPlanetPlacementWinsEvenWhenSheIsBackInSpace() throws IOException {
        Returning player = rejoined(SPACE, true);
        assertEquals(List.of(), kept);
        assertEquals(new Vec3(100, 101, 102), player.position());
    }

    private Returning rejoined(DimensionKey now, boolean planet) throws IOException {
        FakeShipWorld fleet = new FakeShipWorld();
        ShipKey ship = fleet.addPlateShip(now, new WorldPoint(150_900, 100, 4_250), 1.0);
        Path file = world.resolve("voidcraft/warp/warp.dat");
        Files.createDirectories(file.getParent());
        Files.write(file, WarpSaveCodec.encode(new WarpSaveCodec.Saved(0, List.of(new WarpSaveCodec.ShipEntry(
                WarpRecord.idle(ship), new WarpJournal(ship, 1, WarpJournal.Stage.NONE, -1, Optional.empty(), 2))),
                List.of(new WarpJournal.CrewRecord(WHO, ship, FEET.x(), FEET.y(), FEET.z(), 0)))));
        ServerLevel space = level(SPACE);
        Returning player = unmade(Returning.class);
        set(Entity.class, player, "uuid", WHO);
        set(Player.class, player, "gameProfile", new GameProfile(WHO, "crew"));
        set(Entity.class, player, "level", space);
        PlayerList players = unmade(DedicatedPlayerList.class);
        set(PlayerList.class, players, "playersByUUID", Map.of(WHO, player));
        MinecraftServer server = unmade(DedicatedServer.class);
        set(MinecraftServer.class, server, "playerList", players);
        set(MinecraftServer.class, server, "levels", Map.of(key(SPACE), space, key(GROUND), level(GROUND)));
        ShipMoves ships = (ShipMoves) Proxy.newProxyInstance(ShipMoves.class.getClassLoader(),
                new Class<?>[] {ShipMoves.class}, (self, method, args) -> switch (method.getName()) {
                    case "state" -> fleet.state();
                    case "directory" -> fleet.directory();
                    default -> null;
                });
        WarpRuntime runtime = WarpRuntime.start(server, ships, unmade(WarpCoilProjection.class),
                unmade(WarpCoreProjection.class), unmade(WarpRuntime.Sources.class), world,
                WarpConfig.defaults());
        runtime.useCrewReturn((one, aboard, feet) -> kept.add(feet + " at " + one.position()));

        set(Entity.class, player, "position", new Vec3(100, 101, 102));
        runtime.onJoin(player);
        if (planet) {
            runtime.planetReturned(player);
        }
        runtime.placeRejoined();
        if (planet) {
            return player;
        }
        assertEquals(now.namespace() + ":" + now.path(), player.in, "in her actual dimension");

        WorldPoint standing = ShipCrewCarrier.standingAt(fleet.frameOf(ship), FEET, player.getEyeHeight());
        assertEquals(new Vec3(standing.x(), standing.y(), standing.z()), player.position(), "on her deck");
        return player;
    }

    /** A player whose client is somewhere else: the server's copy goes where it is sent. */
    private static final class Returning extends ServerPlayer {

        private String in;

        private Returning(MinecraftServer server, ServerLevel level, GameProfile profile) {
            super(server, level, profile);
        }

        @Override
        public void teleportTo(ServerLevel level, double x, double y, double z, float yaw, float pitch) {
            in = level.dimension().location().toString();
            set(Entity.class, this, "position", new Vec3(x, y, z));
        }

        @Override
        public void setDeltaMovement(double x, double y, double z) {
            // Whatever they moved with is gone.
        }
    }

    private static ResourceKey<Level> key(DimensionKey dimension) {
        return ResourceKey.create(Registries.DIMENSION,
                new ResourceLocation(dimension.namespace(), dimension.path()));
    }

    private static ServerLevel level(DimensionKey dimension) {
        ServerLevel level = unmade(ServerLevel.class);
        set(Level.class, level, "dimension", key(dimension));
        return level;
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
