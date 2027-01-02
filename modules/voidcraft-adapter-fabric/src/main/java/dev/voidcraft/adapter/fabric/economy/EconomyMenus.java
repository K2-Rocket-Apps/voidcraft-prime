package dev.voidcraft.adapter.fabric.economy;

import java.util.function.BiConsumer;
import java.util.function.Consumer;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.ItemStack;

/**
 * The economy's screens are vanilla chest screens driven from the server, so a client needs nothing of its own to
 * use them and can send nothing but slot clicks.
 */
public final class EconomyMenus {

    private EconomyMenus() {
    }

    /**
     * A chest the player puts stacks into; closing it sells what the server buys and hands back the rest.
     *
     * @param onClose given the player and the container when it closes
     */
    public static void openSell(ServerPlayer player, Component title, BiConsumer<ServerPlayer, Container> onClose) {
        player.openMenu(new SimpleMenuProvider((id, inventory, p) -> new SellMenu(id, inventory,
                new SimpleContainer(54), onClose), title));
    }

    /**
     * A read-only chest: every click on it, or on the player's own inventory below it, is swallowed and the client
     * resynchronized, so nothing can be taken from it; a click on one of its own slots is handed to {@code click}.
     *
     * @param rows 1 to 6
     * @param fill lays out the display
     * @param click given the slot index clicked
     */
    public static void openDisplay(ServerPlayer player, Component title, int rows, Consumer<Container> fill,
            BiConsumer<ServerPlayer, Integer> click) {
        SimpleContainer container = new SimpleContainer(rows * 9);
        fill.accept(container);
        player.openMenu(new SimpleMenuProvider((id, inventory, p) -> new DisplayMenu(type(rows), id, inventory,
                container, rows, click), title));
    }

    private static MenuType<ChestMenu> type(int rows) {
        return switch (rows) {
            case 1 -> MenuType.GENERIC_9x1;
            case 2 -> MenuType.GENERIC_9x2;
            case 3 -> MenuType.GENERIC_9x3;
            case 4 -> MenuType.GENERIC_9x4;
            case 5 -> MenuType.GENERIC_9x5;
            default -> MenuType.GENERIC_9x6;
        };
    }

    /** The sell chest. */
    static final class SellMenu extends ChestMenu {
        private final Container container;
        private final BiConsumer<ServerPlayer, Container> onClose;
        private boolean closed;

        SellMenu(int id, net.minecraft.world.entity.player.Inventory inventory, Container container,
                BiConsumer<ServerPlayer, Container> onClose) {
            super(MenuType.GENERIC_9x6, id, inventory, container, 6);
            this.container = container;
            this.onClose = onClose;
        }

        @Override
        public void removed(Player player) {
            super.removed(player);
            if (!closed && player instanceof ServerPlayer server) {
                closed = true;
                onClose.accept(server, container);
            }
        }
    }

    /** A chest nothing can be taken from. */
    static final class DisplayMenu extends ChestMenu {
        private final int size;
        private final BiConsumer<ServerPlayer, Integer> click;

        DisplayMenu(MenuType<ChestMenu> type, int id, net.minecraft.world.entity.player.Inventory inventory,
                Container container, int rows, BiConsumer<ServerPlayer, Integer> click) {
            super(type, id, inventory, container, rows);
            this.size = rows * 9;
            this.click = click;
        }

        @Override
        public void clicked(int slot, int button, ClickType type, Player player) {
            setCarried(ItemStack.EMPTY);
            sendAllDataToRemote();
            if (player instanceof ServerPlayer server && slot >= 0 && slot < size && type == ClickType.PICKUP) {
                click.accept(server, slot);
            }
        }

        @Override
        public ItemStack quickMoveStack(Player player, int slot) {
            return ItemStack.EMPTY;
        }

        @Override
        public boolean canTakeItemForPickAll(ItemStack stack, net.minecraft.world.inventory.Slot slot) {
            return false;
        }
    }
}
