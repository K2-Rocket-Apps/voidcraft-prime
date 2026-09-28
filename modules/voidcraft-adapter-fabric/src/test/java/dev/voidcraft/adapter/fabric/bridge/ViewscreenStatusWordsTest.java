package dev.voidcraft.adapter.fabric.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.model.viewscreen.ViewerSectorState;
import dev.voidcraft.model.viewscreen.ViewerStatus;
import dev.voidcraft.model.viewscreen.ViewerView;
import dev.voidcraft.model.viewscreen.ViewscreenSignalState;
import java.util.Optional;
import net.minecraft.world.inventory.SimpleContainerData;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The menu transport must retain all bits after vanilla signs each sixteen-bit field. */
class ViewscreenStatusWordsTest {

    @Test
    @DisplayName("camera coordinates and the viewer's words survive signed-short menu transport")
    void preservesWideValues() {
        SimpleContainerData server = new SimpleContainerData(ViewscreenBlockEntity.STATUS_SIZE);
        ViewscreenStatusWords.writeInt(server, ViewscreenBlockEntity.IDX_CAMERA_X_LOW, -2_000_000_000);
        ViewscreenStatusWords.writeInt(server, ViewscreenBlockEntity.IDX_CAMERA_Y_LOW, 1_750_000_000);
        ViewscreenStatusWords.writeInt(server, ViewscreenBlockEntity.IDX_CAMERA_Z_LOW, -123_456_789);
        ViewerSectorState[] sectors = {
            ViewerSectorState.LIVE, ViewerSectorState.DEGRADED, ViewerSectorState.UNPOWERED,
            ViewerSectorState.NO_SIGNAL, ViewerSectorState.ABSENT, ViewerSectorState.LIVE};
        ViewerStatus viewer =
                new ViewerStatus(ViewerView.CHASE, true, true, 8, ViewscreenSignalState.DEGRADED, sectors);
        int[] words = viewer.words();
        for (int index = 0; index < words.length; index++) {
            server.set(ViewscreenBlockEntity.IDX_VIEWER + index, words[index]);
        }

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
        assertEquals(Optional.of(viewer), ViewerStatus.read(client.get(ViewscreenBlockEntity.IDX_VIEWER),
                client.get(ViewscreenBlockEntity.IDX_VIEWER + 1), client.get(ViewscreenBlockEntity.IDX_VIEWER + 2)));
    }
}
