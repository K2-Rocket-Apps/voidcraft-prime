package dev.voidcraft.persistence.match;

import dev.voidcraft.model.match.MatchResults;
import dev.voidcraft.model.match.MatchResults.ActorRow;
import dev.voidcraft.model.match.MatchResults.Award;
import dev.voidcraft.model.match.MatchResults.Family;
import dev.voidcraft.model.match.MatchResults.Health;
import dev.voidcraft.model.match.MatchResults.Role;
import dev.voidcraft.model.match.MatchResults.ShipRow;
import dev.voidcraft.model.match.MatchResults.SideRow;
import dev.voidcraft.model.match.MatchResults.TickStats;
import dev.voidcraft.model.match.MatchResults.Timings;
import dev.voidcraft.model.match.MatchResults.Totals;
import dev.voidcraft.model.match.MatchResults.WeaponCount;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** Strict, readable schema-versioned JSON for durable match results. */
public final class MatchRecordCodec {

    public static final int SCHEMA_VERSION = 2;
    public static final int MAX_RECORD_BYTES = 256 * 1024;
    private static final int MAX_DEPTH = 24;

    /** Encodes one immutable result as bounded UTF-8 JSON. */
    public byte[] encode(MatchResults result) {
        Objects.requireNonNull(result, "result");
        validate(result);
        StringBuilder json = new StringBuilder(4096);
        json.append('{');
        numberField(json, "schemaVersion", SCHEMA_VERSION);
        field(json, "matchId", quote(result.matchId().toString()));
        field(json, "definition", quote(result.definition()));
        field(json, "outcome", quote(result.outcome()));
        field(json, "cause", quote(result.cause()));
        numberField(json, "winner", result.winner());
        field(json, "participants", array(result.participants().stream().map(id -> quote(id.toString())).toList()));
        field(json, "ships", array(result.ships().stream().map(MatchRecordCodec::shipJson).toList()));
        field(json, "actors", array(result.actors().stream().map(MatchRecordCodec::actorJson).toList()));
        field(json, "sides", array(result.sides().stream().map(MatchRecordCodec::sideJson).toList()));
        field(json, "awards", array(result.awards().stream().map(MatchRecordCodec::awardJson).toList()));
        field(json, "timings", timingsJson(result.timings()));
        field(json, "ticks", ticksJson(result.ticks()));
        field(json, "health", result.health().map(MatchRecordCodec::healthJson).orElse("null"));
        json.append('}');
        byte[] bytes = json.toString().getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_RECORD_BYTES) {
            throw invalid("record exceeds " + MAX_RECORD_BYTES + " bytes");
        }
        return bytes;
    }

    /** The operator log payload uses the same values and units as the archived JSON. */
    public static String healthSummary(MatchResults result) {
        StringBuilder json = new StringBuilder("{");
        field(json, "matchId", quote(result.matchId().toString()));
        field(json, "outcome", quote(result.outcome()));
        numberField(json, "winner", result.winner());
        field(json, "timings", timingsJson(result.timings()));
        field(json, "ticks", ticksJson(result.ticks()));
        field(json, "health", healthJson(result.health().orElseThrow()));
        return json.append('}').toString();
    }

    /** Decodes both supported schemas and rejects malformed or oversized input. */
    public MatchResults decode(byte[] bytes) {
        Objects.requireNonNull(bytes, "bytes");
        if (bytes.length == 0 || bytes.length > MAX_RECORD_BYTES) {
            throw invalid("record size must be between 1 and " + MAX_RECORD_BYTES + " bytes");
        }
        try {
            String text = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
            Object parsed = new JsonParser(text).parse();
            Map<String, Object> root = object(parsed, "record");
            long version = integer(root.get("schemaVersion"), "schemaVersion");
            if (version == 1) {
                keys(root, "record", "schemaVersion", "matchId", "definition", "outcome", "cause", "winner",
                        "participants", "ships", "actors", "sides", "awards", "timings", "ticks");
            } else if (version == SCHEMA_VERSION) {
                keys(root, "record", "schemaVersion", "matchId", "definition", "outcome", "cause", "winner",
                        "participants", "ships", "actors", "sides", "awards", "timings", "ticks", "health");
            } else {
                throw invalid("unsupported schema version " + version);
            }
            MatchResults result = new MatchResults(uuid(root.get("matchId"), "matchId"),
                    string(root.get("definition"), "definition", 256),
                    string(root.get("outcome"), "outcome", 32), string(root.get("cause"), "cause", 1024),
                    intValue(root.get("winner"), "winner"), participantRows(root.get("participants")),
                    shipRows(root.get("ships")), actorRows(root.get("actors")), sideRows(root.get("sides")),
                    awardRows(root.get("awards")), timings(root.get("timings")), ticks(root.get("ticks")),
                    health(root.get("health")));
            validate(result);
            return result;
        } catch (CharacterCodingException e) {
            throw invalid("record is not valid UTF-8", e);
        } catch (IllegalArgumentException e) {
            if (e.getMessage() != null && e.getMessage().startsWith("invalid match record:")) {
                throw e;
            }
            throw invalid(e.getMessage() == null ? "invalid value" : e.getMessage(), e);
        } catch (RuntimeException e) {
            throw invalid("invalid record", e);
        }
    }

    private static String shipJson(ShipRow row) {
        StringBuilder out = new StringBuilder("{");
        numberField(out, "index", row.index());
        field(out, "name", quote(row.name()));
        numberField(out, "side", row.side());
        field(out, "status", quote(row.status()));
        field(out, "totals", totalsJson(row.totals()));
        return out.append('}').toString();
    }

    private static String actorJson(ActorRow row) {
        StringBuilder out = new StringBuilder("{");
        numberField(out, "key", row.key());
        field(out, "player", row.player().map(id -> quote(id.toString())).orElse("null"));
        field(out, "name", quote(row.name()));
        field(out, "ai", Boolean.toString(row.ai()));
        numberField(out, "ship", row.ship());
        numberField(out, "side", row.side());
        field(out, "totals", totalsJson(row.totals()));
        StringBuilder roles = new StringBuilder("{");
        boolean first = true;
        for (Role role : Role.values()) {
            Long ticks = row.roleTicks().get(role);
            if (ticks != null) {
                if (!first) {
                    roles.append(',');
                }
                first = false;
                roles.append(quote(role.name())).append(':').append(ticks);
            }
        }
        roles.append('}');
        field(out, "roleTicks", roles.toString());
        return out.append('}').toString();
    }

    private static String sideJson(SideRow row) {
        StringBuilder out = new StringBuilder("{");
        numberField(out, "side", row.side());
        field(out, "totals", totalsJson(row.totals()));
        return out.append('}').toString();
    }

    private static String awardJson(Award award) {
        StringBuilder out = new StringBuilder("{");
        field(out, "title", quote(award.title()));
        numberField(out, "actorIndex", award.actorIndex());
        return out.append('}').toString();
    }

    private static String timingsJson(Timings timings) {
        StringBuilder out = new StringBuilder("{");
        numberField(out, "setupTicks", timings.setupTicks());
        numberField(out, "liveTicks", timings.liveTicks());
        numberField(out, "resetTicks", timings.resetTicks());
        return out.append('}').toString();
    }

    private static String ticksJson(TickStats ticks) {
        StringBuilder out = new StringBuilder("{");
        numberField(out, "samples", ticks.samples());
        numberField(out, "p50Nanos", ticks.p50Nanos());
        numberField(out, "p95Nanos", ticks.p95Nanos());
        numberField(out, "p99Nanos", ticks.p99Nanos());
        numberField(out, "maxNanos", ticks.maxNanos());
        return out.append('}').toString();
    }

    private static String healthJson(Health health) {
        StringBuilder out = new StringBuilder("{");
        numberField(out, "setupNanos", health.setupNanos());
        numberField(out, "resetNanos", health.resetNanos());
        numberField(out, "cantKeepUpCount", health.cantKeepUpCount());
        numberField(out, "playerCount", health.playerCount());
        numberField(out, "leftoversFound", health.leftovers().size());
        field(out, "leftovers", array(health.leftovers().stream().map(MatchRecordCodec::quote).toList()));
        return out.append('}').toString();
    }

    private static String totalsJson(Totals totals) {
        StringBuilder out = new StringBuilder("{");
        numberField(out, "shieldDealt", totals.shieldDealt());
        numberField(out, "hullDealt", totals.hullDealt());
        numberField(out, "shieldTaken", totals.shieldTaken());
        numberField(out, "hullTaken", totals.hullTaken());
        numberField(out, "kills", totals.kills());
        numberField(out, "assists", totals.assists());
        numberField(out, "disables", totals.disables());
        numberField(out, "destructions", totals.destructions());
        numberField(out, "repairs", totals.repairs());
        numberField(out, "aliveTicks", totals.aliveTicks());
        field(out, "weapons", array(totals.weapons().stream().map(weapon -> {
            StringBuilder item = new StringBuilder("{");
            field(item, "family", quote(weapon.family().name()));
            numberField(item, "shots", weapon.shots());
            numberField(item, "hits", weapon.hits());
            return item.append('}').toString();
        }).toList()));
        return out.append('}').toString();
    }

    private static List<UUID> participantRows(Object raw) {
        List<Object> values = list(raw, "participants", 32);
        return values.stream().map(value -> uuid(value, "participant")).toList();
    }

    private static List<ShipRow> shipRows(Object raw) {
        return list(raw, "ships", 4).stream().map(value -> {
            Map<String, Object> row = object(value, "ship");
            keys(row, "ship", "index", "name", "side", "status", "totals");
            return new ShipRow(intValue(row.get("index"), "ship.index"), string(row.get("name"), "ship.name", 128),
                    intValue(row.get("side"), "ship.side"), string(row.get("status"), "ship.status", 64),
                    totals(row.get("totals")));
        }).toList();
    }

    private static List<ActorRow> actorRows(Object raw) {
        return list(raw, "actors", 64).stream().map(value -> {
            Map<String, Object> row = object(value, "actor");
            keys(row, "actor", "key", "player", "name", "ai", "ship", "side", "totals", "roleTicks");
            Optional<UUID> player = row.get("player") == null ? Optional.empty()
                    : Optional.of(uuid(row.get("player"), "actor.player"));
            Map<String, Object> roleValues = object(row.get("roleTicks"), "actor.roleTicks");
            EnumMap<Role, Long> roles = new EnumMap<>(Role.class);
            if (roleValues.size() > Role.values().length) {
                throw invalid("too many role entries");
            }
            roleValues.forEach((name, ticks) -> {
                try {
                    roles.put(Role.valueOf(name), nonNegative(integer(ticks, "roleTicks." + name), "role ticks"));
                } catch (IllegalArgumentException e) {
                    throw invalid("unknown role " + name, e);
                }
            });
            Object ai = row.get("ai");
            if (!(ai instanceof Boolean isAi)) {
                throw invalid("actor.ai must be boolean");
            }
            return new ActorRow(integer(row.get("key"), "actor.key"), player,
                    string(row.get("name"), "actor.name", 128), isAi,
                    intValue(row.get("ship"), "actor.ship"), intValue(row.get("side"), "actor.side"),
                    totals(row.get("totals")), Map.copyOf(roles));
        }).toList();
    }

    private static List<SideRow> sideRows(Object raw) {
        return list(raw, "sides", 2).stream().map(value -> {
            Map<String, Object> row = object(value, "side");
            keys(row, "side", "side", "totals");
            return new SideRow(intValue(row.get("side"), "side.side"), totals(row.get("totals")));
        }).toList();
    }

    private static List<Award> awardRows(Object raw) {
        return list(raw, "awards", 4).stream().map(value -> {
            Map<String, Object> row = object(value, "award");
            keys(row, "award", "title", "actorIndex");
            return new Award(string(row.get("title"), "award.title", 128),
                    intValue(row.get("actorIndex"), "award.actorIndex"));
        }).toList();
    }

    private static Timings timings(Object raw) {
        Map<String, Object> row = object(raw, "timings");
        keys(row, "timings", "setupTicks", "liveTicks", "resetTicks");
        return new Timings(nonNegative(integer(row.get("setupTicks"), "timings.setupTicks"), "setup ticks"),
                nonNegative(integer(row.get("liveTicks"), "timings.liveTicks"), "live ticks"),
                nonNegative(integer(row.get("resetTicks"), "timings.resetTicks"), "reset ticks"));
    }

    private static TickStats ticks(Object raw) {
        Map<String, Object> row = object(raw, "ticks");
        keys(row, "ticks", "samples", "p50Nanos", "p95Nanos", "p99Nanos", "maxNanos");
        return new TickStats(nonNegative(integer(row.get("samples"), "ticks.samples"), "samples"),
                nonNegative(integer(row.get("p50Nanos"), "ticks.p50Nanos"), "p50"),
                nonNegative(integer(row.get("p95Nanos"), "ticks.p95Nanos"), "p95"),
                nonNegative(integer(row.get("p99Nanos"), "ticks.p99Nanos"), "p99"),
                nonNegative(integer(row.get("maxNanos"), "ticks.maxNanos"), "max"));
    }

    private static Optional<Health> health(Object raw) {
        if (raw == null) {
            return Optional.empty();
        }
        Map<String, Object> row = object(raw, "health");
        keys(row, "health", "setupNanos", "resetNanos", "cantKeepUpCount", "playerCount", "leftoversFound",
                "leftovers");
        List<String> leftovers = list(row.get("leftovers"), "health.leftovers", Health.MAX_LEFTOVER_FINDINGS)
                .stream().map(value -> string(value, "health.leftover", Health.MAX_FINDING_BYTES)).toList();
        if (intValue(row.get("leftoversFound"), "health.leftoversFound") != leftovers.size()) {
            throw invalid("health.leftoversFound must equal the number of leftover findings");
        }
        return Optional.of(new Health(integer(row.get("setupNanos"), "health.setupNanos"),
                integer(row.get("resetNanos"), "health.resetNanos"),
                integer(row.get("cantKeepUpCount"), "health.cantKeepUpCount"),
                intValue(row.get("playerCount"), "health.playerCount"), leftovers));
    }

    private static Totals totals(Object raw) {
        Map<String, Object> row = object(raw, "totals");
        keys(row, "totals", "shieldDealt", "hullDealt", "shieldTaken", "hullTaken", "kills", "assists",
                "disables", "destructions", "repairs", "aliveTicks", "weapons");
        return new Totals(integer(row.get("shieldDealt"), "shieldDealt"),
                integer(row.get("hullDealt"), "hullDealt"), integer(row.get("shieldTaken"), "shieldTaken"),
                integer(row.get("hullTaken"), "hullTaken"), intValue(row.get("kills"), "kills"),
                intValue(row.get("assists"), "assists"), intValue(row.get("disables"), "disables"),
                intValue(row.get("destructions"), "destructions"), intValue(row.get("repairs"), "repairs"),
                integer(row.get("aliveTicks"), "aliveTicks"), weaponRows(row.get("weapons")));
    }

    private static List<WeaponCount> weaponRows(Object raw) {
        return list(raw, "weapons", Family.values().length).stream().map(value -> {
            Map<String, Object> row = object(value, "weapon");
            keys(row, "weapon", "family", "shots", "hits");
            Family family;
            try {
                family = Family.valueOf(string(row.get("family"), "weapon.family", 32));
            } catch (IllegalArgumentException e) {
                throw invalid("unknown weapon family", e);
            }
            return new WeaponCount(family, intValue(row.get("shots"), "weapon.shots"),
                    intValue(row.get("hits"), "weapon.hits"));
        }).toList();
    }

    private static void validate(MatchResults results) {
        bounded(results.definition(), "definition", 256);
        bounded(results.outcome(), "outcome", 32);
        bounded(results.cause(), "cause", 1024);
        if (results.ships().size() > 4 || results.actors().size() > 64 || results.participants().size() > 32
                || results.sides().size() > 2 || results.awards().size() > 4) {
            throw invalid("result exceeds collection bounds");
        }
        for (ShipRow ship : results.ships()) {
            bounded(ship.name(), "ship name", 128);
            bounded(ship.status(), "ship status", 64);
            validateTotals(ship.totals());
        }
        for (ActorRow actor : results.actors()) {
            bounded(actor.name(), "actor name", 128);
            if (actor.roleTicks().size() > Role.values().length) {
                throw invalid("too many actor roles");
            }
            actor.roleTicks().forEach((role, ticks) -> {
                Objects.requireNonNull(role, "role");
                if (ticks == null || ticks < 0) {
                    throw invalid("negative or missing role ticks");
                }
            });
            validateTotals(actor.totals());
        }
        for (SideRow side : results.sides()) {
            validateTotals(side.totals());
        }
        for (Award award : results.awards()) {
            bounded(award.title(), "award title", 128);
        }
        Objects.requireNonNull(results.timings(), "timings");
        Objects.requireNonNull(results.ticks(), "ticks");
    }

    private static void validateTotals(Totals totals) {
        Objects.requireNonNull(totals, "totals");
        if (totals.weapons().size() > Family.values().length) {
            throw invalid("too many weapon families");
        }
    }

    private static void bounded(String value, String name, int maxBytes) {
        if (value == null || !validSurrogates(value)
                || value.getBytes(StandardCharsets.UTF_8).length > maxBytes) {
            throw invalid(name + " must be nonblank valid Unicode and at most " + maxBytes + " UTF-8 bytes");
        }
    }

    private static boolean validSurrogates(String value) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (Character.isHighSurrogate(c)) {
                if (i + 1 >= value.length() || !Character.isLowSurrogate(value.charAt(++i))) {
                    return false;
                }
            } else if (Character.isLowSurrogate(c)) {
                return false;
            }
        }
        return true;
    }

    private static long nonNegative(long value, String name) {
        if (value < 0) {
            throw invalid(name + " cannot be negative");
        }
        return value;
    }

    private static List<Object> list(Object value, String name, int maximum) {
        if (!(value instanceof List<?> values) || values.size() > maximum) {
            throw invalid(name + " must be an array with at most " + maximum + " entries");
        }
        return new ArrayList<>(values);
    }

    private static Map<String, Object> object(Object value, String name) {
        if (!(value instanceof Map<?, ?> values)) {
            throw invalid(name + " must be an object");
        }
        LinkedHashMap<String, Object> result = new LinkedHashMap<>();
        values.forEach((key, item) -> {
            if (!(key instanceof String text)) {
                throw invalid(name + " has a non-string key");
            }
            result.put(text, item);
        });
        return result;
    }

    private static void keys(Map<String, Object> map, String name, String... expected) {
        Set<String> required = Set.of(expected);
        if (!map.keySet().equals(required)) {
            throw invalid(name + " fields do not match schema (expected " + required + ")");
        }
    }

    private static String string(Object value, String name, int maxBytes) {
        if (!(value instanceof String result)) {
            throw invalid(name + " must be a string");
        }
        bounded(result, name, maxBytes);
        return result;
    }

    private static long integer(Object value, String name) {
        if (!(value instanceof Long result)) {
            throw invalid(name + " must be an integer");
        }
        return result;
    }

    private static int intValue(Object value, String name) {
        long result = integer(value, name);
        if (result < Integer.MIN_VALUE || result > Integer.MAX_VALUE) {
            throw invalid(name + " is outside int range");
        }
        return (int) result;
    }

    private static UUID uuid(Object value, String name) {
        try {
            return UUID.fromString(string(value, name, 36));
        } catch (IllegalArgumentException e) {
            throw invalid(name + " is not a UUID", e);
        }
    }

    private static String array(List<String> elements) {
        return "[" + String.join(",", elements) + "]";
    }

    private static void numberField(StringBuilder out, String name, long value) {
        field(out, name, Long.toString(value));
    }

    private static void field(StringBuilder out, String name, String value) {
        if (out.length() > 1 && out.charAt(out.length() - 1) != '{') {
            out.append(',');
        }
        out.append(quote(name)).append(':').append(value);
    }

    private static String quote(String value) {
        StringBuilder out = new StringBuilder(value.length() + 2).append('"');
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\b' -> out.append("\\b");
                case '\f' -> out.append("\\f");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (c < 0x20) {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        return out.append('"').toString();
    }

    private static IllegalArgumentException invalid(String message) {
        return new IllegalArgumentException("invalid match record: " + message);
    }

    private static IllegalArgumentException invalid(String message, Throwable cause) {
        return new IllegalArgumentException("invalid match record: " + message, cause);
    }

    /** Small strict JSON parser: duplicate object names and non-integral numbers are rejected. */
    private static final class JsonParser {
        private final String input;
        private int cursor;

        private JsonParser(String input) {
            this.input = input;
        }

        private Object parse() {
            Object result = value(0);
            whitespace();
            if (cursor != input.length()) {
                fail("trailing content");
            }
            return result;
        }

        private Object value(int depth) {
            if (depth > MAX_DEPTH) {
                fail("nesting too deep");
            }
            whitespace();
            if (cursor >= input.length()) {
                fail("unexpected end of input");
            }
            return switch (input.charAt(cursor)) {
                case '{' -> objectValue(depth + 1);
                case '[' -> arrayValue(depth + 1);
                case '"' -> stringValue();
                case 't' -> literal("true", Boolean.TRUE);
                case 'f' -> literal("false", Boolean.FALSE);
                case 'n' -> literal("null", null);
                default -> numberValue();
            };
        }

        private Map<String, Object> objectValue(int depth) {
            cursor++;
            whitespace();
            LinkedHashMap<String, Object> result = new LinkedHashMap<>();
            if (take('}')) {
                return result;
            }
            while (true) {
                whitespace();
                if (cursor >= input.length() || input.charAt(cursor) != '"') {
                    fail("object key must be a string");
                }
                String key = stringValue();
                whitespace();
                expect(':');
                Object value = value(depth);
                if (result.containsKey(key)) {
                    fail("duplicate object key " + key);
                }
                result.put(key, value);
                whitespace();
                if (take('}')) {
                    return result;
                }
                expect(',');
            }
        }

        private List<Object> arrayValue(int depth) {
            cursor++;
            whitespace();
            ArrayList<Object> result = new ArrayList<>();
            if (take(']')) {
                return result;
            }
            while (true) {
                if (result.size() > 100_000) {
                    fail("array is too large");
                }
                result.add(value(depth));
                whitespace();
                if (take(']')) {
                    return result;
                }
                expect(',');
            }
        }

        private String stringValue() {
            expect('"');
            StringBuilder result = new StringBuilder();
            while (cursor < input.length()) {
                char c = input.charAt(cursor++);
                if (c == '"') {
                    return result.toString();
                }
                if (c < 0x20) {
                    fail("unescaped control character");
                }
                if (c != '\\') {
                    result.append(c);
                    continue;
                }
                if (cursor >= input.length()) {
                    fail("unfinished escape");
                }
                char escaped = input.charAt(cursor++);
                switch (escaped) {
                    case '"', '\\', '/' -> result.append(escaped);
                    case 'b' -> result.append('\b');
                    case 'f' -> result.append('\f');
                    case 'n' -> result.append('\n');
                    case 'r' -> result.append('\r');
                    case 't' -> result.append('\t');
                    case 'u' -> result.append(unicodeEscape());
                    default -> fail("invalid string escape");
                }
            }
            fail("unterminated string");
            return "";
        }

        private char unicodeEscape() {
            if (cursor + 4 > input.length()) {
                fail("short unicode escape");
            }
            int value = 0;
            for (int i = 0; i < 4; i++) {
                int digit = Character.digit(input.charAt(cursor++), 16);
                if (digit < 0) {
                    fail("invalid unicode escape");
                }
                value = (value << 4) | digit;
            }
            return (char) value;
        }

        private Object numberValue() {
            int start = cursor;
            if (take('-') && cursor == input.length()) {
                fail("invalid number");
            }
            if (take('0')) {
                if (cursor < input.length() && Character.isDigit(input.charAt(cursor))) {
                    fail("leading zero in number");
                }
            } else {
                digits();
            }
            if (take('.')) {
                digits();
                fail("non-integral numbers are not allowed");
            }
            if (take('e') || take('E')) {
                take('+');
                take('-');
                digits();
                fail("exponent numbers are not allowed");
            }
            try {
                return Long.parseLong(input.substring(start, cursor));
            } catch (NumberFormatException e) {
                throw invalid("integer outside long range", e);
            }
        }

        private void digits() {
            int start = cursor;
            while (cursor < input.length() && input.charAt(cursor) >= '0' && input.charAt(cursor) <= '9') {
                cursor++;
            }
            if (cursor == start) {
                fail("expected digit");
            }
        }

        private Object literal(String token, Object value) {
            if (!input.startsWith(token, cursor)) {
                fail("invalid literal");
            }
            cursor += token.length();
            return value;
        }

        private void whitespace() {
            while (cursor < input.length()) {
                char c = input.charAt(cursor);
                if (c == ' ' || c == '\n' || c == '\r' || c == '\t') {
                    cursor++;
                } else {
                    return;
                }
            }
        }

        private boolean take(char expected) {
            if (cursor < input.length() && input.charAt(cursor) == expected) {
                cursor++;
                return true;
            }
            return false;
        }

        private void expect(char expected) {
            if (!take(expected)) {
                fail("expected '" + expected + "'");
            }
        }

        private void fail(String message) {
            throw invalid(message + " at character " + cursor);
        }
    }
}
