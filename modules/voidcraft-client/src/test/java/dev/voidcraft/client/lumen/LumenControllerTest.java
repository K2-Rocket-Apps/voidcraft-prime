package dev.voidcraft.client.lumen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.lumen.agent.Briefing;
import dev.voidcraft.client.lumen.agent.Conversation;
import dev.voidcraft.client.lumen.agent.ToolGateway;
import dev.voidcraft.client.lumen.chat.ChatMessage;
import dev.voidcraft.client.lumen.chat.ToolCall;
import dev.voidcraft.client.lumen.provider.HttpTransport;
import dev.voidcraft.client.lumen.settings.LumenSettings;
import dev.voidcraft.contract.computer.ComputerView;
import dev.voidcraft.contract.computer.LumenToolEntry;
import dev.voidcraft.model.computer.ComputerAvailability;
import dev.voidcraft.model.computer.LumenToolKind;
import dev.voidcraft.model.computer.LumenToolStatus;
import java.net.URI;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The player's Lumen on their machine: the console path, the model path's preconditions, alerts and history. */
class LumenControllerTest {

    private static final Briefing.Catalog CATALOG = new Briefing.Catalog(new ComputerView(true,
            ComputerAvailability.OPERATIONAL, 1, 1, 1, 1000, 5L, "Endeavour"), "voidcraft:helm", List.of(
                    new LumenToolEntry("helm_set_throttle", "throttle", LumenToolKind.ACTION, true, "",
                    "{\"type\":\"object\",\"properties\":{\"percent\":{\"type\":\"integer\"}},"
                            + "\"required\":[\"percent\"]}")), List.of(), 1L);

    private final List<String> sent = new ArrayList<>();
    private final AtomicLong clock = new AtomicLong(1_000_000);
    private final ToolGateway ship = (tool, arguments) -> {
        sent.add(tool + " " + arguments);
        return CompletableFuture.completedFuture(new ToolGateway.Outcome(LumenToolStatus.APPLIED, "{}"));
    };
    private final HttpTransport neverCalled = (uri, headers, body, timeout, cancel) -> {
        throw new AssertionError("no request may be sent");
    };

    private LumenController controller(LumenSettings settings, ProviderFactory providers) {
        return new LumenController(settings, ship, () -> CATALOG, providers, clock::get);
    }

    private ProviderFactory providers(Map<String, String> keys, Optional<URI> local) {
        return new ProviderFactory(neverCalled, account -> Optional.ofNullable(keys.get(account)), () -> local);
    }

    @Test
    @DisplayName("with no model, every line is a typed tool command, sent at once")
    void consoleOnly() {
        LumenController lumen = controller(LumenSettings.DEFAULTS, providers(Map.of(), Optional.empty()));
        lumen.submit("helm_set_throttle 40", false);
        assertEquals(List.of("helm_set_throttle {\"percent\":40}"), sent);
        List<ChatLog.Entry> log = lumen.log().entries();
        assertEquals(ChatLog.Kind.YOU, log.get(0).kind());
        assertEquals(ChatLog.Kind.TOOL, log.get(1).kind());
        assertEquals(ChatLog.Kind.RESULT, log.get(2).kind());
        assertTrue(log.get(2).text().endsWith(": Done"));
        lumen.submit("throttle please", false);
        assertEquals(ChatLog.Kind.ERROR, lumen.log().entries().get(lumen.log().entries().size() - 1).kind());
        lumen.shutdown();
    }

    @Test
    @DisplayName("a model that cannot be used yet says what the player must do, and nothing is sent anywhere")
    void modelPreconditions() {
        LumenSettings cloud = LumenSettings.DEFAULTS.withMode(LumenSettings.Mode.CLOUD);
        LumenController lumen = controller(cloud, providers(Map.of("gemini", "k"), Optional.empty()));
        lumen.submit("follow that ship", false);
        assertTrue(lumen.log().entries().stream().anyMatch(entry -> entry.kind() == ChatLog.Kind.NOTICE
                && entry.text().contains("consent")));
        assertFalse(lumen.busy());

        LumenController noKey = controller(cloud.withConsent(LumenSettings.CloudProvider.GEMINI, true),
                providers(Map.of(), Optional.empty()));
        noKey.submit("follow that ship", false);
        // The key is read on the agent's thread, never the game's: a keyring prompt there would freeze the game.
        long deadline = System.nanoTime() + 10_000_000_000L;
        while (noKey.busy() && System.nanoTime() < deadline) {
            Thread.onSpinWait();
        }
        assertTrue(noKey.log().entries().stream().anyMatch(entry -> entry.kind() == ChatLog.Kind.ERROR
                && entry.text().contains("No API key is stored for gemini")), () -> noKey.log().entries().toString());

        LumenController local = controller(LumenSettings.DEFAULTS.withMode(LumenSettings.Mode.LOCAL),
                providers(Map.of(), Optional.empty()));
        local.submit("status", false);
        assertTrue(local.log().entries().stream().anyMatch(entry -> entry.text().contains("not running")));
        assertTrue(sent.isEmpty());
        lumen.shutdown();
        noKey.shutdown();
        local.shutdown();
    }

    @Test
    @DisplayName("alerts are raised at most once every few seconds, never repeated within a minute, and only if wanted")
    void alerts() {
        LumenController lumen = controller(LumenSettings.DEFAULTS, providers(Map.of(), Optional.empty()));
        List<String> spoken = new ArrayList<>();
        lumen.useSettings(LumenSettings.DEFAULTS.withVoice(new LumenSettings.Voice(true, false, "af_heart", 1.0,
                0.8, true)));
        lumen.useSpeech(new LumenController.SpeechOut() {
            @Override
            public void speak(String text) {
                spoken.add(text);
            }

            @Override
            public void stop() {
            }
        });
        assertTrue(lumen.alert("Hull breach.", true));
        assertFalse(lumen.alert("Shields collapsed.", true), "too soon after the last");
        clock.addAndGet(LumenController.ALERT_GAP_MILLIS + 1);
        assertFalse(lumen.alert("Hull breach.", true), "the same words within a minute");
        assertTrue(lumen.alert("Shields collapsed.", true));
        clock.addAndGet(LumenController.ALERT_GAP_MILLIS + 1);
        assertFalse(lumen.alert("Torpedo incoming.", false), "not while the computer is down");
        lumen.useSettings(lumen.settings().withProactiveAlerts(false));
        assertFalse(lumen.alert("Torpedo incoming.", true), "not when the player turned alerts off");
        assertEquals(List.of("Hull breach.", "Shields collapsed."), spoken);
        lumen.shutdown();
    }

    @Test
    @DisplayName("history keeps only words between sessions, and a broken file starts a fresh conversation")
    void history(@TempDir Path dir) throws Exception {
        Conversation conversation = new Conversation();
        conversation.append(new ChatMessage.User("status?"));
        conversation.append(new ChatMessage.Assistant("", List.of(new ToolCall("a", "helm_status", "{}",
                Optional.empty()))));
        conversation.append(new ChatMessage.ToolResult("a", "helm_status", "{}"));
        conversation.append(new ChatMessage.Assistant("All systems nominal.", List.of()));
        HistoryStore store = new HistoryStore(dir.resolve("h.json"));
        store.save(conversation);
        Conversation loaded = new Conversation();
        store.load(loaded);
        assertEquals(2, loaded.size());
        assertTrue(loaded.messages().get(1) instanceof ChatMessage.Assistant a && a.text().startsWith("All"));
        java.nio.file.Files.writeString(dir.resolve("bad.json"), "[{\"role\":");
        Conversation fresh = new Conversation();
        new HistoryStore(dir.resolve("bad.json")).load(fresh);
        assertEquals(0, fresh.size());
    }

    @Test
    @DisplayName("a shipwide announcement is shown, and spoken only when the player wants speech")
    void announcements() {
        LumenController lumen = controller(LumenSettings.DEFAULTS, providers(Map.of(), Optional.empty()));
        List<String> spoken = new ArrayList<>();
        lumen.useSpeech(new LumenController.SpeechOut() {
            @Override
            public void speak(String text) {
                spoken.add(text);
            }

            @Override
            public void stop() {
            }
        });
        lumen.announcement("Captain_Ana", "Prepare to depart.");
        assertEquals(ChatLog.Kind.ANNOUNCEMENT, lumen.log().entries().get(0).kind());
        assertTrue(spoken.isEmpty(), "voice is off by default");
        lumen.shutdown();
    }

    @Test
    @DisplayName("each ship's computer keeps its own conversation and log; returning finds the first one as it was")
    void oneComputerPerShip() {
        List<String> addressed = new ArrayList<>();
        Map<Long, Conversation> kept = new java.util.HashMap<>();
        LumenController lumen = new LumenController(LumenSettings.DEFAULTS,
                computer -> (tool, arguments) -> {
                    addressed.add(computer + " " + tool);
                    return CompletableFuture.completedFuture(new ToolGateway.Outcome(LumenToolStatus.APPLIED, "{}"));
                }, () -> CATALOG, providers(Map.of(), Optional.empty()), clock::get);
        lumen.useHistories(new LumenController.Histories() {
            @Override
            public void load(long computer, Conversation into) {
                Conversation saved = kept.get(computer);
                if (saved != null) {
                    saved.messages().forEach(into::append);
                }
            }

            @Override
            public void save(long computer, Conversation from) {
                Conversation copy = new Conversation();
                from.messages().forEach(copy::append);
                kept.put(computer, copy);
            }
        });
        assertTrue(lumen.bind(11L, "Endeavour"));
        lumen.submit("helm_set_throttle 40", false);
        lumen.conversation().append(new ChatMessage.User("what's wrong with our engines?"));
        assertFalse(lumen.bind(11L, "Endeavour"), "the same computer again is no switch");

        assertTrue(lumen.bind(22L, "Endeavour"), "a ship of the same name is still another computer");
        assertEquals("Endeavour", lumen.shipName());
        assertTrue(lumen.log().entries().isEmpty(), "the second ship's computer shows nothing of the first's");
        assertEquals(0, lumen.conversation().size());
        lumen.submit("helm_set_throttle 10", false);
        assertEquals(List.of("11 helm_set_throttle", "22 helm_set_throttle"), addressed,
                "every call is addressed to the computer it was made for");

        assertTrue(lumen.bind(11L, "Endeavour"));
        assertEquals(3, lumen.log().entries().size(), "coming back finds her own log as it was");
        assertEquals(1, lumen.conversation().size());
        assertTrue(kept.containsKey(11L) && kept.containsKey(22L), "each was kept under its own computer");

        assertTrue(lumen.bind(0L, ""));
        assertEquals(0L, lumen.computer());
        lumen.keepAll();
        assertFalse(kept.containsKey(0L), "nothing is kept for no ship at all");
        lumen.shutdown();
    }

    @Test
    @DisplayName("each ship computer's history is a file of its own under the server's, never named by the ship")
    void historyPerComputer(@TempDir Path dir) {
        java.util.UUID player = java.util.UUID.randomUUID();
        Path a = HistoryStore.fileFor(dir, player, "server:example.org", 11L);
        Path b = HistoryStore.fileFor(dir, player, "server:example.org", 22L);
        Path old = HistoryStore.fileFor(dir, player, "server:example.org");
        assertFalse(a.equals(b));
        assertEquals(a.getParent(), b.getParent());
        assertFalse(a.equals(old), "a history kept per server before is not read as any ship's");
        assertThrows(IllegalArgumentException.class, () -> HistoryStore.fileFor(dir, player, "s", 0L));
    }
}
