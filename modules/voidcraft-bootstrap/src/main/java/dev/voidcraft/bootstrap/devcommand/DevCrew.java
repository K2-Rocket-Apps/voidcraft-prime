package dev.voidcraft.bootstrap.devcommand;

import dev.voidcraft.diagnostics.crew.CrewInspector;
import dev.voidcraft.domain.crew.CrewPostResult;
import dev.voidcraft.domain.crew.CrewSystem;
import dev.voidcraft.domain.crew.CrewTaskReport;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.crew.CrewActor;
import dev.voidcraft.model.crew.CrewActorState;
import dev.voidcraft.model.crew.CrewPriority;
import dev.voidcraft.model.crew.CrewReachability;
import dev.voidcraft.model.crew.CrewTaskId;
import dev.voidcraft.model.crew.CrewWork;
import dev.voidcraft.model.repair.RepairToolId;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.time.TickStamp;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;

/**
 * {@code /voidcraftdev crew <ship> ...} and {@code inspect crew} (ADR-0112): the developer's handle on the shared
 * crew framework. Every verb goes through the framework's own public operations — enlisting, dismissing,
 * suspending an actor, posting an order to the board, cancelling one — so what a crew actor then does is decided
 * by the scheduler and carried out through the station pipeline or the repair gate, exactly as it would be for
 * work any other producer posted.
 */
final class DevCrew {

    private static final String USAGE = "crew <ship> enlist <role[,role...]> [tool] | dismiss <actor>"
            + " | suspend <actor> | disconnect <actor> | resume <actor> | order throttle <0-100> | cancel <task>";

    private DevCrew() {
    }

    static List<String> inspect(CrewSystem crew, ShipKey ship, TickStamp tick) {
        return new CrewInspector(crew).inspect(ship, tick);
    }

    static String run(CrewSystem crew, ShipKey ship, String request, TickStamp tick) {
        String[] words = request.trim().split("\\s+");
        if (words.length == 0 || words[0].isEmpty()) {
            throw new DevCommandException(USAGE);
        }
        return switch (words[0].toLowerCase(Locale.ROOT)) {
            case "enlist" -> enlist(crew, ship, words, tick);
            case "dismiss" -> aboard(crew, ship, words, key -> crew.dismiss(key, tick), "dismissed");
            case "suspend" -> aboard(crew, ship, words,
                    key -> crew.suspend(key, CrewActorState.SUSPENDED, tick), "suspended");
            case "disconnect" -> aboard(crew, ship, words,
                    key -> crew.suspend(key, CrewActorState.DISCONNECTED, tick), "disconnected");
            case "resume" -> aboard(crew, ship, words, key -> crew.resume(key, tick), "resumed");
            case "order" -> order(crew, ship, words, tick);
            case "cancel" -> {
                CrewTaskId task = new CrewTaskId(positive(words, 1, "task"));
                boolean ours = crew.task(task).map(live -> live.ship().equals(ship)).orElse(false);
                yield ours && crew.cancel(task, tick) ? "cancelled " + task : "no live task " + task + " on " + ship;
            }
            default -> throw new DevCommandException(USAGE);
        };
    }

    private static String enlist(CrewSystem crew, ShipKey ship, String[] words, TickStamp tick) {
        if (words.length < 2) {
            throw new DevCommandException(USAGE);
        }
        Set<StationRole> roles = new LinkedHashSet<>();
        for (String name : words[1].split(",")) {
            if (!name.isEmpty()) {
                roles.add(role(name));
            }
        }
        if (roles.isEmpty()) {
            throw new DevCommandException("name at least one role, e.g. enlist helm");
        }
        Set<RepairToolId> tools = new LinkedHashSet<>();
        if (words.length > 2) {
            String[] parts = words[2].split(":", 2);
            if (parts.length != 2 || parts[0].isEmpty() || parts[1].isEmpty()) {
                throw new DevCommandException("a tool is namespace:path, e.g. voidcraft:conduit_splicer");
            }
            try {
                tools.add(new RepairToolId(parts[0], parts[1]));
            } catch (IllegalArgumentException invalid) {
                throw new DevCommandException("not a tool id: " + words[2] + " (" + invalid.getMessage() + ")");
            }
        }
        Optional<CrewActor> enlisted = crew.enlist(ship, roles, tools, tick);
        return enlisted.map(actor -> "enlisted actor " + actor.actor().value() + " as " + roles.stream()
                        .map(StationRole::path).toList() + (tools.isEmpty() ? "" : " with " + tools))
                .orElse("refused: the ship's crew is full");
    }

    private static String order(CrewSystem crew, ShipKey ship, String[] words, TickStamp tick) {
        if (words.length != 3 || !words[1].equalsIgnoreCase("throttle")) {
            throw new DevCommandException("order throttle <0-100>");
        }
        long percent = number(words, 2, "percent");
        if (percent < 0L || percent > 100L) {
            throw new DevCommandException("throttle is 0 to 100");
        }
        String key = "dev:helm-throttle";
        CrewPostResult posted = crew.post(ship, new CrewTaskReport(key, StationRoles.HELM,
                new CrewWork.StationOrder(StationCommandKinds.HELM_SET_THROTTLE, CommandTarget.NONE,
                        new CommandPayload.HelmThrottlePayload((int) percent * 10, false)),
                CrewPriority.of(800, 500), Optional.empty(), CrewReachability.REACHABLE, tick.tick()), tick);
        return posted.status() + " " + posted.task().map(CrewTaskId::toString).orElse("") + " (" + key + ")";
    }

    private static StationRole role(String name) {
        String path = name.toLowerCase(Locale.ROOT).replace("voidcraft:", "");
        for (StationRole role : StationRoles.builtIn()) {
            if (role.path().equals(path)) {
                return role;
            }
        }
        throw new DevCommandException("unknown role '" + name + "'; one of " + StationRoles.builtIn().stream()
                .map(StationRole::path).toList());
    }

    /** Applies a verb to the named actor when they crew this ship, and says what happened. */
    private static String aboard(CrewSystem crew, ShipKey ship, String[] words, Predicate<ActorKey> verb,
            String done) {
        ActorKey key = new ActorKey(positive(words, 1, "actor"));
        boolean ours = crew.actor(key).map(actor -> actor.ship().equals(ship)).orElse(false);
        return ours && verb.test(key) ? done + " " + words[1] : missing(words);
    }

    private static long number(String[] words, int index, String what) {
        if (words.length <= index) {
            throw new DevCommandException(USAGE);
        }
        try {
            return Long.parseLong(words[index]);
        } catch (NumberFormatException notANumber) {
            throw new DevCommandException(what + " must be a number, got '" + words[index] + "'");
        }
    }

    private static long positive(String[] words, int index, String what) {
        long value = number(words, index, what);
        if (value <= 0L) {
            throw new DevCommandException(what + " must be positive, got " + value);
        }
        return value;
    }

    private static String missing(String[] words) {
        return "no crew actor " + words[1] + " aboard in that state";
    }
}
