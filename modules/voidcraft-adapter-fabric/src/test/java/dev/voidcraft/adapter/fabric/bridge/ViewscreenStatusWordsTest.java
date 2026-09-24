package dev.voidcraft.adapter.fabric.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;

import net.minecraft.world.inventory.SimpleContainerData;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The menu transport must retain all bits after vanilla signs each sixteen-bit field. */
class ViewscreenStatusWordsTest {

    @Test
    @DisplayName("camera coordinates and component key survive signed-short menu transport")
    void preservesWideValues() {
        SimpleContainerData server = new SimpleContainerData(ViewscreenBlockEntity.STATUS_SIZE);
        ViewscreenStatusWords.writeInt(server, ViewscreenBlockEntity.IDX_CAMERA_X_LOW, -2_000_000_000);
        ViewscreenStatusWords.writeInt(server, ViewscreenBlockEntity.IDX_CAMERA_Y_LOW, 1_750_000_000);
        ViewscreenStatusWords.writeInt(server, ViewscreenBlockEntity.IDX_CAMERA_Z_LOW, -123_456_789);
        ViewscreenStatusWords.writeLong(server, ViewscreenBlockEntity.IDX_CAMERA_KEY_WORD_0, 0xFEDCBA9876543210L);

        SimpleContainerData client = new SimpleContainerData(ViewscreenBlockEntity.STATUS_SIZE);
        for (int index = 0; index < ViewscreenBlockEntity.STATUS_SIZE; index++) {
            client.set(index, (short) server.get(index));
        }

        assertEquals(-2_000_000_000,
                ViewscreenStatusWords.readInt(client, ViewscreenBlockEntity.IDX_CAMERA_X_LOW));
        assertEquals(1_750_000_000,
                ViewscreenStatusWords.readInt(client, ViewscreenBlockEntity.IDX_CAMERA_Y_LOW));
        assertEquals(-123_456_789,
                ViewscreenStatusWords.readInt(client, ViewscreenBlockEntity.IDX_CAMERA_Z_LOW));
        assertEquals(0xFEDCBA9876543210L,
                ViewscreenStatusWords.readLong(client, ViewscreenBlockEntity.IDX_CAMERA_KEY_WORD_0));
    }
}
