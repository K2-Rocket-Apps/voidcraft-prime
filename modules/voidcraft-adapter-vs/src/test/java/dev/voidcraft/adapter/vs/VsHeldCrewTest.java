package dev.voidcraft.adapter.vs;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.domain.gravity.CrewFooting;
import dev.voidcraft.model.space.ModelPoint;
import java.io.PrintStream;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.DoubleTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.dedicated.DedicatedServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.entity.EntityInLevelCallback;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4d;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.valkyrienskies.core.api.ships.QueryableShipData;
import org.valkyrienskies.core.api.ships.Ship;
import org.valkyrienskies.core.api.world.ServerShipWorld;
import org.valkyrienskies.mod.api.VsApi;

/**
 * Where on her deck somebody a ship's field holds is taken to stand, at logout and when a block is put there, and
 * where they are when they log in again.
 */
class VsHeldCrewTest {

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

    private static final double EYE_HEIGHT = 1.62;
    private static final Vector3d FEET = new Vector3d(1_000_003.5, 65, 1_000_000.5);
    private static final long SHIP = 6;
    private static final ResourceKey<Level> SPACE =
            ResourceKey.create(Registries.DIMENSION, new ResourceLocation("voidcraft", "space"));
    private static final Vec3 LOGGED_OUT = new Vec3(150_903.23, 102.01, 4_255.55);

    /** Whom the hook was told to keep aboard: the ship and their feet on her. */
    private final List<Object> kept = new ArrayList<>();

    /** Her pose when she is this far along at 100 m/s, turned and rolled. */
    private static Matrix4d pose(double seconds) {
        return new Matrix4d().translate(120 + 100 * seconds, 80, -40).rotateY(0.7).rotateZ(0.5)
                .translate(-1_000_000.5, -64, -1_000_000.5);
    }

    private static Vector3d eyes(Matrix4d shipToWorld) {
        return shipToWorld.transformPosition(new Vector3d(FEET).add(0, EYE_HEIGHT, 0));
    }

    @Test
    void theyStandWhereTheServerLastAcceptedNotWhereSheHasFlownFromSince() {
        // Seen live: the player's copy was placed by one pose of hers, and the save read it through the next.
        CrewFooting accepted = new CrewFooting(7, Optional.of(new ModelPoint(FEET.x, FEET.y, FEET.z)));
        Vector3d feet = VsHeldCrew.feet(accepted, pose(1 / 60.0).invert(), eyes(pose(0)), EYE_HEIGHT);
        assertEquals(0, feet.distance(FEET), 1e-6, "blocks from where they stand on her deck");
    }

    @Test
    void whenTheServerHasAcceptedNothingTheirPlaceInTheWorldDecides() {
        Vector3d feet = VsHeldCrew.feet(new CrewFooting(7, Optional.empty()), pose(0).invert(), eyes(pose(0)),
                EYE_HEIGHT);
        assertEquals(0, feet.distance(FEET), 1e-6, "their feet hang under their eyes along her up");
    }

    /** Seen live: a mate took her down to the planet, and they came back at her place there, in space. */
    @ParameterizedTest(name = "held by her field: {0}")
    @ValueSource(booleans = {true, false})
    void whoseShipHasLeftForAnotherWorldWakesWhereTheyWereSaved(boolean held) {
        ServerPlayer player = returning(SPACE, Level.OVERWORLD, held);
        assertEquals(LOGGED_OUT, player.position());
        assertEquals(List.of(), kept);
    }

    @Test
    void whoseShipIsInTheWorldTheyWereSavedInStandsOnHerDeck() {
        for (ResourceKey<Level> world : List.of(SPACE, Level.OVERWORLD)) {
            kept.clear();
            ServerPlayer player = returning(world, world, true);
            Vector3d eyes = new Vector3d(player.getX(), player.getY() + EYE_HEIGHT, player.getZ());
            assertEquals(0, eyes.distance(eyes(pose(0))), 1e-3, "blocks from their place on her, in " + world);
            assertEquals(List.of(SHIP, new ModelPoint(FEET.x, FEET.y, FEET.z)), kept);
        }
    }

    /**
     * A player saved aboard and loaded again, as vanilla does it: in the Overworld, whatever world they were saved in,
     * with that world set only afterwards. What Valkyrien Skies does with the ship's id is spelled out; the rest is
     * ours.
     */
    private ServerPlayer returning(ResourceKey<Level> savedIn, ResourceKey<Level> shipIn, boolean held) {
        Ship ship = StandInEngine.answering(Ship.class, Map.of("getId", SHIP, "getShipToWorld", pose(0),
                "getChunkClaimDimension", "engine's " + shipIn.location()));
        QueryableShipData<?> known = (QueryableShipData<?>) Proxy.newProxyInstance(
                QueryableShipData.class.getClassLoader(), new Class<?>[] {QueryableShipData.class},
                (self, method, args) -> method.getName().equals("getById") && args[0].equals(SHIP) ? ship : null);
        ServerShipWorld ships = StandInEngine.answering(ServerShipWorld.class, Map.of("getAllShips", known));
        MinecraftServer server = StandInEngine.allocate(DedicatedServer.class);
        StandInEngine.set(MinecraftServer.class, server, "levels",
                Map.of(Level.OVERWORLD, level(Level.OVERWORLD), SPACE, level(SPACE)));
        CompoundTag tag = new CompoundTag();
        ListTag at = new ListTag();
        at.add(DoubleTag.valueOf(LOGGED_OUT.x));
        at.add(DoubleTag.valueOf(LOGGED_OUT.y));
        at.add(DoubleTag.valueOf(LOGGED_OUT.z));
        tag.put("Pos", at);
        tag.putString("Dimension", savedIn.location().toString());
        tag.putLong("LastShipId", SHIP);
        tag.putDouble("RelativeShipX", FEET.x);
        tag.putDouble("RelativeShipY", FEET.y);
        tag.putDouble("RelativeShipZ", FEET.z);
        if (held) {
            tag.putBoolean("voidcraft:on_deck", true);
        }
        ServerPlayer player = StandInEngine.allocate(ServerPlayer.class);
        StandInEngine.set(ServerPlayer.class, player, "server", server);
        StandInEngine.set(Entity.class, player, "level", server.getLevel(Level.OVERWORLD));
        StandInEngine.set(Entity.class, player, "dimensions", EntityDimensions.scalable(0.6F, 1.8F));
        StandInEngine.set(Entity.class, player, "eyeHeight", (float) EYE_HEIGHT);
        StandInEngine.set(Entity.class, player, "position", LOGGED_OUT);
        StandInEngine.set(Entity.class, player, "blockPosition", BlockPos.ZERO);
        StandInEngine.set(Entity.class, player, "chunkPosition", ChunkPos.ZERO);
        StandInEngine.set(Entity.class, player, "levelCallback", EntityInLevelCallback.NULL);
        Vector3d hers = pose(0).transformPosition(new Vector3d(FEET));
        player.setPos(hers.x, hers.y, hers.z);
        VsHeldCrew.heldBy(one -> Optional.empty(), one -> { },
                (one, aboard, feet) -> kept.addAll(List.of(aboard, feet)));
        try (StandInEngine engine = StandInEngine.install((VsApi) Proxy.newProxyInstance(
                VsApi.class.getClassLoader(), new Class<?>[] {VsApi.class}, (self, method, args) ->
                        switch (method.getName()) {
                            case "getServerShipWorld", "getShipWorld" -> ships;
                            case "getDimensionId" -> "engine's " + ((Level) args[0]).dimension().location();
                            default -> null;
                        }))) {
            VsHeldCrew.load(player, tag);
        } finally {
            VsHeldCrew.clear();
        }
        return player;
    }

    private static ServerLevel level(ResourceKey<Level> world) {
        ServerLevel level = StandInEngine.allocate(ServerLevel.class);
        StandInEngine.set(Level.class, level, "dimension", world);
        return level;
    }
}
