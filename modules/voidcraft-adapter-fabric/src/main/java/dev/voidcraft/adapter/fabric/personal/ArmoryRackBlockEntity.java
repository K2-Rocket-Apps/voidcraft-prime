package dev.voidcraft.adapter.fabric.personal;

import dev.voidcraft.model.personal.ArmoryRackPort;
import dev.voidcraft.model.personal.PersonalEnergyMath;
import dev.voidcraft.model.personal.PersonalWeaponState;
import dev.voidcraft.model.personal.PersonalWeaponTuning;
import net.fabricmc.fabric.api.screenhandler.v1.ExtendedScreenHandlerFactory;
import net.minecraft.core.BlockPos;
import net.minecraft.core.NonNullList;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.ContainerHelper;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerData;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/**
 * What a phaser armory rack holds, and what it last drew (ADR-0149). Six slots, each a phaser or an energy cell.
 *
 * <p>The rack charges only from its ship's network: {@link FabricArmoryRacks} answers the domain's
 * {@link ArmoryRackPort} with how many slots want charge, one watt each, and then hands over what was served, which
 * becomes {@link ArmoryRackPort#MILLI_EU_PER_WATT_TICK} a watt-tick in the cells, slot by slot. A rack on no ship, or
 * on a ship that does not serve it, keeps what it holds as it was. Its contents travel with the ship's chunks and are
 * saved with them like a chest's.
 */
public final class ArmoryRackBlockEntity extends BlockEntity implements Container, ExtendedScreenHandlerFactory {

    /** Slots a rack holds. */
    public static final int SLOTS = 6;

    /** Ticks between the client copies sent while something charges. */
    private static final int SYNC_INTERVAL_TICKS = 20;

    private final NonNullList<ItemStack> items = NonNullList.withSize(SLOTS, ItemStack.EMPTY);
    private int servedWatts;
    private int demandedWatts;
    private long lastServedTick = Long.MIN_VALUE;
    private long lastDeliveryTick = Long.MIN_VALUE;
    private boolean onShip;
    private long lastSync;

    private final ContainerData data = new ContainerData() {
        @Override
        public int get(int index) {
            return switch (index) {
                case 0 -> onShip ? 1 : 0;
                case 1 -> servedWatts;
                case 2 -> demandedWatts;
                default -> 0;
            };
        }

        @Override
        public void set(int index, int value) {
        }

        @Override
        public int getCount() {
            return 3;
        }
    };

    public ArmoryRackBlockEntity(BlockPos pos, BlockState state) {
        super(PersonalCombatRegistrations.rackBlockEntityType(), pos, state);
    }

    /** @return the status words a menu shows: on a ship, watts served, watts wanted */
    public ContainerData data() {
        return data;
    }

    /**
     * Watts the rack wants this tick: one for each phaser or cell that is not full.
     *
     * @param now the server tick
     * @return watts
     */
    public int demandWatts(long now) {
        onShip = true;
        lastDeliveryTick = now;
        int wanted = 0;
        for (ItemStack stack : items) {
            if (needsCharge(stack, now)) {
                wanted += ArmoryRackPort.WATTS_PER_SLOT;
            }
        }
        demandedWatts = wanted;
        return wanted;
    }

    /**
     * Stores what the ship served.
     *
     * @param served watts served this tick
     * @param now the server tick
     */
    public void deliver(int served, long now) {
        onShip = true;
        lastDeliveryTick = now;
        servedWatts = served;
        if (served <= 0) {
            return;
        }
        lastServedTick = now;
        int left = served;
        boolean changed = false;
        for (int slot = 0; slot < SLOTS && left > 0; slot++) {
            ItemStack stack = items.get(slot);
            if (!needsCharge(stack, now)) {
                continue;
            }
            left -= ArmoryRackPort.WATTS_PER_SLOT;
            long offered = ArmoryRackPort.MILLI_EU_PER_WATT_TICK * ArmoryRackPort.WATTS_PER_SLOT;
            if (stack.getItem() instanceof PhaserItem phaser) {
                PersonalWeaponTuning tuning = phaser.tuning();
                PersonalWeaponState before = PersonalWeaponStacks.read(stack, tuning, now);
                PersonalWeaponStacks.write(stack, PersonalEnergyMath.chargeCell(before, tuning, offered, now));
            } else if (stack.getItem() instanceof ProjectorItem) {
                ProjectorItem.charge(stack, offered, now);
            } else if (stack.getItem() instanceof EnergyCellItem cell) {
                PersonalWeaponTuning tuning = PersonalWeaponTuning.forFamily(cell.family());
                PersonalWeaponStacks.setCellCharge(stack, Math.min(tuning.cellCapacityMilli(),
                        PersonalWeaponStacks.cellCharge(stack, tuning) + offered));
            } else if (stack.getItem() instanceof dev.voidcraft.adapter.fabric.transporter.CommunicatorItem
                    && now % dev.voidcraft.adapter.fabric.transporter.CommunicatorItem.RACK_TICKS_PER_CHARGE == 0) {
                // Plan section 5.10: a communicator's cell refills at the ship's armory rack, a recall a second.
                dev.voidcraft.adapter.fabric.transporter.CommunicatorItem.recharge(stack, 1);
            }
            changed = true;
        }
        if (changed) {
            setChanged();
            if (now - lastSync >= SYNC_INTERVAL_TICKS) {
                lastSync = now;
                sync();
            }
        }
    }

    /**
     * @param now the server tick
     * @return true when the ship powered this rack within the last second
     */
    public boolean charging(long now) {
        return lastServedTick != Long.MIN_VALUE && now - lastServedTick <= 20;
    }

    /**
     * Forgets that it is on a ship when nothing asked for a while (it was carried off one, or its ship stopped).
     *
     * @param now the server tick
     */
    public void expire(long now) {
        if (onShip && now - lastDeliveryTick > 40) {
            onShip = false;
            servedWatts = 0;
            demandedWatts = 0;
        }
    }

    private static boolean needsCharge(ItemStack stack, long now) {
        if (stack.getItem() instanceof PhaserItem phaser) {
            PersonalWeaponTuning tuning = phaser.tuning();
            PersonalWeaponState state = PersonalWeaponStacks.read(stack, tuning, now);
            return state.cellInstalled() && state.cellMilli() < tuning.cellCapacityMilli();
        }
        if (stack.getItem() instanceof ProjectorItem) {
            return ProjectorItem.needsCharge(stack, now);
        }
        if (stack.getItem() instanceof EnergyCellItem cell) {
            PersonalWeaponTuning tuning = PersonalWeaponTuning.forFamily(cell.family());
            return PersonalWeaponStacks.cellCharge(stack, tuning) < tuning.cellCapacityMilli();
        }
        if (stack.getItem() instanceof dev.voidcraft.adapter.fabric.transporter.CommunicatorItem) {
            return stack.getDamageValue() > 0;
        }
        return false;
    }

    /**
     * @param stack a stack
     * @return true for anything a rack holds: a phaser, a cell, or a transporter communicator (plan section 5.10)
     */
    public static boolean accepts(ItemStack stack) {
        return stack.getItem() instanceof ProjectorItem
                || stack.getItem() instanceof PhaserItem || stack.getItem() instanceof EnergyCellItem
                || stack.getItem() instanceof dev.voidcraft.adapter.fabric.transporter.CommunicatorItem;
    }

    /** Sends the contents to the clients that draw the rack. */
    public void sync() {
        if (level != null && !level.isClientSide) {
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 3);
        }
    }

    @Override
    protected void saveAdditional(CompoundTag tag) {
        super.saveAdditional(tag);
        ContainerHelper.saveAllItems(tag, items, true);
    }

    @Override
    public void load(CompoundTag tag) {
        super.load(tag);
        items.replaceAll(ignored -> ItemStack.EMPTY);
        ContainerHelper.loadAllItems(tag, items);
    }

    @Override
    public CompoundTag getUpdateTag() {
        CompoundTag tag = new CompoundTag();
        ContainerHelper.saveAllItems(tag, items, true);
        return tag;
    }

    @Override
    public Packet<ClientGamePacketListener> getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    @Override
    public int getContainerSize() {
        return SLOTS;
    }

    @Override
    public boolean isEmpty() {
        return items.stream().allMatch(ItemStack::isEmpty);
    }

    @Override
    public ItemStack getItem(int slot) {
        return items.get(slot);
    }

    @Override
    public ItemStack removeItem(int slot, int amount) {
        ItemStack removed = ContainerHelper.removeItem(items, slot, amount);
        if (!removed.isEmpty()) {
            setChanged();
            sync();
        }
        return removed;
    }

    @Override
    public ItemStack removeItemNoUpdate(int slot) {
        return ContainerHelper.takeItem(items, slot);
    }

    @Override
    public void setItem(int slot, ItemStack stack) {
        items.set(slot, stack);
        if (stack.getCount() > getMaxStackSize()) {
            stack.setCount(getMaxStackSize());
        }
        setChanged();
        sync();
    }

    @Override
    public int getMaxStackSize() {
        return 1;
    }

    @Override
    public boolean canPlaceItem(int slot, ItemStack stack) {
        return accepts(stack);
    }

    @Override
    public boolean stillValid(Player player) {
        return PersonalCombatRegistrations.withinReach(player, this);
    }

    @Override
    public void clearContent() {
        items.clear();
    }

    @Override
    public Component getDisplayName() {
        return Component.translatable("block.voidcraft.phaser_armory");
    }

    @Override
    public AbstractContainerMenu createMenu(int id, Inventory inventory, Player player) {
        return new ArmoryRackMenu(id, inventory, this, data);
    }

    @Override
    public void writeScreenOpeningData(ServerPlayer player, FriendlyByteBuf buf) {
        buf.writeBlockPos(worldPosition);
    }
}
