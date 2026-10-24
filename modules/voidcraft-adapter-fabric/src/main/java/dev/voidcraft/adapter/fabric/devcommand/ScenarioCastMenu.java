package dev.voidcraft.adapter.fabric.devcommand;

import dev.voidcraft.application.devcommand.DevCommandGateway;
import dev.voidcraft.application.devcommand.DevCommandGatewayException;
import dev.voidcraft.application.devcommand.ScenarioRoleOption;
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
import net.minecraft.world.inventory.ContainerData;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.SimpleContainerData;
import net.minecraft.world.item.ItemStack;

/**
 * The cast picker (ADR-0138): opened when a player starts {@code /voidcraftdev scenario tow}, {@code capture} or
 * {@code dogfight} without naming a cast, it asks which ship plays each of the scenario's roles and starts it with
 * them.
 *
 * <p>The server's menu holds the {@link ScenarioCastSession} and which ship each role is set to, in data slots that
 * vanilla sends back to the client, so the picker shows what the server will start. A click only picks an index; the
 * permission is checked again at every press, the request lapses after a minute, and the start goes through the same
 * gateway call the typed {@code cast} command makes.
 */
public final class ScenarioCastMenu extends AbstractContainerMenu {

    /** The picker's id: {@code voidcraft:scenario_cast}. */
    public static final ResourceLocation ID = new ResourceLocation("voidcraft", "scenario_cast");

    /** The longest title, role id, role label, ship id, name and description the opening data carries. */
    static final int TITLE_LENGTH = 64;
    static final int ID_LENGTH = 32;
    static final int LABEL_LENGTH = 32;
    static final int NAME_LENGTH = 64;
    static final int DESCRIPTION_LENGTH = 256;

    private static MenuType<ScenarioCastMenu> menuType;

    /**
     * One ship as the picker shows it.
     *
     * @param id the ship's id
     * @param name its name
     * @param description one line about it
     */
    public record Option(String id, String name, String description) {
    }

    /**
     * One role as the picker shows it.
     *
     * @param id the role's id
     * @param label what the picker calls it
     * @param options the ships that can play it, the default first
     */
    public record Role(String id, String label, List<Option> options) {
        public Role {
            options = List.copyOf(options);
        }
    }

    private final Optional<ScenarioCastSession> session;
    private final String title;
    private final List<Role> roles;
    private final ContainerData selection;

    private ScenarioCastMenu(int syncId, Optional<ScenarioCastSession> session, String title, List<Role> roles) {
        super(menuType, syncId);
        this.session = session;
        this.title = title;
        this.roles = List.copyOf(roles);
        this.selection = new SimpleContainerData(this.roles.size());
        addDataSlots(selection);
    }

    /** Registers the menu type once, at common initialization, so a dedicated server can open it. */
    public static void registerAll() {
        menuType = Registry.register(BuiltInRegistries.MENU, ID,
                new ExtendedScreenHandlerType<>(ScenarioCastMenu::client));
    }

    /** @return the picker's menu type */
    public static MenuType<ScenarioCastMenu> menuType() {
        return menuType;
    }

    /**
     * What opens the picker for one player.
     *
     * @param session the pending request
     * @return the factory
     */
    static ExtendedScreenHandlerFactory factory(ScenarioCastSession session) {
        return new ExtendedScreenHandlerFactory() {
            @Override
            public void writeScreenOpeningData(ServerPlayer target, FriendlyByteBuf buf) {
                buf.writeUtf(session.title(), TITLE_LENGTH);
                buf.writeVarInt(session.roles().size());
                for (ScenarioRoleOption role : session.roles()) {
                    buf.writeUtf(role.id(), ID_LENGTH);
                    buf.writeUtf(role.label(), LABEL_LENGTH);
                    buf.writeVarInt(role.options().size());
                    for (ScenarioShipOption option : role.options()) {
                        buf.writeUtf(option.id(), ID_LENGTH);
                        buf.writeUtf(option.name(), NAME_LENGTH);
                        buf.writeUtf(option.description(), DESCRIPTION_LENGTH);
                    }
                }
            }

            @Override
            public Component getDisplayName() {
                return Component.translatable("screen.voidcraft.scenario_cast.title");
            }

            @Override
            public AbstractContainerMenu createMenu(int syncId, Inventory inventory, Player opener) {
                return new ScenarioCastMenu(syncId, Optional.of(session), session.title(), session.roles().stream()
                        .map(role -> new Role(role.id(), role.label(), role.options().stream()
                                .map(option -> new Option(option.id(), option.name(), option.description()))
                                .toList()))
                        .toList());
            }
        };
    }

    private static ScenarioCastMenu client(int syncId, Inventory inventory, FriendlyByteBuf buf) {
        String title = buf.readUtf(TITLE_LENGTH);
        int roleCount = Math.min(buf.readVarInt(), ScenarioCastSession.MAX_ROLES);
        List<Role> roles = new ArrayList<>(roleCount);
        for (int r = 0; r < roleCount; r++) {
            String id = buf.readUtf(ID_LENGTH);
            String label = buf.readUtf(LABEL_LENGTH);
            int count = Math.min(buf.readVarInt(), ScenarioCastSession.MAX_OPTIONS);
            List<Option> options = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                options.add(new Option(buf.readUtf(ID_LENGTH), buf.readUtf(NAME_LENGTH),
                        buf.readUtf(DESCRIPTION_LENGTH)));
            }
            roles.add(new Role(id, label, options));
        }
        return new ScenarioCastMenu(syncId, Optional.empty(), title, roles);
    }

    /** @return what the scenario is called */
    public String title() {
        return title;
    }

    /** @return the roles it casts, each with its ships, the default first */
    public List<Role> roles() {
        return roles;
    }

    /**
     * @param role a role's index
     * @return which of its ships it is set to, as the server last sent it
     */
    public int selected(int role) {
        return selection.get(role);
    }

    @Override
    public boolean clickMenuButton(Player player, int id) {
        if (!(player instanceof ServerPlayer server) || session.isEmpty()) {
            // The client's copy only reports the press.
            return true;
        }
        ScenarioCastSession pending = session.orElseThrow();
        long tick = server.getServer().getTickCount();
        boolean permitted = server.hasPermissions(4) && DevCommandBridge.gateway().isPresent();
        ScenarioCastSession.Decision decision = pending.decide(id, tick, permitted, selection::get);
        if (decision instanceof ScenarioCastSession.Decision.Select select) {
            selection.set(select.role(), select.option());
            return true;
        }
        if (decision instanceof ScenarioCastSession.Decision.Cancel) {
            server.closeContainer();
            return true;
        }
        if (decision instanceof ScenarioCastSession.Decision.Refuse refused) {
            server.sendSystemMessage(Component.literal(refused.reason()));
            server.closeContainer();
            return false;
        }
        ScenarioCastSession.Decision.Start start = (ScenarioCastSession.Decision.Start) decision;
        server.closeContainer();
        DevCommandGateway gateway = DevCommandBridge.gateway().orElseThrow();
        try {
            List<String> lines = gateway.scenarioStart(pending.scenario(), pending.dimension(), pending.origin(),
                    pending.yawDegrees(), Optional.of(server.getUUID()), pending.size(), Optional.empty(),
                    start.cast());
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
