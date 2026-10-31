package dev.voidcraft.contract.appearance;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.appearance.AppearanceFilter;
import dev.voidcraft.model.appearance.AppearanceOperation;
import dev.voidcraft.model.appearance.AppearanceSelection;
import dev.voidcraft.model.appearance.AppearanceSelection.Extents;
import dev.voidcraft.model.appearance.AppearanceSelection.Shape;
import dev.voidcraft.model.space.BlockCell;
import java.util.Arrays;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The appearance channels carry requests and chunk state exactly, and refuse anything malformed whole. */
class AppearanceCodecsTest {

    private final AppearanceRequestCodec requests = new AppearanceRequestCodec();
    private final AppearanceChunkCodec chunks = new AppearanceChunkCodec();

    private static AppearanceRequest sample() {
        var selection = new AppearanceSelection(new BlockCell(28_000_123, -60, -28_000_456),
                new Extents(4, 0, 2, 3, 96, 1), Shape.ELLIPSOID);
        return new AppearanceRequest(AppearanceOperation.APPLY, "voidcraft:hull_plating", selection,
                AppearanceFilter.MATCHING_TARGET, 250);
    }

    @Test
    @DisplayName("a request round-trips field for field")
    void requestRoundTrips() {
        AppearanceRequest request = sample();
        byte[] bytes = requests.encode(request);
        assertTrue(bytes.length <= AppearanceRequestCodec.MAX_BYTES);
        assertEquals(Optional.of(request), requests.decode(bytes));
        var restore = new AppearanceRequest(AppearanceOperation.RESTORE, "",
                AppearanceSelection.single(new BlockCell(1, 2, 3)), AppearanceFilter.ANY, 0);
        assertEquals(Optional.of(restore), requests.decode(requests.encode(restore)));
    }

    @Test
    @DisplayName("every truncation, a trailing byte, a wrong version and out-of-range fields are refused")
    void malformedRequestsAreRefused() {
        byte[] good = requests.encode(sample());
        for (int length = 0; length < good.length; length++) {
            assertFalse(requests.decode(Arrays.copyOf(good, length)).isPresent(), "truncated at " + length);
        }
        assertFalse(requests.decode(Arrays.copyOf(good, good.length + 1)).isPresent(), "trailing byte");
        byte[] version = good.clone();
        version[0] = 9;
        assertFalse(requests.decode(version).isPresent());
        byte[] operation = good.clone();
        operation[1] = 7;
        assertFalse(requests.decode(operation).isPresent());
        int extentAt = 1 + 1 + 2 + "voidcraft:hull_plating".length() + 12;
        byte[] reach = good.clone();
        reach[extentAt] = (byte) (AppearanceSelection.MAX_EXTENT + 1);
        assertFalse(requests.decode(reach).isPresent(), "an extent past the cap");
        byte[] wide = good.clone();
        for (int i = 0; i < 6; i++) {
            wide[extentAt + i] = (byte) AppearanceSelection.MAX_EXTENT;
        }
        assertFalse(requests.decode(wide).isPresent(), "a selection over the volume cap");
        byte[] id = good.clone();
        id[5] = (byte) 'A';
        assertFalse(requests.decode(id).isPresent(), "an id that is not a registry id");
        assertFalse(requests.decode(null).isPresent());
        assertFalse(requests.decode(new byte[AppearanceRequestCodec.MAX_BYTES + 1]).isPresent());
    }

    @Test
    @DisplayName("a request cannot be built naming an outcome-shaped or malformed appearance")
    void requestInvariants() {
        var single = AppearanceSelection.single(new BlockCell(0, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new AppearanceRequest(AppearanceOperation.APPLY,
                "not an id", single, AppearanceFilter.ANY, 0));
        assertThrows(IllegalArgumentException.class, () -> new AppearanceRequest(AppearanceOperation.RESTORE,
                "minecraft:stone", single, AppearanceFilter.ANY, 0));
        assertThrows(IllegalArgumentException.class, () -> new AppearanceRequest(AppearanceOperation.APPLY,
                "minecraft:stone", single, AppearanceFilter.ANY, -1));
        assertTrue(AppearanceRequest.validId("some_mod:deco/panel.v2"));
        assertFalse(AppearanceRequest.validId("x".repeat(200) + ":a"));
    }

    @Test
    @DisplayName("a chunk payload round-trips, including restored cells and negative y keys")
    void chunkRoundTrips() {
        var payload = new AppearanceChunkPayload(-3, 1_750_000, true,
                new int[] {12, 40}, new int[] {9001, 77},
                new int[] {-384 << 8, 5, (639 << 8) | 0xFF}, new int[] {1, 2, 0});
        byte[] bytes = chunks.encode(payload);
        assertTrue(bytes.length <= AppearanceChunkCodec.MAX_BYTES);
        AppearanceChunkPayload back = chunks.decode(bytes).orElseThrow();
        assertEquals(payload, back);
        assertArrayEquals(payload.cells(), back.cells());
        assertEquals(0, back.paletteRef(2), "a restored cell carries no palette entry");
    }

    @Test
    @DisplayName("a chunk payload with a dangling palette reference, a lying count or junk is refused")
    void malformedChunksAreRefused() {
        var payload = new AppearanceChunkPayload(0, 0, false, new int[] {1}, new int[] {2}, new int[] {3},
                new int[] {1});
        byte[] good = chunks.encode(payload);
        for (int length = 0; length < good.length; length++) {
            assertFalse(chunks.decode(Arrays.copyOf(good, length)).isPresent(), "truncated at " + length);
        }
        assertFalse(chunks.decode(Arrays.copyOf(good, good.length + 4)).isPresent(), "trailing bytes");
        byte[] dangling = good.clone();
        dangling[dangling.length - 1] = 2;
        assertFalse(chunks.decode(dangling).isPresent(), "a reference past the palette");
        byte[] hugeCount = good.clone();
        int countAt = 1 + 4 + 4 + 1 + 4 + 8;
        hugeCount[countAt] = 0x7F;
        assertFalse(chunks.decode(hugeCount).isPresent(), "a count far past what was sent");
        assertThrows(IllegalArgumentException.class, () -> new AppearanceChunkPayload(0, 0, false, new int[0],
                new int[0], new int[] {1}, new int[] {1}));
        assertThrows(IllegalArgumentException.class, () -> new AppearanceChunkPayload(0, 0, false, new int[0],
                new int[0], new int[AppearanceChunkPayload.MAX_CELLS + 1],
                new int[AppearanceChunkPayload.MAX_CELLS + 1]));
    }

    @Test
    @DisplayName("a full chunk at the cell cap still fits Minecraft's one-megabyte custom payload")
    void largestPayloadFits() {
        int cells = AppearanceChunkPayload.MAX_CELLS;
        int palette = AppearanceChunkPayload.MAX_PALETTE;
        int[] refs = new int[cells];
        Arrays.fill(refs, palette);
        var payload = new AppearanceChunkPayload(0, 0, true, new int[palette], new int[palette], new int[cells],
                refs);
        byte[] bytes = chunks.encode(payload);
        assertEquals(AppearanceChunkCodec.MAX_BYTES, bytes.length);
        assertTrue(bytes.length < 1_048_576);
        assertEquals(payload, chunks.decode(bytes).orElseThrow());
    }
}
