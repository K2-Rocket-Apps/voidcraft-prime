package dev.voidcraft.bootstrap.lifesupport;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.lifesupport.SpaceSuitItem;
import dev.voidcraft.adapter.fabric.lifesupport.SpaceSuitRegistrations;
import dev.voidcraft.adapter.vs.StandInEngine;
import dev.voidcraft.application.lifesupport.CrewAir;
import dev.voidcraft.bootstrap.engine.CrewedShips;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.model.atmosphere.CompartmentAtmosphereStatus;
import dev.voidcraft.model.atmosphere.CompartmentId;
import dev.voidcraft.model.atmosphere.CompartmentLookup;
import dev.voidcraft.model.lifesupport.VacuumExposure;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldVector;
import java.io.PrintStream;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.util.EnumMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.dedicated.DedicatedPlayerList;
import net.minecraft.server.dedicated.DedicatedServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import net.minecraft.tags.FluidTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Abilities;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * A suited player with their head under water, through the real {@link CrewLifeSupportHook} and the real suit items:
 * the suit's tank feeds them, where vanilla used to drown them with a full tank on their back.
 *
 * <p>The player and the level are stand-ins that answer only what the hook asks: where the head is, what is worn. What
 * vanilla does with the air bar each tick is the mixin's half and is not here. The suit's items need the registries
 * open, so this is tagged {@code registry} and runs in a JVM of its own in {@code ./gradlew registryTest}.
 */
@Tag("registry")
class SuitUnderWaterRegistrationTest {

    private static final int HALF = VacuumExposure.TANK_CAPACITY_TICKS / 2;

    @BeforeAll
    static void suitsAreRegistered() throws ReflectiveOperationException {
        PrintStream out = System.out;
        PrintStream err = System.err;
        try {
            SharedConstants.tryDetectVersion();
            Bootstrap.bootStrap();
            for (Registry<?> registry : BuiltInRegistries.REGISTRY) {
                setField(registry, "frozen", false);
            }
            setField(BuiltInRegistries.ITEM, "unregisteredIntrusiveHolders", new IdentityHashMap<>());
            SpaceSuitRegistrations.registerAll();
            for (Registry<?> registry : BuiltInRegistries.REGISTRY) {
                registry.freeze();
            }
        } finally {
            System.setOut(out);
            System.setErr(err);
        }
    }

    @Test
    @DisplayName("suited under water: the tank falls a tick a tick, the bar shows it, and nothing hurts")
    void theTankFeedsASuitedSwimmer() {
        Swimmer swimmer = Swimmer.suited(HALF);
        swimmer.headIn(Blocks.WATER);
        swimmer.live(100);
        assertEquals(HALF - 100, swimmer.tank(), "a hundred ticks under water take a hundred ticks of air");
        assertEquals(0, swimmer.hits);
        assertEquals(VacuumExposure.airSupply(HALF - 100, 300), swimmer.air, "the bar shows what the tank holds");
        assertTrue(swimmer.airWrites <= 8, "and is set only when it changes, not every tick: " + swimmer.airWrites);

        swimmer.headIn(Blocks.AIR);
        swimmer.live(20);
        assertTrue(swimmer.tank() > HALF - 100, "back in air it fills again");
    }

    @Test
    @DisplayName("when the tank runs out the hook lets go: no vacuum harm, and the bar is vanilla's to drown with")
    void anEmptyTankLeavesThemToVanilla() {
        Swimmer swimmer = Swimmer.suited(40);
        swimmer.headIn(Blocks.WATER);
        swimmer.live(200);
        assertEquals(0, swimmer.tank());
        assertEquals(0, swimmer.hits, "water is not vacuum");
        int written = swimmer.airWrites;
        swimmer.air = -15;
        swimmer.live(50);
        assertEquals(-15, swimmer.air, "nothing gives them breath back");
        assertEquals(written, swimmer.airWrites);
    }

    @Test
    @DisplayName("an open suit does not breathe from its tank under water, and water does not fill it")
    void anOpenSuitIsNoHelp() {
        Swimmer swimmer = Swimmer.suited(HALF);
        swimmer.worn.remove(EquipmentSlot.HEAD);
        swimmer.headIn(Blocks.WATER);
        swimmer.live(100);
        assertEquals(HALF, swimmer.tank());
        assertEquals(0, swimmer.airWrites, "vanilla's own breath is left alone");
        assertEquals(0, swimmer.hits);
    }

    @Test
    @DisplayName("a player water cannot drown spends none of the tank: an effect that breathes water, a bubble column")
    void whoVanillaDoesNotDrownSpendsNothing() {
        Swimmer gilled = Swimmer.suited(HALF);
        gilled.effect = MobEffects.WATER_BREATHING;
        gilled.headIn(Blocks.WATER);
        gilled.live(40);
        assertTrue(gilled.tank() >= HALF, "water breathing: " + gilled.tank());

        Swimmer inBubbles = Swimmer.suited(HALF);
        inBubbles.headIn(Blocks.BUBBLE_COLUMN);
        inBubbles.live(40);
        assertTrue(inBubbles.tank() >= HALF, "a bubble column: " + inBubbles.tank());
    }

    /** One of the ship interfaces on a server with no ship: nobody is aboard anything, and nothing touches a hull. */
    private static <T> T noShips(Class<T> port) {
        return port.cast(Proxy.newProxyInstance(port.getClassLoader(), new Class<?>[] {port}, (self, method, args) ->
                method.getReturnType() == Optional.class ? Optional.empty()
                        : method.getReturnType() == boolean.class ? (Object) false : null));
    }

    private static void setField(Object registry, String name, Object value) throws ReflectiveOperationException {
        Field field = MappedRegistry.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(registry, value);
    }

    /** One player on a server of their own, whose hook runs every tick. Never constructed. */
    private static final class Swimmer extends ServerPlayer {
        private MinecraftServer server;
        private Sea sea;
        private CrewLifeSupportHook hook;
        Map<EquipmentSlot, ItemStack> worn;
        MobEffect effect;
        int air;
        int airWrites;
        int hits;

        private Swimmer() {
            super(null, null, null);
        }

        static Swimmer suited(int tank) {
            Swimmer swimmer = StandInEngine.allocate(Swimmer.class);
            swimmer.sea = StandInEngine.allocate(Sea.class);
            swimmer.sea.head = Blocks.AIR.defaultBlockState();
            swimmer.air = 300;
            swimmer.worn = new EnumMap<>(EquipmentSlot.class);
            swimmer.worn.put(EquipmentSlot.HEAD, new ItemStack(SpaceSuitRegistrations.HELMET));
            swimmer.worn.put(EquipmentSlot.CHEST, new ItemStack(SpaceSuitRegistrations.SUIT));
            swimmer.worn.put(EquipmentSlot.LEGS, new ItemStack(SpaceSuitRegistrations.LEGGINGS));
            swimmer.worn.put(EquipmentSlot.FEET, new ItemStack(SpaceSuitRegistrations.BOOTS));
            SpaceSuitItem.setTankTicks(swimmer.worn.get(EquipmentSlot.CHEST), tank);
            StandInEngine.set(Entity.class, swimmer, "position", new Vec3(0.5, 60.0, 0.5));
            StandInEngine.set(Entity.class, swimmer, "eyeHeight", 1.62f);
            swimmer.setBoundingBox(new AABB(0.2, 60.0, 0.2, 0.8, 61.8, 0.8));

            swimmer.server = StandInEngine.allocate(DedicatedServer.class);
            PlayerList players = StandInEngine.allocate(DedicatedPlayerList.class);
            StandInEngine.set(PlayerList.class, players, "players", List.of(swimmer));
            StandInEngine.set(MinecraftServer.class, swimmer.server, "playerList", players);
            CrewAir air = new CrewAir(noShips(ShipStatePort.class), new CrewAir.Rooms() {
                @Override
                public Optional<CompartmentLookup> lookup(ShipKey ship) {
                    return Optional.empty();
                }

                @Override
                public Optional<CompartmentAtmosphereStatus> status(ShipKey ship, CompartmentId compartment) {
                    return Optional.empty();
                }
            });
            swimmer.hook = new CrewLifeSupportHook(noShips(CrewedShips.class), air, player -> true,
                    (ship, breaths) -> { }, at -> new WorldVector(0.0, 0.0, 0.0));
            return swimmer;
        }

        void headIn(Block block) {
            sea.head = block.defaultBlockState();
        }

        void live(int ticks) {
            for (int i = 0; i < ticks; i++) {
                hook.tick(server);
            }
            // What the hook holds reaches the item once a second; leaving writes the rest.
            hook.disconnect(this);
        }

        int tank() {
            return SpaceSuitItem.tankTicks(worn.get(EquipmentSlot.CHEST));
        }

        @Override
        public UUID getUUID() {
            return new UUID(0L, 1L);
        }

        @Override
        public Level level() {
            return sea;
        }

        @Override
        public ServerLevel serverLevel() {
            return sea;
        }

        @Override
        public boolean isSpectator() {
            return false;
        }

        @Override
        public boolean isCreative() {
            return false;
        }

        @Override
        public boolean isAlive() {
            return true;
        }

        @Override
        public boolean isInWater() {
            return !sea.head.getFluidState().isEmpty();
        }

        @Override
        public boolean isEyeInFluid(TagKey<Fluid> fluid) {
            return fluid.equals(FluidTags.WATER) && isInWater();
        }

        @Override
        public boolean hasEffect(MobEffect asked) {
            return asked == effect;
        }

        @Override
        public Abilities getAbilities() {
            return new Abilities();
        }

        @Override
        public ItemStack getItemBySlot(EquipmentSlot slot) {
            return worn.getOrDefault(slot, ItemStack.EMPTY);
        }

        @Override
        public int getMaxAirSupply() {
            return 300;
        }

        @Override
        public int getAirSupply() {
            return air;
        }

        @Override
        public void setAirSupply(int supply) {
            air = supply;
            airWrites++;
        }

        @Override
        public boolean hurt(DamageSource source, float amount) {
            hits++;
            return true;
        }
    }

    /** An overworld whose every cell holds the block the player's head is in. Never constructed. */
    private static final class Sea extends ServerLevel {
        private BlockState head;

        private Sea() {
            super(null, null, null, null, null, null, null, false, 0L, null, false, null);
        }

        @Override
        public ResourceKey<Level> dimension() {
            return Level.OVERWORLD;
        }

        @Override
        public BlockState getBlockState(BlockPos pos) {
            return head;
        }
    }
}
