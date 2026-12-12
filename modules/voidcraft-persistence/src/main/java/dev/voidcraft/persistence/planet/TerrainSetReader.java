package dev.voidcraft.persistence.planet;

import dev.voidcraft.domain.planet.terrain.HeightField;
import dev.voidcraft.model.planet.CubeFace;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.MappedByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;

/**
 * Reads a terrain set written by {@code tools/planet-terrain} (ADR-0176 D3): {@code terrain.properties}, six
 * {@code heights/<FACE>.bin} files of big-endian signed 16-bit metres and six {@code materials/<FACE>.bin} files of
 * one byte a sample, each {@code N x N}, rows along chart v and columns along chart u.
 *
 * <p>Faces are memory-mapped read-only, so a 4,096-sample set costs address space, not heap, and pages load as
 * chunks generate. A set that is missing, truncated or for another body is refused with a reason the caller logs;
 * the generator then falls back to {@link HeightField#FLAT} plus procedural detail.
 */
public final class TerrainSetReader {

    /** The format {@code planet_terrain.py} writes. */
    public static final int FORMAT = 1;

    private TerrainSetReader() {
    }

    /** A loaded set, or the reason none could be used. */
    public record Result(Optional<HeightField> field, String detail) { }

    /**
     * @param body the profile id the set must be for ("luna", "mars")
     * @param roots directories to look in, in order; the first with a terrain.properties wins
     * @return the field, or empty with the reason
     */
    public static Result open(String body, List<Path> roots) {
        for (Path root : roots) {
            Path dir = root.resolve(body);
            if (Files.isRegularFile(dir.resolve("terrain.properties"))) {
                try {
                    return new Result(Optional.of(read(body, dir)), "terrain set " + dir);
                } catch (IOException | IllegalArgumentException refused) {
                    return new Result(Optional.empty(), "terrain set " + dir + " refused: " + refused.getMessage());
                }
            }
        }
        return new Result(Optional.empty(), "no terrain set for " + body + " in " + roots
                + "; generating procedural terrain only (build one with tools/planet-terrain)");
    }

    static HeightField read(String body, Path dir) throws IOException {
        Properties props = new Properties();
        try (InputStream in = Files.newInputStream(dir.resolve("terrain.properties"))) {
            props.load(in);
        }
        if (!Integer.toString(FORMAT).equals(props.getProperty("format"))) {
            throw new IllegalArgumentException("format " + props.getProperty("format") + " is not " + FORMAT);
        }
        if (!body.equals(props.getProperty("body"))) {
            throw new IllegalArgumentException("set is for " + props.getProperty("body") + ", not " + body);
        }
        if (!"metre".equals(props.getProperty("height_unit"))) {
            throw new IllegalArgumentException("height unit must be metre");
        }
        int n = Integer.parseInt(props.getProperty("face_samples", "0"));
        if (n < 2 || n > 65_536) {
            throw new IllegalArgumentException("face_samples " + n + " is out of range");
        }
        Map<CubeFace, ByteBuffer> heights = new EnumMap<>(CubeFace.class);
        Map<CubeFace, ByteBuffer> materials = new EnumMap<>(CubeFace.class);
        for (CubeFace face : CubeFace.values()) {
            heights.put(face, map(dir.resolve("heights").resolve(face.name() + ".bin"), 2L * n * n)
                    .order(ByteOrder.BIG_ENDIAN));
            materials.put(face, map(dir.resolve("materials").resolve(face.name() + ".bin"), (long) n * n));
        }
        return new MappedField(n, heights, materials);
    }

    private static MappedByteBuffer map(Path file, long bytes) throws IOException {
        if (!Files.isRegularFile(file) || Files.size(file) != bytes) {
            throw new IllegalArgumentException(file.getFileName() + " must be exactly " + bytes + " bytes");
        }
        try (FileChannel channel = FileChannel.open(file, StandardOpenOption.READ)) {
            return channel.map(FileChannel.MapMode.READ_ONLY, 0, bytes);
        }
    }

    private record MappedField(int n, Map<CubeFace, ByteBuffer> heights, Map<CubeFace, ByteBuffer> materials)
            implements HeightField {

        @Override
        public int faceSamples() {
            return n;
        }

        @Override
        public int sample(CubeFace face, int column, int row) {
            int c = Math.max(0, Math.min(n - 1, column));
            int r = Math.max(0, Math.min(n - 1, row));
            try {
                return heights.get(face).getShort(2 * (r * n + c));
            } catch (IndexOutOfBoundsException impossible) {
                throw new UncheckedIOException(new IOException("terrain read out of range", impossible));
            }
        }

        @Override
        public int material(CubeFace face, int column, int row) {
            int c = Math.max(0, Math.min(n - 1, column));
            int r = Math.max(0, Math.min(n - 1, row));
            return materials.get(face).get(r * n + c) & 0xFF;
        }
    }
}
