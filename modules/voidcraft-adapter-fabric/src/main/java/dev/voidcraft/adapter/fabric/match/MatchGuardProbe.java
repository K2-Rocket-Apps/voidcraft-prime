package dev.voidcraft.adapter.fabric.match;

import com.mojang.brigadier.CommandDispatcher;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;
import net.fabricmc.fabric.api.entity.FakePlayer;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.BucketItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Issue #314's live check of {@link MatchBlockGuard} (ADR-0123 D5): a server-side player tries each change the guard
 * refuses, through the engine's own entry points, so the real Fabric callbacks and mixins decide and not a test
 * double of them.
 *
 * <ul>
 *   <li><b>break</b>: {@code ServerPlayerGameMode.destroyBlock}, where {@code PlayerBlockBreakEvents.BEFORE} fires,
 *       the call a player's finished dig ends in;
 *   <li><b>place</b>: {@code ServerPlayerGameMode.useItemOn} with stone on the solid block's top face, which runs
 *       {@code UseBlockCallback} and then {@code BlockItem.place} ({@code BlockItemPlaceMixin});
 *   <li><b>pour</b>: {@code BucketItem.emptyContents} with water, the method {@code BucketItemEmptyMixin} guards
 *       and the one both a player's bucket and a dispenser end in;
 *   <li><b>fire</b>: {@code useItemOn} with flint and steel on the top face ({@code UseBlockCallback}).
 * </ul>
 *
 * <p>Each answers {@code REFUSED} when nothing changed and {@code CHANGED} when the block did, and a change is put
 * back, as is what the probe set up itself. A control target outside the arena must answer {@code CHANGED} to all
 * four, or the refusals elsewhere prove nothing. The player sneaks, so a click never uses the block it lands on (a
 * console stays shut). Developer command only; server thread only.
 */
public final class MatchGuardProbe {

    /** The line prefix the smoke script reads. */
    public static final String PREFIX = "GUARDPROBE";

    /**
     * One place to probe.
     *
     * @param label the name the result lines carry
     * @param level its level
     * @param solid a block the player acts on; the cell above it is where a placement, fluid or fire would go
     * @param prepare whether the probe may set its own stone at {@code solid} and air above it first: true for world
     *     cells, false for a ship's own block, whose top block and the air over it are found, not made
     */
    public record Target(String label, ServerLevel level, BlockPos solid, boolean prepare) {

        public Target {
            Objects.requireNonNull(label, "label");
            Objects.requireNonNull(level, "level");
            Objects.requireNonNull(solid, "solid");
        }
    }

    private MatchGuardProbe() {
    }

    /**
     * Registers {@code /voidcraftdev match guardprobe}, behind the developer flag and permission level 4 like the rest
     * of {@code /voidcraftdev}. Each result line goes to the caller and to the server log.
     *
     * @param dispatcher the server's dispatcher
     * @param targets where to probe now: the arena, the control cell and every match ship
     */
    public static void register(CommandDispatcher<CommandSourceStack> dispatcher,
            Supplier<List<Target>> targets) {
        Objects.requireNonNull(targets, "targets");
        dispatcher.register(Commands.literal("voidcraftdev")
                .requires(source -> source.hasPermission(4))
                .then(Commands.literal("match").then(Commands.literal("guardprobe").executes(context -> {
                    List<Target> now = targets.get();
                    if (now.isEmpty()) {
                        context.getSource().sendFailure(Component.literal(PREFIX + " no match runtime to probe"));
                        return 0;
                    }
                    for (Target target : now) {
                        for (String line : run(target)) {
                            context.getSource().sendSuccess(() -> Component.literal(line), true);
                        }
                    }
                    context.getSource().sendSuccess(() -> Component.literal(PREFIX + " done"), true);
                    return 1;
                }))));
    }

    /**
     * Runs every attempt at one target.
     *
     * @param target where
     * @return one line per attempt, {@code GUARDPROBE <label> <attempt> REFUSED|CHANGED|SKIPPED <detail>}
     */
    public static List<String> run(Target target) {
        ServerLevel level = target.level();
        BlockPos solid = target.solid();
        BlockPos above = solid.above();
        List<String> lines = new ArrayList<>();
        BlockState foundSolid = level.getBlockState(solid);
        BlockState foundAbove = level.getBlockState(above);
        if (target.prepare()) {
            level.setBlockAndUpdate(solid, Blocks.STONE.defaultBlockState());
            level.setBlockAndUpdate(above, Blocks.AIR.defaultBlockState());
        }
        try {
            attempt(target, lines);
        } finally {
            if (target.prepare()) {
                // What the probe set is not left in the world: the arena's reset verifies it is as it was (ADR-0124).
                restore(level, solid, foundSolid);
                restore(level, above, foundAbove);
            }
        }
        return lines;
    }

    private static void attempt(Target target, List<String> lines) {
        ServerLevel level = target.level();
        BlockPos solid = target.solid();
        BlockPos above = solid.above();
        String where = " at " + solid.toShortString() + " in " + level.dimension().location();
        if (level.getBlockState(solid).isAir() || !level.getBlockState(above).isAir()) {
            lines.add(PREFIX + " " + target.label() + " all SKIPPED no solid block with air above" + where);
            return;
        }
        FakePlayer player = FakePlayer.get(level);
        player.setGameMode(GameType.SURVIVAL);
        player.setShiftKeyDown(true);
        player.moveTo(above.getX() + 0.5, above.getY() + 1.0, above.getZ() + 0.5, 0.0F, 90.0F);
        BlockHitResult top = new BlockHitResult(Vec3.atCenterOf(solid).add(0.0, 0.5, 0.0), Direction.UP, solid,
                false);

        BlockState before = level.getBlockState(solid);
        player.gameMode.destroyBlock(solid);
        lines.add(line(target, "break", !level.getBlockState(solid).equals(before), where));
        restore(level, solid, before);

        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.STONE));
        player.gameMode.useItemOn(player, level, player.getMainHandItem(), InteractionHand.MAIN_HAND, top);
        lines.add(line(target, "place", !level.getBlockState(above).isAir(), where));
        restore(level, above, Blocks.AIR.defaultBlockState());

        BucketItem bucket = (BucketItem) Items.WATER_BUCKET;
        bucket.emptyContents(player, level, above, top);
        lines.add(line(target, "pour", !level.getBlockState(above).isAir(), where));
        restore(level, above, Blocks.AIR.defaultBlockState());

        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.FLINT_AND_STEEL));
        player.gameMode.useItemOn(player, level, player.getMainHandItem(), InteractionHand.MAIN_HAND, top);
        lines.add(line(target, "fire", !level.getBlockState(above).isAir(), where));
        restore(level, above, Blocks.AIR.defaultBlockState());

        player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
    }

    private static String line(Target target, String attempt, boolean changed, String where) {
        return PREFIX + " " + target.label() + " " + attempt + " " + (changed ? "CHANGED" : "REFUSED") + where;
    }

    private static void restore(ServerLevel level, BlockPos pos, BlockState state) {
        if (!level.getBlockState(pos).equals(state)) {
            level.setBlockAndUpdate(pos, state);
        }
    }
}
