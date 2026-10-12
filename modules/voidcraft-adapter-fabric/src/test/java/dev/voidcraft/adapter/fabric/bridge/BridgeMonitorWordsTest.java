package dev.voidcraft.adapter.fabric.bridge;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.model.viewscreen.ViewerSectorState;
import dev.voidcraft.model.viewscreen.ViewerStatus;
import dev.voidcraft.model.viewscreen.ViewerView;
import dev.voidcraft.model.viewscreen.ViewscreenSignalState;
import java.util.Arrays;
import java.util.Optional;
import java.util.Set;
import java.util.function.IntUnaryOperator;
import org.junit.jupiter.api.Test;

/** The public physical instrument reads only the role-specific whitelist. */
class BridgeMonitorWordsTest {

    @Test
    void helmNeverReadsPrivateKeypadOrDestinationSlots() {
        Set<Integer> allowed = Set.of(BridgeStationBlockEntity.IDX_PRESENT,
                BridgeStationBlockEntity.HELM_IDX_VEL_X, BridgeStationBlockEntity.HELM_IDX_VEL_X + 1,
                BridgeStationBlockEntity.HELM_IDX_VEL_Y, BridgeStationBlockEntity.HELM_IDX_VEL_Y + 1,
                BridgeStationBlockEntity.HELM_IDX_VEL_Z, BridgeStationBlockEntity.HELM_IDX_VEL_Z + 1,
                BridgeStationBlockEntity.HELM_IDX_THROTTLE_PERMILLE,
                BridgeStationBlockEntity.HELM_IDX_POWER,
                BridgeStationBlockEntity.HELM_IDX_AUTOPILOT_MODE,
                BridgeStationBlockEntity.HELM_IDX_AUTOPILOT_STATUS,
                BridgeStationBlockEntity.HELM_IDX_STATUS,
                BridgeStationBlockEntity.HELM_IDX_THRUST_ACHIEVED_PERMILLE,
                BridgeStationBlockEntity.HELM_IDX_SHIP_ALERT,
                BridgeStationBlockEntity.HELM_IDX_ASSISTS,
                BridgeStationBlockEntity.HELM_IDX_SATURATED,
                BridgeStationBlockEntity.HELM_IDX_FEASIBLE,
                BridgeStationBlockEntity.HELM_IDX_EXCLUDED);
        IntUnaryOperator menu = index -> {
            if (!allowed.contains(index)) {
                throw new AssertionError("private Helm slot read: " + index);
            }
            return index == BridgeStationBlockEntity.IDX_PRESENT ? 1 : 444;
        };
        int[] published = BridgeMonitorWords.helm(menu);
        assertEquals(BridgeMonitorWords.SIZE, published.length);
        assertEquals(444, published[BridgeMonitorWords.HELM_POWER_PIPS]);
        assertArrayEquals(new int[BridgeMonitorWords.SIZE], BridgeMonitorWords.helm(index -> 0));
    }

    @Test
    void tacticalAndScienceDoNotConsultObserverProjections() {
        IntUnaryOperator tactical = only(BridgeStationBlockEntity.IDX_PRESENT,
                BridgeStationBlockEntity.TAC_IDX_SHIP_ALERT);
        int[] tacticalWords = BridgeMonitorWords.tactical(tactical, true, true, false, true);
        assertEquals(BridgeMonitorWords.SIZE, tacticalWords.length);
        assertEquals(1, tacticalWords[BridgeMonitorWords.TACTICAL_ENGAGE_ACTIVE]);
        assertEquals(1, tacticalWords[BridgeMonitorWords.TACTICAL_WEAPON_FITTED]);
        assertEquals(0, tacticalWords[BridgeMonitorWords.TACTICAL_LAUNCHER_FITTED]);
        assertArrayEquals(new int[BridgeMonitorWords.SIZE],
                BridgeMonitorWords.tactical(index -> 0, true, true, true, true));

        IntUnaryOperator science = only(BridgeStationBlockEntity.IDX_PRESENT,
                BridgeStationBlockEntity.SCI_IDX_SELECTED, BridgeStationBlockEntity.SCI_IDX_COUNT,
                BridgeStationBlockEntity.SCI_IDX_APPLY_ALL);
        assertEquals(BridgeMonitorWords.SIZE, BridgeMonitorWords.science(science, 2).length);
        assertArrayEquals(new int[BridgeMonitorWords.SIZE], BridgeMonitorWords.science(index -> 0, 2));
    }

    @Test
    void sharedViewerAndDamagePublishOnlyPublicScalars() {
        ViewerSectorState[] sectors = new ViewerSectorState[6];
        Arrays.fill(sectors, ViewerSectorState.LIVE);
        ViewerStatus viewer = new ViewerStatus(ViewerView.FWD, true, false, 2,
                ViewscreenSignalState.LIVE, sectors);
        int[] captain = BridgeMonitorWords.captain(3, viewer, Optional.empty());
        int[] viewscreen = BridgeMonitorWords.viewscreen(3, viewer);
        int[] damage = BridgeMonitorWords.damageControl(3);
        assertEquals(BridgeMonitorWords.SIZE, captain.length);
        assertEquals(BridgeMonitorWords.SIZE, viewscreen.length);
        assertEquals(BridgeMonitorWords.SIZE, damage.length);
        assertEquals(0, captain[BridgeMonitorWords.CAPTAIN_SPEED_KNOWN]);
        assertEquals(6, captain[BridgeMonitorWords.CAPTAIN_CAMERA_SECTORS]);
        assertEquals(3, damage[BridgeMonitorWords.DAMAGE_ALERT]);
        for (int index = 2; index < BridgeMonitorWords.SIZE; index++) {
            assertEquals(0, damage[index]);
        }
    }

    private static IntUnaryOperator only(int... indices) {
        return index -> {
            for (int allowed : indices) {
                if (index == allowed) {
                    return index == BridgeStationBlockEntity.IDX_PRESENT ? 1 : 2;
                }
            }
            throw new AssertionError("private slot read: " + index);
        };
    }
}
