package dev.voidcraft.adapter.fabric.gravity;

import dev.voidcraft.adapter.fabric.gravity.mixin.EntityDeckFrameAccessor;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageSources;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Abilities;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * A server's player and level with vanilla's own block and movement code in them and no server round them: made
 * without their constructors, with only what that code reads. Mixin is not there either, so the accessor is spelled
 * out.
 */
final class StagedCrew extends ServerPlayer implements EntityDeckFrameAccessor {

    /** What was done to them, and where they were in the world's eyes when it was. */
    record Harm(String what, Vec3 at) {
    }

    List<Harm> harms;
    Runnable whenHurt;

    private StagedCrew() {
        super(null, null, null);
    }

    static StagedCrew in(World world, Vec3 at) {
        StagedCrew crew = unmade(StagedCrew.class);
        crew.harms = new ArrayList<>();
        crew.whenHurt = () -> { };
        set(crew, "level", world);
        set(Player.class, crew, "abilities", new Abilities());
        set(crew, "dimensions", EntityDimensions.scalable(0.6F, 1.8F));
        crew.mainSupportingBlockPos = Optional.empty();
        crew.voidcraft$position(at);
        crew.voidcraft$blockPosition(BlockPos.containing(at));
        crew.voidcraft$box(new AABB(at.x - 0.3, at.y, at.z - 0.3, at.x + 0.3, at.y + 1.8, at.z + 0.3));
        crew.voidcraft$stuck(Vec3.ZERO);
        crew.setDeltaMovement(Vec3.ZERO);
        crew.setRemainingFireTicks(-20);
        return crew;
    }

    @Override
    public void jumpFromGround() {
        setDeltaMovement(0, 0.42 * voidcraft$blockJumpFactor(), 0);
    }

    /** As the game runs it: through {@code ServerPlayerDeckHurtMixin}. */
    @Override
    public boolean hurt(DamageSource source, float amount) {
        return DeckFrame.outside(this, () -> {
            harms.add(new Harm("hurt " + amount, position()));
            whenHurt.run();
            return true;
        });
    }

    @Override
    public boolean addEffect(MobEffectInstance effect, Entity source) {
        harms.add(new Harm(effect.getDescriptionId(), position()));
        return true;
    }

    @Override
    public boolean isInvulnerableTo(DamageSource source) {
        return false;
    }

    @Override
    public boolean fireImmune() {
        return false;
    }

    @Override
    public float getHealth() {
        return 20;
    }

    @Override
    public boolean isShiftKeyDown() {
        return false;
    }

    @Override
    public ItemStack getItemBySlot(EquipmentSlot slot) {
        return ItemStack.EMPTY;
    }

    @Override
    public Iterable<ItemStack> getArmorSlots() {
        return List.of();
    }

    @Override
    public void voidcraft$position(Vec3 position) {
        set(this, "position", position);
    }

    @Override
    public void voidcraft$blockPosition(BlockPos position) {
        set(this, "blockPosition", position);
    }

    @Override
    public void voidcraft$box(AABB box) {
        set(this, "bb", box);
    }

    @Override
    public void voidcraft$feetBlock(BlockState state) {
        set(this, "feetBlockState", state);
    }

    @Override
    public Vec3 voidcraft$stuck() {
        return (Vec3) get(this, "stuckSpeedMultiplier");
    }

    @Override
    public void voidcraft$stuck(Vec3 multiplier) {
        set(this, "stuckSpeedMultiplier", multiplier);
    }

    @Override
    public void voidcraft$checkInsideBlocks() {
        tryCheckInsideBlocks();
    }

    @Override
    public float voidcraft$blockSpeedFactor() {
        return getBlockSpeedFactor();
    }

    @Override
    public float voidcraft$blockJumpFactor() {
        return getBlockJumpFactor();
    }

    /** Air, and the blocks a test puts in it. */
    static final class World extends ServerLevel {

        private Map<BlockPos, BlockState> blocks;

        private World() {
            super(null, null, null, null, null, null, null, false, 0, null, false, null);
        }

        static World empty() {
            World world = unmade(World.class);
            world.blocks = new HashMap<>();
            return world;
        }

        void put(BlockPos at, Block block) {
            put(at, block.defaultBlockState());
        }

        void put(BlockPos at, BlockState state) {
            blocks.put(at.immutable(), state);
        }

        @Override
        public BlockState getBlockState(BlockPos at) {
            return blocks.getOrDefault(at, Blocks.AIR.defaultBlockState());
        }

        @Override
        public FluidState getFluidState(BlockPos at) {
            return getBlockState(at).getFluidState();
        }

        @Override
        public boolean hasChunk(int x, int z) {
            return true;
        }

        @Override
        public BlockGetter getChunkForCollisions(int x, int z) {
            return this;
        }

        @Override
        public int getMinBuildHeight() {
            return -64;
        }

        @Override
        public int getHeight() {
            return 384;
        }

        @Override
        public Difficulty getDifficulty() {
            return Difficulty.NORMAL;
        }

        @Override
        public DamageSources damageSources() {
            return unmade(DamageSources.class);
        }
    }

    static <T> T unmade(Class<T> type) {
        try {
            Field unsafe = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe");
            unsafe.setAccessible(true);
            return type.cast(unsafe.getType().getMethod("allocateInstance", Class.class)
                    .invoke(unsafe.get(null), type));
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private static Object get(Entity entity, String field) {
        try {
            return field(Entity.class, field).get(entity);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private static void set(Entity entity, String field, Object value) {
        set(Entity.class, entity, field, value);
    }

    private static void set(Class<?> owner, Entity entity, String field, Object value) {
        try {
            field(owner, field).set(entity, value);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private static Field field(Class<?> owner, String name) throws ReflectiveOperationException {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }
}
