package dev.voidcraft.adapter.fabric.devcommand;

import dev.voidcraft.application.devcommand.DevCommandGateway;
import dev.voidcraft.application.devcommand.DevCommandGatewayException;
import dev.voidcraft.application.devcommand.ScenarioShipOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.fabricmc.fabric.api.screenhandler.v1.ExtendedScreenHandlerFactory;
import net.fabricmc.fabric.api.screenhandler.v1.ExtendedScreenHandlerType;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.ItemStack;

/**
 * The ship picker (ADR-0074): opened when a player starts {@code /voidcraftdev scenario sandbox} or
 * {@code fleet} without naming a ship, it asks which ship is theirs to command and starts the
 * scenario with it.
 *
 * <p>The server's menu holds the {@link ScenarioPickerSession}; a click only picks an index into the
 * ships it offered. The permission is checked again at the press, the request lapses after a minute,
 * and the start goes through the same gateway call the typed command makes.
 */
public final class ScenarioPickerMenu extends AbstractContainerMenu {

    /** The picker's id: {@code voidcraft:scenario_picker}. */
    public static final ResourceLocation ID = new ResourceLocation("voidcraft", "scenario_picker");

    private static MenuType<ScenarioPickerMenu> menuType;

    /**
     * One ship as the picker shows it.
     *
     * @param id the ship's id
     * @param name its name
     * @param description one line about her
     */
    public record Option(String id, String name, String description) {
    }

    private final Optional<ScenarioPickerSession> session;
    private final String title;
    private final List<Option> options;

    private ScenarioPickerMenu(int syncId, Optional<ScenarioPickerSession> session, String title,
            List<Option> options) {
        super(menuType, syncId);
        this.session = session;
        this.title = title;
        this.options = List.copyOf(options);
    }

    /** Registers the menu type once, at common initialization, so a dedicated server can open it. */
    public static void registerAll() {
        menuType = Registry.register(BuiltInRegistries.MENU, ID,
                new ExtendedScreenHandlerType<>(ScenarioPickerMenu::client));
    }

    /** @return the picker's menu type */
    public static MenuType<ScenarioPickerMenu> menuType() {
        return menuType;
    }

    /**
     * What opens the picker for one player.
     *
     * @param session the pending request
     * @return the factory
     */
    static ExtendedScreenHandlerFactory factory(ScenarioPickerSession session) {
        return new ExtendedScreenHandlerFactory() {
            @Override
            public void writeScreenOpeningData(ServerPlayer target, FriendlyByteBuf buf) {
                buf.writeUtf(session.title(), 64);
                buf.writeVarInt(session.options().size());
                for (ScenarioShipOption option : session.options()) {
                    buf.writeUtf(option.id(), 32);
                    buf.writeUtf(option.name(), 64);
                    buf.writeUtf(option.description(), 256);
                }
            }

            @Override
            public Component getDisplayName() {
                return Component.translatable("screen.voidcraft.scenario_picker.title");
            }

            @Override
            public AbstractContainerMenu createMenu(int syncId, Inventory inventory, Player opener) {
                return new ScenarioPickerMenu(syncId, Optional.of(session), session.title(), session.options().stream()
                        .map(option -> new Option(option.id(), option.name(), option.description())).toList());
            }
        };
    }

    private static ScenarioPickerMenu client(int syncId, Inventory inventory, FriendlyByteBuf buf) {
        String title = buf.readUtf(64);
        int count = Math.min(buf.readVarInt(), ScenarioPickerSession.MAX_OPTIONS);
        List<Option> options = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            options.add(new Option(buf.readUtf(32), buf.readUtf(64), buf.readUtf(256)));
        }
        return new ScenarioPickerMenu(syncId, Optional.empty(), title, options);
    }

    /** @return what the scenario is called */
    public String title() {
        return title;
    }

    /** @return the ships offered, the default first */
    public List<Option> options() {
        return options;
    }

    @Override
    public boolean clickMenuButton(Player player, int id) {
        if (!(player instanceof ServerPlayer server) || session.isEmpty()) {
            // The client's copy only reports the press.
            return true;
        }
        ScenarioPickerSession pending = session.orElseThrow();
        long tick = server.getServer().getTickCount();
        boolean permitted = server.hasPermissions(4) && DevCommandBridge.gateway().isPresent();
        ScenarioPickerSession.Decision decision = pending.decide(id, tick, permitted);
        if (decision instanceof ScenarioPickerSession.Decision.Cancel) {
            server.closeContainer();
            return true;
        }
        if (decision instanceof ScenarioPickerSession.Decision.Refuse refused) {
            server.sendSystemMessage(Component.literal(refused.reason()));
            server.closeContainer();
            return false;
        }
        ScenarioShipOption ship = ((ScenarioPickerSession.Decision.Start) decision).ship();
        server.closeContainer();
        DevCommandGateway gateway = DevCommandBridge.gateway().orElseThrow();
        try {
            List<String> lines = gateway.scenarioStart(pending.scenario(), pending.dimension(), pending.origin(),
                    pending.yawDegrees(), Optional.of(server.getUUID()), pending.size(), Optional.of(ship.id()));
            for (String line : lines) {
                server.sendSystemMessage(Component.literal(line));
            }
        } catch (DevCommandGatewayException refused) {
            server.sendSystemMessage(Component.literal(refused.getMessage()));
        }
        return true;
    }

    @Override
    public boolean stillValid(Player player) {
        if (!(player instanceof ServerPlayer server) || session.isEmpty()) {
            return true;
        }
        return session.orElseThrow().live(server.getServer().getTickCount());
    }

    @Override
    public ItemStack quickMoveStack(Player player, int slotIndex) {
        return ItemStack.EMPTY;
    }
}
