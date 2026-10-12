package dev.voidcraft.adapter.fabric.client.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

class StaticMeshDataTest {

    private static final String CUBE = """
            {
              "textures": {"t0": "voidcraft:block/machinery", "particle": "#t0"},
              "voidcraft_mesh_v1": {
                "vertices": [[0,0,0],[16,0,0],[16,16,0],[0,16,0],
                             [0,0,16],[16,0,16],[16,16,16],[0,16,16]],
                "faces": [
                  {"vertices":[0,3,2,1],"uv":[[0,0],[0,16],[16,16],[16,0]],"texture":"#t0","cullface":"north"},
                  {"vertices":[4,5,6,7],"uv":[[0,0],[16,0],[16,16],[0,16]],"texture":"#t0","cullface":"south"},
                  {"vertices":[0,4,7,3],"uv":[[0,0],[0,16],[16,16],[16,0]],"texture":"#t0","cullface":"west"},
                  {"vertices":[1,2,6,5],"uv":[[0,0],[16,0],[16,16],[0,16]],"texture":"#t0","cullface":"east"},
                  {"vertices":[0,1,5,4],"uv":[[0,0],[16,0],[16,16],[0,16]],"texture":"#t0","cullface":"down"},
                  {"vertices":[3,7,6,2],"uv":[[0,0],[0,16],[16,16],[16,0]],"texture":"#t0","cullface":"up"}
                ]
              }
            }
            """;

    @Test
    void parsesCubeAndResolvesBoundedTextureAliases() {
        var parsed = StaticMeshData.parse(JsonParser.parseString(CUBE).getAsJsonObject());

        assertEquals(8, parsed.vertices().size());
        assertEquals(6, parsed.faces().size());
        assertEquals("voidcraft:block/machinery", parsed.particle());
        assertEquals("voidcraft:block/machinery", parsed.faces().get(0).texture());
        assertEquals("north", parsed.faces().get(0).cullface());
        assertEquals(new StaticMeshData.Vertex(16, 16, 16), parsed.vertices().get(6));
        assertEquals(new StaticMeshData.Uv(16, 0), parsed.faces().get(1).uv().get(1));
    }

    @Test
    void rejectsMeshWithoutParticleTexture() {
        var root = JsonParser.parseString(CUBE).getAsJsonObject();
        root.getAsJsonObject("textures").remove("particle");

        assertThrows(IllegalArgumentException.class, () -> StaticMeshData.parse(root));
    }

    @Test
    void acceptsExactGridTinyQuadWithTinyNonzeroUvs() {
        String tiny = """
                {
                  "textures": {"t0":"voidcraft:block/machinery", "particle":"#t0"},
                  "voidcraft_mesh_v1": {
                    "vertices": [[0,0,0],[0,0.0009765625,0],
                                 [0.0009765625,0.0009765625,0],[0.0009765625,0,0]],
                    "faces": [{"vertices":[0,1,2,3],
                      "uv":[[0,0],[0,0.00000001],[0.00000001,0.00000001],[0.00000001,0]],
                      "texture":"#t0", "cullface":"north"}]
                  }
                }
                """;

        var parsed = StaticMeshData.parse(JsonParser.parseString(tiny).getAsJsonObject());

        assertEquals(4, parsed.vertices().size());
        assertEquals(1, parsed.faces().size());
    }

    @Test
    void acceptsExactGridTinyTriangle() {
        String tiny = """
                {
                  "textures": {"t0":"voidcraft:block/machinery", "particle":"#t0"},
                  "voidcraft_mesh_v1": {
                    "vertices": [[0,0,0],[0.0009765625,0,0],[0,0.0009765625,0]],
                    "faces": [{"vertices":[0,1,2], "uv":[[0,0],[0.00000001,0],[0,0.00000001]],
                      "texture":"#t0"}]
                  }
                }
                """;

        var parsed = StaticMeshData.parse(JsonParser.parseString(tiny).getAsJsonObject());

        assertEquals(3, parsed.vertices().size());
        assertEquals(3, parsed.faces().get(0).vertices().size());
    }

    @Test
    void rejectsMinimallyNonPlanarGridFaceAndTinyWrongCullNormal() {
        String nonplanar = """
                {
                  "textures": {"t0":"voidcraft:block/machinery", "particle":"#t0"},
                  "voidcraft_mesh_v1": {
                    "vertices": [[0,0,0],[0,0.0009765625,0],
                                 [0.0009765625,0.0009765625,0],
                                 [0.0009765625,0,0.0009765625]],
                    "faces": [{"vertices":[0,1,2,3],
                      "uv":[[0,0],[0,16],[16,16],[16,0]], "texture":"#t0"}]
                  }
                }
                """;
        assertThrows(IllegalArgumentException.class,
                () -> StaticMeshData.parse(JsonParser.parseString(nonplanar).getAsJsonObject()));

        String wrongCull = """
                {
                  "textures": {"t0":"voidcraft:block/machinery", "particle":"#t0"},
                  "voidcraft_mesh_v1": {
                    "vertices": [[0,0,0],[0,0.0009765625,0],
                                 [0.0009765625,0.0009765625,0],[0.0009765625,0,0]],
                    "faces": [{"vertices":[0,1,2,3], "uv":[[0,0],[0,16],[16,16],[16,0]],
                      "texture":"#t0", "cullface":"south"}]
                  }
                }
                """;
        assertThrows(IllegalArgumentException.class,
                () -> StaticMeshData.parse(JsonParser.parseString(wrongCull).getAsJsonObject()));
    }

    @Test
    void rejectsNonFiniteAndOffGridCoordinates() {
        assertInvalid(CUBE.replace("[16,16,16]", "[NaN,16,16]"));
        assertInvalid(CUBE.replace("[16,16,16]", "[16.0001,16,16]"));
        assertInvalid(CUBE.replace("[0,0,0]", "[0.0009765625000000002,0,0]"));
    }

    @Test
    void rejectsExcessiveVerticesAndFaces() {
        var manyVertices = JsonParser.parseString(CUBE).getAsJsonObject();
        var vertexArray = manyVertices.getAsJsonObject("voidcraft_mesh_v1").getAsJsonArray("vertices");
        vertexArray.remove(0);
        for (int i = 0; i < 449; i++) {
            vertexArray.add(JsonParser.parseString("[0,0,0]"));
        }
        assertInvalid(manyVertices.toString());

        var root = JsonParser.parseString(CUBE).getAsJsonObject();
        var mesh = root.getAsJsonObject("voidcraft_mesh_v1");
        for (int i = 0; i < 107; i++) {
            mesh.getAsJsonArray("faces").add(mesh.getAsJsonArray("faces").get(0).deepCopy());
        }
        assertInvalid(root.toString());
    }

    @Test
    void rejectsInvalidIndicesAndRepeatedFaceVertices() {
        assertInvalid(CUBE.replace("[0,3,2,1]", "[0,3,2,99]"));
        assertInvalid(CUBE.replace("[0,3,2,1]", "[0,3,2,0]"));
    }

    @Test
    void rejectsBadUvCountRangeAndZeroArea() {
        assertInvalid(CUBE.replace("[16,16],[16,0]", "[16,16]"));
        assertInvalid(CUBE.replace("[16,16],[16,0]", "[17,16],[16,0]"));
        assertInvalid(CUBE.replace("[0,0],[0,16],[16,16],[16,0]", "[0,0],[4,4],[8,8],[12,12]"));
    }

    @Test
    void rejectsMissingAndCyclicTextureAliases() {
        assertInvalid(CUBE.replace("\"t0\": \"voidcraft:block/machinery\"", "\"t0\": \"#missing\""));
        assertInvalid(CUBE.replace("\"t0\": \"voidcraft:block/machinery\"", "\"t0\": \"#particle\"")
                .replace("\"particle\": \"#t0\"", "\"particle\": \"#t0\""));
    }

    @Test
    void rejectsInvalidCullfaceBoundaryAndWinding() {
        assertInvalid(CUBE.replace("\"cullface\":\"north\"", "\"cullface\":\"northeast\""));
        assertInvalid(CUBE.replace("\"cullface\":\"north\"", "\"cullface\":\"south\""));
        assertInvalid(CUBE.replace("[0,3,2,1]", "[0,1,2,3]"));
    }

    @Test
    void rejectsCollinearAndNonPlanarFaces() {
        String collinear = CUBE.replace(
                "[16,16,16],[0,16,16]],",
                "[16,16,16],[0,16,16],[8,0,0]],")
                .replace("[0,3,2,1]", "[0,1,8]")
                .replace("[0,0],[0,16],[16,16],[16,0]", "[0,0],[16,0],[8,16]");
        assertInvalid(collinear);

        var nonplanar = JsonParser.parseString(CUBE).getAsJsonObject();
        var firstFace = nonplanar.getAsJsonObject("voidcraft_mesh_v1")
                .getAsJsonArray("faces").get(0).getAsJsonObject();
        firstFace.add("vertices", JsonParser.parseString("[0,3,2,5]").getAsJsonArray());
        firstFace.remove("cullface");
        assertInvalid(nonplanar.toString());
    }

    @Test
    void rejectsTextureAliasChainsLongerThanTheBound() {
        var root = JsonParser.parseString(CUBE).getAsJsonObject();
        var textures = root.getAsJsonObject("textures");
        textures.addProperty("t0", "#t1");
        for (int i = 1; i < 9; i++) {
            textures.addProperty("t" + i, "#t" + (i + 1));
        }
        textures.addProperty("t9", "voidcraft:block/machinery");
        assertInvalid(root.toString());
    }

    @Test
    void acceptsTextureAliasChainAtTheBound() {
        var root = JsonParser.parseString(CUBE).getAsJsonObject();
        var textures = root.getAsJsonObject("textures");
        for (int i = 0; i < 7; i++) {
            textures.addProperty("t" + i, "#t" + (i + 1));
        }
        textures.addProperty("t7", "voidcraft:block/machinery");

        var parsed = StaticMeshData.parse(root);

        assertEquals("voidcraft:block/machinery", parsed.faces().get(0).texture());
        assertEquals("voidcraft:block/machinery", parsed.particle());
    }

    @Test
    void rejectsUnsupportedMeshAndFaceFields() {
        assertInvalid(CUBE.replace("\"vertices\": [[", "\"elements\": [], \"vertices\": [["));
        assertInvalid(CUBE.replace("\"texture\":\"#t0\"", "\"texture\":\"#t0\",\"rotation\":0"));
    }

    @Test
    void copiesInputAndOutputLists() {
        var source = JsonParser.parseString(CUBE).getAsJsonObject();
        var parsed = StaticMeshData.parse(source);
        source.getAsJsonObject("voidcraft_mesh_v1").getAsJsonArray("vertices").remove(0);
        assertEquals(8, parsed.vertices().size());

        assertThrows(UnsupportedOperationException.class,
                () -> parsed.vertices().add(new StaticMeshData.Vertex(1, 1, 1)));
        assertThrows(UnsupportedOperationException.class,
                () -> parsed.faces().get(0).vertices().add(4));
        assertThrows(UnsupportedOperationException.class,
                () -> parsed.faces().get(0).uv().add(new StaticMeshData.Uv(1, 1)));
    }

    @Test
    void refusesOffGridCoordinateLiteralsBeforeDoubleRoundingOrUnderflow() {
        assertInvalid(CUBE.replace("[16,0,0]", "[16.0000000000000000001,0,0]"));
        assertInvalid(CUBE.replace("[0,0,0]", "[1e-400,0,0]"));
    }

    @Test
    void refusesNonIntegerIndexLiteralBeforeDoubleRounding() {
        assertInvalid(CUBE.replace("[0,3,2,1]", "[0,3,2,1.0000000000000000001]"));
    }

    @Test
    void refusesUvLiteralsOutsideExactBoundsBeforeDoubleRoundingOrUnderflow() {
        assertInvalid(CUBE.replace("[0,16]", "[0,16.0000000000000000001]"));
        assertInvalid(CUBE.replace("[0,0],[0,16]", "[-1e-400,0],[0,16]"));
    }

    private static void assertInvalid(String json) {
        assertThrows(IllegalArgumentException.class,
                () -> StaticMeshData.parse(JsonParser.parseString(json).getAsJsonObject()));
    }
}
