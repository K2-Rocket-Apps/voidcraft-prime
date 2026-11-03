package dev.voidcraft.adapter.fabric.personal;

import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerData;
import net.minecraft.world.inventory.SimpleContainerData;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

/**
 * The armory rack's menu (ADR-0149): its six slots, which take only phasers and cells, the player's inventory, and
 * three status words (on a ship, watts served, watts wanted) the server keeps current.
 */
public final class ArmoryRackMenu extends AbstractContainerMenu {

    /** Left edge of the rack's slots. */
    public static final int RACK_X = 35;

    /** Top edge of the rack's slots. */
    public static final int RACK_Y = 38;

    /** Top edge of the player's inventory. */
    public static final int INVENTORY_Y = 96;

    private final Container rack;
    private final ContainerData data;

    ArmoryRackMenu(int id, Inventory inventory, Container rack, ContainerData data) {
        super(PersonalCombatRegistrations.rackMenuType(), id);
        checkContainerSize(rack, ArmoryRackBlockEntity.SLOTS);
        this.rack = rack;
        this.data = data;
        rack.startOpen(inventory.player);
        for (int slot = 0; slot < ArmoryRackBlockEntity.SLOTS; slot++) {
            addSlot(new Slot(rack, slot, RACK_X + slot * 18, RACK_Y) {
                @Override
                public boolean mayPlace(ItemStack stack) {
                    return ArmoryRackBlockEntity.accepts(stack);
                }

                @Override
                public int getMaxStackSize() {
                    return 1;
                }
            });
        }
        for (int row = 0; row < 3; row++) {
            for (int column = 0; column < 9; column++) {
                addSlot(new Slot(inventory, column + row * 9 + 9, 8 + column * 18, INVENTORY_Y + row * 18));
            }
        }
        for (int column = 0; column < 9; column++) {
            addSlot(new Slot(inventory, column, 8 + column * 18, INVENTORY_Y + 58));
        }
        addDataSlots(data);
    }

    /**
     * The client's copy.
     *
     * @param id the window id
     * @param inventory the client's inventory
     * @param buf the opening data: the rack's position
     * @return the menu
     */
    public static ArmoryRackMenu client(int id, Inventory inventory, FriendlyByteBuf buf) {
        BlockPos ignored = buf.readBlockPos();
        return new ArmoryRackMenu(id, inventory, new SimpleContainer(ArmoryRackBlockEntity.SLOTS),
                new SimpleContainerData(3));
    }

    /** @return true when the rack stands on a ship that asked it for its demand recently */
    public boolean onShip() {
        return data.get(0) != 0;
    }

    /** @return watts served last tick */
    public int servedWatts() {
        return data.get(1);
    }

    /** @return watts wanted last tick */
    public int demandedWatts() {
        return data.get(2);
    }

    @Override
    public boolean stillValid(Player player) {
        return rack.stillValid(player);
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        Slot slot = slots.get(index);
        if (!slot.hasItem()) {
            return ItemStack.EMPTY;
        }
        ItemStack stack = slot.getItem();
        ItemStack copy = stack.copy();
        int rackEnd = ArmoryRackBlockEntity.SLOTS;
        if (index < rackEnd) {
            if (!moveItemStackTo(stack, rackEnd, slots.size(), true)) {
                return ItemStack.EMPTY;
            }
        } else if (!ArmoryRackBlockEntity.accepts(stack) || !moveItemStackTo(stack, 0, rackEnd, false)) {
            return ItemStack.EMPTY;
        }
        if (stack.isEmpty()) {
            slot.setByPlayer(ItemStack.EMPTY);
        } else {
            slot.setChanged();
        }
        return copy;
    }

    @Override
    public void removed(Player player) {
        super.removed(player);
        rack.stopOpen(player);
    }
}
