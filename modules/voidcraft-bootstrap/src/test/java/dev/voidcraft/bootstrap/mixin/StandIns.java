package dev.voidcraft.bootstrap.mixin;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.VoxelShape;

/** The classes the crew's mixins call, writing down what they are called with. Reset by each test. */
public final class StandIns {

    /** What was called, in order: the method and its arguments. */
    static final List<List<Object>> CALLS = new ArrayList<>();
    /** What the next question is answered with. */
    static boolean answer;

    private StandIns() {
    }

    private static boolean called(Object... call) {
        CALLS.add(java.util.Arrays.asList(call));
        return answer;
    }

    /** For {@code VsHeldCrew}. */
    public static final class HeldCrew {

        public static void dropped(Entity crew, Entity item) {
            called("dropped", crew, item);
        }

        public static void launched(Entity crew, Entity projectile) {
            called("launched", crew, projectile);
        }

        public static void save(ServerPlayer player, CompoundTag tag) {
            called("save", player, tag);
        }

        public static void load(ServerPlayer player, CompoundTag tag) {
            called("load", player, tag);
        }

        public static void shipsMoved(MinecraftServer server) {
            called("shipsMoved", server);
        }
    }

    /** For {@code VsCrossingHold}. */
    public static final class CrossingHold {

        public static boolean holds(Level level, BlockPos position) {
            return called("holds", level, position);
        }

        public static boolean holds(Level level, long chunk) {
            return called("holds", level, chunk);
        }
    }

    /** For {@code VsShipObstruction}. */
    public static final class ShipObstruction {

        public static boolean obstructed(Level level, Entity except, VoxelShape shape) {
            return called("obstructed", level, except, shape);
        }
    }

    /** For {@code VsShotPath}. */
    public static final class ShotPath {

        public static BlockHitResult clip(Level level, ClipContext way, Entity shot, Supplier<BlockHitResult> asked) {
            called("clip", level, way, shot);
            return asked.get();
        }
    }

    /** For {@code HeldCrewTravel}. */
    public static final class HeldTravel {

        public boolean travel(ServerPlayer player) {
            return called("travel", player);
        }

        public static boolean takeOff(ServerPlayer player, net.minecraft.world.phys.Vec3 step) {
            return called("takeOff", player, step);
        }

        public static void jump(ServerPlayer player, Runnable vanilla) {
            called("jump", player);
            vanilla.run();
        }
    }

    /** For {@code DeckFrame}. */
    public static final class Frame {

        public static Object outside(Entity entity, Supplier<Object> happening) {
            called("outside", entity);
            return happening.get();
        }
    }
}
