package dev.voidcraft.bootstrap.match;

import dev.voidcraft.application.match.MatchParticipantPort;
import dev.voidcraft.application.match.MatchRefusedException;
import dev.voidcraft.application.match.ServerAdminControl;
import dev.voidcraft.model.match.MatchResults;
import dev.voidcraft.model.ship.ShipKey;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.OptionalInt;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Server-thread administration of the active match and the FIFO waiting roster. */
public final class MatchAdminService implements ServerAdminControl {

    public static final int MAX_QUEUE_PLAYERS = 128;

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft-match");

    private final MatchRuntime match;
    private final MatchParticipantPort participants;
    private final int minPlayers;
    private final int maxPlayers;
    private final int defaultShips;
    private final Function<UUID, Boolean> moveToLobby;
    private final BiFunction<ShipKey, Inspection, List<String>> inspect;
    private final LinkedHashSet<UUID> queue = new LinkedHashSet<>();

    public MatchAdminService(MatchRuntime match, MatchParticipantPort participants, int minPlayers, int maxPlayers,
            int defaultShips, Function<UUID, Boolean> moveToLobby,
            BiFunction<ShipKey, Inspection, List<String>> inspect) {
        if (minPlayers < 1 || minPlayers > MatchResults.MAX_PARTICIPANTS) {
            throw new IllegalArgumentException("queue minimum must be 1 to " + MatchResults.MAX_PARTICIPANTS);
        }
        if (maxPlayers < minPlayers || maxPlayers > MAX_QUEUE_PLAYERS) {
            throw new IllegalArgumentException("queue capacity must be " + minPlayers + " to " + MAX_QUEUE_PLAYERS);
        }
        if (defaultShips < 1 || defaultShips > MatchDefinition.MAX_SHIPS_PER_SIDE) {
            throw new IllegalArgumentException("default ships per side must be 1 or 2");
        }
        this.match = Objects.requireNonNull(match, "match");
        this.participants = Objects.requireNonNull(participants, "participants");
        this.minPlayers = minPlayers;
        this.maxPlayers = maxPlayers;
        this.defaultShips = defaultShips;
        this.moveToLobby = Objects.requireNonNull(moveToLobby, "moveToLobby");
        this.inspect = Objects.requireNonNull(inspect, "inspect");
    }

    @Override
    public List<String> status() {
        return match.status();
    }

    @Override
    public List<String> start(OptionalInt shipsPerSide, OptionalInt timeLimitSeconds, String operator) {
        int ships = shipsPerSide.orElse(defaultShips);
        List<UUID> waiting = queuedPlayers();
        List<UUID> selected = waiting.stream().limit(match.seatCapacity(ships)).toList();
        // A headless operator may start a rehearsal with nobody queued. A populated queue obeys its minimum.
        if (!waiting.isEmpty() && selected.size() < minPlayers) {
            throw new MatchRefusedException("the selected match can take " + selected.size()
                    + " queued player(s), below the configured queue minimum of " + minPlayers);
        }
        List<String> started = match.start(selected, OptionalInt.of(ships), timeLimitSeconds, operator);
        queue.removeAll(selected);
        return started;
    }

    @Override
    public List<String> abort(String operator) {
        return match.abort(operator);
    }

    @Override
    public List<String> extend(int seconds, String operator) {
        return match.extend(seconds, operator);
    }

    @Override
    public List<String> queue() {
        List<UUID> waiting = queuedPlayers();
        String names = waiting.isEmpty() ? "" : ": " + String.join(", ",
                waiting.stream().map(participants::name).toList());
        return List.of("Queue: " + waiting.size() + "/" + maxPlayers + " player(s)" + names);
    }

    /** FIFO snapshot of connected waiting players. Legacy match starts can also take them out of the queue. */
    public List<UUID> queuedPlayers() {
        queue.removeIf(person -> !participants.online(person) || match.hasParticipant(person));
        return List.copyOf(queue);
    }

    @Override
    public List<String> clearQueue(String operator) {
        int count = queuedPlayers().size();
        queue.clear();
        LOGGER.info("match queue: {} cleared {} waiting player(s)", operator, count);
        return List.of("Cleared " + count + " queued player(s).");
    }

    @Override
    public List<String> kick(UUID player, String operator) {
        List<String> dismissed = match.kick(player, operator);
        if (!moveToLobby.apply(player)) {
            return List.of(String.join(" ", dismissed), "Could not move the player to the configured lobby.");
        }
        return dismissed;
    }

    @Override
    public List<String> move(UUID player, Destination destination, String operator) {
        if (match.hasParticipant(player)) {
            throw new MatchRefusedException("the player is in the match; use /vcadmin player kick-from-match first");
        }
        String name = participants.name(player);
        boolean waiting = destination == Destination.QUEUE;
        List<UUID> queued = queuedPlayers();
        if (waiting && queued.contains(player)) {
            return List.of(name + " is already queued.");
        }
        if (waiting && queued.size() >= maxPlayers) {
            throw new MatchRefusedException("the queue is full (" + maxPlayers + " players)");
        }
        if (!moveToLobby.apply(player)) {
            throw new MatchRefusedException("could not move " + name + " to the configured lobby");
        }
        if (waiting) {
            queue.add(player);
        } else {
            queue.remove(player);
        }
        LOGGER.info("match queue: {} moved {} to {}", operator, name, waiting ? "queue" : "lobby");
        return List.of(name + (waiting ? " moved to the lobby and queued." : " moved to the lobby."));
    }

    @Override
    public List<String> arenaCheck() {
        return match.arenaCheck();
    }

    @Override
    public List<String> shipIds() {
        return match.activeShipIds();
    }

    @Override
    public List<String> inspect(ShipKey ship, Inspection inspection) {
        return inspect.apply(ship, inspection);
    }
}
