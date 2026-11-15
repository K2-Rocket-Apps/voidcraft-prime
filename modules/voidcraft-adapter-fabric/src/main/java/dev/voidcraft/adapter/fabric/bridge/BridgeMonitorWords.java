package dev.voidcraft.adapter.fabric.bridge;

import dev.voidcraft.model.viewscreen.ViewerSector;
import dev.voidcraft.model.viewscreen.ViewerSectorState;
import dev.voidcraft.model.viewscreen.ViewerStatus;
import java.util.Optional;
import java.util.function.IntUnaryOperator;

/**
 * The public 13-word contract for a station's physical glass. Each role has an explicit whitelist;
 * private Helm keypad/navigation words and seat-scoped Tactical/Science projections never enter it.
 * Word zero is present for every role. All other indices are role-specific and decoded by the
 * matching presentation branch; zero never implies a healthy state while present is false.
 */
public final class BridgeMonitorWords {

    public static final int SIZE = 13;
    public static final int PRESENT = 0;

    // Helm: scalar speed (cm/s), lever, pips, autopilot, flight, delivered thrust, ship alert.
    public static final int HELM_SPEED_CM_PER_SECOND = 1;
    public static final int HELM_THROTTLE_PERMILLE = 2;
    public static final int HELM_POWER_PIPS = 3;
    public static final int HELM_AUTOPILOT_MODE = 4;
    public static final int HELM_AUTOPILOT_STATUS = 5;
    public static final int HELM_FLIGHT_STATUS = 6;
    public static final int HELM_THRUST_PERMILLE = 7;
    public static final int HELM_ALERT = 8;
    public static final int HELM_ASSISTS = 9;
    public static final int HELM_SATURATED = 10;
    public static final int HELM_FEASIBLE = 11;
    public static final int HELM_EXCLUDED = 12;

    // Tactical: ship-wide state and bounded equipment presence; no observer contact or target.
    public static final int TACTICAL_ALERT = 1;
    public static final int TACTICAL_ENGAGE_ACTIVE = 2;
    public static final int TACTICAL_WEAPON_FITTED = 3;
    public static final int TACTICAL_LAUNCHER_FITTED = 4;
    public static final int TACTICAL_DEFENSE_FITTED = 5;

    // Science: physical array inventory and this console's own selection; no detections.
    public static final int SCIENCE_ALERT = 1;
    public static final int SCIENCE_SELECTED = 2;
    public static final int SCIENCE_ARRAY_COUNT = 3;
    public static final int SCIENCE_APPLY_ALL = 4;

    // Captain: public ship alert, shared viewer, and an optional kinematic instrument sample.
    public static final int CAPTAIN_ALERT = 1;
    public static final int CAPTAIN_VIEW = 2;
    public static final int CAPTAIN_SIGNAL = 3;
    public static final int CAPTAIN_ZOOM = 4;
    public static final int CAPTAIN_SPEED_CM_PER_SECOND = 5;
    public static final int CAPTAIN_SPEED_KNOWN = 6;
    public static final int CAPTAIN_CAMERA_SECTORS = 7;
    public static final int CAPTAIN_TRACK = 8;

    // Damage Control has no public hull-health summary in BridgeStatusSource. Zero remains unknown.
    public static final int DAMAGE_ALERT = 1;

    // Viewscreen console: the shared, already-public wall-viewer state and six sector signals.
    public static final int VIEWER_ALERT = 1;
    public static final int VIEWER_VIEW = 2;
    public static final int VIEWER_SIGNAL = 3;
    public static final int VIEWER_ZOOM = 4;
    public static final int VIEWER_TRACK = 5;
    public static final int VIEWER_CHOSEN = 6;
    public static final int VIEWER_SECTORS = 7;

    // Operations (ADR-0119): public ship alert and how many tractor emitters she is fitted with; no target, no beam.
    public static final int OPERATIONS_ALERT = 1;
    public static final int OPERATIONS_EMITTERS = 2;

    // Defense (ADR-0148): the ship's public alert, polarization and its mean charge, the stealth field's mode and
    // phase, how many breach fields hold her hull, and how many emitters work out of how many are fitted.
    public static final int DEFENSE_ALERT = 1;
    public static final int DEFENSE_POLARIZED = 2;
    public static final int DEFENSE_CHARGE_PERMILLE = 3;
    public static final int DEFENSE_STEALTH_MODE = 4;
    public static final int DEFENSE_STEALTH_PHASE = 5;
    public static final int DEFENSE_FIELDS = 6;
    public static final int DEFENSE_EMITTERS_ONLINE = 7;
    public static final int DEFENSE_EMITTERS = 8;

    private BridgeMonitorWords() {
    }

    /** Engineering keeps its original first thirteen server-owned menu words byte for byte. */
    public static int[] engineering(IntUnaryOperator menu) {
        int[] out = new int[SIZE];
        for (int index = 0; index < SIZE; index++) {
            out[index] = menu.applyAsInt(index);
        }
        return out;
    }

    public static int[] helm(IntUnaryOperator menu) {
        int[] out = new int[SIZE];
        if (menu.applyAsInt(BridgeStationBlockEntity.IDX_PRESENT) != 1) {
            return out;
        }
        out[PRESENT] = 1;
        int x = HelmStatusWords.readInt(menu, BridgeStationBlockEntity.HELM_IDX_VEL_X);
        int y = HelmStatusWords.readInt(menu, BridgeStationBlockEntity.HELM_IDX_VEL_Y);
        int z = HelmStatusWords.readInt(menu, BridgeStationBlockEntity.HELM_IDX_VEL_Z);
        out[HELM_SPEED_CM_PER_SECOND] = roundedMagnitude(x, y, z);
        out[HELM_THROTTLE_PERMILLE] = menu.applyAsInt(BridgeStationBlockEntity.HELM_IDX_THROTTLE_PERMILLE);
        out[HELM_POWER_PIPS] = menu.applyAsInt(BridgeStationBlockEntity.HELM_IDX_POWER);
        out[HELM_AUTOPILOT_MODE] = menu.applyAsInt(BridgeStationBlockEntity.HELM_IDX_AUTOPILOT_MODE);
        out[HELM_AUTOPILOT_STATUS] = menu.applyAsInt(BridgeStationBlockEntity.HELM_IDX_AUTOPILOT_STATUS);
        out[HELM_FLIGHT_STATUS] = menu.applyAsInt(BridgeStationBlockEntity.HELM_IDX_STATUS);
        out[HELM_THRUST_PERMILLE] = menu.applyAsInt(BridgeStationBlockEntity.HELM_IDX_THRUST_ACHIEVED_PERMILLE);
        out[HELM_ALERT] = menu.applyAsInt(BridgeStationBlockEntity.HELM_IDX_SHIP_ALERT);
        out[HELM_ASSISTS] = menu.applyAsInt(BridgeStationBlockEntity.HELM_IDX_ASSISTS);
        out[HELM_SATURATED] = menu.applyAsInt(BridgeStationBlockEntity.HELM_IDX_SATURATED);
        out[HELM_FEASIBLE] = menu.applyAsInt(BridgeStationBlockEntity.HELM_IDX_FEASIBLE);
        out[HELM_EXCLUDED] = menu.applyAsInt(BridgeStationBlockEntity.HELM_IDX_EXCLUDED);
        return out;
    }

    public static int[] tactical(IntUnaryOperator menu, boolean engageActive,
            boolean weapon, boolean launcher, boolean defense) {
        int[] out = new int[SIZE];
        if (menu.applyAsInt(BridgeStationBlockEntity.IDX_PRESENT) != 1) {
            return out;
        }
        out[PRESENT] = 1;
        out[TACTICAL_ALERT] = menu.applyAsInt(BridgeStationBlockEntity.TAC_IDX_SHIP_ALERT);
        out[TACTICAL_ENGAGE_ACTIVE] = engageActive ? 1 : 0;
        out[TACTICAL_WEAPON_FITTED] = weapon ? 1 : 0;
        out[TACTICAL_LAUNCHER_FITTED] = launcher ? 1 : 0;
        out[TACTICAL_DEFENSE_FITTED] = defense ? 1 : 0;
        return out;
    }

    public static int[] science(IntUnaryOperator menu, int alert) {
        int[] out = new int[SIZE];
        if (menu.applyAsInt(BridgeStationBlockEntity.IDX_PRESENT) != 1) {
            return out;
        }
        out[PRESENT] = 1;
        out[SCIENCE_ALERT] = alert;
        out[SCIENCE_SELECTED] = menu.applyAsInt(BridgeStationBlockEntity.SCI_IDX_SELECTED);
        out[SCIENCE_ARRAY_COUNT] = menu.applyAsInt(BridgeStationBlockEntity.SCI_IDX_COUNT);
        out[SCIENCE_APPLY_ALL] = menu.applyAsInt(BridgeStationBlockEntity.SCI_IDX_APPLY_ALL);
        return out;
    }

    public static int[] captain(int alert, ViewerStatus viewer, Optional<int[]> kinematics) {
        int[] out = new int[SIZE];
        out[PRESENT] = 1;
        out[CAPTAIN_ALERT] = alert;
        out[CAPTAIN_VIEW] = viewer.view().ordinal();
        out[CAPTAIN_SIGNAL] = viewer.signal().ordinal();
        out[CAPTAIN_ZOOM] = viewer.zoom();
        out[CAPTAIN_TRACK] = viewer.track() ? 1 : 0;
        out[CAPTAIN_CAMERA_SECTORS] = cameraSectors(viewer);
        kinematics.filter(sample -> sample.length >= BridgeViewportBlockEntity.STATUS_SIZE
                        && sample[BridgeViewportBlockEntity.IDX_PRESENT] == 1)
                .ifPresent(sample -> {
                    out[CAPTAIN_SPEED_KNOWN] = 1;
                    out[CAPTAIN_SPEED_CM_PER_SECOND] = roundedMagnitude(
                            sample[BridgeViewportBlockEntity.IDX_VEL_X],
                            sample[BridgeViewportBlockEntity.IDX_VEL_Y],
                            sample[BridgeViewportBlockEntity.IDX_VEL_Z]);
                });
        return out;
    }

    public static int[] damageControl(int alert) {
        int[] out = new int[SIZE];
        out[PRESENT] = 1;
        out[DAMAGE_ALERT] = alert;
        return out;
    }

    public static int[] viewscreen(int alert, ViewerStatus viewer) {
        int[] out = new int[SIZE];
        out[PRESENT] = 1;
        out[VIEWER_ALERT] = alert;
        out[VIEWER_VIEW] = viewer.view().ordinal();
        out[VIEWER_SIGNAL] = viewer.signal().ordinal();
        out[VIEWER_ZOOM] = viewer.zoom();
        out[VIEWER_TRACK] = viewer.track() ? 1 : 0;
        out[VIEWER_CHOSEN] = viewer.chosen() ? 1 : 0;
        for (ViewerSector sector : ViewerSector.values()) {
            out[VIEWER_SECTORS + sector.ordinal()] = viewer.state(sector).ordinal();
        }
        return out;
    }

    /**
     * The Operations monitor (ADR-0119): the ship's public alert and the number of tractor emitters fitted,
     * which is equipment presence of the kind Tactical's monitor already shows. What a beam holds is seat-scoped
     * and never enters it.
     *
     * @param alert the ship's public alert level
     * @param emitters tractor emitters fitted, counted by slot
     * @return the thirteen words
     */
    public static int[] operations(int alert, int emitters) {
        int[] out = new int[SIZE];
        out[PRESENT] = 1;
        out[OPERATIONS_ALERT] = alert;
        out[OPERATIONS_EMITTERS] = Math.max(0, emitters);
        return out;
    }

    /**
     * The Defense Console's monitor (ADR-0148): what anyone at her bridge could read off her console's face.
     *
     * @param alert the ship's public alert level
     * @param report her hull field report, empty when she has no hull field state
     * @return the thirteen words
     */
    public static int[] defense(int alert, Optional<dev.voidcraft.model.hullfield.HullFieldReport> report) {
        int[] out = new int[SIZE];
        out[PRESENT] = 1;
        out[DEFENSE_ALERT] = alert;
        report.ifPresent(r -> {
            long charge = 0;
            long capacity = 0;
            for (dev.voidcraft.model.hullfield.HullFieldReport.Section section : r.sections().values()) {
                charge += Math.max(0, section.charge());
                capacity += Math.max(0, section.capacity());
            }
            out[DEFENSE_POLARIZED] = r.polarized() ? 1 : 0;
            out[DEFENSE_CHARGE_PERMILLE] = capacity <= 0 ? 0 : (int) Math.min(1000L, charge * 1000L / capacity);
            out[DEFENSE_STEALTH_MODE] = r.stealth().mode().ordinal();
            out[DEFENSE_STEALTH_PHASE] = r.stealth().phase().ordinal();
            out[DEFENSE_FIELDS] = (int) r.fields().stream().filter(f -> f.phase().hasBlocks()).count();
            out[DEFENSE_EMITTERS_ONLINE] = (int) r.emitters().stream()
                    .filter(dev.voidcraft.model.hullfield.HullFieldReport.Emitter::online).count();
            out[DEFENSE_EMITTERS] = r.emitters().size();
        });
        return out;
    }

    private static int cameraSectors(ViewerStatus viewer) {
        int count = 0;
        for (ViewerSector sector : ViewerSector.values()) {
            if (viewer.state(sector) != ViewerSectorState.ABSENT) {
                count++;
            }
        }
        return count;
    }

    private static int roundedMagnitude(int x, int y, int z) {
        double metres = Math.hypot(Math.hypot((double) x, y), z);
        return (int) Math.min(Integer.MAX_VALUE, Math.round(metres));
    }
}
