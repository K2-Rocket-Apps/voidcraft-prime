package dev.voidcraft.adapter.fabric.client.appearance;

import dev.voidcraft.model.space.BlockCell;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.Level;

/**
 * The two corners the player marked with the tool's left-click and sneak-left-click. They are this client's own
 * until the panel sends a request; the server re-reads every block of the box between them.
 */
public final class AppearanceCorners {

    private static BlockCell first;
    private static BlockCell second;
    private static Level host;
    private static Level storage;

    private AppearanceCorners() {
    }

    /**
     * Marks a corner, and says so above the hotbar.
     *
     * @param level where the block is stored
     * @param pos the block
     * @param isSecond whether it is the second corner
     */
    public static void mark(Level level, BlockPos pos, boolean isSecond) {
        Minecraft client = Minecraft.getInstance();
        if (client.level == null || client.player == null) {
            return;
        }
        use(level);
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
     * @param level where the block is stored
     * @param cell the new first corner, or null
     */
    static void setFirst(Level level, BlockCell cell) {
        use(level);
        first = cell;
    }

    /**
     * @param level where the block is stored
     * @param cell the new second corner, or null
     */
    static void setSecond(Level level, BlockCell cell) {
        use(level);
        second = cell;
    }

    /** A second hull can have the same dimension key and exactly the same cells. */
    private static void use(Level level) {
        Level world = Minecraft.getInstance().level;
        if (world != host || storage != level) {
            clear();
            host = world;
            storage = level;
        }
    }

    /** @return the shared level of the marked cells, or null if the host has changed */
    static Level level() {
        return current() ? storage : null;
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
        storage = null;
        host = null;
    }

    private static boolean current() {
        Minecraft client = Minecraft.getInstance();
        if (host != client.level) {
            clear();
        }
        return host != null;
    }
}
