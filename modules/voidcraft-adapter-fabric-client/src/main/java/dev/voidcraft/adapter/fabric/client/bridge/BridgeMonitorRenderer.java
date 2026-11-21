package dev.voidcraft.adapter.fabric.client.bridge;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.voidcraft.adapter.fabric.bridge.BridgeStationBlock;
import dev.voidcraft.adapter.fabric.bridge.BridgeStationBlockEntity;
import dev.voidcraft.adapter.fabric.bridge.BridgeMonitorWords;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.helm.AutopilotMode;
import dev.voidcraft.model.helm.AutopilotStatus;
import dev.voidcraft.model.helm.HelmStatus;
import dev.voidcraft.model.viewscreen.ViewerView;
import dev.voidcraft.model.viewscreen.ViewscreenSignalState;
import dev.voidcraft.model.viewscreen.ViewerSectorState;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.core.Direction;
import org.joml.Matrix4f;
import com.mojang.math.Axis;
import org.lwjgl.opengl.GL11;

/**
 * A passive, full-bright instrument painted on each station's physical monitor glass.
 * Every number comes from that role's public server-owned block-entity snapshot.
 */
public final class BridgeMonitorRenderer implements BlockEntityRenderer<BridgeStationBlockEntity> {

    private static final int BACK = 0xFF07131B;
    private static final int PANEL = 0xFF102735;
    private static final int CYAN = 0xFF83D9E6;
    private static final int MUTED = 0xFF517E8A;
    private static final int AMBER = 0xFFE6B66F;
    private static final int RED = 0xFFFF6E68;
    private static final int TEXT = 0xFFD7E6E8;
    private static final int VIOLET = 0xFFC7A3F5;
    private static final int GOLD = 0xFFE7CF86;
    private static final int GREEN = 0xFF9FDCBA;
    private static final String[] MODES = {"RUNNING", "SHUTTING DOWN", "SHUTDOWN", "SCRAMMED", "RESTARTING"};
    private static final String[] ALARMS = {"NOMINAL", "WARNING", "CRITICAL", "DAMAGE"};

    // Model-pixel coordinates: x 1.8..14.2, y 5.8..15.2, front z=6/16.
    // This is 0.025 model pixels in front of the parent-authored black-glass face.
    private static final float FRONT_Z = (6.0f - 0.025f) / 16.0f;
    private static final float SCALE_X = (14.2f - 1.8f) / 16.0f / 180.0f;
    private static final float SCALE_Y = (15.2f - 5.8f) / 16.0f / 136.0f;

    @Override
    public int getViewDistance() {
        return 24;
    }

    @Override
    public void render(BridgeStationBlockEntity station, float partialTick, PoseStack poses,
            MultiBufferSource buffers, int packedLight, int packedOverlay) {
        if (!(station.getLevel() instanceof ClientLevel level)) {
            return;
        }
        int[] words = station.monitorReadout();
        boolean linked = words.length == BridgeMonitorWords.SIZE && words[BridgeMonitorWords.PRESENT] == 1;
        boolean present = fresh(linked, level.getGameTime(), station.monitorLastUpdateTick());
        boolean stale = linked && !present;
        ShipMonitorHull.Snapshot hull = ShipMonitorHull.snapshot(level, station.getBlockPos());
        Profile profile = profile(station);
        poses.pushPose();
        try {
            orient(poses, station.getBlockState().getValue(BridgeStationBlock.FACING));
            poses.scale(SCALE_X, -SCALE_Y, SCALE_X);
            Matrix4f matrix = poses.last().pose();
            DrawState drawState = new DrawState();
            drawState.capture();
            try {
                RenderSystem.disableCull();
                RenderSystem.enableDepthTest();
                RenderSystem.depthFunc(GL11.GL_LEQUAL);
                RenderSystem.depthMask(true);
                RenderSystem.setShader(GameRenderer::getPositionColorShader);
                BufferBuilder geometry = Tesselator.getInstance().getBuilder();
                boolean began = false;
                try {
                    geometry.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
                    began = true;
                    rect(geometry, matrix, 0, 0, 180, 136, 0, BACK);
                    boolean holo = station.role().equals(StationRoles.TACTICAL);
                    rect(geometry, matrix, 2, 2, 178, 134, 0.002f, holo ? HOLO_GLASS : PANEL);
                    if (holo) {
                        holoGrid(geometry, matrix);
                    }
                    rect(geometry, matrix, 3, 3, 177, 16, 0.003f, BACK);
                    rect(geometry, matrix, 3, 3, 22, 6, 0.004f, profile.accent());
                    rect(geometry, matrix, 158, 3, 177, 6, 0.004f, CYAN);
                    rect(geometry, matrix, 106, 19, 174, 75, 0.003f, BACK);
                    line(geometry, matrix, 107, 19, 173, 19, 0.7f, 0.004f, MUTED);
                    line(geometry, matrix, 107, 75, 173, 75, 0.7f, 0.004f, MUTED);
                    line(geometry, matrix, 106, 20, 106, 74, 0.7f, 0.004f, MUTED);
                    line(geometry, matrix, 174, 20, 174, 74, 0.7f, 0.004f, MUTED);
                    if (holo) {
                        holoTank(geometry, matrix, level.getGameTime() + partialTick);
                    }
                    drawHull(geometry, matrix, hull, level.getGameTime() + partialTick, profile.accent());
                    line(geometry, matrix, 4, 76, 176, 76, 0.8f, 0.004f, MUTED);
                    if (holo) {
                        cells(geometry, matrix, 4, 90, 172, 7, present ? barValue(station, words, false) : 0,
                                profile.accent());
                        cells(geometry, matrix, 4, 108, 172, 7, present ? barValue(station, words, true) : 0, CYAN);
                    } else {
                        bar(geometry, matrix, 4, 90, 172, 7, present ? barValue(station, words, false) : 0,
                                profile.accent());
                        bar(geometry, matrix, 4, 108, 172, 7, present ? barValue(station, words, true) : 0, CYAN);
                    }
                    rect(geometry, matrix, 4, 121, 176, 132, 0.003f, BACK);
                    if (holo) {
                        // Last, over the header and panels they frame.
                        holoCorners(geometry, matrix);
                    }
                } finally {
                    if (began) {
                        Tesselator.getInstance().end();
                    }
                }
            } finally {
                drawState.restore();
            }
            poses.translate(0, 0, 0.008f);
            Font font = Minecraft.getInstance().font;
            text(font, buffers, poses, profile.title(), 8, 7, profile.accent(), 0.9f);
            text(font, buffers, poses, profile.tag(), 106, 7, CYAN, 0.7f);
            text(font, buffers, poses, hullLabel(hull), 109, 66, MUTED, 0.65f);
            if (present) {
                drawReadout(font, buffers, poses, station, words, hull, profile);
            } else {
                text(font, buffers, poses, stale ? "STALE DATA" : "NO SHIP LINK",
                        8, 33, profile.accent(), 1.2f);
                text(font, buffers, poses, "AWAITING PUBLIC TELEMETRY", 8, 55, MUTED, 0.72f);
                text(font, buffers, poses, "PRIMARY   --", 6, 80, MUTED, 0.85f);
                text(font, buffers, poses, "SECONDARY   --", 6, 98, MUTED, 0.85f);
                text(font, buffers, poses, stale ? "TELEMETRY STALE" : "UNBOUND", 6, 122, MUTED, 0.72f);
            }
        } finally {
            poses.popPose();
        }
    }

    private record Profile(String title, String tag, int accent) {
    }

    private static Profile profile(BridgeStationBlockEntity station) {
        if (station.role().equals(StationRoles.HELM)) {
            return new Profile("HELM", "VC / FLIGHT", CYAN);
        }
        if (station.role().equals(StationRoles.TACTICAL)) {
            return new Profile("TACTICAL", "VC / DEFENSE", RED);
        }
        if (station.role().equals(StationRoles.SCIENCE)) {
            return new Profile("SCIENCE", "VC / ARRAYS", VIOLET);
        }
        if (station.role().equals(StationRoles.CAPTAIN)) {
            return new Profile("CAPTAIN", "VC / COMMAND", GOLD);
        }
        if (station.role().equals(StationRoles.DAMAGE_CONTROL)) {
            return new Profile("DAMAGE CONTROL", "VC / RESPONSE", AMBER);
        }
        if (station.role().equals(StationRoles.VIEWSCREEN)) {
            return new Profile("VIEWSCREEN", "VC / OPTICS", GREEN);
        }
        if (station.role().equals(StationRoles.OPERATIONS)) {
            return new Profile("OPERATIONS", "VC / TRACTOR", GOLD);
        }
        if (station.role().equals(StationRoles.DEFENSE)) {
            return new Profile("DEFENSE", "VC / HULL FIELD", CYAN);
        }
        return new Profile("ENGINEERING", "VC / SYSTEMS", AMBER);
    }

    private static void drawReadout(Font font, MultiBufferSource buffers, PoseStack poses,
            BridgeStationBlockEntity station, int[] w, ShipMonitorHull.Snapshot hull, Profile profile) {
        String label;
        String metric;
        String detail1;
        String detail2;
        String bar1;
        String bar2;
        String footer;
        if (station.role().equals(StationRoles.ENGINEERING)) {
            label = "OUTPUT CEILING";
            metric = output(Math.max(0, w[BridgeStationBlockEntity.ENG_IDX_CEILING]));
            detail1 = "MODE " + named(MODES, w[BridgeStationBlockEntity.ENG_IDX_MODE]);
            int target = w[BridgeStationBlockEntity.ENG_IDX_TARGET];
            detail2 = "TARGET " + (target < 0 ? "AUTO" : output(target));
            bar1 = "HEAT " + percent(w[BridgeStationBlockEntity.ENG_IDX_HEAT_PERMILLE]);
            bar2 = "COOLANT " + percent(w[BridgeStationBlockEntity.ENG_IDX_COOLANT_PERMILLE]);
            footer = "R " + clamp(w[BridgeStationBlockEntity.ENG_IDX_SELECTED], 0, 999)
                    + "/" + clamp(w[BridgeStationBlockEntity.ENG_IDX_COUNT], 0, 999)
                    + "  " + named(ALARMS, w[BridgeStationBlockEntity.ENG_IDX_ALARM])
                    + (w[BridgeStationBlockEntity.ENG_IDX_NETWORK_OVERLOADED] != 0 ? "  NET OVERLOAD" : "  NET OK");
        } else if (station.role().equals(StationRoles.HELM)) {
            label = "SHIP SPEED";
            metric = speed(w[BridgeMonitorWords.HELM_SPEED_CM_PER_SECOND]);
            detail1 = "AP " + named(AutopilotMode.values(), w[BridgeMonitorWords.HELM_AUTOPILOT_MODE]);
            detail2 = "FLIGHT " + named(HelmStatus.values(), w[BridgeMonitorWords.HELM_FLIGHT_STATUS]);
            bar1 = "THROTTLE " + percent(w[BridgeMonitorWords.HELM_THROTTLE_PERMILLE]);
            bar2 = "THRUST " + percent(w[BridgeMonitorWords.HELM_THRUST_PERMILLE]);
            int pips = w[BridgeMonitorWords.HELM_POWER_PIPS];
            footer = "PIPS " + pips(pips) + "  AP "
                    + named(AutopilotStatus.values(), w[BridgeMonitorWords.HELM_AUTOPILOT_STATUS]);
        } else if (station.role().equals(StationRoles.TACTICAL)) {
            label = "ENGAGE ALL";
            metric = w[BridgeMonitorWords.TACTICAL_ENGAGE_ACTIVE] == 1 ? "ACTIVE" : "OFF";
            detail1 = "ALERT " + alert(w[BridgeMonitorWords.TACTICAL_ALERT]);
            detail2 = "BANKS W / L / PD";
            bar1 = "WEAPON " + fitted(w[BridgeMonitorWords.TACTICAL_WEAPON_FITTED]);
            bar2 = "LAUNCHER " + fitted(w[BridgeMonitorWords.TACTICAL_LAUNCHER_FITTED]);
            footer = "POINT DEFENSE " + fitted(w[BridgeMonitorWords.TACTICAL_DEFENSE_FITTED]);
        } else if (station.role().equals(StationRoles.SCIENCE)) {
            label = "SENSOR ARRAYS";
            metric = Integer.toString(clamp(w[BridgeMonitorWords.SCIENCE_ARRAY_COUNT], 0, 999));
            detail1 = "SELECTED " + clamp(w[BridgeMonitorWords.SCIENCE_SELECTED], 0, 999);
            detail2 = "ALERT " + alert(w[BridgeMonitorWords.SCIENCE_ALERT]);
            bar1 = "ARRAYS FITTED";
            bar2 = "APPLY ALL " + onOff(w[BridgeMonitorWords.SCIENCE_APPLY_ALL]);
            footer = "CONTACTS  SEAT REQUIRED";
        } else if (station.role().equals(StationRoles.CAPTAIN)) {
            label = "SHIP STATUS";
            metric = alert(w[BridgeMonitorWords.CAPTAIN_ALERT]);
            detail1 = "VIEW " + named(ViewerView.values(), w[BridgeMonitorWords.CAPTAIN_VIEW]);
            detail2 = w[BridgeMonitorWords.CAPTAIN_SPEED_KNOWN] == 1
                    ? "SPEED " + speed(w[BridgeMonitorWords.CAPTAIN_SPEED_CM_PER_SECOND]) : "SPEED --";
            bar1 = "CAMERAS " + clamp(w[BridgeMonitorWords.CAPTAIN_CAMERA_SECTORS], 0, 6) + "/6";
            bar2 = "SIGNAL " + named(ViewscreenSignalState.values(), w[BridgeMonitorWords.CAPTAIN_SIGNAL]);
            footer = hull.drawable() ? "HULL " + hull.sizeX() + "x" + hull.sizeY() + "x" + hull.sizeZ()
                    + "  " + hull.occupiedBlocks() + " BLOCKS" : "HULL DATA --";
        } else if (station.role().equals(StationRoles.DAMAGE_CONTROL)) {
            label = "DAMAGE CONTROL";
            metric = alert(w[BridgeMonitorWords.DAMAGE_ALERT]);
            detail1 = "HULL HEALTH --";
            detail2 = "BREACHES --";
            bar1 = "ALERT " + alert(w[BridgeMonitorWords.DAMAGE_ALERT]);
            bar2 = "REPAIR STATUS --";
            footer = "DETAILS  SEAT REQUIRED";
        } else if (station.role().equals(StationRoles.DEFENSE)) {
            boolean polarized = w[BridgeMonitorWords.DEFENSE_POLARIZED] == 1;
            String mode = named(dev.voidcraft.model.hullfield.StealthMode.values(),
                    w[BridgeMonitorWords.DEFENSE_STEALTH_MODE]);
            String phase = named(dev.voidcraft.model.hullfield.StealthPhase.values(),
                    w[BridgeMonitorWords.DEFENSE_STEALTH_PHASE]);
            label = "HULL POLARIZATION";
            metric = polarized ? percent(w[BridgeMonitorWords.DEFENSE_CHARGE_PERMILLE]) : "OFF";
            detail1 = "STEALTH " + ("OFF".equals(phase) ? "OFF" : mode + " " + phase);
            detail2 = "BREACH FIELDS " + clamp(w[BridgeMonitorWords.DEFENSE_FIELDS], 0, 99);
            bar1 = "CHARGE " + (polarized ? percent(w[BridgeMonitorWords.DEFENSE_CHARGE_PERMILLE]) : "--");
            bar2 = "EMITTERS " + clamp(w[BridgeMonitorWords.DEFENSE_EMITTERS_ONLINE], 0, 99) + "/"
                    + clamp(w[BridgeMonitorWords.DEFENSE_EMITTERS], 0, 99);
            footer = "CONTAINMENT ALWAYS UP  ALERT " + alert(w[BridgeMonitorWords.DEFENSE_ALERT]);
        } else if (station.role().equals(StationRoles.OPERATIONS)) {
            int emitters = clamp(w[BridgeMonitorWords.OPERATIONS_EMITTERS], 0, 99);
            label = "TRACTOR EMITTERS";
            metric = Integer.toString(emitters);
            detail1 = "ALERT " + alert(w[BridgeMonitorWords.OPERATIONS_ALERT]);
            detail2 = emitters > 0 ? "BEAMS READY" : "NO EMITTER FITTED";
            bar1 = "EMITTERS " + fitted(emitters > 0 ? 1 : 0);
            bar2 = "TARGET  SEAT REQUIRED";
            footer = "BEAMS  SEAT REQUIRED";
        } else {
            label = "MAIN VIEW";
            metric = named(ViewerView.values(), w[BridgeMonitorWords.VIEWER_VIEW]);
            detail1 = "SIGNAL " + named(ViewscreenSignalState.values(), w[BridgeMonitorWords.VIEWER_SIGNAL]);
            detail2 = "ZOOM " + clamp(w[BridgeMonitorWords.VIEWER_ZOOM], 0, 999) + " TRACK "
                    + onOff(w[BridgeMonitorWords.VIEWER_TRACK]);
            bar1 = "CAMERA " + (w[BridgeMonitorWords.VIEWER_CHOSEN] == 1 ? "CHOSEN" : "AUTO");
            bar2 = "SECTORS " + liveSectors(w) + "/6 LIVE";
            footer = "ALERT " + alert(w[BridgeMonitorWords.VIEWER_ALERT]);
        }
        leftText(font, buffers, poses, label, 6, 21, MUTED, 0.85f);
        leftText(font, buffers, poses, metric, 6, 32, profile.accent(), 1.25f);
        leftText(font, buffers, poses, detail1, 6, 51, TEXT, 0.75f);
        leftText(font, buffers, poses, detail2, 6, 63, profile.accent(), 0.75f);
        text(font, buffers, poses, bar1, 6, 80, profile.accent(), 0.8f);
        text(font, buffers, poses, bar2, 6, 98, CYAN, 0.8f);
        text(font, buffers, poses, footer, 6, 122, profile.accent(), 0.7f);
    }

    private static void drawHull(BufferBuilder geometry, Matrix4f matrix, ShipMonitorHull.Snapshot hull,
            float tick, int accent) {
        if (!hull.drawable()) {
            return;
        }
        double angle = tick * 0.008;
        double cosine = Math.cos(angle);
        double sine = Math.sin(angle);
        int stride = Math.max(1, (hull.points().size() + 399) / 400);
        for (int index = 0; index < hull.points().size(); index += stride) {
            ShipMonitorHull.Point point = hull.points().get(index);
            double across = point.x() * cosine - point.z() * sine;
            double depth = point.x() * sine + point.z() * cosine;
            double perspective = 1.0 / (1.0 + (depth + 2.0) * 0.13);
            float x = (float) (140 + across * 17 * perspective);
            float y = (float) (42 - point.y() * 17 * perspective + depth * 2 * perspective);
            if (x >= 108 && x <= 172 && y >= 21 && y <= 63) {
                rect(geometry, matrix, x - 0.55f, y - 0.55f, x + 0.55f, y + 0.55f, 0.005f, accent);
            }
        }
        line(geometry, matrix, 113, 47, 167, 47, 0.4f, 0.004f, MUTED);
        line(geometry, matrix, 140, 25, 140, 63, 0.4f, 0.004f, MUTED);
    }

    private static String hullLabel(ShipMonitorHull.Snapshot hull) {
        return switch (hull.status()) {
            case READY -> "LIVE HULL";
            case COARSE -> "LIVE / COARSE";
            case LOADING -> "HULL LOADING";
            case PARTIAL -> "HULL PARTIAL";
            case NO_SHIP -> "NO HULL LINK";
            case TOO_LARGE -> "HULL TOO LARGE";
        };
    }

    private static int barValue(BridgeStationBlockEntity station, int[] w, boolean second) {
        if (station.role().equals(StationRoles.ENGINEERING)) {
            return clamp(w[second ? BridgeStationBlockEntity.ENG_IDX_COOLANT_PERMILLE
                    : BridgeStationBlockEntity.ENG_IDX_HEAT_PERMILLE], 0, 1000);
        }
        if (station.role().equals(StationRoles.HELM)) {
            return clamp(w[second ? BridgeMonitorWords.HELM_THRUST_PERMILLE
                    : BridgeMonitorWords.HELM_THROTTLE_PERMILLE], 0, 1000);
        }
        if (station.role().equals(StationRoles.TACTICAL)) {
            return w[second ? BridgeMonitorWords.TACTICAL_LAUNCHER_FITTED
                    : BridgeMonitorWords.TACTICAL_WEAPON_FITTED] == 1 ? 1000 : 0;
        }
        if (station.role().equals(StationRoles.SCIENCE)) {
            return second ? (w[BridgeMonitorWords.SCIENCE_APPLY_ALL] == 1 ? 1000 : 0)
                    : (w[BridgeMonitorWords.SCIENCE_ARRAY_COUNT] > 0 ? 1000 : 0);
        }
        if (station.role().equals(StationRoles.CAPTAIN)) {
            return second ? signalBar(w[BridgeMonitorWords.CAPTAIN_SIGNAL])
                    : clamp(w[BridgeMonitorWords.CAPTAIN_CAMERA_SECTORS], 0, 6) * 1000 / 6;
        }
        if (station.role().equals(StationRoles.DAMAGE_CONTROL)) {
            return second ? 0 : clamp(w[BridgeMonitorWords.DAMAGE_ALERT], 0, 2) * 500;
        }
        if (station.role().equals(StationRoles.OPERATIONS)) {
            return second ? 0 : clamp(w[BridgeMonitorWords.OPERATIONS_EMITTERS], 0, 2) * 500;
        }
        if (station.role().equals(StationRoles.DEFENSE)) {
            int emitters = Math.max(1, w[BridgeMonitorWords.DEFENSE_EMITTERS]);
            return second ? clamp(w[BridgeMonitorWords.DEFENSE_EMITTERS_ONLINE], 0, emitters) * 1000 / emitters
                    : (w[BridgeMonitorWords.DEFENSE_POLARIZED] == 1
                            ? clamp(w[BridgeMonitorWords.DEFENSE_CHARGE_PERMILLE], 0, 1000) : 0);
        }
        return second ? liveSectors(w) * 1000 / 6
                : (w[BridgeMonitorWords.VIEWER_CHOSEN] == 1 ? 1000 : 0);
    }

    private static int liveSectors(int[] w) {
        int count = 0;
        for (int index = 0; index < 6; index++) {
            if (w[BridgeMonitorWords.VIEWER_SECTORS + index] == ViewerSectorState.LIVE.ordinal()) {
                count++;
            }
        }
        return count;
    }

    private static String named(Enum<?>[] values, int ordinal) {
        return ordinal >= 0 && ordinal < values.length ? values[ordinal].name().replace('_', ' ') : "--";
    }

    private static String named(String[] values, int ordinal) {
        return ordinal >= 0 && ordinal < values.length ? values[ordinal] : "--";
    }

    static String alert(int ordinal) {
        return switch (ordinal) {
            case 0 -> "NOMINAL";
            case 1 -> "CAUTION";
            case 2 -> "WARNING";
            case 3 -> "CRITICAL";
            default -> "--";
        };
    }

    static String pips(int packed) {
        return (packed / 100) + "/" + ((packed / 10) % 10) + "/" + (packed % 10);
    }

    static int signalBar(int signal) {
        return signal == ViewscreenSignalState.LIVE.ordinal() ? 1000 : 0;
    }

    private static String fitted(int value) {
        return value == 1 ? "1+ FITTED" : "NONE";
    }

    private static String onOff(int value) {
        return value == 1 ? "ON" : "OFF";
    }

    private static String speed(int centimetresPerSecond) {
        return String.format(Locale.ROOT, "%.1f M/S", Math.max(0, centimetresPerSecond) / 100.0);
    }

    private static void orient(PoseStack poses, Direction facing) {
        switch (facing) {
            case NORTH -> { poses.translate(1, 15.2f / 16.0f, FRONT_Z); }
            case SOUTH -> { poses.translate(0, 15.2f / 16.0f, 1 - FRONT_Z); }
            case EAST -> { poses.translate(1 - FRONT_Z, 15.2f / 16.0f, 1); }
            case WEST -> { poses.translate(FRONT_Z, 15.2f / 16.0f, 0); }
            default -> throw new IllegalArgumentException("engineering monitor must face horizontally");
        }
        poses.mulPose(Axis.YP.rotationDegrees(yawFor(facing)));
        poses.translate(1.8f / 16.0f, 0, 0);
    }

    static float yawFor(Direction facing) {
        return switch (facing) {
            case NORTH -> 180;
            case SOUTH -> 0;
            case EAST -> 90;
            case WEST -> 270;
            default -> throw new IllegalArgumentException("engineering monitor must face horizontally");
        };
    }

    static boolean fresh(boolean linked, long clientTick, long serverSnapshotTick) {
        long age = clientTick - serverSnapshotTick;
        return linked && age >= -40 && age <= 140;
    }

    /** The Tactical face's glass: darker, as the holographic console's is. */
    private static final int HOLO_GLASS = 0xFF061019;
    // Opaque tones: the face is drawn without blending.
    private static final int HOLO_GRID = 0xFF0C2029;
    private static final int HOLO_RING = 0xFF2C5E6A;

    /**
     * The Tactical monitor's face in the holographic console's style (Issue #505, ADR-0135 Amendment 3): a faint grid
     * on dark glass and the console's corner ticks. A restyle only: every word and number on it is unchanged.
     */
    private static void holoGrid(BufferBuilder geometry, Matrix4f matrix) {
        for (int x = 12; x < 178; x += 12) {
            line(geometry, matrix, x, 3, x, 133, 0.25f, 0.0025f, HOLO_GRID);
        }
        for (int y = 12; y < 134; y += 12) {
            line(geometry, matrix, 3, y, 177, y, 0.25f, 0.0025f, HOLO_GRID);
        }
    }

    /** The four corners: where each tick starts and which way it runs. */
    private static final float[][] CORNERS = {{3, 3, 1, 1}, {177, 3, -1, 1}, {3, 133, 1, -1}, {177, 133, -1, -1}};

    private static void holoCorners(BufferBuilder geometry, Matrix4f matrix) {
        float t = 9;
        for (float[] c : CORNERS) {
            line(geometry, matrix, c[0], c[1], c[0] + c[2] * t, c[1], 0.8f, 0.006f, CYAN);
            line(geometry, matrix, c[0], c[1], c[0], c[1] + c[3] * t, 0.8f, 0.006f, CYAN);
        }
    }

    /** The holotank's level plane under the hull: its range rings, seen from above at an angle, and a sweep. */
    private static void holoTank(BufferBuilder geometry, Matrix4f matrix, float tick) {
        float cx = 140;
        float cy = 52;
        for (int ring = 1; ring <= 3; ring++) {
            float rx = 10.5f * ring;
            float ry = 3.6f * ring;
            for (int step = 0; step < 32; step++) {
                double a0 = step * Math.PI / 16;
                double a1 = (step + 1) * Math.PI / 16;
                line(geometry, matrix, (float) (cx + Math.cos(a0) * rx), (float) (cy + Math.sin(a0) * ry),
                        (float) (cx + Math.cos(a1) * rx), (float) (cy + Math.sin(a1) * ry), 0.35f, 0.0034f,
                        HOLO_RING);
            }
        }
        // Beneath the hull and its crosshair; still when the viewer has asked for reduced motion.
        double sweep = AccessibilityHolder.get().motionReduced() ? -Math.PI / 4 : tick * 0.05;
        line(geometry, matrix, cx, cy, (float) (cx + Math.cos(sweep) * 31.5f), (float) (cy + Math.sin(sweep) * 10.8f),
                0.5f, 0.0036f, CYAN);
    }

    /** A bar in cells, as every holographic Tactical bar is: the same value, the same colour. */
    private static void cells(BufferBuilder geometry, Matrix4f matrix, float x, float y, float width, float height,
            int permille, int color) {
        rect(geometry, matrix, x, y, x + width, y + height, 0.004f, BACK);
        int count = 24;
        float cell = (width - 2 - (count - 1)) / count;
        int lit = Math.round(Math.max(0, Math.min(1000, permille)) * count / 1000.0f);
        for (int index = 0; index < count; index++) {
            float left = x + 1 + index * (cell + 1);
            rect(geometry, matrix, left, y + 1, left + cell, y + height - 1, 0.005f,
                    index < lit ? color : 0xFF16303C);
        }
    }

    private static void bar(BufferBuilder geometry, Matrix4f matrix, float x, float y, float width,
            float height, int permille, int color) {
        rect(geometry, matrix, x, y, x + width, y + height, 0.004f, BACK);
        rect(geometry, matrix, x + 1, y + 1, x + 1 + (width - 2) * permille / 1000.0f,
                y + height - 1, 0.005f, color);
    }

    private static void line(BufferBuilder geometry, Matrix4f matrix, float x1, float y1, float x2,
            float y2, float width, float z, int color) {
        float length = (float) Math.hypot(x2 - x1, y2 - y1);
        if (length < 0.001f) {
            return;
        }
        float dx = (y2 - y1) * width / length / 2;
        float dy = (x1 - x2) * width / length / 2;
        vertex(geometry, matrix, x1 + dx, y1 + dy, z, color);
        vertex(geometry, matrix, x2 + dx, y2 + dy, z, color);
        vertex(geometry, matrix, x2 - dx, y2 - dy, z, color);
        vertex(geometry, matrix, x1 - dx, y1 - dy, z, color);
    }

    private static void rect(BufferBuilder geometry, Matrix4f matrix, float x1, float y1, float x2,
            float y2, float z, int color) {
        vertex(geometry, matrix, x1, y1, z, color);
        vertex(geometry, matrix, x2, y1, z, color);
        vertex(geometry, matrix, x2, y2, z, color);
        vertex(geometry, matrix, x1, y2, z, color);
    }

    private static void vertex(BufferBuilder geometry, Matrix4f matrix, float x, float y, float z, int color) {
        geometry.vertex(matrix, x, y, z).color((color >> 16) & 255, (color >> 8) & 255,
                color & 255, (color >>> 24) & 255).endVertex();
    }

    private static void text(Font font, MultiBufferSource buffers, PoseStack poses, String value,
            float x, float y, int color, float scale) {
        poses.pushPose();
        try {
            poses.translate(x, y, 0);
            poses.scale(scale, scale, 1);
            font.drawInBatch(value, 0, 0, color, false, poses.last().pose(), buffers,
                    Font.DisplayMode.NORMAL, 0, LightTexture.FULL_BRIGHT);
        } finally {
            poses.popPose();
        }
    }

    /** Keep every role's variable server label inside the left readout column. */
    private static void leftText(Font font, MultiBufferSource buffers, PoseStack poses, String value,
            float x, float y, int color, float scale) {
        float fitted = Math.min(scale, (98 - x) / Math.max(1, font.width(value)));
        text(font, buffers, poses, value, x, y, color, fitted);
    }

    private static String percent(int permille) {
        return clamp(permille, 0, 2000) / 10 + "%";
    }

    private static String output(int watts) {
        if (watts >= 1_000_000) {
            return String.format(Locale.ROOT, "%.1f MW", watts / 1_000_000.0);
        }
        if (watts >= 10_000) {
            return String.format(Locale.ROOT, "%.1f kW", watts / 1_000.0);
        }
        return String.format(Locale.ROOT, "%,d W", watts);
    }

    private static int clamp(int value, int low, int high) {
        return Math.max(low, Math.min(high, value));
    }

    /** Immediate geometry inherits state from the preceding render layer. Restore it for the next one. */
    private static final class DrawState {
        private boolean depth;
        private boolean depthMask;
        private int depthFunction;
        private boolean cull;
        private ShaderInstance shader;

        private void capture() {
            depth = GL11.glIsEnabled(GL11.GL_DEPTH_TEST);
            depthMask = GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK);
            depthFunction = GlStateManager._getInteger(GL11.GL_DEPTH_FUNC);
            cull = GL11.glIsEnabled(GL11.GL_CULL_FACE);
            shader = RenderSystem.getShader();
        }

        private void restore() {
            if (depth) {
                RenderSystem.enableDepthTest();
            } else {
                RenderSystem.disableDepthTest();
            }
            RenderSystem.depthMask(depthMask);
            RenderSystem.depthFunc(depthFunction);
            if (cull) {
                RenderSystem.enableCull();
            } else {
                RenderSystem.disableCull();
            }
            if (shader != null) {
                RenderSystem.setShader(() -> shader);
            }
        }
    }
}
