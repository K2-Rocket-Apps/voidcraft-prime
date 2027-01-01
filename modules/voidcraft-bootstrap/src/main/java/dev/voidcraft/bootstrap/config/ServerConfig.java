package dev.voidcraft.bootstrap.config;

import dev.voidcraft.application.damage.DamageClaim;
import dev.voidcraft.application.damage.DamageClaimFile;
import dev.voidcraft.application.damage.UnclaimedShips;
import dev.voidcraft.application.scenario.ScenarioStage.BuildTuning;
import dev.voidcraft.bootstrap.match.MatchArena;
import dev.voidcraft.bootstrap.match.MatchDefinition;
import dev.voidcraft.model.shield.ShieldTuning;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.ToIntFunction;

/** The effective, immutable operator settings for one server process. */
public record ServerConfig(
        Profile profile, boolean devCommands, int adminLevel, Match match, MatchArena arena, Optional<Lobby> lobby,
        Queue queue, UnclaimedShips unclaimed, Optional<Map<ShipKey, DamageClaim>> claims, String shieldTuning,
        boolean worldResidency, BuildTuning buildTuning, Optional<String> logLevel) {

    public static final String FILE = "voidcraft-server.json";
    private static final long MAX_BYTES = 1_048_576;
    /**
     * How long a streamed hull's build may take of one server tick by default. The USS Cosco's 344 plans went in
     * five a tick, 250 to 578 ms of the server thread a tick for 64 ticks; at this budget each tick puts in one, and
     * the same plans go in, in the same order, over more ticks.
     */
    static final int DEFAULT_BUILD_MILLIS_PER_TICK = 15;
    private static final int WORLD_LIMIT = 29_999_984;

    public enum Profile {
        PRODUCTION, DEVELOPMENT
    }

    public record Match(int shipsPerSide, int timeLimitSeconds, int countdownSeconds, int repairWindowSeconds,
            int resultsSeconds, int abandonSeconds, int stagingWatchdogSeconds, int resetWatchdogSeconds,
            int historyCount) {
    }

    public record Lobby(DimensionKey dimension, BlockCell cell) {
    }

    public record Queue(int minPlayers, int maxPlayers) {
    }

    public MatchDefinition definition(int shipsPerSide) {
        MatchDefinition fleet = MatchDefinition.alphaFleetBattle(shipsPerSide);
        return new MatchDefinition(fleet.id(), fleet.title(), fleet.sides(), fleet.outcome(),
                match.countdownSeconds() * 20, match.timeLimitSeconds() * 20, match.repairWindowSeconds() * 20,
                match.resultsSeconds() * 20, match.abandonSeconds() * 20, match.stagingWatchdogSeconds() * 20,
                match.resetWatchdogSeconds() * 20);
    }

    /** File keys take precedence independently. An omitted key uses its legacy property, if any, or the default. */
    public static ServerConfig load(Path directory, Function<String, String> legacy, Consumer<String> log) {
        Path file = directory.resolve(FILE);
        try {
            boolean present = !Files.notExists(file);
            Values root = new Values("", present ? read(file) : Map.of(), legacy, log);
            root.keys("schema", "profile", "devCommands", "admin", "match", "arena", "lobby", "queue", "protection",
                    "shieldTuning", "vs", "scenario", "logging");
            if (present) {
                root.required("schema");
                root.integer("schema", 1, 1, 1);
            }
            ServerConfig config = parse(root);
            log.accept("config=" + file + (present ? " schema=1" : " (defaults and legacy properties)")
                    + " profile=" + config.profile().name().toLowerCase(Locale.ROOT)
                    + " devCommands=" + config.devCommands());
            return config;
        } catch (IOException | StrictJson.FormatException | IllegalArgumentException invalid) {
            throw new IllegalArgumentException("Invalid Voidcraft server config " + file + ": "
                    + invalid.getMessage(), invalid);
        }
    }

    private static Map<?, ?> read(Path file) throws IOException, StrictJson.FormatException {
        if (Files.size(file) > MAX_BYTES) {
            throw new IllegalArgumentException("file size must be at most 1 MiB");
        }
        if (StrictJson.parseConfig(Files.readString(file)) instanceof Map<?, ?> object) {
            return object;
        }
        throw new IllegalArgumentException("the document must be a JSON object");
    }

    private static ServerConfig parse(Values root) {
        Profile profile = Profile.valueOf(root.choice("profile", "production", "production", "development")
                .toUpperCase(Locale.ROOT));
        Values admin = root.child("admin", "permissionLevel");
        String legacyLevel = admin.legacyGroup("voidcraft.match.permissionLevel", admin.has("permissionLevel"),
                "permissionLevel");
        int adminLevel = admin.integer("permissionLevel", legacyPermissionLevel(legacyLevel), 3, 4);
        Values queue = root.child("queue", "minPlayers", "maxPlayers");
        int queueMax = queue.integer("maxPlayers", 32, 1, 128);
        Match match = match(root);
        int defaultSeats = MatchDefinition.alphaFleetBattle(match.shipsPerSide()).seats();
        Values protection = root.child("protection", "unclaimed", "claims");
        String unclaimed = protection.legacyChoice("unclaimed", UnclaimedShips.PROPERTY, "open", "open", "protected");
        Values vs = root.child("vs", "worldResidency");
        Values scenario = root.child("scenario", "buildMutationsPerTick", "keepWholeArena", "buildMillisPerTick");
        Values logging = root.child("logging", "level");
        return new ServerConfig(profile, root.legacyBoolean("devCommands", "voidcraft.devCommands", false), adminLevel,
                match, arena(root), lobby(root),
                new Queue(queue.integer("minPlayers", 1, 1, Math.min(queueMax, defaultSeats)), queueMax),
                UnclaimedShips.named(unclaimed).orElseThrow(), claims(protection),
                root.legacyChoice("shieldTuning", "voidcraft.shieldTuning", ShieldTuning.STANDARD_PROFILE,
                        ShieldTuning.STANDARD_PROFILE, ShieldTuning.ISSUE_21_PROFILE),
                vs.legacyBoolean("worldResidency", "voidcraft.vs.worldResidency", true),
                new BuildTuning(scenario.legacyInteger("buildMutationsPerTick",
                        "voidcraft.scenario.buildMutationsPerTick", 16_384, 1, Integer.MAX_VALUE,
                        value -> Integer.parseInt(value.trim())),
                        scenario.legacyBoolean("keepWholeArena", "voidcraft.scenario.keepWholeArena", false),
                        scenario.legacyInteger("buildMillisPerTick", "voidcraft.scenario.buildMillisPerTick",
                                DEFAULT_BUILD_MILLIS_PER_TICK, 0, 1_000, value -> Integer.parseInt(value.trim()))
                                * 1_000_000L),
                logging.has("level") ? Optional.of(logging.choice("level", "info", "trace", "debug", "info")) :
                        Optional.empty());
    }

    private static int legacyPermissionLevel(String value) {
        try {
            return value == null ? 3 : Math.max(3, Math.min(4, Integer.decode(value)));
        } catch (NumberFormatException invalid) {
            return 3;
        }
    }

    private static Match match(Values root) {
        Values match = root.child("match", "shipsPerSide", "timeLimitSeconds", "countdownSeconds",
                "repairWindowSeconds", "resultsSeconds", "abandonSeconds", "stagingWatchdogSeconds",
                "resetWatchdogSeconds", "historyCount");
        return new Match(match.integer("shipsPerSide", 1, 1, 2),
                match.integer("timeLimitSeconds", 900, 10, 3600),
                match.integer("countdownSeconds", 10, 1, 120),
                match.integer("repairWindowSeconds", 60, 1, 3600),
                match.integer("resultsSeconds", 30, 1, 600),
                match.integer("abandonSeconds", 60, 1, 3600),
                match.integer("stagingWatchdogSeconds", 180, 1, 3600),
                match.integer("resetWatchdogSeconds", 10, 1, 600),
                match.legacyInteger("historyCount", "voidcraft.match.historyCount", 100, 1, 1_000, Integer::decode));
    }

    private static Optional<Map<ShipKey, DamageClaim>> claims(Values protection) {
        if (!protection.has("claims")) {
            return Optional.empty();
        }
        Object value = protection.get("claims");
        if (!(value instanceof List<?> list) || list.stream().anyMatch(line -> !(line instanceof String))) {
            throw protection.invalid("claims", "a list of strings in ship.<id>=<owner UUID>[,<ally UUID>...] form");
        }
        try {
            return Optional.of(DamageClaimFile.parse(list.stream().map(String.class::cast).toList()));
        } catch (IllegalArgumentException invalid) {
            throw protection.invalid("claims", "valid ship.<id>=<owner UUID>[,<ally UUID>...] lines ("
                    + invalid.getMessage() + ")");
        }
    }

    private static MatchArena arena(Values root) {
        Values arena = root.child("arena", "dimension", "x", "y", "z", "halfX", "halfY", "halfZ", "spawnGap",
                "edgeWarning", "outOfBoundsSeconds");
        boolean location = arena.hasAny("dimension", "x", "y", "z");
        boolean size = arena.hasAny("halfX", "halfY", "halfZ");
        MatchArena legacy = MatchArena.parse(arena.legacyGroup(MatchArena.PROPERTY, location, "dimension/x/y/z"),
                arena.legacyGroup(MatchArena.HALF_EXTENTS_PROPERTY, size, "halfX/halfY/halfZ"),
                arena.legacyGroup(MatchArena.SPAWN_GAP_PROPERTY, arena.has("spawnGap"), "spawnGap"));
        int halfX = arena.integer("halfX", legacy.halfX(), 48, 768);
        int halfY = arena.integer("halfY", legacy.halfY(), 48, 768);
        int halfZ = arena.integer("halfZ", legacy.halfZ(), 48, 768);
        WorldPoint centre = legacy.centre();
        if (location) {
            centre = new WorldPoint(arena.integer("x", (int) Math.floor(centre.x()), -WORLD_LIMIT, WORLD_LIMIT) + 0.5,
                    arena.integer("y", (int) centre.y(), -2032, 2031),
                    arena.integer("z", (int) Math.floor(centre.z()), -WORLD_LIMIT, WORLD_LIMIT) + 0.5);
        }
        return new MatchArena(arena.dimension("dimension", legacy.dimension()), centre, halfX, halfY, halfZ,
                arena.integer("spawnGap", legacy.spawnGap(), 1, 1536),
                arena.integer("edgeWarning", legacy.edgeWarning(), 0, Math.min(halfX, Math.min(halfY, halfZ)) - 1),
                arena.integer("outOfBoundsSeconds", 10, 1, 600) * 20);
    }

    private static Optional<Lobby> lobby(Values root) {
        if (!root.has("lobby")) {
            return Optional.empty();
        }
        Values lobby = root.child("lobby", "dimension", "x", "y", "z");
        for (String key : List.of("dimension", "x", "y", "z")) {
            lobby.required(key);
        }
        return Optional.of(new Lobby(lobby.dimension("dimension", null),
                new BlockCell(lobby.integer("x", 0, -WORLD_LIMIT, WORLD_LIMIT),
                        lobby.integer("y", 0, -2032, 2031), lobby.integer("z", 0, -WORLD_LIMIT, WORLD_LIMIT))));
    }

    private record Values(String prefix, Map<?, ?> values, Function<String, String> legacy, Consumer<String> log) {

        Object get(String name) {
            return values.get(name);
        }

        boolean has(String name) {
            return values.containsKey(name);
        }

        boolean hasAny(String... names) {
            return java.util.Arrays.stream(names).anyMatch(this::has);
        }

        void keys(String... allowed) {
            Set<String> known = Set.of(allowed);
            for (Object name : values.keySet()) {
                if (!known.contains(name)) {
                    throw invalid(name.toString(), "a supported key (" + String.join(", ", allowed) + ")");
                }
            }
        }

        void required(String name) {
            if (!has(name)) {
                throw invalid(name, "present");
            }
        }

        Values child(String name, String... keys) {
            Object value = get(name);
            if (has(name) && !(value instanceof Map<?, ?>)) {
                throw invalid(name, "an object");
            }
            Values child = new Values(prefix + name + ".", value instanceof Map<?, ?> map ? map : Map.of(), legacy,
                    log);
            child.keys(keys);
            return child;
        }

        int integer(String name, int fallback, int min, int max) {
            if (!has(name)) {
                return fallback;
            }
            if (get(name) instanceof Long number && number >= min && number <= max) {
                return number.intValue();
            }
            throw invalid(name, "an integer in " + min + ".." + max);
        }

        int legacyInteger(String name, String property, int fallback, int min, int max, ToIntFunction<String> parse) {
            String value = legacyGroup(property, has(name), name);
            if (value != null) {
                try {
                    int parsed = parse.applyAsInt(value);
                    if (parsed >= min && parsed <= max) {
                        fallback = parsed;
                    } else {
                        log.accept("ignoring -D" + property + " outside " + min + ".." + max + "; using " + fallback);
                    }
                } catch (NumberFormatException invalid) {
                    log.accept("ignoring -D" + property + " outside " + min + ".." + max + "; using " + fallback);
                }
            }
            return integer(name, fallback, min, max);
        }

        boolean legacyBoolean(String name, String property, boolean fallback) {
            String value = legacyGroup(property, has(name), name);
            if (get(name) instanceof Boolean flag) {
                return flag;
            }
            if (has(name)) {
                throw invalid(name, "true or false");
            }
            if (value == null) {
                return fallback;
            }
            // The old residency switch only disabled on literal false; the other switches only enabled on true.
            return fallback ? !"false".equalsIgnoreCase(value) : "true".equalsIgnoreCase(value);
        }

        String choice(String name, String fallback, String... allowed) {
            if (!has(name)) {
                return fallback;
            }
            if (get(name) instanceof String value && Set.of(allowed).contains(value)) {
                return value;
            }
            throw invalid(name, "one of " + String.join(", ", allowed));
        }

        String legacyChoice(String name, String property, String fallback, String... allowed) {
            String value = legacyGroup(property, has(name), name);
            if (value != null && !value.isBlank()) {
                String normalized = value.trim().toLowerCase(Locale.ROOT);
                if (Set.of(allowed).contains(normalized)) {
                    fallback = normalized;
                } else {
                    if (UnclaimedShips.PROPERTY.equals(property)) {
                        fallback = "protected";
                    }
                    log.accept("ignoring invalid -D" + property + "; allowed: " + String.join(", ", allowed)
                            + "; using " + fallback);
                }
            }
            return choice(name, fallback, allowed);
        }

        String legacyGroup(String property, boolean overridden, String key) {
            String value = legacy.apply(property);
            if (value != null && overridden) {
                log.accept(prefix + key + " overrides -D" + property);
                return null;
            }
            return value;
        }

        DimensionKey dimension(String name, DimensionKey fallback) {
            if (!has(name)) {
                return fallback;
            }
            if (get(name) instanceof String value && value.matches("[a-z0-9_.-]+:[a-z0-9_./-]+")) {
                String[] parts = value.split(":", 2);
                return new DimensionKey(parts[0], parts[1]);
            }
            throw invalid(name, "a dimension ID in namespace:path form");
        }

        IllegalArgumentException invalid(String key, String allowed) {
            return new IllegalArgumentException(prefix + key + " must be " + allowed);
        }
    }
}
