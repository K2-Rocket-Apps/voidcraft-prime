package dev.voidcraft.domain.navigation;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.celestial.CelestialPoint;
import dev.voidcraft.model.json.JsonParser;
import dev.voidcraft.model.json.JsonValue;
import dev.voidcraft.model.navigation.ChartLevel;
import dev.voidcraft.model.navigation.Concealment;
import dev.voidcraft.model.navigation.Destination;
import dev.voidcraft.model.navigation.DestinationTier;
import dev.voidcraft.model.navigation.FeatureCategory;
import dev.voidcraft.model.navigation.Lane;
import dev.voidcraft.model.navigation.NavDetails;
import dev.voidcraft.model.navigation.NavFeature;
import dev.voidcraft.model.navigation.SecurityLevel;
import dev.voidcraft.model.navigation.SurfaceSite;
import dev.voidcraft.model.planet.CubeFace;
import dev.voidcraft.model.planet.PlanetRegion;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * Reads a navigation charts file (ADR-0169 D2): {@code data/voidcraft/navigation/charts.json} in the jar, or an
 * operator's {@code <world>/voidcraft/navigation-charts.json}.
 *
 * <p>Strict, and never fatal. A file of a schema this build does not know, or one that is not JSON, is refused
 * whole and yields {@link NavigationCharts#EMPTY} with the reason. Inside a readable file, an element with an
 * unknown member, a missing member or a bad value is refused by itself, named in
 * {@link NavigationCharts#refusals()}, and the rest of the file stands, so one typo never takes the Helm's charts
 * down. Cross-references (does the parent exist, is the body in the registry) are not the parser's:
 * {@link NavigationCatalog#build} checks them.
 */
public final class NavigationChartsParser {

    /** The schema this build reads, and the only one. */
    public static final int SCHEMA = 1;

    /** Metres in one light-year (IAU: 9,460,730,472,580,800 m). */
    public static final long METRES_PER_LIGHT_YEAR = 9_460_730_472_580_800L;

    private static final JsonParser.Limits LIMITS = new JsonParser.Limits(8_388_608, 8, 64, 32_768, 256, 32);

    private static final Set<String> TOP = Set.of("schema", "default_region", "survey_range_m", "destinations",
            "lanes");
    private static final Set<String> DESTINATION = Set.of("id", "tier", "parent", "name", "centre_ly",
            "band", "altitude_m", "arrival_radius_m", "surface_radius_m", "site", "public", "features",
            "security", "faction");
    private static final Set<String> LANE = Set.of("id", "from", "to", "public", "features", "requires_drive");
    private static final Set<String> FEATURE = Set.of("category", "label", "severity", "concealment", "blocking");
    private static final Set<String> SITE = Set.of("face", "u", "v");

    private NavigationChartsParser() {
    }

    /**
     * @param text the file's text
     * @param source what the file is, for every refusal
     * @return the charts; {@link NavigationCharts#EMPTY} with a refusal when the file cannot be read at all
     */
    public static NavigationCharts parse(String text, String source) {
        JsonValue.Obj root;
        try {
            root = JsonParser.parseObject(text, LIMITS);
        } catch (JsonParser.JsonFormatException malformed) {
            return refusedWhole(source + ": not JSON: " + malformed.getMessage());
        }
        Optional<BigDecimal> schema = root.number("schema");
        if (schema.isEmpty() || !schema.get().equals(BigDecimal.valueOf(SCHEMA))) {
            return refusedWhole(source + ": schema " + schema.map(BigDecimal::toPlainString).orElse("missing")
                    + " is not " + SCHEMA + ", which is the only one this build reads; nothing in it was used");
        }
        List<String> refusals = new ArrayList<>();
        for (String member : root.members().keySet()) {
            if (!TOP.contains(member)) {
                refusals.add(source + ": unknown member \"" + member + "\" ignored");
            }
        }
        Optional<CelestialKey> defaultRegion = Optional.empty();
        double surveyRange = NavigationCharts.DEFAULT_SURVEY_RANGE_METRES;
        try {
            defaultRegion = root.string("default_region").map(NavigationChartsParser::key);
            if (root.get("survey_range_m").isPresent()) {
                surveyRange = metres(root, "survey_range_m");
            }
        } catch (IllegalArgumentException bad) {
            refusals.add(source + ": " + bad.getMessage());
        }
        List<Destination> destinations = new ArrayList<>();
        int index = 0;
        for (JsonValue element : array(root, "destinations")) {
            String where = source + " destinations[" + index++ + "]";
            try {
                destinations.add(destination(object(element, where)));
            } catch (IllegalArgumentException bad) {
                refusals.add(where + ": " + bad.getMessage());
            }
        }
        List<Lane> lanes = new ArrayList<>();
        index = 0;
        for (JsonValue element : array(root, "lanes")) {
            String where = source + " lanes[" + index++ + "]";
            try {
                lanes.add(lane(object(element, where)));
            } catch (IllegalArgumentException bad) {
                refusals.add(where + ": " + bad.getMessage());
            }
        }
        try {
            return new NavigationCharts(destinations, lanes, defaultRegion, surveyRange, refusals);
        } catch (IllegalArgumentException bad) {
            return refusedWhole(source + ": " + bad.getMessage());
        }
    }

    private static NavigationCharts refusedWhole(String why) {
        return new NavigationCharts(List.of(), List.of(), Optional.empty(),
                NavigationCharts.DEFAULT_SURVEY_RANGE_METRES, List.of(why));
    }

    private static Destination destination(JsonValue.Obj object) {
        requireOnly(object, DESTINATION);
        CelestialKey key = key(required(object, "id"));
        DestinationTier tier = named(DestinationTier.class, required(object, "tier"));
        Optional<CelestialKey> parent = object.string("parent").map(NavigationChartsParser::key);
        String name = required(object, "name");
        boolean container = tier == DestinationTier.GALAXY || tier == DestinationTier.REGION;
        Optional<CelestialPoint> centre = Optional.empty();
        Optional<CelestialKey> body = Optional.empty();
        if (container) {
            centre = Optional.of(lightYears(object, "centre_ly"));
        } else if (tier == DestinationTier.SYSTEM || tier == DestinationTier.BODY) {
            body = Optional.of(key);
        }
        // An orbit's or a surface target's body is its parent's; the catalog fills it in once parents are known.
        Optional<PlanetRegion> band = object.string("band").map(text -> named(PlanetRegion.class, text));
        double altitude = object.get("altitude_m").isPresent() ? metres(object, "altitude_m") : 0.0;
        double arrival = object.get("arrival_radius_m").isPresent() ? metres(object, "arrival_radius_m") : 0.0;
        double surface = object.get("surface_radius_m").isPresent() ? metres(object, "surface_radius_m") : 0.0;
        Optional<SurfaceSite> site = object.get("site").map(value -> site(object(value, "site")));
        NavDetails details = details(object, true);
        ChartLevel level = object.string("public").map(text -> named(ChartLevel.class, text))
                .orElse(ChartLevel.UNCHARTED);
        if (tier == DestinationTier.ORBIT || tier == DestinationTier.SURFACE_TARGET) {
            // A placeholder body until the catalog resolves the parent's: validated there, never used as is.
            body = Optional.of(parent.orElseThrow(() -> new IllegalArgumentException("an orbit or surface "
                    + "target needs a parent")));
        }
        return new Destination(key, tier, parent, name, body, centre, band, altitude, arrival, surface, site,
                details, level);
    }

    private static Lane lane(JsonValue.Obj object) {
        requireOnly(object, LANE);
        return new Lane(key(required(object, "id")), key(required(object, "from")), key(required(object, "to")),
                details(object, false), object.string("public").map(text -> named(ChartLevel.class, text))
                        .orElse(ChartLevel.UNCHARTED), requiredDrive(object));
    }

    /**
     * ADR-0194: the drive a lane needs. Only Transwarp gates a lane in this build: plain Warp flies every lane, and a
     * Riptide-only lane has no meaning yet, so it is refused rather than read as something nobody wrote. A schema 1
     * file keeps its number: a reader before this field refuses the one lane that names it, by name, and keeps the
     * rest, so it never flies the lane as an ordinary one.
     */
    private static Optional<dev.voidcraft.model.warp.Warp.Kind> requiredDrive(JsonValue.Obj object) {
        if (object.get("requires_drive").isEmpty()) {
            return Optional.empty();
        }
        String text = required(object, "requires_drive");
        if (!text.equalsIgnoreCase("transwarp")) {
            throw new IllegalArgumentException("requires_drive \"" + text + "\" is not transwarp, the only drive a lane"
                    + " may need");
        }
        return Optional.of(dev.voidcraft.model.warp.Warp.Kind.TRANSWARP);
    }

    private static NavDetails details(JsonValue.Obj object, boolean withSecurity) {
        List<NavFeature> features = new ArrayList<>();
        for (JsonValue element : array(object, "features")) {
            JsonValue.Obj feature = object(element, "feature");
            requireOnly(feature, FEATURE);
            features.add(new NavFeature(named(FeatureCategory.class, required(feature, "category")),
                    required(feature, "label"), integer(feature, "severity"),
                    feature.string("concealment").map(text -> named(Concealment.class, text))
                            .orElse(Concealment.NONE),
                    feature.bool("blocking").orElse(false)));
        }
        Optional<SecurityLevel> security = object.string("security").map(text -> named(SecurityLevel.class, text));
        Optional<String> faction = object.string("faction");
        if (!withSecurity && (security.isPresent() || faction.isPresent())) {
            throw new IllegalArgumentException("a lane has no security or faction of its own");
        }
        return new NavDetails(features, security, faction);
    }

    private static SurfaceSite site(JsonValue.Obj object) {
        requireOnly(object, SITE);
        return new SurfaceSite(named(CubeFace.class, required(object, "face")), decimal(object, "u"),
                decimal(object, "v"));
    }

    private static CelestialPoint lightYears(JsonValue.Obj object, String member) {
        JsonValue value = object.get(member).orElseThrow(() -> missing(member));
        if (!(value instanceof JsonValue.Arr array) || array.values().size() != 3) {
            throw new IllegalArgumentException(member + " must be three numbers");
        }
        long[] axes = new long[3];
        for (int i = 0; i < 3; i++) {
            if (!(array.values().get(i) instanceof JsonValue.Num number)) {
                throw new IllegalArgumentException(member + " must be three numbers");
            }
            BigDecimal metres = number.value().multiply(BigDecimal.valueOf(METRES_PER_LIGHT_YEAR));
            if (metres.abs().compareTo(BigDecimal.valueOf(CelestialPoint.MAX_METRES)) > 0) {
                throw new IllegalArgumentException(member + " leaves the registry bound");
            }
            axes[i] = metres.setScale(0, java.math.RoundingMode.HALF_UP).longValueExact();
        }
        return new CelestialPoint(axes[0], axes[1], axes[2]);
    }

    private static double metres(JsonValue.Obj object, String member) {
        double value = decimal(object, member);
        if (value < 0 || value > Destination.MAX_WORLD_METRES) {
            throw new IllegalArgumentException(member + " must be in [0, " + Destination.MAX_WORLD_METRES + "]");
        }
        return value;
    }

    private static double decimal(JsonValue.Obj object, String member) {
        double value = object.number(member).orElseThrow(() -> missing(member)).doubleValue();
        if (!Double.isFinite(value)) {
            throw new IllegalArgumentException(member + " must be finite");
        }
        return value;
    }

    private static int integer(JsonValue.Obj object, String member) {
        try {
            return object.number(member).orElseThrow(() -> missing(member)).intValueExact();
        } catch (ArithmeticException notWhole) {
            throw new IllegalArgumentException(member + " must be a whole number");
        }
    }

    private static String required(JsonValue.Obj object, String member) {
        return object.string(member).orElseThrow(() -> missing(member));
    }

    private static IllegalArgumentException missing(String member) {
        return new IllegalArgumentException("missing or mistyped \"" + member + "\"");
    }

    private static List<JsonValue> array(JsonValue.Obj object, String member) {
        Optional<JsonValue> value = object.get(member);
        if (value.isEmpty()) {
            return List.of();
        }
        if (!(value.get() instanceof JsonValue.Arr array)) {
            throw new IllegalArgumentException(member + " must be an array");
        }
        return array.values();
    }

    private static JsonValue.Obj object(JsonValue value, String where) {
        if (!(value instanceof JsonValue.Obj object)) {
            throw new IllegalArgumentException(where + " must be an object");
        }
        return object;
    }

    private static void requireOnly(JsonValue.Obj object, Set<String> allowed) {
        for (String member : object.members().keySet()) {
            if (!allowed.contains(member)) {
                throw new IllegalArgumentException("unknown member \"" + member + "\"");
            }
        }
    }

    static CelestialKey key(String text) {
        int colon = text.indexOf(':');
        if (colon <= 0 || colon == text.length() - 1 || text.indexOf(':', colon + 1) >= 0) {
            throw new IllegalArgumentException("\"" + text + "\" is not a namespace:path key");
        }
        CelestialKey key = new CelestialKey(text.substring(0, colon), text.substring(colon + 1));
        if (!key.isReplicable()) {
            throw new IllegalArgumentException("\"" + text + "\" is not a replicable key");
        }
        return key;
    }

    private static <E extends Enum<E>> E named(Class<E> type, String text) {
        try {
            return Enum.valueOf(type, text.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException unknown) {
            throw new IllegalArgumentException("\"" + text + "\" is not a " + type.getSimpleName());
        }
    }
}
