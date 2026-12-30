package dev.voidcraft.contract.terrain;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * Issue #1002's distant-terrain wire: a server that runs Voidcraft sends a client the surface of its world beyond the
 * client's render distance, a page at a time, so distant ground is drawn on a server as it is in singleplayer.
 *
 * <p>A page is {@link #PAGE_BLOCKS} blocks on a side, sampled every {@link #spacing} blocks at one of three levels
 * (16, 32 and 64 m), one more sample than cells a side so a page can be interpolated to its edge. A sample is the top
 * block's height, its {@link #materialOf material} and its biome (an index into the page's palette of biome ids, which
 * the client resolves from its own synced registry for the colours). A column the server has no surface for is
 * {@link #UNKNOWN}: never generated, and not generated for this. No seed and no generator settings are sent: only what
 * a player flying over the world could see.
 *
 * <p>Versioned and strict: every message starts with {@link #VERSION}, has a size ceiling, and has no trailing bytes.
 */
public final class TerrainPageWire {
    /** The version of every message. */
    public static final int VERSION = 1;
    /** Blocks on a side of a page. */
    public static final int PAGE_BLOCKS = 512;
    /**
     * The farthest page from the origin, either way: 2^20 pages of 512 blocks is 536,870,912 blocks, far past the
     * world's edge at 30,000,000 and far inside an int, so no page's edge overflows.
     */
    public static final int MAX_PAGE = 1 << 20;
    /** A material no column has: the server has no surface for it. */
    public static final int UNKNOWN = 255;
    /** The materials, in the order {@code TerrainLodMesh.Material} declares them. */
    public static final List<String> MATERIALS =
            List.of("GRASS", "OAK_FOREST", "SPRUCE_FOREST", "WATER", "SAND", "STONE", "SNOW", "TERRACOTTA");
    /** The most pages one request names. */
    public static final int MAX_REQUESTS = 32;
    /** The most biomes one page's palette names. */
    public static final int MAX_PALETTE = 64;
    /** The longest biome id. */
    public static final int MAX_ID_BYTES = 96;
    /** The most chunks one invalidation names. */
    public static final int MAX_CHUNKS = 128;
    /** The largest page message. */
    public static final int PAGE_BYTES = 1 + 4 + 4 + 1 + 1 + MAX_PALETTE * (1 + MAX_ID_BYTES) + 33 * 33 * 4;
    /** The largest request. */
    public static final int REQUEST_BYTES = 1 + 1 + MAX_REQUESTS * 9;
    /** The largest invalidation. */
    public static final int INVALIDATE_BYTES = 1 + 1 + MAX_CHUNKS * 8;
    /** A client's hello. */
    public static final int HELLO_BYTES = 1 + 2;
    /** The server's answer. */
    public static final int INFO_BYTES = 1 + 1 + 2 + 2 + 2 + 2;

    private TerrainPageWire() {
    }

    /** A malformed message: dropped, never acted on. */
    public static final class MalformedTerrainPayloadException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        public MalformedTerrainPayloadException(String message) {
            super(message);
        }
    }

    /** @return the spacing of a level's samples, blocks */
    public static int spacing(int level) {
        if (level < 0 || level > 2) {
            throw new IllegalArgumentException("level must be 0, 1 or 2");
        }
        return 16 << level;
    }

    /** @return samples on a side of a page at a level */
    public static int side(int level) {
        return PAGE_BLOCKS / spacing(level) + 1;
    }

    /**
     * The material a top block is drawn as; the same rule the singleplayer terrain uses.
     *
     * @param blockId the top block's id, such as {@code minecraft:grass_block}
     * @return its material's index in {@link #MATERIALS}
     */
    public static int materialOf(String blockId) {
        String block = blockId.toLowerCase(Locale.ROOT);
        if (block.equals("minecraft:water") || block.equals("minecraft:bubble_column")
                || block.endsWith(":kelp") || block.endsWith(":kelp_plant") || block.endsWith(":seagrass")) {
            return 3;
        }
        if (block.contains("spruce_leaves") || block.contains("pine_leaves")) {
            return 2;
        }
        if (block.endsWith("_leaves") || block.endsWith(":vine")) {
            return 1;
        }
        if (block.contains("snow") || block.endsWith("_ice") || block.endsWith(":ice")) {
            return 6;
        }
        if (block.contains("sand") && !block.contains("sandstone")) {
            return 4;
        }
        if (block.endsWith("terracotta") || block.endsWith("_planks") || block.endsWith(":dirt")
                || block.endsWith("_log") || block.endsWith(":mud")) {
            return 7;
        }
        if (block.endsWith(":grass_block") || block.endsWith(":moss_block") || block.endsWith(":podzol")
                || block.endsWith(":short_grass") || block.endsWith(":fern") || block.endsWith(":tall_grass")
                || block.endsWith(":grass") || block.endsWith(":air")) {
            return 0;
        }
        return 5;
    }

    // ------------------------------------------------------------------ hello and info

    /** @return the client's hello: the visual distance it wants, chunks; 0 is none */
    public static byte[] encodeHello(int radiusChunks) {
        if (radiusChunks < 0 || radiusChunks > 0xffff) {
            throw new IllegalArgumentException("radius out of range");
        }
        return write(out -> {
            out.writeByte(VERSION);
            out.writeShort(radiusChunks);
        });
    }

    /** @return the radius a hello asks for, chunks */
    public static int decodeHello(byte[] data) {
        return read(data, HELLO_BYTES, in -> {
            version(in);
            return in.readUnsignedShort();
        });
    }

    /** Why the server offers no distant terrain for the player's dimension. */
    public enum Refusal {
        /** It does. */
        NONE,
        /** The server operator turned it off. */
        OFF,
        /** This dimension has no ground to see from afar (space). */
        NO_GROUND,
        /** This dimension has a ceiling, so its top surface is the roof (the Nether). */
        CEILING
    }

    /**
     * The server's answer to a hello, for the player's dimension now.
     *
     * @param refusal why it is not offered, or {@link Refusal#NONE}
     * @param seaLevel the dimension's sea level
     * @param minY its lowest block
     * @param height its height in blocks
     * @param radiusChunks the radius it will answer to, chunks
     */
    public record Info(Refusal refusal, int seaLevel, int minY, int height, int radiusChunks) {

        public Info {
            Objects.requireNonNull(refusal, "refusal");
            if (height < 0 || height > 4096 || radiusChunks < 0 || radiusChunks > 0xffff) {
                throw new IllegalArgumentException("info out of range");
            }
        }
    }

    public static byte[] encodeInfo(Info info) {
        return write(out -> {
            out.writeByte(VERSION);
            out.writeByte(info.refusal().ordinal());
            out.writeShort(info.seaLevel());
            out.writeShort(info.minY());
            out.writeShort(info.height());
            out.writeShort(info.radiusChunks());
        });
    }

    public static Info decodeInfo(byte[] data) {
        return read(data, INFO_BYTES, in -> {
            version(in);
            int refusal = in.readUnsignedByte();
            if (refusal >= Refusal.values().length) {
                throw new IllegalArgumentException("unknown refusal");
            }
            return new Info(Refusal.values()[refusal], in.readShort(), in.readShort(), in.readUnsignedShort(),
                    in.readUnsignedShort());
        });
    }

    // ------------------------------------------------------------------ requests

    /**
     * One page.
     *
     * @param pageX the page's x, in pages ({@code floor(blockX / 512)})
     * @param pageZ the page's z, in pages
     * @param level 0 to 2
     */
    public record PageKey(int pageX, int pageZ, int level) {

        public PageKey {
            if (level < 0 || level > 2) {
                throw new IllegalArgumentException("level must be 0, 1 or 2");
            }
            if (Math.abs((long) pageX) > MAX_PAGE || Math.abs((long) pageZ) > MAX_PAGE) {
                throw new IllegalArgumentException("a page beyond " + MAX_PAGE + " either way");
            }
        }

        /** @return the page holding a block column at a level */
        public static PageKey containing(int blockX, int blockZ, int level) {
            return new PageKey(Math.floorDiv(blockX, PAGE_BLOCKS), Math.floorDiv(blockZ, PAGE_BLOCKS), level);
        }

        /** @return the block x of its west edge */
        public int minX() {
            return pageX * PAGE_BLOCKS;
        }

        /** @return the block z of its north edge */
        public int minZ() {
            return pageZ * PAGE_BLOCKS;
        }
    }

    public static byte[] encodeRequest(List<PageKey> pages) {
        if (pages.isEmpty() || pages.size() > MAX_REQUESTS) {
            throw new IllegalArgumentException("a request names 1 to " + MAX_REQUESTS + " pages");
        }
        return write(out -> {
            out.writeByte(VERSION);
            out.writeByte(pages.size());
            for (PageKey page : pages) {
                out.writeInt(page.pageX());
                out.writeInt(page.pageZ());
                out.writeByte(page.level());
            }
        });
    }

    public static List<PageKey> decodeRequest(byte[] data) {
        return read(data, REQUEST_BYTES, in -> {
            version(in);
            int count = in.readUnsignedByte();
            if (count < 1 || count > MAX_REQUESTS) {
                throw new IllegalArgumentException("request count out of range");
            }
            List<PageKey> pages = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                pages.add(new PageKey(in.readInt(), in.readInt(), in.readUnsignedByte()));
            }
            return List.copyOf(pages);
        });
    }

    // ------------------------------------------------------------------ pages

    /**
     * One page's samples.
     *
     * @param key which page
     * @param palette the biome ids its samples name
     * @param heights each sample's top-block height, row by row (z outer, x inner)
     * @param materials each sample's material, or {@link #UNKNOWN}
     * @param biomes each sample's biome, an index into {@code palette}
     */
    public record Page(PageKey key, List<String> palette, short[] heights, byte[] materials, byte[] biomes) {

        public Page {
            Objects.requireNonNull(key, "key");
            palette = List.copyOf(palette);
            int samples = side(key.level()) * side(key.level());
            if (palette.isEmpty() || palette.size() > MAX_PALETTE || heights.length != samples
                    || materials.length != samples || biomes.length != samples) {
                throw new IllegalArgumentException("page arrays do not match its level");
            }
            for (String id : palette) {
                if (id.isEmpty() || id.getBytes(StandardCharsets.UTF_8).length > MAX_ID_BYTES) {
                    throw new IllegalArgumentException("biome id out of range");
                }
            }
            for (int i = 0; i < samples; i++) {
                int material = materials[i] & 0xff;
                if ((material >= MATERIALS.size() && material != UNKNOWN) || (biomes[i] & 0xff) >= palette.size()) {
                    throw new IllegalArgumentException("sample " + i + " names no material or biome");
                }
            }
        }

        /** @return the sample index of a sample at a column and row of the page */
        public int index(int column, int row) {
            return row * side(key.level()) + column;
        }

        /** @return how many samples have no surface */
        public int unknown() {
            int count = 0;
            for (byte material : materials) {
                if ((material & 0xff) == UNKNOWN) {
                    count++;
                }
            }
            return count;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Page page && key.equals(page.key) && palette.equals(page.palette)
                    && Arrays.equals(heights, page.heights) && Arrays.equals(materials, page.materials)
                    && Arrays.equals(biomes, page.biomes);
        }

        @Override
        public int hashCode() {
            return Objects.hash(key, palette, Arrays.hashCode(heights));
        }
    }

    public static byte[] encodePage(Page page) {
        return write(out -> {
            out.writeByte(VERSION);
            out.writeInt(page.key().pageX());
            out.writeInt(page.key().pageZ());
            out.writeByte(page.key().level());
            out.writeByte(page.palette().size());
            for (String id : page.palette()) {
                byte[] bytes = id.getBytes(StandardCharsets.UTF_8);
                out.writeByte(bytes.length);
                out.write(bytes);
            }
            for (int i = 0; i < page.heights().length; i++) {
                out.writeShort(page.heights()[i]);
                out.writeByte(page.materials()[i]);
                out.writeByte(page.biomes()[i]);
            }
        });
    }

    public static Page decodePage(byte[] data) {
        return read(data, PAGE_BYTES, in -> {
            version(in);
            PageKey key = new PageKey(in.readInt(), in.readInt(), in.readUnsignedByte());
            int colours = in.readUnsignedByte();
            if (colours < 1 || colours > MAX_PALETTE) {
                throw new IllegalArgumentException("palette size out of range");
            }
            List<String> palette = new ArrayList<>(colours);
            for (int i = 0; i < colours; i++) {
                int length = in.readUnsignedByte();
                if (length < 1 || length > MAX_ID_BYTES) {
                    throw new IllegalArgumentException("biome id length out of range");
                }
                palette.add(new String(in.readNBytes(length), StandardCharsets.UTF_8));
            }
            int samples = side(key.level()) * side(key.level());
            short[] heights = new short[samples];
            byte[] materials = new byte[samples];
            byte[] biomes = new byte[samples];
            for (int i = 0; i < samples; i++) {
                heights[i] = in.readShort();
                materials[i] = in.readByte();
                biomes[i] = in.readByte();
            }
            return new Page(key, palette, heights, materials, biomes);
        });
    }

    // ------------------------------------------------------------------ invalidation

    /**
     * Chunk columns whose surface changed: pages holding them are stale.
     *
     * @param chunks pairs of chunk x and z
     */
    public static byte[] encodeInvalidate(List<int[]> chunks) {
        if (chunks.isEmpty() || chunks.size() > MAX_CHUNKS) {
            throw new IllegalArgumentException("an invalidation names 1 to " + MAX_CHUNKS + " chunks");
        }
        return write(out -> {
            out.writeByte(VERSION);
            out.writeByte(chunks.size());
            for (int[] chunk : chunks) {
                out.writeInt(chunk[0]);
                out.writeInt(chunk[1]);
            }
        });
    }

    /** @return the chunks named, as {@code {x, z}} pairs */
    public static List<int[]> decodeInvalidate(byte[] data) {
        return read(data, INVALIDATE_BYTES, in -> {
            version(in);
            int count = in.readUnsignedByte();
            if (count < 1 || count > MAX_CHUNKS) {
                throw new IllegalArgumentException("chunk count out of range");
            }
            List<int[]> chunks = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                chunks.add(new int[] {in.readInt(), in.readInt()});
            }
            return List.copyOf(chunks);
        });
    }

    // ------------------------------------------------------------------ plumbing

    private interface Writer {
        void write(DataOutputStream out) throws IOException;
    }

    private interface Reader<T> {
        T read(DataInputStream in) throws IOException;
    }

    private static void version(DataInputStream in) throws IOException {
        int version = in.readUnsignedByte();
        if (version != VERSION) {
            throw new IllegalArgumentException("unknown version " + version);
        }
    }

    private static byte[] write(Writer writer) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            writer.write(out);
        } catch (IOException impossible) {
            throw new IllegalStateException(impossible);
        }
        return bytes.toByteArray();
    }

    private static <T> T read(byte[] data, int ceiling, Reader<T> reader) {
        Objects.requireNonNull(data, "data");
        if (data.length > ceiling) {
            throw new MalformedTerrainPayloadException("message of " + data.length + " bytes exceeds " + ceiling);
        }
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
            T value = reader.read(in);
            if (in.available() != 0) {
                throw new MalformedTerrainPayloadException("trailing bytes");
            }
            return value;
        } catch (IOException | IllegalArgumentException failure) {
            throw new MalformedTerrainPayloadException(failure.getMessage());
        }
    }
}
