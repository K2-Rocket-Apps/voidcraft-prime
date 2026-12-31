package dev.voidcraft.adapter.fabric.client.weapon;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import dev.voidcraft.client.weapon.FlakTurretLod;
import java.io.IOException;
import java.io.Reader;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.minecraft.ResourceLocationException;
import net.minecraft.resources.ResourceLocation;

/**
 * The moving part of a supercapital or strategic flak cannon, as {@code scripts/render-five-class-flak.py} writes it:
 * textured faces and lit areas, sorted by the part that carries them. It holds no motion and draws nothing;
 * {@link FlakCannonRenderer} turns the parts.
 *
 * <p>Lengths are sixteenths of a block. The house's points are in the turret's frame: the middle of the traverse
 * ring's top, y along the block's facing, z ahead. The cradle's are measured from the trunnion and the dish's from its
 * own pivot, both with the guns level. A barrel's are measured from the trunnion too, on its own axis, so one set of
 * faces is drawn once for every barrel.
 *
 * @param texture the block atlas sprite its texture coordinates are shares of
 * @param trunnion what the cradle and the barrels turn about, in the turret's frame
 * @param dish what the tracking dish turns about, in the turret's frame, or null for a turret with none
 * @param muzzle how far ahead of the trunnion the barrels end
 * @param ports how far behind the muzzle the middle of the brake's ports is
 * @param barrels how far each barrel lies to the side of the trunnion's middle and above it
 * @param faces the faces of each part
 * @param lights the lit areas of each part
 */
record FlakTurretMesh(ResourceLocation texture, Point trunnion, Point dish, float muzzle, float ports,
        List<Barrel> barrels, Map<Part, List<Face>> faces, Map<Part, List<Light>> lights) {

    /** The only form of the file this reads. */
    static final int VERSION = 1;

    private static final int FACE_VALUES = 1 + 4 * 5;
    private static final int LIGHT_VALUES = 4 * 4;

    /** What turns together. */
    enum Part {
        /** Traverses. */
        HOUSE,
        /** Traverses and elevates. */
        CRADLE,
        /** Traverses, elevates and recoils; drawn once for each barrel. */
        BARREL,
        /** Traverses, and elevates about its own pivot. */
        DISH
    }

    /** What makes a lit area shine. */
    enum Glow {
        /** The capacitors' charge. */
        CHARGE,
        /** The turret following a target. */
        TRACK,
        /** The barrel's last shot. */
        HEAT
    }

    /** A point, or a direction. */
    record Point(float x, float y, float z) {
    }

    /** A barrel's axis: how far to the side of the trunnion's middle and how far above it. */
    record Barrel(float x, float y) {
    }

    /**
     * One flat textured face.
     *
     * @param levels the levels of detail it is drawn at, one bit each
     * @param corners x, y, z, u and v of each of its four corners, counterclockwise from outside
     * @param normal the way it faces
     */
    record Face(int levels, float[] corners, Point normal) {
        boolean drawnAt(FlakTurretLod lod) {
            return (levels & 1 << lod.ordinal()) != 0;
        }
    }

    /**
     * One lit area, drawn over the faces.
     *
     * @param glow what makes it shine
     * @param step the share of a full charge this one starts to light at
     * @param levels the levels of detail it is drawn at, one bit each
     * @param corners x, y, z and strength of each of its four corners, counterclockwise from outside
     */
    record Light(Glow glow, float step, int levels, float[] corners) {
        boolean drawnAt(FlakTurretLod lod) {
            return (levels & 1 << lod.ordinal()) != 0;
        }
    }

    /**
     * Reads a turret.
     *
     * @param in the file
     * @return the turret
     * @throws IOException when the file cannot be read or is not a whole turret; the message says what is wrong
     */
    static FlakTurretMesh read(Reader in) throws IOException {
        try {
            JsonObject root = JsonParser.parseReader(in).getAsJsonObject();
            if (need(root, "version").getAsInt() != VERSION) {
                throw new IOException("version " + root.get("version") + ", not " + VERSION);
            }
            List<Barrel> barrels = new ArrayList<>();
            for (JsonElement entry : need(root, "barrels").getAsJsonArray()) {
                float[] at = numbers(entry.getAsJsonArray(), 0, 2, "a barrel");
                barrels.add(new Barrel(at[0], at[1]));
            }
            Point dish = root.has("dish") ? point(root, "dish") : null;
            Map<Part, List<Face>> faces = faces(need(root, "parts").getAsJsonObject(), dish != null);
            if (barrels.isEmpty()) {
                throw new IOException("no barrels");
            }
            return new FlakTurretMesh(new ResourceLocation(need(root, "texture").getAsString()),
                    point(root, "trunnion"), dish,
                    length(root, "muzzle"), length(root, "ports"), List.copyOf(barrels), faces,
                    lights(need(root, "lights").getAsJsonArray()));
        } catch (JsonParseException | IllegalStateException | UnsupportedOperationException
                | NumberFormatException | ResourceLocationException malformed) {
            throw new IOException("not a turret: " + malformed.getMessage(), malformed);
        }
    }

    /**
     * @param lod a level of detail
     * @return how many faces the turret is drawn with there, every barrel counted
     */
    int faceCount(FlakTurretLod lod) {
        int count = 0;
        for (Map.Entry<Part, List<Face>> part : faces.entrySet()) {
            int drawn = (int) part.getValue().stream().filter(face -> face.drawnAt(lod)).count();
            count += part.getKey() == Part.BARREL ? drawn * barrels.size() : drawn;
        }
        return count;
    }

    private static Map<Part, List<Face>> faces(JsonObject parts, boolean dish) throws IOException {
        Map<Part, List<Face>> all = new EnumMap<>(Part.class);
        for (Map.Entry<String, JsonElement> entry : parts.entrySet()) {
            List<Face> faces = new ArrayList<>();
            for (JsonElement face : entry.getValue().getAsJsonArray()) {
                JsonArray values = face.getAsJsonArray();
                float[] corners = numbers(values, 1, FACE_VALUES, "a face of the " + entry.getKey());
                faces.add(new Face(levels(values.get(0)), corners, normal(corners)));
            }
            all.put(named(Part.class, entry.getKey()), List.copyOf(faces));
        }
        for (Part part : Part.values()) {
            boolean wanted = part != Part.DISH || dish;
            if (wanted == all.getOrDefault(part, List.of()).isEmpty()) {
                throw new IOException(wanted ? "no " + part : "a DISH with no pivot");
            }
        }
        return all;
    }

    private static Map<Part, List<Light>> lights(JsonArray entries) throws IOException {
        Map<Part, List<Light>> all = new EnumMap<>(Part.class);
        for (JsonElement entry : entries) {
            JsonObject light = entry.getAsJsonObject();
            float step = need(light, "step").getAsFloat();
            if (!(step >= 0f) || step >= 1f) {
                throw new IOException("a light that starts at " + step);
            }
            all.computeIfAbsent(named(Part.class, need(light, "part").getAsString()), part -> new ArrayList<>())
                    .add(new Light(named(Glow.class, need(light, "kind").getAsString()), step,
                            levels(need(light, "levels")),
                            numbers(need(light, "corners").getAsJsonArray(), 0, LIGHT_VALUES, "a light")));
        }
        return all;
    }

    private static JsonElement need(JsonObject from, String name) throws IOException {
        JsonElement value = from.get(name);
        if (value == null) {
            throw new IOException("no \"" + name + "\"");
        }
        return value;
    }

    private static float length(JsonObject from, String name) throws IOException {
        float length = need(from, name).getAsFloat();
        if (!(length > 0f) || !Float.isFinite(length)) {
            throw new IOException(name + " at " + length);
        }
        return length;
    }

    private static Point point(JsonObject from, String name) throws IOException {
        float[] at = numbers(need(from, name).getAsJsonArray(), 0, 3, name);
        return new Point(at[0], at[1], at[2]);
    }

    private static <E extends Enum<E>> E named(Class<E> type, String name) throws IOException {
        try {
            return Enum.valueOf(type, name.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException unknown) {
            throw new IOException("no " + type.getSimpleName() + " is called " + name, unknown);
        }
    }

    private static int levels(JsonElement value) throws IOException {
        int levels = value.getAsInt();
        if (levels <= 0 || levels >= 1 << FlakTurretLod.values().length) {
            throw new IOException("levels of detail " + levels);
        }
        return levels;
    }

    private static float[] numbers(JsonArray values, int from, int size, String what) throws IOException {
        if (values.size() != size) {
            throw new IOException(what + " has " + values.size() + " values, not " + size);
        }
        float[] numbers = new float[size - from];
        for (int i = from; i < size; i++) {
            float number = values.get(i).getAsFloat();
            if (!Float.isFinite(number)) {
                throw new IOException(what + " has a value that is no number");
            }
            numbers[i - from] = number;
        }
        return numbers;
    }

    /** The way four corners face; a triangle gives one corner twice, which Newell's sum does not mind. */
    private static Point normal(float[] c) throws IOException {
        float x = 0f;
        float y = 0f;
        float z = 0f;
        for (int i = 0; i < 4; i++) {
            int a = i * 5;
            int b = (i + 1) % 4 * 5;
            x += (c[a + 1] - c[b + 1]) * (c[a + 2] + c[b + 2]);
            y += (c[a + 2] - c[b + 2]) * (c[a] + c[b]);
            z += (c[a] - c[b]) * (c[a + 1] + c[b + 1]);
        }
        float length = (float) Math.sqrt(x * x + y * y + z * z);
        if (!(length > 1e-6f)) {
            throw new IOException("a face with no area");
        }
        return new Point(x / length, y / length, z / length);
    }
}
