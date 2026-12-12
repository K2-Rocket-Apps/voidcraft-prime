package dev.voidcraft.adapter.vs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.voidcraft.model.planet.PlanetFrames.Motion;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;
import org.valkyrienskies.mod.common.command.arguments.RelativeValue;
import org.valkyrienskies.mod.common.command.arguments.RelativeVector3;

class VsTransferCommandTest {
    private static Motion target(Rotation rotation) {
        return new Motion(new ShipFrame(new DimensionKey("minecraft", "overworld"),
                new ModelPoint(29_000_001, 64, -29_000_003), new WorldPoint(29_999_000.125, 46464, -11.25),
                rotation, 1), new WorldVector(0.00000000001, -4.5, 12), new WorldVector(0.2, -0.01, 0.00001));
    }

    @Test
    void commandPreservesArbitraryOrientationThroughThePinnedEnginesEulerConversion() {
        var rotations = new java.util.ArrayList<Rotation>(java.util.List.of(
                Rotation.IDENTITY, Rotation.ofAxisAngle(1, 2, 3, 0.8),
                Rotation.ofAxisAngle(0, 1, 0, Math.PI / 2), Rotation.ofAxisAngle(0, 1, 0, -Math.PI / 2),
                Rotation.ofAxisAngle(1, 0, 0, Math.PI), Rotation.ofAxisAngle(0, 0, 1, Math.PI)));
        for (double pitch : new double[] {-Math.PI / 2, Math.PI / 2, Math.PI / 2 - 1e-8}) {
            Quaterniond q = new Quaterniond().rotateZYX(0.7, pitch, -0.4);
            rotations.add(Rotation.normalized(q.x, q.y, q.z, q.w));
        }
        var random = new java.util.Random(39);
        for (int i = 0; i < 100; i++) {
            rotations.add(Rotation.ofAxisAngle(random.nextDouble(), random.nextDouble(), random.nextDouble(),
                    random.nextDouble() * 2 * Math.PI));
        }
        for (Rotation rotation : rotations) {
            String command = VsTransferCommand.encode(700, target(rotation));
            Matcher vectors = Pattern.compile("\\(([^()]*)\\)").matcher(command);
            assertEquals(true, vectors.find());
            double[] angles = parse(vectors.group(1));
            var nativeAngles = new RelativeVector3(new RelativeValue(angles[0], false),
                    new RelativeValue(angles[1], false), new RelativeValue(angles[2], false));
            Quaterniond actual = nativeAngles.toEulerRotationFromMCEntity(17, 38);
            Quaterniond expected = new Quaterniond(rotation.x(), rotation.y(), rotation.z(), rotation.w());
            for (Vector3d axis : new Vector3d[] {new Vector3d(1, 0, 0), new Vector3d(0, 1, 0),
                    new Vector3d(0, 0, 1)}) {
                assertEquals(0, expected.transform(new Vector3d(axis)).distance(actual.transform(new Vector3d(axis))),
                        1e-12, "requested " + rotation + " via " + command + " on axis " + axis);
            }
        }
    }

    @Test
    void fixedDecimalArgumentsPreserveLargePositionAndSmallVelocitiesRegardlessOfLocale() {
        Locale before = Locale.getDefault();
        try {
            Locale.setDefault(Locale.GERMANY);
            String command = VsTransferCommand.encode(700, target(Rotation.IDENTITY));
            assertFalse(command.contains(","));
            assertFalse(command.contains("E"));
            String[] position = command.substring("vs teleport @v[id=700] ".length()).split(" ");
            assertEquals(29_999_000.125, Double.parseDouble(position[0]));
            assertEquals(46_464, Double.parseDouble(position[1]));
            assertEquals(-11.25, Double.parseDouble(position[2]));
            Matcher vectors = Pattern.compile("\\(([^()]*)\\)").matcher(command);
            vectors.find();
            vectors.find();
            assertEquals(0.00000000001, parse(vectors.group(1))[0], 1e-18);
            assertEquals(-4.5, parse(vectors.group(1))[1]);
            vectors.find();
            assertEquals(0.2, parse(vectors.group(1))[0]);
            assertEquals(0.00001, parse(vectors.group(1))[2]);
        } finally { Locale.setDefault(before); }
    }

    @Test
    void engineIdsCannotBeNegativeSelectors() {
        assertThrows(IllegalArgumentException.class, () -> VsTransferCommand.encode(-1, target(Rotation.IDENTITY)));
    }

    private static double[] parse(String triple) {
        return java.util.Arrays.stream(triple.split(" ")).mapToDouble(Double::parseDouble).toArray();
    }
}
