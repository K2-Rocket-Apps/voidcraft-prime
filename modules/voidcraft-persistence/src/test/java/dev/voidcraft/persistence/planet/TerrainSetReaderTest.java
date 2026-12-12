package dev.voidcraft.persistence.planet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.planet.terrain.FaceProjection;
import dev.voidcraft.domain.planet.terrain.HeightField;
import dev.voidcraft.model.planet.CubeFace;
import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The fixture under {@code planet-terrain/fixture} was written by {@code tools/planet-terrain}'s own
 * {@code build_faces} from a synthetic body whose height is {@code 100 * latitude + longitude / 4}, with a 30 degree
 * longitude offset. Reading it back through FaceProjection must give the same heights at every sample of every
 * face: that is the proof the Python tool and the server agree on face order, axes, orientation and longitude.
 */
class TerrainSetReaderTest {

    private static Path fixtures() throws URISyntaxException {
        return Path.of(TerrainSetReaderTest.class.getResource("/planet-terrain/fixture/terrain.properties").toURI())
                .getParent().getParent();
    }

    @Test
    void pythonAndJavaAgreeOnEverySampleOfEveryFace() throws Exception {
        TerrainSetReader.Result result = TerrainSetReader.open("fixture", List.of(fixtures()));
        assertTrue(result.field().isPresent(), result.detail());
        HeightField field = result.field().orElseThrow();
        int n = field.faceSamples();
        assertEquals(8, n);
        for (CubeFace face : CubeFace.values()) {
            for (int row = 0; row < n; row++) {
                for (int col = 0; col < n; col++) {
                    double s = (col + 0.5) / n * 2 - 1;
                    double t = (row + 0.5) / n * 2 - 1;
                    FaceProjection.LatLon ll = FaceProjection.latLon(face, s, t, 30.0);
                    long expected = Math.round(100 * ll.latitude() + ll.longitude() / 4);
                    assertEquals(expected, field.sample(face, col, row), 1,
                            face + " col " + col + " row " + row + " " + ll);
                }
            }
        }
    }

    @Test
    void indicesClampToTheFace() throws Exception {
        HeightField field = TerrainSetReader.open("fixture", List.of(fixtures())).field().orElseThrow();
        assertEquals(field.sample(CubeFace.POS_X, 0, 0), field.sample(CubeFace.POS_X, -5, -5));
        assertEquals(field.sample(CubeFace.POS_X, 7, 7), field.sample(CubeFace.POS_X, 99, 99));
    }

    @Test
    void aMissingSetSaysWhereItLooked(@TempDir Path empty) {
        TerrainSetReader.Result result = TerrainSetReader.open("mars", List.of(empty));
        assertTrue(result.field().isEmpty());
        assertTrue(result.detail().contains("no terrain set for mars"), result.detail());
    }

    @Test
    void aSetForAnotherBodyIsRefused(@TempDir Path root) throws Exception {
        copyFixture(root.resolve("mars"));
        TerrainSetReader.Result result = TerrainSetReader.open("mars", List.of(root));
        assertTrue(result.field().isEmpty());
        assertTrue(result.detail().contains("set is for fixture, not mars"), result.detail());
    }

    @Test
    void aTruncatedFaceIsRefused(@TempDir Path root) throws Exception {
        Path dir = root.resolve("fixture");
        copyFixture(dir);
        Path face = dir.resolve("heights").resolve("NEG_Z.bin");
        byte[] bytes = Files.readAllBytes(face);
        Files.write(face, java.util.Arrays.copyOf(bytes, bytes.length - 2));
        TerrainSetReader.Result result = TerrainSetReader.open("fixture", List.of(root));
        assertTrue(result.field().isEmpty());
        assertTrue(result.detail().contains("NEG_Z.bin must be exactly 128 bytes"), result.detail());
    }

    private static void copyFixture(Path target) throws IOException, URISyntaxException {
        Path source = fixtures().resolve("fixture");
        try (var walk = Files.walk(source)) {
            for (Path p : (Iterable<Path>) walk::iterator) {
                Path to = target.resolve(source.relativize(p).toString());
                if (Files.isDirectory(p)) {
                    Files.createDirectories(to);
                } else {
                    Files.copy(p, to);
                }
            }
        }
    }
}
