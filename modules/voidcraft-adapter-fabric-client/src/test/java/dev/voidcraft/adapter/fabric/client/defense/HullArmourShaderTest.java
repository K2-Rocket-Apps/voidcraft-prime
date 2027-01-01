package dev.voidcraft.adapter.fabric.client.defense;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.voidcraft.adapter.fabric.client.defense.HullSkinShader.Part;
import dev.voidcraft.client.hullfield.HullSkin;
import dev.voidcraft.client.hullfield.HullSkinLook;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.joml.Vector3d;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The charged armour's shaders as packed: what they light is what the server counts reached. No GL. */
class HullArmourShaderTest {

    private static final Path SOURCES = Path.of("modules", "voidcraft-adapter-fabric-client", "src", "main", "java",
            "dev", "voidcraft", "adapter", "fabric", "client", "defense");
    private static final List<Part> OURS = List.of(Part.PLATE, Part.LIGHT, Part.SPARK);
    private static final Pattern UNIFORM = Pattern.compile("(?m)^uniform (\\w+) (\\w+);");
    private static final Pattern RAW = Pattern.compile("(?m)^uniform \\w+ (\\w+)(?:\\[(\\d+)\\])?;");
    private static final Map<String, Integer> COUNT = Map.of("float", 1, "vec2", 2, "vec3", 3, "mat4", 16);

    private static String read(String name) throws IOException {
        String path = "/assets/voidcraft/shaders/core/" + name;
        try (InputStream stream = HullArmourShaderTest.class.getResourceAsStream(path)) {
            assertNotNull(stream, path);
            // A checkout on Windows may end its lines otherwise.
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8).replace("\r", "");
        }
    }

    private static JsonObject json(Part part) throws IOException {
        return JsonParser.parseString(read(part.file + ".json")).getAsJsonObject();
    }

    private static String program(Part part) throws IOException {
        JsonObject json = json(part);
        return read(json.get("vertex").getAsString().replace("voidcraft:", "") + ".vsh")
                + read(json.get("fragment").getAsString().replace("voidcraft:", "") + ".fsh");
    }

    // ---- what is lit ----

    /** The lines of hull_armour.vsh that {@link #lit} copies, in their order and with nothing between them. */
    private static final String COPIED = """
            if (Fade > 0.0) {
            for (int e = 0; e < EmitterCount; e++) {
            float front = Fronts[e / 4][e % 4];
            if (front < 0.0) {
            continue;
            }
            vec3 delta = cell - Emitters[e].xyz;
            float squared = dot(delta, delta);
            float radius = Emitters[e].w;
            if (radius >= 0.0 && squared > radius * radius) {
            continue;
            }
            float distance = sqrt(squared);
            if (front < distance) {
            continue;
            }
            lit = 1;
            """;

    private static boolean lit(float x, float y, float z, float[][] emitters, float[] fronts) {
        for (int e = 0; e < emitters.length; e++) {
            float front = fronts[e];
            if (front < 0.0f) {
                continue;
            }
            float dx = x - emitters[e][0];
            float dy = y - emitters[e][1];
            float dz = z - emitters[e][2];
            float squared = dx * dx + dy * dy + dz * dz;
            float radius = emitters[e][3];
            if (radius >= 0.0f && squared > radius * radius) {
                continue;
            }
            float distance = (float) Math.sqrt(squared);
            if (front < distance) {
                continue;
            }
            return true;
        }
        return false;
    }

    @Test
    @DisplayName("the copy above is of the shader as it is, and nothing else there lights a face")
    void theCopyIsOfTheShader() throws IOException {
        String source = read("hull_armour.vsh").replaceAll("(?m)^\\s+", "");
        assertTrue(source.contains(COPIED), "hull_armour.vsh no longer decides what is lit in these lines");
        assertEquals(1, source.split("lit = 1;", -1).length - 1, "one place lights a face");
        assertTrue(source.contains("if (lit == 0 && marks == 0) {"), "a face with nothing on it is not drawn");
        assertTrue(source.contains("cell = Position;"));
        String look = read("hull_armour.fsh");
        int polarized = look.indexOf("    if (lit == 1) {");
        assertTrue(polarized > 0, "all of the idle look stands behind what the server lit");
        for (String idle : List.of("on = hold", "light += film", "light += holds", "light += going", "Near * Fade")) {
            assertTrue(look.indexOf(idle) > polarized, idle);
        }
    }

    @Test
    @DisplayName("the shader lights the faces HullSkinLook does, at every tick of the spread and the edge of a reach")
    void theSameFacesAsTheServer() {
        int sx = 9;
        int sy = 7;
        int sz = 60;
        boolean[] solid = new boolean[sx * sy * sz];
        Random random = new Random(7);
        for (int z = 1; z < sz - 1; z++) {
            for (int y = 1; y < sy - 1; y++) {
                for (int x = 1; x < sx - 1; x++) {
                    solid[x + sx * (y + sy * z)] = random.nextInt(5) > 0;
                }
            }
        }
        HullSkin skin = HullSkin.build(new HullSkin.Snapshot(28_672_000, 64, -12_000, sx, sy, sz, solid,
                new int[solid.length]), List.of());
        int ox = skin.originX();
        int oy = skin.originY();
        int oz = skin.originZ();
        HullSkin.Emitter[] emitters = {new HullSkin.Emitter(ox + 3, oy + 2, oz + 4, 16),
            new HullSkin.Emitter(ox + 4, oy + 3, oz + 40, HullSkin.UNLIMITED),
            new HullSkin.Emitter(ox + 2, oy + 2, oz + 25, 255)};
        float[][] told = new float[emitters.length][];
        for (int e = 0; e < told.length; e++) {
            told[e] = new float[] {emitters[e].x() - ox, emitters[e].y() - oy, emitters[e].z() - oz,
                emitters[e].radius() == HullSkin.UNLIMITED ? -1.0f : emitters[e].radius()};
        }
        int seenLit = 0;
        int seenDark = 0;
        for (int tick = 0; tick <= 100; tick++) {
            // The second starts late; the third is offline throughout.
            double[] fronts = {HullSkinLook.front(tick, 0, true, tick),
                tick < 30 ? -1.0 : HullSkinLook.front(tick, 30, true, tick - 30),
                HullSkinLook.front(tick, 0, false, tick)};
            float[] toldFronts = {(float) fronts[0], (float) fronts[1], (float) fronts[2]};
            HullSkinLook.Polarization frame = new HullSkinLook.Polarization(tick, emitters, fronts, new double[6],
                    new boolean[6], 1.0);
            for (int face = 0; face < skin.size(); face++) {
                boolean look = HullSkinLook.polarization(skin, face, frame) >= 0;
                boolean shader = lit(skin.x(face) - ox, skin.y(face) - oy, skin.z(face) - oz, told, toldFronts);
                assertEquals(look, shader, "tick " + tick + ", face " + face);
                seenLit += look ? 1 : 0;
                seenDark += look ? 0 : 1;
            }
        }
        assertTrue(seenLit > 1_000 && seenDark > 1_000, seenLit + " lit, " + seenDark + " dark");
    }

    @Test
    @DisplayName("a face's colour carries its direction in red and its neighbours in green, as the shader reads them")
    void whatTheColourCarries() {
        boolean[] solid = new boolean[27];
        // The middle cell, with a neighbour towards +x and one towards -z.
        solid[13] = true;
        solid[14] = true;
        solid[4] = true;
        HullSkin skin = HullSkin.build(new HullSkin.Snapshot(0, 0, 0, 3, 3, 3, solid, new int[27]), List.of());
        int seen = 0;
        for (int face = 0; face < skin.size(); face++) {
            int colour = HullSkinMesh.colour(skin, face);
            assertEquals(skin.direction(face), colour & 0xFF);
            assertEquals(0xFF, colour >>> 24);
            if (skin.x(face) == 1 && skin.y(face) == 1 && skin.z(face) == 1) {
                assertEquals(0b100001, colour >> 8 & 0xFF);
                seen++;
            }
        }
        assertEquals(4, seen);
    }

    @Test
    @DisplayName("the shaders count the six directions as HullSkin does, for a face and for its neighbours")
    void theSameOrderOfDirections() throws IOException {
        StringBuilder out = new StringBuilder();
        for (int[] d : HullSkin.DIRECTIONS) {
            out.append(out.isEmpty() ? "" : ", ").append("vec3(%d, %d, %d)".formatted(d[0], d[1], d[2]));
        }
        String order = "const vec3 OUT[6] = vec3[6](" + out + ");";
        String vertex = read("hull_armour.vsh").replaceAll("\\s+", " ");
        String fragment = read("hull_armour.fsh").replaceAll("\\s+", " ");
        assertTrue(vertex.contains(order), order);
        assertTrue(fragment.contains(order), order);
        // That is: +x, -x, +y, -y, +z, -z.
        assertTrue(fragment.contains("int way = next.x != 0.0 ? (next.x > 0.0 ? 0 : 1)"
                + " : next.y != 0.0 ? (next.y > 0.0 ? 2 : 3) : next.z > 0.0 ? 4 : 5;"));
        assertTrue(fragment.contains("bool hull = (beside >> way & 1) == 1;"));
    }

    @Test
    @DisplayName("with more hits than sparks are drawn for, the newest throw them, whichever ship they struck")
    void newestSparks() {
        List<HullArmour.Sparks> hits = new ArrayList<>();
        for (int i = 0; i < 32; i++) {
            hits.add(new HullArmour.Sparks(new Vector3d(), new Vector3d(0, 1, 0), (i * 7) % 32, 0.5, 0.0));
        }
        List<HullArmour.Sparks> drawn = HullArmour.newest(hits);
        assertEquals(HullArmour.MOST_SPARKS, drawn.size());
        for (int i = 0; i < drawn.size(); i++) {
            assertEquals(i, drawn.get(i).age());
        }
        assertEquals(2, HullArmour.newest(hits.subList(0, 2)).size());
    }

    // ---- the definitions ----

    @Test
    @DisplayName("the metal covers what is there and the light adds to it")
    void blends() throws IOException {
        for (Part part : OURS) {
            JsonObject blend = json(part).getAsJsonObject("blend");
            assertEquals("add", blend.get("func").getAsString(), part.file);
            assertEquals("1", blend.get("srcrgb").getAsString(), part.file);
            assertEquals(part == Part.PLATE ? "1-srcalpha" : "1", blend.get("dstrgb").getAsString(), part.file);
        }
        assertEquals(json(Part.PLATE).get("fragment"), json(Part.LIGHT).get("fragment"), "one program, two passes");
    }

    @Test
    @DisplayName("the definitions name every uniform their programs use and no other; ints and arrays are set by hand")
    void uniforms() throws IOException {
        for (Part part : OURS) {
            Map<String, Integer> used = new TreeMap<>();
            Matcher found = UNIFORM.matcher(program(part));
            while (found.find()) {
                if (!found.group(1).equals("int")) {
                    used.put(found.group(2), COUNT.getOrDefault(found.group(1), 0));
                }
            }
            Map<String, Integer> told = new TreeMap<>();
            for (JsonElement sampler : json(part).getAsJsonArray("samplers")) {
                told.put(sampler.getAsJsonObject().get("name").getAsString(), 0);
            }
            for (JsonElement uniform : json(part).getAsJsonArray("uniforms")) {
                JsonObject one = uniform.getAsJsonObject();
                told.put(one.get("name").getAsString(), one.get("count").getAsInt());
                assertEquals(one.get("count").getAsInt(), one.getAsJsonArray("values").size(), part.file + one);
            }
            assertEquals(told, used, part.file);
        }
    }

    @Test
    @DisplayName("every input is set by the painter, as floats: an int is another kind of uniform and never arrives")
    void everyInputIsSet() throws IOException {
        String painter = Files.readString(SOURCES.resolve("HullArmour.java"));
        String holder = Files.readString(SOURCES.resolve("HullSkinShader.java"));
        for (Part part : OURS) {
            Matcher found = RAW.matcher(program(part));
            while (found.find()) {
                String name = found.group(1);
                boolean set = painter.contains("safeGetUniform(\"" + name + "\").set(")
                        || painter.contains("setSampler(\"" + name + "\"")
                        || holder.contains("glGetUniformLocation(id, \"" + name + "\")")
                        // Minecraft's own mesh sets these for the sparks.
                        || part == Part.SPARK && (name.equals("ModelViewMat") || name.equals("ProjMat"));
                assertTrue(set, part.file + " " + name);
            }
        }
        Matcher call = Pattern.compile("safeGetUniform\\(\"(\\w+)\"\\)\\.set\\(([^;]*)\\);").matcher(painter);
        int calls = 0;
        while (call.find()) {
            calls++;
            String value = call.group(2);
            assertTrue(value.equals("pass") || value.equals("projection") || value.contains("(float)")
                    || value.contains("Matrix4f") || value.matches("(?s).*\\d\\.\\df.*") || value.contains("day()"),
                    call.group(1) + " is set to " + value);
        }
        assertTrue(calls > 15, calls + " uniforms set");
    }

    @Test
    @DisplayName("the arrays hold what the renderer sends, and a face has a bit for every hit of a batch")
    void arrays() throws IOException {
        Map<String, Integer> sizes = new TreeMap<>();
        Matcher found = RAW.matcher(program(Part.LIGHT));
        while (found.find()) {
            if (found.group(2) != null) {
                sizes.put(found.group(1), Integer.parseInt(found.group(2)));
            }
        }
        assertEquals(Map.of("Emitters", HullSkinShader.MAX_EMITTERS, "Fronts", HullSkinShader.MAX_EMITTERS / 4,
                "RippleA", HullSkinShader.MAX_RIPPLES, "RippleB", HullSkinShader.MAX_RIPPLES, "RippleC",
                HullSkinShader.MAX_RIPPLES, "Charge", 6, "Worn", 6, "Failing", 6), new TreeMap<>(sizes));
        assertEquals(Integer.SIZE, HullSkinShader.MAX_RIPPLES);
    }

    @Test
    @DisplayName("the plates are laid by the pattern the anchor keeps")
    void pattern() throws IOException {
        String look = read("hull_armour.fsh");
        assertTrue(look.contains("const vec2 STEP = vec2(6.0, 3.0);"));
        assertTrue(look.contains("float shift = mod(i, 2.0) * 1.5;"), "two columns make one turn of the pattern");
    }
}
