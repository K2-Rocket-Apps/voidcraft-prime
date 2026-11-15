package dev.voidcraft.adapter.fabric.client.appearance;

import dev.voidcraft.model.space.BlockCell;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;

/**
 * The two corners the player marked with the tool's left-click and sneak-left-click. They are this client's own
 * until the panel sends a request; the server re-reads every block of the box between them.
 */
public final class AppearanceCorners {

    private static BlockCell first;
    private static BlockCell second;
    private static ResourceKey<Level> dimension;

    private AppearanceCorners() {
    }

    /**
     * Marks a corner, and says so above the hotbar.
     *
     * @param pos the block
     * @param isSecond whether it is the second corner
     */
    public static void mark(BlockPos pos, boolean isSecond) {
        Minecraft client = Minecraft.getInstance();
        if (client.level == null || client.player == null) {
            return;
        }
        if (dimension != null && dimension != client.level.dimension()) {
            first = null;
            second = null;
        }
        dimension = client.level.dimension();
        BlockCell cell = new BlockCell(pos.getX(), pos.getY(), pos.getZ());
        if (cell.equals(isSecond ? second : first)) {
            return;
        }
        if (isSecond) {
            second = cell;
        } else {
            first = cell;
        }
        client.player.displayClientMessage(Component.translatable(
                isSecond ? "voidcraft.appearance.corner_b" : "voidcraft.appearance.corner_a",
                pos.getX(), pos.getY(), pos.getZ()), true);
    }

    /**
     * @param cell the new first corner, or null
     */
    static void setFirst(BlockCell cell) {
        first = cell;
        rememberDimension();
    }

    /**
     * @param cell the new second corner, or null
     */
    static void setSecond(BlockCell cell) {
        second = cell;
        rememberDimension();
    }

    private static void rememberDimension() {
        Minecraft client = Minecraft.getInstance();
        if (client.level != null) {
            dimension = client.level.dimension();
        }
    }

    /** @return the first corner in the player's current level, or null */
    public static BlockCell first() {
        return current() ? first : null;
    }

    /** @return the second corner in the player's current level, or null */
    public static BlockCell second() {
        return current() ? second : null;
    }

    /** Forgets both corners. */
    public static void clear() {
        first = null;
        second = null;
        dimension = null;
    }

    private static boolean current() {
        Minecraft client = Minecraft.getInstance();
        return client.level != null && client.level.dimension() == dimension;
    }
}
