package dev.voidcraft.adapter.fabric.client.model;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/** Validated, immutable data parsed from a {@code voidcraft_mesh_v1} model extension. */
public record StaticMeshData(List<Vertex> vertices, List<Face> faces, String particle) {

    private static final String MESH_KEY = "voidcraft_mesh_v1";
    private static final int MAX_VERTICES = 448;
    private static final int MAX_FACES = 112;
    private static final int MAX_TEXTURES = 64;
    private static final int MAX_ALIAS_DEPTH = 8;
    private static final double GRID_SCALE = 1024.0;
    private static final Pattern RESOURCE_LOCATION = Pattern.compile(
            "[a-z0-9_.-]+:[a-z0-9_./-]+");
    private static final Map<String, GridVector> CULLFACE_NORMALS = Map.of(
            "down", new GridVector(0L, -1L, 0L),
            "up", new GridVector(0L, 1L, 0L),
            "north", new GridVector(0L, 0L, -1L),
            "south", new GridVector(0L, 0L, 1L),
            "west", new GridVector(-1L, 0L, 0L),
            "east", new GridVector(1L, 0L, 0L));

    public StaticMeshData {
        vertices = List.copyOf(Objects.requireNonNull(vertices, "vertices"));
        faces = List.copyOf(Objects.requireNonNull(faces, "faces"));
    }

    public record Vertex(double x, double y, double z) { }

    public record Uv(double u, double v) { }

    public record Face(List<Integer> vertices, List<Uv> uv, String texture, String cullface) {
        public Face {
            vertices = List.copyOf(Objects.requireNonNull(vertices, "vertices"));
            uv = List.copyOf(Objects.requireNonNull(uv, "uv"));
            Objects.requireNonNull(texture, "texture");
        }
    }

    /** Parses and validates the bounded static-mesh payload, without relying on Minecraft classes. */
    public static StaticMeshData parse(JsonObject model) {
        Objects.requireNonNull(model, "model");
        JsonElement payload = model.get(MESH_KEY);
        if (payload == null || !payload.isJsonObject()) {
            throw invalid("missing object " + MESH_KEY);
        }
        JsonObject mesh = payload.getAsJsonObject();
        requireOnlyKeys(mesh, Set.of("vertices", "faces"), MESH_KEY);

        List<Vertex> vertices = parseVertices(mesh.get("vertices"));
        Map<String, String> textures = parseTextures(model);
        List<Face> faces = parseFaces(mesh.get("faces"), vertices, textures);
        String particle = parseParticle(model, textures);
        validateReferencedVertices(vertices.size(), faces);
        return new StaticMeshData(vertices, faces, particle);
    }

    private static List<Vertex> parseVertices(JsonElement element) {
        if (element == null || !element.isJsonArray()) {
            throw invalid("vertices must be an array");
        }
        JsonArray array = element.getAsJsonArray();
        if (array.size() < 3 || array.size() > MAX_VERTICES) {
            throw invalid("vertex count must be between 3 and " + MAX_VERTICES);
        }
        List<Vertex> vertices = new ArrayList<>(array.size());
        for (JsonElement item : array) {
            if (!item.isJsonArray() || item.getAsJsonArray().size() != 3) {
                throw invalid("each vertex must contain exactly three coordinates");
            }
            JsonArray coordinates = item.getAsJsonArray();
            double x = coordinate(coordinates.get(0), "vertex x");
            double y = coordinate(coordinates.get(1), "vertex y");
            double z = coordinate(coordinates.get(2), "vertex z");
            if (x < 0.0 || x > 16.0 || y < 0.0 || y > 16.0 || z < 0.0 || z > 16.0) {
                throw invalid("vertex coordinates must be inside [0,16]");
            }
            vertices.add(new Vertex(x, y, z));
        }
        return List.copyOf(vertices);
    }

    private static List<Face> parseFaces(
            JsonElement element, List<Vertex> vertices, Map<String, String> textures) {
        if (element == null || !element.isJsonArray()) {
            throw invalid("faces must be an array");
        }
        JsonArray array = element.getAsJsonArray();
        if (array.isEmpty() || array.size() > MAX_FACES) {
            throw invalid("face count must be between 1 and " + MAX_FACES);
        }
        List<Face> faces = new ArrayList<>(array.size());
        for (JsonElement item : array) {
            if (!item.isJsonObject()) {
                throw invalid("each face must be an object");
            }
            JsonObject object = item.getAsJsonObject();
            requireOnlyKeys(object, Set.of("vertices", "uv", "texture", "cullface"), "face");
            List<Integer> indices = parseIndices(object.get("vertices"), vertices.size());
            List<Uv> uv = parseUvs(object.get("uv"), indices.size());
            String texture = resolveTexture(requiredString(object.get("texture"), "face texture"), textures);
            String cullface = null;
            if (object.has("cullface")) {
                cullface = requiredString(object.get("cullface"), "cullface");
                if (!CULLFACE_NORMALS.containsKey(cullface)) {
                    throw invalid("unsupported cullface " + cullface);
                }
            }
            validateFaceGeometry(indices, uv, vertices, cullface);
            faces.add(new Face(indices, uv, texture, cullface));
        }
        return List.copyOf(faces);
    }

    private static List<Integer> parseIndices(JsonElement element, int vertexCount) {
        if (element == null || !element.isJsonArray()) {
            throw invalid("face vertices must be an array");
        }
        JsonArray array = element.getAsJsonArray();
        if (array.size() < 3 || array.size() > 4) {
            throw invalid("a face must reference three or four vertices");
        }
        List<Integer> indices = new ArrayList<>(array.size());
        Set<Integer> distinct = new HashSet<>();
        for (JsonElement item : array) {
            int index = integer(item, "vertex index");
            if (index < 0 || index >= vertexCount || !distinct.add(index)) {
                throw invalid("face vertex indices must be distinct and in range");
            }
            indices.add(index);
        }
        return List.copyOf(indices);
    }

    private static List<Uv> parseUvs(JsonElement element, int expectedSize) {
        if (element == null || !element.isJsonArray()) {
            throw invalid("face uv must be an array");
        }
        JsonArray array = element.getAsJsonArray();
        if (array.size() != expectedSize) {
            throw invalid("face uv count must match its vertex count");
        }
        List<Uv> uv = new ArrayList<>(array.size());
        for (JsonElement item : array) {
            if (!item.isJsonArray() || item.getAsJsonArray().size() != 2) {
                throw invalid("each uv must contain exactly two coordinates");
            }
            JsonArray coordinates = item.getAsJsonArray();
            double u = finiteNumber(coordinates.get(0), "uv u");
            double v = finiteNumber(coordinates.get(1), "uv v");
            if (u < 0.0 || u > 16.0 || v < 0.0 || v > 16.0) {
                throw invalid("uv coordinates must be inside [0,16]");
            }
            uv.add(new Uv(u, v));
        }
        double area = polygonArea(uv);
        if (area == 0.0) {
            throw invalid("face uv area must be nonzero");
        }
        return List.copyOf(uv);
    }

    private static Map<String, String> parseTextures(JsonObject model) {
        JsonElement element = model.get("textures");
        if (element == null) {
            return Map.of();
        }
        if (!element.isJsonObject()) {
            throw invalid("textures must be an object");
        }
        JsonObject object = element.getAsJsonObject();
        if (object.size() > MAX_TEXTURES) {
            throw invalid("too many texture mappings");
        }
        java.util.HashMap<String, String> textures = new java.util.HashMap<>();
        for (Map.Entry<String, JsonElement> entry : object.entrySet()) {
            if (entry.getKey().isBlank() || entry.getKey().length() > 64) {
                throw invalid("invalid texture alias name");
            }
            textures.put(entry.getKey(), requiredString(entry.getValue(), "texture mapping"));
        }
        return Map.copyOf(textures);
    }

    private static String parseParticle(JsonObject model, Map<String, String> textureMappings) {
        JsonElement textures = model.get("textures");
        if (textures == null || !textures.isJsonObject()) {
            throw invalid("textures.particle is required for a static mesh");
        }
        JsonElement particle = textures.getAsJsonObject().get("particle");
        if (particle == null) {
            throw invalid("textures.particle is required for a static mesh");
        }
        return resolveTexture(requiredString(particle, "particle texture"), textureMappings);
    }

    private static String resolveTexture(String value, Map<String, String> textures) {
        String current = value;
        Set<String> seen = new HashSet<>();
        int depth = 0;
        while (true) {
            if (!current.startsWith("#")) {
                if (!RESOURCE_LOCATION.matcher(current).matches()) {
                    throw invalid("texture must resolve to a namespaced resource location");
                }
                return current;
            }
            String alias = current.substring(1);
            if (alias.isBlank() || !seen.add(alias)) {
                throw invalid("cyclic or empty texture alias");
            }
            if (depth >= MAX_ALIAS_DEPTH) {
                throw invalid("texture alias chain exceeds " + MAX_ALIAS_DEPTH);
            }
            current = textures.get(alias);
            if (current == null) {
                throw invalid("missing texture alias #" + alias);
            }
            depth++;
        }
    }

    private static void validateFaceGeometry(
            List<Integer> indices, List<Uv> uv, List<Vertex> vertices, String cullface) {
        List<GridPoint> polygon = indices.stream().map(vertices::get).map(StaticMeshData::gridPoint).toList();
        GridVector normal = polygonNormal(polygon);
        if (normal.isZero()) {
            throw invalid("face has a zero or non-finite normal");
        }
        GridPoint origin = polygon.get(0);
        for (int i = 1; i < polygon.size(); i++) {
            GridVector offset = subtract(polygon.get(i), origin);
            if (normal.dot(offset) != 0L) {
                throw invalid("face vertices must be planar");
            }
        }
        for (int i = 0; i < polygon.size(); i++) {
            GridVector first = subtract(polygon.get((i + 1) % polygon.size()), polygon.get(i));
            GridVector second = subtract(polygon.get((i + 2) % polygon.size()), polygon.get((i + 1) % polygon.size()));
            if (first.cross(second).dot(normal) <= 0L) {
                throw invalid("face vertices must form a convex, consistently wound polygon");
            }
        }
        if (cullface != null) {
            GridVector expected = CULLFACE_NORMALS.get(cullface);
            if (normal.dot(expected) <= 0L) {
                throw invalid("face normal must point outward through its cullface");
            }
            if (!liesOnCullBoundary(polygon, cullface)) {
                throw invalid("cullface must lie on the matching block boundary");
            }
        }
        if (uv.size() != indices.size()) {
            throw invalid("uv count must match face vertices");
        }
    }

    private static boolean liesOnCullBoundary(List<GridPoint> polygon, String cullface) {
        for (GridPoint vertex : polygon) {
            long coordinate = switch (cullface) {
                case "down" -> vertex.y();
                case "up" -> vertex.y() - 16L * 1024L;
                case "north" -> vertex.z();
                case "south" -> vertex.z() - 16L * 1024L;
                case "west" -> vertex.x();
                case "east" -> vertex.x() - 16L * 1024L;
                default -> throw invalid("unsupported cullface " + cullface);
            };
            if (coordinate != 0L) {
                return false;
            }
        }
        return true;
    }

    private static void validateReferencedVertices(int vertexCount, List<Face> faces) {
        boolean[] referenced = new boolean[vertexCount];
        for (Face face : faces) {
            for (int index : face.vertices()) {
                referenced[index] = true;
            }
        }
        for (boolean used : referenced) {
            if (!used) {
                throw invalid("every vertex must be referenced by a face");
            }
        }
    }

    private static GridVector polygonNormal(List<GridPoint> polygon) {
        // Scaled coordinates are <= 2^14; quad cross components are <= 2^29 and normals <= 2^31.
        // Their three-term dot product is therefore < 3 * 2^60, within signed-long range.
        GridVector sum = new GridVector(0L, 0L, 0L);
        for (int i = 0; i < polygon.size(); i++) {
            GridPoint current = polygon.get(i);
            GridPoint next = polygon.get((i + 1) % polygon.size());
            sum = sum.add(new GridVector(
                    (current.y() - next.y()) * (current.z() + next.z()),
                    (current.z() - next.z()) * (current.x() + next.x()),
                    (current.x() - next.x()) * (current.y() + next.y())));
        }
        return sum;
    }

    private static GridVector subtract(GridPoint left, GridPoint right) {
        return new GridVector(left.x() - right.x(), left.y() - right.y(), left.z() - right.z());
    }

    private static GridPoint gridPoint(Vertex vertex) {
        return new GridPoint(
                Math.round(vertex.x() * GRID_SCALE),
                Math.round(vertex.y() * GRID_SCALE),
                Math.round(vertex.z() * GRID_SCALE));
    }

    private static double polygonArea(List<Uv> uv) {
        double area = 0.0;
        for (int i = 0; i < uv.size(); i++) {
            Uv current = uv.get(i);
            Uv next = uv.get((i + 1) % uv.size());
            area += current.u() * next.v() - next.u() * current.v();
        }
        return area / 2.0;
    }

    private static double coordinate(JsonElement element, String label) {
        BigDecimal value = decimal(element, label);
        if (value.signum() < 0 || value.compareTo(BigDecimal.valueOf(16)) > 0) {
            throw invalid(label + " outside 0..16");
        }
        BigDecimal scaled = value.multiply(BigDecimal.valueOf((long) GRID_SCALE)).stripTrailingZeros();
        if (scaled.scale() > 0) {
            throw invalid(label + " must lie on the 1/1024 grid");
        }
        return value.doubleValue();
    }

    private static BigDecimal decimal(JsonElement element, String label) {
        if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isNumber()) {
            throw invalid(label + " must be a number");
        }
        try {
            return element.getAsBigDecimal();
        } catch (NumberFormatException exception) {
            throw invalid(label + " must be a finite number");
        }
    }

    private static double finiteNumber(JsonElement element, String label) {
        BigDecimal exact = decimal(element, label);
        if (exact.signum() < 0 || exact.compareTo(BigDecimal.valueOf(16)) > 0) {
            throw invalid(label + " outside 0..16");
        }
        double value = exact.doubleValue();
        if (!Double.isFinite(value)) {
            throw invalid(label + " must be a finite number");
        }
        return value;
    }

    private static int integer(JsonElement element, String label) {
        BigDecimal value = decimal(element, label);
        if (value.compareTo(BigDecimal.valueOf(Integer.MIN_VALUE)) < 0
                || value.compareTo(BigDecimal.valueOf(Integer.MAX_VALUE)) > 0) {
            throw invalid(label + " must be an integer");
        }
        try {
            return value.intValueExact();
        } catch (ArithmeticException exception) {
            throw invalid(label + " must be an integer");
        }
    }

    private static String requiredString(JsonElement element, String label) {
        if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) {
            throw invalid(label + " must be a string");
        }
        return element.getAsString();
    }

    private static void requireOnlyKeys(JsonObject object, Set<String> allowed, String label) {
        for (String key : object.keySet()) {
            if (!allowed.contains(key)) {
                throw invalid("unsupported " + label + " field " + key);
            }
        }
    }

    private static IllegalArgumentException invalid(String message) {
        return new IllegalArgumentException(message);
    }

    private record GridPoint(long x, long y, long z) { }

    private record GridVector(long x, long y, long z) {
        private GridVector add(GridVector other) {
            return new GridVector(x + other.x, y + other.y, z + other.z);
        }

        private long dot(GridVector other) {
            return x * other.x + y * other.y + z * other.z;
        }

        private GridVector cross(GridVector other) {
            return new GridVector(y * other.z - z * other.y, z * other.x - x * other.z, x * other.y - y * other.x);
        }

        private boolean isZero() {
            return x == 0L && y == 0L && z == 0L;
        }
    }
}
