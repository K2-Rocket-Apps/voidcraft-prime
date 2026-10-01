package dev.voidcraft.adapter.fabric.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The Helm's wide readings survive the trip a dedicated server gives them (Issue #283).
 *
 * <p>Vanilla sends each {@code ContainerData} slot as a signed short
 * ({@code ClientboundContainerSetDataPacket}); an integrated server hands the client the int
 * unencoded, which is how a thrust of 25,410,221 N read correctly in single player and could not
 * have read correctly on a dedicated one. {@link HelmStatusWords#overTheWire} is that packet's
 * narrowing, applied here to every slot.
 */
class HelmStatusWordsTest {

    @Test
    @DisplayName("negative: one slot cannot carry a reading above a short, which is the defect this fixes")
    void oneSlotTruncates() {
        assertNotEquals(25_410_221, HelmStatusWords.overTheWire(25_410_221));
        assertNotEquals(40_000, HelmStatusWords.overTheWire(40_000));
        assertEquals(1_234, HelmStatusWords.overTheWire(1_234), "a small value was never the problem");
    }

    @Test
    @DisplayName("two words carry any int through the dedicated server's short slots, sign and all")
    void twoWordsSurviveTheWire() {
        for (int value : List.of(0, 1, -1, 32_767, 32_768, -32_769, 65_535, 65_536, 25_410_221, -29_999_999,
                Integer.MAX_VALUE, Integer.MIN_VALUE)) {
            int[] slots = new int[4];
            HelmStatusWords.writeInt(slots, 1, value);
            int[] received = new int[4];
            for (int index = 0; index < slots.length; index++) {
                received[index] = HelmStatusWords.overTheWire(slots[index]);
            }
            assertEquals(value, HelmStatusWords.readInt(index -> received[index], 1), "value " + value);
            assertEquals(value, HelmStatusWords.readInt(index -> slots[index], 1), "integrated server: " + value);
        }
    }

    @Test
    @DisplayName("a rounded reading is pinned to the int range and a non-finite one reads zero")
    void roundedReadingsArePinned() {
        int[] slots = new int[2];
        HelmStatusWords.writeRounded(slots, 0, 12_345.6);
        assertEquals(12_346, HelmStatusWords.readInt(index -> slots[index], 0));
        HelmStatusWords.writeRounded(slots, 0, 1.0e12);
        assertEquals(Integer.MAX_VALUE, HelmStatusWords.readInt(index -> slots[index], 0));
        HelmStatusWords.writeRounded(slots, 0, -1.0e12);
        assertEquals(Integer.MIN_VALUE, HelmStatusWords.readInt(index -> slots[index], 0));
        HelmStatusWords.writeRounded(slots, 0, Double.NaN);
        assertEquals(0, HelmStatusWords.readInt(index -> slots[index], 0));
    }

    @Test
    @DisplayName("every two-word Helm reading has its second slot to itself inside the status array")
    void twoWordSlotsDoNotCollide() {
        int[] wide = {
            BridgeStationBlockEntity.HELM_IDX_VEL_X, BridgeStationBlockEntity.HELM_IDX_VEL_Y,
            BridgeStationBlockEntity.HELM_IDX_VEL_Z, BridgeStationBlockEntity.HELM_IDX_THRUST_REQUESTED_X,
            BridgeStationBlockEntity.HELM_IDX_THRUST_REQUESTED_Y, BridgeStationBlockEntity.HELM_IDX_THRUST_REQUESTED_Z,
            BridgeStationBlockEntity.HELM_IDX_ALTITUDE_CM, BridgeStationBlockEntity.HELM_IDX_VERTICAL_SPEED_CM,
            BridgeStationBlockEntity.HELM_IDX_AUTOPILOT_DEST_X, BridgeStationBlockEntity.HELM_IDX_AUTOPILOT_DEST_Y,
            BridgeStationBlockEntity.HELM_IDX_AUTOPILOT_DEST_Z, BridgeStationBlockEntity.HELM_IDX_AUTOPILOT_DISTANCE_DM,
            BridgeStationBlockEntity.HELM_IDX_KEYPAD_X, BridgeStationBlockEntity.HELM_IDX_KEYPAD_Y,
            BridgeStationBlockEntity.HELM_IDX_KEYPAD_Z,
        };
        int[] single = {
            BridgeStationBlockEntity.HELM_IDX_TOKEN_HELD, BridgeStationBlockEntity.HELM_IDX_STATUS,
            BridgeStationBlockEntity.HELM_IDX_SATURATED, BridgeStationBlockEntity.HELM_IDX_FEASIBLE,
            BridgeStationBlockEntity.HELM_IDX_EXCLUDED, BridgeStationBlockEntity.HELM_IDX_DEGRADED_COUNT,
            BridgeStationBlockEntity.HELM_IDX_SHIP_ALERT, BridgeStationBlockEntity.HELM_IDX_THRUST_ACHIEVED_PERMILLE,
            BridgeStationBlockEntity.HELM_IDX_ASSISTS, BridgeStationBlockEntity.HELM_IDX_EXCL_DESTROYED,
            BridgeStationBlockEntity.HELM_IDX_EXCL_INOPERATIVE, BridgeStationBlockEntity.HELM_IDX_EXCL_DISABLED,
            BridgeStationBlockEntity.HELM_IDX_EXCL_HEAT_LOCKED, BridgeStationBlockEntity.HELM_IDX_EXCL_POWER_STARVED,
            BridgeStationBlockEntity.HELM_IDX_EXCL_ALIGNMENT_EXCLUDED,
            BridgeStationBlockEntity.HELM_IDX_ALLOCATOR_FAULT,
            BridgeStationBlockEntity.HELM_IDX_THROTTLE_PERMILLE, BridgeStationBlockEntity.HELM_IDX_AUTOPILOT_MODE,
            BridgeStationBlockEntity.HELM_IDX_AUTOPILOT_STATUS, BridgeStationBlockEntity.HELM_IDX_AUTOPILOT_RELEASE,
            BridgeStationBlockEntity.HELM_IDX_AUTOPILOT_HAS_DESTINATION,
            BridgeStationBlockEntity.HELM_IDX_AUTOPILOT_BEARING, BridgeStationBlockEntity.HELM_IDX_AUTOPILOT_ETA_S,
            BridgeStationBlockEntity.HELM_IDX_KEYPAD_FLAGS, BridgeStationBlockEntity.HELM_IDX_POWER,
        };
        int[] owner = new int[BridgeStationBlockEntity.HELM_STATUS_SIZE];
        for (int index : wide) {
            claim(owner, index);
            claim(owner, index + 1);
        }
        for (int index : single) {
            claim(owner, index);
        }
    }

    private static void claim(int[] owner, int index) {
        assertEquals(0, owner[index], "slot " + index + " is claimed twice");
        owner[index] = 1;
    }
}
