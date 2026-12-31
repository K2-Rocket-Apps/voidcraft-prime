package dev.voidcraft.adapter.fabric.client.bridge;

import static dev.voidcraft.adapter.fabric.bridge.BridgeStationBlockEntity.*;
import static dev.voidcraft.adapter.fabric.client.bridge.BridgeGlass.*;
import static dev.voidcraft.adapter.fabric.client.bridge.TargetDesk.*;

import dev.voidcraft.adapter.fabric.bridge.TacticalAimButtons;
import dev.voidcraft.adapter.fabric.bridge.TacticalBankButtons;
import dev.voidcraft.adapter.fabric.bridge.TacticalFireControlButtons;
import dev.voidcraft.adapter.fabric.client.tactical.FireResultClientState;
import dev.voidcraft.adapter.fabric.client.transporter.TransporterStatusClient;
import dev.voidcraft.adapter.fabric.client.viewscreen.ViewscreenRenderer;
import dev.voidcraft.adapter.fabric.client.weapon.WeaponFireClientState;
import dev.voidcraft.client.hud.OverlayContact;
import dev.voidcraft.model.firecontrol.FireOutcome;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.client.hud.OverlayKeys;
import dev.voidcraft.client.seat.holo.DashGeometry;
import dev.voidcraft.client.seat.holo.SeatHudModel;
import dev.voidcraft.client.tactical.ShieldPowerControl;
import dev.voidcraft.client.tactical.holo.HoloLayout.Box;
import dev.voidcraft.client.tactical.holo.HoloPage;
import dev.voidcraft.client.tactical.holo.WeaponFamily;
import dev.voidcraft.client.tactical.holo.WeaponsBoard;
import dev.voidcraft.contract.tactical.LauncherReadiness;
import dev.voidcraft.contract.tactical.WeaponMountReadiness;
import dev.voidcraft.model.firecontrol.FireResult;
import dev.voidcraft.model.firecontrol.SalvoCount;
import dev.voidcraft.model.sensor.IffRelation;
import dev.voidcraft.model.sensor.PowerNetworkReading;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.sensor.SensorMode;
import dev.voidcraft.adapter.fabric.bridge.TacticalFleetLinks.Action;
import dev.voidcraft.model.sensor.SubsystemClass;
import dev.voidcraft.model.shield.ShieldColour;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.targeting.AimSpec;
import dev.voidcraft.model.targeting.HullArea;
import dev.voidcraft.model.targeting.TargetGroup;
import dev.voidcraft.model.transporter.TransporterShipStatus;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

/** A Tactical instrument bound to one live menu. No station state is simulated here. */
final class BridgeTactical {
    private final TacticalHoloScreen screen;
    private final TacticalPlotEffects plotEffects = new TacticalPlotEffects();
    // Tac.v, Guns.v and the plot have independent orbit, cut and projection state.
    private final BridgeTable targetTable = new BridgeTable();
    private final BridgeTable ownTable = new BridgeTable();
    private final BridgeTable chart = new BridgeTable();
    private BridgeTable table = targetTable;
    private BridgeGlass g;
    private TacticalHoloFrame f;
    private Box b;
    private List<Part> parts;
    private AimSpec.Salvo selection;
    private int face, overlay;
    private final Windows windows = new Windows();
    private final TacticalContactSheet sheet = new TacticalContactSheet();
    private boolean sheetOpen;
    final BridgeGlass.KeyMotion motion = new BridgeGlass.KeyMotion();
    private boolean full, detail = true, info, follow = true;
    private long changed;
    private HoloPage page;
    private int compact;
    private boolean scienceMap;
    private Box mapSwitch;
    private double magnification = 1;
    private boolean hitView;
    private final int[] eyes = new int[HoloPage.values().length];
    private double yaw, pitch;
    private long cutAt, focusUntil, focusShip = -1, pendingUntil, beamTick = -1;
    private int lens = -1;
    private FireResult latestImpact;
    private WorldPoint focus;
    private double offsetX, offsetY, offsetZ;
    private long viewToken = -1, viewCompleted = -1, lastView;
    private double inset;
    private int aimedPart = -1;
    private long orderStarted = -1;

    static double insetStep(double value, double dt, boolean reduced, boolean firing, long sinceCompletion) {
        double open = firing || sinceCompletion >= 0 && sinceCompletion < 4000 ? 1 : 0;
        return reduced ? open : open + (value - open) * Math.exp(-9 * dt);
    }

    private void updateInset(boolean completed) {
        long token = f.seatDesignates() ? f.designated.token().value() : -1;
        long ship = f.ship.orElse(-1L);
        boolean reset = ship != focusShip || token != viewToken || !screen.bound();
        if (reset) {
            focusShip = ship;
            viewToken = token;
            latestImpact = null;
            viewCompleted = -1;
            inset = 0;
            aimedPart = -1;
        }
        if (volley.active()) {
            if (orderStarted != volley.started()) {
                orderStarted = volley.started();
                latestImpact = null;
            }
            viewCompleted = -1;
            aimedPart = TargetDesk.focused(f, parts);
        } else {
            if (completed && !reset) {
                viewCompleted = f.nowMs;
            }
            aimedPart = -1;
        }
        double dt = Math.min(.25, Math.max(0, (f.nowMs - lastView) * .001));
        lastView = f.nowMs;
        updateFocus(reset, dt);
        boolean fresh = token > 0 && f.reportHeldTicks <= 20 && screen.bound();
        inset = fresh ? insetStep(inset, dt, f.config.motionReduced(), volley.active(),
                viewCompleted < 0 ? -1 : f.nowMs - viewCompleted) : 0;
    }

    // The contact names the result. Only an already visible beam from this ship near that
    // contact can supply a point. Never request a transform or a block from the other ship.
    private void updateFocus(boolean reset, double dt) {
        boolean live = !reset && viewToken > 0 && focusShip >= 0 && f.reportHeldTicks <= 20 && !f.foreignTarget;
        if (!live) {
            latestImpact = null;
        } else {
            for (var shot : f.arrivals) {
                if (shot.contact().filter(f.designated.token()::equals).isPresent()
                        && (shot.outcome() == FireOutcome.HIT_SHIELD || shot.outcome() == FireOutcome.HIT_HULL)) {
                    latestImpact = shot;
                    pendingUntil = f.nowMs + 250;
                }
            }
        }
        if (!live || !f.designated.positioned() || !f.designated.sized()) {
            pendingUntil = focusUntil = 0;
            beamTick = WeaponFireClientState.tick();
            focus = null;
            offsetX = offsetY = offsetZ = 0;
            return;
        }
        double x = f.designated.positionX(), y = f.designated.positionY(), z = f.designated.positionZ();
        if (pendingUntil > f.nowMs) {
            long tick = WeaponFireClientState.tick();
            var beams = WeaponFireClientState.effects().tracers(tick);
            for (int i = beams.size() - 1; i >= 0; i--) {
                var beam = beams.get(i);
                if (beam.startTick() <= beamTick || tick - beam.startTick() > 5 || !beam.hit()
                        || beam.shipId() != focusShip || beam.worldSpan().isEmpty()) {
                    continue;
                }
                var point = beam.worldSpan().get().endpoint();
                if (nearHull(point, x, y, z, f.designated.hullRadiusMetres())) {
                    focus = point;
                    focusUntil = f.nowMs + 850;
                    beamTick = beam.startTick();
                    pendingUntil = 0;
                    break;
                }
            }
        }
        if (focus != null && (f.nowMs >= focusUntil || !nearHull(focus, x, y, z, f.designated.hullRadiusMetres()))) {
            focus = null;
        }
        double k = f.config.motionReduced() ? 1 : 1 - Math.exp(-4 * dt);
        offsetX += ((focus == null ? 0 : focus.x() - x) - offsetX) * k;
        offsetY += ((focus == null ? 0 : focus.y() - y) - offsetY) * k;
        offsetZ += ((focus == null ? 0 : focus.z() - z) - offsetZ) * k;
    }

    static boolean nearHull(WorldPoint point, double x, double y, double z, double radius) {
        double dx = point.x() - x, dy = point.y() - y, dz = point.z() - z;
        return radius > 0 && Double.isFinite(radius) && dx * dx + dy * dy + dz * dz <= radius * radius * 2.25;
    }

    String fireStop() {
        return volley.stoppedBy();
    }

    boolean firing() {
        return volley.active();
    }

    double unit() {
        return g == null ? 1 : g.k;
    }

    Box tableBounds() {
        return full ? new Box(2, g.table.y(), g.w - 4, g.table.h()) : g.table;
    }

    long buildMillis(long expected) {
        return targetTable.buildMillis(expected);
    }

    String projectorSample() {
        return page == HoloPage.TARGET ? targetTable.projectorSample() : "";
    }

    void selecting(long expected, long now) {
        long current = f != null && f.seatDesignates() ? f.designated.token().value() : -1;
        if (expected != current) {
            volley.hold();
            targetTable.trace.cancel();
            screen.confirmUntil = 0;
        }
        targetTable.reveal.request(current, expected, now);
    }

    boolean dragCamera(double x, double y) {
        if (page == HoloPage.TARGET && screen.slicing) {
            return false;
        }
        hand();
        if (page == HoloPage.BATTLESPACE || page == HoloPage.FLEET) {
            var view = page == HoloPage.FLEET ? fleetView : mapView;
            double step = net.minecraft.client.Minecraft.getInstance().getWindow().getGuiScale()
                    / (f.layout.unit() * g.k);
            view.angle -= x * step * .0125;
            view.pitch = Math.max(-.6, Math.min(1.45, view.pitch + y * step * .010));
            view.touched = f.nowMs;
            return true;
        }
        if (page != HoloPage.VIEW || !follow) {
            return false;
        }
        double step = Minecraft.getInstance().getWindow().getGuiScale() / (f.layout.unit() * g.k);
        yaw = Math.max(-1.45, Math.min(1.45, yaw - x * step * .010));
        pitch = Math.max(-1.1, Math.min(1.2, pitch + y * step * .008));
        return true;
    }

    boolean zoomCamera(double delta) {
        hand();
        if (page == HoloPage.BATTLESPACE || page == HoloPage.FLEET) {
            var view = page == HoloPage.FLEET ? fleetView : mapView;
            view.zoom = Math.max(.6, Math.min(7, view.zoom * Math.pow(1.14, delta)));
            view.touched = f.nowMs;
            return true;
        }
        if (page != HoloPage.VIEW || !follow && HoloExteriorView.showing() != HoloExteriorView.Source.FWD) {
            return false;
        }
        magnification = Math.max(follow ? .4 : 1, Math.min(4, magnification * Math.pow(1.15, delta)));
        return true;
    }
    private final TacticalVolley volley = new TacticalVolley();
    private final TacticalCues cues = new TacticalCues();

    BridgeTactical(TacticalHoloScreen host) {
        screen = host;
    }

    private final TacticalCanvas canvas = new TacticalCanvas();

    void releaseSurfaces() {
        canvas.release();
        targetTable.releaseSurface();
        ownTable.releaseSurface();
        chart.releaseSurface();
    }

    private static String t(String key) {
        return Component.translatable("voidcraft.tactical.bridge." + key).getString();
    }

    private static String t(String key, int count) {
        return Component.translatable("voidcraft.tactical.bridge." + key, count).getString();
    }

    private static String upper(Component text) {
        return text.getString().toUpperCase(Locale.ROOT);
    }

    private Runnable send(int id) {
        return () -> screen.send(id);
    }

    private boolean engaged() {
        return screen.engage().phase() != dev.voidcraft.model.automation.EngagementPhase.OFF;
    }

    private void toggleAll() {
        volley.hold();
        screen.send(engaged() ? TacticalFireControlButtons.HOLD_FIRE : BUTTON_TACTICAL_ENGAGE_ALL);
    }

    private void letGo() {
        targetTable.trace.cancel();
        volley.hold();
        if (f.seatDesignates() && !(aim(f) instanceof AimSpec.Centre)) {
            screen.send(TacticalAimButtons.CENTRE);
        }
    }

    private Runnable fire() {
        if (volley.active()) {
            return volley::hold;
        }
        if (engaged()) {
            return send(TacticalFireControlButtons.HOLD_FIRE);
        }
        if (!f.seatDesignates() || aim(f) instanceof AimSpec.Centre
                || targetTable.reveal.warming(f.designated.token().value(), f.nowMs, false) >= 0) {
            return null;
        }
        if (selection != null) {
            if (volley.picksOffline() || TacticalVolley.disableComplete(selection, outOfFight())) {
                return null;
            }
            return volley.ready(f) ? () -> volley.toggle(screen, f, parts) : null;
        }
        return f.banks.fireAllBearing().enabled() ? send(TacticalBankButtons.FIRE_ALL_BEARING) : null;
    }

    private void engageKey(KeyRect box) {
        boolean stop = volley.active() || engaged();
        g.fire(box, t(stop ? "hold_fire" : "fight_all"), stop ? fire() : this::toggleAll, stop);
    }

    private void show(HoloPage next) {
        overlay = 0;
        screen.show(next);
    }

    boolean shortcut(int key) {
        if (key != GLFW.GLFW_KEY_SPACE) {
            volley.cancelHandoff();
        }
        if (key == GLFW.GLFW_KEY_ESCAPE && sheetOpen) {
            sheet.close();
            sheetOpen = false;
            return true;
        }
        if (key == GLFW.GLFW_KEY_ESCAPE && (overlay != 0 || full)) {
            overlay = 0;
            full = false;
            return true;
        }
        if (f == null || page == null) {
            return false;
        }
        if (key == GLFW.GLFW_KEY_SPACE) {
            var action = fire();
            if (action != null && overlay == 0) {
                action.run();
            }
            return true;
        }
        switch (key) {
            case GLFW.GLFW_KEY_C -> cycleCamera();
            case GLFW.GLFW_KEY_R -> letGo();
            case GLFW.GLFW_KEY_E -> toggleAll();
            case GLFW.GLFW_KEY_H -> overlay = overlay == 1 ? 0 : 1;
            case GLFW.GLFW_KEY_J -> overlay = overlay == 2 ? 0 : 2;
            case GLFW.GLFW_KEY_O -> overlay = overlay == 3 ? 0 : 3;
            case GLFW.GLFW_KEY_F -> full = !full;
            case GLFW.GLFW_KEY_Y -> show(HoloPage.TARGET);
            case GLFW.GLFW_KEY_I -> show(HoloPage.VIEW);
            default -> { return false; }
        }
        return true;
    }

    void render(TacticalHoloFrame frame, Minecraft client) {
        frame.pen.flushText();
        boolean sampled = canvas.begin(client, frame.pen);
        try {
            drawDesk(frame, client);
        } finally {
            if (sampled) {
                try {
                    frame.pen.reset();
                } finally {
                    canvas.present(client);
                }
            }
        }
    }

    private void drawDesk(TacticalHoloFrame frame, Minecraft client) {
        f = frame;
        windows.read(screen.bound(), f.ship.orElse(0L), TransporterStatusClient.received(), f.nowMs,
                TransporterStatusClient.status());
        ownTable.windowMask = windows.mask;
        g = new BridgeGlass(f, motion);
        fleetSources.clear();
        fleetDestinations.clear();
        if (page != TacticalHoloScreen.page()) {
            volley.cancelHandoff();
            sheet.close();
            page = TacticalHoloScreen.page();
            scienceMap = false;
            compact = 0;
            draggingFrom = assign = -1;
            changed = f.nowMs;
            overlay = 0;
        }
        table = switch (page) {
            case DEFENSE, WEAPONS -> ownTable;
            case BATTLESPACE, FLEET -> chart;
            default -> targetTable;
        };
        if (page != HoloPage.TARGET) {
            targetTable.forgetUndisclosed(f);
        }
        g.entering = f.config.motionReduced() ? 1 : Math.min((f.nowMs - changed) * .001, g.time - .5175);
        g.p.alpha = 1;
        g.pass(BridgePrograms.GLASS);
        b = g.rail.inset(g.u(4));
        parts = tableParts(f);
        sheetOpen = sheet.visible(f.seatDesignates() ? f.designated.token().value() : 0,
                page == HoloPage.TARGET && overlay == 0 && !f.foreignTarget);
        targetTable.sheetOpen = sheetOpen;
        selection = aim(f) instanceof AimSpec.Salvo s ? s : null;
        if (page != HoloPage.TARGET || screen.tab != 1 || overlay != 0 || !screen.bound() || client.isPaused()) {
            targetTable.trace.cancel();
        }
        var ready = targetTable.trace.step(f.seatDesignates() ? f.designated.token().value() : -1,
                networks(contact(f)), f.nowMs, f.config.motionReduced());
        if (ready != null) {
            pickNetwork(ready);
        }
        boolean wasFiring = volley.active();
        if (overlay != 0 || client.isPaused() || engaged()) {
            volley.hold();
        } else {
            volley.update(screen, f, parts);
        }
        table.firing = volley.active();
        table.fixed = eyes[page.ordinal()] != 0;
        targetTable.picksOffline = volley.picksOffline();
        boolean completed = wasFiring && !volley.active()
                && (targetTable.picksOffline || "cant_fight_now".equals(volley.stoppedBy()));
        if (!screen.bound() || f.ship.orElse(-1L) != focusShip) {
            targetTable.reveal.clear();
        }
        updateInset(completed);
        if (screen.bound()) {
            cues.tick(f, selection, parts, volley.active(), completed, targetTable.reveal);
        } else {
            cues.clearSeat();
        }
        recordEvents();
        if (page == HoloPage.DEFENSE && windows.opened != 0) {
            for (int side = 0; side < 6; side++) {
                if ((windows.opened & (1 << side)) != 0) {
                    announce(Component.translatable("voidcraft.tactical.bridge.window_open", faceName(side))
                            .getString(), VIOLET, false);
                }
            }
        }
        if (completed) {
            targetTable.completedAt = f.nowMs;
            announce(t(targetTable.picksOffline ? "picks_offline" : "cant_fight_now"), GOLD, true);
        } else if (wasFiring && !volley.active() && volley.stoppedBy() != null
                && screen.bound() && f.seatDesignates()) {
            if ("scan_expired".equals(volley.stoppedBy())) {
                announce(t("scan_expired"), GOLD, false);
            } else {
                logEvent(t(volley.stoppedBy()), GOLD);
            }
        }
        Box box = tableBounds();
        if (page != HoloPage.WEAPONS || overlay != 0 || !armed()) {
            confirmUntil = 0;
        }
        table.gun = gun;
        table.selectedFace = face;
        if (page == HoloPage.TARGET) {
            for (int i = 0; i < 6; i++) {
                table.charge[i] = facePermille(i) * .001;
            }
        }
        if (!screen.bound()) {
            g.text(upper(Component.translatable("voidcraft.tactical.holo.unbound")), 12, g.h / 2, g.w - 24, GOLD);
        } else {
            if (page == HoloPage.VIEW) {
                camera(client, box);
            } else {
                table.begin(g, box);
                switch (page) {
                    case TARGET -> {
                        long token = f.seatDesignates() ? f.designated.token().value() : -1;
                        var order = aim(f);
                        if (screen.framedToken != token || !order.equals(screen.framedAim)) {
                            if (screen.framedToken != token || order instanceof AimSpec.Centre) {
                                screen.cut = 1;
                            }
                            releasePreset();
                            screen.framedToken = token;
                            screen.framedAim = order;
                            screen.focusAt = f.nowMs;
                        }
                        table.outOfFight = outOfFight();
                        table.ship(screen, false, false, parts, toward());
                    }
                    case BATTLESPACE, FLEET -> plot(box);
                    case WEAPONS, DEFENSE -> table.ship(screen, true, page == HoloPage.DEFENSE, parts, -1);
                    default -> { }
                }
                table.end();
            }
            if (page == HoloPage.TARGET) {
                targetCard(box);
                if (!table.warming && !sheetOpen && inset > .02 && overlay == 0) {
                    firingView(client, box);
                }
            } else if (page == HoloPage.WEAPONS || page == HoloPage.DEFENSE) {
                double left = box.x() + 5 * g.k, mid = 32.5 * g.k;
                String title = t("your_ship");
                g.p.shade(box.x(), 22 * g.k, box.right(), 46 * g.k, 0x02070c, .8, .8, 0, 0);
                BridgeIcon.SHIP.draw(g, left + 5.5 * g.k, mid, 11 * g.k, GREEN, 1);
                g.text(title, left + 15 * g.k, mid, box.w() / 2, GREEN);
                // Guns.title displays the mean charge of the six faces, including collapsed faces.
                var charges = ownCharges();
                if (charges != null && f.readout.orElseThrow().tactical().regions().size() == 6) {
                    int percent = (int) (Math.round(java.util.Arrays.stream(charges).sum() * 1000) / 60);
                    g.text(percent + "%", left + (22 + length(title)) * g.k, mid, 39 * g.k, 0x45c8ff);
                }
                shipsKey(box);
                if (page == HoloPage.DEFENSE) {
                    faceLabels(box);
                }
            }
            if (page == HoloPage.TARGET || page == HoloPage.BATTLESPACE || page == HoloPage.DEFENSE) {
                drawBanners(box);
            }
            foot(box);
            if (!full) {
                g.fill(box.right(), 0, g.w - box.right(), g.h, 0x030a11, 1);
                g.p.shade(box.right() - 8 * g.k, box.y(), box.right(), box.bottom(), 0x03080e, 0, .8, .8, 0);
                g.panel(g.side.panel(), CYAN);
                try {
                    switch (page) {
                        case TARGET -> target();
                        case BATTLESPACE -> contacts();
                        case WEAPONS -> guns();
                        case DEFENSE -> shields();
                        case VIEW -> optics();
                        case FLEET -> fleet();
                    }
                } finally {
                    g.endRow();
                }
            }
        }
        g.sweep(box);
        bars();
        if (overlay == 0 && page == HoloPage.FLEET) {
            dragOrder();
        }
        if (overlay != 0) {
            popup();
        }
        if (overlay == 0) {
            for (int i = f.keys.size() - 1; i >= 0; i--) {
                var key = f.keys.get(i);
                if (f.over(key.box())) {
                    if (key.tooltip() != null) {
                        String note = key.tooltip().getString();
                        int width = Math.min(g.w / 3, g.u(length(note) + 12));
                        int x = Math.min((int) f.mouseX + 5, g.w - width - 3);
                        int y = Math.max(4, (int) f.mouseY - g.u(18));
                        g.panel(new Box(x, y, width, g.u(14)), CYAN);
                        g.text(note, x + 5, y + g.u(7), width - 10, INK);
                    }
                    break;
                }
            }
        }
        if (f.boot < 1) {
            startup();
        }
        g.p.flushText();
        g.p.program(f, null);
    }

    private String vessel() {
        String name = screen.vesselName();
        if (!name.isEmpty()) {
            return name;
        }
        return f.ship.map(id -> Component.translatable("voidcraft.tactical.bridge.vessel", id).getString())
                .orElse("");
    }

    private static String typed(String value, double progress) {
        return value.substring(0, (int) Math.round(value.length() * Math.min(1, Math.max(0, progress))));
    }

    private void startup() {
        double boot = f.boot, k = g.k;
        double veil = 1 - BridgeGlass.out((boot - .45) / .5);
        g.pass(BridgePrograms.GLASS);
        g.fill(0, g.table.y(), g.w, g.table.h(), 0x01040a, .94 * veil);
        double fraction = BridgeGlass.out(boot / .4);
        double opacity = Math.min(1, (1 - boot) / .3) * .9;
        g.p.additive();
        trace(full ? tableBounds() : g.table, fraction, opacity);
        if (!full) {
            trace(g.rail, fraction, opacity);
        }
        g.p.normal();
        if (veil <= .02) {
            return;
        }
        String name = t("tactical");
        String console = typed(name, (boot - .12) / .45);
        if (console.length() < name.length() && (f.config.flashReduced() || Math.sin(g.time * 20) > 0)) {
            console += "_";
        }
        double cx = g.table.x() + g.table.w() * .5, cy = g.table.y() + g.table.h() * .42;
        double width = Math.min(160 * k, g.table.w() * .5);
        g.p.alpha = veil;
        g.print(console, cx, cy - 9 * k, g.table.w(), 2, blend(CYAN, WHITE, .5), 1);
        g.p.alpha = veil * .9;
        g.print(typed(vessel(), (boot - .25) / .35), cx, cy + 9.5 * k, g.table.w(), 1, INK, 1);
        g.p.alpha = veil;
        g.print(t("starting"), cx, cy + 23.5 * k, g.table.w(), 1, DIM, 1);
        g.fill(cx - width / 2, cy + 32 * k, width, 2 * k, CYAN, .25);
        g.p.additive();
        g.fill(cx - width / 2, cy + 32 * k, width * BridgeGlass.out(boot / .9), 2 * k, CYAN, .95);
        g.p.normal();
        g.p.alpha = 1;
    }

    private void trace(Box box, double fraction, double opacity) {
        double x = box.x() + 2 * g.k, y = box.y() + 2 * g.k;
        double w = box.w() - 4 * g.k, h = box.h() - 4 * g.k;
        double remaining = 2 * (w + h) * fraction;
        for (int i = 0; i < 4 && remaining > 0; i++) {
            double side = i % 2 == 0 ? w : h;
            double step = Math.min(remaining, side);
            double endX = x + (i == 0 ? step : i == 2 ? -step : 0);
            double endY = y + (i == 1 ? step : i == 3 ? -step : 0);
            g.p.line(x, y, endX, endY, CYAN, opacity, 1.2 * g.k);
            if (step < side && !f.config.flashReduced()) {
                g.fill(endX - 2 * g.k, endY - 2 * g.k, 4 * g.k, 4 * g.k, WHITE, opacity);
            }
            x = endX;
            y = endY;
            remaining -= side;
        }
    }

    private double tabPosition, tabVelocity;
    private long tabTime;

    private void bars() {
        int h = g.table.y();
        double keyY = 3 * g.k, keyH = 16 * g.k;
        g.fill(0, 0, g.w, h, 0x030a12, 1);
        g.fill(0, h - .4 * g.k, g.w, .9 * g.k, CYAN, .5);
        g.p.shade(0, h, g.w, h + g.u(4), CYAN, .14, .14, 0, 0);
        String title = t("tactical");
        int reveal = (int) Math.round(title.length() * Math.max(0, Math.min(1, (f.boot - .15) / .4)));
        g.print(title.substring(0, reveal), g.u(8), 11.25 * g.k, g.w * .135, 1.5, blend(CYAN, WHITE, .55), 0);
        double tw = Math.max(54, Math.min(88, (g.w / g.k - 420) / 6));
        double x = g.w - g.k * (2 + 6 * (tw + 2));
        double vesselX = (16 + 1.5 * length(title)) * g.k;
        g.print(vessel(), vesselX, 12 * g.k, g.w - vesselX, 1, blend(CYAN, DIM, .5), 0);
        boolean waiting = screen.fleet().pending() != Action.NONE;
        g.capped(new KeyRect(x - 170 * g.k, keyY, 80 * g.k, keyH), "J", t("tablet"), null,
                0x65b4ee, overlay == 2, () -> shortcut(GLFW.GLFW_KEY_J));
        KeyRect orders = new KeyRect(x - 86 * g.k, keyY, 80 * g.k, keyH);
        g.capped(orders, "O", t("orders") + (waiting ? " !" : ""), null, waiting ? GOLD : CYAN,
                overlay == 3 || waiting, () -> shortcut(GLFW.GLFW_KEY_O));
        double ox = orders.x() + orders.w() - 6 * g.k, oy = orders.y() + 8 * g.k;
        g.p.line(ox - 3 * g.k, oy - g.k, ox, oy + 2 * g.k, CYAN, 1, g.k);
        g.p.line(ox, oy + 2 * g.k, ox + 3 * g.k, oy - g.k, CYAN, 1, g.k);
        for (HoloPage tab : HoloPage.values()) {
            int i = tab.ordinal();
            KeyRect at = new KeyRect(x + i * (tw + 2) * g.k, keyY, tw * g.k, keyH);
            g.capped(at, Integer.toString(i + 1), upper(Component.translatable(tab.nameKey())), BridgeIcon.PAGE[i],
                    CYAN, page == tab, () -> show(tab));
        }
        double dt = Math.max(0, Math.min(.05, (f.nowMs - tabTime) * .001));
        if (tabTime == 0 || f.config.motionReduced()) {
            tabPosition = page.ordinal();
            tabVelocity = 0;
        }
        tabTime = f.nowMs;
        for (int i = 0; i < 2; i++) {
            tabVelocity += ((page.ordinal() - tabPosition) * 220 - tabVelocity * 24) * dt * .5;
            tabPosition += tabVelocity * dt * .5;
        }
        g.p.additive();
        g.fill(x + g.k * (tabPosition * (tw + 2) + 6), h - 1.2 * g.k, (tw - 12) * g.k, 1.8 * g.k, CYAN, 1);
        g.p.normal();
        int y = g.table.bottom(), gap = g.u(4);
        g.fill(0, y, g.w, g.h - y, 0x030a11, 1);
        Box commands = new Box(gap, y, g.w - 2 * gap, g.h - y - gap);
        g.panel(commands, CYAN);
        double kw = (g.w - 37 * g.k) / 8;
        int hover = -1;
        boolean holding = volley.active() || engaged();
        boolean picked = !(aim(f) instanceof AimSpec.Centre);
        String[] labels = {t("t_next_ship"), t("r_let_go"), holding ? t("spc_hold") : t("spc_fire"),
                t("g_torpedo"),
                t(engaged() ? "e_stop_all" : "e_fight_all"), cameraKey(), t("h_help"),
                full ? t("f_smaller") : t("f_full_view")};
        Runnable[] actions = {send(BUTTON_TACTICAL_DESIGNATE_NEXT),
                picked || volley.active() ? this::letGo : null, fire(),
                f.banks.torpedoSalvo().enabled() ? send(TacticalBankButtons.TORPEDO_SALVO) : null,
                this::toggleAll, this::cycleCamera, () -> shortcut(GLFW.GLFW_KEY_H),
                () -> shortcut(GLFW.GLFW_KEY_F)};
        int[] colour = {VIOLET, CYAN, holding ? GOLD : RED, GOLD, RED, CYAN, VIOLET, CYAN};
        for (int i = 0; i < labels.length; i++) {
            KeyRect key = new KeyRect(8 * g.k + i * (kw + 3 * g.k), y + 3 * g.k, kw, 20 * g.k);
            if (f.over(key.bounds())) {
                hover = i;
            }
            boolean selected = switch (i) {
                case 2 -> holding;
                case 4 -> engaged();
                case 5 -> page != HoloPage.VIEW && eyes[page.ordinal()] != 0;
                case 6 -> overlay == 1;
                case 7 -> full;
                default -> false;
            };
            int split = labels[i].indexOf(' ');
            if (split > 0) {
                g.capped(key, labels[i].substring(0, split), labels[i].substring(split + 1), null,
                        colour[i], selected, actions[i]);
            } else {
                g.key(key.bounds(), labels[i], colour[i], selected, actions[i]);
            }
        }
        if (g.h - y > g.u(40)) {
            footnotes(y + g.u(31), hover);
        }
    }

    private void footnotes(int y, int hover) {
        int pad = g.u(11), half = g.w / 2 - g.u(14);
        var latest = events.peekFirst();
        if (hover >= 0) {
            String key = hover == 5 && page == HoloPage.VIEW ? "camera_next" : "hint_" + hover;
            g.text(t(key), pad, y, half, WHITE);
        } else if (latest == null) {
            g.text(t("seat_ready"), pad, y, half, DIM);
        } else {
            g.text(latest.message(), pad, y, half, blend(latest.tint(), WHITE, .3));
        }
        var alert = screen.newestAlert(f);
        if (alert != null) {
            var message = dev.voidcraft.adapter.fabric.client.alert.ShipAlertDrawing.rowText(alert);
            g.right(message.getString(), g.w - pad, y, half, alert.colorArgb() & 0xFFFFFF);
            return;
        }
        double[] charge = HoloDefensePage.charges(f);
        if (charge == null || charge.length == 0) {
            return;
        }
        int down = -1;
        boolean allDown = true;
        for (int i = 0; i < charge.length; i++) {
            if (charge[i] <= 0) {
                down = i;
            } else {
                allDown = false;
            }
        }
        String status = allDown ? t("shields_down") : down < 0 ? t("ship_fine")
                : Component.translatable("voidcraft.tactical.bridge.face_down",
                        faceName(down).toLowerCase(Locale.ROOT)).getString();
        int warning = f.config.flashReduced() || Math.sin(g.time * 10) > -.3 ? RED : 0xffb0a8;
        g.right(status, g.w - pad, y, half, down < 0 ? GREEN : warning);
    }

    private void shipsKey(Box box) {
        Box link = new Box(box.right() - g.u(69), box.y() + g.u(3), g.u(66), g.u(19));
        g.pictured(link, BridgeIcon.SHIP, t("ships"), CYAN, false, () -> show(HoloPage.BATTLESPACE), false);
    }

    private void foot(Box box) {
        int y = box.bottom() - g.u(24), h = g.u(18);
        g.key(new Box(box.right() - g.u(212), y, g.u(86), h), t("i_cam"), CYAN, false, () -> show(HoloPage.VIEW));
        g.pictured(new Box(box.right() - g.u(122), y, g.u(118), h), BridgeIcon.VIEW,
                t("y_hologram"), CYAN, false, () -> show(HoloPage.TARGET), false);
    }

    private void popup() {
        int width = Math.min(g.w / 2, g.u(245));
        Box pane = new Box((g.w - width) / 2, g.u(29), width, g.u(188));
        g.fill(0, g.table.y(), g.w, g.table.h(), DARK, .58);
        g.hit(new Box(0, 0, g.w, g.h), () -> overlay = 0, null);
        g.panel(pane, CYAN);
        Box r = pane.inset(8);
        g.text(overlay >= 4 ? upper(Component.translatable(f.board.selected().nameKey()))
                : overlay == 1 ? t("tactical_help") : overlay == 2 ? t("tablet") : t("orders"),
                r.x(), r.y() + 6, r.w(), CYAN);
        if (overlay >= 4) {
            bank(r);
        } else if (overlay == 1) {
            int line = 1;
            for (String s : List.of(t("drag_to_orbit_wheel_to_zoom"), t("right_drag_to_pan"),
                    t("click_a_part_or_drag_a_box"), t("1_6_pages_t_next_ship_r_let_go"),
                    t("space_fire_g_torpedo_e_fight_all"), t("esc_leave_seat"))) {
                g.text(s, r.x(), r.y() + g.u(7 + 16 * line++), r.w(), INK);
            }
        } else if (overlay == 2) {
            for (HoloPage tab : HoloPage.values()) {
                g.key(cell(r, tab.ordinal(), 2, r.y() + g.u(20), g.u(22)),
                        upper(Component.translatable(tab.nameKey())), CYAN, tab == page, () -> show(tab));
            }
            g.key(cell(r, 0, 1, r.y() + g.u(102), g.u(19)), t("leave_seat"), RED, false, screen::onClose);
        } else if (screen.fleet().pending() != Action.NONE) {
            proposal(r, r.y() + g.u(24));
        } else {
            row(r, 0, t("scan_target"), TacticalFireControlButtons.SCAN_TARGET);
            row(r, 1, t("pursue"), BUTTON_TACTICAL_PURSUE);
            row(r, 2, t(engaged() ? "hold_fire" : "fight_all"),
                    engaged() ? TacticalFireControlButtons.HOLD_FIRE : BUTTON_TACTICAL_ENGAGE_ALL);
            row(r, 3, t("release_target"), BUTTON_TACTICAL_RELEASE_TARGET);
            row(r, 4, t("science_mark"), TacticalAimButtons.MARK);
            int slot = 0;
            for (SensorMode mode : List.of(SensorMode.PASSIVE, SensorMode.ACTIVE, SensorMode.FOCUSED)) {
                g.key(cell(r, slot++, 3, r.y() + g.u(132), g.u(16)), mode.name(), CYAN, false,
                        send(TacticalFireControlButtons.keyOf(mode)));
            }
        }
        g.key(cell(r, 0, 2, r.bottom() - g.u(20), g.u(20)), t("classic"), GOLD, false, screen::openClassic);
        g.key(cell(r, 1, 2, r.bottom() - g.u(20), g.u(20)), t("back"), CYAN, false, () -> overlay = 0);
    }

    private void row(Box r, int i, String text, int id) {
        g.key(cell(r, i, 1, r.y() + g.u(17), g.u(19)), text, CYAN, false, () -> {
            screen.send(id);
            overlay = 0;
        });
    }

    private int heading(String title, String sub) {
        int tint = page == HoloPage.TARGET && selection != null ? volley.active() ? 0xff7a6a : GOLD : CYAN;
        return heading(title, sub, tint);
    }

    private final String[] prompts = new String[HoloPage.values().length];
    private final long[] promptedAt = new long[prompts.length];

    private int heading(String title, String sub, int tint) {
        int slot = page.ordinal();
        if (!title.equals(prompts[slot])) {
            prompts[slot] = title;
            promptedAt[slot] = f.nowMs;
        }
        double remaining = f.config.motionReduced() ? 0 : Math.exp(-.009 * (f.nowMs - promptedAt[slot]));
        double alpha = g.p.alpha;
        var rail = g.side;
        double size = (length(title) - 1) * 1.5 * g.k < rail.width() - 2 * g.k ? 1.5 : 1;
        g.p.alpha *= 1 - .75 * remaining;
        g.print(title, rail.x() + 8 * remaining * g.k, rail.titleCentre(size), rail.width(), size, tint, 0);
        g.p.alpha = .95 * alpha;
        g.text(sub, rail.x(), rail.hintCentre(), rail.width(), INK);
        g.p.alpha = alpha;
        return (int) Math.round(rail.controls());
    }

    private void metric(Box r, int y, String name, String value, int rgb) {
        g.text(name, r.x(), y, r.w() * .48, DIM);
        g.right(value, r.right(), y, r.w() * .5, rgb);
        g.fill(r.x(), y + 6.5 * g.k, r.w(), .5 * g.k, CYAN, .16);
    }

    private static String panelName(TargetGroup group) {
        return switch (group) {
            case PROPULSION -> t("engines");
            case EWAR -> t("thrust");
            default -> upper(word("group." + lower(group)));
        };
    }

    private int count(TargetGroup group, boolean active) {
        int count = 0;
        for (Part part : parts) {
            if (group.onPanel(part.type(), part.function()) && (!active || part.hp() > 0)) {
                count++;
            }
        }
        return count;
    }

    private final double[] systemLevels = new double[TargetGroup.values().length];
    private final long[] systemUpdated = new long[systemLevels.length], systemLost = new long[systemLevels.length];
    private final boolean[] systemDown = new boolean[systemLevels.length];
    private long gaugeToken = -1;

    private boolean systemGauge(TargetGroup group, int n) {
        long token = f.designated == null ? -1 : f.designated.token().value();
        if (token != gaugeToken) {
            java.util.Arrays.fill(systemUpdated, 0);
            java.util.Arrays.fill(systemLost, 0);
            gaugeToken = token;
        }
        int i = group.ordinal(), tint = SYSTEM[i];
        double health = 0;
        boolean known = n > 0;
        for (var part : parts) {
            if (group.onPanel(part.type(), part.function())) {
                known &= part.hp() >= 0;
                health += part.hp() > 0 ? Math.max(.2, Math.min(1, part.hp() / 100.)) : 0;
            }
        }
        boolean out = known && health == 0;
        if (out && !systemDown[i] && systemUpdated[i] > 0) {
            systemLost[i] = f.nowMs;
            String name = panelName(group);
            announce(name + " " + t("offline"), tint, true);
        }
        systemDown[i] = out;
        double dt = systemUpdated[i] == 0 || f.config.motionReduced() ? 10 : (f.nowMs - systemUpdated[i]) * .001;
        systemUpdated[i] = known ? f.nowMs : 0;
        systemLevels[i] += (health / Math.max(1, n) - systemLevels[i]) * (1 - Math.exp(-7 * dt));
        return known;
    }

    private static final List<TargetGroup> SHIP_ORDER = List.of(TargetGroup.POWER, TargetGroup.WEAPONS,
            TargetGroup.PROPULSION, TargetGroup.EWAR, TargetGroup.SHIELDS, TargetGroup.SENSORS,
            TargetGroup.DEFENSE, TargetGroup.SUPPORT);

    private void wholeShip(int y) {
        boolean destroy = selection != null && selection.whole() && selection.destroy();
        double k = g.k, x = b.x(), w = b.w();
        g.paint(x, y, w, 53 * k, 5, GOLD, 0x0a1c28, 0x050d14, .9, .8, .8);
        g.text(t(destroy ? "hit_it_all" : "hit_in_order"), x + 7 * k, y + 9.5 * k, w - 14 * k, WHITE);
        double step = (w - 10 * k) / SHIP_ORDER.size();
        Part focus = aimedPart >= 0 && aimedPart < parts.size() ? parts.get(aimedPart) : null;
        for (int i = 0; i < SHIP_ORDER.size(); i++) {
            var group = SHIP_ORDER.get(i);
            int slot = group.ordinal(), tint = SYSTEM[slot], n = count(group, false);
            boolean known = systemGauge(group, n), out = systemDown[slot];
            boolean here = focus != null && group.onPanel(focus.type(), focus.function());
            double left = x + 5 * k + step * i, mid = left + step * .5;
            double visible = n == 0 ? .2 : 1;
            int base = blend(0x0c2230, tint, here ? .5 : out ? 0 : .14);
            g.paint(left + k, y + 19 * k, step - 2 * k, 27 * k, 3, out ? 0x5a2a2e : tint, base,
                    0x060f17, 1, .9 * visible, here ? 1.3 : .7);
            BridgeIcon.GROUP[slot].draw(g, mid, y + 28 * k, 11 * k, out ? 0x7a4a4c : tint, visible);
            if (out) {
                g.print(t("out"), mid + .5 * k, y + 39.5 * k, step - 3 * k, 1, 0xff6a70, 1);
            } else if (known) {
                double fill = (step - 8 * k) * systemLevels[slot];
                int ink = systemLevels[slot] > .6 ? GREEN : systemLevels[slot] > .3 ? GOLD : RED;
                g.fill(left + 4 * k, y + 38 * k, step - 8 * k, 4 * k, 0x02070b, .8);
                g.fill(left + 4 * k, y + 38 * k, fill, 4 * k, ink, 1);
                g.fill(left + 4 * k, y + 38 * k, fill, 1.3 * k, WHITE, .35);
            }
            if (i + 1 < SHIP_ORDER.size()) {
                g.fill(left + step - .8 * k, y + 31 * k, 1.6 * k, 1.6 * k, DIM, 1);
            }
        }
    }

    private void systemTile(TargetGroup group, Box tile, int n, boolean selected) {
        int i = group.ordinal(), tint = SYSTEM[i];
        boolean known = systemGauge(group, n), out = systemDown[i];
        g.button(tile, out && !selected ? 0x5a2a2e : tint, selected, n > 0);
        double k = g.k, x = tile.x(), y = tile.y(), w = tile.w(), h = tile.h();
        BridgeIcon.GROUP[i].draw(g, x + k * 10.5, y + k * 9, k * 11, out ? 0x7a4a4c : selected ? WHITE : tint,
                n > 0 ? 1 : .4);
        if (out || !known) {
            g.right(out ? t("out") : "?", tile.right() - 4 * k, tile.y() + k * 9, w - 20 * k, out ? 0xff6a70 : DIM);
        } else {
            double full = w - 24 * k, value = systemLevels[i];
            int colour = value > .6 ? GREEN : value > .3 ? GOLD : RED;
            g.fill(x + 19 * k, y + 7 * k, full, 4 * k, 0x02070b, .8);
            g.fill(x + 19 * k, y + 7 * k, full * value, 4 * k, colour, 1);
            g.fill(x + 19 * k, y + 7 * k, full * value, 1.3 * k, WHITE, .35);
        }
        String label = panelName(group);
        int text = n == 0 ? DIM : selected ? WHITE : out ? 0x9a6a6c : blend(INK, tint, .12);
        g.print(label, x + w * .5 + .5 * k, tile.bottom() - 6 * k, w - 3 * k, 1, text, 1);
        if (out) {
            g.p.line(x + 3 * k, y + h - 3 * k, x + w * .35, y + h * .55, 0xff6a70, .6, .8 * k);
            g.p.line(x + w * .35, y + h * .55, x + w * .5, y + h * .62, 0xff6a70, .6, .8 * k);
            g.p.line(x + w * .5, y + h * .62, x + w - 3 * k, y + 3 * k, 0xff6a70, .6, .8 * k);
            g.p.line(x + w * .35, y + h * .55, x + w * .3, y + 2 * k, 0xff6a70, .45, .7 * k);
        }
        double q = (f.nowMs - systemLost[i]) / 1200.;
        if (systemLost[i] > 0 && q < 1 && !f.config.flashReduced() && !f.config.motionReduced()) {
            g.p.additive();
            double pad = q * 5 * k;
            double l = x - pad, r = x + w + pad, a = y - pad, d = y + h + pad, c = k * 4;
            g.p.outline(new double[] {l + c, a, r, a, r, d - c, r - c, d, l, d, l, a + c}, 6, tint, 1 - q, 1.6 * k);
            if (Math.sin(g.time * 40) > 0) {
                g.fill(x, y, w, h, WHITE, .35 * (1 - q));
            }
            g.p.normal();
        }
    }

    private String range() {
        return f.designated == null ? "-" : upper(f.words(f.target.readings().range()));
    }

    private String hull() {
        var band = f.target.readings().hull();
        return band.index().isEmpty() ? t("unknown") : percentBand(band.index().getAsInt(), band.count());
    }

    /** Integer percentage display, including a possible 100 only at the top of the scale. */
    static String percentBand(int index, int count) {
        int low = index * 100 / count;
        int high = index + 1 == count ? 100 : ((index + 1) * 100 - 1) / count;
        return low + "-" + high + "%";
    }

    private int hullTint() {
        var band = f.target.readings().hull();
        if (band.index().isEmpty()) {
            return DIM;
        }
        double ratio = (band.lit() - .5) / band.count();
        return ratio > .6 ? GREEN : ratio > .3 ? GOLD : RED;
    }

    private String shield() {
        var reading = f.target.readings().shield().reading();
        return reading instanceof dev.voidcraft.client.tactical.TacticalReading.Known
                ? upper(f.words(reading)) : t("unknown");
    }

    private void contactArrow(KeyRect key, BridgeIcon icon, Runnable action) {
        g.button(key, CYAN, false, true);
        icon.draw(g, key.x() + key.w() * .5, key.y() + key.h() * .5, 11 * g.k, INK, 1);
        g.hit(key.bounds(), action, null);
    }

    static String contactTitle(String name, long millis, boolean still) {
        if (still || millis < 0) {
            return name;
        }
        return name.substring(0, (int) Math.min(name.length(), millis / 30));
    }

    static String fittedContact(String name, double room, long millis, boolean still) {
        if (length(name) - 1 > room) {
            while (name.length() > 1 && length(name + ".") - 1 > room) {
                name = name.substring(0, name.length() - 1).trim();
            }
            name += ".";
        }
        return contactTitle(name, millis, still);
    }

    private void contactLabel(KeyRect key, String label, String distance, int relation, long age) {
        double mid = key.y() + key.h() * .5;
        double rangeWidth = Math.min(key.w() * .3, Math.max(0, length(distance) - 1) * g.k);
        double room = key.w() - 32 * g.k - rangeWidth;
        BridgeIcon.CONTACT.draw(g, key.x() + 10.5 * g.k, mid, 11 * g.k, relation, 1);
        g.text(fittedContact(label, room / g.k, age, f.config.motionReduced()),
                key.x() + 20 * g.k, mid, room + g.k, WHITE);
        g.right(distance, key.x() + key.w() - 5 * g.k, mid, rangeWidth + g.k, DIM);
    }

    private final double[] lostAbility = new double[4];
    private long abilityAt, abilityToken;

    private void targetCard(Box box) {
        double stripWidth = full ? box.w() : g.tableWidth;
        var header = ContactStrip.place(box.x(), stripWidth, g.k);
        double edge = 54 * g.k, right = box.x() + stripWidth;
        g.p.shade(box.x(), 22 * g.k, right, edge, 0x02070c, .94, .94, .72, .72);
        g.p.shade(box.x(), edge, right, edge + 10 * g.k, 0x02070c, .72, .72, 0, 0);
        contactArrow(header.previous(), BridgeIcon.LEFT, () -> {
            var ships = f.contacts.contacts();
            for (int i = 0; i < ships.size(); i++) {
                if (ships.get(i).selected()) {
                    choose(ships.get((i + ships.size() - 1) % ships.size()));
                    return;
                }
            }
            screen.send(BUTTON_TACTICAL_DESIGNATE_NEXT);
        });
        contactArrow(header.next(), BridgeIcon.RIGHT, send(BUTTON_TACTICAL_DESIGNATE_NEXT));
        var name = header.name();
        var shown = table.warming ? incomingContact() : f.designated;
        int relation = shown == null ? CYAN : f.relationRgb(shown.relation().orElse(null));
        g.button(name, relation, false, true);
        g.hit(name.bounds(), () -> show(HoloPage.BATTLESPACE), null);
        if (shown == null) {
            String prompt = t(table.warming ? "scanning_her" : "pick_a_ship");
            g.print(prompt, name.x() + name.w() * .5 + g.k, name.y() + name.h() * .5,
                    name.w(), 1, table.warming ? DIM : WHITE, 1);
            return;
        }
        if (table.warming) {
            incoming(shown, header, box, relation);
            return;
        }
        contactLabel(name, upper(f.designatedLabel()), range(), relation, table.buildMillis(shown.token().value()));
        double baseline = header.capabilitiesY();
        double px = capabilityCaption(box, baseline);
        long token = f.designated.token().value();
        double dt = Math.min(.1, Math.max(0, f.nowMs - abilityAt) * .001);
        double step = token != abilityToken || f.config.motionReduced() ? 1 : 1 - Math.exp(-8 * dt);
        abilityToken = token;
        abilityAt = f.nowMs;
        var report = contact(f);
        boolean deep = report != null && report.tier() == dev.voidcraft.model.sensor.ScanTier.DEEP;
        String[] names = capabilityLabels();
        int i = 0;
        for (TargetGroup group : List.of(TargetGroup.PROPULSION, TargetGroup.WEAPONS,
                TargetGroup.SHIELDS, TargetGroup.SENSORS)) {
            boolean known = count(group, false) > 0;
            boolean works = count(group, true) > 0;
            if (group == TargetGroup.PROPULSION) {
                known |= count(TargetGroup.EWAR, false) > 0;
                works |= count(TargetGroup.EWAR, true) > 0;
            } else if (group == TargetGroup.SHIELDS) {
                known = true;
                works = false;
                for (int side = 0; side < 6; side++) {
                    long charge = facePercent(side);
                    known &= charge >= 0;
                    works |= charge > 0;
                }
                known |= works;
            }
            // Intact hardware alone cannot establish a capability after a confirmed combat loss.
            known &= deep && (!works || !outOfFight());
            if (known) {
                (works ? BridgeIcon.OK : BridgeIcon.NO).draw(g, px + 4 * g.k, baseline, 8 * g.k,
                        works ? GREEN : RED, 1);
            }
            double width = length(names[i]) - 1;
            g.text(names[i], px + 10 * g.k, baseline, (width + 1) * g.k,
                    !known ? DIM : works ? INK : blend(RED, WHITE, .3));
            lostAbility[i] += ((known && !works ? 1 : 0) - lostAbility[i]) * step;
            if (known && lostAbility[i] > .02) {
                g.fill(px + 9 * g.k, baseline - .5 * g.k, (width + 2) * g.k * lostAbility[i], g.k, RED, .95);
            }
            px += (width + 16) * g.k;
            i++;
        }
        if (sheetOpen) {
            contactSheet(box);
            return;
        }
        if (detail) {
            contactKeys(box);
        }
        drawAssessment(box);
        if (!detail) {
            contactKeys(box);
        }
        if (table.assembled()) {
            slider();
        }
        if (screen.boxMode && screen.dragging && !screen.slicing) {
            double mx = Math.max(box.x(), Math.min(box.right(), f.mouseX));
            double my = Math.max(box.y(), Math.min(box.bottom(), f.mouseY));
            double x0 = Math.min(mx, screen.dragStartX), y0 = Math.min(my, screen.dragStartY);
            double x1 = Math.max(mx, screen.dragStartX), y1 = Math.max(my, screen.dragStartY);
            g.fill(x0, y0, x1 - x0, y1 - y0, GOLD, .14);
            g.p.outline(new double[] {x0, y0, x1, y0, x1, y1, x0, y1}, 4, GOLD, 1, g.k);
        }
    }

    void release(double x, double y) {
        if (f.tableMesh == null || !tableBounds().holds(x, y)) {
            return;
        }
        if (screen.boxMode) {
            var picked = new java.util.BitSet();
            for (int i = 0; i < f.partBoxes.length; i++) {
                Box part = f.partBoxes[i];
                if (part != null && part.right() >= Math.min(x, screen.dragStartX)
                        && part.x() <= Math.max(x, screen.dragStartX) && part.bottom() >= Math.min(y, screen.dragStartY)
                        && part.y() <= Math.max(y, screen.dragStartY)) {
                    picked.set(i);
                }
            }
            if (!picked.isEmpty()) {
                TargetDesk.selectBits(screen, f, picked);
            }
            screen.boxMode = false;
        } else if (screen.tab == 3 && Math.hypot(x - screen.dragStartX, y - screen.dragStartY) < g.u(4)) {
            dev.voidcraft.client.tactical.holo.HullPick.area(f.tableMesh, f.tableCamera, x, y, f.cutHeight)
                    .ifPresent(area -> screen.send(TacticalAimButtons.area(area)));
        }
    }

    private CutTrack cutTrack() {
        Box bounds = tableBounds();
        return CutTrack.place(full ? bounds.right() : bounds.x() + g.tableWidth, g.h, g.k);
    }

    boolean overCut(double x, double y) {
        return !sheetOpen && !table.warming && table.assembled() && cutTrack().holds(x, y);
    }

    double cutAt(double y) {
        CutTrack bar = cutTrack();
        double next = bar.visible() ? bar.read(y) : screen.cut;
        cues.slice(screen.cut, next, f.nowMs);
        return next;
    }

    private void slider() {
        CutTrack bar = cutTrack();
        if (!bar.visible()) {
            return;
        }
        double x = bar.x(), dx = g.k;
        int colour = screen.cut < 1 ? GOLD : CYAN;
        g.print(t("cut"), x + 6 * dx, bar.y() - 6.5 * dx, 20 * dx, 1, screen.cut < 1 ? GOLD : INK, 1);
        g.fill(x + 4 * dx, bar.y(), 2.4 * dx, bar.h(), colour, .25);
        for (int i = 0; i <= 8; i++) {
            boolean wide = i % 4 == 0;
            g.fill(x + (wide ? 1.5 : 3) * dx, bar.y() + bar.h() * i / 8. - .4 * dx,
                    (wide ? 7.4 : 4.4) * dx, .8 * dx, colour, .4);
        }
        double y = bar.knob(table.slice());
        g.fill(x + 4 * dx, y, 2.4 * dx, bar.y() + bar.h() - y, colour, .9);
        g.paint(x - .5 * dx, y - 4.5 * dx, 11.4 * dx, 9 * dx, 3, colour,
                blend(0x143a4c, colour, .5), 0x0a1c26, 1, 1, 1);
        g.fill(x + 2.5 * dx, y - 1.2 * dx, 5.4 * dx, .8 * dx, WHITE, .9);
        g.fill(x + 2.5 * dx, y + .6 * dx, 5.4 * dx, .8 * dx, WHITE, .9);
    }

    private long assessed = -1, seen, previous;
    private final AssessmentMotion assessmentMotion = new AssessmentMotion();
    private double cardHover, hullLevel, readHeight, readHover;
    private long readAt, readSeen;
    private final double[] levels = new double[6];
    private final long[] faceUntil = new long[6];
    private final long[] previousCharge = new long[6];

    private boolean outOfFight() {
        return TacticalVolley.outOfFight(f);
    }

    record FightBadge(String key, int ink) {
        static FightBadge assessed(boolean out, boolean hurt) {
            if (out) {
                return new FightBadge("cant_fight", RED);
            }
            return hurt ? new FightBadge("hurt_fighting", GOLD) : new FightBadge("ready_to_fight", GREEN);
        }
    }

    private FightBadge fightStatus(boolean ready) {
        if (outOfFight()) {
            return FightBadge.assessed(true, false);
        }
        if (!ready || count(TargetGroup.WEAPONS, true) == 0) {
            return null;
        }
        if (count(TargetGroup.POWER, true) == 0 || count(TargetGroup.PROPULSION, true) == 0) {
            return new FightBadge("guns_online", GOLD);
        }
        return FightBadge.assessed(false, parts.stream().anyMatch(p -> p.hp() >= 0 && p.hp() <= 45));
    }

    private int faceInk(int side, long charge) {
        return !f.config.motionReduced() && !f.config.flashReduced() && f.nowMs < faceUntil[side]
                ? WHITE : charge == 0 ? RED : 0x45c8ff;
    }

    private String[] capabilityLabels() {
        return new String[] {t("move"), t("shoot"), t("shield"), t("see")};
    }

    private double capabilityCaption(Box box, double baseline) {
        double x = box.x() + 5 * g.k;
        String caption = t("she_can");
        g.text(caption, x, baseline, 54 * g.k, DIM);
        return x + (length(caption) + 5) * g.k;
    }

    private OverlayContact incomingContact() {
        long current = f.seatDesignates() ? f.designated.token().value() : -1;
        long expected = table.reveal.preview(current, f.nowMs);
        if (expected <= 0 || f.foreignTarget) {
            return null;
        }
        for (var ship : f.contacts.contacts()) {
            if (ship.drawable() && TacticalReveal.current(expected, ship.token().value(), ship.state(),
                    ship.ageTicks(), f.reportHeldTicks)) {
                return ship;
            }
        }
        return null;
    }

    private void incoming(OverlayContact ship, ContactStrip header, Box box, int relation) {
        long current = f.seatDesignates() ? f.designated.token().value() : -1;
        long lead = table.reveal.warming(current, f.nowMs, f.config.motionReduced());
        String distance = ship.positioned() ? upper(TacticalHoloFrame.range(f.rangeOf(ship))) : "";
        contactLabel(header.name(), name(ship), distance, relation, lead);
        // The old designation still owns parts and shield state. Draw labels only until the server replies.
        double px = capabilityCaption(box, header.capabilitiesY());
        for (String label : capabilityLabels()) {
            double advance = length(label) * g.k;
            g.text(label, px + 10 * g.k, header.capabilitiesY(), advance, DIM);
            px += advance + 15 * g.k;
        }
        if (!sheetOpen && lead > 0) {
            var tier = f.science.isEmpty() ? null : TacticalReveal.previewTier(ship.token().value(),
                    f.science.get().knowledge().contacts(), f.reportHeldTicks);
            incomingReadout(box, lead * .001, tier);
        }
    }

    // Start the frame with the contact bar. No controls, ability checks or rows from the old designation.
    private void incomingReadout(Box box, double age, ScanTier tier) {
        int top = box.y() + g.u(43) + g.u(assessmentMotion.height + 7);
        int space = box.bottom() - top - g.u(8);
        if (space < g.u(44)) {
            return;
        }
        int w = Math.min(g.u(140), (int) (box.w() * .6));
        double arrive = BridgeGlass.out(age / .42);
        Box facts = readoutBox(box.x() + g.u(3), top, w, space, detail ? space / g.k : 17,
                arrive, BridgeGlass.out((age - .08) / .45));
        double alpha = g.p.alpha;
        g.p.alpha *= arrive;
        g.readoutFrame(facts, 0, detail);
        readoutBadge(facts, tier);
        g.p.alpha = alpha;
    }

    String infoState() {
        return (sheetOpen ? " info=open" : "") + (detail ? "" : " readout=folded" + table.orbitState())
                + (page == HoloPage.TARGET ? targetTable.listState() : "")
                + (sheetOpen && !sheetAvailable() ? " info=waiting" : "");
    }

    private boolean sheetAvailable() {
        var report = contact(f);
        return report != null && f.reportHeldTicks <= 40 && report.ageTicks() <= 40 - f.reportHeldTicks
                && report.state() == dev.voidcraft.model.sensor.ContactState.TRACKED && !f.foreignTarget;
    }

    private void contactKeys(Box box) {
        int y = box.bottom() - g.u(28);
        long token = f.designated.token().value();
        g.pictured(new Box(box.x() + g.u(4), y, g.u(29), g.u(25)), BridgeIcon.INFO, t("info"),
                CYAN, false, f.seatDesignates() && !f.foreignTarget ? () -> sheet.open(token, f.nowMs) : null, true);
        if (TacticalContactSheet.moved(screen.targetZoom, screen.cut, screen.targetPitch, screen.panX)) {
            g.pictured(new Box(box.x() + g.u(68), y, g.u(29), g.u(25)), BridgeIcon.VIEW, t("reset_view"),
                    CYAN, false, () -> {
                        releasePreset();
                        table.orient(f.displayMs, false);
                        screen.targetYaw = 2.35;
                        screen.targetPitch = .36;
                        screen.targetZoom = screen.cut = 1;
                        screen.panX = screen.panY = 0;
                    }, true);
        }
    }

    private String plants(TacticalContactSheet.Plants count) {
        return count.known() ? Component.translatable("voidcraft.tactical.bridge.running_plants",
                count.online(), count.total()).getString() : t("not_read");
    }

    private String rating() {
        var value = TacticalContactSheet.exact(contact(f),
                dev.voidcraft.model.sensor.KnowledgeField.REACTOR_OUTPUT_EXACT);
        return value.isPresent() ? String.format(Locale.ROOT, "%,d W", value.getAsLong()) : t("not_read");
    }

    private String sizeBand() {
        var target = f.designated;
        String band = target != null && target.sized()
                ? TacticalLens.sizeBand(target.sizeBucket(), target.sizeBucketCount()) : "";
        return band.isEmpty() ? t("not_read") : band;
    }

    private void contactSheet(Box box) {
        var report = contact(f);
        double e = sheet.arrival(f.nowMs, f.config.motionReduced());
        int x = box.x() + g.u(4), top = box.y() + g.u(27);
        int w = Math.min(g.u(330), box.w() - g.u(8)), h = Math.min(g.u(236), box.bottom() - top - g.u(4));
        int y = top + g.u((1 - e) * 18);
        double opacity = g.p.alpha;
        g.p.alpha *= e;
        g.hit(new Box(box.x(), top, box.w(), box.bottom() - top), null, null);
        g.fill(box.x(), top - g.k, w + g.u(8), h + g.u(6), 0x02060a, .88);
        g.panel(new Box(x, y, w, h), CYAN);
        g.print(t("all_about_her"), x + g.u(9), y + 13.25 * g.k, w - g.u(40), 1.5, CYAN, 0);
        var close = new Box(x + w - g.u(26), y + g.u(4), g.u(22), g.u(19));
        g.button(close, CYAN, false, true);
        BridgeIcon.NO.draw(g, close.x() + close.w() * .5, close.y() + close.h() * .5, g.u(11), INK, 1);
        g.hit(close, sheet::close, null);
        var rows = new Box(x + g.u(9), y + g.u(28), w - g.u(18), h - g.u(28));
        if (!sheetAvailable()) {
            g.text(t("scanning_her"), rows.x(), rows.y() + g.u(5), rows.w(), DIM);
            g.p.alpha = opacity;
            return;
        }
        double step = Math.min(15, (h / g.k - 90) / 8);
        boolean deep = report.tier() == dev.voidcraft.model.sensor.ScanTier.DEEP;
        String unknown = t("not_read");
        var code = TacticalContactSheet.exact(report, dev.voidcraft.model.sensor.KnowledgeField.SHIELD_FREQUENCY_EXACT);
        String frequency = deep && code.isPresent()
                ? Component.translatable("voidcraft.tactical.frequency_value", code.getAsLong() / 10.).getString()
                : unknown;
        int face = toward();
        var count = TacticalContactSheet.Plants.read(parts);
        String[] labels = {"size", "blocks", "crew", "shield_code", "shield_facing", "plant_count",
                "rated_power", "parts_found"};
        String[] values = {sizeBand(), unknown, deep ? crewReading() : unknown, frequency,
                face < 0 ? unknown : Component.translatable("voidcraft.tactical.bridge.facing_charge",
                        facePercent(face), faceName(face).toLowerCase(Locale.ROOT)).getString(),
                deep ? plants(count) : unknown,
                deep ? rating() : unknown, deep && !parts.isEmpty() ? String.valueOf(parts.size()) : unknown};
        for (int i = 0; i < labels.length; i++) {
            int ink = values[i].equals(unknown) ? DIM : i == 5 && count.online() == 0 ? RED : WHITE;
            metric(rows, rows.y() + g.u(i * step + 3.5), t(labels[i]), values[i], ink);
        }
        int heading = rows.y() + g.u(8 * step + 1);
        g.text(t("last_looked"), rows.x(), heading + g.u(3.5), rows.w(), DIM);
        var hull = dev.voidcraft.adapter.fabric.client.sensor.HullSilhouetteClientState
                .shown(report.token(), f.science).map(s -> s.silhouette()).orElse(null);
        int mask = deep ? TacticalContactSheet.regions(hull, parts) : 0;
        int age = (report.ageTicks() + f.reportHeldTicks) / 20;
        for (var area : HullArea.values()) {
            boolean seen = (mask & 1 << area.ordinal()) != 0;
            int colour = seen ? GREEN : 0x5a6e78;
            int width = (rows.w() - g.u(6)) / 3;
            int left = rows.x() + area.third() * (width + g.u(3));
            int row = heading + g.u(area.upper() ? 11 : 26);
            g.paint(left, row, width, g.u(13), 3, colour, blend(0x0a1a24, colour, .28), 0x060f16, 1, 1, .9);
            String region = t(switch (area.third()) {
                case 0 -> "front";
                case 1 -> "middle";
                default -> "back";
            });
            String label = seen ? Component.translatable("voidcraft.tactical.bridge.area_age",
                    region, age).getString() : t("not_seen");
            g.print(label, left + width * .5, row + 6.5 * g.k, width - g.u(3), 1, seen ? WHITE : DIM, 1);
        }
        int bottom = heading + g.u(44);
        if (bottom + g.u(20) < y + h) {
            g.pictured(new Box(rows.x(), bottom, rows.w(), g.u(20)), BridgeIcon.SCAN, t("scan_again"),
                    CYAN, false, send(TacticalFireControlButtons.SCAN_TARGET), false);
        }
        g.p.alpha = opacity;
    }

    static int assessmentHeight(boolean deep, boolean expanded) {
        return !deep ? 53 : expanded ? 163 : 64;
    }

    /** Her.card keeps its layout height across contacts. Only its painted area starts closed. */
    static final class AssessmentMotion {
        double height, reveal;

        double step(double age, int target, double dt, boolean still) {
            reveal = still ? 1 : BridgeGlass.out((age - .15) / .35);
            if (reveal > 0) {
                height = meterStep(height, target, dt, 12, still);
            }
            return height * reveal;
        }
    }

    static double meterStep(double last, double value, double dt, int rate, boolean still) {
        return still || last < 0 || value < 0 ? value : last + (value - last) * (1 - Math.exp(-rate * dt));
    }

    static double polarLamp(int reading, double seconds, boolean still) {
        return reading == 1 ? .75 + (still ? 0 : .25 * Math.sin(3 * seconds)) : 0;
    }

    private void drawAssessment(Box box) {
        int x = box.x() + g.u(3), y = box.y() + g.u(43);
        int w = Math.min(g.u(140), (int) (box.w() * .6));
        boolean still = f.config.motionReduced();
        if (assessed != f.designated.token().value()) {
            assessed = f.designated.token().value();
            seen = previous = f.nowMs - Math.max(0, Math.min(250, table.buildMillis(assessed)));
            cardHover = 0;
            hullLevel = -1;
            readSeen = 0;
            java.util.Arrays.fill(levels, -1);
            java.util.Arrays.fill(previousCharge, -1);
            java.util.Arrays.fill(faceUntil, 0);
        }
        double dt = Math.min(.25, (f.nowMs - previous) * .001);
        previous = f.nowMs;
        double age = (f.nowMs - seen) * .001;
        var report = contact(f);
        boolean deep = report != null && report.tier() == dev.voidcraft.model.sensor.ScanTier.DEEP;
        double visible = assessmentMotion.step(age, assessmentHeight(deep, info), dt, still);
        int h = Math.min(box.bottom() - y - g.u(22), g.u(visible));
        if (h >= g.u(4)) {
            assessmentCard(box, new Box(x, y, w, h), age, dt, still, deep);
        }
        // The readout slides in immediately, including the 150 ms before the card opens.
        assessmentReadout(box, x, y + g.u(assessmentMotion.height + 7), w, dt, still);
    }

    private void assessmentCard(Box box, Box card, double age, double dt, boolean still, boolean deep) {
        int x = card.x(), y = card.y(), w = card.w(), h = card.h();
        double reveal = assessmentMotion.reveal;
        var relation = f.designated.relation().orElse(null);
        int colour = relation == null || f.config.colorSafePalette() ? f.relationRgb(relation) : switch (relation) {
            case HOSTILE -> RED;
            case FRIENDLY -> GREEN;
            case NEUTRAL -> 0xe9d9a0;
            case SUSPECT -> f.relationRgb(relation);
        };
        g.p.additive();
        g.fill(x + .3 * g.k, box.y() + g.u(24), 1.2 * g.k, g.u(21), colour, .85 * reveal);
        g.p.normal();
        g.hit(card, () -> info = !info, null);
        cardHover = meterStep(cardHover, f.over(card) ? 1 : 0, dt, 14, still);
        g.paint(x, y, w, h, 4, blend(0x2f7f9c, colour, .6), blend(0x123140, colour, .13 + .08 * cardHover),
                blend(0x081722, colour, .05), .95, .9, .9);
        g.fill(x + g.u(4), y + .6 * g.k, w - g.u(4), 1.2 * g.k, blend(colour, WHITE, .45), .9 * reveal);
        g.p.clip(x, y, w, h);
        if (!still && !f.config.flashReduced() && age < .9) {
            double q = age / .9;
            g.p.additive();
            for (int j = 0; j < 24; j++) {
                g.fill(x + w * q + (j - 24) * g.k, y + g.k, g.k, h - 2 * g.k,
                        blend(colour, WHITE, j / 24.), .35 * (1 - q) * j / 24);
            }
            g.p.normal();
        }
        int l = x + g.u(6), r = card.right() - g.u(6);
        boolean ready = f.lock == dev.voidcraft.model.lock.LockState.LOCKED;
        FightBadge condition = fightStatus(ready);
        String state = condition == null ? upper(f.lockWord()) : t(condition.key());
        int sc = condition == null ? f.lockRgb() : condition.ink();
        int badge = Math.min(w - g.u(25), g.u(BridgeGlass.length(state) + 8));
        g.paint(l - g.u(2), y + g.u(2), badge, g.u(11), 2, sc, blend(0x0a1a24, sc, .30),
                blend(0x061019, sc, .18), 1, .9, .7);
        g.text(state, l + g.u(2), y + 7.5 * g.k, badge - g.u(6), blend(sc, WHITE, .35));
        (info ? BridgeIcon.MINUS : BridgeIcon.PLUS).draw(g, r - 4.5 * g.k, y + 7.5 * g.k,
                9 * g.k, blend(colour, WHITE, .3), .9);
        var hull = f.target.readings().hull();
        int bar = l + g.u(40), span = Math.max(1, r - bar - g.u(29));
        g.text(t("hull"), l, y + g.u(21), g.u(32), DIM);
        double level = hull.index().isEmpty() ? -1 : hull.lit() / (double) hull.count();
        hullLevel = meterStep(hullLevel, level, dt, 6, still);
        if (hullLevel >= 0) {
            g.meter(bar, y + g.u(19), span, g.u(4), hullLevel, level > .5 ? GREEN : level > .25 ? GOLD : RED);
        } else {
            g.fill(bar, y + g.u(19), span, g.u(4), DIM, .23);
        }
        g.right(hull(), r, y + g.u(21), g.u(28), WHITE);
        int polar = directBand(dev.voidcraft.model.sensor.KnowledgeField.HULL_POLARIZATION, 2);
        g.text(t("polar"), l, y + g.u(32), w * .38, DIM);
        int polarTint = polar < 0 ? DIM : polar == 0 ? INK : 0xa98cff;
        g.right(t(polar < 0 ? "not_read" : polar == 0 ? "off" : "on"), r, y + g.u(32), w * .55, polarTint);
        if (polar == 1) {
            g.fill(l + g.u(length(t("polar")) + 2), y + g.u(30), 3 * g.k, 3 * g.k,
                    polarTint, polarLamp(polar, g.time, still || f.config.flashReduced()));
        }
        assessmentShields(l, r, y, bar, colour, dt, still, deep);
        g.p.unclip();
    }

    private void assessmentReadout(Box box, int x, int top, int w, double dt, boolean still) {
        int space = box.bottom() - top - g.u(8);
        if (space >= g.u(44)) {
            if (readSeen == 0 || f.nowMs - readSeen > 300) {
                readAt = readSeen == 0 ? seen : f.nowMs;
                readHeight = detail ? space / g.k : 17;
                readHover = 0;
            }
            readSeen = f.nowMs;
            double elapsed = (f.nowMs - readAt) * .001;
            double arrive = still ? 1 : BridgeGlass.out(elapsed / .42);
            double unfold = still ? 1 : BridgeGlass.out((elapsed - .08) / .45);
            readHeight += ((detail ? space / g.k : 17) - readHeight) * (still ? 1 : 1 - Math.exp(-12 * dt));
            double alpha = g.p.alpha;
            g.p.alpha *= arrive;
            assessmentDetails(readoutBox(x, top, w, space, readHeight, arrive, unfold), elapsed, dt);
            g.p.alpha = alpha;
        }
    }

    private Box readoutBox(int x, int top, int w, int space, double height, double arrive, double unfold) {
        int extent = Math.min(space, g.u(17 + (height - 17) * unfold));
        int width = Math.min(g.u(150), w + g.u(10));
        return new Box(x - g.u(24 * (1 - arrive)), top, width, extent);
    }

    private void assessmentShields(int l, int r, int y, int bar, int colour, double dt, boolean still, boolean deep) {
        int w = r - l;
        if (!deep) {
            java.util.Arrays.fill(levels, -1);
            java.util.Arrays.fill(previousCharge, -1);
            java.util.Arrays.fill(faceUntil, 0);
            g.text(t("shield"), l, y + g.u(43), g.u(38), DIM);
            double alpha = g.p.alpha;
            g.p.alpha *= .9;
            g.right(t("scan_her_first"), r, y + 42.5 * g.k, r - bar, GOLD);
            g.p.alpha = alpha;
            return;
        }
        if (info) {
            g.fill(l, y + g.u(40), w, .6 * g.k, colour, .35);
            g.text(t("her_shield"), l, y + 46.5 * g.k, w, DIM);
        } else {
            g.text(t("shield"), l, y + g.u(43), g.u(38), DIM);
        }
        int[] order = {2, 0, 3, 1, 4, 5};
        int near = toward();
        double step = (r - bar + g.k) / 6.;
        for (int i = 0; i < 6; i++) {
            int side = info ? i : order[i];
            long pct = facePercent(side);
            if (pct >= 0 && previousCharge[side] > pct) {
                faceUntil[side] = f.nowMs + 350;
            }
            previousCharge[side] = pct;
            levels[side] = meterStep(levels[side], pct < 0 ? -1 : pct * .01, dt, 8, still);
            if (info) {
                double v = y + (56.5 + i * 8.5) * g.k;
                double start = l + 36 * g.k;
                g.text(faceName(side), l, v, 35 * g.k, near == side ? WHITE : INK);
                if (near == side) {
                    g.fill(start - 3 * g.k, v - 2.5 * g.k, 1.5 * g.k, 6 * g.k, WHITE, .9);
                }
                if (pct >= 0) {
                    g.meter(start, v - 1.5 * g.k, w - 62 * g.k, 4 * g.k, levels[side], faceInk(side, pct));
                }
                g.right(pct < 0 ? "?" : pct == 0 ? t("down") : Long.toString(pct), r, v, 26 * g.k,
                        pct == 0 ? RED : near == side ? WHITE : INK);
                continue;
            }
            double left = bar + i * step;
            g.fill(left, y + g.u(39), step - g.k, g.u(8), 0x02070b, .8);
            g.fill(left, y + g.u(39), step - g.k, g.u(8), pct == 0 ? RED : 0x45c8ff, .12);
            if (pct >= 0) {
                double n = g.u(8) * levels[side];
                g.fill(left, y + g.u(47) - n, step - g.k, n, faceInk(side, pct), .85);
                if (pct == 0) {
                    g.p.line(left, y + g.u(39), left + step, y + g.u(47), RED, 1, g.k);
                }
            } else {
                g.print("?", left + step / 2, y + g.u(43), step, .83, DIM, 1);
            }
            if (near == side) {
                double a = left - .8 * g.k, edge = left + step - .2 * g.k;
                double start = y + 38.2 * g.k, end = y + 47.8 * g.k;
                g.p.outline(new double[] {a, start, edge, start, edge, end, a, end}, 4, WHITE, .95, g.k);
            }
        }
        if (info) {
            g.fill(l, y + g.u(106), w, .6 * g.k, colour, .35);
            var charges = HoloDefensePage.charges(f);
            boolean off = ShieldPowerControl.of(f.readout).offered().orElse(false);
            String mine = charges == null ? t("not_read")
                    : Math.round(java.util.Arrays.stream(charges).sum() * 100 / 6) + "%";
            g.text(t("your_shield"), l, y + 112.5 * g.k, w * .57, DIM);
            g.right(off ? t("off") : mine, r, y + 112.5 * g.k, w * .41, off ? GOLD : WHITE);
            // Transport lock is distinct from the weapons solution and has no Tactical disclosure.
            g.text(t("beam_lock"), l, y + 122.5 * g.k, w * .5, DIM);
            g.right(t("not_read"), r, y + 122.5 * g.k, w * .49, DIM);
            String crew = crewReading();
            g.text(t("life_signs"), l, y + 132.5 * g.k, w * .5, DIM);
            g.right(crew, r, y + 132.5 * g.k, w * .49, crew.equals(t("not_read")) ? DIM : 0xffc27a);
            double alpha = g.p.alpha;
            g.p.alpha *= .85;
            g.text(t("white_side"), l, y + 142.5 * g.k, w, DIM);
            g.p.alpha = alpha;
            return;
        }
        int side = near >= 0 ? near : currentImpact().flatMap(FireResult::face).map(Enum::ordinal).orElse(-1);
        long pct = side < 0 ? -1 : facePercent(side);
        g.text(t(near >= 0 || side < 0 ? "toward_you" : "last_hit"), l, y + g.u(54), w * .5, DIM);
        g.right(side < 0 ? t("not_read") : faceValue(side, pct), r, y + g.u(54), w * .49,
                side < 0 ? DIM : pct == 0 ? RED : WHITE);
    }

    private String crewReading() {
        var reading = contact(f);
        String crew = t("not_read");
        if (reading != null) {
            var field = dev.voidcraft.model.sensor.KnowledgeField.CREW_COUNT;
            for (var value : reading.entriesOf(field)) {
                if (value.value() instanceof dev.voidcraft.model.sensor.DisclosedValue.Exact count) {
                    // CrewTruthContributor saturates at 64.
                    crew = count.value() >= 64 ? "64+" : Long.toString(count.value());
                    break;
                }
            }
        }
        return crew;
    }

    private String working(SubsystemClass type) {
        int known = 0, live = 0;
        for (Part part : parts) {
            if (part.type() == type && part.hp() >= 0) {
                known++;
                live += part.hp() > 0 ? 1 : 0;
            }
        }
        return known == 0 ? "?" : live + " " + hardwareState();
    }

    private String hardwareState() {
        return t(outOfFight() ? "intact" : "working");
    }

    private void readoutBadge(Box facts, ScanTier tier) {
        int x = facts.x(), y = facts.y(), r = facts.right();
        String depth = tier == null ? "?" : tier == ScanTier.DEEP
                ? t("deep_scanned") : upper(word("depth." + lower(tier)));
        int colour = tier == null ? DIM : switch (tier) {
            case DEEP -> GREEN;
            case BETTER -> CYAN;
            default -> GOLD;
        };
        int width = Math.min(facts.w() - g.u(68), g.u(BridgeGlass.length(depth) + 8));
        int badge = r - width - g.u(19);
        g.text(t("tactical"), x + g.u(7), y + 8.5 * g.k, badge - x - g.u(11), WHITE);
        g.paint(badge, y + g.u(3), width, g.u(11), 2, colour, blend(0x061019, colour, .25),
                blend(0x061019, colour, .12), .95, .9, .7);
        g.print(depth, badge + width * .5 + .5 * g.k, y + 8.5 * g.k, width - g.u(5), 1, colour, 1);
    }

    private void assessmentDetails(Box facts, double age, double dt) {
        int x = facts.x(), y = facts.y();
        Box fold = new Box(x, y, facts.w(), g.u(16));
        readHover += ((f.over(fold) ? 1 : 0) - readHover) * (1 - Math.exp(-14 * dt));
        g.readoutFrame(facts, readHover, detail);
        g.hit(facts, null, null);
        g.hit(fold, () -> detail = !detail, null);
        var current = contact(f);
        readoutBadge(facts, current == null ? null : current.tier());
        if (facts.h() <= g.u(17)) {
            return;
        }
        g.p.clip(x, y + g.u(17), facts.w(), facts.h() - g.u(17));
        var rows = g.new Readout(facts, age);
        rows.heading(t("her_weapons"));
        var mounts = TacticalArmament.count(current, parts);
        for (var entry : mounts.entrySet()) {
            var count = entry.getValue();
            boolean intact = count.live() == count.known();
            String value = count.live() + (intact ? "" : " " + t("of") + " " + count.known()) + " " + hardwareState();
            rows.value(t(lower(entry.getKey())), value, count.live() == 0 ? GREEN : intact ? RED : GOLD);
        }
        if (mounts.isEmpty()) {
            rows.value(t("gun_mounts"), "?", DIM);
        }
        rows.heading(t("her_shield"));
        int down = 0;
        boolean complete = true;
        long min = 101;
        int side = -1;
        for (int i = 0; i < 6; i++) {
            long pct = facePercent(i);
            complete &= pct >= 0;
            down += pct == 0 ? 1 : 0;
            if (pct >= 0 && pct < min) {
                min = pct;
                side = i;
            }
        }
        int near = toward();
        long charge = near < 0 ? -1 : facePercent(near);
        rows.value(t("toward_you"), near < 0 ? t("not_read") : faceValue(near, charge),
                near < 0 ? DIM : charge == 0 ? GREEN : 0x45c8ff);
        rows.charge(charge);
        rows.value(t("weakest_side"), faceValue(side, min), min == 0 ? GREEN : GOLD);
        rows.value(t("sides_down"),
                !complete ? "?" : down == 0 ? t("none") : down + " " + t("of") + " 6",
                down == 0 ? GOLD : GREEN);
        long emitters = parts.stream().filter(p -> p.type() == SubsystemClass.SHIELD_EMITTER).count();
        String operational = working(SubsystemClass.SHIELD_EMITTER);
        if (emitters > 0 && !operational.equals("?")) {
            long live = parts.stream().filter(p -> p.type() == SubsystemClass.SHIELD_EMITTER && p.hp() > 0).count();
            operational = live + " " + t("of") + " " + emitters + " " + hardwareState();
        }
        rows.value(t("emitters"), operational, WHITE);
        if (facts.h() >= g.u(155)) {
            rows.heading(t("weak_spots"));
            var weak = parts.stream().filter(part -> part.hp() >= 0).min(java.util.Comparator.comparingLong(Part::hp));
            rows.value("", weak.map(part -> upper(tooltip(part))).orElse(t("scan_her_first")), GOLD);
        }
        g.p.unclip();
    }

    private void target() {
        // While the projector is empty the seat may still describe the previous contact.
        // Do not present its gauges or leave an actionable order under the new name.
        if (table.warming) {
            int top = heading(t("scanning_her"), t("looking_inside_her_hull"), CYAN);
            g.row(0);
            for (int i = 0; i < TABS.length; i++) {
                g.targetTab(i, upper(word(TABS[i])), screen.tab == i, null);
            }
            g.row(1);
            if (screen.tab == 0) {
                for (var group : TargetGroup.values()) {
                    systemTile(group, cell(b, group.ordinal(), 4, top + g.u(24), g.u(25)), 0, false);
                }
            }
            g.endRow();
            g.fire(new Box(b.x(), top + g.u(106), b.w(), g.u(31)), t("fire"), null);
            return;
        }
        boolean live = f.seatDesignates();
        if (!live || f.designated.token().value() != screen.confirmToken) {
            screen.confirmUntil = 0;
        }
        boolean confirm = screen.confirmUntil > f.nowMs && selection != null && selection.whole();
        String title = !live ? t("pick_a_ship") : parts.isEmpty() ? t("scanning_her")
                : confirm ? t("sure_tap_again") : selection == null ? t("pick_what_to_hit") : t("click_fire");
        String sub = !live ? t("t_next_ship") : parts.isEmpty() ? t("looking_inside_her_hull")
                : confirm ? t("this_wipes_out_the_whole_ship")
                : selection == null ? t("click_a_key_or_click_her")
                : selection.whole() ? t(selection.destroy() ? "until_gone" : "power_first") : upper(f.lockWord());
        if (screen.tab == 1 && live && !confirm && !parts.isEmpty()) {
            if (selection == null) {
                sub = t("pick_network");
            }
            for (var bus : networks(contact(f))) {
                if (selection == null && targetTable.trace.progress(bus) < 1) {
                    title = t("finding_power");
                    sub = t("following_wires");
                    if (targetTable.trace.waiting(bus)) {
                        sub = Component.translatable("voidcraft.tactical.bridge.queued_network",
                                letter(bus.index())).getString();
                        break;
                    }
                } else if (selection != null && selection.networkIndex() == bus.index()
                        && selection.networkVersion() == bus.version()) {
                    sub = Component.translatable("voidcraft.tactical.bridge.network_count",
                            letter(bus.index()), parts.stream().filter(p -> p.on(bus)).count()).getString();
                }
            }
        }
        if (selection != null && !confirm && !volley.active() && !selection.whole()
                && selection.networkIndex() == 0 && selection.parts() == 0 && selection.mapVersion() == 0) {
            int chosen = 0;
            for (var part : parts) {
                if (part.picked(selection)) {
                    chosen++;
                }
            }
            sub = chosen + " " + t("parts") + t("or_click_name");
            for (TargetGroup group : TargetGroup.values()) {
                if (selection.includes(group)) {
                    sub = panelName(group) + ": " + sub;
                    break;
                }
            }
        }
        if (volley.active()) {
            int index = aimedPart;
            boolean blocked = strikingShield();
            title = blocked ? t("breaking_shield") : index >= 0 && index < parts.size()
                    ? t("hitting") + " " + upper(parts.get(index).name()) : t("firing");
            int code = impactOrFacing();
            if (blocked && code >= 0 && facePercent(code) >= 0) {
                String face = faceName(code);
                String label = face.substring(0, 1) + face.substring(1).toLowerCase(Locale.ROOT);
                sub = Component.translatable("voidcraft.tactical.bridge.shield_left", label,
                        facePercent(code)).getString();
            } else {
                sub = blocked ? upper(f.lockWord()) + "   " + range() : partProgress();
            }
        }
        boolean out = live && outOfFight();
        boolean disabled = !volley.active() && !engaged() && !confirm
                && (selection == null ? out : TacticalVolley.disableComplete(selection, out));
        boolean done = live && selection != null && !confirm && volley.picksOffline();
        int y = disabled ? heading(t("cant_fight_now"), t("out_of_fight"), GREEN)
                : done ? heading(t("picks_offline"), partProgress(), GREEN) : heading(title, sub);
        if (live && parts.isEmpty()) {
            int start = b.right() - g.u(50);
            g.fill(start, b.y() + g.u(5), g.u(50), g.u(4), CYAN, .17);
            g.fill(start, b.y() + g.u(5), g.u(50) * Math.min(1, f.lockProgress), g.u(4), CYAN, 1);
            g.hit(new Box(start, b.y(), g.u(50), g.u(13)), send(TacticalFireControlButtons.SCAN_TARGET), null);
        } else if (live && contact(f) != null && contact(f).tier() != dev.voidcraft.model.sensor.ScanTier.DEEP) {
            g.key(new Box(b.right() - g.u(50), b.y(), g.u(50), g.u(13)), t("scan"), CYAN, false,
                    send(TacticalFireControlButtons.SCAN_TARGET));
        }
        g.row(0);
        for (int i = 0; i < TABS.length; i++) {
            int index = i;
            g.targetTab(i, upper(word(TABS[i])), screen.tab == i, () -> {
                screen.tab = index;
                if (index != 2) {
                    screen.boxMode = false;
                }
                screen.confirmUntil = 0;
                if (live && index == 4) {
                    screen.send(TacticalAimButtons.WHOLE);
                } else if (live && selection != null && selection.whole() && !volley.active()) {
                    screen.send(TacticalAimButtons.CENTRE);
                }
            });
        }
        y += g.u(24);
        g.row(1);
        if (screen.tab == 1) {
            var buses = networks(contact(f));
            int per = Math.max(1, Math.min(buses.size(), 3));
            int height = g.u(buses.size() > 6 ? 21 : buses.size() > 3 ? 25 : 30);
            for (int i = 0; i < buses.size(); i++) {
                networkKey(cell(b, i, per, y, height), buses.get(i));
            }
            if (buses.isEmpty()) {
                g.text(t("scan_her_first"), b.x(), y + g.u(11), b.w(), GOLD);
            }
            y += (height + g.u(3)) * Math.max(1, (buses.size() + per - 1) / per);
        } else if (screen.tab == 2) {
            blocks(b, y);
            y += g.u(57);
        } else if (screen.tab == 3) {
            for (var area : HullArea.values()) {
                int slot = area.ordinal() / 2 + (1 - area.ordinal() % 2) * 3;
                var name = Component.translatable("voidcraft.tactical.aim.key.area." + lower(area));
                g.key(cell(b, slot, 3, y, g.u(26)), upper(name), CYAN,
                        aim(f) instanceof AimSpec.Area chosen && chosen.area() == area,
                        live ? send(TacticalAimButtons.area(area)) : null);
            }
            y += g.u(60);
        } else if (screen.tab == 4) {
            wholeShip(y);
            y += g.u(57);
        } else {
            for (var group : TargetGroup.values()) {
                int index = group.ordinal(), n = count(group, false);
                Box tile = cell(b, index, 4, y, g.u(25));
                boolean lit = selection != null && (selection.includes(group) || selection.whole()
                        && (index == 0 || index == 2 || index == 3));
                systemTile(group, tile, n, lit);
                var filter = AimSpec.Salvo.panel(group, selection);
                g.hit(tile, n > 0 ? () -> screen.submitSet(f.designated.token().value(), filter.argument()) : null,
                        n == 0 ? word("unknown") : word("known", count(group, true), n));
            }
            y += g.u(57);
        }
        g.endRow();
        if (volley.active()) {
            progress(y);
            y += g.u(24);
            g.fire(new Box(b.x(), y, b.w(), g.u(31)), t("hold_fire"), fire(), true);
            enemy(b, y + g.u(39));
            return;
        }
        if (disabled || done) {
            if (disabled) {
                afterDisable(y);
            } else {
                afterPicks(y);
            }
            enemy(b, y + g.u(63));
            return;
        }
        boolean order = live && selection != null;
        int half = (b.w() - g.u(6)) / 2;
        Runnable destroy = () -> {
            if (selection.whole() && !confirm) {
                screen.confirmToken = f.designated.token().value();
                screen.confirmUntil = f.nowMs + 3000;
            } else {
                screen.send(confirm ? TacticalAimButtons.CONFIRM_DESTROY : TacticalAimButtons.DESTROY);
                screen.confirmUntil = 0;
            }
        };
        boolean destructive = order && selection.destroy();
        g.segment(new Box(b.x(), y, half, g.u(21)), t("disable"), t("destroy"), destructive,
                destructive ? RED : GOLD, order ? send(TacticalAimButtons.DISABLE) : null, order ? destroy : null);
        g.segment(new Box(b.right() - half, y, half, g.u(21)), t("focus"), t("spread"), order && selection.spread(),
                GOLD, order ? send(TacticalAimButtons.FOCUS) : null, order ? send(TacticalAimButtons.SPREAD) : null);
        y += g.u(24);
        g.fire(new Box(b.x(), y, b.w(), g.u(31)), t(engaged() ? "hold_fire" : "fire"), fire(), engaged());
        y += g.u(39);
        enemy(b, y);
    }

    private static final List<TargetGroup> FOLLOW_UP = List.of(TargetGroup.WEAPONS, TargetGroup.PROPULSION,
            TargetGroup.POWER, TargetGroup.SHIELDS);

    private void afterPicks(int y) {
        var next = FOLLOW_UP.stream().filter(group -> count(group, true) > 0).findFirst().orElse(null);
        int slot = next == null ? TargetGroup.WEAPONS.ordinal() : next.ordinal();
        g.pictured(cell(b, 0, 2, y, g.u(34)), BridgeIcon.GROUP[slot],
                next == null ? t("no_live_parts") : t("now_her") + " " + panelName(next), SYSTEM[slot], true,
                next == null ? null : () -> {
                    screen.tab = 0;
                    screen.boxMode = false;
                    var order = AimSpec.Salvo.panel(next, selection);
                    volley.follow(screen, f, parts, order,
                            () -> screen.submitSet(f.designated.token().value(), order.argument()));
                }, true);
        g.pictured(cell(b, 1, 2, y, g.u(34)), BridgeIcon.SHIP,
                upper(Component.translatable("voidcraft.tactical.holo.whole_ship")), RED, true, () -> {
                    screen.tab = 4;
                    screen.boxMode = false;
                    volley.follow(screen, f, parts, new AimSpec.Salvo(AimSpec.Salvo.SHIP),
                            send(TacticalAimButtons.WHOLE));
                }, true);
        y += g.u(37);
        if (!selection.destroy()) {
            var destroy = selection.withPolicy(selection.argument() | AimSpec.Salvo.DESTROY);
            g.pictured(cell(b, 0, 2, y, g.u(17)), BridgeIcon.FIRE, t("destroy_it"), RED, false,
                    () -> volley.follow(screen, f, parts, destroy, send(TacticalAimButtons.DESTROY)), false);
        }
        var clear = selection.destroy() ? new Box(b.x(), y, b.w(), g.u(17)) : cell(b, 1, 2, y, g.u(17));
        g.pictured(clear, BridgeIcon.NO, t("pick_again"), CYAN, false, send(TacticalAimButtons.CENTRE), false);
    }

    private void afterDisable(int y) {
        // The combat band combines mission kills and terminal damage. It grants no repair authority.
        var next = f.contacts.contacts().stream().filter(c -> !c.token().equals(f.designated.token())
                && c.relation().orElse(null) == IffRelation.HOSTILE).findFirst();
        g.pictured(cell(b, 0, 2, y, g.u(34)), BridgeIcon.VIEW, t("view_her"), GREEN, true, () -> {
            selectLens(0);
            show(HoloPage.VIEW);
        }, true);
        g.pictured(cell(b, 1, 2, y, g.u(34)), BridgeIcon.TARGET, t("next_enemy"), RED, true,
                next.isEmpty() ? null : () -> choose(next.orElseThrow()), true);
        g.pictured(new Box(b.x(), y + g.u(37), b.w(), g.u(17)), BridgeIcon.FIRE, t("blow_her_up"),
                RED, false, () -> {
                    screen.tab = 4;
                    screen.confirmToken = f.designated.token().value();
                    screen.confirmUntil = f.nowMs + 3000;
                    screen.send(TacticalAimButtons.WHOLE);
                }, false);
    }

    private void pickNetwork(PowerNetworkReading net) {
        if (!f.seatDesignates() || !networks(contact(f)).contains(net)) {
            return;
        }
        var next = AimSpec.Salvo.network(net.index(), net.version(),
                selection != null && selection.destroy(), selection != null && selection.spread());
        screen.submitSet(f.designated.token().value(), next.argument());
    }

    private void networkKey(Box key, PowerNetworkReading net) {
        var trace = targetTable.trace;
        double progress = trace.progress(net);
        boolean found = progress == 1;
        boolean on = found ? selection != null && selection.networkIndex() == net.index()
                && selection.networkVersion() == net.version() : trace.waiting(net);
        int colour = BUS[net.index() - 1];
        int total = 0, working = 0, batteries = 0, members = 0;
        boolean unknown = false;
        for (var part : parts) {
            if (!part.on(net)) {
                continue;
            }
            members++;
            if (part.type() == SubsystemClass.POWER_PLANT) {
                total++;
                unknown |= part.hp() < 0;
                if (part.hp() > 45) {
                    working++;
                }
            } else if (part.type() == SubsystemClass.POWER_STORAGE) {
                unknown |= part.hp() < 0;
                if (part.hp() > 45) {
                    batteries++;
                }
            }
        }
        boolean dark = found && !unknown && total > 0 && working + batteries == 0;
        g.button(key, dark && !on ? 0x5a2a2e : found || on ? colour : 0x4e7484, on, true);
        Box badge = new Box(key.x() + g.u(4), key.y() + g.u(4), g.u(13), g.u(13));
        g.surface(badge, colour, blend(0x0a1a24, colour, found ? .55 : .2), 0x050d14, 1, 1, false);
        g.print(letter(net.index()), key.x() + g.u(11), key.y() + g.u(10.5), g.u(11), 1, WHITE, 1);
        int x = key.x() + g.u(21), w = key.w() - g.u(24), y = key.y();
        if (found) {
            String status = dark ? t("dark") : total == 0 ? members + " " + t("parts")
                    : (unknown ? "?" : working) + " " + t("of") + " " + total;
            g.text(status, x, y + g.u(7.5), w, dark ? 0xff6a70 : WHITE);
            g.text(t(total == 0 ? "power" : total == 1 ? "reactor" : "reactors"),
                    x, y + g.u(17), w, on ? WHITE : blend(INK, colour, .12));
            double age = (f.nowMs - trace.foundAt(net)) / 600.;
            if (age < 1 && !f.config.flashReduced()) {
                g.p.additive();
                g.fill(key.x(), y, key.w(), key.h(), colour, .35 * (1 - age));
                g.p.normal();
            }
        } else {
            g.text(t(progress > 0 ? "finding" : "looking"), x, y + g.u(7.5), w, WHITE);
            double top = y + g.u(16), width = w - g.u(2);
            g.fill(x, top, width, g.u(3), 0x02070b, .8);
            g.fill(x, top, width * progress, g.u(3), colour, 1);
            if (progress > 0) {
                g.fill(x + width * progress - g.k, top - g.k, 1.6 * g.k, 5 * g.k, WHITE, 1);
            }
        }
        g.hit(key, () -> {
            if (!found) {
                trace.prefer(net);
            } else if (on && !volley.active()) {
                letGo();
            } else {
                trace.cancel();
                pickNetwork(net);
            }
        }, null);
    }

    private void blocks(Box panel, int y) {
        var bits = selection == null ? new java.util.BitSet() : selection.selectedSet();
        Part last = null;
        for (var p : parts) {
            if (bits.get(p.index())) {
                last = p;
                if (p.index() == screen.lastPick) {
                    break;
                }
            }
        }
        int width = g.u(50), x = panel.x(), right = panel.right() - width;
        Box box = new Box(right, y, width, g.u(25));
        g.button(box, GOLD, screen.boxMode, true);
        BridgeIcon.SCAN.draw(g, right + g.u(12), y + g.u(12), g.u(11), screen.boxMode ? WHITE : GOLD, 1);
        g.print(t("box"), right + g.u(31), y + g.u(12), g.u(28), 1, screen.boxMode ? WHITE : GOLD, 1);
        g.hit(box, () -> screen.boxMode = !screen.boxMode, null);
        var chosen = last;
        g.key(new Box(right, y + g.u(28), width, g.u(25)), t("all_like"), CYAN, false,
                chosen == null ? null : () -> {
                    var more = (java.util.BitSet) bits.clone();
                    for (Part p : parts) {
                        if (p.type() == chosen.type() && p.function() == chosen.function()) {
                            more.set(p.index());
                        }
                    }
                    TargetDesk.selectBits(screen, f, more);
                });
        Box card = new Box(x, y, panel.w() - width - g.u(3), g.u(53));
        int tint = chosen == null ? 0x2f7f9c : chosen.colour();
        g.surface(card, tint, 0x0a1c28, 0x050d14, .9, .8, false);
        int left = x + g.u(6), span = card.w() - g.u(12);
        if (chosen == null) {
            g.text(t(screen.boxMode ? "drag_over" : "tap_block"), left, y + g.u(11), span, WHITE);
            g.text(t(screen.boxMode ? "pick_all" : "on_holo"), left, y + g.u(23), span, INK);
            return;
        }
        for (TargetGroup group : TargetGroup.values()) {
            if (group.onPanel(chosen.type(), chosen.function())) {
                BridgeIcon.GROUP[group.ordinal()].draw(g, x + g.u(13), y + g.u(13), g.u(14), tint, 1);
                break;
            }
        }
        g.text(chosen.name().getString(), x + g.u(25), y + g.u(9), card.w() - g.u(29), WHITE);
        String hp = chosen.hp() < 0 ? "?" : chosen.hp() == 0 ? t("gone") : chosen.hp() + "%";
        g.text(hp, x + g.u(25), y + g.u(19), card.w() - g.u(29), INK);
        g.fill(left, y + g.u(28), span, g.u(4), 0x02070b, .8);
        g.fill(left, y + g.u(28), span * Math.max(0, chosen.hp()) / 100., g.u(4),
                chosen.hp() <= 45 ? RED : GREEN, 1);
        int n = bits.cardinality();
        g.text(n + " " + t(n == 1 ? "block_picked" : "blocks_picked"), left, y + g.u(42), span - g.u(34), GOLD);
        g.right(t("clear"), card.right() - g.u(6), y + g.u(42), g.u(29), INK);
        g.hit(new Box(card.right() - g.u(34), y + g.u(36), g.u(32), g.u(16)),
                send(TacticalAimButtons.CENTRE), null);
    }

    private java.util.Optional<FireResult> currentImpact() {
        return java.util.Optional.ofNullable(latestImpact).filter(result -> f.seatDesignates()
                && result.contact().filter(f.designated.token()::equals).isPresent());
    }

    private boolean strikingShield() {
        if (!f.target.readings().shield().drawsShell()) {
            return false;
        }
        return currentImpact().filter(hit -> hit.faceCollapsed()
                || hit.outcome() == dev.voidcraft.model.firecontrol.FireOutcome.HIT_HULL).isEmpty();
    }

    private String partProgress() {
        var count = TacticalVolley.progress(selection, parts, networks(contact(f)));
        return count.total() == 0 ? upper(f.lockWord()) : word("out_count", count.down(), count.total()).getString();
    }

    private void progress(int y) {
        boolean shielded = strikingShield();
        double value;
        String shown;
        if (shielded) {
            int face = impactOrFacing();
            long percent = face < 0 ? -1 : facePercent(face);
            shown = percent < 0 ? shield() : percent + "%";
            var band = f.target.readings().shield();
            value = percent >= 0 ? percent / 100.0 : band.bandCount() == 0 ? 0
                    : (double) band.litSegments() / band.bandCount();
        } else {
            var count = TacticalVolley.progress(selection, parts, networks(contact(f)));
            shown = count.total() == 0 ? "?" : count.down() + " / " + count.total();
            value = count.total() == 0 ? 0 : count.down() / (double) count.total();
        }
        g.text(shielded ? t("her_shield") : t("knocked_out"), b.x(), y + g.u(5), b.w() * .55, INK);
        g.right(shown, b.right(), y + g.u(5), b.w() * .45, WHITE);
        g.fill(b.x(), y + g.u(11), b.w(), g.u(6), 0x01070c, 1);
        g.fill(b.x(), y + g.u(11), b.w() * Math.min(1, value), g.u(6), shielded ? 0x45c8ff : GOLD, 1);
    }

    private static String faceName(int face) {
        return switch (face) {
            case 0 -> t("front");
            case 1 -> t("back");
            case 2 -> t("left");
            case 3 -> t("right");
            case 4 -> t("top");
            default -> t("belly");
        };
    }

    private static String faceValue(int side, long percent) {
        return side < 0 ? "?" : faceName(side) + " " + (percent < 0 ? "?" : percent == 0 ? t("down") : percent + "%");
    }

    private int impactOrFacing() {
        return currentImpact().flatMap(FireResult::face).map(Enum::ordinal).orElseGet(this::toward);
    }

    private int toward() {
        int side = directBand(dev.voidcraft.model.sensor.KnowledgeField.SHIELD_ASPECT, 6);
        return side >= 0 && facePercent(side) >= 0 ? side : -1;
    }

    private int directBand(dev.voidcraft.model.sensor.KnowledgeField field, int scale) {
        var report = contact(f);
        if (report == null || report.tier() != dev.voidcraft.model.sensor.ScanTier.DEEP
                || report.state() != dev.voidcraft.model.sensor.ContactState.TRACKED
                || report.provenance() != dev.voidcraft.model.sensor.Provenance.OWN_SENSORS
                || f.reportHeldTicks > 40 || report.ageTicks() > 40 - f.reportHeldTicks) {
            return -1;
        }
        var rows = report.entriesOf(field);
        return rows.size() == 1 && rows.get(0).value() instanceof dev.voidcraft.model.sensor.DisclosedValue.Bucket b
                && b.bucketCount() == scale ? b.index() : -1;
    }

    private long facePercent(int side) {
        long charge = facePermille(side);
        return charge <= 0 ? charge : Math.max(1, Math.round(charge / 10.));
    }

    private long facePermille(int side) {
        var held = contact(f);
        if (held == null) {
            return -1;
        }
        // Only a complete sorted bank or a consistent sparse report can be mapped to faces.
        var states = held.entriesOf(dev.voidcraft.model.sensor.KnowledgeField.SHIELD_REGION_CHARGE);
        if (states.size() == 6
                && states.get(side).value() instanceof dev.voidcraft.model.sensor.DisclosedValue.Exact q) {
            return q.value() >= 0 && q.value() <= 1000 ? q.value() : -1;
        }
        int seen = 0, mask = 0;
        long value = 0;
        for (var state : states) {
            if (!(state.value() instanceof dev.voidcraft.model.sensor.DisclosedValue.Exact q)) {
                return -1;
            }
            var named = dev.voidcraft.model.sensor.ShieldFaceReading.decode(q.value()).orElse(null);
            if (named == null || mask != 0 && mask != named.mask() || (seen & 1 << named.face()) != 0) {
                return -1;
            }
            mask = named.mask();
            seen |= 1 << named.face();
            if (side == named.face()) {
                value = named.permille();
            }
        }
        return seen != 0 && mask == seen ? value : -1;
    }

    private void enemy(Box panel, int y) {
        panel = panel.inset(g.u(5) - g.u(4));
        if (y + g.u(42) > panel.bottom()) {
            return;
        }
        int heading = y + g.u(3.5);
        if (facePercent(0) < 0) {
            g.text(t("her_shield"), panel.x(), heading, panel.w() * .55, DIM);
            g.right(shield(), panel.right(), heading, panel.w() * .44, CYAN);
        } else {
            rule(panel, t("her_shield"), heading);
        }
        int[] order = {0, 4, 2, 1, 5, 3};
        int near = toward();
        double width = (panel.w() - 6 * g.k) / 3;
        for (int i = 0; i < 6; i++) {
            int n = order[i];
            long percent = facePercent(n);
            String face = percent < 0 ? "?" : Long.toString(percent);
            g.shieldCell(panel.x() + i % 3 * (width + 3 * g.k), y + (11 + i / 3 * 15) * g.k,
                    width, faceName(n) + " " + face, percent, faceInk(n, percent), near == n);
        }
        y += g.u(45);
        if (y + g.u(44) <= panel.bottom()) {
            rule(panel, t("about_her"), y + g.u(3.5));
            y += g.u(14.5);
            metric(panel, y, t("hull2"), hull(), hullTint());
            y += g.u(12);
            var count = TacticalContactSheet.Plants.read(parts);
            if (y + g.u(7.5) <= panel.bottom()) {
                metric(panel, y, t("plant_count"), plants(count), count.known() && count.online() == 0 ? RED : WHITE);
                y += g.u(12);
            }
            if (y + g.u(7.5) <= panel.bottom()) {
                String powerRating = rating();
                metric(panel, y, t("rated_power"), powerRating, powerRating.equals(t("not_read")) ? DIM : WHITE);
                y += g.u(12);
            }
            if (y + g.u(7.5) <= panel.bottom()) {
                metric(panel, y, t("parts_found"), String.valueOf(parts.size()), WHITE);
                y += g.u(12);
            }
            if (y + g.u(7.5) <= panel.bottom()) {
                String band = sizeBand();
                metric(panel, y, t("size"), band, band.equals(t("not_read")) ? DIM : WHITE);
                y += g.u(12);
            }
            if (y + g.u(7.5) <= panel.bottom()) {
                // A disclosed shell omits interior blocks and cannot give the total.
                metric(panel, y, t("blocks"), t("not_read"), DIM);
                y += g.u(12);
            }
            if (y + g.u(7.5) <= panel.bottom()) {
                String crew = crewReading();
                metric(panel, y, t("crew"), crew, crew.equals(t("not_read")) ? DIM : WHITE);
                y += g.u(12);
            }
        }
        // Desk.notes starts at the shield grid's lower edge. Ink.text uses the top of a seven-unit cell.
        history(panel, y + g.u(3.5));
    }

    private String name(OverlayContact ship) {
        return "#" + ship.token().value() + " " + upper(Component.translatable(
                OverlayKeys.relationKey(ship.relation().orElse(null))));
    }

    private record MapPin(OverlayContact contact, double x, double y, double radius, int colour, int side) {
    }

    private record MapLabel(MapPin pin, Box bounds, String text, int side, boolean disabled) {
    }

    private static final class MapView {
        double angle, pitch, zoom = 1, spin;
        double shownAngle, shownPitch, shownZoom = 1;
        double x, z, range = 1200;
        long last, touched;
        MapView(double angle, double pitch) {
            this.angle = angle;
            this.pitch = pitch;
        }
    }

    private final MapView mapView = new MapView(.38, .62);
    private final MapView fleetView = new MapView(.6, .78);
    private final double[] location = new double[4];

    private void plot(Box box) {
        boolean fleet = page == HoloPage.FLEET;
        MapView view = fleet ? fleetView : mapView;
        double dt = Math.max(0, Math.min(.1, .001 * (f.nowMs - view.last)));
        boolean first = view.last == 0 || f.config.motionReduced();
        view.last = f.nowMs;
        if (fleet) {
            double x0 = f.ownX, x1 = f.ownX, z0 = f.ownZ, z1 = f.ownZ;
            for (OverlayContact contact : f.contacts.contacts()) {
                if (contact.positioned()) {
                    x0 = Math.min(x0, contact.positionX());
                    x1 = Math.max(x1, contact.positionX());
                    z0 = Math.min(z0, contact.positionZ());
                    z1 = Math.max(z1, contact.positionZ());
                }
            }
            double k = first ? 1 : 1 - Math.exp(-3 * dt);
            view.x += ((x0 + x1) * .5 - view.x) * k;
            view.z += ((z0 + z1) * .5 - view.z) * k;
            double fit = TacticalPlot.fleetRange(x1 - x0, z1 - z0);
            view.range += (fit - view.range) * (first ? 1 : 1 - Math.exp(-2.5 * dt));
        } else if (!first && eyes[page.ordinal()] == 0 && f.nowMs - view.touched > 5000) {
            view.spin += dt * .10;
        }
        double turn = first ? 1 : 1 - Math.exp(-9 * dt);
        view.shownAngle = dev.voidcraft.client.tactical.holo.HoloCam.turnToward(
                view.shownAngle, view.angle + view.spin, turn);
        view.shownPitch += (view.pitch - view.shownPitch) * turn;
        view.shownZoom += (view.zoom - view.shownZoom) * (first ? 1 : 1 - Math.exp(-5.5 * dt));
        table.plot(view.shownAngle, view.shownPitch, view.shownZoom, fleet);
        double t = f.config.motionReduced() ? 0 : Math.min(1, (f.nowMs - changed) / 500.0) - 1;
        double e = 1 + t * t * (2.4 * t + 1.4);
        var chart = new TacticalPlot(fleet, fleet ? view.x : f.ownX, f.ownY, fleet ? view.z : f.ownZ, view.range, e);
        var origin = chart.at(f.ownX, f.ownY, f.ownZ);
        double ox = origin.x(), oz = origin.z();
        double ownSize = fleet ? TacticalPlot.fleetSize(f.own.map(OwnShipHull.Model::metres).orElse(48.), view.range)
                : .34;
        if (fleet) {
            table.fleetGrid(ox, oz, view.range);
        }
        List<Box> placed = new java.util.ArrayList<>();
        double ownX = Double.NaN, ownY = Double.NaN;
        if (table.miniature(table.ownMiniature(f), ox, fleet ? -.48 : -.32, oz,
                Math.atan2(f.ownRotation[2], f.ownRotation[8]), ownSize, fleet ? FLEET_INK[0] : 0x58d890,
                location, fleet, true)) {
            ownX = location[0];
            ownY = location[1];
            if (fleet) {
                table.fleetMark(ox, oz, 0, FLEET_INK[0], false);
                ownY += g.u(13.5);
            } else if (table.spot(ox, -.62, oz, location)) {
                ownX = location[0];
                ownY = location[1] + g.u(8.5);
            }
            placed.add(new Box((int) ownX - g.u(14), (int) ownY - g.u(7), g.u(28), g.u(14)));
        }
        List<MapPin> pins = new java.util.ArrayList<>();
        for (var contact : f.contacts.contacts()) {
            if (!contact.positioned()) {
                continue;
            }
            var point = chart.at(contact.positionX(), contact.positionY(), contact.positionZ());
            double px = point.x(), py = point.y(), pz = point.z();
            int side = fleet && member(contact.token().value()) ? 1 : contact.relation()
                    .map(relation -> switch (relation) {
                case FRIENDLY -> 2;
                case NEUTRAL -> 3;
                case HOSTILE -> 4;
                case SUSPECT -> 5;
            }).orElse(-1);
            int colour = fleet && side >= 1 && side <= 4 ? fleetInk(side)
                    : f.relationRgb(contact.relation().orElse(null));
            double size = contact.sized() ? Math.max(.17, Math.min(.44,
                    .13 + .078 * Math.log(Math.max(.01, contact.hullRadiusMetres()) / 10))) : .19;
            if (fleet && contact.sized()) {
                size = TacticalPlot.fleetSize(2 * contact.hullRadiusMetres(), view.range);
            }
            var shell = dev.voidcraft.adapter.fabric.client.sensor.HullSilhouetteClientState
                    .shown(contact.token(), f.science);
            double heading = contact.velocityKnown() ? Math.atan2(contact.velocityX(), contact.velocityZ()) : 0;
            if (!table.miniature(shell.map(s -> ContactMeshes.of(s, true)).orElse(null), px, py, pz, heading,
                    size, colour, location, fleet, false)) {
                continue;
            }
            if (fleet) {
                table.fleetMark(px, pz, side, colour, contact.selected());
            } else if (contact.selected()) {
                table.bearing(px, pz, colour);
            }
            pins.add(new MapPin(contact, location[0], location[1], location[3] * size * .5, colour, side));
        }
        plotEffects.draw(table, g, chart);
        table.finishPlot();
        if (fleet) {
            g.pass(BridgePrograms.GLASS);
            if (Double.isFinite(ownX) && f.seatDesignates()) {
                for (var pin : pins) {
                    if (pin.contact().token().equals(f.designated.token())) {
                        orderLine(ownX, ownY - g.u(13.5), pin.x(), pin.y(), FLEET_INK[0]);
                    }
                }
            }
            for (var member : screen.fleet().members()) {
                drawOrder(pins, member.contact(), member.target());
            }
        }
        Box legend = new Box(box.right() - g.u(94), box.y() + g.u(25), g.u(86), g.u(60));
        if (fleet) {
            placed.add(legend);
        }
        List<MapLabel> labels = new java.util.ArrayList<>();
        for (var pin : pins) {
            int margin = Math.max(g.u(7), Math.min(g.u(18), (int) (pin.radius() * .7)));
            placed.add(new Box((int) pin.x() - margin, (int) pin.y() - margin, 2 * margin, 2 * margin));
        }
        pins.sort(java.util.Comparator.comparing(pin -> !pin.contact().selected()));
        g.pass(BridgePrograms.GLASS);
        for (var pin : pins) {
            var contact = pin.contact();
            double x = pin.x(), y = pin.y();
            int colour = pin.colour();
            if (contact.selected() && !fleet) {
                double rx = Math.max(g.u(9), pin.radius() * .8), ry = Math.max(g.u(8), pin.radius() * .55);
                double arm = Math.min(10 * g.k, .7 * Math.min(rx, ry));
                for (int k = 0; k < 4; k++) {
                    int sx = k % 2 == 0 ? -1 : 1, sy = k < 2 ? -1 : 1;
                    double u = x + sx * rx, v = y + sy * ry;
                    g.p.line(u, v, u - sx * arm, v, colour, 1, 1.2 * g.k);
                    g.p.line(u, v, u, v - sy * arm, colour, 1, 1.2 * g.k);
                }
            }
            int extent = g.u(13);
            Box dot = new Box((int) x - extent, (int) y - extent, 2 * extent, 2 * extent);
            mapKey(dot, contact);
            int side = pin.side();
            String caption = TacticalHoloFrame.tokenLabel(contact).getString();
            boolean disabled = (fleet || !scienceMap) && fightState(contact) == FightState.DISABLED;
            int extra = fleet ? 26 + (side >= 0 ? length(sideName(side)) : 0) : 8;
            int w = g.u(Math.max(disabled ? length(t("disabled")) + 6 : 24, length(caption) + extra));
            int h = g.u(disabled ? (fleet ? 27 : 24) : 13);
            int baseX = Math.max(box.x() + 3, Math.min(box.right() - w - 3, (int) x - w / 2));
            int baseY = fleet ? (int) Math.max(box.y() + g.u(40), y - pin.radius() * .9 - g.u(24))
                    : (int) (y - Math.min(g.u(26), pin.radius() * .55) - g.u(disabled ? 27 : 16));
            Box label = null;
            double cost = Double.MAX_VALUE;
            for (int row = -5; row <= 6; row++) {
                for (int col = -3; col <= 3; col++) {
                    int left = baseX + col * (w + g.u(3));
                    int top = baseY + row * (h + g.u(2));
                    if (left < box.x() + 2 || left + w > box.right() - 2 || top < box.y() + g.u(23)
                            || top + h > box.bottom() - g.u(26)) {
                        continue;
                    }
                    double score = Math.hypot(left - baseX, top - baseY) + (row > 0 ? g.u(7) : 0);
                    if (score >= cost) {
                        continue;
                    }
                    Box candidate = new Box(left, top, w, h);
                    if (placed.stream().noneMatch(candidate::overlaps)) {
                        label = candidate;
                        cost = score;
                    }
                }
            }
            if (label == null) {
                continue;
            }
            int pad = g.u(2);
            placed.add(new Box(label.x() - pad, label.y() - pad, w + 2 * pad, h + 2 * pad));
            if (Math.abs(label.x() - baseX) > 2 || Math.abs(label.y() - baseY) > g.u(20)) {
                g.p.line(label.x() + w * .5, label.y() + h * .5, x, y, colour, .57, .68 * g.k);
            }
            labels.add(new MapLabel(pin, label, caption, side, disabled));
        }
        // Paint the entire leader layer before any lettering. A later ship's line can cross
        // another leader in a close formation but must never be drawn through its name.
        if (Double.isFinite(ownX)) {
            g.print(t("you"), ownX, ownY, g.u(40), 1, GREEN, 1);
            if (fleet && !linking) {
                Box mine = new Box((int) ownX - g.u(14), (int) ownY - g.u(7), g.u(28), g.u(14));
                source(mine, 0);
                g.hit(mine, () -> assign = assign == 0 ? -1 : 0, null);
            }
        }
        for (var entry : labels) {
            var contact = entry.pin().contact();
            Box label = entry.bounds();
            int colour = entry.pin().colour(), w = label.w(), h = label.h(), side = entry.side();
            String caption = entry.text();
            Box plate = label;
            if (entry.disabled()) {
                int width = fleet ? w : g.u(Math.max(24, length(caption) + 8));
                plate = new Box(label.x() + (w - width) / 2, label.y(), width, g.u(13));
            }
            g.surface(plate, colour, blend(0x08161f, colour, contact.selected() ? .45 : .12),
                    0x040a10, .92, contact.selected() ? 1 : .75, false);
            double mid = label.y() + plate.h() * .5;
            int ink = contact.selected() ? WHITE : colour;
            if (fleet) {
                sideIcon(side, label.x() + 6.5 * g.k, mid, colour);
                double start = label.x() + 15 * g.k;
                if (side >= 0) {
                    String word = sideName(side);
                    double span = (length(word) + 6) * g.k;
                    g.fill(label.x() + 12 * g.k, label.y() + g.k, span, 11 * g.k,
                            colour, contact.selected() ? .55 : .32);
                    g.text(word, start, mid, span, WHITE);
                    start += span;
                }
                g.text(caption, start, mid, label.right() - start - 2 * g.k, ink);
            } else {
                g.print(caption, label.x() + w * .5, mid, w - 4, 1, ink, 1);
            }
            if (entry.disabled()) {
                g.print(t(fleet ? "cant_fight" : "disabled"), label.x() + w * .5,
                        mid + g.u(fleet ? 15 : 11), w - 4, 1, GOLD, 1);
            }
            mapKey(label, contact);
        }
        String count = f.contacts.contacts().size() + " " + t(fleet ? "ships" : "ships_on_sensors");
        String title = t(fleet ? "fleet_view" : "who_is_around_you") + ": " + count;
        g.text(scienceMap ? t("science_map") : title, box.x() + g.u(6), box.y() + g.u(11.5),
                box.w() * .72, scienceMap ? VIOLET : CYAN);
        if (fleet) {
            fleetHint(box);
            g.surface(legend, DARK, 0x04101a, 0x02060a, .75, .2, false);
            for (int i = 0; i < FLEET_INK.length; i++) {
                int at = legend.y() + g.u(7 + i * 11);
                sideIcon(i, legend.x() + g.u(8), at, fleetInk(i));
                g.text(sideName(i), legend.x() + g.u(16), at, legend.w() - g.u(19), fleetInk(i));
            }
            int step = TacticalPlot.step(view.range);
            double width = step * .92 / view.range * Math.min(box.w() * 1.68, box.h() * 1.62) * view.shownZoom / 3.5;
            double x = box.x() + 8 * g.k, y = box.bottom() - 14 * g.k;
            if (width < box.w() - 65 * g.k) {
                g.fill(x, y, width, 1.4 * g.k, CYAN, .9);
                g.fill(x, y - 3 * g.k, 1.2 * g.k, 6 * g.k, CYAN, .9);
                g.fill(x + width, y - 3 * g.k, 1.2 * g.k, 6 * g.k, CYAN, .9);
                g.text(step + " M", x + width + 5 * g.k, y + .5 * g.k, 50 * g.k, CYAN);
            }
        } else {
            shipsKey(box);
        }
    }

    private void fleetHint(Box box) {
        int left = box.x() + g.u(6), top = box.y() + g.u(27.5);
        int width = box.w() - g.u(110);
        int tint = blend(CYAN, WHITE, .30);
        if (assign >= 0) {
            String who = assign == 0 ? t("you") : fleetName(assign);
            g.text(t("fleet_choose") + " " + who, left, top, width, WHITE);
        } else if (screen.fleet().members().isEmpty()) {
            g.text(t("invite_hint"), left, top, width, tint);
        } else {
            g.text(t("fleet_drag"), left, top, width, tint);
            g.text(t("fleet_click"), left, top + g.u(10), width, tint);
        }
    }

    private static final int[] FLEET_INK = {0x62f59a, 0x5cf2c4, 0x6fa8ff, 0xe9d9a0, 0xff4b57};

    private int fleetInk(int side) {
        if (f.config.colorSafePalette() && side >= 2) {
            return f.relationRgb(switch (side) {
                case 2 -> dev.voidcraft.model.sensor.IffRelation.FRIENDLY;
                case 3 -> dev.voidcraft.model.sensor.IffRelation.NEUTRAL;
                default -> dev.voidcraft.model.sensor.IffRelation.HOSTILE;
            });
        }
        return FLEET_INK[side];
    }

    private static String sideName(int side) {
        return switch (side) {
            case 0 -> t("you");
            case 1 -> t("fleet");
            case 2 -> t("friend");
            case 3 -> t("neutral");
            case 4 -> t("enemy");
            default -> t("suspect");
        };
    }

    private void sideIcon(int side, double x, double y, int colour) {
        double r = g.k * 3.4;
        if (side < 0 || side > 4) {
            g.print("?", x, y, 2 * r, 1, colour, 1);
            return;
        }
        int count = side == 0 ? 12 : side == 1 ? 16 : side == 4 ? 3 : 4;
        double turn = side == 4 ? Math.PI : side == 2 ? Math.PI / 4 : 0;
        double step = 2 * Math.PI / count;
        for (int i = 0; i < count; i++) {
            double a = turn + i * step, b = a + step;
            double ax = Math.sin(a) * r, ay = -Math.cos(a) * r;
            double bx = Math.sin(b) * r, by = -Math.cos(b) * r;
            if (side != 0) {
                g.stroke(x + ax, y + ay, x + bx, y + by, 1.3 * g.k, colour, 1);
            }
            if (side < 2) {
                double k = side == 0 ? .9 : .35;
                g.p.quad(x, y, x + ax * k, y + ay * k, x + bx * k, y + by * k, x, y, colour, 1);
            }
        }
    }

    private void mapKey(Box box, OverlayContact ship) {
        long token = ship.token().value();
        if (page == HoloPage.FLEET && !linking) {
            source(box, token);
            fleetDestinations.put(box, ship);
        }
        if (fleetSources.containsKey(box)) {
            g.hit(box, () -> assign = assign == token ? -1 : token, null);
        } else {
            g.hit(box, () -> choose(ship), null);
        }
    }

    private void choose(OverlayContact ship) {
        if (page == HoloPage.FLEET && assign >= 0) {
            if (ship.relation().orElse(null) == IffRelation.HOSTILE) {
                if (assign == 0) {
                    screen.designate(ship.token().value());
                    assign = -1;
                } else {
                    order(Action.FOCUS, assign, ship.token().value());
                }
            }
            return;
        }
        if (ship.selected()) {
            show(HoloPage.TARGET);
        } else if (ship.token().value() > 0) {
            screen.designate(ship.token().value());
        }
    }

    private enum FightState { UNKNOWN, ACTIVE, DISABLED }

    private FightState fightState(OverlayContact ship) {
        if (!ship.drawable() || ship.dashed() || f.science.isEmpty() || f.reportHeldTicks > 40
                || ship.ageTicks() > 40 - f.reportHeldTicks) {
            return FightState.UNKNOWN;
        }
        for (var report : f.science.orElseThrow().knowledge().contacts()) {
            if (!report.token().equals(ship.token()) || report.ageTicks() > 40 - f.reportHeldTicks
                    || report.state() != dev.voidcraft.model.sensor.ContactState.TRACKED) {
                continue;
            }
            var rows = report.entriesOf(dev.voidcraft.model.sensor.KnowledgeField.COMBAT_STATUS);
            if (rows.size() == 1 && rows.get(0).value() instanceof dev.voidcraft.model.sensor.DisclosedValue.Bucket b
                    && b.bucketCount() == dev.voidcraft.model.sensor.DisclosureMatrix.COMBAT_STATUS_BUCKETS) {
                return b.index() == 0 ? FightState.ACTIVE : FightState.DISABLED;
            }
        }
        return FightState.UNKNOWN;
    }

    private String fightCount(List<OverlayContact> roster) {
        int foes = 0;
        for (var ship : roster) {
            var relation = ship.relation().orElse(null);
            if (relation == null || relation == IffRelation.SUSPECT) {
                return roster.size() + " " + t("ships_on_sensors");
            }
            if (relation == IffRelation.HOSTILE) {
                var state = fightState(ship);
                if (state == FightState.UNKNOWN) {
                    return roster.size() + " " + t("ships_on_sensors");
                }
                foes += state == FightState.ACTIVE ? 1 : 0;
            }
        }
        return foes == 0 ? t("no_enemies") : foes + " " + t(foes == 1 ? "one_enemy_left" : "enemies_left");
    }

    private void contacts() {
        var roster = f.contacts.contacts();
        int y = scienceMap ? heading(t("local_battle"), t("map_hint"), VIOLET)
                : engaged() ? heading(t("fighting_everyone"), fightCount(roster), 0xff7a6a)
                : heading(t("pick_a_ship"), fightCount(roster));
        int size = Math.min(5, roster.size());
        int height = scienceMap ? 19 : roster.size() > 4 ? 18 : 21;
        g.row(0);
        for (int i = 0; i < size; i++) {
            var ship = roster.get((compact + i) % roster.size());
            var line = g.side.contact(i, height);
            int colour = f.relationRgb(ship.relation().orElse(null));
            g.button(line, colour, ship.selected(), true);
            double mid = line.y() + line.h() * .5, right = line.x() + line.w();
            BridgeIcon.CONTACT.draw(g, line.x() + 10.5 * g.k, mid, 11 * g.k, colour, 1);
            g.text(name(ship), line.x() + 20 * g.k, mid, line.w() - 111 * g.k, WHITE);
            if (scienceMap) {
                scanGrade(ship, mid);
            } else if (fightState(ship) == FightState.DISABLED) {
                g.text(t("disabled"), right - 90 * g.k, mid, 46 * g.k, GOLD);
            } else if (f.reportHeldTicks <= 40 && ship.drawable() && !ship.dashed()) {
                long token = ship.token().value();
                mapBand(DashGeometry.shieldBand(f.science, token), mid - 3.5 * g.k, 0x45c8ff);
                mapBand(DashGeometry.hullBand(f.science, token), mid + .6 * g.k, GREEN);
            }
            if (ship.positioned()) {
                double d = Math.hypot(Math.hypot(ship.positionX() - f.ownX, ship.positionZ() - f.ownZ),
                        ship.positionY() - f.ownY);
                g.right(Math.round(d) + " M", right - 4 * g.k, mid, 40 * g.k, INK);
            }
            g.hit(line.bounds(), () -> choose(ship), null);
        }
        y = (int) Math.round(g.side.contact(size, height).y() + 2 * g.k);
        if (roster.size() > size) {
            g.key(new Box(b.x(), y, b.w(), g.u(18)), t("more_ships"), CYAN, false,
                    () -> compact = (compact + size) % roster.size());
            y += g.u(20);
        }
        g.row(1);
        if (scienceMap) {
            mapSwitch = new Box(b.x(), y, b.w(), g.u(24));
            g.pictured(mapSwitch, BridgeIcon.MAP, t("tactical_map"), CYAN,
                    false, () -> switchMap(false), false);
            return;
        }
        g.pictured(cell(b, 0, 2, y, g.u(21)), BridgeIcon.TARGET, t("aim_at_her"), RED, false,
                f.designated == null ? null : () -> show(HoloPage.TARGET), false);
        mapSwitch = cell(b, 1, 2, y, g.u(21));
        g.pictured(mapSwitch, BridgeIcon.SCAN, t("science_map"), VIOLET, false,
                () -> switchMap(true), false);
        g.endRow();
        engageKey(g.side.actionRow(size * (height + 2) + 27 + (roster.size() > size ? 20 : 0), 31));
        enemy(b, y + g.u(63));
    }

    private void switchMap(boolean science) {
        scienceMap = science;
        changed = net.minecraft.Util.getMillis();
    }

    private void mapBand(java.util.Optional<SeatHudModel.Band> reading, double top, int colour) {
        if (reading.isEmpty()) {
            return;
        }
        var band = reading.orElseThrow();
        double left = g.side.x() + g.side.width() - 88 * g.k, width = 40 * g.k;
        g.fill(left, top, width, 2.6 * g.k, 0, .6);
        g.fill(left, top, width * (band.bucket() + 1) / band.count(), 2.6 * g.k, colour, 1);
    }

    Box mapSwitch(boolean science) {
        return page == HoloPage.BATTLESPACE && !full && scienceMap == science ? mapSwitch : null;
    }

    private void scanGrade(OverlayContact ship, double mid) {
        if (f.science.isEmpty()) {
            return;
        }
        for (var report : f.science.orElseThrow().knowledge().contacts()) {
            if (report.token().equals(ship.token())) {
                boolean deep = report.tier() == dev.voidcraft.model.sensor.ScanTier.DEEP;
                g.right(t("grade." + lower(report.tier())), b.right() - g.u(46), mid, g.u(44), deep ? GREEN : DIM);
                return;
            }
        }
    }

    private final double[] loaded = new double[WeaponFamily.values().length];
    private long gunAt, confirmUntil, confirmToken;
    private WeaponFamily gun;

    private boolean armed() {
        return confirmUntil > f.nowMs && f.seatDesignates() && confirmToken == f.designated.token().value();
    }

    private void gunPress(WeaponFamily family, boolean available) {
        TacticalHoloScreen.family(family);
        gun = family;
        if (net.minecraft.client.gui.screens.Screen.hasShiftDown()) {
            confirmUntil = 0;
            overlay = 4;
            return;
        }
        if (!available) {
            confirmUntil = 0;
            return;
        }
        boolean confirmed = armed();
        confirmUntil = 0;
        if (family == WeaponFamily.NULLSTAR) {
            if (confirmed) {
                screen.send(BUTTON_TACTICAL_NULLSTAR_LAUNCH);
            } else {
                confirmUntil = f.nowMs + 3000;
                confirmToken = f.designated.token().value();
            }
        } else if (family == WeaponFamily.FLAK) {
            screen.send(BUTTON_TACTICAL_FLAK_BARRAGE);
        } else {
            family.bank().ifPresent(screen::fireFamily);
        }
    }

    /** Only average reserves when all mounts in the bank totals were transmitted. */
    static double reserve(WeaponsBoard.Card card, List<LauncherReadiness> tubes, List<WeaponMountReadiness> weapons) {
        double sum = 0;
        int rows = 0;
        if (card.family() == WeaponFamily.TUBES) {
            for (var tube : tubes) {
                var magazine = tube.magazine().orElse(null);
                if (magazine != null) {
                    sum += (double) magazine.rounds() / magazine.capacity();
                }
                rows++;
            }
        } else {
            for (var mount : weapons) {
                if (WeaponFamily.of(mount.kind()) == card.family()) {
                    sum += mount.capacitorPermille() * .001;
                    rows++;
                }
            }
        }
        return (rows == card.total() ? sum : card.ready()) / card.total();
    }

    private void guns() {
        int y = heading(t("click_a_gun_to_shoot"), f.designated == null ? t("pick_a_ship")
                : t("aimed_at") + " " + upper(f.designatedLabel()));
        double dt = gunAt == 0 || f.config.motionReduced() ? 10 : (f.nowMs - gunAt) * .001;
        gunAt = f.nowMs;
        int i = 0;
        int count = f.board.cards().size() - (f.board.card(WeaponFamily.POINT_DEFENSE).isPresent() ? 1 : 0);
        int columns = count == 4 ? 2 : Math.max(1, Math.min(3, count));
        boolean target = f.seatDesignates() && !f.foreignTarget && screen.bound();
        g.row(0);
        for (var family : List.of(WeaponFamily.BEAMS, WeaponFamily.PHASERS, WeaponFamily.SPINAL,
                WeaponFamily.TUBES, WeaponFamily.NULLSTAR, WeaponFamily.FLAK)) {
            var card = f.board.card(family).orElse(null);
            if (card == null) {
                continue;
            }
            var at = g.side.tile(i++, columns, 31);
            boolean locking = family == WeaponFamily.TUBES && target
                    && f.lock != dev.voidcraft.model.lock.LockState.LOCKED;
            boolean bearing = family.bank().map(bank -> f.readiness.stream().flatMap(r -> r.banks().stream())
                    .anyMatch(r -> r.bank().family() == bank && r.readyBearing() > 0)).orElse(true);
            boolean available = target && card.ready() > 0 && bearing && !locking
                    && (family != WeaponFamily.FLAK || f.banks.barrage().enabled());
            int tint = BridgeIcon.tint(family);
            g.button(at, tint, gun == family, target);
            BridgeIcon.weapon(family).draw(g, at.x() + 9.5 * g.k, at.y() + 10.5 * g.k, 11 * g.k,
                    card.ready() > 0 ? tint : DIM, 1);
            String name = family == WeaponFamily.NULLSTAR && armed() ? t("tap_again")
                    : family == WeaponFamily.TUBES ? t("torpedo") : upper(Component.translatable(family.nameKey()));
            g.text(name, at.x() + 17 * g.k, at.y() + 8.5 * g.k, at.w() - 18 * g.k, WHITE);
            String state = locking ? t("locking") : card.ready() == 0 ? t("loading")
                    : target && !bearing ? t("cant_reach") : card.ready() + " " + t("of") + " " + card.total();
            g.text(state, at.x() + 17 * g.k, at.y() + 18.5 * g.k, at.w() - 23 * g.k,
                    !locking && card.ready() > 0 && (!target || bearing) ? GREEN : GOLD);
            var report = f.readiness.orElseThrow();
            double value = reserve(card, report.launchers(), report.weapons());
            int index = family.ordinal();
            loaded[index] += (value - loaded[index]) * (1 - Math.exp(-8 * dt));
            double bar = at.w() - 10 * g.k;
            double left = at.x() + 5 * g.k, top = at.y() + 26 * g.k;
            g.fill(left, top, bar, 2.4 * g.k, 0x02070b, .8);
            g.fill(left, top, bar * loaded[index], 2.4 * g.k, tint, 1);
            g.hit(at.bounds(), () -> gunPress(family, available),
                    Component.translatable("voidcraft.tactical.bridge.shift_mounts"));
        }
        int offset = i == 0 ? 16 : (i + columns - 1) / columns * 34;
        y = (int) Math.round(g.side.controls() + offset * g.k);
        if (f.board.card(WeaponFamily.POINT_DEFENSE).isPresent()) {
            pointDefenseRow(y);
            offset += 34;
        }
        g.row(2);
        y = (int) Math.round(g.side.controls() + offset * g.k);
        boolean hasNullstar = f.board.card(WeaponFamily.NULLSTAR).isPresent();
        g.pictured(cell(b, 0, hasNullstar ? 2 : 1, y, g.u(20)), BridgeIcon.FLY, t("chase_her"), CYAN, false,
                f.seatDesignates() ? send(BUTTON_TACTICAL_PURSUE) : null, false);
        if (hasNullstar) {
            g.pictured(cell(b, 1, 2, y, g.u(20)), BridgeIcon.NULLSTAR,
                    screen.nullstarAuto() ? t("nullstar_auto") : t("nullstar_ask"), 0xc79bff, screen.nullstarAuto(),
                    send(BUTTON_TACTICAL_NULLSTAR_AUTO), false);
        }
        g.endRow();
        var fight = g.side.actionRow(offset + 24, 31);
        engageKey(fight);
        double top = fight.y() + 37 * g.k;
        double left = g.side.x() + g.k;
        double width = g.side.width() - 2 * g.k;
        if (top + 47 * g.k <= g.side.panel().y() + g.side.panel().h()) {
            String label = t("your_shield");
            g.text(label, left, top + 3.5 * g.k, width, DIM);
            double start = (length(label) + 3) * g.k;
            g.fill(left + start, top + 3 * g.k, width - start, .6 * g.k, CYAN, .25);
            faces(top + 11 * g.k, false);
        }
    }

    private void pointDefenseRow(int y) {
        g.row(1);
        rule(t("defense_guns"), y + g.u(5));
        g.hit(new Box(b.x(), y, b.w(), g.u(10)), () -> {
            TacticalHoloScreen.family(WeaponFamily.POINT_DEFENSE);
            overlay = 4;
        }, null);
        y += g.u(11);
        int[] modes = {TacticalBankButtons.POINT_DEFENSE_OFF_ALL, TacticalBankButtons.POINT_DEFENSE_AUTO_ALL,
                BUTTON_TACTICAL_POINT_DEFENSE_MANUAL};
        String[] names = {t("off"), t("auto"), t("by_hand")};
        int selectedMode = -1;
        Runnable[] commands = new Runnable[modes.length];
        for (int j = 0; j < 3; j++) {
            int mode = j;
            boolean selected = f.readiness.filter(r -> !r.pointDefense().isEmpty() && r.omittedPointDefense() == 0
                    && r.pointDefense().stream().allMatch(pd -> pd.mode().ordinal() == mode)).isPresent();
            if (selected) {
                selectedMode = j;
            }
            commands[j] = f.banks.pointDefense().enabled() ? send(modes[j]) : null;
        }
        g.selector(new Box(b.x(), y, b.w(), g.u(20)), names, selectedMode, GOLD, false, commands);

    }

    private void rule(String label, int y) {
        rule(b, label, y);
    }

    private void rule(Box panel, String label, int y) {
        g.text(label, panel.x(), y, panel.w(), DIM);
        double start = panel.x() + (length(label) + 4) * g.k;
        if (start < panel.right()) {
            g.fill(start, y - .5 * g.k, panel.right() - start, .6 * g.k, CYAN, .25);
        }
    }

    private void bank(Box r) {
        var chosen = f.board.selected();
        int y = r.y() + g.u(22);
        for (var side : f.board.sides()) {
            var row = side.bank().orElse(null);
            if (row == null || y + g.u(16) > r.bottom() - g.u(24)) {
                continue;
            }
            g.key(new Box(r.x(), y, r.w(), g.u(14)), side.sector().name() + "  " + upper(f.words(row.ready())),
                    CYAN, false,
                    row.fire().enabled() ? send(TacticalBankButtons.bank(row.bank())) : null);
            y += g.u(16);
        }
        for (var mount : f.board.mounts()) {
            var row = mount.row().orElse(null);
            if (row == null || y + g.u(42) > r.bottom() - g.u(20)) {
                continue;
            }
            var id = TacticalBanksControls.mountKey(row);
            g.key(new Box(r.x(), y, r.w(), g.u(14)), "#" + mount.slot() + "  " + upper(f.words(row.status())),
                    GOLD, false, id.isPresent() && row.fire().enabled() ? send(id.getAsInt()) : null);
            y += g.u(16);
        }
        Runnable action = switch (chosen) {
            case TUBES -> f.banks.torpedoSalvo().enabled() ? send(TacticalBankButtons.TORPEDO_SALVO) : null;
            case FLAK -> f.banks.barrage().enabled() ? send(BUTTON_TACTICAL_FLAK_BARRAGE) : null;
            case NULLSTAR -> overlay == 5 ? send(BUTTON_TACTICAL_NULLSTAR_LAUNCH) : () -> overlay = 5;
            case PHASERS -> f.banks.phasers().enabled() ? send(TacticalBankButtons.PHASERS) : null;
            default -> null;
        };
        if (action != null && y + g.u(22) < r.bottom() - g.u(20)) {
            g.fire(new Box(r.x(), y, r.w(), g.u(20)), overlay == 5 ? t("confirm") : t("fire"), action);
        }
    }

    // The transporter packet is seat-scoped and has no ship id. Wait for a new publication on every binding.
    static final class Windows {
        private final int[] seconds = new int[6];
        private long ship, sequence, at;
        private boolean bound;
        private int mask, manual;
        int opened;
        Optional<TransporterShipStatus> status = Optional.empty();

        void read(boolean live, long current, long received, long now, Optional<TransporterShipStatus> report) {
            opened = 0;
            if (!live || !bound || ship != current) {
                bound = live;
                ship = current;
                sequence = received;
                clear();
                return;
            }
            if (sequence == received) {
                if (status.isPresent() && now - at >= 2000) {
                    clear();
                }
                return;
            }
            sequence = received;
            at = now;
            int before = status.isPresent() ? mask : -1;
            clear();
            status = report;
            if (status.isEmpty()) {
                return;
            }
            for (var window : status.get().windows()) {
                if (window.ticksLeft() > 0) {
                    int side = window.region().ordinal();
                    seconds[side] = 1 + (window.ticksLeft() - 1) / 20;
                    mask |= 1 << side;
                    if (!window.forTransport()) {
                        manual |= 1 << side;
                    }
                }
            }
            opened = mask & ~before;
        }

        private void clear() {
            status = Optional.empty();
            mask = manual = 0;
            java.util.Arrays.fill(seconds, 0);
        }

        int seconds(int index) {
            return seconds[index];
        }

        boolean manual(int index) {
            return (manual & (1 << index)) != 0;
        }
    }

    // A transport window suppresses protection, but the face still stores charge.
    private double[] ownCharges() {
        var charge = HoloDefensePage.charges(f);
        if (charge != null && windows.mask != 0) {
            for (var row : f.readout.orElseThrow().tactical().regions()) {
                int n = row.region().ordinal();
                if (windows.seconds(n) > 0 && !row.collapsed()) {
                    charge[n] = row.chargePermille() * .001;
                }
            }
        }
        return charge;
    }

    private boolean boosted(int index) {
        return f.readout.stream().flatMap(r -> r.tactical().regions().stream())
                .anyMatch(row -> row.region().ordinal() == index && row.overchargeTargetPermille() > 1000);
    }

    private void faces(double y, boolean large) {
        int[] order = {0, 4, 2, 1, 5, 3};
        double[] charges = large ? ownCharges() : HoloDefensePage.charges(f);
        double k = g.k;
        double pitch = (g.side.width() + k) / 3;
        for (int i = 0; i < 6; i++) {
            int n = order[i];
            var at = large ? g.side.tile(i, 3, 25) : new KeyRect(g.side.x() + k + i % 3 * pitch,
                    y + i / 3 * 15 * k, pitch - 3 * k, 13 * k);
            double x = at.x(), top = at.y(), right = x + at.w();
            double fraction = charges == null ? 0 : Math.min(1, charges[n]);
            String value = charges == null ? "?" : Long.toString(Math.round(charges[n] * 1000) / 10);
            if (large) {
                int seconds = windows.seconds(n);
                g.button(at, table.shieldTint(), face == n, charges != null);
                g.text(faceName(n), x + 5 * k, top + 7.5 * k, at.w() * .7, face == n ? WHITE : blend(INK, CYAN, .12));
                if (boosted(n)) {
                    BridgeIcon.UP.draw(g, right - 10.5 * k, top + 7.5 * k, 9 * k, GOLD, 1);
                }
                double width = Math.max(1, at.w() - 34 * k);
                g.fill(x + 5 * k, top + 16 * k, width, 4 * k, 0x02070b, .8);
                if (charges != null) {
                    g.fill(x + 5 * k, top + 16 * k, width * fraction, 4 * k,
                            seconds > 0 ? VIOLET : fraction > .6 ? GREEN : fraction > .3 ? GOLD : RED, 1);
                }
                String display = seconds > 0 ? t("window_seconds", seconds) : charges == null ? value : value + "%";
                int colour = seconds > 0 ? VIOLET : charges != null && fraction == 0 ? RED : WHITE;
                g.right(display, right - 3 * k, top + 17.5 * k, 26 * k, colour);
            } else {
                int tint = charges != null && fraction == 0 ? RED : 0x45c8ff;
                g.paint(x, top, at.w(), at.h(), 3, tint, blend(0x0a1a24, tint, .12), 0x060f16, 1, .9, .7);
                g.fill(x + k, top + k, fraction * (at.w() - 2 * k), 11 * k, tint, .30);
                g.print(faceName(n) + " " + value, x + at.w() * .5 + k, top + 6.5 * k, at.w() - 2 * k, 1, WHITE, 1);
            }
            g.hit(at.bounds(), () -> {
                face = n;
                show(HoloPage.DEFENSE);
            }, null);
        }
    }

    private void faceLabels(Box box) {
        double[] charges = ownCharges();
        if (charges == null) {
            return;
        }
        double k = g.k;
        double edge = box.x() + (full ? box.w() : g.tableWidth);
        double bottom = g.h - (g.h / k >= 330 ? 44 : 30) * k;
        double[] point = new double[4];
        for (int i = 0; i < 6; i++) {
            int index = i;
            if (!table.face(i, point)) {
                continue;
            }
            boolean open = windows.seconds(i) > 0;
            String caption = open ? faceName(i) + " " + t("open")
                    : (face == i ? faceName(i) + " " : "") + Math.round(charges[i] * 1000) / 10 + "%";
            double width = (length(caption) + 7) * k;
            double pad = width * .5 + 2 * k;
            double x = Math.max(box.x() + pad, Math.min(edge - pad, point[0]));
            double y = Math.max(56 * k, Math.min(bottom - 10 * k, point[1]));
            int tint = open ? VIOLET : charges[i] <= 0 ? RED : face == i ? WHITE : table.shieldTint();
            double alpha = face == i ? 1 : .9;
            g.paint(x - width * .5, y - 7 * k, width, 14 * k, 3, tint, 0x08161f, 0x040a10,
                    .88 * alpha, alpha, face == i ? 1.2 : .7);
            double opacity = g.p.alpha;
            g.p.alpha *= alpha;
            g.print(caption, x + k, y, width, 1, tint, 1);
            g.p.alpha = opacity;
            g.hit(new KeyRect(x - pad, y - 9 * k, pad * 2, 18 * k).bounds(), () -> face = index, null);
        }
    }

    private void shields() {
        var charges = ownCharges();
        boolean boost = boosted(face);
        var power = ShieldPowerControl.of(f.readout);
        boolean raise = power.offered().orElse(false);
        int down = charges == null ? 0 : (int) java.util.Arrays.stream(charges).filter(c -> c <= 0).count();
        String hint = down == 0 ? t("then_make_it_stronger")
                : down == 1 ? t("side_down", down) : t("sides_down_charging", down);
        if (raise) {
            heading(t("shields_are_down"), t("no_shield_protection"), RED);
        } else {
            heading(t("click_a_side_of_your_ship"), hint);
        }
        g.row(0);
        faces(g.side.controls(), true);
        g.row(1);
        double k = g.k, left = g.side.x(), w = g.side.width(), half = (w - 3 * k) * .5;
        double top = g.side.controls() + 57 * k;
        boolean active = !raise && charges != null;
        int selected = face;
        g.stack(new KeyRect(left, top, half, 27 * k), BridgeIcon.UP, boost ? t("stop_boost") : t("make_stronger"),
                GOLD, boost, active ? () -> {
                    if (!boost) {
                        cues.expectBoost(selected, f.nowMs);
                    }
                    screen.send(BUTTON_TACTICAL_OVERCHARGE_BASE + selected * 2 + (boost ? 0 : 1));
                } : null);
        var status = windows.status;
        boolean open = windows.seconds(face) > 0;
        boolean manual = windows.manual(face);
        int key = manual ? tacticalCloseWindowButton(ShieldRegion.values()[face]) : BUTTON_TACTICAL_WINDOW_BASE + face;
        String label = manual ? t("close_window") : open ? t("in_transport") : t("open_a_window");
        g.stack(new KeyRect(left + half + 3 * k, top, half, 27 * k), BridgeIcon.WINDOW, label, VIOLET, open,
                manual || active && status.isPresent() && !open ? send(key) : null);
        top += 31 * k;
        g.row(2);
        String heading = t("when_friends_ask_to_beam_in");
        g.text(heading, left, top + 3.5 * k, w, DIM);
        double start = (length(heading) + 3) * k;
        g.fill(left + start, top + 3 * k, Math.max(0, w - start), .6 * k, CYAN, .25);
        top += 10 * k;
        boolean auto = status.isPresent() && status.get().autoApprove();
        if (status.filter(value -> !value.requests().isEmpty()).isPresent()) {
            boolean own = status.get().requests().get(0).fromOwnShip();
            g.text(own ? t("our_ship_asks") : t("friend_asks"), left, top + 8.5 * k, w - 90 * k, VIOLET);
            windowReply(left + w - 88 * k, top, 42 * k, t("let_in"), GREEN, BUTTON_TACTICAL_WINDOW_APPROVE);
            windowReply(left + w - 43 * k, top, 43 * k, t("no"), RED, BUTTON_TACTICAL_WINDOW_DENY);
        } else {
            g.selector(new KeyRect(left, top, w, 20 * k), new String[] {t("open_by_itself"), t("ask_me")},
                    status.isEmpty() ? -1 : auto ? 0 : 1, GOLD, false,
                    !auto && status.isPresent() ? send(BUTTON_TACTICAL_WINDOW_AUTO) : null,
                    auto ? send(BUTTON_TACTICAL_WINDOW_AUTO) : null);
        }
        top += 24 * k;
        g.row(3);
        int slot = 0;
        for (var colour : List.of(ShieldColour.BLUE, ShieldColour.GREEN, ShieldColour.VIOLET, ShieldColour.AMBER)) {
            var at = new KeyRect(left + slot++ * 20 * k, top, 17 * k, 22 * k);
            boolean chosen = f.readout.flatMap(r -> r.tactical().colour()).orElse(null) == colour;
            int tint = BridgeTable.shieldTint(colour);
            g.button(at, tint, chosen, true);
            g.paint(at.x() + 4 * k, top + 6 * k, 9 * k, 10 * k, 2, tint, tint, blend(tint, 0, .35), 1, 0, .8);
            g.hit(at.bounds(), send(BUTTON_TACTICAL_SHIELD_COLOUR_BASE + colour.wireId()), null);
        }
        g.pair(new KeyRect(left + 82 * k, top, w - 82 * k, 22 * k), BridgeIcon.SHIELDS,
                raise ? t("raise_shields") : t("lower_shields"), raise ? GREEN : RED, false,
                power.offered().isPresent() ? () -> {
                    cues.expectPower(raise, f.nowMs);
                    screen.send(raise ? BUTTON_TACTICAL_SHIELD_ON : BUTTON_TACTICAL_SHIELD_OFF);
                } : null);
        g.endRow();
        history((int) Math.round(top + 31 * k));
    }

    private void windowReply(double x, double y, double width, String label, int colour, int key) {
        var rect = new KeyRect(x, y, width, 20 * g.k);
        g.button(rect, colour, false, true);
        g.print(label, x + width * .5 + g.k, y + 10 * g.k, width - 3 * g.k, 1, blend(INK, colour, .12), 1);
        g.hit(rect.bounds(), send(key), null);
    }

    private record Entry(long at, String message, int tint) {
    }

    private final java.util.ArrayDeque<Entry> events = new java.util.ArrayDeque<>();
    private long loggedSeat = -1, loggedBank = -1, loggedContact = -1;
    private int loggedHits, loggedBuses;
    private boolean loggedLock;

    private record Banner(String text, int colour, boolean large, long at) {
    }

    private final java.util.Deque<Banner> banners = new java.util.ArrayDeque<>(2);

    private void announce(String text, int colour, boolean large) {
        if (banners.size() == 2) {
            banners.removeLast();
        }
        banners.addFirst(new Banner(text, colour, large, f.nowMs));
        logEvent(text, colour);
    }

    private void drawBanners(Box box) {
        banners.removeIf(item -> f.nowMs - item.at > (item.large ? 2600 : 1700));
        Banner first = banners.peekFirst();
        for (var item : banners) {
            double age = (f.nowMs - item.at) * .001, life = item.large ? 2.6 : 1.7;
            double in = f.config.motionReduced() ? 1 : 1 - Math.pow(1 - Math.min(1, age / .22), 3);
            double fade = Math.min(1, (life - age) / .35);
            int size = item.large && (length(item.text) - 1) * 2 * g.k < box.w() - 16 * g.k ? 2 : 1;
            double h = (size == 2 ? 25 : 14) * g.k, y = box.y() + box.h() * (item.large ? .4 : .66) - h * .5;
            if (item != first && item.large == first.large) {
                y -= h + 3 * g.k;
            }
            double mid = box.x() + box.w() * .5, w = box.w() * in;
            g.pass(BridgePrograms.GLASS);
            double left = mid - w * .5, right = mid + w * .5;
            g.p.shade(left, y, mid, y + h, 0x03080c, 0, .86 * fade, .86 * fade, 0);
            g.p.shade(mid, y, right, y + h, 0x03080c, .86 * fade, 0, 0, .86 * fade);
            g.p.additive();
            for (int edge = 0; edge < 2; edge++) {
                double top = y + edge * (h - g.k);
                g.p.shade(left, top, mid, top + g.k, item.colour, 0, fade, fade, 0);
                g.p.shade(mid, top, right, top + g.k, item.colour, fade, 0, 0, fade);
            }
            double wobble = 0;
            if (!f.config.motionReduced() && !f.config.flashReduced()) {
                if (age < .35) {
                    for (int j = 0; j < 30; j++) {
                        double q = age / .35, x = box.x() + box.w() * q - (30 - j) * g.k;
                        if (x >= box.x()) {
                            g.fill(x, y, g.k, h, blend(item.colour, WHITE, j / 30.), .7 * (1 - q) * j / 30);
                        }
                    }
                }
                wobble = item.large && age < .5 && Math.sin(age * 70) > .3 ? 1.2 * g.k : 0;
            }
            g.p.normal();
            double alpha = g.p.alpha;
            g.p.alpha *= in * fade;
            g.print(item.text, mid + wobble + size * .5 * g.k, y + h * .5, box.w() - (16 - size) * g.k, size,
                    item.large ? blend(item.colour, WHITE, .55) : WHITE, 1);
            g.p.alpha = alpha;
        }
    }

    private void logEvent(String message, int tint) {
        events.addFirst(new Entry(f.nowMs, message, tint));
        while (events.size() > 16) {
            events.removeLast();
        }
    }

    private void recordEvents() {
        long seat = f.ship.orElse(-1L);
        boolean fresh = loggedSeat != seat;
        if (fresh || !screen.bound()) {
            events.clear();
            banners.clear();
            loggedSeat = seat;
            loggedContact = loggedBank = -1;
            loggedLock = false;
            loggedBuses = loggedHits = 0;
        }
        if (!screen.bound() || seat < 0) {
            return;
        }
        long token = f.seatDesignates() ? f.designated.token().value() : -1;
        if (token != loggedContact) {
            events.clear();
            banners.clear();
            loggedContact = token;
            loggedBuses = 0;
            loggedLock = false;
        }
        boolean locked = token > 0 && f.lock == dev.voidcraft.model.lock.LockState.LOCKED;
        if (locked != loggedLock) {
            logEvent(upper(f.lockWord()), locked ? CYAN : GOLD);
        }
        loggedLock = locked;
        int buses = networks(contact(f)).size();
        if (buses > loggedBuses) {
            logEvent(t("found_network"), CYAN);
        }
        loggedBuses = buses;
        for (var result : f.arrivals) {
            if (!fresh && result.contact().filter(c -> c.value() == token).isPresent()) {
                if (result.faceCollapsed() && result.face().isPresent()) {
                    announce(faceName(result.face().get().ordinal()) + " " + t("shield_down"), 0x45c8ff, false);
                } else if (result.blocksDestroyed() > 0 || result.componentsHit() > 0) {
                    logEvent(word("hit_summary", result.componentsHit(), result.blocksDestroyed()).getString(), GOLD);
                }
            }
        }
        FireResultClientState.salvo(seat).ifPresent(result -> {
            int fired = result.total(SalvoCount.FIRED), hits = result.total(SalvoCount.HIT);
            if (loggedBank != result.sequence()) {
                loggedHits = 0;
                if (!fresh && fired > 0) {
                    logEvent(t("bank_fired") + " " + fired, INK);
                }
            }
            if (!fresh && hits > loggedHits) {
                logEvent(t("hits_confirmed") + " " + hits + " / " + fired, GOLD);
            }
            loggedBank = result.sequence();
            loggedHits = hits;
        });
    }

    private void history(int y) {
        history(b, y);
    }

    private void history(Box panel, int y) {
        if (y + g.u(18.5) > panel.bottom()) {
            return;
        }
        rule(panel, t("what_happened"), y);
        if (events.isEmpty()) {
            g.text(t("no_events"), panel.x(), y + g.u(11), panel.w(), DIM);
        }
        int index = 0;
        for (Entry event : events) {
            int line = y + g.u(11 * (index + 1));
            if (line + g.u(5.5) > panel.bottom()) {
                break;
            }
            double age = Math.max(0, f.nowMs - event.at()) * .001;
            double alpha = g.p.alpha;
            g.p.alpha *= Math.max(.45, 1 - index++ * .07);
            g.fill(panel.x(), line - 2.5 * g.k, 1.6 * g.k, 6 * g.k, event.tint(), 1);
            String elapsed = age < 2 ? t("now") : age < 60 ? (int) age + " S" : (int) (age / 60) + " MIN";
            g.right(elapsed, panel.right(), line, g.u(40), DIM);
            if (!f.config.motionReduced()) {
                g.p.alpha *= Math.min(1, age / .15 + .3);
            }
            g.text(event.message(), panel.x() + g.u(5), line, panel.w() - g.u(12 + length(elapsed)),
                    blend(event.tint(), WHITE, age < 2 ? .8 : .45));
            g.p.alpha = alpha;
        }
    }

    private String cameraKey() {
        String direction;
        if (page == HoloPage.VIEW) {
            direction = switch (lens) {
                case 1 -> "hit";
                case 2 -> "back";
                case 3 -> "eyes";
                default -> "her";
            };
        } else {
            direction = switch (eyes[page.ordinal()]) {
                case 1 -> "top";
                case 2 -> "side";
                case 3 -> "back";
                default -> "free";
            };
        }
        return t("c_cam_" + direction);
    }

    private void selectLens(int index) {
        follow = index < 2;
        hitView = index == 1;
        magnification = 1;
        yaw = pitch = 0;
        if (index == 2) {
            HoloExteriorView.reset();
        } else if (index == 3) {
            HoloExteriorView.requestBridge(screen.getMenu()::status);
        }
    }

    void hand() {
        releasePreset();
        // A drag and its release can both arrive between two rendered frames.
        if (f != null && (table == targetTable || table == ownTable)) {
            table.orbit.touch(f.displayMs);
        }
    }

    private void releasePreset() {
        eyes[page.ordinal()] = 0;
        table.fixed = false;
    }

    void cycleCamera() {
        if (page == HoloPage.VIEW) {
            int next = (lens + 1) % 4;
            selectLens(next < 2 && (f.designated == null || !f.designated.positioned()) ? 2 : next);
            return;
        }
        int preset = (eyes[page.ordinal()] + 1) % 4;
        eyes[page.ordinal()] = preset;
        double a = preset == 2 ? Math.PI / 2 : 0;
        double p = preset == 1 ? 1.45 : preset == 2 ? .12 : .34;
        boolean free = preset == 0;
        if (page == HoloPage.BATTLESPACE || page == HoloPage.FLEET) {
            boolean fleet = page == HoloPage.FLEET;
            MapView view = fleet ? fleetView : mapView;
            view.angle = free ? fleet ? .6 : .38 : a;
            view.pitch = free ? fleet ? .78 : .62 : p;
            view.spin = 0;
            view.zoom = 1;
            view.touched = f.nowMs - 3000;
        } else {
            table.orient(f.displayMs, !free);
            if (page == HoloPage.TARGET) {
                screen.targetYaw = free ? 2.35 : a;
                screen.targetPitch = free ? .36 : p;
                screen.targetZoom = 1;
                screen.panX = screen.panY = 0;
            } else {
                screen.defenseYaw = free ? .8 : a - 1.55;
                screen.defensePitch = free ? .35 : p - .05;
                screen.ownZoom = 1;
            }
        }
    }

    private void firingView(Minecraft client, Box box) {
        if (f.designated == null || !f.designated.positioned()) {
            return;
        }
        int w = g.u(140), h = g.u(78.4);
        double slide = 1 - inset;
        int x = box.right() - g.u(25) - w + (int) Math.round(slide * (w + g.u(30)));
        int y = box.y() + g.u(26);
        Box viewport = new Box(x, y, w, h);
        f.lensYaw = TacticalLens.insetYaw(g.time);
        f.lensPitch = TacticalLens.INSET_PITCH;
        var view = HoloExteriorView.prepareTrack(client, f, screen.getMenu()::status, viewport);
        if (view.picture().isEmpty()) {
            return;
        }
        g.p.flushText();
        g.p.clip(box.x(), box.y(), box.w(), box.h());
        g.p.clip(x, y, w, h);
        int slot = volley.active() ? aimedPart : TargetDesk.focused(f, parts);
        boolean aiming = slot >= 0 && slot < parts.size();
        trackedPicture(view, viewport, opticalZoom(view, viewport, true, aiming), aiming);
        g.p.unclip();
        g.pass(BridgePrograms.GLASS);
        int tint = volley.active() ? RED : CYAN;
        double pad = .8 * g.k, l = x - pad, r = x + w + pad, top = y - pad, bottom = y + h + pad;
        g.p.outline(new double[] {l, top, r, top, r, bottom, l, bottom}, 4, tint, .9 * inset, .9 * g.k);
        g.fill(x, y + h - g.u(10), w, g.u(10), 0x02070b, .65 * inset);
        if (f.config.flashReduced() || !volley.active() || Math.sin(g.time * 7) > 0) {
            g.p.ring(x + g.u(6), y + h - g.u(5), .9 * g.k, tint, inset, 1.8 * g.k);
        }
        String label = aiming ? upper(parts.get(slot).name()) : t("camera");
        double before = g.p.alpha;
        g.p.alpha *= inset;
        g.text(label, x + g.u(11), y + h - g.u(5), w - g.u(14), WHITE);
        g.p.alpha = before;
        g.p.unclip();
        if (inset > .95) {
            g.hit(viewport, () -> {
                show(HoloPage.VIEW);
                selectLens(2);
            }, null);
        }
    }

    /** Tac.close uses 48 degrees, Guns.camera uses 52. Both crop the approved optical feed. */
    private double opticalZoom(HoloExteriorView.Shown shown, Box viewport, boolean small, boolean hit) {
        var target = f.designated;
        if (target == null || !target.sized() || shown.pose().isEmpty()) {
            return small ? hit ? 2.34 : 1.46 : Math.max(1, magnification * (hit ? 7 : 1.46));
        }
        var view = shown.pose().orElseThrow();
        double depth = (target.positionX() - view.eyeX()) * view.forwardX()
                + (target.positionY() - view.eyeY()) * view.forwardY()
                + (target.positionZ() - view.eyeZ()) * view.forwardZ();
        // Frame the whole ship at the disclosed midpoint. Only a close-up
        // favours the near edge of the band, which can be zero on small hulls.
        double size = 2 * target.hullRadiusMetres();
        if (small || hit) {
            double span = dev.voidcraft.model.sensor.DisclosureMatrix.SIZE_SCALE_METRES / target.sizeBucketCount();
            size = Math.max(.8 * size, span * target.sizeBucket());
        }
        double distance = small ? Math.max(26, size * (hit ? .72 : 1.15)) * Math.hypot(1, .34)
                : (hit ? Math.max(22, size * .55) : size * .98 + 22)
                        * Math.max(1.12, .85 * viewport.h() / viewport.w() + .40);
        double targetFocal = viewport.h() / (2 * Math.tan(Math.toRadians(small ? 24 : 26)));
        double feedFocal = view.focalPixels() * Math.max(viewport.h(), viewport.w() * 9. / 16) / view.height();
        double factor = (small ? 1 : magnification) * depth / distance * targetFocal / feedFocal;
        return Math.max(1, Math.min(12, factor));
    }

    private void trackedPicture(HoloExteriorView.Shown shown, Box viewport, double power,
            boolean atHit) {
        double[] target = new double[2];
        double x = .5, y = .5;
        double share = atHit ? page == HoloPage.VIEW ? 1 : .55 : 0;
        if (power > 1 && (follow || page == HoloPage.TARGET) && f.designated != null && shown.pose().isPresent()) {
            var view = shown.pose().orElseThrow();
            if (HoloExteriorView.project(view, f.designated.positionX() + offsetX * share,
                    f.designated.positionY() + offsetY * share,
                    f.designated.positionZ() + offsetZ * share, target)) {
                // Projection is in the pane's pixels. The camera texture is always 16:9.
                x = .5 + (target[0] - .5 * view.width()) / (view.height() * 16. / 9);
                y = target[1] / Math.max(1, view.height());
                if (atHit && focus != null && !f.config.motionReduced() && !f.config.flashReduced()
                        && focusUntil - f.nowMs > 730) {
                    y += (BridgeTable.rnd((int) (g.time * 60)) - .5) * .012 / power;
                }
            }
        }
        int w = (int) Math.ceil(Math.max(viewport.w(), viewport.h() * 16.0 / 9) * power);
        int h = (int) Math.ceil(w * 9.0 / 16);
        int left = (int) Math.max(viewport.w() - w, Math.min(0, viewport.w() * .5 - x * w));
        int top = (int) Math.max(viewport.h() - h, Math.min(0, viewport.h() * .5 - y * h));
        double field = page == HoloPage.TARGET ? 48 : follow ? 52 : 60;
        if (!TacticalOptics.draw(g, shown, viewport, field, viewport.x() + left, viewport.y() + top, w, h)) {
            ViewscreenRenderer.drawPicture(g.p.graphics, viewport.x() + left, viewport.y() + top, w, h,
                    shown.picture().orElseThrow());
        }
        if (page == HoloPage.VIEW && shown.pose().isPresent() && f.designated != null
                && f.designated.positioned()) {
            var view = shown.pose().orElseThrow();
            boolean hit = follow && focus != null && aimedPart >= 0 && aimedPart < parts.size();
            if (!follow || hit) {
                double wx = hit ? focus.x() : f.designated.positionX();
                double wy = hit ? focus.y() : f.designated.positionY();
                double wz = hit ? focus.z() : f.designated.positionZ();
                if (HoloExteriorView.project(view, wx, wy, wz, target)) {
                    double px = viewport.x() + left + w * .5 + h * (target[0] - view.width() * .5) / view.height();
                    double py = viewport.y() + top + h * target[1] / view.height();
                    if (viewport.holds(px, py)) {
                        double ahead = (wx - view.eyeX()) * view.forwardX() + (wy - view.eyeY()) * view.forwardY()
                                + (wz - view.eyeZ()) * view.forwardZ();
                        double size = !hit && f.designated.sized()
                                ? f.designated.hullRadiusMetres() * view.focalPixels() * h / view.height() / ahead : 0;
                        lensMark(viewport, px, py, Math.min(viewport.w() * .4, Math.max(g.u(9), size * 1.1)), hit);
                    }
                }
            }
        }
    }

    private void lensMark(Box box, double x, double y, double w, boolean hit) {
        double h = hit ? w : w * .6;
        double length = Math.min(g.u(10), h * .7);
        int tint = hit ? GOLD : f.relationRgb(f.designated.relation().orElse(null));
        g.pass(BridgePrograms.PROJECTION);
        for (int i = 0; i < 4; i++) {
            int p = (i & 1) == 0 ? -1 : 1, q = i < 2 ? -1 : 1;
            g.p.line(x + w * p, y + h * q, x + (w - length) * p, y + h * q, tint, 1, 1.2 * g.k);
            g.p.line(x + w * p, y + h * q, x + w * p, y + (h - length) * q, tint, 1, 1.2 * g.k);
        }
        g.pass(BridgePrograms.GLASS);
        if (hit) {
            String name = upper(parts.get(aimedPart).name());
            int width = g.u(BridgeGlass.length(name) + 8);
            double label = x + g.u(13) + width > box.right() ? x - g.u(13) - width : x + g.u(13);
            g.plate(new Box((int) label, (int) y - g.u(7), width, g.u(14)), GOLD, .12, true);
            g.text(name, label + g.u(4), y, width - g.u(8), WHITE);
        }
    }

    private void camera(Minecraft client, Box box) {
        boolean tracking = follow && f.designated != null && f.designated.positioned();
        f.lensYaw = tracking && yaw == 0 && !f.config.motionReduced() ? Math.sin(g.time * .12) * .5 : yaw;
        f.lensPitch = .30 + pitch;
        var shown = tracking ? HoloExteriorView.prepareTrack(client, f, screen.getMenu()::status, box)
                : HoloExteriorView.prepare(client, f, screen.getMenu()::status);
        g.p.flushText();
        if (shown.source() == HoloExteriorView.Source.EYES) {
            HoloExteriorView.followWithEyes(client, f, HoloExteriorView.followShare(f));
        } else if (shown.picture().isPresent()) {
            // Magnify the approved optical feed in place. No camera can move to the enemy ship.
            g.p.clip(box.x(), box.y(), box.w(), box.h());
            boolean forward = shown.source() == HoloExteriorView.Source.FWD;
            trackedPicture(shown, box, tracking ? opticalZoom(shown, box, false, hitView) : forward ? magnification : 1,
                    tracking && hitView);
            g.p.unclip();
        } else {
            g.pass(BridgePrograms.GLASS);
            g.fill(box.x(), box.y(), box.w(), box.h(), DARK, 1);
            g.text(t("acquiring"), box.x() + 10, box.y() + 25, box.w() - 20, DIM);
        }
        g.pass(BridgePrograms.GLASS);
        int next = tracking ? hitView ? 1 : 0 : HoloExteriorView.wanted() == HoloExteriorView.Source.CHASE ? 2 : 3;
        if (lens != next) {
            cutAt = f.nowMs;
            lens = next;
        }
        double z = (f.nowMs - cutAt) / 350.;
        if (z < 1 && !f.config.flashReduced() && !f.config.motionReduced()) {
            g.p.additive();
            for (int i = 0; i < 14; i++) {
                double y = box.y() + box.h() * BridgeTable.rnd((int) (g.time * 30) + i * 7);
                g.fill(box.x(), y, box.w(), Math.min(box.bottom() - y, g.k * (1 + 3 * BridgeTable.rnd(i))),
                        0xbfefff, .35 * (1 - z));
            }
            g.p.normal();
            g.fill(box.x(), box.y(), box.w(), box.h(), 0x02060a, .6 * (1 - z));
        }
        g.p.shade(box.x(), box.y(), box.right(), box.y() + g.u(26), 0x02070c, .75, .75, 0, 0);
        if (shown.picture().isPresent() || shown.source() == HoloExteriorView.Source.EYES) {
            if (f.config.flashReduced() || Math.sin(g.time * 5) > -.3) {
                g.p.ring(box.x() + g.u(9), box.y() + g.u(9), 1.5 * g.k, RED, 1, 3 * g.k);
            }
            g.text(t("live"), box.x() + g.u(16), box.y() + g.u(9), box.w() / 3, WHITE);
        } else {
            g.text(t("acquiring"), box.x() + g.u(8), box.y() + g.u(9), box.w() / 3, INK);
        }
        for (int corner = 0; corner < 4; corner++) {
            int x = (corner & 1) == 0 ? box.x() + g.u(6) : box.right() - g.u(6);
            int y = (corner & 2) == 0 ? box.y() + g.u(22) : box.bottom() - g.u(8);
            g.p.line(x, y, x + ((corner & 1) == 0 ? 16 : -16) * g.k, y, CYAN, .8, g.k);
            g.p.line(x, y, x, y + ((corner & 2) == 0 ? 16 : -16) * g.k, CYAN, .8, g.k);
        }
        if (f.designated != null) {
            int tint = f.relationRgb(f.designated.relation().orElse(null));
            g.right(upper(f.designatedLabel()) + "  " + range(), box.right() - g.u(6),
                    box.y() + g.u(9), box.w() * .67, tint);
        }
    }

    static boolean cameraFire(boolean holding, AimSpec.Salvo choice, boolean disabled) {
        return holding || choice != null && !TacticalVolley.disableComplete(choice, disabled);
    }

    private void optics() {
        boolean ok = f.designated != null && f.designated.positioned();
        String title = !ok ? "nothing_to_watch" : switch (lens) {
            case 1 -> "watching_hit";
            case 2 -> "watching_behind";
            case 3 -> "watching_bridge";
            default -> "watching_her";
        };
        int y = heading(t(title), t("drag_to_look_around_scroll_to_zoom"));
        String[] labels = {t("her"), t("the_hit"), t("behind_you"), t("your_bridge")};
        g.row(0);
        for (int i = 0; i < 4; i++) {
            var key = g.side.tile(i, 4, 31);
            boolean selected = i == lens;
            int index = i;
            Runnable press = !ok && i < 2 ? null : () -> selectLens(index);
            g.button(key, CYAN, selected, press != null);
            double centre = key.x() + key.w() * .5;
            BridgeIcon.LENS[i].draw(g, centre, key.y() + 8.5 * g.k, 11 * g.k, selected ? WHITE : CYAN, 1);
            int ink = selected ? WHITE : blend(INK, CYAN, .12);
            String[] lines = labels[i].split(" ", 2);
            double max = key.w() - 2 * g.k;
            if (length(labels[i]) * g.k < max || lines.length == 1) {
                g.print(labels[i], centre + g.k, key.y() + 21.5 * g.k, max, 1, ink, 1);
            } else {
                g.print(lines[0], centre + g.k, key.y() + 18 * g.k, max, 1, ink, 1);
                g.print(lines[1], centre + g.k, key.y() + 26 * g.k, max, 1, ink, 1);
            }
            g.hit(key.bounds(), press, null);
        }
        g.endRow();
        y += g.u(35);
        if (ok) {
            var shield = f.target.readings().shield();
            var hull = f.target.readings().hull();
            // A hit identifies its own face. Without one, the facing is immaterial only if all
            // six readings agree. Otherwise retain the reported strength band.
            int near = toward();
            long charge = near >= 0 ? facePercent(near) : currentImpact().flatMap(FireResult::face)
                    .map(side -> facePercent(side.ordinal())).orElseGet(this::commonCharge);
            String strength = charge >= 0 ? charge + "%" : shield.bandIndex().isEmpty() ? shield()
                    : percentBand(shield.bandIndex().getAsInt(), shield.bandCount());
            cameraMeter(cell(b, 0, 2, y, 14), t("her_shield"), strength, 0x45c8ff,
                    charge >= 0 ? charge * .01 : shield.bandCount() == 0 ? 0
                            : (double) shield.litSegments() / shield.bandCount());
            cameraMeter(cell(b, 1, 2, y, 14), t("her_hull"), hull(), hullTint(),
                    hull.index().isEmpty() ? 0 : (double) hull.lit() / hull.count());
            y += g.u(19);
            Box key = new Box(b.x(), y, b.w(), g.u(31));
            boolean stop = volley.active() || engaged();
            if (cameraFire(stop, selection, outOfFight())) {
                g.fire(key, t(stop ? "hold_fire" : "fire"), fire(), stop);
            } else {
                g.pictured(key, BridgeIcon.TARGET, t("pick_what_to_hit"), RED, false,
                        () -> show(HoloPage.TARGET), false);
            }
            y += g.u(35);
        }
        enemy(b, y);
    }

    private long commonCharge() {
        long first = facePercent(0);
        for (int i = 1; i < 6 && first >= 0; i++) {
            if (facePercent(i) != first) {
                return -1;
            }
        }
        return first;
    }

    private void cameraMeter(Box r, String caption, String text, int tint, double value) {
        g.text(caption, r.x(), r.y() + g.u(3.5), r.w() * .57, DIM);
        g.right(text, r.right(), r.y() + g.u(3.5), r.w() * .41, WHITE);
        g.meter(r.x(), r.y() + 10 * g.k, r.w(), 4 * g.k, value, tint);
    }

    private void drawOrder(List<MapPin> pins, long from, long to) {
        MapPin a = null, b = null;
        for (var pin : pins) {
            if (pin.contact().token().value() == from) {
                a = pin;
            }
            if (pin.contact().token().value() == to) {
                b = pin;
            }
        }
        if (a != null && b != null && to > 0) {
            orderLine(a.x(), a.y(), b.x(), b.y(), FLEET_INK[1]);
        }
    }

    private void orderLine(double ax, double ay, double bx, double by, int tint) {
        double seconds = f.config.motionReduced() ? 0 : g.time;
        for (int i = 0; i < 18; i++) {
            double p = i / 18., q = (i + 1) / 18.;
            g.p.line(ax + (bx - ax) * p, ay + (by - ay) * p, ax + (bx - ax) * q, ay + (by - ay) * q,
                    tint, .9 * TacticalPlot.orderLight(i, seconds), 1.15 * g.k);
        }
    }

    private boolean linking;
    private long assign = -1;
    private int linkOffset, rosterOffset;
    private final java.util.Map<Box, Long> fleetSources = new java.util.IdentityHashMap<>();
    private final java.util.Map<Box, OverlayContact> fleetDestinations = new java.util.IdentityHashMap<>();
    private long draggingFrom = -1;
    private double dragX, dragY;

    private void source(Box bounds, long token) {
        if (page == HoloPage.FLEET && !linking && (token == 0 || screen.fleet().leading() && member(token))) {
            fleetSources.put(bounds, token);
        }
    }

    void beginOrder(Box bounds, double x, double y) {
        volley.cancelHandoff();
        draggingFrom = fleetSources.getOrDefault(bounds, -1L);
        dragX = x;
        dragY = y;
    }

    private OverlayContact destination(double x, double y) {
        for (int i = f.keys.size() - 1; i >= 0; i--) {
            var key = f.keys.get(i);
            if (key.box().holds(x, y)) {
                return fleetDestinations.get(key.box());
            }
        }
        return null;
    }

    /** Test seam for a real mouse drag from YOU to a different hostile ship on the table. */
    long dragTest(double[] coordinates) {
        var source = fleetSources.entrySet().stream().filter(e -> e.getValue() == 0)
                .map(java.util.Map.Entry::getKey).filter(box -> box.x() >= b.x()).findFirst();
        if (source.isEmpty()) {
            return -1;
        }
        coordinates[0] = source.get().x() + source.get().w() / 2.;
        coordinates[1] = source.get().y() + source.get().h() / 2.;
        for (var key : f.keys) {
            var target = fleetDestinations.get(key.box());
            if (target == null || target.selected() || target.relation().orElse(null) != IffRelation.HOSTILE
                    || f.designated != null && f.designated.token().equals(target.token())) {
                continue;
            }
            coordinates[2] = key.box().x() + key.box().w() / 2.;
            coordinates[3] = key.box().y() + key.box().h() / 2.;
            if (destination(coordinates[2], coordinates[3]) == target) {
                return target.token().value();
            }
        }
        return -1;
    }

    private void dragOrder() {
        if (draggingFrom < 0 || Math.hypot(f.mouseX - dragX, f.mouseY - dragY) < g.u(4)) {
            return;
        }
        var contact = destination(f.mouseX, f.mouseY);
        boolean valid = contact != null && contact.relation().orElse(null) == IffRelation.HOSTILE;
        int tint = valid ? RED : CYAN;
        orderLine(dragX, dragY, f.mouseX, f.mouseY, tint);
        g.p.ring(f.mouseX, f.mouseY, g.u(8), tint, .85, g.k);
    }

    void dropOrder(double x, double y) {
        long from = draggingFrom;
        draggingFrom = -1;
        if (from < 0 || page != HoloPage.FLEET || linking || overlay != 0 || !screen.bound()
                || Math.hypot(x - dragX, y - dragY) < g.u(4)
                || from > 0 && (!screen.fleet().leading() || !member(from))) {
            return;
        }
        var target = destination(x, y);
        assign = -1;
        if (target != null && target.relation().orElse(null) == IffRelation.HOSTILE) {
            assign = from;
            choose(target);
        }
    }

    private boolean member(long token) {
        return screen.fleet().members().stream().anyMatch(m -> m.contact() == token);
    }

    private String fleetName(long token) {
        for (var contact : f.contacts.contacts()) {
            if (contact.token().value() == token) {
                return TacticalHoloFrame.tokenLabel(contact).getString();
            }
        }
        return "?";
    }

    private static String fleetWord(Action action) {
        return switch (action) {
            case FOCUS -> t("focus_target");
            case FORM -> t("form_up");
            case HOLD -> t("hold");
            case BREAK -> t("break_off");
            case FREE -> t("each_picks");
            case INVITE -> t("link_ships");
            default -> t("awaiting_order");
        };
    }

    private void order(Action action, long who, long target) {
        if (screen.fleetOrder(action, who, target, 0)) {
            logEvent(t("requested") + " " + fleetWord(action), CYAN);
        }
        assign = -1;
    }

    private void reply(boolean accept) {
        var view = screen.fleet();
        if (view.pending() != Action.NONE && screen.fleetOrder(accept ? Action.ACCEPT : Action.DECLINE,
                view.sender(), view.focus(), view.reply())) {
            if (accept && (view.pending() == Action.HOLD || view.pending() == Action.BREAK)) {
                volley.hold();
                if (view.pending() == Action.HOLD && engaged()) {
                    screen.send(TacticalFireControlButtons.HOLD_FIRE);
                }
            }
            overlay = 0;
        }
    }

    private void proposal(Box r, int y) {
        var view = screen.fleet();
        g.text(fleetName(view.sender()) + "  " + fleetWord(view.pending())
                + (view.focus() > 0 ? "  " + fleetName(view.focus()) : ""), r.x(), y + g.u(6), r.w(), GOLD);
        g.key(cell(r, 0, 2, y + g.u(14), g.u(19)), t("approve"), GREEN, false, () -> reply(true));
        g.key(cell(r, 1, 2, y + g.u(14), g.u(19)), t("deny"), RED, false, () -> reply(false));
    }

    private void linkPage(int y) {
        var view = screen.fleet();
        if (view.pending() != Action.NONE) {
            proposal(b, y);
            y += g.u(37);
        }
        if (!view.members().isEmpty()) {
            g.key(cell(b, 0, 1, y, g.u(20)), t("leave_fleet"), RED, false,
                    () -> screen.fleetOrder(Action.LEAVE, 0, 0, 0));
            y += g.u(23);
        }
        var candidates = f.contacts.contacts().stream().filter(c -> c.token().value() > 0
                && (member(c.token().value()) || c.relation().orElse(null) == IffRelation.FRIENDLY)).toList();
        rule(t("friendly_contacts_on_your_sensors"), y + g.u(5));
        y += g.u(12);
        int rows = Math.max(1, (b.bottom() - y - g.u(27)) / g.u(22));
        if (linkOffset >= candidates.size()) {
            linkOffset = 0;
        }
        for (int i = linkOffset; i < Math.min(candidates.size(), linkOffset + rows); i++) {
            long token = candidates.get(i).token().value();
            boolean linked = member(token);
            int tint = linked ? GREEN : CYAN;
            Box row = cell(b, 0, 1, y, g.u(19));
            g.plate(row, tint, .17, true);
            g.text(name(candidates.get(i)), b.x() + g.u(5), y + g.u(10), b.w() * .55, tint);
            int width = g.u(64);
            Runnable action = null;
            if (linked && view.leading()) {
                action = () -> screen.fleetOrder(Action.LEAVE, token, 0, 0);
            } else if (!linked && (view.members().isEmpty() || view.leading())) {
                action = () -> order(Action.INVITE, token, 0);
            }
            g.key(new Box(b.right() - width, y, width, row.h()),
                    t(linked ? view.leading() ? "unlink" : "linked" : "ask_to_link"), tint, linked, action);
            y += g.u(22);
        }
        if (candidates.size() > rows) {
            g.key(cell(b, 0, 1, y, g.u(18)), t("more_ships"), CYAN, false, () -> linkOffset += rows);
        }
    }

    private void fleetRow(int y, long token, long target, Action state) {
        boolean own = token == 0, chosen = assign == token;
        int w = (int) (b.w() * .46);
        Box who = new Box(b.x(), y, w, g.u(18));
        Box to = new Box(b.x() + w + 3, y, b.w() - w - 3, g.u(18));
        g.button(who, own ? GREEN : CYAN, chosen, true);
        sideIcon(own ? 0 : 1, b.x() + g.u(8), y + g.u(9), own ? GREEN : CYAN);
        g.text(own ? t("you") : fleetName(token), b.x() + g.u(15), y + g.u(9), w - g.u(18), INK);
        Runnable pick = own || screen.fleet().leading() ? () -> assign = chosen ? -1 : token : null;
        source(who, token);
        source(to, token);
        g.hit(who, pick, null);
        g.button(to, target > 0 ? RED : CYAN, false, pick != null);
        g.text(target > 0 ? "> " + fleetName(target) : t("no_target"), to.x() + g.u(5), y + g.u(5),
                to.w() - g.u(8), WHITE);
        g.text(own ? t("your_guns") : fleetWord(state), to.x() + g.u(5), y + g.u(13), to.w() - g.u(8), DIM);
        g.hit(to, pick, null);
    }

    private void fleet() {
        var view = screen.fleet();
        int size = view.members().size();
        if (assign > 0 && !member(assign)) {
            assign = -1;
        }
        String hint = assign >= 0 ? t("pick_a_ship") : size == 0 ? t("ask_friendly")
                : view.leading() ? t("you_lead") : t("orders_at_key");
        int y = heading(size == 0 ? t("no_fleet_yet") : t("fleet_of") + " " + (size + 1), hint);
        g.row(0);
        g.pair(g.side.tile(0, 2, 20), BridgeIcon.FIRE, t("fleet_fire"), CYAN, !linking,
                () -> linking = false);
        g.pair(g.side.tile(1, 2, 20), BridgeIcon.CONTACT, t("link_ships"), 0x5cf2c4, linking,
                () -> {
                    linking = true;
                    assign = -1;
                });
        y += g.u(24);
        g.row(1);
        if (linking) {
            linkPage(y);
            return;
        }
        long selected = f.designated == null ? 0 : f.designated.token().value();
        boolean foe = selected > 0 && f.designated.relation().orElse(null) == IffRelation.HOSTILE;
        Runnable focus = view.leading() && foe ? () -> order(Action.FOCUS, 0, selected) : null;
        g.pictured(cell(b, 0, 2, y, g.u(20)), BridgeIcon.TARGET,
                foe ? t("all_on") + " " + fleetName(selected) : t("all_on_target"), RED, false, focus, false);
        g.pictured(cell(b, 1, 2, y, g.u(20)), BridgeIcon.NO, t("each_picks"), CYAN, false,
                view.leading() ? () -> order(Action.FREE, 0, 0) : null, false);
        y += g.u(29);
        g.row(2);
        rule(t("who_fires_on_what"), y);
        y += g.u(7);
        fleetRow(y, 0, selected, Action.NONE);
        y += g.u(20);
        int capacity = Math.max(1, (b.bottom() - y - g.u(64)) / g.u(20));
        boolean pages = size > capacity;
        int rows = pages ? Math.max(1, capacity - 1) : capacity;
        if (!pages || rosterOffset >= size) {
            rosterOffset = 0;
        }
        for (int i = rosterOffset; i < Math.min(size, rosterOffset + rows); i++) {
            var member = view.members().get(i);
            fleetRow(y, member.contact(), member.target(), member.order());
            y += g.u(20);
        }
        if (pages) {
            g.key(new Box(b.x(), y, b.w(), g.u(18)), t("more_ships"), CYAN, false,
                    () -> rosterOffset = rosterOffset + rows >= size ? 0 : rosterOffset + rows);
            y += g.u(20);
        }
        y += g.u(7);
        g.row(3);
        rule(t("fleet_orders"), y);
        y += g.u(7);
        for (int i = 0; i < 5; i++) {
            Box key = i < 3 ? cell(b, i, 3, y, g.u(21)) : cell(b, i - 3, 2, y + g.u(24), g.u(21));
            Action command = switch (i) {
                case 0 -> Action.FORM;
                case 1 -> Action.FOCUS;
                case 3 -> Action.HOLD;
                case 4 -> Action.BREAK;
                default -> Action.NONE;
            };
            Runnable send = !view.leading() || command == Action.NONE ? null
                    : command == Action.FOCUS ? focus : () -> order(command, 0, 0);
            g.key(key, i == 2 ? t("jump_together") : fleetWord(command), CYAN, false, send);
        }
        g.endRow();
        history(y + g.u(51));
    }
}
