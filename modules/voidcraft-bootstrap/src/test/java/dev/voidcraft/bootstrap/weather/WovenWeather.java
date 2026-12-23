package dev.voidcraft.bootstrap.weather;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.internal.UnsafeAllocator;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.voidcraft.adapter.fabric.client.space.SpaceMotesRenderer;
import dev.voidcraft.adapter.fabric.space.SpaceDimension;
import dev.voidcraft.client.space.SpaceMotes;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Proxy;
import java.lang.reflect.Type;
import java.lang.reflect.WildcardType;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.function.Predicate;
import net.minecraft.SharedConstants;
import net.minecraft.client.Camera;
import net.minecraft.client.GraphicsStatus;
import net.minecraft.client.Minecraft;
import net.minecraft.client.OptionInstance;
import net.minecraft.client.Options;
import net.minecraft.client.ParticleStatus;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.protocol.Packet;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.dedicated.DedicatedPlayerList;
import net.minecraft.server.dedicated.DedicatedServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.players.PlayerList;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.valueproviders.ConstantInt;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeGenerationSettings;
import net.minecraft.world.level.biome.BiomeSpecialEffects;
import net.minecraft.world.level.biome.MobSpawnSettings;
import net.minecraft.world.level.dimension.BuiltinDimensionTypes;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.storage.ServerLevelData;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4d;
import org.joml.primitives.AABBi;

/**
 * The questions {@link WeatherMixinRegistrationTest} asks. Fabric's class loader loads this class, so every game class
 * it names has all mixins in it.
 *
 * <p>No server or client runs. The worlds, the server and the renderer are the real classes, made without their
 * constructors and given only what the asked method reads; what a method would do to a screen or a player it reaches
 * instead as a {@link Reached}. The one ship is a stand-in for Valkyrien Skies' own ship list, whose blocks lie in the
 * shipyard and are drawn at the height each question gives.
 */
public final class WovenWeather {

    static {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static final ResourceKey<Level> EARTH = Level.OVERWORLD;
    private static final ResourceKey<Level> LUNA = world("luna");
    private static final ResourceKey<Level> MARS = world("mars");
    private static final List<ResourceKey<Level>> DRY = List.of(SpaceDimension.LEVEL, LUNA, MARS);

    /** A block of the ship's, far out in the shipyard, 128 up in it. */
    private static final BlockPos ON_DECK = new BlockPos(28_672_005, 128, 12_290_005);

    /** So warm that what falls is still rain, not snow, at y 1,000. */
    private static final Biome WARM_RAIN = new Biome.BiomeBuilder().hasPrecipitation(true).temperature(2.0f)
            .downfall(1.0f).mobSpawnSettings(MobSpawnSettings.EMPTY)
            .generationSettings(BiomeGenerationSettings.EMPTY).specialEffects(new BiomeSpecialEffects.Builder()
                    .fogColor(0).waterColor(0).waterFogColor(0).skyColor(0).build()).build();

    /** Above y 400 nothing falls over Earth. */
    private static final int[] ABOVE_THE_CLOUDS = {400, 450, 500, 1_000, 5_000};

    private WovenWeather() {
    }

    /** Space, Luna and Mars with their share of Earth's storm: the cycle must leave their own rain level alone. */
    public static void noWeatherCycleElsewhere() throws ReflectiveOperationException {
        ServerWorld earth = serverWorld(EARTH, players(new ArrayList<>()));
        cycle(earth);
        assertTrue(earth.getRainLevel(1.0f) > 0.0f, "it begins to rain on Earth, or this tests nothing");
        for (ResourceKey<Level> world : DRY) {
            ServerWorld dry = serverWorld(world, players(new ArrayList<>()));
            cycle(dry);
            assertEquals(0.0f, dry.getRainLevel(1.0f), "rain in " + world.location());
            assertEquals(0.0f, dry.getThunderLevel(1.0f), "thunder in " + world.location());
        }
    }

    /** What a world's constructor does with the shared weather it finds. */
    public static void worldsWithoutWeatherStartDry() throws ReflectiveOperationException {
        List<ResourceKey<Level>> startedWet = new ArrayList<>();
        Operation<Void> prepareWeather = arguments -> {
            startedWet.add(((Level) arguments[0]).dimension());
            return null;
        };
        for (ResourceKey<Level> world : List.of(EARTH, Level.NETHER, SpaceDimension.LEVEL, LUNA, MARS)) {
            ServerWorld started = serverWorld(world, null);
            woven(ServerLevel.class, "startDry").invoke(started, started, prepareWeather);
        }
        assertEquals(List.of(EARTH, Level.NETHER), startedWet, "the worlds that take on the server's weather");
    }

    /** Rain begins over Earth: who is told. */
    public static void rainIsToldToItsOwnWorld() throws ReflectiveOperationException {
        List<String> told = new ArrayList<>();
        ServerWorld earth = serverWorld(EARTH, players(told));
        earth.rain(0.195f);
        assertFalse(earth.isRaining());
        cycle(earth);
        assertTrue(earth.isRaining(), "the rain began in this tick");
        assertFalse(told.isEmpty(), "somebody is told");
        assertTrue(told.stream().allMatch(EARTH.location().toString()::equals), "only Earth's players: " + told);
    }

    /** The method that draws falling rain and snow turns the light layer on first, unless nothing falls. */
    public static void nothingIsDrawnAboveTheClouds() throws ReflectiveOperationException {
        LevelRenderer renderer = rendererOver(EARTH);
        LightTexture light = blank(ReachedLight.class);
        Method draw = method(LevelRenderer.class, "renderSnowAndRain", LightTexture.class, float.class, double.class,
                double.class, double.class);
        for (int y : new int[] {-60, 250, 300, 399}) {
            assertThrows(Reached.class, () -> call(draw, renderer, light, 1.0f, 8.0, y, 8.0), "it is drawn at y " + y);
        }
        for (int y : ABOVE_THE_CLOUDS) {
            assertDoesNotThrow(() -> call(draw, renderer, light, 1.0f, 8.0, y, 8.0), "nothing is drawn at y " + y);
        }
    }

    /** The method that makes the splashes and the sound looks for the ground first, unless nothing falls. */
    public static void nothingSplashesAboveTheClouds() throws ReflectiveOperationException {
        LevelRenderer renderer = rendererOver(EARTH);
        Method land = method(LevelRenderer.class, "tickRain", Camera.class);
        for (int y : new int[] {-60, 250, 300, 350}) {
            assertThrows(Reached.class, () -> call(land, renderer, cameraAt(y)), "it lands at y " + y);
        }
        for (int y : ABOVE_THE_CLOUDS) {
            assertDoesNotThrow(() -> call(land, renderer, cameraAt(y)), "nothing lands at y " + y);
        }
    }

    /** Snow layers and filling cauldrons, asked for a block of the world and for a ship's deck at two heights. */
    public static void aShipAboveTheCloudsStaysClean() throws ReflectiveOperationException {
        ServerWorld earth = serverWorld(EARTH, null);
        assertTrue(snowsAt(earth, new BlockPos(8, 100, 8)) && rainsAt(earth, new BlockPos(8, 100, 8)),
                "Earth's own ground");
        shipOver(earth, 200);
        assertTrue(snowsAt(earth, ON_DECK) && rainsAt(earth, ON_DECK), "her deck at y 200");
        shipOver(earth, 700);
        assertFalse(snowsAt(earth, ON_DECK), "snow on her deck at y 700");
        assertFalse(rainsAt(earth, ON_DECK), "rain on her deck at y 700");
    }

    /** What puts out a fire, soaks a wolf and lets a trident fly: rain on a block that sees the sky. */
    public static void rainWetsNothingAboveTheClouds() throws ReflectiveOperationException {
        ServerWorld earth = serverWorld(EARTH, null);
        earth.rain(1.0f);
        for (int y : new int[] {100, 250, 300, 399}) {
            assertTrue(earth.isRainingAt(new BlockPos(8, y, 8)), "it rains on a player at y " + y);
        }
        for (int y : ABOVE_THE_CLOUDS) {
            assertFalse(earth.isRainingAt(new BlockPos(8, y, 8)), "it rains on a player at y " + y);
        }
        shipOver(earth, 200);
        assertTrue(earth.isRainingAt(ON_DECK), "it rains on her deck at y 200");
        shipOver(earth, 700);
        assertFalse(earth.isRainingAt(ON_DECK), "it rains on her deck at y 700");
    }

    /** The two numbers Minecraft draws the Sun and its moon with. */
    public static void eachWorldsOwnSunAndMoon() throws ReflectiveOperationException {
        for (ResourceKey<Level> world : List.of(EARTH, SpaceDimension.LEVEL, LUNA, MARS)) {
            LevelRenderer renderer = rendererOver(world);
            float sun = (float) woven(LevelRenderer.class, "sunFromHere").invoke(renderer, 30.0f);
            float moon = (float) woven(LevelRenderer.class, "moonFromHere").invoke(renderer, 20.0f);
            assertEquals(world == MARS ? 30.0f / 1.524f : 30.0f, sun, 1.0e-3f, "the Sun over " + world.location());
            assertEquals(world == LUNA || world == MARS ? 0.0f : 20.0f, moon, "Earth's moon over " + world.location());
        }
    }

    /** The motes the renderer would draw, by where they hang. */
    public static void noDustIndoors() throws ReflectiveOperationException {
        ClientWorld space = clientWorld(SpaceDimension.LEVEL);
        Vec3 eye = new Vec3(5.5, 500.0, 5.5);
        Predicate<SpaceMotes.Mote> east = mote -> eye.x + mote.x() >= 10.0 && eye.x + mote.x() < 25.0;
        shipDrawnAt(null);
        List<SpaceMotes.Mote> open = dust(space, eye);
        assertTrue(open.stream().anyMatch(east), "there is dust to the east in the open, or this tests nothing");
        space.roofFrom = 10;
        List<SpaceMotes.Mote> besideARoom = dust(space, eye);
        assertFalse(besideARoom.stream().anyMatch(east), "dust under the roof");
        assertTrue(besideARoom.stream().anyMatch(east.negate()), "the rest of the dust is still drawn");
        space.roofFrom = Integer.MAX_VALUE;
        shipDrawnAt(new Vec3(17.5, 500.0, 5.5));
        List<SpaceMotes.Mote> besideAShip = dust(space, eye);
        assertFalse(besideAShip.stream().anyMatch(east), "dust in her hold");
        assertTrue(besideAShip.stream().anyMatch(east.negate()), "the rest of the dust is still drawn beside her");
        shipDrawnAt(null);
    }

    private static List<SpaceMotes.Mote> dust(ClientWorld space, Vec3 eye) {
        return SpaceMotesRenderer.outdoors(space, eye, 0.0, 0.0, 0.0, false);
    }

    private static boolean snowsAt(ServerWorld level, BlockPos pos) throws ReflectiveOperationException {
        Operation<Boolean> cold = arguments -> true;
        return (boolean) woven(ServerLevel.class, "snowUnderTheClouds").invoke(level, null, level, pos, cold);
    }

    private static boolean rainsAt(ServerWorld level, BlockPos pos) throws ReflectiveOperationException {
        Operation<Biome.Precipitation> rain = arguments -> Biome.Precipitation.RAIN;
        return woven(ServerLevel.class, "rainUnderTheClouds").invoke(level, null, pos, rain)
                == Biome.Precipitation.RAIN;
    }

    private static void cycle(ServerWorld level) throws ReflectiveOperationException {
        method(ServerLevel.class, "advanceWeatherCycle").invoke(level);
    }

    // Worlds, a server and a client that hold only what is asked of them.

    private static ResourceKey<Level> world(String path) {
        return ResourceKey.create(Registries.DIMENSION, new ResourceLocation("voidcraft", path));
    }

    /** A world of a server on which it rains and thunders, whose own rain has not begun. */
    private static ServerWorld serverWorld(ResourceKey<Level> key, PlayerList players)
            throws ReflectiveOperationException {
        ServerWorld level = blank(ServerWorld.class);
        level.key = key;
        level.type = skyLit();
        level.rules = new GameRules();
        level.rules.getRule(GameRules.RULE_WEATHER_CYCLE).set(false, null);
        Object shared = answering(ServerLevelData.class, Map.of("isRaining", true, "isThundering", true));
        set(Level.class, level, "levelData", shared);
        set(ServerLevel.class, level, "serverLevelData", shared);
        DedicatedServer server = blank(DedicatedServer.class);
        set(MinecraftServer.class, server, "playerList", players);
        set(ServerLevel.class, level, "server", server);
        return level;
    }

    private static ClientWorld clientWorld(ResourceKey<Level> key) throws ReflectiveOperationException {
        ClientWorld level = blank(ClientWorld.class);
        level.key = key;
        level.type = skyLit();
        level.roofFrom = Integer.MAX_VALUE;
        level.rain(1.0f);
        return level;
    }

    /** The renderer of a client that stands in a world where it rains. */
    private static LevelRenderer rendererOver(ResourceKey<Level> key) throws ReflectiveOperationException {
        Minecraft client = client();
        client.level = clientWorld(key);
        LevelRenderer renderer = blank(LevelRenderer.class);
        set(LevelRenderer.class, renderer, "minecraft", client);
        set(LevelRenderer.class, renderer, "level", client.level);
        return renderer;
    }

    private static Minecraft client() throws ReflectiveOperationException {
        Minecraft client = Minecraft.getInstance();
        if (client == null) {
            client = blank(Minecraft.class);
            Options options = blank(Options.class);
            set(Options.class, options, "graphicsMode", option(GraphicsStatus.FANCY));
            set(Options.class, options, "particles", option(ParticleStatus.ALL));
            set(Minecraft.class, client, "options", options);
            set(Minecraft.class, null, "instance", client);
        }
        return client;
    }

    private static Object option(Object value) throws ReflectiveOperationException {
        Object option = blank(OptionInstance.class);
        set(OptionInstance.class, option, "value", value);
        return option;
    }

    private static Camera cameraAt(int y) throws ReflectiveOperationException {
        Camera camera = blank(Camera.class);
        set(Camera.class, camera, "position", new Vec3(8.0, y, 8.0));
        return camera;
    }

    private static PlayerList players(List<String> told) throws ReflectiveOperationException {
        Players players = blank(Players.class);
        players.told = told;
        return players;
    }

    private static DimensionType skyLit() {
        return new DimensionType(OptionalLong.empty(), true, false, false, true, 1.0, true, false, -64, 384, 384,
                BlockTags.INFINIBURN_OVERWORLD, BuiltinDimensionTypes.OVERWORLD_EFFECTS, 0.0f,
                new DimensionType.MonsterSettings(false, true, ConstantInt.of(0), 0));
    }

    // One ship, in the list Valkyrien Skies keeps for the server and in the one it keeps for the client.

    /** Puts {@link #ON_DECK} at a height over Earth. */
    private static void shipOver(ServerWorld level, int y) throws ReflectiveOperationException {
        Matrix4d shipToWorld = new Matrix4d().translate(8, y, 8)
                .translate(-ON_DECK.getX() - 0.5, -ON_DECK.getY() - 0.5, -ON_DECK.getZ() - 0.5);
        Field ships = fieldOf(MinecraftServer.class, "VsiServerShipWorld");
        ships.set(level.getServer(), answering(ships.getType(), Map.of("isChunkInShipyard", true, "getAllShips",
                Map.of("getByChunkPos", Map.of("getTransform", Map.of("getShipToWorld", shipToWorld))))));
    }

    /** Draws a 15 x 60 x 60 hull with its middle at a point of the client's world, or none. */
    private static void shipDrawnAt(Vec3 middle) throws ReflectiveOperationException {
        Field ships = fieldOf(Minecraft.class, "VsiClientShipWorld");
        List<Object> loaded = new ArrayList<>();
        if (middle != null) {
            BlockPos low = ON_DECK;
            Matrix4d worldToShip = new Matrix4d().translate(low.getX() + 7.5, low.getY() + 30.0, low.getZ() + 30.0)
                    .translate(-middle.x, -middle.y, -middle.z);
            Type each = element(ships.getType().getMethod("getLoadedShips").getGenericReturnType());
            loaded.add(answering((Class<?>) each, Map.of("getId", 1L,
                    "getShipAABB", new AABBi(low.getX(), low.getY(), low.getZ(), low.getX() + 15, low.getY() + 60,
                            low.getZ() + 60),
                    "getChunkClaimDimension", "minecraft:dimension:voidcraft:space",
                    "getRenderTransform", Map.of("getWorldToShip", worldToShip))));
        }
        ships.set(client(), answering(ships.getType(), Map.of("getLoadedShips", Map.of("iterator", loaded))));
    }

    /** The {@code T} of a {@code Ships<T>} or a {@code Ships<? extends T>}. */
    private static Type element(Type ships) {
        Type each = ((ParameterizedType) ships).getActualTypeArguments()[0];
        return each instanceof WildcardType wildcard ? wildcard.getUpperBounds()[0] : each;
    }

    /**
     * Something that answers the named questions and no others. An answer that is a map stands for another such thing,
     * of the type its question returns; a list asked for its iterator gives a new one each time.
     */
    @SuppressWarnings("unchecked")
    private static Object answering(Class<?> type, Map<String, Object> answers) {
        return Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, (self, question, arguments) -> {
            Object answer = answers.get(question.getName());
            if (answer instanceof Map<?, ?> further) {
                return answering(question.getReturnType(), (Map<String, Object>) further);
            }
            if (answer instanceof List<?> list) {
                return list.iterator();
            }
            if (answer == null && question.getReturnType() != void.class) {
                throw new AssertionError("not asked for in this test: " + question);
            }
            return answer;
        });
    }

    // Reflection.

    private static <T> T blank(Class<T> type) {
        try {
            return UnsafeAllocator.INSTANCE.newInstance(type);
        } catch (Exception e) {
            throw new AssertionError(type.getName(), e);
        }
    }

    private static void set(Class<?> owner, Object target, String name, Object value)
            throws ReflectiveOperationException {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    /** The one field of a type that a mixin added. */
    private static Field fieldOf(Class<?> owner, String type) {
        for (Field field : owner.getDeclaredFields()) {
            if (field.getType().getSimpleName().equals(type)) {
                field.setAccessible(true);
                return field;
            }
        }
        throw new AssertionError("no " + type + " in " + owner);
    }

    /** One of Voidcraft's own handlers, by the name it has in its mixin. */
    private static Method woven(Class<?> target, String handler) {
        for (Method method : target.getDeclaredMethods()) {
            if (method.getName().endsWith("voidcraft$" + handler)) {
                method.setAccessible(true);
                return method;
            }
        }
        throw new AssertionError("voidcraft$" + handler + " is not woven into " + target.getName());
    }

    private static Method method(Class<?> owner, String name, Class<?>... parameters)
            throws ReflectiveOperationException {
        Method method = owner.getDeclaredMethod(name, parameters);
        method.setAccessible(true);
        return method;
    }

    private static void call(Method method, Object target, Object... arguments) throws Throwable {
        try {
            method.invoke(target, arguments);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }

    /** The asked method got as far as drawing, or as looking for the ground. */
    private static final class Reached extends RuntimeException {
        private static final long serialVersionUID = 1L;
    }

    /** A light layer nothing may turn on unless something falls. */
    private static final class ReachedLight extends LightTexture {
        private ReachedLight() {
            super(null, null);
        }

        @Override
        public void turnOnLightLayer() {
            throw new Reached();
        }
    }

    private static final class Players extends DedicatedPlayerList {
        private List<String> told;

        private Players() {
            super(null, null, null);
        }

        @Override
        public void broadcastAll(Packet<?> packet) {
            told.add("everybody");
        }

        @Override
        public void broadcastAll(Packet<?> packet, ResourceKey<Level> dimension) {
            told.add(dimension.location().toString());
        }
    }

    private static final class ServerWorld extends ServerLevel {
        private ResourceKey<Level> key;
        private DimensionType type;
        private GameRules rules;

        private ServerWorld() {
            super(null, null, null, null, null, null, null, false, 0L, null, false, null);
        }

        private void rain(float amount) {
            oRainLevel = amount;
            rainLevel = amount;
        }

        @Override
        public ResourceKey<Level> dimension() {
            return key;
        }

        @Override
        public DimensionType dimensionType() {
            return type;
        }

        @Override
        public GameRules getGameRules() {
            return rules;
        }

        @Override
        public boolean canSeeSky(BlockPos pos) {
            return true;
        }

        @Override
        public BlockPos getHeightmapPos(Heightmap.Types types, BlockPos pos) {
            return pos;
        }

        @Override
        public Holder<Biome> getBiome(BlockPos pos) {
            return Holder.direct(WARM_RAIN);
        }
    }

    private static final class ClientWorld extends ClientLevel {
        private ResourceKey<Level> key;
        private DimensionType type;
        /** Everything east of this is under a roof at the top of the world. */
        private int roofFrom;

        private ClientWorld() {
            super(null, null, null, null, 0, 0, null, null, false, 0L);
        }

        private void rain(float amount) {
            oRainLevel = amount;
            rainLevel = amount;
        }

        @Override
        public ResourceKey<Level> dimension() {
            return key;
        }

        @Override
        public DimensionType dimensionType() {
            return type;
        }

        @Override
        public int getHeight(Heightmap.Types types, int x, int z) {
            return x >= roofFrom ? 640 : -384;
        }

        @Override
        public BlockPos getHeightmapPos(Heightmap.Types types, BlockPos pos) {
            throw new Reached();
        }
    }
}
