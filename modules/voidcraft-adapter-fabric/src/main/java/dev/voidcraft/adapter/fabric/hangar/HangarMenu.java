package dev.voidcraft.adapter.fabric.hangar;

import dev.voidcraft.application.hangar.HangarControl;
import dev.voidcraft.model.hangar.HangarAction;
import dev.voidcraft.model.hangar.HangarBayState;
import dev.voidcraft.model.hangar.HangarCraftKind;
import dev.voidcraft.model.hangar.HangarFault;
import dev.voidcraft.model.hangar.HangarPanel;
import dev.voidcraft.model.hangar.HangarResponse;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.fabricmc.fabric.api.screenhandler.v1.ExtendedScreenHandlerFactory;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.DataSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

/**
 * A hangar console's panel (ADR-0076).
 *
 * <p>The server's menu keeps the panel it offered and the console it was opened on. A button id is
 * only an index into the panel's actions, so the one thing a client can say is "the second action
 * you showed me"; the hangar control then re-checks everything the action depends on against
 * authoritative state. The bay's state is sent to the client as one synchronised number, so an open
 * panel follows a launch or recovery as it runs; everything else on it is as of opening.
 */
public final class HangarMenu extends AbstractContainerMenu {

    private final BlockPos pos;
    private final HangarPanel panel;
    private final Level level;
    private final DataSlot state;

    private HangarMenu(int syncId, BlockPos pos, HangarPanel panel, Level level, DataSlot state) {
        super(HangarRegistrations.menuType(), syncId);
        this.pos = pos;
        this.panel = panel;
        this.level = level;
        this.state = addDataSlot(state);
    }

    /**
     * What opens a console's panel for one player.
     *
     * @param pos where the level stores the console
     * @param panel the panel the hangar control composed
     * @return the menu factory
     */
    static ExtendedScreenHandlerFactory factory(BlockPos pos, HangarPanel panel) {
        return new ExtendedScreenHandlerFactory() {
            @Override
            public void writeScreenOpeningData(ServerPlayer target, FriendlyByteBuf buf) {
                write(buf, pos, panel);
            }

            @Override
            public Component getDisplayName() {
                return Component.translatable("screen.voidcraft.hangar.title");
            }

            @Override
            public AbstractContainerMenu createMenu(int syncId, Inventory inventory, Player opener) {
                return new HangarMenu(syncId, pos, panel, opener.level(), liveState(opener.level(), pos, panel));
            }
        };
    }

    /**
     * The client's menu, from what the server wrote when it opened it.
     *
     * @param syncId the sync id
     * @param inventory the player's inventory
     * @param buf the opening data
     * @return the menu
     */
    static HangarMenu client(int syncId, Inventory inventory, FriendlyByteBuf buf) {
        BlockPos pos = buf.readBlockPos();
        String bay = buf.readUtf(HangarPanel.MAX_LINE_LENGTH);
        HangarCraftKind kind =
                HangarCraftKind.values()[Math.floorMod(buf.readVarInt(), HangarCraftKind.values().length)];
        HangarBayState bayState =
                HangarBayState.values()[Math.floorMod(buf.readVarInt(), HangarBayState.values().length)];
        int actions = Math.min(buf.readVarInt(), kind.actions().size());
        List<HangarAction> offered = new ArrayList<>(actions);
        for (int i = 0; i < actions; i++) {
            HangarAction action = HangarAction.values()[Math.floorMod(buf.readVarInt(), HangarAction.values().length)];
            if (kind.actions().contains(action) && !offered.contains(action)) {
                offered.add(action);
            }
        }
        int count = Math.min(buf.readVarInt(), HangarPanel.MAX_LINES);
        List<String> lines = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            lines.add(buf.readUtf(HangarPanel.MAX_LINE_LENGTH));
        }
        DataSlot state = DataSlot.standalone();
        state.set(bayState.ordinal());
        return new HangarMenu(syncId, pos, new HangarPanel(bay, kind, bayState, offered, lines),
                inventory.player.level(), state);
    }

    static void write(FriendlyByteBuf buf, BlockPos pos, HangarPanel panel) {
        buf.writeBlockPos(pos);
        buf.writeUtf(panel.bay(), HangarPanel.MAX_LINE_LENGTH);
        buf.writeVarInt(panel.kind().ordinal());
        buf.writeVarInt(panel.state().ordinal());
        buf.writeVarInt(panel.actions().size());
        for (HangarAction action : panel.actions()) {
            buf.writeVarInt(action.ordinal());
        }
        buf.writeVarInt(panel.lines().size());
        for (String line : panel.lines()) {
            buf.writeUtf(line, HangarPanel.MAX_LINE_LENGTH);
        }
    }

    /** The server side of the synchronised state: read from the hangar control whenever it is sent. */
    private static DataSlot liveState(Level level, BlockPos pos, HangarPanel panel) {
        if (!(level instanceof ServerLevel server)) {
            DataSlot standalone = DataSlot.standalone();
            standalone.set(panel.state().ordinal());
            return standalone;
        }
        return new DataSlot() {
            @Override
            public int get() {
                return HangarRegistrations.control()
                        .flatMap(control -> control.stateAt(HangarRegistrations.dimensionOf(server),
                                new BlockCell(pos.getX(), pos.getY(), pos.getZ())))
                        .orElse(panel.state()).ordinal();
            }

            @Override
            public void set(int value) {
                // The server's state is the hangar control's; a client never sets it.
            }
        };
    }

    /** @return the panel as it was when the console was opened */
    public HangarPanel panel() {
        return panel;
    }

    /** @return the bay's state now, as the server last sent it */
    public HangarBayState liveState() {
        return HangarBayState.values()[Math.floorMod(state.get(), HangarBayState.values().length)];
    }

    /**
     * A refusal, as the message a player reads.
     *
     * @param fault why
     * @param detail the numbers behind it
     * @return the message
     */
    static MutableComponent refusal(HangarFault fault, String detail) {
        MutableComponent message = Component.translatable(fault.translationKey());
        return detail.isEmpty() ? message : message.append(Component.literal(": " + detail));
    }

    @Override
    public boolean clickMenuButton(Player player, int id) {
        if (id < 0 || id >= panel.actions().size()) {
            return false;
        }
        if (!(level instanceof ServerLevel server) || !(player instanceof ServerPlayer operator)) {
            // The client's copy acts on nothing; it only reports the press.
            return true;
        }
        Optional<HangarControl> control = HangarRegistrations.control();
        if (control.isEmpty()) {
            operator.displayClientMessage(Component.translatable("voidcraft.hangar.offline"), true);
            return false;
        }
        HangarResponse response = control.orElseThrow().request(operator.getUUID(),
                HangarRegistrations.dimensionOf(server), new BlockCell(pos.getX(), pos.getY(), pos.getZ()),
                panel.actions().get(id));
        if (response instanceof HangarResponse.Refused refused) {
            operator.displayClientMessage(refusal(refused.fault(), refused.detail()), true);
            return false;
        }
        operator.displayClientMessage(Component.literal(((HangarResponse.Accepted) response).message()), true);
        return true;
    }

    @Override
    public boolean stillValid(Player player) {
        if (!(level.getBlockState(pos).getBlock() instanceof HangarConsoleBlock)) {
            return false;
        }
        if (!(level instanceof ServerLevel server)) {
            return true;
        }
        return HangarRegistrations.control()
                .map(control -> control.atConsole(player.getUUID(), HangarRegistrations.dimensionOf(server),
                        new BlockCell(pos.getX(), pos.getY(), pos.getZ())))
                .orElse(false);
    }

    @Override
    public ItemStack quickMoveStack(Player player, int slotIndex) {
        return ItemStack.EMPTY;
    }
}
