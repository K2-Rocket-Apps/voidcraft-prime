package dev.voidcraft.adapter.vs;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.ship.ShipSavedTransferPort.State;
import dev.voidcraft.model.planet.PlanetTransfer.Fault;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class VsSavedTransferTest {
    private static final String BODY = """
            {"id":39,"chunkClaimDimension":"minecraft:dimension:voidcraft:space",
             "velocity":{"x":3,"y":4,"z":12},"omega":{"x":0.1,"y":0.2,"z":0.3},
             "transform":{"shipPositionInWorldCoordinates":{"x":100,"y":200,"z":300},
              "shipPositionInShipCoordinates":{"x":20000000,"y":128,"z":-20000000},
              "shipCoordinatesToWorldCoordinatesRotation":{"x":0,"y":0,"z":0,"w":1},
              "shipCoordinatesToWorldCoordinatesScaling":{"x":1,"y":1,"z":1}},
             "shipAABB":{"minX":20000000,"minY":128,"minZ":-20000000,
                         "maxX":20000016,"maxY":129,"maxZ":-19999984}}
            """;

    @Test
    void readsTheActualPinnedEngineSaveFromTheSuccessfulNativeTransfer(@TempDir Path root) throws Exception {
        // The Overworld's data/vs_ship_data.dat written by the pinned engine at the end of the 2026-11-16 two-client
        // round trip (verification/issue-39-planets/runtime): engine ship 4, the 119-block two-deck hull, last
        // released back into voidcraft:space. Its plate's centre cell is (-28669952, 128, 12290047) in the shipyard.
        Path fixture = Path.of("verification/issue-39-planets/recovery/evidence/native-saved-format/vs_ship_data.dat");
        Path file = root.resolve("data/vs_ship_data.dat");
        Files.createDirectories(file.getParent());
        Files.copy(fixture, file);
        byte[] before = Files.readAllBytes(file);
        var reader = new VsSavedTransfer();
        var moved = reader.inspect(root, "vs-2.4.11/4");
        assertEquals(State.FOUND, moved.state(), moved.diagnostic());
        var saved = moved.ship().orElseThrow();
        assertEquals(new DimensionKey("voidcraft", "space"), saved.motion().frame().dimension());
        var plate = new dev.voidcraft.model.space.BlockCell(-28_669_952, 128, 12_290_047);
        assertTrue(saved.extent().contains(plate), "saved extent " + saved.extent() + " holds the plate");
        assertTrue(saved.extent().cellCount() >= 119 && saved.extent().cellCount() < 4 * 16 * 16 * 1024);
        assertEquals(State.ABSENT, reader.inspect(root, "vs-2.4.11/5").state());
        assertArrayEquals(before, Files.readAllBytes(file));
    }

    @Test
    void independentlyReadsNamedNativeIdentityWithoutOpeningOrRewritingTheWorld(@TempDir Path root) throws Exception {
        Path file = write(root, pipeline(BODY));
        byte[] before = Files.readAllBytes(file);
        var result = new VsSavedTransfer().inspect(root, "vs-2.4.11/39");
        assertEquals(State.FOUND, result.state());
        assertEquals(Fault.NONE, result.fault());
        assertTrue(result.fileFingerprint().matches("[a-f0-9]{64}"));
        var saved = result.ship().orElseThrow();
        assertEquals(new DimensionKey("voidcraft", "space"), saved.motion().frame().dimension());
        assertEquals(new ModelPoint(20_000_000, 128, -20_000_000), saved.motion().frame().modelAnchor());
        assertEquals(new WorldPoint(100, 200, 300), saved.motion().frame().worldAnchor());
        assertEquals(new WorldVector(3, 4, 12), saved.motion().linearVelocity());
        assertEquals(256, saved.extent().cellCount()); // Native AABB maximum is exclusive.
        assertEquals(20_000_015, saved.extent().max().x());
        assertArrayEquals(before, Files.readAllBytes(file));
        assertFalse(Files.exists(root.resolve("session.lock")));
    }

    @Test
    void absenceNeedsACompleteSupportedFileAndNeverMeansMissingOrUnreadable(@TempDir Path root) throws Exception {
        var reader = new VsSavedTransfer();
        assertEquals(State.UNKNOWN, reader.inspect(root, "vs-2.4.11/39").state());
        write(root, pipeline(BODY));
        assertEquals(State.ABSENT, reader.inspect(root, "vs-2.4.11/40").state());
        assertEquals(State.UNKNOWN, reader.inspect(root, "vs-2.4.12/39").state());
        Files.write(root.resolve("data/vs_ship_data.dat"), new byte[] {1, 2, 3});
        assertEquals(State.UNKNOWN, reader.inspect(root, "vs-2.4.11/39").state());
    }

    @Test
    void corruptOrAmbiguousNativeDataIsNeverAcceptedAsTheRequestedOwner(@TempDir Path root) throws Exception {
        for (String invalid : List.of(
                pipeline(BODY + "," + BODY),
                pipeline(BODY).replace(".VSPipelineDataV5", ".VSPipelineDataV6"),
                pipeline(BODY).replace("\"id\":39", "\"id\":39,\"id\":40"),
                pipeline(BODY).replace("\"id\":39", "\"id\":39.5"),
                pipeline(BODY).replace("\"maxY\":129", "\"maxY\":128"),
                pipeline(BODY).replace("\"w\":1", "\"w\":0"),
                pipeline(BODY).replace("\"shipCoordinatesToWorldCoordinatesScaling\":{\"x\":1",
                        "\"shipCoordinatesToWorldCoordinatesScaling\":{\"x\":2"),
                pipeline(BODY) + "{}")) {
            Path file = write(root, invalid);
            byte[] before = Files.readAllBytes(file);
            var result = new VsSavedTransfer().inspect(root, "vs-2.4.11/39");
            assertEquals(State.UNKNOWN, result.state(), invalid);
            assertTrue(result.ship().isEmpty());
            assertArrayEquals(before, Files.readAllBytes(file));
        }
    }

    @Test
    void malformedOtherRecordsCannotHideDuplicateIdentityOrTruncatedTail(@TempDir Path root) throws Exception {
        write(root, pipeline(BODY + ",{}"));
        assertEquals(State.UNKNOWN, new VsSavedTransfer().inspect(root, "vs-2.4.11/39").state());
        String truncated = pipeline(BODY);
        write(root, truncated.substring(0, truncated.length() - 1));
        assertEquals(State.UNKNOWN, new VsSavedTransfer().inspect(root, "vs-2.4.11/39").state());
    }

    @Test
    void nestedOrExpandedPayloadsAreBoundedBeforeNativeObjectsExist(@TempDir Path root) throws Exception {
        String deep = "[".repeat(80) + "0" + "]".repeat(80);
        write(root, pipeline(BODY).replace("\"ships\":", "\"unknown\":" + deep + ",\"ships\":"));
        assertEquals(State.UNKNOWN, new VsSavedTransfer().inspect(root, "vs-2.4.11/39").state());
        write(root, " ".repeat((1 << 23) + 1));
        assertEquals(State.UNKNOWN, new VsSavedTransfer().inspect(root, "vs-2.4.11/39").state());
    }

    private static String pipeline(String bodies) {
        return "{\"@c\":\".VSPipelineDataV5\",\"ships\":[" + bodies + "]}";
    }

    private static Path write(Path root, String pipeline) throws Exception {
        var data = new CompoundTag();
        data.putByteArray("vs_pipeline", pipeline.getBytes(StandardCharsets.UTF_8));
        var tag = new CompoundTag();
        tag.put("data", data);
        Path file = root.resolve("data/vs_ship_data.dat");
        Files.createDirectories(file.getParent());
        NbtIo.writeCompressed(tag, file.toFile());
        return file;
    }
}
