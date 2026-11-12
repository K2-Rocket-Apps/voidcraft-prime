package dev.voidcraft.application.damage;

import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.actor.ActorKeys;
import dev.voidcraft.model.ship.ShipKey;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** Strict, bounded server-save claim configuration loaded only at start or operator reload. */
public final class DamageClaimFile {

    private static final long MAX_BYTES = 1_048_576L;
    private static final int MAX_CLAIMS = 4_096;
    private static final int MAX_ALLIES = 64;

    private DamageClaimFile() {
    }

    /** Missing file disables protection composition; malformed input keeps the previous snapshot. */
    public static boolean reload(Path path, DamageClaimRegistry registry) {
        Objects.requireNonNull(path, "path");
        Objects.requireNonNull(registry, "registry");
        if (!Files.exists(path)) {
            registry.disable();
            return false;
        }
        try {
            if (Files.size(path) > MAX_BYTES) {
                throw new IllegalArgumentException("damage claim file exceeds 1 MiB");
            }
            registry.replace(parse(Files.readAllLines(path)));
            return true;
        } catch (IOException failed) {
            throw new IllegalArgumentException("cannot read server damage claims", failed);
        }
    }

    /** Validates a set of claim lines without mutating the live registry. */
    public static Map<ShipKey, DamageClaim> parse(java.util.List<String> lines) {
        Map<ShipKey, DamageClaim> parsed = new LinkedHashMap<>();
        int lineNumber = 0;
        for (String raw : lines) {
            lineNumber++;
            if (raw.length() > 4_096) {
                throw new IllegalArgumentException("claim line " + lineNumber + " is too long");
            }
            String line = raw.trim();
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            int equals = line.indexOf('=');
            if (equals < 6 || !line.startsWith("ship.") || equals == line.length() - 1
                    || line.indexOf('=', equals + 1) >= 0) {
                throw new IllegalArgumentException("malformed claim line " + lineNumber);
            }
            ShipKey ship = new ShipKey(Long.parseLong(line.substring(5, equals).trim()));
            String[] tokens = line.substring(equals + 1).split(",", -1);
            if (tokens.length > MAX_ALLIES + 1) {
                throw new IllegalArgumentException("too many allies on line " + lineNumber);
            }
            ActorKey owner = actor(tokens[0]);
            Set<ActorKey> allies = new HashSet<>();
            for (int index = 1; index < tokens.length; index++) {
                if (!allies.add(actor(tokens[index]))) {
                    throw new IllegalArgumentException("duplicate ally on line " + lineNumber);
                }
            }
            if (parsed.putIfAbsent(ship, new DamageClaim(owner, allies)) != null) {
                throw new IllegalArgumentException("duplicate ship claim on line " + lineNumber);
            }
            if (parsed.size() > MAX_CLAIMS) {
                throw new IllegalArgumentException("too many ship claims");
            }
        }
        return Map.copyOf(parsed);
    }

    private static ActorKey actor(String token) {
        String value = token.trim();
        if (value.startsWith("actor:")) {
            return new ActorKey(Long.parseLong(value.substring(6)));
        }
        return ActorKeys.fromUuid(UUID.fromString(value));
    }
}
