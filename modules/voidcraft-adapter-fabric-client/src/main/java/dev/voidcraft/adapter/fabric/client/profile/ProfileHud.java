package dev.voidcraft.adapter.fabric.client.profile;

import static net.fabricmc.fabric.api.client.command.v2.ClientCommandManager.argument;
import static net.fabricmc.fabric.api.client.command.v2.ClientCommandManager.literal;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.brigadier.arguments.StringArgumentType;
import dev.voidcraft.client.profile.OverlayPart;
import dev.voidcraft.client.profile.OverlaySettings;
import dev.voidcraft.client.profile.SubscriptionPlan;
import dev.voidcraft.client.profile.TickBoard;
import dev.voidcraft.contract.profile.FocusKind;
import dev.voidcraft.contract.profile.ProfileRequest;
import dev.voidcraft.contract.profile.ProfileView;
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
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

/**
 * The tick overlay's client glue: subscriptions, commands, keys and the saved layout. What is drawn is
 * {@link OverlayPainter}, {@link OverlayEditor} and {@link ProfileDashboard}; they read everything from here.
 *
 * <p>Only {@link OverlaySettings} is written to disk (whether the overlay is on, where it is and what it shows);
 * no server, world, ship name or measurement is.
 */
public final class ProfileHud {
    static final ResourceLocation DATA = new ResourceLocation("voidcraft", "tps_v2");
    static final ResourceLocation OPEN = new ResourceLocation("voidcraft", "tps_open_v2");
    private static final Path FILE = FabricLoader.getInstance().getConfigDir().resolve("voidcraft-tps.txt");
    private static final String CATEGORY = "key.categories.voidcraft.performance";
    /** The server's lease lasts 12 s; renew well inside it. */
    private static final long RENEW = 4000;
    /** A new request not yet answered with a frame (the server publishes once a second) is sent again after this. */
    private static final long FIRST_RENEW = 1500;
    private final TickBoard board = new TickBoard();
    private final SubscriptionPlan plan = new SubscriptionPlan();
    private OverlaySettings settings = OverlaySettings.DEFAULT;
    private OverlaySettings preview;
    private ProfileRequest request = ProfileRequest.of(ProfileView.OFF);
    private final KeyMapping toggle = key("toggle");
    private final KeyMapping edit = key("edit");
    private ClientLevel world;
    private long renewal, lastSend;
    private int requestId;
    private boolean held;
    private Runnable pending;

    private ProfileHud() {
        try {
            if (Files.isRegularFile(FILE) && Files.size(FILE) < 4096) {
                settings = OverlaySettings.parse(Files.readString(FILE));
            }
        } catch (IOException ignored) {
            settings = OverlaySettings.DEFAULT;
        }
    }

    private static KeyMapping key(String name) {
        return KeyBindingHelper.registerKeyBinding(new KeyMapping("key.voidcraft.performance." + name,
                InputConstants.Type.KEYSYM, InputConstants.UNKNOWN.getValue(), CATEGORY));
    }

    public static void register() {
        new ProfileHud().listen();
    }

    // ----- what the drawing code reads -----

    /** @return the layout being shown: the preview while one is open, otherwise the saved one */
    public OverlaySettings settings() {
        return preview != null ? preview : settings;
    }

    /**
     * Writes a layout and shows it; ends any preview.
     *
     * @return false when the file could not be written (the layout is still shown for this session)
     */
    public boolean save(OverlaySettings change) {
        preview = null;
        settings = change;
        Path tmp = FILE.resolveSibling(FILE.getFileName() + ".tmp");
        try {
            Files.createDirectories(FILE.getParent());
            Files.writeString(tmp, change.save());
            try {
                Files.move(tmp, FILE, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException unsupported) {
                Files.move(tmp, FILE, StandardCopyOption.REPLACE_EXISTING);
            }
            return true;
        } catch (IOException error) {
            return false;
        }
    }

    /** Shows a layout without writing it; {@code null} ends the preview and shows the saved layout again. */
    public void preview(OverlaySettings shown) {
        preview = shown;
    }

    public TickBoard board() {
        return board;
    }

    /** @return what the overlay should say about its data */
    public TickBoard.State state() {
        Minecraft client = Minecraft.getInstance();
        if (client.getConnection() == null || !wanted()) {
            return TickBoard.State.OFF;
        }
        if (!ClientPlayNetworking.canSend(DATA)) {
            return TickBoard.State.UNSUPPORTED;
        }
        if (client.isPaused()) {
            return TickBoard.State.PAUSED;
        }
        return board.state(Util.getMillis());
    }

    /** Selects a ship (by profiler alias) or a system (by {@code TickWork} ordinal) for a closer look. */
    public void focus(FocusKind kind, int id) {
        plan.focus(kind, id);
    }

    /** @return what {@link #focus} last selected */
    public FocusKind focusKind() {
        return plan.focusKind();
    }

    public int focusId() {
        return plan.focusId();
    }

    /** Keeps the subscription while a screen that needs data is open, even though the overlay is off. */
    public void hold(boolean needed) {
        held = needed;
    }

    // ----- wiring -----

    private boolean wanted() {
        return settings().on() || held;
    }

    private void listen() {
        ClientPlayNetworking.registerGlobalReceiver(DATA, (client, handler, buf, sender) -> {
            if (buf.readableBytes() > ProfileWire.MAX) {
                return;
            }
            byte[] data = new byte[buf.readableBytes()];
            buf.readBytes(data);
            ProfileWire.frame(data).ifPresent(frame -> client.execute(() -> {
                if (handler != client.getConnection() || request.view() == ProfileView.OFF
                        || frame.requestId() != request.requestId()) {
                    return;
                }
                long now = Util.getMillis();
                if (frame.denied() && request.detailed()) {
                    // Refused the operator view: fall back to the public one by itself, and say so. Waiting the
                    // send gap from now keeps the server's 100 ms request limit from dropping the fallback.
                    plan.refused(now);
                    board.limited(true);
                    lastSend = now;
                    renewal = 0;
                    return;
                }
                // The server took this request: renew it at the normal pace from now on.
                renewal = Math.max(renewal, lastSend + RENEW);
                if (request.detailed() && !frame.denied()) {
                    plan.granted();
                    board.limited(false);
                }
                board.accept(frame, now);
            }));
        });
        ClientPlayNetworking.registerGlobalReceiver(OPEN, (client, handler, buf, sender) -> {
            if (buf.readableBytes() > ProfileWire.REQUEST_MAX) {
                return;
            }
            byte[] data = new byte[buf.readableBytes()];
            buf.readBytes(data);
            ProfileWire.open(data).ifPresent(open -> client.execute(() -> {
                if (client.getConnection() == handler) {
                    if (open.focus() != FocusKind.NONE) {
                        focus(open.focus(), open.focusId());
                    }
                    var tab = ProfileDashboard.Tab.valueOf(open.tab().name());
                    pending = () -> dashboard(tab);
                }
            }));
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            reset();
            world = null;
        });
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registry) -> {
            var root = literal("vctps").executes(c -> schedule(() -> dashboard(ProfileDashboard.Tab.SYSTEMS)));
            root.then(literal("details").executes(c -> schedule(() -> dashboard(ProfileDashboard.Tab.SYSTEMS))));
            root.then(literal("on").executes(c -> schedule(() -> turn(true))));
            root.then(literal("off").executes(c -> schedule(() -> turn(false))));
            root.then(literal("toggle").executes(c -> schedule(() -> turn(!settings.on()))));
            root.then(literal("edit").executes(c -> schedule(this::editor)));
            root.then(literal("status").executes(c -> schedule(this::status)));
            root.then(literal("reset").executes(c -> schedule(() -> apply(OverlaySettings.DEFAULT.on(settings.on())))));
            root.then(literal("graph").executes(c -> schedule(() -> apply(settings.show(OverlayPart.GRAPH, true)
                    .on(true)))));
            for (String verb : new String[] {"show", "hide"}) {
                root.then(literal(verb).then(argument("part", StringArgumentType.word())
                        .suggests((c, b) -> SharedSuggestionProvider.suggest(partNames(), b))
                        .executes(c -> {
                            var part = part(StringArgumentType.getString(c, "part"));
                            if (part == null) {
                                c.getSource().sendError(Component.translatable("voidcraft.tps.part.unknown"));
                                return 0;
                            }
                            boolean shown = verb.equals("show");
                            return schedule(() -> apply(settings.show(part, shown).on(settings.on() || shown)));
                        })));
            }
            dispatcher.register(root);
        });
        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
        HudRenderCallback.EVENT.register((g, delta) -> {
            var client = Minecraft.getInstance();
            if (!client.options.hideGui && !client.options.renderDebug && settings().on() && client.level != null
                    && !(client.screen instanceof OverlayEditor) && !(client.screen instanceof ProfileDashboard)) {
                OverlayPainter.draw(g, this);
            }
        });
    }

    private static java.util.List<String> partNames() {
        var names = new java.util.ArrayList<String>();
        for (var part : OverlayPart.values()) {
            names.add(part.name().toLowerCase(Locale.ROOT));
        }
        return names;
    }

    static OverlayPart part(String name) {
        for (var part : OverlayPart.values()) {
            if (part.name().equalsIgnoreCase(name)) {
                return part;
            }
        }
        return null;
    }

    private int schedule(Runnable action) {
        pending = action;
        return 1;
    }

    private void turn(boolean on) {
        if (on) {
            plan.retryNow();
        }
        apply(settings.on(on));
    }

    private void apply(OverlaySettings change) {
        var player = Minecraft.getInstance().player;
        if (!save(change) && player != null) {
            player.displayClientMessage(Component.translatable("voidcraft.tps.failed"), false);
        }
    }

    private void editor() {
        plan.retryNow();
        Minecraft.getInstance().setScreen(new OverlayEditor(this));
    }

    private void dashboard(ProfileDashboard.Tab tab) {
        plan.retryNow();
        Minecraft.getInstance().setScreen(new ProfileDashboard(this, tab));
    }

    private void status() {
        var player = Minecraft.getInstance().player;
        if (player == null) {
            return;
        }
        var state = state();
        var line = Component.translatable("voidcraft.tps." + state.name().toLowerCase(Locale.ROOT)).copy();
        board.summary().ifPresent(t -> line.append(String.format(Locale.ROOT,
                "  TPS %.2f / %.2f / %.2f  MSPT %.2f  p95 %.2f", t.one(), t.five(), t.minute(), t.latest() / 1000.,
                t.p95() / 1000.)));
        if (board.limited()) {
            line.append("  ").append(Component.translatable("voidcraft.tps.limited"));
        }
        player.displayClientMessage(line, false);
    }

    private void reset() {
        request = ProfileRequest.of(ProfileView.OFF);
        pending = null;
        held = false;
        lastSend = renewal = 0;
        plan.reset();
        board.clear();
    }

    /** Subscribes anew: a new request id, so frames for the old one are dropped. */
    private void send(ProfileRequest next, boolean continuing) {
        request = next.forRequest(++requestId);
        if (continuing) {
            board.follow(requestId);
        } else {
            board.expect(requestId);
        }
        transmit();
        // Until a frame for it arrives, a request the server dropped under its rate limit is sent again soon.
        renewal = lastSend + FIRST_RENEW;
    }

    /** Renews the current subscription under the same request id, so frames already on the way still count. */
    private void transmit() {
        if (Minecraft.getInstance().getConnection() != null && ClientPlayNetworking.canSend(DATA)) {
            var packet = PacketByteBufs.create();
            packet.writeBytes(ProfileWire.encode(request));
            ClientPlayNetworking.send(DATA, packet);
            lastSend = Util.getMillis();
            renewal = lastSend + RENEW;
        }
    }

    private void tick(Minecraft client) {
        if (world != client.level) {
            if (world != null) {
                if (client.getConnection() != null && request.view() != ProfileView.OFF) {
                    send(ProfileRequest.of(ProfileView.OFF), false);
                }
                reset();
            }
            world = client.level;
        }
        if (client.player == null || world == null) {
            return;
        }
        while (toggle.consumeClick()) {
            schedule(() -> turn(!settings.on()));
        }
        while (edit.consumeClick()) {
            schedule(this::editor);
        }
        if (pending != null) {
            Runnable action = pending;
            pending = null;
            action.run();
        }
        long now = Util.getMillis();
        var next = plan.next(wanted(), now);
        boolean changed = !same(next, request);
        if (changed && next.view() == ProfileView.OFF) {
            send(next, false);
            return;
        }
        if (next.view() == ProfileView.OFF || board.state(now) == TickBoard.State.DENIED && !changed
                || !ClientPlayNetworking.canSend(DATA) || now - lastSend < 150) {
            return;
        }
        if (changed) {
            // Switching between the public and operator views, or changing the focus, keeps what is shown.
            send(next, request.view() != ProfileView.OFF);
        } else if (now >= renewal) {
            transmit();
        }
    }

    private static boolean same(ProfileRequest a, ProfileRequest b) {
        return a.view() == b.view() && a.focus() == b.focus() && a.focusId() == b.focusId();
    }
}
