package dev.voidcraft.bootstrap.space;

import dev.voidcraft.bootstrap.config.StrictJson;

import dev.voidcraft.model.celestial.BodyLook;
import dev.voidcraft.model.celestial.CelestialBody;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.celestial.CelestialKind;
import dev.voidcraft.model.celestial.CelestialPoint;
import dev.voidcraft.model.celestial.OrbitElements;
import dev.voidcraft.model.celestial.SkyAppearance;
import dev.voidcraft.model.celestial.SurfaceCategory;
import dev.voidcraft.model.celestial.SystemDescriptor;
import dev.voidcraft.model.content.ContentClass;
import dev.voidcraft.model.content.ContentContents;
import dev.voidcraft.model.content.ContentLimits;
import dev.voidcraft.model.content.ContentTuning;
import dev.voidcraft.model.content.ContentType;
import dev.voidcraft.model.content.CuratedObject;
import dev.voidcraft.model.content.DiscRegion;
import dev.voidcraft.model.content.Distribution;
import dev.voidcraft.model.content.VesselDeclaration;
import dev.voidcraft.model.content.VesselSpawn;
import dev.voidcraft.model.content.VesselTemplate;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.SectorIndex;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.function.Function;

/**
 * Reads the space content files (ADR-0109 D3): the default pack in the jar and an operator's
 * {@code <world>/voidcraft/space-content.json}.
 *
 * <p>The parser is strict, in the manner of {@code DamageClaimFile}, and splits its refusals in two.
 * <b>A file is refused whole</b> when it is not valid JSON, is over {@link #MAX_FILE_BYTES}, has a
 * duplicate or unknown key, a number that is not a plain integer, or a value of the wrong shape: a
 * typo that silently does nothing is worse than a refusal, so every such problem is listed. <b>An
 * element is dropped and named</b> when the file is well formed but that one element cannot be built:
 * a radius of zero, a kind that is not a registry body, a key with no namespace, an id already used
 * earlier in the same array (the first is kept). Whether a built element is <i>admissible</i> (a
 * missing reference, an out-of-envelope region) is the catalog's decision, not the parser's.
 *
 * <p>A limit or multiplier outside its range does not stop anything: it falls back to its default and
 * is reported as a warning.
 *
 * <p>This class lives in {@code voidcraft-bootstrap} because the inward modules may not name Gson. It
 * logs nothing; the caller reports what it returns.
 */
public final class SpaceContentFiles {

    /** The largest content file accepted, in bytes. */
    public static final int MAX_FILE_BYTES = 1 << 20;

    private static final String DEFAULT_PACK = "/data/voidcraft/space/default-pack.json";

    private static final Set<String> ROOT_KEYS = Set.of("schema", "systems", "bodies", "types", "regions",
            "distributions", "curated", "tuning", "limits", "vessels");

    private SpaceContentFiles() {
    }

    /**
     * What parsing produced.
     *
     * @param contents the content, or empty when the file was refused whole
     * @param errors why the file was refused, or which elements were dropped; empty for a clean file
     * @param warnings limits and multipliers that fell back to their defaults
     * @param droppedElements how many elements were dropped and named in {@code errors}: a bad id, a radius
     *     of zero, a repeated id. A reload counts them, because a file whose every element was dropped is a
     *     mistake, not an empty file
     */
    public record ParseResult(Optional<ContentContents> contents, List<String> errors, List<String> warnings,
            int droppedElements) {

        public ParseResult {
            Objects.requireNonNull(contents, "contents");
            // Everything here may quote the operator's own text, so it is made safe to print once, here.
            errors = errors.stream().map(LogText::safe).toList();
            warnings = warnings.stream().map(LogText::safe).toList();
        }

        public ParseResult(Optional<ContentContents> contents, List<String> errors, List<String> warnings) {
            this(contents, errors, warnings, 0);
        }
    }

    /**
     * @param json the file's text
     * @param origin a name for it in messages: a path, or {@code default-pack.json}
     * @return the content, or a refusal that lists every reason
     */
    public static ParseResult parse(String json, String origin) {
        Objects.requireNonNull(json, "json");
        Objects.requireNonNull(origin, "origin");
        int bytes = json.getBytes(StandardCharsets.UTF_8).length;
        if (bytes > MAX_FILE_BYTES) {
            return refused(origin + ": the file is " + bytes + " bytes, over the size limit of " + MAX_FILE_BYTES);
        }
        Object tree;
        try {
            tree = StrictJson.parse(json);
        } catch (StrictJson.FormatException malformed) {
            return refused(origin + ": " + malformed.getMessage());
        }
        if (!(tree instanceof Map<?, ?> root)) {
            return refused(origin + ": the document must be a JSON object");
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> object = (Map<String, Object>) root;
        return new Mapper(origin).map(object);
    }

    /**
     * Read the operator's file.
     *
     * @param file {@code <world>/voidcraft/space-content.json}
     * @return empty content when the file does not exist, which is the normal case, or what the file
     *     holds, or a refusal; a refusal names the file
     */
    public static ParseResult readOperatorFile(Path file) {
        Objects.requireNonNull(file, "file");
        if (!Files.exists(file)) {
            return new ParseResult(Optional.of(ContentContents.empty()), List.of(), List.of());
        }
        try {
            long size = Files.size(file);
            if (size > MAX_FILE_BYTES) {
                return refused(file + ": the file is " + size + " bytes, over the size limit of " + MAX_FILE_BYTES);
            }
            return parse(Files.readString(file, StandardCharsets.UTF_8), file.toString());
        } catch (IOException unreadable) {
            return refused(file + ": cannot be read as UTF-8 text: " + unreadable.getMessage());
        }
    }

    /**
     * The pack that ships in the jar.
     *
     * @return the default content
     * @throws IllegalStateException when the packaged pack is missing or invalid, which is a build
     *     defect that {@code SpaceContentFilesTest} exists to catch
     */
    public static ContentContents defaultPack() {
        try (InputStream in = SpaceContentFiles.class.getResourceAsStream(DEFAULT_PACK)) {
            if (in == null) {
                throw new IllegalStateException("the default content pack is missing from the jar: " + DEFAULT_PACK);
            }
            ParseResult result = parse(new String(in.readAllBytes(), StandardCharsets.UTF_8), "default-pack.json");
            if (result.contents().isEmpty() || !result.errors().isEmpty()) {
                throw new IllegalStateException("the default content pack is invalid: " + result.errors());
            }
            return result.contents().orElseThrow();
        } catch (IOException unreadable) {
            throw new IllegalStateException("the default content pack cannot be read", unreadable);
        }
    }

    /**
     * Lay one set of content over another. An entry in {@code overlay} replaces the entry of the same
     * key in {@code base}, in place, and a new key is appended. The overlay's tuning and limits apply
     * only when they differ from the defaults, because content cannot say whether a file declared
     * them: so an overlay that omits them leaves the base's alone, and an empty overlay returns the
     * base exactly.
     *
     * @param base the content underneath, normally the default pack
     * @param overlay the content on top, normally the operator's file
     * @return the combined content
     */
    public static ContentContents overlay(ContentContents base, ContentContents overlay) {
        Objects.requireNonNull(base, "base");
        Objects.requireNonNull(overlay, "overlay");
        Map<CelestialKey, SkyAppearance> appearances = new LinkedHashMap<>(base.appearances());
        appearances.putAll(overlay.appearances());
        // A body the overlay redeclares takes the overlay's look, or none: a look belongs to the declaration it was
        // written in, not to whichever file last mentioned the key.
        Map<CelestialKey, BodyLook> looks = new LinkedHashMap<>(base.looks());
        overlay.bodies().forEach(body -> looks.remove(body.key()));
        looks.putAll(overlay.looks());
        return new ContentContents(
                replaceByKey(base.systems(), overlay.systems(), SystemDescriptor::key),
                replaceByKey(base.bodies(), overlay.bodies(), CelestialBody::key),
                appearances,
                replaceByKey(base.types(), overlay.types(), ContentType::key),
                replaceByKey(base.regions(), overlay.regions(), DiscRegion::key),
                replaceByKey(base.distributions(), overlay.distributions(), Distribution::key),
                replaceByKey(base.curated(), overlay.curated(), CuratedObject::key),
                overlay.tuning().equals(ContentTuning.none()) ? base.tuning() : overlay.tuning(),
                overlay.limits().equals(ContentLimits.standard()) ? base.limits() : overlay.limits(),
                replaceByKey(base.vessels(), overlay.vessels(), VesselDeclaration::key),
                replaceByKey(base.templates(), overlay.templates(), VesselTemplate::key),
                looks);
    }

    private static <T> List<T> replaceByKey(List<T> base, List<T> overlay, Function<T, CelestialKey> key) {
        Map<CelestialKey, T> merged = new LinkedHashMap<>();
        for (T item : base) {
            merged.putIfAbsent(key.apply(item), item);
        }
        Set<CelestialKey> seenInOverlay = new HashSet<>();
        for (T item : overlay) {
            if (seenInOverlay.add(key.apply(item))) {
                merged.put(key.apply(item), item);
            }
        }
        return List.copyOf(merged.values());
    }

    private static ParseResult refused(String error) {
        return new ParseResult(Optional.empty(), List.of(error), List.of());
    }

    /** A value of the wrong shape: fatal to the file. */
    private static final class SchemaError extends RuntimeException {

        private static final long serialVersionUID = 1L;

        SchemaError(String message) {
            super(message);
        }
    }

    /** A well-formed element that cannot be built: it is dropped and named. */
    private static final class ElementError extends RuntimeException {

        private static final long serialVersionUID = 1L;

        ElementError(String message) {
            super(message);
        }
    }

    private record BodyEntry(CelestialBody body, Optional<SkyAppearance> look, Optional<BodyLook> drawn) {
    }

    private static final class Mapper {

        private final String origin;
        private final List<String> fatal = new ArrayList<>();
        private final List<String> dropped = new ArrayList<>();
        private final List<String> warnings = new ArrayList<>();
        private int droppedElements;

        Mapper(String origin) {
            this.origin = origin;
        }

        ParseResult map(Map<String, Object> root) {
            Fields document = new Fields(root, "the document");
            document.known(ROOT_KEYS);
            Object schema = root.get("schema");
            if (!(schema instanceof Long number) || number != 1L) {
                fatal.add(origin + ": \"schema\" must be present and exactly the integer 1");
            }
            List<SystemDescriptor> systems = elements(root, "systems", this::system, SystemDescriptor::key);
            List<BodyEntry> bodyEntries = elements(root, "bodies", this::body, entry -> entry.body().key());
            List<ContentType> types = elements(root, "types", this::type, ContentType::key);
            List<DiscRegion> regions = elements(root, "regions", this::region, DiscRegion::key);
            List<Distribution> distributions = elements(root, "distributions", this::distribution, Distribution::key);
            List<CuratedObject> curated = elements(root, "curated", this::curated, CuratedObject::key);
            List<VesselDeclaration> vessels = elements(root, "vessels", this::vessel, VesselDeclaration::key);
            ContentTuning tuning = section(root, "tuning", this::tuning).orElse(ContentTuning.none());
            ContentLimits limits = section(root, "limits", this::limits).orElse(ContentLimits.standard());
            List<String> errors = new ArrayList<>(fatal);
            errors.addAll(dropped);
            if (!fatal.isEmpty()) {
                return new ParseResult(Optional.empty(), errors, warnings, droppedElements);
            }
            List<CelestialBody> bodies = new ArrayList<>();
            Map<CelestialKey, SkyAppearance> appearances = new LinkedHashMap<>();
            Map<CelestialKey, BodyLook> looks = new LinkedHashMap<>();
            for (BodyEntry entry : bodyEntries) {
                bodies.add(entry.body());
                entry.look().ifPresent(look -> appearances.putIfAbsent(entry.body().key(), look));
                entry.drawn().ifPresent(drawn -> looks.putIfAbsent(entry.body().key(), drawn));
            }
            return new ParseResult(Optional.of(new ContentContents(systems, bodies, appearances, types, regions,
                    distributions, curated, tuning, limits, vessels, List.of(), looks)), errors, warnings,
                    droppedElements);
        }

        /**
         * The elements of one array. An id used twice in the array keeps the first element and drops the
         * later one by name: a review found the later one was discarded without a word, so a pasted
         * element whose id was not renamed silently did nothing.
         */
        private <T> List<T> elements(Map<String, Object> root, String name, Function<Fields, T> build,
                Function<T, CelestialKey> keyOf) {
            Object value = root.get(name);
            if (value == null) {
                return List.of();
            }
            if (!(value instanceof List<?> list)) {
                fatal.add(origin + ": \"" + name + "\" must be an array");
                return List.of();
            }
            List<T> built = new ArrayList<>();
            Set<CelestialKey> seen = new HashSet<>();
            for (int i = 0; i < list.size(); i++) {
                String where = name + "[" + i + "]";
                if (!(list.get(i) instanceof Map<?, ?> raw)) {
                    fatal.add(origin + ": " + where + " must be an object");
                    continue;
                }
                @SuppressWarnings("unchecked")
                Fields fields = new Fields((Map<String, Object>) raw, where);
                try {
                    T element = build.apply(fields);
                    if (seen.add(keyOf.apply(element))) {
                        built.add(element);
                    } else {
                        droppedElements++;
                        dropped.add(origin + ": " + where + " " + fields.label() + " was dropped: the id is already "
                                + "used earlier in \"" + name + "\", and the first one is kept");
                    }
                } catch (SchemaError wrongShape) {
                    fatal.add(origin + ": " + wrongShape.getMessage());
                } catch (ElementError | IllegalArgumentException cannotBuild) {
                    droppedElements++;
                    dropped.add(origin + ": " + where + " " + fields.label() + " was dropped: "
                            + cannotBuild.getMessage());
                }
            }
            return built;
        }

        private <T> Optional<T> section(Map<String, Object> root, String name, Function<Fields, T> build) {
            Object value = root.get(name);
            if (value == null) {
                return Optional.empty();
            }
            if (!(value instanceof Map<?, ?> raw)) {
                fatal.add(origin + ": \"" + name + "\" must be an object");
                return Optional.empty();
            }
            @SuppressWarnings("unchecked")
            Fields fields = new Fields((Map<String, Object>) raw, name);
            try {
                return Optional.of(build.apply(fields));
            } catch (SchemaError wrongShape) {
                fatal.add(origin + ": " + wrongShape.getMessage());
                return Optional.empty();
            }
        }

        private SystemDescriptor system(Fields f) {
            f.known(Set.of("id", "origin", "anchor_sector", "metres_per_world_metre"));
            // Every field's shape is read before any value is judged: a field of the wrong shape refuses the
            // file, and must not be hidden by an earlier value that merely drops the element.
            String id = f.string("id");
            long[] origin = f.ints("origin", 3);
            long[] anchor = f.ints("anchor_sector", 3);
            long metres = f.integer("metres_per_world_metre");
            CelestialKey key = key(id);
            return new SystemDescriptor(key, new CelestialPoint(origin[0], origin[1], origin[2]),
                    new SectorIndex(toInt(anchor[0], "anchor_sector"), toInt(anchor[1], "anchor_sector"),
                            toInt(anchor[2], "anchor_sector")),
                    metres);
        }

        private BodyEntry body(Fields f) {
            f.known(Set.of("id", "kind", "system", "position", "orbit", "radius_m", "appearance", "visual_radius_m",
                    "rotation", "look"));
            // An unknown key is reported whatever else is wrong with the element, and so is a field of the
            // wrong shape: all of them are read before any value is judged. A review found the id, kind,
            // system and appearance were judged first, so a misspelt orbit key or a malformed field escaped
            // refuse-whole whenever one of those dropped the element first.
            Optional<Fields> orbit = f.optObject("orbit");
            orbit.ifPresent(o -> o.known(
                    Set.of("parent", "radius_m", "period_ticks", "phase_ticks", "inclination_mrad", "node_mrad")));
            OptionalLong visualRadius = f.optInteger("visual_radius_m");
            Optional<Fields> rotation = f.optObject("rotation");
            rotation.ifPresent(r -> r.known(Set.of("period_ticks", "phase_ticks", "tilt_mrad")));
            Optional<Fields> lookFields = f.optObject("look");
            lookFields.ifPresent(l -> l.known(
                    Set.of("category", "atmosphere", "clouds_permille", "ring", "day_night")));
            Optional<Fields> atmosphere = lookFields.flatMap(l -> l.optObject("atmosphere"));
            atmosphere.ifPresent(a -> a.known(Set.of("rgb", "density_permille", "thickness_permille")));
            Optional<Fields> ring = lookFields.flatMap(l -> l.optObject("ring"));
            ring.ifPresent(r -> r.known(Set.of("inner_permille", "outer_permille", "rgb")));
            Optional<Fields> dayNight = lookFields.flatMap(l -> l.optObject("day_night"));
            dayNight.ifPresent(d -> d.known(Set.of("night_light_permille")));
            OptionalLong nightLight = dayNight.map(d -> d.optInteger("night_light_permille"))
                    .orElse(OptionalLong.empty());
            OptionalLong rotationPeriod = rotation.map(r -> r.optInteger("period_ticks")).orElse(OptionalLong.empty());
            OptionalLong rotationPhase = rotation.map(r -> r.optInteger("phase_ticks")).orElse(OptionalLong.empty());
            OptionalLong tilt = rotation.map(r -> r.optInteger("tilt_mrad")).orElse(OptionalLong.empty());
            Optional<String> categoryText = lookFields.flatMap(l -> l.optString("category"));
            OptionalLong clouds = lookFields.map(l -> l.optInteger("clouds_permille")).orElse(OptionalLong.empty());
            Optional<String> airRgb = atmosphere.flatMap(a -> a.optString("rgb"));
            OptionalLong airDensity = atmosphere.map(a -> a.optInteger("density_permille"))
                    .orElse(OptionalLong.empty());
            OptionalLong airThickness = atmosphere.map(a -> a.optInteger("thickness_permille"))
                    .orElse(OptionalLong.empty());
            OptionalLong ringInner = ring.map(r -> r.optInteger("inner_permille")).orElse(OptionalLong.empty());
            OptionalLong ringOuter = ring.map(r -> r.optInteger("outer_permille")).orElse(OptionalLong.empty());
            Optional<String> ringRgb = ring.flatMap(r -> r.optString("rgb"));
            String id = f.string("id");
            String kindText = f.string("kind");
            String systemText = f.string("system");
            long radius = f.integer("radius_m");
            Optional<String> lookText = f.optString("appearance");
            boolean hasPosition = f.has("position");
            long[] at = hasPosition ? f.ints("position", 3) : null;
            String parentText = null;
            long orbitRadius = 0L;
            long period = 0L;
            long phase = 0L;
            OptionalLong inclination = OptionalLong.empty();
            OptionalLong node = OptionalLong.empty();
            if (orbit.isPresent()) {
                Fields o = orbit.get();
                parentText = o.string("parent");
                orbitRadius = o.integer("radius_m");
                period = o.integer("period_ticks");
                phase = o.integer("phase_ticks");
                inclination = o.optInteger("inclination_mrad");
                node = o.optInteger("node_mrad");
            }

            CelestialKey key = key(id);
            if (Distribution.isGeneratedPath(key.path())) {
                throw new ElementError("the key has the shape reserved for generated objects, "
                        + "<name>/g<n>/<cx>.<cz>.<slot>");
            }
            CelestialKind kind = bodyKind(kindText);
            CelestialKey system = key(systemText);
            Optional<SkyAppearance> look = lookText.map(this::appearance);
            if (hasPosition == orbit.isPresent()) {
                throw new ElementError("a body has exactly one of \"position\" and \"orbit\"");
            }
            CelestialBody body;
            if (hasPosition) {
                body = CelestialBody.anchored(key, kind, system, new CelestialPoint(at[0], at[1], at[2]), radius);
            } else {
                body = CelestialBody.orbiting(key, kind, system, new OrbitElements(key(parentText), orbitRadius,
                        period, phase, toInt(inclination.orElse(0L), "inclination_mrad"),
                        toInt(node.orElse(0L), "node_mrad")), radius);
            }
            Optional<BodyLook> drawn = Optional.empty();
            if (visualRadius.isPresent() || rotation.isPresent() || lookFields.isPresent()) {
                if (ring.isPresent() && (ringInner.isEmpty() || ringOuter.isEmpty())) {
                    throw new ElementError("a ring needs both \"inner_permille\" and \"outer_permille\"");
                }
                if (atmosphere.isPresent() && airRgb.isEmpty()) {
                    throw new ElementError("an atmosphere needs an \"rgb\" colour");
                }
                SurfaceCategory category = categoryText.map(text -> SurfaceCategory.fromId(text).orElseThrow(
                        () -> new ElementError("unknown surface category \"" + text + "\"")))
                        .orElse(SurfaceCategory.defaultFor(kind));
                try {
                    drawn = Optional.of(new BodyLook(visualRadius.orElse(0L), rotationPeriod.orElse(0L),
                            rotationPhase.orElse(0L), toInt(tilt.orElse(0L), "tilt_mrad"), category,
                            airRgb.map(this::rgb).orElse(0),
                            toInt(airDensity.orElse(atmosphere.isPresent() ? 500L : 0L),
                            "density_permille"), toInt(airThickness.orElse(atmosphere.isPresent() ? 60L : 0L),
                            "thickness_permille"), toInt(clouds.orElse(0L), "clouds_permille"),
                            toInt(ringInner.orElse(0L), "inner_permille"), toInt(ringOuter.orElse(0L),
                            "outer_permille"), ringRgb.map(this::rgb).orElse(0),
                            toInt(nightLight.orElse(BodyLook.DEFAULT_NIGHT_LIGHT_PERMILLE), "night_light_permille")));
                } catch (IllegalArgumentException invalid) {
                    throw new ElementError("its look is invalid: " + invalid.getMessage());
                }
            }
            return new BodyEntry(body, look, drawn);
        }

        private int rgb(String text) {
            if (text.length() != 7 || text.charAt(0) != '#') {
                throw new ElementError("colour \"" + text + "\" is not of the form #RRGGBB");
            }
            try {
                return Integer.parseInt(text.substring(1), 16);
            } catch (NumberFormatException notHex) {
                throw new ElementError("colour \"" + text + "\" is not of the form #RRGGBB");
            }
        }

        private ContentType type(Fields f) {
            f.known(Set.of("id", "class", "min_radius_m", "max_radius_m", "appearance", "individual_range_m",
                    "activation_range_m"));
            String id = f.string("id");
            String classText = f.string("class");
            Optional<String> lookText = f.optString("appearance");
            long minRadius = f.integer("min_radius_m");
            long maxRadius = f.integer("max_radius_m");
            long range = f.integer("individual_range_m");
            OptionalLong activationRange = f.optInteger("activation_range_m");
            CelestialKey key = key(id);
            ContentClass contentClass = contentClass(classText);
            SkyAppearance look = lookText.map(this::appearance)
                    .orElse(SkyAppearance.defaultFor(contentClass.celestialKind()));
            return new ContentType(key, contentClass, minRadius, maxRadius, look, range, activationRange);
        }

        private DiscRegion region(Fields f) {
            f.known(Set.of("id", "centre", "radius_m"));
            String id = f.string("id");
            long[] centre = f.ints("centre", 2);
            long radius = f.integer("radius_m");
            return new DiscRegion(key(id), centre[0], centre[1], radius);
        }

        private Distribution distribution(Fields f) {
            f.known(Set.of("id", "region", "type", "density_milli", "slots", "salt"));
            String id = f.string("id");
            String regionText = f.string("region");
            String typeText = f.string("type");
            long density = f.integer("density_milli");
            long slots = f.integer("slots");
            long salt = f.integer("salt");
            CelestialKey key = key(id);
            return new Distribution(key, key(regionText), key(typeText), toInt(density, "density_milli"),
                    toInt(slots, "slots"), salt);
        }

        private CuratedObject curated(Fields f) {
            f.known(Set.of("id", "type", "at", "radius_m"));
            String id = f.string("id");
            String typeText = f.string("type");
            long[] at = f.ints("at", 3);
            long radius = f.integer("radius_m");
            return new CuratedObject(key(id), key(typeText), at[0], at[1], at[2], radius);
        }

        private VesselDeclaration vessel(Fields f) {
            f.known(Set.of("id", "appearance", "spawn"));
            String id = f.string("id");
            Optional<String> lookText = f.optString("appearance");
            CelestialKey key = key(id);
            SkyAppearance look = lookText.map(this::appearance)
                    .orElse(SkyAppearance.defaultFor(ContentClass.VESSEL.celestialKind()));
            Optional<VesselSpawn> spawn = f.optObject("spawn").map(this::spawn);
            return new VesselDeclaration(key, look, spawn);
        }

        private VesselSpawn spawn(Fields s) {
            s.known(Set.of("template", "at", "facing", "revision"));
            CelestialKey template = key(s.string("template"));
            long[] at = s.ints("at", 3);
            String facing = s.optString("facing").orElse("south");
            BlockFacing bow = switch (facing.toLowerCase(Locale.ROOT)) {
                case "north" -> BlockFacing.NORTH;
                case "south" -> BlockFacing.SOUTH;
                case "east" -> BlockFacing.EAST;
                case "west" -> BlockFacing.WEST;
                default -> throw new ElementError("spawn.facing \"" + facing
                        + "\" is not one of north, south, east, west: a vessel is turned about the vertical only");
            };
            long revision = s.optInteger("revision").orElse(VesselSpawn.MIN_REVISION);
            if (revision < VesselSpawn.MIN_REVISION || revision > VesselSpawn.MAX_REVISION) {
                throw new ElementError("spawn.revision " + revision + " is outside " + VesselSpawn.MIN_REVISION
                        + " to " + VesselSpawn.MAX_REVISION);
            }
            return new VesselSpawn(template, (int) revision, at[0], at[1], at[2], bow);
        }

        private ContentTuning tuning(Fields f) {
            f.known(Set.of("density_multiplier_permille", "disabled_types"));
            int multiplier = 1_000;
            OptionalLong declared = f.optInteger("density_multiplier_permille");
            if (declared.isPresent()) {
                long value = declared.getAsLong();
                if (value < 0 || value > ContentTuning.MAX_MULTIPLIER_PERMILLE) {
                    warnings.add(origin + ": tuning.density_multiplier_permille " + value + " is outside [0, "
                            + ContentTuning.MAX_MULTIPLIER_PERMILLE + "]; using 1000");
                } else {
                    multiplier = (int) value;
                }
            }
            Set<CelestialKey> disabled = new HashSet<>();
            for (String id : f.strings("disabled_types")) {
                try {
                    disabled.add(key(id));
                } catch (ElementError badKey) {
                    dropped.add(origin + ": tuning.disabled_types entry \"" + id + "\" was dropped: "
                            + badKey.getMessage());
                }
            }
            return new ContentTuning(multiplier, disabled);
        }

        private ContentLimits limits(Fields f) {
            f.known(Set.of("max_types", "max_regions", "max_distributions", "max_curated", "max_addressable_objects",
                    "projected_per_observer", "planned_cell_cache", "cells_per_query", "max_active_objects",
                    "realization_blocks_per_tick", "activation_range_m", "ticketed_chunks",
                    "durable_state_records", "max_vessels", "naked_eye_range_m", "max_spawned_vessels",
                    "max_vessel_blocks", "vessel_blocks_per_tick"));
            ContentLimits standard = ContentLimits.standard();
            return new ContentLimits(
                    (int) limit(f, "max_types", standard.maxTypes(), ContentLimits.CEILING_TYPES),
                    (int) limit(f, "max_regions", standard.maxRegions(), ContentLimits.CEILING_REGIONS),
                    (int) limit(f, "max_distributions", standard.maxDistributions(),
                            ContentLimits.CEILING_DISTRIBUTIONS),
                    (int) limit(f, "max_curated", standard.maxCurated(), ContentLimits.CEILING_CURATED),
                    limit(f, "max_addressable_objects", standard.maxAddressableObjects(),
                            ContentLimits.CEILING_ADDRESSABLE_OBJECTS),
                    (int) limit(f, "projected_per_observer", standard.projectedPerObserver(),
                            ContentLimits.CEILING_PROJECTED_PER_OBSERVER),
                    (int) limit(f, "planned_cell_cache", standard.plannedCellCache(),
                            ContentLimits.CEILING_PLANNED_CELL_CACHE),
                    (int) limit(f, "cells_per_query", standard.cellsPerQuery(), ContentLimits.CEILING_CELLS_PER_QUERY),
                    (int) limit(f, "max_active_objects", standard.maxActiveObjects(),
                            ContentLimits.CEILING_ACTIVE_OBJECTS),
                    (int) limit(f, "realization_blocks_per_tick", standard.realizationBlocksPerTick(),
                            ContentLimits.CEILING_BLOCKS_PER_TICK),
                    (int) limit(f, "activation_range_m", standard.activationRangeMetres(),
                            ContentLimits.CEILING_ACTIVATION_RANGE_METRES),
                    (int) limit(f, "ticketed_chunks", standard.ticketedChunks(),
                            ContentLimits.CEILING_TICKETED_CHUNKS),
                    (int) limit(f, "durable_state_records", standard.durableStateRecords(),
                            ContentLimits.CEILING_DURABLE_STATE_RECORDS),
                    (int) limit(f, "max_vessels", standard.maxVessels(), ContentLimits.CEILING_VESSELS),
                    (int) limit(f, "naked_eye_range_m", standard.nakedEyeRangeMetres(),
                            ContentLimits.CEILING_NAKED_EYE_RANGE_METRES),
                    (int) limit(f, "max_spawned_vessels", standard.maxSpawnedVessels(),
                            ContentLimits.CEILING_SPAWNED_VESSELS),
                    (int) limit(f, "max_vessel_blocks", standard.maxVesselBlocks(),
                            ContentLimits.CEILING_VESSEL_BLOCKS),
                    (int) limit(f, "vessel_blocks_per_tick", standard.vesselBlocksPerTick(),
                            ContentLimits.CEILING_VESSEL_BLOCKS_PER_TICK));
        }

        private long limit(Fields f, String name, long standard, long ceiling) {
            OptionalLong declared = f.optInteger(name);
            if (declared.isEmpty()) {
                return standard;
            }
            long value = declared.getAsLong();
            if (value < 1 || value > ceiling) {
                warnings.add(origin + ": limits." + name + " " + value + " is outside [1, " + ceiling
                        + "]; using the default " + standard);
                return standard;
            }
            return value;
        }

        private CelestialKey key(String text) {
            int colon = text.indexOf(':');
            if (colon <= 0 || colon == text.length() - 1) {
                throw new ElementError("\"" + text + "\" is not a namespaced key of the form namespace:path");
            }
            return new CelestialKey(text.substring(0, colon), text.substring(colon + 1));
        }

        private CelestialKind bodyKind(String text) {
            return switch (text.toLowerCase(Locale.ROOT)) {
                case "star" -> CelestialKind.STAR;
                case "planet" -> CelestialKind.PLANET;
                case "moon" -> CelestialKind.MOON;
                case "station" -> CelestialKind.STATION;
                case "waypoint" -> CelestialKind.WAYPOINT;
                case "asteroid" -> throw new ElementError(
                        "kind \"asteroid\" is not a registry body: content objects are placed by distributions");
                case "field" -> throw new ElementError(
                        "kind \"field\" is not a registry body: a field is a content region, declare it under "
                                + "\"regions\"");
                default -> throw new ElementError("unknown kind \"" + text + "\"");
            };
        }

        private ContentClass contentClass(String text) {
            return switch (text.toLowerCase(Locale.ROOT)) {
                case "asteroid" -> ContentClass.ASTEROID;
                case "station" -> ContentClass.STATION;
                case "derelict" -> ContentClass.DERELICT;
                case "anomaly" -> ContentClass.ANOMALY;
                case "vessel" -> throw new ElementError(
                        "class \"vessel\" is not a type: a vessel is declared under \"vessels\"");
                default -> throw new ElementError("unknown class \"" + text + "\"");
            };
        }

        private SkyAppearance appearance(String id) {
            return SkyAppearance.fromId(id).orElseThrow(() -> new ElementError("unknown appearance \"" + id + "\""));
        }

        private static int toInt(long value, String name) {
            if (value < Integer.MIN_VALUE || value > Integer.MAX_VALUE) {
                throw new ElementError(name + " " + value + " does not fit in 32 bits");
            }
            return (int) value;
        }

        /** Typed access to one JSON object, naming where it is in every message. */
        private final class Fields {

            private final Map<String, Object> map;
            private final String where;

            Fields(Map<String, Object> map, String where) {
                this.map = map;
                this.where = where;
            }

            void known(Set<String> allowed) {
                for (String name : map.keySet()) {
                    if (!allowed.contains(name)) {
                        fatal.add(origin + ": " + where + " has an unknown key \"" + name + "\"");
                    }
                }
            }

            String label() {
                Object id = map.get("id");
                return id instanceof String text ? "\"" + text + "\"" : "(no id)";
            }

            boolean has(String name) {
                return map.containsKey(name);
            }

            String string(String name) {
                if (!(map.get(name) instanceof String text)) {
                    throw new SchemaError(where + "." + name + " must be a string");
                }
                return text;
            }

            Optional<String> optString(String name) {
                return map.containsKey(name) ? Optional.of(string(name)) : Optional.empty();
            }

            long integer(String name) {
                if (!(map.get(name) instanceof Long number)) {
                    throw new SchemaError(where + "." + name + " must be an integer");
                }
                return number;
            }

            OptionalLong optInteger(String name) {
                return map.containsKey(name) ? OptionalLong.of(integer(name)) : OptionalLong.empty();
            }

            long[] ints(String name, int size) {
                if (!(map.get(name) instanceof List<?> list) || list.size() != size) {
                    throw new SchemaError(where + "." + name + " must be an array of exactly " + size + " integers");
                }
                long[] values = new long[size];
                for (int i = 0; i < size; i++) {
                    if (!(list.get(i) instanceof Long number)) {
                        throw new SchemaError(where + "." + name + "[" + i + "] must be an integer");
                    }
                    values[i] = number;
                }
                return values;
            }

            Optional<Fields> optObject(String name) {
                if (!map.containsKey(name)) {
                    return Optional.empty();
                }
                if (!(map.get(name) instanceof Map<?, ?> raw)) {
                    throw new SchemaError(where + "." + name + " must be an object");
                }
                @SuppressWarnings("unchecked")
                Fields nested = new Fields((Map<String, Object>) raw, where + "." + name);
                return Optional.of(nested);
            }

            List<String> strings(String name) {
                if (!map.containsKey(name)) {
                    return List.of();
                }
                if (!(map.get(name) instanceof List<?> list)) {
                    throw new SchemaError(where + "." + name + " must be an array of strings");
                }
                List<String> values = new ArrayList<>();
                for (int i = 0; i < list.size(); i++) {
                    if (!(list.get(i) instanceof String text)) {
                        throw new SchemaError(where + "." + name + "[" + i + "] must be a string");
                    }
                    values.add(text);
                }
                return values;
            }
        }
    }
}
