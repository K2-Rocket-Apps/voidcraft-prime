package dev.voidcraft.adapter.fabric.client.personal;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

/** ADR-0149: the phaser mesh format is read exactly, and a damaged file is refused whole rather than half-drawn. */
class PhaserMeshTest {

    /** One level: a single triangle spanning the box, lit, then the same triangle emissive. */
    private static byte[] oneTriangle(int levels, boolean emissive) {
        ByteBuffer b = ByteBuffer.allocate(512).order(ByteOrder.LITTLE_ENDIAN);
        b.put("VMSH".getBytes()).putShort((short) 1).putShort((short) levels);
        for (int l = 0; l < levels; l++) {
            b.putFloat(0.0f).putFloat(0.25f).putFloat(-0.5f).putFloat(1.0f).putFloat(0.75f).putFloat(1.5f);
            b.putInt(3).putInt(emissive ? 0 : 1).putInt(emissive ? 1 : 0);
            int[][] corners = {{0, 0, 0}, {65535, 0, 0}, {0, 65535, 65535}};
            for (int[] c : corners) {
                b.putShort((short) c[0]).putShort((short) c[1]).putShort((short) c[2]);
                b.put((byte) 0).put((byte) 127).put((byte) -127);
                b.putShort((short) 65535).putShort((short) 0);
            }
            b.putShort((short) 0).putShort((short) 1).putShort((short) 2);
        }
        return Arrays.copyOf(b.array(), b.position());
    }

    @Test
    void projectorIncludesEveryArticulatedPartAtThreeDistances() throws IOException {
        int triangles = 0;
        for (String part : new String[]{"chassis", "jaw0", "jaw1", "jaw2", "lens", "rotor"}) {
            try (var in = getClass().getResourceAsStream("/assets/aegis/" + part + ".vmesh")) {
                var mesh = PhaserMesh.read(java.util.Objects.requireNonNull(in, part).readAllBytes());
                assertTrue(mesh.full().triangles() > mesh.reduced().triangles());
                assertTrue(mesh.reduced().triangles() > mesh.distant().triangles());
                assertTrue(mesh.distant().litTriangles() > 0);
                triangles += mesh.distant().triangles();
            }
        }
        assertTrue(triangles > 0 && triangles < 800);
        var prior = PhaserMesh.read(oneTriangle(2, false));
        assertEquals(prior.reduced(), prior.distant());
    }

    @Test
    void readsPositionsNormalsUvsAndTheLitAndEmissiveSplit() throws IOException {
        PhaserMesh mesh = PhaserMesh.read(oneTriangle(2, false));
        PhaserMesh.Level level = mesh.full();
        assertEquals(1, level.litTriangles());
        assertEquals(0, level.emissiveTriangles());
        assertArrayEquals(new float[] {0.0f, 0.25f, -0.5f, 1.0f, 0.25f, -0.5f, 0.0f, 0.75f, 1.5f},
                level.positions(), 1e-6f);
        assertEquals(1.0f, level.normals()[1], 1e-6f);
        assertEquals(-1.0f, level.normals()[2], 1e-6f);
        assertEquals(1.0f, level.uvs()[0], 1e-6f);
        assertArrayEquals(new int[] {0, 1, 2}, level.indices());
        assertEquals(1, PhaserMesh.read(oneTriangle(1, true)).reduced().emissiveTriangles(),
                "a one-level file serves both levels");
    }

    @Test
    void refusesAWrongMagicAVersionATruncationAndAStrayIndex() {
        byte[] good = oneTriangle(1, false);
        byte[] magic = good.clone();
        magic[0] = 'X';
        assertThrows(IOException.class, () -> PhaserMesh.read(magic));
        byte[] version = good.clone();
        version[4] = 2;
        assertThrows(IOException.class, () -> PhaserMesh.read(version));
        assertThrows(IOException.class, () -> PhaserMesh.read(Arrays.copyOf(good, good.length - 1)));
        byte[] trailing = Arrays.copyOf(good, good.length + 1);
        assertThrows(IOException.class, () -> PhaserMesh.read(trailing));
        byte[] stray = good.clone();
        stray[stray.length - 2] = 9;
        assertThrows(IOException.class, () -> PhaserMesh.read(stray));
    }

    @Test
    void refusesCountsThatWouldAllocateWithoutLimit() {
        byte[] huge = oneTriangle(1, false);
        ByteBuffer.wrap(huge).order(ByteOrder.LITTLE_ENDIAN).putInt(8 + 24, PhaserMesh.MAX_ELEMENTS + 1);
        assertThrows(IOException.class, () -> PhaserMesh.read(huge));
    }

    @Test
    void refitUsesIndependentMovingPartsWithBoundedGeometry() throws IOException {
        for (String name : new String[] {"phaser_pistol", "phaser_rifle"}) {
            int triangles = 0;
            for (String part : new String[] {"housing", "slide", "rotor", "vents"}) {
                String path = "/assets/voidcraft/models/mesh/" + name + "_" + part + ".vmesh";
                try (InputStream in = PhaserMeshTest.class.getResourceAsStream(path)) {
                    assertTrue(in != null, path);
                    var mesh = PhaserMesh.read(in.readAllBytes());
                    triangles += mesh.full().triangles();
                    assertTrue(mesh.full().emissiveTriangles() > 0);
                    assertTrue(mesh.reduced().triangles() < mesh.full().triangles());
                }
            }
            assertTrue(triangles < 12500, name + " refit triangles " + triangles);
        }
    }

    @Test
    void actuatorSettlesAndVentsFollowHeat() {
        var cold = PhaserActuation.sample(100, 0, 0, false, false);
        var fired = PhaserActuation.sample(1, 1, 0, false, false);
        var hot = PhaserActuation.sample(100, 0, .6, true, true);
        assertEquals(0, cold.slide(), 1e-6);
        assertEquals(0, cold.open(), 1e-6);
        assertTrue(fired.slide() > .25 && fired.flash() > .2);
        assertTrue(hot.open() > fired.open());
        assertEquals(0, hot.flash(), 1e-6);
    }

    @Test
    void theShippedMeshesAreWellFormedAndBothLevelsHaveGlowingParts() throws IOException {
        for (String name : new String[] {"phaser_pistol", "phaser_rifle"}) {
            String path = "/assets/voidcraft/models/mesh/" + name + ".vmesh";
            try (InputStream in = PhaserMeshTest.class.getResourceAsStream(path)) {
                assertTrue(in != null, path + " is on the classpath");
                PhaserMesh mesh = PhaserMesh.read(in.readAllBytes());
                assertTrue(mesh.full().triangles() > mesh.reduced().triangles(), name + " reduces");
                assertTrue(mesh.full().emissiveTriangles() > 0 && mesh.reduced().emissiveTriangles() > 0,
                        name + " keeps its lit parts at both levels");
                assertTrue(mesh.full().triangles() <= 32_000, name + " stays within its triangle budget: "
                        + mesh.full().triangles());
            }
        }
    }
}
