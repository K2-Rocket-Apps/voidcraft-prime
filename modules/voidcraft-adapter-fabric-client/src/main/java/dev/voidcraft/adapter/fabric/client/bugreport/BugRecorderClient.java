package dev.voidcraft.adapter.fabric.client.bugreport;

import com.mojang.blaze3d.platform.InputConstants;
import dev.voidcraft.adapter.fabric.bugreport.BugRecorderLogTap;
import dev.voidcraft.adapter.fabric.bugreport.BugRecorderNetworking;
import dev.voidcraft.adapter.fabric.client.mixin.AbstractContainerMenuBugRecorderAccessor;
import dev.voidcraft.client.bugreport.BugRecording;
import dev.voidcraft.client.bugreport.RecordedEvent;
import dev.voidcraft.contract.bugreport.BugRecorderCodec;
import dev.voidcraft.contract.bugreport.BugTraceEvent;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenKeyboardEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.SharedConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ServerboundChatCommandPacket;
import net.minecraft.network.protocol.game.ServerboundContainerButtonClickPacket;
import net.minecraft.network.protocol.game.ServerboundCustomPayloadPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.DataSlot;
import net.minecraft.world.phys.BlockHitResult;
import org.lwjgl.glfw.GLFW;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The client half of the Bug Recorder (ADR-0159 D1): records this player's Voidcraft actions as they leave the
 * client, takes the server's trace for them, and holds the recording the screen and the exporter read.
 *
 * <p><b>One door.</b> Every action is captured where it leaves: {@code ClientPacketListener.send}. A console button
 * press, a block used, a {@code voidcraft:} payload and an allowlisted command are all packets, so what is recorded
 * is exactly what the server was sent, and the replay runner can send it again through the same door.
 *
 * <p><b>Tagging.</b> Before an action's packet leaves, a {@code bug_recorder_control ACTION} tag with its action id
 * is sent, so the server can attribute what it decides to it.
 *
 * <p><b>Off costs one read.</b> {@link #recording} is the volatile every hook checks first.
 */
public final class BugRecorderClient {

    /** Commands recorded: game commands only, never chat or anything else typed. */
    static final Set<String> COMMAND_ROOTS = Set.of("voidcraftdev", "helm", "vcmatch");
    /** Payloads whose contents are never recorded. */
    static final Set<String> WITHHELD = Set.of("voidcraft:lumen_request");
    /** Payload bytes kept for a replay. */
    static final int MAX_PAYLOAD_BYTES = 1024;
    /** Menu data changes recorded in one tick, in the detailed scope. */
    static final int MAX_MENU_CHANGES_PER_TICK = 32;
    /** Ticks the server's last batches are still taken after Stop. */
    static final int STOP_GRACE_TICKS = 40;

    private static final Logger LOG = LoggerFactory.getLogger("voidcraft/bug-recorder");
    private static final String CATEGORY = "key.categories.voidcraft.bug_recorder";
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd_HHmmss", Locale.ROOT);
    private static final Object LOCK = new Object();
    /** The mod's root package, from this class's own: its first two names. */
    private static final String OUR_ROOT = BugRecorderLogTap.rootPackage();

    private static volatile boolean recording;
    private static boolean accepting;
    private static int graceTicks;
    private static BugRecording current;
    private static BugRecording last;
    private static long startNanos;
    private static long clientTick;
    private static long nextAction;
    private static long lastAction;
    private static int incidents;
    private static String scope = "NORMAL";
    private static int[] lastMenuData = new int[0];
    private static int lastMenuId = -1;
    private static Screen recordedScreen;
    private static final Deque<String> status = new ArrayDeque<>();
    private static final FrameWindow frames = new FrameWindow();
    private static long selfNanos;
    private static BugRecorderLogTap logTap;
    private static KeyMapping open;
    private static KeyMapping mark;
    private static BugReplayRunner replay;
    private static boolean autoReplayed;

    private BugRecorderClient() {
    }

    /** Registers keys, the trace receiver and the per-tick work; once. */
    public static void registerAll() {
        open = KeyBindingHelper.registerKeyBinding(new KeyMapping("key.voidcraft.bug_recorder",
                InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_INSERT, CATEGORY));
        mark = KeyBindingHelper.registerKeyBinding(new KeyMapping("key.voidcraft.bug_recorder.mark",
                InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_END, CATEGORY));
        logTap = BugRecorderLogTap.attach("VoidcraftBugRecorderClient");
        ClientPlayNetworking.registerGlobalReceiver(BugRecorderNetworking.TRACE, (client, handler, buf, sender) -> {
            List<BugTraceEvent> events;
            try {
                events = BugRecorderCodec.decodeBatch(buf.readByteArray(BugRecorderCodec.MAX_BATCH_BYTES));
            } catch (RuntimeException malformed) {
                LOG.debug("dropped a malformed bug recorder trace batch: {}", malformed.getMessage());
                return;
            }
            client.execute(() -> serverEvents(events));
        });
        ClientTickEvents.END_CLIENT_TICK.register(BugRecorderClient::tick);
        ClientTickEvents.END_CLIENT_TICK.register(BugRecorderClient::openKey);
        WorldRenderEvents.END.register(context -> {
            if (recording) {
                frames.frame(System.nanoTime());
            }
        });
        ScreenEvents.AFTER_INIT.register((client, screen, width, height) -> {
            ScreenKeyboardEvents.afterKeyPress(screen).register((shown, key, scancode, modifiers) -> {
                if (mark.matches(key, scancode) && !(shown instanceof BugRecorderScreen)) {
                    mark("", "");
                }
            });
            if (recording && voidcraftScreen(screen) && screen != recordedScreen) {
                recordedScreen = screen;
                add(RecordedEvent.CLIENT, RecordedEvent.Kinds.SCREEN_OPEN, -1, 0, Map.of("screen", name(screen),
                        "menu", menuId(client)));
            }
            ScreenEvents.remove(screen).register(removed -> {
                if (recording && removed == recordedScreen) {
                    recordedScreen = null;
                    add(RecordedEvent.CLIENT, RecordedEvent.Kinds.SCREEN_CLOSE, -1, 0, Map.of("screen",
                            name(removed)));
                }
            });
        });
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> {
            String file = System.getProperty("voidcraft.bugReplay", "");
            if (!file.isBlank() && !autoReplayed) {
                autoReplayed = true;
                client.execute(() -> BugReplayRunner.startFrom(Path.of(file)).ifPresent(runner -> replay = runner));
            }
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> client.execute(() -> {
            if (recording) {
                stop();
            }
            finish();
        }));
    }

    /** Whether a recording is running. */
    public static boolean recording() {
        return recording;
    }

    /** Starts a recording at a scope; {@code NORMAL} or {@code DETAILED}. */
    public static void start(String chosenScope) {
        Minecraft minecraft = Minecraft.getInstance();
        synchronized (LOCK) {
            if (recording) {
                return;
            }
            finish();
            scope = chosenScope;
            current = new BugRecording(LocalDateTime.now().format(STAMP), scope, System.currentTimeMillis());
            startNanos = System.nanoTime();
            clientTick = 0;
            nextAction = 0;
            lastAction = 0;
            incidents = 0;
            selfNanos = 0;
            lastMenuId = -1;
            recordedScreen = minecraft.screen != null && voidcraftScreen(minecraft.screen) ? minecraft.screen : null;
            environment(current, minecraft);
            accepting = true;
            recording = true;
        }
        logTap.listen(true);
        sendControl(new BugRecorderCodec.Control(BugRecorderCodec.Op.START, "DETAILED".equals(scope) ? 1 : 0, ""));
        say("Recording started (" + scope + ")");
        LOG.info("bug recorder: recording {} started ({})", current.id(), scope);
    }

    /** Starts the recording a replay makes of itself. */
    static void startReplay(String chosenScope, String originalId) {
        start(chosenScope);
        synchronized (LOCK) {
            if (current != null) {
                current.replayOf(originalId);
            }
        }
    }

    /** Stops the recording; the server's last batches are still taken for a moment. */
    public static void stop() {
        synchronized (LOCK) {
            if (!recording) {
                return;
            }
            recording = false;
            graceTicks = STOP_GRACE_TICKS;
        }
        sendControl(new BugRecorderCodec.Control(BugRecorderCodec.Op.STOP, 0, ""));
        say("Recording stopped: " + current.events().size() + " events");
        LOG.info("bug recorder: recording {} stopped with {} events", current.id(), current.events().size());
    }

    /**
     * Marks an incident now, or describes the last one when it has no words yet.
     *
     * @param expected what should have happened
     * @param observed what happened
     */
    public static void mark(String expected, String observed) {
        synchronized (LOCK) {
            BugRecording target = current != null ? current : last;
            if (target == null) {
                say("Nothing to mark: start a recording first");
                return;
            }
            List<RecordedEvent> events = target.events();
            for (int index = events.size() - 1; index >= 0; index--) {
                RecordedEvent event = events.get(index);
                if (event.kind().equals(RecordedEvent.Kinds.MARK)) {
                    boolean blank = event.field("expected").isEmpty() && event.field("observed").isEmpty();
                    boolean latestAction = event.field("after_action").equals(String.valueOf(lastAction));
                    if (blank && latestAction && !(expected.isEmpty() && observed.isEmpty())) {
                        Map<String, String> fields = new LinkedHashMap<>(event.fields());
                        fields.put("expected", cut(expected));
                        fields.put("observed", cut(observed));
                        target.replace(index, new RecordedEvent(event.source(), event.kind(), event.clientTick(),
                                event.millis(), event.serverTick(), event.actionId(), fields));
                        say("Incident " + event.field("incident") + " described");
                        return;
                    }
                    break;
                }
            }
            if (!recording && target == last) {
                say("The recording has stopped; start a new one to mark a new incident");
                return;
            }
            incidents++;
            add(RecordedEvent.CLIENT, RecordedEvent.Kinds.MARK, -1, 0, Map.of("incident", String.valueOf(incidents),
                    "after_action", String.valueOf(lastAction), "expected", cut(expected),
                    "observed", cut(observed)));
        }
        sendControl(new BugRecorderCodec.Control(BugRecorderCodec.Op.MARK, incidents, ""));
        say("Incident " + incidents + " marked");
    }

    /** The recording the screen shows: the running one, else the last finished. */
    public static Optional<BugRecording> shown() {
        synchronized (LOCK) {
            BugRecording shown = current != null ? current : last;
            return Optional.ofNullable(shown).map(BugRecording::copy);
        }
    }

    /** The latest status lines, newest last. */
    public static List<String> status() {
        synchronized (LOCK) {
            return new ArrayList<>(status);
        }
    }

    /** The frame window, for the screen. */
    static String framesNow() {
        return frames.describe();
    }

    /** Recorder self-time so far, in milliseconds. */
    static double selfMillis() {
        return selfNanos / 1_000_000.0;
    }

    /** A status line for the screen and the log. */
    static void say(String line) {
        synchronized (LOCK) {
            status.addLast(line);
            while (status.size() > 6) {
                status.removeFirst();
            }
        }
        LOG.info("bug recorder: {}", line);
    }

    /** The runner, while a replay runs. */
    static Optional<BugReplayRunner> replay() {
        return Optional.ofNullable(replay);
    }

    /** Starts a replay. */
    static void replay(BugReplayRunner runner) {
        replay = runner;
    }

    /**
     * Called by the packet mixin for every packet the client sends, before it leaves.
     *
     * @param packet the packet
     */
    public static void outgoing(Packet<?> packet) {
        if (!recording) {
            return;
        }
        long began = System.nanoTime();
        try {
            capture(packet);
        } catch (RuntimeException failed) {
            // A recorder fault never stops a packet.
            LOG.warn("bug recorder: could not record a packet: {}", failed.toString());
        } finally {
            selfNanos += System.nanoTime() - began;
        }
    }

    private static void capture(Packet<?> packet) {
        Minecraft minecraft = Minecraft.getInstance();
        if (packet instanceof ServerboundContainerButtonClickPacket click) {
            long action = tag();
            add(RecordedEvent.CLIENT, RecordedEvent.Kinds.BUTTON, -1, action, Map.of(
                    "button", String.valueOf(click.getButtonId()),
                    "container", String.valueOf(click.getContainerId()),
                    "screen", minecraft.screen == null ? "none" : name(minecraft.screen),
                    "menu", menuId(minecraft)));
        } else if (packet instanceof ServerboundUseItemOnPacket use) {
            BlockHitResult hit = use.getHitResult();
            BlockPos pos = hit.getBlockPos();
            if (minecraft.level == null || minecraft.player == null) {
                return;
            }
            String block = String.valueOf(BuiltInRegistries.BLOCK.getKey(minecraft.level.getBlockState(pos)
                    .getBlock()));
            if (!block.startsWith("voidcraft:") && !"DETAILED".equals(scope)) {
                return;
            }
            long action = tag();
            Map<String, String> fields = new LinkedHashMap<>();
            fields.put("block", block);
            fields.put("block_pos", pos.getX() + " " + pos.getY() + " " + pos.getZ());
            fields.put("face", hit.getDirection().getName());
            fields.put("hit", String.format(Locale.ROOT, "%.4f %.4f %.4f", hit.getLocation().x, hit.getLocation().y,
                    hit.getLocation().z));
            fields.put("inside", String.valueOf(hit.isInside()));
            fields.put("hand", use.getHand().name());
            fields.put("player_pos", String.format(Locale.ROOT, "%.3f %.3f %.3f", minecraft.player.getX(),
                    minecraft.player.getY(), minecraft.player.getZ()));
            fields.put("player_rot", String.format(Locale.ROOT, "%.2f %.2f", minecraft.player.getYRot(),
                    minecraft.player.getXRot()));
            fields.put("dimension", String.valueOf(minecraft.level.dimension().location()));
            add(RecordedEvent.CLIENT, RecordedEvent.Kinds.USE_BLOCK, -1, action, fields);
        } else if (packet instanceof ServerboundCustomPayloadPacket payload) {
            String channel = String.valueOf(payload.getIdentifier());
            if (!channel.startsWith("voidcraft:") || channel.equals(BugRecorderNetworking.CONTROL.toString())) {
                return;
            }
            FriendlyByteBuf data = payload.getData();
            int length = data.readableBytes();
            boolean withheld = WITHHELD.contains(channel);
            long action = tag();
            Map<String, String> fields = new LinkedHashMap<>();
            fields.put("channel", channel);
            fields.put("bytes", String.valueOf(length));
            fields.put("withheld", String.valueOf(withheld));
            fields.put("screen", minecraft.screen == null ? "" : name(minecraft.screen));
            if (!withheld && length <= MAX_PAYLOAD_BYTES) {
                byte[] bytes = new byte[length];
                data.getBytes(data.readerIndex(), bytes);
                fields.put("data", Base64.getEncoder().encodeToString(bytes));
            }
            add(RecordedEvent.CLIENT, RecordedEvent.Kinds.PAYLOAD, -1, action, fields);
        } else if (packet instanceof ServerboundChatCommandPacket command) {
            String text = command.command();
            String root = text.split(" ", 2)[0];
            if (!COMMAND_ROOTS.contains(root)) {
                return;
            }
            long action = tag();
            add(RecordedEvent.CLIENT, RecordedEvent.Kinds.COMMAND, -1, action, Map.of("command", cut(text)));
        }
    }

    /** Sends the next action's tag ahead of it and returns its id. */
    private static long tag() {
        long action;
        synchronized (LOCK) {
            action = ++nextAction;
            lastAction = action;
        }
        sendControl(new BugRecorderCodec.Control(BugRecorderCodec.Op.ACTION, action, ""));
        return action;
    }

    private static void tick(Minecraft minecraft) {
        if (replay != null && !replay.tick(minecraft)) {
            replay = null;
        }
        if (!recording && !accepting) {
            return;
        }
        long began = System.nanoTime();
        try {
            clientTick++;
            for (String line : logTap.drain()) {
                add(RecordedEvent.CLIENT, "client.log", -1, 0, Map.of("line", cut(line)));
            }
            if (recording && clientTick % 20 == 0) {
                Map<String, String> perf = new LinkedHashMap<>(frames.sample());
                perf.put("recorder_ms", String.format(Locale.ROOT, "%.3f", selfMillis()));
                perf.put("events", String.valueOf(current.events().size()));
                add(RecordedEvent.CLIENT, RecordedEvent.Kinds.PERF, -1, 0, perf);
            }
            if (recording && "DETAILED".equals(scope)) {
                menuData(minecraft);
            }
            if (!recording && accepting && --graceTicks <= 0) {
                finish();
            }
        } finally {
            selfNanos += System.nanoTime() - began;
        }
    }

    private static void menuData(Minecraft minecraft) {
        if (minecraft.player == null || minecraft.screen == null || !voidcraftScreen(minecraft.screen)) {
            lastMenuId = -1;
            return;
        }
        AbstractContainerMenu menu = minecraft.player.containerMenu;
        List<DataSlot> slots = ((AbstractContainerMenuBugRecorderAccessor) menu).voidcraft$dataSlots();
        int[] now = new int[slots.size()];
        for (int index = 0; index < now.length; index++) {
            now[index] = slots.get(index).get();
        }
        if (menu.containerId != lastMenuId) {
            // A console just opened: its synced values as the server first sent them, so a report shows the state
            // the presses started from, not only what changed after.
            for (int index = 0; index < now.length && index < MAX_MENU_CHANGES_PER_TICK; index++) {
                add(RecordedEvent.CLIENT, RecordedEvent.Kinds.MENU_DATA, -1, 0, Map.of("screen",
                        name(minecraft.screen), "index", String.valueOf(index), "before", "",
                        "after", String.valueOf(now[index]), "opened", "true"));
            }
        } else if (now.length == lastMenuData.length) {
            int changes = 0;
            for (int index = 0; index < now.length && changes < MAX_MENU_CHANGES_PER_TICK; index++) {
                if (now[index] != lastMenuData[index]) {
                    changes++;
                    add(RecordedEvent.CLIENT, RecordedEvent.Kinds.MENU_DATA, -1, 0, Map.of("screen",
                            name(minecraft.screen), "index", String.valueOf(index),
                            "before", String.valueOf(lastMenuData[index]), "after", String.valueOf(now[index])));
                }
            }
        }
        lastMenuId = menu.containerId;
        lastMenuData = Arrays.copyOf(now, now.length);
    }

    private static void serverEvents(List<BugTraceEvent> events) {
        synchronized (LOCK) {
            if (current == null || !(recording || accepting)) {
                return;
            }
            for (BugTraceEvent event : events) {
                current.add(new RecordedEvent(RecordedEvent.SERVER, event.kind(), clientTick, millis(),
                        event.serverTick(), event.actionId(), event.fields()));
                if (event.kind().equals(RecordedEvent.Kinds.SERVER_REFUSED)) {
                    say("Server trace refused: " + event.field("reason"));
                }
            }
        }
    }

    private static void finish() {
        synchronized (LOCK) {
            if (current != null && !recording) {
                last = current;
                current = null;
                accepting = false;
                logTap.listen(false);
                BugReplayRunner running = replay;
                if (running != null) {
                    running.recordingFinished(last.copy());
                }
            }
        }
    }

    private static void add(String source, String kind, long serverTick, long action, Map<String, String> fields) {
        synchronized (LOCK) {
            if (current == null) {
                return;
            }
            current.add(new RecordedEvent(source, kind, clientTick, millis(), serverTick, action, fields));
        }
    }

    private static long millis() {
        return (System.nanoTime() - startNanos) / 1_000_000L;
    }

    private static void environment(BugRecording recording, Minecraft minecraft) {
        recording.environment("minecraft", SharedConstants.getCurrentVersion().getName());
        recording.environment("voidcraft", FabricLoader.getInstance().getModContainer("voidcraft")
                .map(mod -> mod.getMetadata().getVersion().getFriendlyString()).orElse("unknown"));
        recording.environment("loader", FabricLoader.getInstance().getModContainer("fabricloader")
                .map(mod -> mod.getMetadata().getVersion().getFriendlyString()).orElse("unknown"));
        recording.environment("mods", String.valueOf(FabricLoader.getInstance().getAllMods().size()));
        recording.environment("development", String.valueOf(FabricLoader.getInstance().isDevelopmentEnvironment()));
        recording.environment("java", System.getProperty("java.version"));
        recording.environment("os", System.getProperty("os.name") + " " + System.getProperty("os.version"));
        recording.environment("server", minecraft.hasSingleplayerServer() ? "integrated"
                : minecraft.getCurrentServer() == null ? "unknown" : "remote");
        recording.environment("render_distance", String.valueOf(minecraft.options.renderDistance().get()));
        recording.environment("window", minecraft.getWindow().getWidth() + "x" + minecraft.getWindow().getHeight());
        if (minecraft.player != null && minecraft.level != null) {
            recording.environment("player_start", String.format(Locale.ROOT, "%s %.3f %.3f %.3f %.2f %.2f",
                    minecraft.level.dimension().location(), minecraft.player.getX(), minecraft.player.getY(),
                    minecraft.player.getZ(), minecraft.player.getYRot(), minecraft.player.getXRot()));
        }
        recording.environment("system_properties", String.join(" ", List.of("voidcraft.devCommands="
                + System.getProperty("voidcraft.devCommands", ""), "voidcraft.bridgeDiagnostics="
                + System.getProperty("voidcraft.bridgeDiagnostics", ""))));
    }

    private static void sendControl(BugRecorderCodec.Control control) {
        if (Minecraft.getInstance().getConnection() == null
                || !ClientPlayNetworking.canSend(BugRecorderNetworking.CONTROL)) {
            return;
        }
        ClientPlayNetworking.send(BugRecorderNetworking.CONTROL, BugRecorderNetworking.controlBuffer(control));
    }

    static boolean voidcraftScreen(Screen screen) {
        return screen.getClass().getName().startsWith(OUR_ROOT) && !(screen instanceof BugRecorderScreen);
    }

    static String name(Screen screen) {
        return screen.getClass().getSimpleName();
    }

    private static String menuId(Minecraft minecraft) {
        if (minecraft.player == null) {
            return "";
        }
        AbstractContainerMenu menu = minecraft.player.containerMenu;
        return menu == minecraft.player.inventoryMenu ? "inventory" : menu.getClass().getSimpleName();
    }

    private static String cut(String text) {
        return BugTraceEvent.cut(text == null ? "" : text);
    }

    /** Whether the open key was pressed this tick; the screen opens from here. */
    static void openKey(Minecraft minecraft) {
        while (open.consumeClick()) {
            if (minecraft.screen == null) {
                minecraft.setScreen(new BugRecorderScreen(null));
            }
        }
        while (mark.consumeClick()) {
            mark("", "");
        }
    }

    /** Frame times over the last second, a bounded ring. */
    private static final class FrameWindow {

        private final long[] durations = new long[512];
        private int count;
        private long last;
        private String described = "no frames yet";

        private void frame(long now) {
            if (last != 0L && count < durations.length) {
                durations[count++] = now - last;
            }
            last = now;
        }

        private Map<String, String> sample() {
            Map<String, String> sample = new LinkedHashMap<>();
            long[] sorted = Arrays.copyOf(durations, count);
            Arrays.sort(sorted);
            sample.put("frames", String.valueOf(count));
            sample.put("p50_ms", ms(percentile(sorted, 0.50)));
            sample.put("p95_ms", ms(percentile(sorted, 0.95)));
            sample.put("max_ms", ms(sorted.length == 0 ? 0 : sorted[sorted.length - 1]));
            described = count + " frames, p50 " + sample.get("p50_ms") + " ms, p95 " + sample.get("p95_ms")
                    + " ms, max " + sample.get("max_ms") + " ms";
            count = 0;
            return sample;
        }

        private String describe() {
            return described;
        }

        private static long percentile(long[] sorted, double fraction) {
            if (sorted.length == 0) {
                return 0;
            }
            return sorted[Math.min(sorted.length - 1, (int) Math.floor(fraction * sorted.length))];
        }

        private static String ms(long nanos) {
            return String.format(Locale.ROOT, "%.2f", nanos / 1_000_000.0);
        }
    }
}
