package dev.voidcraft.client.lumen;

import dev.voidcraft.client.lumen.agent.AgentEvent;
import dev.voidcraft.client.lumen.agent.Briefing;
import dev.voidcraft.client.lumen.agent.Conversation;
import dev.voidcraft.client.lumen.agent.LumenAgent;
import dev.voidcraft.client.lumen.agent.ToolGateway;
import dev.voidcraft.client.lumen.chat.ChatMessage;
import dev.voidcraft.client.lumen.chat.ChatProvider;
import dev.voidcraft.client.lumen.console.ResultText;
import dev.voidcraft.client.lumen.console.TypedConsole;
import dev.voidcraft.client.lumen.settings.LumenSettings;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * One player's Lumen on their own machine (ADR-0136 D8 to D13): what they type or say goes to the typed console or to
 * the agent, what comes back goes to the chat log and, when they want it, to speech.
 *
 * <p><b>Two paths.</b> A line starting with {@code /}, and every line when no model is set up, goes to the
 * {@link TypedConsole}: one tool, by name, no model. Anything else is one agent turn on Lumen's own thread, one turn at
 * a time; the player cancels with {@link #cancel()}.
 *
 * <p><b>Nothing here decides anything about the ship.</b> Every tool call is the player's own request to the server.
 */
public final class LumenController {

    /** Text to speak, and stopping it; the voice runtime implements it, or nothing does. */
    public interface SpeechOut {
        /** Speaks nothing. */
        SpeechOut SILENT = new SpeechOut() {
            @Override
            public void speak(String text) {
            }

            @Override
            public void stop() {
            }
        };

        /**
         * @param text what to say
         */
        void speak(String text);

        /** Stops whatever is being said. */
        void stop();
    }

    /** Milliseconds between two alerts Lumen raises on its own. */
    public static final long ALERT_GAP_MILLIS = 6_000;

    /** How long one alert's words are not raised again. */
    public static final long ALERT_REPEAT_MILLIS = 60_000;

    private final ChatLog log = new ChatLog();
    private final Conversation conversation = new Conversation();
    private final ExecutorService worker;
    private final ToolGateway tools;
    private final Supplier<Briefing.Catalog> catalog;
    private final ProviderFactory providers;
    private final LongSupplier clock;
    private volatile LumenSettings settings;
    private volatile SpeechOut speech = SpeechOut.SILENT;
    private volatile CancelToken running;
    private volatile String lastProvider = "";
    private long lastAlert = Long.MIN_VALUE / 2;
    private final List<Raised> recentAlerts = new ArrayList<>();

    private record Raised(String text, long atMillis) {
    }

    /**
     * @param settings the player's settings
     * @param tools the server's tools
     * @param catalog the server's latest catalog for this player
     * @param providers turns settings into a model
     * @param clock milliseconds
     */
    public LumenController(LumenSettings settings, ToolGateway tools, Supplier<Briefing.Catalog> catalog,
            ProviderFactory providers, LongSupplier clock) {
        this.settings = Objects.requireNonNull(settings, "settings");
        this.tools = Objects.requireNonNull(tools, "tools");
        this.catalog = Objects.requireNonNull(catalog, "catalog");
        this.providers = Objects.requireNonNull(providers, "providers");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.worker = Executors.newSingleThreadExecutor(task -> {
            Thread thread = new Thread(task, "voidcraft-lumen-agent");
            thread.setDaemon(true);
            return thread;
        });
    }

    /** @return what the screen draws */
    public ChatLog log() {
        return log;
    }

    /** @return the conversation, for saving between sessions */
    public Conversation conversation() {
        return conversation;
    }

    /** @return the settings in force */
    public LumenSettings settings() {
        return settings;
    }

    /**
     * Uses new settings from the next turn on.
     *
     * @param next the settings
     */
    public void useSettings(LumenSettings next) {
        this.settings = Objects.requireNonNull(next, "next");
    }

    /**
     * Speaks answers through the voice runtime.
     *
     * @param out the speech output
     */
    public void useSpeech(SpeechOut out) {
        this.speech = Objects.requireNonNull(out, "out");
    }

    /** @return whether an agent turn is running */
    public boolean busy() {
        return running != null;
    }

    /**
     * Takes one line from the player.
     *
     * @param line what they typed or said
     * @param spoken whether they said it (push-to-talk), which asks for a spoken-length answer
     */
    public void submit(String line, boolean spoken) {
        String text = Objects.requireNonNull(line, "line").strip();
        if (text.isEmpty()) {
            return;
        }
        if (text.equalsIgnoreCase("/clear")) {
            clearHistory();
            return;
        }
        log.add(ChatLog.Kind.YOU, text);
        if (text.startsWith("/") || settings.mode() == LumenSettings.Mode.CONSOLE_ONLY) {
            console(text);
            return;
        }
        if (running != null) {
            log.add(ChatLog.Kind.NOTICE, "Lumen is still working on the last order. Cancel it first, or wait.");
            return;
        }
        ProviderFactory.Choice choice = providers.choose(settings, this::settings);
        if (choice.provider().isEmpty()) {
            log.add(ChatLog.Kind.NOTICE, choice.problem().orElse("No model is set up."));
            console(text);
            return;
        }
        ChatProvider provider = choice.provider().get();
        if (!provider.describe().equals(lastProvider)) {
            // A provider's own tool-call fields (Gemini's thought signatures) mean nothing to another provider and can
            // make it refuse the request: a switch keeps the words and drops the calls.
            keepWordsOnly();
            lastProvider = provider.describe();
        }
        CancelToken cancel = new CancelToken();
        running = cancel;
        Briefing briefing = new Briefing(catalog, settings.persona(), spoken, provider.cloud());
        LumenAgent agent = new LumenAgent(provider, tools, clock);
        worker.execute(() -> {
            try {
                agent.run(conversation, text, briefing, this::show, cancel);
            } catch (RuntimeException failed) {
                log.add(ChatLog.Kind.ERROR, "Lumen stopped: " + failed.getClass().getSimpleName());
                conversation.closeUnfinishedTurn();
            } finally {
                running = null;
            }
        });
    }

    /** Stops the running turn and anything being said. */
    public void cancel() {
        CancelToken token = running;
        if (token != null) {
            token.cancel();
        }
        speech.stop();
    }

    /** Forgets the conversation and the screen. */
    public void clearHistory() {
        cancel();
        conversation.clear();
        log.clear();
        log.add(ChatLog.Kind.NOTICE, "Conversation cleared.");
    }

    /**
     * A shipwide announcement arrived (ADR-0136 D9).
     *
     * @param speaker who made it
     * @param text what they announced
     */
    public void announcement(String speaker, String text) {
        log.add(ChatLog.Kind.ANNOUNCEMENT, speaker.isEmpty() ? text : speaker + ": " + text);
        if (settings.voice().speak()) {
            speech.speak(text);
        }
    }

    /**
     * An alert the player's HUD already shows, which Lumen may raise aloud (ADR-0136 D12): never more than one every
     * {@link #ALERT_GAP_MILLIS}, never the same words within {@link #ALERT_REPEAT_MILLIS}, and only when the player
     * asked for it and the ship's computer works.
     *
     * @param text the alert's words
     * @param computerWorks whether the ship's computer is operational
     * @return whether it was raised
     */
    public synchronized boolean alert(String text, boolean computerWorks) {
        if (!settings.proactiveAlerts() || !computerWorks || text.isBlank()) {
            return false;
        }
        long now = clock.getAsLong();
        recentAlerts.removeIf(seen -> now - seen.atMillis() > ALERT_REPEAT_MILLIS);
        if (now - lastAlert < ALERT_GAP_MILLIS || recentAlerts.stream().anyMatch(seen -> seen.text().equals(text))) {
            return false;
        }
        lastAlert = now;
        recentAlerts.add(new Raised(text, now));
        log.add(ChatLog.Kind.ALERT, text);
        if (settings.voice().speak()) {
            speech.speak(text);
        }
        return true;
    }

    /** Stops the worker; the game is closing. */
    public void shutdown() {
        cancel();
        worker.shutdownNow();
    }

    private void console(String text) {
        TypedConsole.Parsed parsed = TypedConsole.parse(text, catalog.get().tools());
        if (parsed instanceof TypedConsole.Parsed.Help help) {
            log.add(ChatLog.Kind.NOTICE, "Help", List.of(help.text().split("\n")));
            return;
        }
        if (parsed instanceof TypedConsole.Parsed.Error error) {
            log.add(ChatLog.Kind.ERROR, error.message());
            return;
        }
        TypedConsole.Parsed.Call call = (TypedConsole.Parsed.Call) parsed;
        log.add(ChatLog.Kind.TOOL, call.tool() + " " + call.arguments());
        CompletableFuture<ToolGateway.Outcome> answer = tools.call(call.tool(), call.arguments());
        answer.whenComplete((outcome, failure) -> {
            if (failure != null || outcome == null) {
                log.add(ChatLog.Kind.ERROR, call.tool() + ": the request could not reach the ship.");
                return;
            }
            List<String> lines = ResultText.lines(outcome.status(), outcome.body());
            log.add(ChatLog.Kind.RESULT, call.tool() + ": " + lines.get(0), lines.subList(1, lines.size()));
        });
    }

    private void show(AgentEvent event) {
        if (event instanceof AgentEvent.ToolRequested requested) {
            log.add(ChatLog.Kind.TOOL, requested.tool() + " " + requested.arguments());
        } else if (event instanceof AgentEvent.ToolAnswered answered) {
            List<String> lines = ResultText.lines(answered.status(), answered.body());
            log.add(ChatLog.Kind.RESULT, answered.tool() + ": " + lines.get(0), lines.subList(1, lines.size()));
        } else if (event instanceof AgentEvent.Replied replied) {
            log.add(ChatLog.Kind.LUMEN, replied.text());
            if (settings.voice().speak()) {
                speech.speak(replied.text());
            }
        } else if (event instanceof AgentEvent.Retrying retrying) {
            log.add(ChatLog.Kind.NOTICE, "The model is busy; asking again in "
                    + Math.max(1, (retrying.waitMillis() + 999) / 1000) + " s.");
        } else if (event instanceof AgentEvent.Failed failed) {
            log.add(ChatLog.Kind.ERROR, failed.message());
        } else if (event instanceof AgentEvent.Finished finished && finished.end() == AgentEvent.End.CANCELLED) {
            log.add(ChatLog.Kind.NOTICE, "Cancelled.");
        }
    }

    private void keepWordsOnly() {
        List<ChatMessage> kept = new ArrayList<>();
        for (ChatMessage message : conversation.messages()) {
            if (message instanceof ChatMessage.User) {
                kept.add(message);
            } else if (message instanceof ChatMessage.Assistant assistant && !assistant.text().isEmpty()
                    && assistant.toolCalls().isEmpty()) {
                kept.add(message);
            }
        }
        conversation.clear();
        kept.forEach(conversation::append);
    }
}
