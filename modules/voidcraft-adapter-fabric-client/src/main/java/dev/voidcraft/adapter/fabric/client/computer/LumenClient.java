package dev.voidcraft.adapter.fabric.client.computer;

import dev.voidcraft.client.lumen.HistoryStore;
import dev.voidcraft.client.lumen.LumenController;
import dev.voidcraft.client.lumen.LumenServices;
import dev.voidcraft.client.lumen.ProviderFactory;
import dev.voidcraft.client.lumen.agent.Briefing;
import dev.voidcraft.client.lumen.agent.ToolGateway;
import dev.voidcraft.client.lumen.provider.JdkHttpTransport;
import dev.voidcraft.client.lumen.settings.LumenSettings;
import dev.voidcraft.client.lumen.settings.LumenSettingsStore;
import dev.voidcraft.contract.computer.ComputerView;
import dev.voidcraft.contract.computer.LumenReply;
import dev.voidcraft.contract.computer.LumenRequest;
import dev.voidcraft.model.computer.LumenToolStatus;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.world.level.storage.LevelResource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The ship computer's client state for one connection (ADR-0136 D7, D8; ADR-0137 D5): the computer's status and the
 * tool catalog the server last sent, the shipboard link, and every tool call waiting for its answer.
 *
 * <p><b>Threads.</b> Replies arrive on the client thread. The agent calls tools from its own thread through
 * {@link #gateway()}: the call is handed to the client thread to send, and its future completes when the answer
 * arrives. Leaving the server fails every waiting call at once.
 *
 * <p><b>The catalog</b> is asked for again whenever something that changes it happens (a console taken or handed back,
 * a link opened or closed, the computer's status changing), at most once a second, which is the server's own limit.
 *
 * <p><b>The link</b> is opened when the player uses Lumen while not seated, and closed by the client after
 * {@link #LINK_IDLE_MILLIS} without use; the server closes it on its own when the player leaves the ship.
 */
public final class LumenClient {

    /** How long an unused link is kept. */
    public static final long LINK_IDLE_MILLIS = 120_000;

    /** Milliseconds between catalog requests, just over the server's limit. */
    static final long CATALOG_GAP_MILLIS = 1_100;

    /** Milliseconds between link attempts after one was refused. */
    static final long LINK_RETRY_MILLIS = 5_000;

    /** Tools whose success changes the catalog. */
    static final Set<String> CHANGES_CATALOG = Set.of("computer_take_control", "computer_release_control",
            "claim_console");

    private static final Logger LOG = LoggerFactory.getLogger("voidcraft/lumen");
    private static final LumenClient INSTANCE = new LumenClient();

    private final Map<Integer, CompletableFuture<ToolGateway.Outcome>> waiting = new ConcurrentHashMap<>();
    private final AtomicInteger ids = new AtomicInteger();
    private volatile ComputerView view = ComputerView.NOT_ABOARD;
    private volatile Briefing.Catalog catalog = Briefing.Catalog.NONE;
    private volatile boolean linked;
    private volatile String linkOutcome = "";
    private volatile boolean available;
    private int catalogRequest;
    private boolean catalogWanted;
    private long lastCatalogSent = Long.MIN_VALUE / 2;
    private long lastUse = Long.MIN_VALUE / 2;
    private long lastLinkAttempt = Long.MIN_VALUE / 2;
    private LumenController controller;
    private LumenSettingsStore settingsStore;
    private HistoryStore history;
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

    /** @return the computer's status as the server last sent it */
    public ComputerView view() {
        return view;
    }

    /** @return the catalog the server last sent */
    public Briefing.Catalog catalog() {
        return catalog;
    }

    /** @return whether the player holds a shipboard link */
    public boolean linked() {
        return linked;
    }

    /** @return the server's last word about the link */
    public String linkOutcome() {
        return linkOutcome;
    }

    /** @return whether this server takes ship computer requests at all */
    public boolean available() {
        return available;
    }

    /** @return the player's Lumen, while connected */
    public Optional<LumenController> controller() {
        return Optional.ofNullable(controller);
    }

    /** @return the tool gateway the agent and the panels call through */
    public ToolGateway gateway() {
        return this::call;
    }

    /** The player used Lumen: keeps a link alive, or opens one when they are not seated. */
    public void touch() {
        lastUse = System.currentTimeMillis();
        if (!linked && catalog.seatRole().isEmpty() && view.aboard()) {
            openLink(false);
        }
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
     * Saves and uses new settings.
     *
     * @param next the settings
     */
    public void saveSettings(LumenSettings next) {
        if (controller != null) {
            controller.useSettings(next);
        }
        if (!next.keepHistory() && history != null) {
            // Turning history off forgets it, rather than keeping it to come back when it is turned on again.
            try {
                history.delete();
            } catch (IOException undeletable) {
                LOG.warn("could not delete the ship computer conversation: {}", undeletable.getMessage());
            }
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
        Path config = FabricLoader.getInstance().getConfigDir().resolve("voidcraft-lumen");
        String player = client.player.getUUID().toString();
        settingsStore = new LumenSettingsStore(config.resolve(player + ".json"));
        history = new HistoryStore(HistoryStore.fileFor(FabricLoader.getInstance().getGameDir().resolve("voidcraft")
                .resolve("lumen").resolve("history"), client.player.getUUID(), serverIdentity(client)));
        LumenSettings settings = settingsStore.load();
        controller = new LumenController(settings, gateway(), () -> catalog,
                new ProviderFactory(new JdkHttpTransport(),
                        account -> keys == null ? Optional.empty() : keys.read(account),
                        () -> local == null ? Optional.empty() : local.endpoint(),
                        () -> local == null ? Optional.empty() : local.apiKey()),
                System::currentTimeMillis);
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
        if (settings.keepHistory()) {
            history.load(controller.conversation());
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
            if (controller.settings().keepHistory() && history != null) {
                try {
                    history.save(controller.conversation());
                } catch (IOException unwritable) {
                    LOG.warn("could not save the ship computer conversation: {}", unwritable.getMessage());
                }
            }
            controller.shutdown();
        }
        controller = null;
        view = ComputerView.NOT_ABOARD;
        catalog = Briefing.Catalog.NONE;
        linked = false;
        linkOutcome = "";
        available = false;
    }

    /** Once a client tick: catalog requests at the server's pace, and the link closed when unused. */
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
        if (linked && now - lastUse > LINK_IDLE_MILLIS && (controller == null || !controller.busy())) {
            LumenClientNetworking.send(new LumenRequest.Link(false));
            linked = false;
            wantCatalog();
        }
    }

    void receive(LumenReply reply) {
        if (reply instanceof LumenReply.Status status) {
            boolean changed = !status.view().equals(view);
            view = status.view();
            catalog = new Briefing.Catalog(view, catalog.seatRole(), catalog.tools(), linked);
            if (changed) {
                wantCatalog();
            }
        } else if (reply instanceof LumenReply.Catalog answer) {
            view = answer.view();
            catalog = new Briefing.Catalog(answer.view(), answer.seatRole(), answer.tools(), linked);
        } else if (reply instanceof LumenReply.Result result) {
            CompletableFuture<ToolGateway.Outcome> call = waiting.remove(result.requestId());
            if (call != null) {
                call.complete(new ToolGateway.Outcome(result.status(), result.bodyJson()));
            }
            if (CHANGES_CATALOG.contains(result.tool())) {
                wantCatalog();
            }
        } else if (reply instanceof LumenReply.Announcement announcement) {
            if (controller != null) {
                controller.announcement(announcement.speaker(), announcement.text());
            }
        } else if (reply instanceof LumenReply.LinkState link) {
            linked = link.open();
            linkOutcome = link.outcome();
            catalog = new Briefing.Catalog(view, catalog.seatRole(), catalog.tools(), linked);
            wantCatalog();
        }
    }

    private void openLink(boolean force) {
        long now = System.currentTimeMillis();
        if (!force && now - lastLinkAttempt < LINK_RETRY_MILLIS) {
            return;
        }
        lastLinkAttempt = now;
        LumenClientNetworking.send(new LumenRequest.Link(true));
    }

    private CompletableFuture<ToolGateway.Outcome> call(String tool, String arguments) {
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
            lastUse = System.currentTimeMillis();
            if (!LumenClientNetworking.send(new LumenRequest.Call(id, tool, arguments))) {
                answer.complete(new ToolGateway.Outcome(LumenToolStatus.DISABLED,
                        "{\"explanation\":\"This server does not run the ship computer.\"}"));
            }
        });
        return answer;
    }
}
