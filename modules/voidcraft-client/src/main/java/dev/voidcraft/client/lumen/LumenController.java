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
import dev.voidcraft.model.computer.ComputerAvailability;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.LongFunction;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * One player's Lumen on their own machine (ADR-0136 D8 to D13, ADR-0141 D4): what they type or say goes to the typed
 * console or to the agent, what comes back goes to the chat log and, when they want it, to speech.
 *
 * <p><b>One computer per ship.</b> Every ship's computer the player talks to has its own conversation, chat log and
 * kept history, chosen by the computer number the server sends ({@link #bind}). Boarding another ship switches to that
 * ship's computer at once: the order in flight aboard the ship left behind is cancelled, its answers land in that
 * ship's own log and nowhere else, and every tool call is addressed to the computer it was made for, so the server
 * refuses one that arrives after the switch. Coming back finds the first ship's conversation where it was left.
 *
 * <p><b>Two paths.</b> A line starting with {@code /}, and every line when no model is set up, goes to the
 * {@link TypedConsole}: one tool, by name, no model. Anything else is one agent turn on Lumen's own thread, one turn at
 * a time; the player cancels with {@link #cancel()}.
 *
 * <p><b>One order at a time.</b> A line given while an order is being carried out is refused with a notice. Once that
 * order is cancelled (by the player, by a new spoken order, or by boarding another ship) the next one is taken at once
 * and starts as soon as the cancelled one has unwound: turns run one after another on one thread, so two never share
 * a conversation, and a cancelled turn leaves nothing of what arrived late in it.
 *
 * <p><b>Spoken orders belong to the ship they were spoken aboard.</b> The computer that hears one is taken when the
 * microphone opens ({@link #hearing()}); if the player has left that ship by the time the words are transcribed, the
 * order is dropped with a notice rather than carried out by the ship they are aboard now ({@link #submitHeard}).
 *
 * <p><b>Nothing here decides anything about the ship.</b> Every tool call is a request the server decides.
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

    /** Where each ship computer's conversation is kept between sessions; the client implements it per server. */
    public interface Histories {
        /** Keeps nothing. */
        Histories NONE = new Histories() {
            @Override
            public void load(long computer, Conversation into) {
            }

            @Override
            public void save(long computer, Conversation from) {
            }
        };

        /**
         * @param computer the ship's computer
         * @param into the conversation to load its kept words into
         */
        void load(long computer, Conversation into);

        /**
         * @param computer the ship's computer
         * @param from the conversation whose words to keep
         */
        void save(long computer, Conversation from);
    }

    /** Milliseconds between two alerts Lumen raises on its own. */
    public static final long ALERT_GAP_MILLIS = 6_000;

    /** How long one alert's words are not raised again. */
    public static final long ALERT_REPEAT_MILLIS = 60_000;

    /** The most ships' conversations held in memory at once; the least recently used is kept to disk and dropped. */
    public static final int MAX_SHIPS = 16;

    private final ExecutorService worker;
    private final LongFunction<ToolGateway> gateways;
    private final Supplier<Briefing.Catalog> catalog;
    private final ProviderFactory providers;
    private final LongSupplier clock;
    private final Map<Long, Ship> ships = new LinkedHashMap<>(16, 0.75f, true);
    private volatile Ship active;
    private volatile LumenSettings settings;
    private volatile SpeechOut speech = SpeechOut.SILENT;
    private volatile Histories histories = Histories.NONE;
    /** Every turn not yet unwound, the running one first; guarded by itself. */
    private final List<CancelToken> turns = new ArrayList<>();
    private long lastAlert = Long.MIN_VALUE / 2;
    private final List<Raised> recentAlerts = new ArrayList<>();

    private record Raised(String text, long atMillis) {
    }

    /**
     * The ship's computer an order is spoken to, taken when the microphone opens (ADR-0141 D4).
     *
     * @param computer the computer, zero when the player was aboard no ship
     * @param shipName her name, empty when aboard none
     */
    public record Hearing(long computer, String shipName) {

        public Hearing {
            Objects.requireNonNull(shipName, "shipName");
        }
    }

    /** One ship's computer as this player knows it: its own words, its own log, and calls addressed to it. */
    private static final class Ship {
        final long computer;
        final ChatLog log = new ChatLog();
        final Conversation conversation = new Conversation();
        final ToolGateway tools;
        volatile String name;
        /** The model whose tool calls the conversation holds, empty for none yet; read and written by turns only. */
        String provider = "";

        Ship(long computer, String name, ToolGateway tools) {
            this.computer = computer;
            this.name = name;
            this.tools = tools;
        }
    }

    /**
     * @param settings the player's settings
     * @param tools the server's tools, one gateway per ship's computer, each addressing its calls to that computer
     * @param catalog the server's latest catalog for this player
     * @param providers turns settings into a model
     * @param clock milliseconds
     */
    public LumenController(LumenSettings settings, LongFunction<ToolGateway> tools, Supplier<Briefing.Catalog> catalog,
            ProviderFactory providers, LongSupplier clock) {
        this.settings = Objects.requireNonNull(settings, "settings");
        this.gateways = Objects.requireNonNull(tools, "tools");
        this.catalog = Objects.requireNonNull(catalog, "catalog");
        this.providers = Objects.requireNonNull(providers, "providers");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.active = new Ship(0L, "", tools.apply(0L));
        this.worker = Executors.newSingleThreadExecutor(task -> {
            Thread thread = new Thread(task, "voidcraft-lumen-agent");
            thread.setDaemon(true);
            return thread;
        });
    }

    /**
     * One gateway for every ship: for a caller that does not need its calls addressed.
     *
     * @param settings the player's settings
     * @param tools the server's tools
     * @param catalog the server's latest catalog for this player
     * @param providers turns settings into a model
     * @param clock milliseconds
     */
    public LumenController(LumenSettings settings, ToolGateway tools, Supplier<Briefing.Catalog> catalog,
            ProviderFactory providers, LongSupplier clock) {
        this(settings, computer -> Objects.requireNonNull(tools, "tools"), catalog, providers, clock);
    }

    /** @return what the screen draws: the log of the ship's computer the player is talking to now */
    public ChatLog log() {
        return active.log;
    }

    /** @return the conversation with the ship's computer the player is talking to now */
    public Conversation conversation() {
        return active.conversation;
    }

    /** @return the computer the player is talking to now, zero when they are aboard no ship */
    public long computer() {
        return active.computer;
    }

    /** @return the name of the ship whose computer the player is talking to now, empty when aboard none */
    public String shipName() {
        return active.name;
    }

    /** @return the ship's computer that hears an order spoken now: take it when the microphone opens */
    public Hearing hearing() {
        Ship ship = active;
        return new Hearing(ship.computer, ship.name);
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

    /**
     * Keeps each ship computer's conversation between sessions through this store, from now on.
     *
     * @param kept the store
     */
    public void useHistories(Histories kept) {
        this.histories = Objects.requireNonNull(kept, "kept");
    }

    /** @return whether an agent turn is running, or waiting for a cancelled one to unwind */
    public boolean busy() {
        synchronized (turns) {
            return !turns.isEmpty();
        }
    }

    /**
     * The player is now talking to this ship's computer, as the server last said (ADR-0141 D4). A different computer
     * from the one before cancels the order in flight, keeps the conversation being left, and brings up this ship's
     * own, loaded from where it was kept the first time this session.
     *
     * @param computer the ship's computer, zero when the player is aboard no ship
     * @param shipName her name, empty when aboard none
     * @return whether the player changed computers
     */
    public synchronized boolean bind(long computer, String shipName) {
        Objects.requireNonNull(shipName, "shipName");
        Ship current = active;
        if (current.computer == computer) {
            current.name = shipName;
            return false;
        }
        cancel();
        keep(current);
        Ship next = ships.get(computer);
        if (next == null) {
            next = new Ship(computer, shipName, gateways.apply(computer));
            if (computer > 0 && settings.keepHistory()) {
                histories.load(computer, next.conversation);
            }
            if (computer > 0) {
                ships.put(computer, next);
                trim();
            }
        }
        next.name = shipName;
        active = next;
        return true;
    }

    /** Keeps every ship computer's conversation: the player is leaving the server. */
    public synchronized void keepAll() {
        keep(active);
        for (Ship ship : ships.values()) {
            if (ship != active) {
                keep(ship);
            }
        }
    }

    /**
     * Takes one line from the player.
     *
     * @param line what they typed or said
     * @param spoken whether they said it (push-to-talk or the wake word), which asks for a spoken-length answer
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
        Ship ship = active;
        ship.log.add(ChatLog.Kind.YOU, text);
        if (catalog.get().view().availability() == ComputerAvailability.MATCH) {
            // ADR-0142: no model is asked and no tool is called while a Fleet Battle holds the player. The server
            // refuses every call too; this keeps a cloud model from being sent the order at all.
            ship.log.add(ChatLog.Kind.NOTICE, "Lumen is off in Fleet Battle. Fly and fight her from the consoles.");
            return;
        }
        if (text.startsWith("/") || settings.mode() == LumenSettings.Mode.CONSOLE_ONLY) {
            console(ship, text);
            return;
        }
        CancelToken cancel = new CancelToken();
        if (!begin(cancel)) {
            ship.log.add(ChatLog.Kind.NOTICE, "Lumen is still working on the last order. Cancel it first, or wait.");
            return;
        }
        ProviderFactory.Choice choice = providers.choose(settings, this::settings);
        if (choice.provider().isEmpty()) {
            end(cancel);
            ship.log.add(ChatLog.Kind.NOTICE, choice.problem().orElse("No model is set up."));
            console(ship, text);
            return;
        }
        ChatProvider provider = choice.provider().get();
        Briefing briefing = new Briefing(catalog, settings.persona(), spoken, provider.cloud());
        LumenAgent agent = new LumenAgent(provider, ship.tools, clock);
        worker.execute(() -> {
            try {
                // Here rather than on the game's thread: a cancelled turn of this ship's may still have been unwinding
                // in her conversation until this one started.
                if (!provider.describe().equals(ship.provider)) {
                    // A provider's own tool-call fields (Gemini's thought signatures) mean nothing to another provider
                    // and can make it refuse the request: a conversation last carried on with another model keeps its
                    // words and drops its calls. Each ship's conversation remembers its own model.
                    keepWordsOnly(ship.conversation);
                    ship.provider = provider.describe();
                }
                agent.run(ship.conversation, text, briefing, event -> show(ship, event, cancel), cancel);
            } catch (RuntimeException failed) {
                ship.log.add(ChatLog.Kind.ERROR, "Lumen stopped because of an internal error.",
                        List.of(failed.getClass().getName() + ": " + failed.getMessage()));
                ship.conversation.closeUnfinishedTurn();
            } finally {
                end(cancel);
            }
        });
    }

    /**
     * Takes one order the player spoke (push-to-talk or the wake word), for the computer that heard it (ADR-0141 D4).
     * Aboard that ship still, it is the newest order: it stops the one being carried out and anything being said, and
     * is carried out once that has unwound. Aboard another ship, or none, it is dropped with a notice: the ship the
     * player is aboard now did not hear it.
     *
     * @param line the words heard
     * @param heard the computer that heard them, taken when the microphone opened
     * @return whether it was taken
     */
    public boolean submitHeard(String line, Hearing heard) {
        Objects.requireNonNull(heard, "heard");
        String text = Objects.requireNonNull(line, "line").strip();
        if (text.isEmpty()) {
            return false;
        }
        Ship ship = active;
        if (ship.computer != heard.computer()) {
            ship.log.add(ChatLog.Kind.NOTICE, heard.computer() == 0
                    ? "You were aboard no ship when you gave that order; say it again."
                    : "You left the " + (heard.shipName().isEmpty() ? "ship" : heard.shipName())
                            + " before the order was heard; say it again.");
            return false;
        }
        cancel();
        submit(text, true);
        return true;
    }

    /** Stops the running turn, any order waiting for it, and anything being said. */
    public void cancel() {
        List<CancelToken> live;
        synchronized (turns) {
            live = List.copyOf(turns);
        }
        live.forEach(CancelToken::cancel);
        speech.stop();
    }

    /** Admits a turn unless one not cancelled is running or waiting. */
    private boolean begin(CancelToken turn) {
        synchronized (turns) {
            if (turns.stream().anyMatch(other -> !other.cancelled())) {
                return false;
            }
            turns.add(turn);
            return true;
        }
    }

    private void end(CancelToken turn) {
        synchronized (turns) {
            turns.remove(turn);
        }
    }

    /** Forgets the conversation with this ship's computer, and its screen. */
    public void clearHistory() {
        cancel();
        Ship ship = active;
        ship.conversation.clear();
        ship.log.clear();
        ship.log.add(ChatLog.Kind.NOTICE, "Conversation cleared.");
    }

    /**
     * A shipwide announcement arrived (ADR-0136 D9).
     *
     * @param speaker who made it
     * @param text what they announced
     */
    public void announcement(String speaker, String text) {
        active.log.add(ChatLog.Kind.ANNOUNCEMENT, speaker.isEmpty() ? text : speaker + ": " + text);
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
        active.log.add(ChatLog.Kind.ALERT, text);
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

    private void console(Ship ship, String text) {
        TypedConsole.Parsed parsed = TypedConsole.parse(text, catalog.get().tools());
        if (parsed instanceof TypedConsole.Parsed.Help help) {
            ship.log.add(ChatLog.Kind.NOTICE, "Help", List.of(help.text().split("\n")));
            return;
        }
        if (parsed instanceof TypedConsole.Parsed.Error error) {
            ship.log.add(ChatLog.Kind.ERROR, error.message());
            return;
        }
        TypedConsole.Parsed.Call call = (TypedConsole.Parsed.Call) parsed;
        ship.log.add(ChatLog.Kind.TOOL, call.tool() + " " + call.arguments());
        CompletableFuture<ToolGateway.Outcome> answer = ship.tools.call(call.tool(), call.arguments());
        answer.whenComplete((outcome, failure) -> {
            if (failure != null || outcome == null) {
                ship.log.add(ChatLog.Kind.ERROR, call.tool() + ": the request could not reach the ship.");
                return;
            }
            List<String> lines = ResultText.lines(outcome.status(), outcome.body());
            ship.log.add(ChatLog.Kind.RESULT, call.tool() + ": " + lines.get(0), lines.subList(1, lines.size()));
        });
    }

    private void show(Ship ship, AgentEvent event, CancelToken turn) {
        if (event instanceof AgentEvent.ToolRequested requested) {
            ship.log.add(ChatLog.Kind.TOOL, requested.tool() + " " + requested.arguments());
        } else if (event instanceof AgentEvent.ToolAnswered answered) {
            List<String> lines = ResultText.lines(answered.status(), answered.body());
            ship.log.add(ChatLog.Kind.RESULT, answered.tool() + ": " + lines.get(0), lines.subList(1, lines.size()));
        } else if (event instanceof AgentEvent.Replied replied) {
            ship.log.add(ChatLog.Kind.LUMEN, replied.text());
            // An answer about a ship the player has left is kept in her log, and not said aloud aboard another; nor is
            // one that arrived as its order was cancelled, after the speech was stopped for the next.
            if (settings.voice().speak() && ship == active && !turn.cancelled()) {
                speech.speak(replied.text());
            }
        } else if (event instanceof AgentEvent.Retrying retrying) {
            ship.log.add(ChatLog.Kind.NOTICE, "The model is busy; asking again in "
                    + Math.max(1, (retrying.waitMillis() + 999) / 1000) + " s.");
        } else if (event instanceof AgentEvent.Failed failed) {
            ship.log.add(ChatLog.Kind.ERROR, failed.message());
        } else if (event instanceof AgentEvent.Finished finished && finished.end() == AgentEvent.End.CANCELLED) {
            ship.log.add(ChatLog.Kind.NOTICE, "Cancelled.");
        }
    }

    private void keep(Ship ship) {
        if (ship.computer > 0 && settings.keepHistory()) {
            histories.save(ship.computer, ship.conversation);
        }
    }

    private void trim() {
        while (ships.size() > MAX_SHIPS) {
            Ship eldest = ships.values().iterator().next();
            if (eldest == active) {
                break;
            }
            keep(eldest);
            ships.remove(eldest.computer);
        }
    }

    private static void keepWordsOnly(Conversation conversation) {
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
