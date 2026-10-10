package dev.voidcraft.bootstrap.space;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.bootstrap.scenario.Blueprint;
import dev.voidcraft.bootstrap.scenario.EndeavourHull;
import dev.voidcraft.bootstrap.scenario.EscapePodHull;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.celestial.SkyAppearance;
import dev.voidcraft.model.content.ContentContents;
import dev.voidcraft.model.content.VesselDeclaration;
import dev.voidcraft.model.content.VesselSpawn;
import dev.voidcraft.model.content.VesselTemplate;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class VesselTemplateFilesTest {

    private static final CelestialKey KEY = new CelestialKey("exp", "t");
    private static final int MAX = 25_000;

    private static final String GOOD = "{\"schema\":1,\"id\":\"exp:t\","
            + "\"palette\":{\"a\":{\"block\":\"minecraft:stone\"}},"
            + "\"ops\":[{\"op\":\"set\",\"at\":[0,1,0],\"with\":\"a\"}]}";

    private static VesselTemplate parse(String text) throws VesselTemplateFiles.TemplateRefusal {
        return VesselTemplateFiles.parse(text, KEY, MAX);
    }

    private static String refusal(String text) {
        return assertThrows(VesselTemplateFiles.TemplateRefusal.class, () -> parse(text)).getMessage();
    }

    @Nested
    @DisplayName("the worked example")
    class WorkedExample {

        @Test
        @DisplayName("survey_skiff loads from the jar: 299 blocks, the pinned fingerprint, its bounds and its consoles")
        void surveySkiff(@TempDir Path empty) throws Exception {
            CelestialKey skiff = new CelestialKey("voidcraft", "survey_skiff");
            VesselTemplate template = VesselTemplateFiles.readOne(skiff, empty, MAX);
            assertEquals(299, template.blockCount());
            assertEquals(0x1ab308639c5b9cd1L, template.fingerprint());
            assertEquals(new BlockCell(-3, 0, -7), template.bounds().min());
            assertEquals(new BlockCell(3, 5, 6), template.bounds().max());
            assertEquals(1, count(template, "helm_console"));
            assertEquals(1, count(template, "main_engine"));
            assertEquals(2, count(template, "pressure_door"));
            assertTrue(template.plateRemovals().isEmpty());
        }

        private long count(VesselTemplate template, String path) {
            return template.blocks().stream().filter(b -> b.type().equals(new BlockTypeId("voidcraft", path))).count();
        }
    }

    @Nested
    @DisplayName("real hulls survive the format")
    class RoundTrip {

        /** One {@code set} per block: not how an operator writes one, and the simplest thing that must round trip. */
        private String encode(Blueprint blueprint) {
            StringBuilder palette = new StringBuilder();
            List<String> names = new ArrayList<>();
            List<String> ops = new ArrayList<>();
            for (Map.Entry<BlockCell, Blueprint.Placement> entry : blueprint.blocks().entrySet()) {
                String id = entry.getValue().type() + "#" + entry.getValue().facing().map(Enum::name).orElse("");
                int slot = names.indexOf(id);
                if (slot < 0) {
                    slot = names.size();
                    names.add(id);
                    if (palette.length() > 0) {
                        palette.append(',');
                    }
                    palette.append("\"p").append(slot).append("\":{\"block\":\"").append(entry.getValue().type())
                            .append('"');
                    entry.getValue().facing().ifPresent(f -> palette.append(",\"facing\":\"")
                            .append(f.name().toLowerCase(java.util.Locale.ROOT)).append('"'));
                    palette.append('}');
                }
                BlockCell c = entry.getKey();
                ops.add("{\"op\":\"set\",\"at\":[" + c.x() + "," + c.y() + "," + c.z() + "],\"with\":\"p" + slot
                        + "\"}");
            }
            return "{\"schema\":1,\"id\":\"exp:t\",\"palette\":{" + palette + "},\"ops\":[" + String.join(",", ops)
                    + "]}";
        }

        private VesselTemplate direct(Blueprint blueprint) {
            List<VesselTemplate.Block> blocks = new ArrayList<>();
            for (Map.Entry<BlockCell, Blueprint.Placement> entry : blueprint.blocks().entrySet()) {
                blocks.add(new VesselTemplate.Block(entry.getKey(), entry.getValue().type(),
                        entry.getValue().facing()));
            }
            return new VesselTemplate(KEY, "", blocks, List.of());
        }

        @Test
        @DisplayName("the escape pod and the drone read back to the template built straight from the blueprint")
        void hulls() throws Exception {
            for (Blueprint blueprint : List.of(EscapePodHull.blueprint(), EndeavourHull.targetDrone())) {
                assertTrue(blueprint.size() <= VesselTemplateFiles.MAX_OPS, "one set a block: " + blueprint.size());
                VesselTemplate back = parse(encode(blueprint));
                assertEquals(direct(blueprint), back);
                assertEquals(direct(blueprint).fingerprint(), back.fingerprint());
            }
        }
    }

    @Nested
    @DisplayName("what a template may not be")
    class Refusals {

        @Test
        @DisplayName("each refusal is one line that names the reason")
        void named() {
            assertEquals("unknown key \"extra\"", refusal(GOOD.replace("\"schema\":1", "\"schema\":1,\"extra\":2")));
            assertEquals("schema must be 1, got 2", refusal(GOOD.replace("\"schema\":1", "\"schema\":2")));
            assertEquals("id exp:other is not the key it is filed under, exp:t",
                    refusal(GOOD.replace("exp:t", "exp:other")));
            assertEquals("op 0 uses palette entry \"b\", which is not declared",
                    refusal(GOOD.replace("\"with\":\"a\"", "\"with\":\"b\"")));
            assertEquals("palette entry \"z\" is declared and never used",
                    refusal(GOOD.replace("\"palette\":{", "\"palette\":{\"z\":{\"block\":\"minecraft:dirt\"},")));
            assertEquals("op 0 has a cell (65, 1, 0) outside x and z within 64 and y -32..127 of the plate centre",
                    refusal(GOOD.replace("[0,1,0]", "[65,1,0]")));
            assertEquals("op 0 has a cell (-9223372036854775808, 1, 0) outside x and z within 64 and y -32..127 of "
                    + "the plate centre", refusal(GOOD.replace("[0,1,0]", "[-9223372036854775808,1,0]")),
                    "the smallest long is outside the bounds, as Math.abs of it (still negative) would not say");
            assertEquals("not acceptable JSON: a number must be an integer with no fraction or exponent: 0.5",
                    refusal(GOOD.replace("[0,1,0]", "[0.5,1,0]")));
            assertEquals("palette \"a\" is air; use a remove operation to empty a cell",
                    refusal(GOOD.replace("minecraft:stone", "minecraft:air")));
            assertEquals("palette \"a\" has facing sideways; expected north, south, east, west, up or down",
                    refusal(GOOD.replace("minecraft:stone\"", "minecraft:stone\",\"facing\":\"sideways\"")));
            assertEquals("ops must be an array of 1 to 4096 operations",
                    refusal(GOOD.replaceAll("\"ops\":\\[.*\\]", "\"ops\":[]")));
            assertEquals("not acceptable JSON: the key \"schema\" appears twice in one object",
                    refusal(GOOD.replace("\"schema\":1", "\"schema\":1,\"schema\":1")));
            assertEquals("op 0 is \"paint\"; expected set, fill or remove",
                    refusal(GOOD.replace("\"set\"", "\"paint\"")));
            assertEquals("op 0 covers 2130048 cells; one operation may cover at most 25000 and the operations "
                    + "together at most 100000",
                    refusal(GOOD.replace("{\"op\":\"set\",\"at\":[0,1,0]",
                            "{\"op\":\"fill\",\"from\":[-64,0,-64],\"to\":[64,127,64]")));
        }

        @Test
        @DisplayName("the minimal template is accepted")
        void minimal() throws Exception {
            assertEquals(1, parse(GOOD).blockCount());
        }

        @Test
        @DisplayName("a malformed shape is a refusal and never an exception: an op that is not an object, a palette "
                + "entry that is not, a with that is not a string")
        void shapes() {
            assertTrue(refusal(GOOD.replaceAll("\"ops\":\\[.*\\]", "\"ops\":[3]")).contains("op 0 must be an object"));
            assertTrue(refusal(GOOD.replace("{\"block\":\"minecraft:stone\"}", "7")).contains("must be an object"));
            assertTrue(refusal(GOOD.replace("\"with\":\"a\"", "\"with\":4")).contains("not declared"));
            assertTrue(refusal("[1]").contains("one JSON object"));
            assertTrue(refusal(GOOD.replace("\"block\":\"minecraft:stone\"", "\"block\":\"stone\""))
                    .contains("namespace:path"));
            assertTrue(refusal(GOOD.replace("\"id\":\"exp:t\"",
                    "\"id\":\"exp:t\",\"title\":\"" + "x".repeat(65) + "\"")).contains("title"));
        }

        @Test
        @DisplayName("a fill of millions of cells is refused before it is expanded, in no time")
        void hugeFillIsFast() {
            String huge = GOOD.replace("{\"op\":\"set\",\"at\":[0,1,0]",
                    "{\"op\":\"fill\",\"from\":[-64,-32,-64],\"to\":[64,127,64]");
            assertTimeoutPreemptively(Duration.ofSeconds(5), () -> refusal(huge));
        }

        @Test
        @DisplayName("many operations that each fit but together cost too much are refused by the sum")
        void sumOfVolumes() {
            StringBuilder ops = new StringBuilder();
            for (int i = 0; i < 6; i++) {
                if (i > 0) {
                    ops.append(',');
                }
                ops.append("{\"op\":\"fill\",\"from\":[-20,0,-20],\"to\":[20,9,20],\"with\":\"a\"}");
            }
            String text = GOOD.replaceAll("\"ops\":\\[.*\\]", "\"ops\":[" + ops + "]");
            assertTrue(refusal(text).contains("together at most 100000"), refusal(text));
        }

        @Test
        @DisplayName("a template that leaves no block, or more blocks than the cap, is refused")
        void blockCount() {
            String cleared = GOOD.replaceAll("\"ops\":\\[.*\\]", "\"ops\":[{\"op\":\"set\",\"at\":[0,1,0],"
                    + "\"with\":\"a\"},{\"op\":\"remove\",\"from\":[0,1,0],\"to\":[0,1,0]}]");
            assertEquals("the operations leave no block", refusal(cleared));
            String five = GOOD.replace("{\"op\":\"set\",\"at\":[0,1,0]",
                    "{\"op\":\"fill\",\"from\":[0,1,0],\"to\":[4,1,0]");
            assertThrows(VesselTemplateFiles.TemplateRefusal.class, () -> VesselTemplateFiles.parse(five, KEY, 4));
        }
    }

    @Nested
    @DisplayName("how operations combine")
    class Operations {

        @Test
        @DisplayName("a later operation replaces an earlier one, and a fill's corners may be given in either order")
        void laterWinsAndCornersSwap() throws Exception {
            String text = "{\"schema\":1,\"id\":\"exp:t\",\"palette\":{\"a\":{\"block\":\"minecraft:stone\"},"
                    + "\"b\":{\"block\":\"minecraft:dirt\"}},\"ops\":["
                    + "{\"op\":\"fill\",\"from\":[2,3,0],\"to\":[0,1,0],\"with\":\"a\"},"
                    + "{\"op\":\"set\",\"at\":[1,2,0],\"with\":\"b\"}]}";
            VesselTemplate template = parse(text);
            assertEquals(9, template.blockCount(), "3 x 3 x 1 cells");
            VesselTemplate.Block middle = template.blocks().stream()
                    .filter(b -> b.cell().equals(new BlockCell(1, 2, 0))).findFirst().orElseThrow();
            assertEquals(new BlockTypeId("minecraft", "dirt"), middle.type());
        }

        @Test
        @DisplayName("removing a plate cell is kept as a plate removal, and removing any other cell only undoes")
        void plateRemovals() throws Exception {
            String text = "{\"schema\":1,\"id\":\"exp:t\",\"palette\":{\"a\":{\"block\":\"minecraft:stone\"}},\"ops\":["
                    + "{\"op\":\"set\",\"at\":[0,1,0],\"with\":\"a\"},"
                    + "{\"op\":\"remove\",\"from\":[-1,0,-1],\"to\":[1,0,1]},"
                    + "{\"op\":\"remove\",\"from\":[0,5,0],\"to\":[3,5,3]},"
                    + "{\"op\":\"set\",\"at\":[0,0,0],\"with\":\"a\"}]}";
            VesselTemplate template = parse(text);
            assertEquals(8, template.plateRemovals().size(), "nine plate cells emptied, one set again");
            assertFalse(template.plateRemovals().contains(new BlockCell(0, 0, 0)));
            assertEquals(2, template.blockCount());
        }
    }

    @Nested
    @DisplayName("where a template is found")
    class Finding {

        private void write(Path directory, String key, String content) throws IOException {
            Path file = directory.resolve("vessels").resolve("exp").resolve(key + ".json");
            Files.createDirectories(file.getParent());
            Files.writeString(file, content, StandardCharsets.UTF_8);
        }

        @Test
        @DisplayName("the operator's file wins over the jar's, and a missing file falls to the jar")
        void precedence(@TempDir Path directory) throws Exception {
            CelestialKey skiff = new CelestialKey("voidcraft", "survey_skiff");
            Path override = directory.resolve("vessels").resolve("voidcraft").resolve("survey_skiff.json");
            Files.createDirectories(override.getParent());
            Files.writeString(override, GOOD.replace("exp:t", "voidcraft:survey_skiff"), StandardCharsets.UTF_8);
            assertEquals(1, VesselTemplateFiles.readOne(skiff, directory, MAX).blockCount(), "the operator's");
            Files.delete(override);
            assertEquals(299, VesselTemplateFiles.readOne(skiff, directory, MAX).blockCount(), "the jar's");
        }

        @Test
        @DisplayName("a key that could climb out of the template directory is refused before any file is opened")
        void traversal(@TempDir Path directory) throws Exception {
            Path inner = directory.resolve("inner").resolve("voidcraft");
            Files.createDirectories(inner);
            Files.writeString(directory.resolve("inner").resolve("escape.json"),
                    GOOD.replace("exp:t", "exp:../escape"), StandardCharsets.UTF_8);
            for (String path : List.of("../escape", "a//b", "A", "a.b", "/a", "a/", "a b", "")) {
                CelestialKey key;
                try {
                    key = new CelestialKey("exp", path);
                } catch (IllegalArgumentException cannotBeBuilt) {
                    continue;
                }
                VesselTemplateFiles.TemplateRefusal refused = assertThrows(VesselTemplateFiles.TemplateRefusal.class,
                        () -> VesselTemplateFiles.readOne(key, inner, MAX), path);
                assertTrue(refused.getMessage().contains("not one a template can be filed under"),
                        refused.getMessage());
            }
        }

        @Test
        @DisplayName("a file over 1 MiB, one that is not UTF-8, and one filed under another key are refused by name")
        void fileRefusals(@TempDir Path directory) throws Exception {
            write(directory, "big", "x".repeat(VesselTemplateFiles.MAX_FILE_BYTES + 1));
            assertTrue(assertThrows(VesselTemplateFiles.TemplateRefusal.class, () -> VesselTemplateFiles
                    .readOne(new CelestialKey("exp", "big"), directory, MAX)).getMessage().contains("over the limit"));
            Path binary = directory.resolve("vessels").resolve("exp").resolve("bin.json");
            Files.write(binary, new byte[] {(byte) 0xff, (byte) 0xfe, 0x7b});
            assertTrue(assertThrows(VesselTemplateFiles.TemplateRefusal.class, () -> VesselTemplateFiles
                    .readOne(new CelestialKey("exp", "bin"), directory, MAX)).getMessage().contains("UTF-8"));
            write(directory, "other", GOOD);
            assertTrue(assertThrows(VesselTemplateFiles.TemplateRefusal.class, () -> VesselTemplateFiles
                    .readOne(new CelestialKey("exp", "other"), directory, MAX)).getMessage()
                    .contains("is not the key it is filed under"));
            assertTrue(assertThrows(VesselTemplateFiles.TemplateRefusal.class, () -> VesselTemplateFiles
                    .readOne(new CelestialKey("exp", "nothing_here"), directory, MAX)).getMessage()
                    .contains("no file holds it"));
        }
    }

    @Nested
    @DisplayName("attaching templates to content")
    class Attaching {

        private ContentContents with(VesselDeclaration... vessels) {
            return new ContentContents(List.of(), List.of(), Map.of(), List.of(), List.of(), List.of(), List.of(),
                    dev.voidcraft.model.content.ContentTuning.none(),
                    dev.voidcraft.model.content.ContentLimits.standard(), List.of(vessels));
        }

        private VesselDeclaration spawning(String id, String template) {
            return new VesselDeclaration(new CelestialKey("pack", id),
                    SkyAppearance.defaultFor(dev.voidcraft.model.celestial.CelestialKind.PLANET),
                    Optional.of(new VesselSpawn(new CelestialKey("voidcraft", template), 1, 150_000, 128, 400,
                            BlockFacing.WEST)));
        }

        @Test
        @DisplayName("a declaration whose template cannot be read is dropped and named, and the rest apply")
        void dropsTheUnreadable(@TempDir Path directory) {
            VesselDeclaration good = spawning("good", "survey_skiff");
            VesselDeclaration bad = spawning("bad", "no_such_template");
            VesselDeclaration tracked = new VesselDeclaration(new CelestialKey("pack", "tracked"),
                    SkyAppearance.defaultFor(dev.voidcraft.model.celestial.CelestialKind.PLANET));
            VesselTemplateFiles.Attached attached = VesselTemplateFiles.attach(with(good, bad, tracked), directory);
            assertEquals(List.of(good, tracked), attached.contents().vessels());
            assertEquals(1, attached.dropped());
            assertEquals(1, attached.contents().templates().size());
            assertTrue(attached.errors().stream().anyMatch(e -> e.contains("pack:bad") && e.contains("was dropped")),
                    attached.errors().toString());
            assertTrue(attached.errors().stream().anyMatch(e -> e.contains("voidcraft:no_such_template")),
                    attached.errors().toString());
        }

        @Test
        @DisplayName("a template two vessels share is read once, and the content with no spawn reads nothing")
        void readsOnce(@TempDir Path directory) {
            VesselTemplateFiles.Attached attached = VesselTemplateFiles.attach(with(spawning("a", "survey_skiff"),
                    spawning("b", "survey_skiff")), directory);
            assertEquals(1, attached.contents().templates().size());
            assertEquals(0, attached.dropped());
            assertEquals(List.of(), VesselTemplateFiles.attach(ContentContents.empty(), directory).errors());
        }
    }
}
