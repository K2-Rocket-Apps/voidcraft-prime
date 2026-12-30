package dev.voidcraft.adapter.fabric.client.profile;

import static net.fabricmc.fabric.api.client.command.v2.ClientCommandManager.literal;

import com.mojang.blaze3d.platform.InputConstants;
import dev.voidcraft.client.profile.ProfileDisplay;
import dev.voidcraft.client.profile.ProfileHistory;
import dev.voidcraft.contract.profile.ProfilePage;
import dev.voidcraft.contract.profile.ProfileRequest;
import dev.voidcraft.contract.profile.ProfileWire;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Locale;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.Util;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import org.lwjgl.glfw.GLFW;

/** Client-thread subscriptions. No world, role, measurement or enabled state is written to disk. */
public final class ProfileHud {
    private static final ResourceLocation DATA = new ResourceLocation("voidcraft", "tps_v1");
    private static final ResourceLocation OPEN = new ResourceLocation("voidcraft", "tps_open_v1");
    private static final Path FILE = FabricLoader.getInstance().getConfigDir().resolve("voidcraft-tps.txt");
    private static final String CATEGORY = "key.categories.voidcraft.performance";
    final ProfileHistory history = new ProfileHistory();
    ProfileDisplay settings = ProfileDisplay.DEFAULT;
    ProfileRequest request = ProfileRequest.of(ProfilePage.OFF);
    private final KeyMapping toggle = key("toggle");
    private final KeyMapping edit = key("edit");
    private ClientLevel world;
    private long renewal, lastSend;
    private int requestId;
    private String pending;

    private ProfileHud() {
        try {
            if (Files.isRegularFile(FILE) && Files.size(FILE) < 256) {
                settings = ProfileDisplay.parse(Files.readString(FILE));
            }
        } catch (IOException ignored) {
            settings = ProfileDisplay.DEFAULT;
        }
    }

    private static KeyMapping key(String name) {
        return KeyBindingHelper.registerKeyBinding(new KeyMapping("key.voidcraft.performance." + name,
                InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_UNKNOWN, CATEGORY));
    }

    public static void register() {
        new ProfileHud().listen();
    }

    private void listen() {
        ClientPlayNetworking.registerGlobalReceiver(DATA, (client, handler, buf, sender) -> {
            if (buf.readableBytes() > ProfileWire.MAX) {
                return;
            }
            byte[] data = new byte[buf.readableBytes()];
            buf.readBytes(data);
            ProfileWire.frame(data).ifPresent(frame -> client.execute(() -> {
                if (handler != client.getConnection() || request.view() == ProfilePage.OFF) {
                    return;
                }
                if (frame.detail().isPresent()) {
                    var page = frame.detail().orElseThrow();
                    if (page.view() != request.view() || page.selector() != request.selector()
                            || page.page() != Math.min(request.page(), page.pages() - 1)) {
                        return;
                    }
                }
                history.accept(frame, Util.getMillis());
            }));
        });
        ClientPlayNetworking.registerGlobalReceiver(OPEN, (client, handler, buf, sender) -> {
            if (buf.readableBytes() != 11) {
                return;
            }
            byte[] data = new byte[11];
            buf.readBytes(data);
            ProfileWire.request(data).filter(ProfileRequest::detailed).ifPresent(ask -> client.execute(() -> {
                if (client.getConnection() == handler) {
                    select(ask);
                    pending = "details";
                }
            }));
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            reset();
            world = null;
        });
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registry) -> {
            var root = literal("vctps").executes(c -> schedule("details"));
            for (String verb : new String[] {"on", "off", "status", "edit", "details", "graph"}) {
                root.then(literal(verb).executes(c -> schedule(verb)));
            }
            dispatcher.register(root);
        });
        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
        HudRenderCallback.EVENT.register((g, delta) -> {
            var client = Minecraft.getInstance();
            if (!client.options.hideGui && !(client.screen instanceof ProfileScreen)
                    && request.view() != ProfilePage.OFF && client.level != null) {
                ProfileChart.hud(g, this, settings);
            }
        });
    }

    private void reset() {
        request = ProfileRequest.of(ProfilePage.OFF);
        pending = null;
        lastSend = renewal = 0;
        history.clear();
    }

    private int schedule(String action) {
        pending = action;
        return 1;
    }

    void select(ProfileRequest ask) {
        request = ask.forRequest(++requestId);
        history.expect(requestId);
        renewal = 0;
        if (ask.view() == ProfilePage.OFF) {
            send();
        }
    }

    private void send() {
        if (Minecraft.getInstance().getConnection() != null && ClientPlayNetworking.canSend(DATA)) {
            var packet = PacketByteBufs.create();
            packet.writeBytes(ProfileWire.encode(request));
            ClientPlayNetworking.send(DATA, packet);
            lastSend = Util.getMillis();
            renewal = lastSend + 4000;
        }
    }

    private void tick(Minecraft client) {
        if (world != client.level) {
            if (world != null) {
                if (client.getConnection() != null) {
                    select(ProfileRequest.of(ProfilePage.OFF));
                }
                reset();
            }
            world = client.level;
        }
        if (client.player == null || world == null) {
            return;
        }
        while (toggle.consumeClick()) {
            schedule(request.view() == ProfilePage.OFF ? "on" : "off");
        }
        while (edit.consumeClick()) {
            schedule("edit");
        }
        if (pending != null) {
            String action = pending;
            pending = null;
            if (action.equals("off")) {
                select(ProfileRequest.of(ProfilePage.OFF));
                return;
            }
            if (action.equals("on") || request.view() == ProfilePage.OFF && !action.equals("edit")) {
                select(ProfileRequest.of(ProfilePage.SUMMARY));
            }
            if (action.equals("edit") || action.equals("details")) {
                client.setScreen(new ProfileScreen(this, action.equals("edit")));
            } else if (action.equals("status")) {
                client.player.displayClientMessage(Component.literal(status() + " " + ProfileChart.rate(this)), false);
            } else if (action.equals("graph")) {
                save(settings.compact(false));
            }
        }
        long now = Util.getMillis();
        var current = history.state(now);
        if (request.view() != ProfilePage.OFF && current != ProfileHistory.State.DENIED
                && now >= renewal && now - lastSend >= 150 && ClientPlayNetworking.canSend(DATA)) {
            send();
        }
    }

    int availableRows() {
        var current = history.latest();
        return current == null ? 0 : current.detail().map(d -> d.rows().size()).orElse(0);
    }

    String status() {
        Minecraft client = Minecraft.getInstance();
        String state;
        if (client.getConnection() == null) {
            state = "disconnected";
        } else if (!ClientPlayNetworking.canSend(DATA)) {
            state = "unsupported";
        } else if (client.isPaused()) {
            state = "paused";
        } else {
            state = history.state(Util.getMillis()).name().toLowerCase(Locale.ROOT);
        }
        return Component.translatable("voidcraft.tps." + state).getString();
    }

    boolean save(ProfileDisplay change) {
        Path tmp = FILE.resolveSibling(FILE.getFileName() + ".tmp");
        try {
            Files.createDirectories(FILE.getParent());
            Files.writeString(tmp, change.save());
            try {
                Files.move(tmp, FILE, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException unsupported) {
                Files.move(tmp, FILE, StandardCopyOption.REPLACE_EXISTING);
            }
            settings = change;
            return true;
        } catch (IOException error) {
            return false;
        }
    }
}
