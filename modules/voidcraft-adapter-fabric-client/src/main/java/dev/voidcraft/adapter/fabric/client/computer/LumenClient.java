package dev.voidcraft.adapter.fabric.client.computer;

import dev.voidcraft.client.lumen.HistoryStore;
import dev.voidcraft.client.lumen.LumenController;
import dev.voidcraft.client.lumen.LumenServices;
import dev.voidcraft.client.lumen.ProviderFactory;
import dev.voidcraft.client.lumen.agent.Briefing;
import dev.voidcraft.client.lumen.agent.Conversation;
import dev.voidcraft.client.lumen.agent.ToolGateway;
import dev.voidcraft.client.lumen.provider.JdkHttpTransport;
import dev.voidcraft.client.lumen.settings.LumenSettings;
import dev.voidcraft.client.lumen.settings.LumenSettingsStore;
import dev.voidcraft.client.lumen.settings.ProfileSettingsFile;
import dev.voidcraft.contract.computer.ComputerView;
import dev.voidcraft.contract.computer.LumenReply;
import dev.voidcraft.contract.computer.LumenRequest;
import dev.voidcraft.contract.computer.LumenToolEntry;
import dev.voidcraft.model.computer.LumenToolKind;
import dev.voidcraft.model.computer.LumenToolStatus;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.world.level.storage.LevelResource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The ship computer's client state for one connection (ADR-0136 D7, D8; ADR-0140 D4): the computer's status and the
 * tool catalog the server last sent, which ship's computer that is, and every tool call waiting for its answer.
 *
 * <p><b>Threads.</b> Replies arrive on the client thread. The agent calls tools from its own thread through a gateway:
 * the call is handed to the client thread to send, and its future completes when the answer arrives. Leaving the
 * server fails every waiting call at once.
 *
 * <p><b>One computer per ship.</b> Every status and catalog names the computer the server places the player with; the
 * controller is bound to it ({@link LumenController#bind}), each ship's conversation is kept in a file of its own, and
 * every call carries the computer it was made for, which the server checks.
 *
 * <p><b>The catalog</b> is asked for again whenever something that changes it happens (an order carried out, the
 * computer's status changing), at most once a second, which is the server's own pace.
 */
public final class LumenClient {

    /** Milliseconds between catalog requests, just over the server's limit. */
    static final long CATALOG_GAP_MILLIS = 1_100;

    private static final Logger LOG = LoggerFactory.getLogger("voidcraft/lumen");
    private static final LumenClient INSTANCE = new LumenClient();

    private final Map<Integer, CompletableFuture<ToolGateway.Outcome>> waiting = new ConcurrentHashMap<>();
    private final AtomicInteger ids = new AtomicInteger();
    private volatile ComputerView view = ComputerView.NOT_ABOARD;
    private volatile Briefing.Catalog catalog = Briefing.Catalog.NONE;
    private volatile boolean available;
    private long catalogVersion;
    private int catalogRequest;
    private boolean catalogWanted;
    private long lastCatalogSent = Long.MIN_VALUE / 2;
    private LumenController controller;
    private LumenSettingsStore settingsStore;
    private Path settingsFile;
    private volatile LumenSettings settings;
    private Histories histories;
    private LumenServices.KeyVault keys;
    private LumenServices.LocalRuntime local;
    private LumenServices.Voice voice;

    private LumenClient() {
    }

    /** @return the one client state */
    public static LumenClient get() {
        return INSTANCE;
    }

    /**
     * The player's machine's runtimes, once, when the client starts.
     *
     * @param keyVault where API keys are kept
     * @param localRuntime the local model runtime
     * @param voiceRuntime push-to-talk and spoken replies
     */
    public void useServices(LumenServices.KeyVault keyVault, LumenServices.LocalRuntime localRuntime,
            LumenServices.Voice voiceRuntime) {
        this.keys = keyVault;
        this.local = localRuntime;
        this.voice = voiceRuntime;
    }

    /** @return where API keys are kept */
    public Optional<LumenServices.KeyVault> keys() {
        return Optional.ofNullable(keys);
    }

    /** @return the local model runtime */
    public Optional<LumenServices.LocalRuntime> local() {
        return Optional.ofNullable(local);
    }

    /** @return push-to-talk and spoken replies */
    public Optional<LumenServices.Voice> voice() {
        return Optional.ofNullable(voice);
    }

    /** @return the computer's status as the server last sent it, naming which ship's computer it is */
    public ComputerView view() {
        return view;
    }

    /** @return the catalog the server last sent */
    public Briefing.Catalog catalog() {
        return catalog;
    }

    /** @return whether this server takes ship computer requests at all */
    public boolean available() {
        return available;
    }

    /** @return the player's Lumen, while connected */
    public Optional<LumenController> controller() {
        return Optional.ofNullable(controller);
    }

    /** @return the tool gateway for the ship's computer the player is talking to now */
    public ToolGateway gateway() {
        long computer = view.computer();
        return (tool, arguments) -> call(tool, arguments, computer);
    }

    /** The player used Lumen: the next catalog is asked for at once, so the agent plans on today's consoles. */
    public void touch() {
        wantCatalog();
    }

    /** Asks for a fresh catalog at the next chance. */
    public void wantCatalog() {
        catalogWanted = true;
    }

    /** @return the settings file for the player on this machine */
    Optional<LumenSettingsStore> settingsStore() {
        return Optional.ofNullable(settingsStore);
    }

    /**
     * The player's settings on this machine (Issue #526): read the first time they are asked for, at the title screen
     * as much as in a world, from the file named after the Minecraft profile the game was started with
     * ({@link ProfileSettingsFile}). Joining a world uses them as they are; nothing is read again.
     *
     * @return the settings in force
     */
    public LumenSettings settings() {
        LumenSettings loaded = settings;
        return loaded != null ? loaded : loadSettings();
    }

    /** @return where the settings are kept */
    public Optional<Path> settingsFile() {
        settings();
        return Optional.ofNullable(settingsFile);
    }

    private synchronized LumenSettings loadSettings() {
        if (settings == null) {
            Path config = FabricLoader.getInstance().getConfigDir().resolve("voidcraft-lumen");
            settingsFile = ProfileSettingsFile.locate(config, profile());
            settingsStore = new LumenSettingsStore(settingsFile);
            LumenSettings loaded = settingsStore.load();
            settings = loaded;
            if (!loaded.keepHistory()) {
                // History is off: anything still kept (by an older build, or a deletion that failed) goes now.
                forgetHistory();
            }
        }
        return settings;
    }

    /** The Minecraft profile the game was started with, or the offline UUID its name gives when it has none. */
    private static UUID profile() {
        UUID profile = Minecraft.getInstance().getUser().getProfileId();
        return profile != null ? profile : offline(Minecraft.getInstance().getUser().getName());
    }

    private static UUID offline(String name) {
        return UUID.nameUUIDFromBytes(("OfflinePlayer:" + name).getBytes(StandardCharsets.UTF_8));
    }

    private static Path historyDirectory() {
        return FabricLoader.getInstance().getGameDir().resolve("voidcraft").resolve("lumen").resolve("history");
    }

    /**
     * Deletes every conversation this profile kept on this machine, in a world or at the title screen alike: under the
     * profile's UUID, the offline UUID its name gives (an offline-mode server's), and the UUID the server gave the
     * player in the world they are in, which may be neither.
     */
    private void forgetHistory() {
        Set<UUID> players = new LinkedHashSet<>();
        players.add(profile());
        players.add(offline(Minecraft.getInstance().getUser().getName()));
        Histories open = histories;
        if (open != null) {
            players.add(open.player);
        }
        for (UUID player : players) {
            try {
                HistoryStore.deleteAll(historyDirectory(), player);
            } catch (IOException | RuntimeException undeletable) {
                LOG.warn("could not delete a ship computer conversation: {}", undeletable.getMessage());
            }
        }
    }

    /**
     * Saves and uses new settings. Turning history off deletes every conversation kept, rather than keeping it to come
     * back when it is turned on again; from then on nothing is written until it is turned on.
     *
     * @param next the settings
     */
    public void saveSettings(LumenSettings next) {
        LumenSettings before = settings();
        settings = next;
        if (controller != null) {
            controller.useSettings(next);
        }
        if (before.keepHistory() && !next.keepHistory()) {
            forgetHistory();
        }
        if (settingsStore != null) {
            try {
                settingsStore.save(next);
            } catch (IOException unwritable) {
                LOG.warn("could not save the ship computer settings: {}", unwritable.getMessage());
            }
        }
    }

    void joined(Minecraft client) {
        available = LumenClientNetworking.send(new LumenRequest.Subscribe(true));
        wantCatalog();
        if (client.player == null) {
            return;
        }
        histories = new Histories(historyDirectory(), client.player.getUUID(), serverIdentity(client),
                () -> settings().keepHistory());
        LumenSettings settings = settings();
        controller = new LumenController(settings, computer -> (tool, arguments) -> call(tool, arguments, computer),
                () -> catalog,
                new ProviderFactory(new JdkHttpTransport(),
                        account -> keys == null ? Optional.empty() : keys.read(account),
                        () -> local == null ? Optional.empty() : local.endpoint(),
                        () -> local == null ? Optional.empty() : local.apiKey()),
                System::currentTimeMillis);
        controller.useHistories(histories);
        if (voice != null) {
            LumenServices.Voice speech = voice;
            LumenController lumen = controller;
            controller.useSpeech(new LumenController.SpeechOut() {
                @Override
                public void speak(String text) {
                    speech.speak(text, lumen.settings().voice());
                }

                @Override
                public void stop() {
                    speech.stopSpeaking();
                }
            });
        }
    }

    /** The server this client is playing on: its address, or a single-player world's folder. */
    private static String serverIdentity(Minecraft client) {
        if (client.getSingleplayerServer() != null) {
            return "singleplayer:" + client.getSingleplayerServer().getWorldPath(LevelResource.ROOT).normalize();
        }
        ServerData server = client.getCurrentServer();
        return server == null ? "unknown" : "server:" + server.ip;
    }

    void left() {
        for (CompletableFuture<ToolGateway.Outcome> call : waiting.values()) {
            call.complete(new ToolGateway.Outcome(LumenToolStatus.UNAVAILABLE,
                    "{\"explanation\":\"You left the server.\"}"));
        }
        waiting.clear();
        if (controller != null) {
            controller.keepAll();
            controller.shutdown();
        }
        controller = null;
        histories = null;
        view = ComputerView.NOT_ABOARD;
        catalog = Briefing.Catalog.NONE;
        available = false;
    }

    /** Once a client tick: catalog requests at the server's pace. */
    void tick() {
        if (!available) {
            return;
        }
        long now = System.currentTimeMillis();
        if (catalogWanted && now - lastCatalogSent >= CATALOG_GAP_MILLIS) {
            catalogWanted = false;
            lastCatalogSent = now;
            catalogRequest = Math.max(1, (catalogRequest + 1) & Integer.MAX_VALUE);
            LumenClientNetworking.send(new LumenRequest.Catalog(catalogRequest));
        }
    }

    void receive(LumenReply reply) {
        if (reply instanceof LumenReply.Status status) {
            boolean changed = !status.view().equals(view);
            bind(status.view());
            catalog = new Briefing.Catalog(view, catalog.seatRole(), catalog.tools(), catalog.consoles(),
                    catalog.version());
            if (changed) {
                wantCatalog();
            }
        } else if (reply instanceof LumenReply.Catalog answer) {
            bind(answer.view());
            catalog = new Briefing.Catalog(answer.view(), answer.seatRole(), answer.tools(), answer.consoles(),
                    ++catalogVersion);
        } else if (reply instanceof LumenReply.Result result) {
            CompletableFuture<ToolGateway.Outcome> call = waiting.remove(result.requestId());
            if (call != null) {
                call.complete(new ToolGateway.Outcome(result.status(), result.bodyJson()));
            }
            if (changesTheShip(result.tool())) {
                wantCatalog();
            }
        } else if (reply instanceof LumenReply.Announcement announcement) {
            if (controller != null) {
                controller.announcement(announcement.speaker(), announcement.text());
            }
        }
    }

    /** The server named the computer the player is with: the controller follows it, ship by ship. */
    private void bind(ComputerView next) {
        ComputerView before = view;
        view = next;
        if (controller == null) {
            return;
        }
        long computer = next.aboard() ? next.computer() : 0L;
        if (controller.bind(computer, next.shipName()) && computer != before.computer()) {
            // Tokens, consoles and tools belonged to the ship left behind.
            catalog = new Briefing.Catalog(next, "", java.util.List.of(), java.util.List.of(), ++catalogVersion);
            wantCatalog();
        }
    }

    private boolean changesTheShip(String tool) {
        for (LumenToolEntry entry : catalog.tools()) {
            if (entry.name().equals(tool)) {
                return entry.kind() == LumenToolKind.ACTION;
            }
        }
        return false;
    }

    private CompletableFuture<ToolGateway.Outcome> call(String tool, String arguments, long computer) {
        CompletableFuture<ToolGateway.Outcome> answer = new CompletableFuture<>();
        if (arguments.getBytes(StandardCharsets.UTF_8).length > LumenRequest.MAX_ARGUMENT_BYTES
                || tool.isEmpty() || tool.length() > LumenRequest.MAX_TOOL_CHARS) {
            answer.complete(new ToolGateway.Outcome(LumenToolStatus.INVALID_ARGUMENTS,
                    "{\"explanation\":\"Those arguments are too long to send.\"}"));
            return answer;
        }
        int id = Math.max(1, ids.incrementAndGet() & Integer.MAX_VALUE);
        waiting.put(id, answer);
        answer.whenComplete((done, failure) -> waiting.remove(id));
        Minecraft.getInstance().execute(() -> {
            if (!LumenClientNetworking.send(new LumenRequest.Call(id, tool, arguments, Math.max(0L, computer)))) {
                answer.complete(new ToolGateway.Outcome(LumenToolStatus.DISABLED,
                        "{\"explanation\":\"This server does not run the ship computer.\"}"));
            }
        });
        return answer;
    }

    /**
     * Each ship computer's conversation in a file of its own, for one player on one server; nothing is read or written
     * while the player has history off, whoever asks.
     */
    private static final class Histories implements LumenController.Histories {

        private final Path directory;
        private final UUID player;
        private final String server;
        private final BooleanSupplier keeping;

        Histories(Path directory, UUID player, String server, BooleanSupplier keeping) {
            this.directory = directory;
            this.player = player;
            this.server = server;
            this.keeping = keeping;
        }

        @Override
        public void load(long computer, Conversation into) {
            if (keeping.getAsBoolean()) {
                new HistoryStore(HistoryStore.fileFor(directory, player, server, computer)).load(into);
            }
        }

        @Override
        public void save(long computer, Conversation from) {
            if (!keeping.getAsBoolean()) {
                return;
            }
            try {
                new HistoryStore(HistoryStore.fileFor(directory, player, server, computer)).save(from);
            } catch (IOException unwritable) {
                LOG.warn("could not save the ship computer conversation: {}", unwritable.getMessage());
            }
        }
    }
}
