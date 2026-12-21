package dev.voidcraft.domain.collision;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class TerrainFractureTest {
    @Test
    void ridgeColumnReachesSnowInBothDirections() {
        // Flight 5 at 138.226 m/s. The first span ended on the voxel face.
        double end = .008506391352465014;
        double at = -2603.008506256507;
        double dz = (-2603 - at) / end;
        double measured = .0020890165880850966;
        double point = -2603.0000000491173;
        double normal = -.9997190863022887;
        assertEquals(end, TerrainFracture.toFace(point, at, dz, normal, -2603, measured), 1e-12);
        assertEquals(end, TerrainFracture.toFace(-point, -at, -dz, -normal, 2602, measured), 1e-12);
    }

    @Test
    void neverExtendAnInteriorContactToTheFarVoxelFace() {
        assertEquals(.2, TerrainFracture.toFace(4.5, 4.7, -1, 1, 4, .2));
        assertEquals(.2, TerrainFracture.toFace(5, 5.3, 0, 1, 4, .2));
        assertEquals(.2, TerrainFracture.toFace(5, 5.3, 1, 1, 4, .2));
        assertEquals(.1, TerrainFracture.toFace(5, 5.1, -1, 1, 4, .2), 1e-12);
    }
}
