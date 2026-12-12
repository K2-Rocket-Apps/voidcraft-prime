package dev.voidcraft.adapter.fabric.client.drone;

import dev.voidcraft.adapter.fabric.bridge.CaptainConsoleMenu;
import dev.voidcraft.adapter.fabric.client.bridge.HoloButton;
import dev.voidcraft.adapter.fabric.client.bridge.ConsoleButton;
import dev.voidcraft.adapter.fabric.drone.DroneConsoleAction;
import dev.voidcraft.adapter.fabric.drone.DroneConsoleSeat;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.drone.DroneClass;
import dev.voidcraft.model.drone.DroneAirframeBounds;
import dev.voidcraft.model.drone.DroneConsoleReport;
import dev.voidcraft.model.drone.DroneConsoleReport.Task;
import dev.voidcraft.model.drone.DroneConsoleReport.Unit;
import dev.voidcraft.model.drone.DroneFabricationRecipe;
import dev.voidcraft.model.drone.DroneServicingCost;
import dev.voidcraft.model.drone.DroneNavigationStatus;
import dev.voidcraft.model.drone.DroneState;
import dev.voidcraft.model.drone.DroneView;
import dev.voidcraft.model.drone.RepairPriorityTier;
import dev.voidcraft.model.repair.RepairMaterial;
import dev.voidcraft.model.space.ModelPoint;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.inventory.AbstractContainerMenu;

/** Damage Control and the Captain read one fleet display. Only the Captain's emergency key is offered on the MSD. */
public final class DroneConsoleScreen extends Screen {
    private static final int WIDTH = 320;
    private static final int HEIGHT = 230;
    private static final int AMBER = 0xFFFFBB78;
    private static final int GREEN = 0xFF8BE4B0;
    private static final int INK = 0xFFE5E2D7;
    private static final int DIM = 0xFFA6B1B9;
    private final Screen parent;
    private final AbstractContainerMenu menu;
    private final DroneConsoleSeat.State seat;
    private final boolean captain;
    private int selectedSlot;
    private long selectedBay;
    private ComponentGrade buildGrade = ComponentGrade.STANDARD;
    private long selectedTask;
    private int materialPage;
    private int page;
    private int left;
    private int top;
    private List<String> controls = List.of();
    private DroneConsoleReport lastReport;
    private int detailTicks;
    private int nextDetailTick;
    private int requestedDetailSlot = -1;
    private long requestedDetailShip;

    public DroneConsoleScreen(Screen parent, AbstractContainerMenu menu, int selectedSlot) {
        super(tr("title"));
        this.parent = parent;
        this.menu = menu;
        this.seat = ((DroneConsoleSeat) menu).drones();
        this.captain = menu instanceof CaptainConsoleMenu;
        this.selectedSlot = selectedSlot;
    }

    @Override
    protected void init() {
        left = (width - WIDTH) / 2;
        top = (height - HEIGHT) / 2;
        key(tr("back"), 268, 5, 45, this::onClose, true);
        var report = displayReport();
        if (report == null) {
            return;
        }
        if (bay(report).isEmpty() && !report.bays().isEmpty()) {
            selectedBay = report.units().stream().map(Unit::drone).filter(d -> d.id().slot() == selectedSlot)
                    .findFirst().map(d -> d.bay().value()).orElseGet(() -> report.bays().get(0).id().value());
            buildGrade = bay(report).orElseThrow().largest();
        }
        selectedSlot = unit(report).map(u -> u.drone().id().slot()).orElse(0);
        if (report.tasks().stream().noneMatch(task -> task.id().value() == selectedTask)) {
            selectedTask = report.tasks().isEmpty() ? 0 : report.tasks().get(0).id().value();
        }
        String[] pages = {"fleet", "work", "stores", "route", "settings"};
        for (int i = 0; i < (captain ? 4 : 5); i++) {
            int target = i;
            key(tr(pages[i]), 8 + i * 61, 24, 58, () -> { page = target; materialPage = 0; rebuildWidgets(); }, true)
                    .selected(page == i);
        }
        var row = unit(report);
        if (bay(report).isPresent()) {
            key(tr("previous"), 229, 47, 38, () -> stepUnit(report, -1), report.bays().size() > 1);
            key(tr("next"), 271, 47, 40, () -> stepUnit(report, 1), report.bays().size() > 1);
        }
        if (page == 0) {
            if (captain) {
                action(tr("emergency"), 8, 173, 116, DroneConsoleAction.EMERGENCY_RECALL, 0, report);
            } else if (row.isPresent() && row.get().drone().state() != DroneState.DESTROYED) {
                DroneView drone = row.get().drone();
                action(tr("launch"), 8, 163, 58, DroneConsoleAction.LAUNCH, 0, report);
                action(tr(drone.state() == DroneState.DISABLED_ADRIFT ? "recover" : "recall"), 70, 163, 58,
                        DroneConsoleAction.RECALL, 0, report);
                action(tr(drone.paused() ? "resume" : "pause"), 132, 163, 58,
                        drone.paused() ? DroneConsoleAction.RESUME : DroneConsoleAction.PAUSE, 0, report);
                action(tr("recall_all"), 194, 163, 85, DroneConsoleAction.RECALL_ALL, 0, report);
                action(tr("service"), 8, 181, 70, DroneConsoleAction.SERVICE, 0, report);
            }
            if (!captain && bay(report).isPresent() && row.map(u -> u.drone().state() == DroneState.DESTROYED)
                    .orElse(true)) {
                var bay = bay(report).orElseThrow();
                boolean building = bay.fabrication().isPresent();
                key(tr("build_class", buildGrade), 8, 163, 140, () -> {
                    buildGrade = ComponentGrade.values()[(buildGrade.ordinal() + 1) % (bay.largest().ordinal() + 1)];
                    rebuildWidgets();
                }, !building && !report.locked());
                action(tr(building ? "cancel" : "fabricate"), 154, 163, 110,
                        building ? DroneConsoleAction.CANCEL : DroneConsoleAction.FABRICATE, selectedBay, report);
            }
        } else if (page == 1 && !report.tasks().isEmpty()) {
            key(tr("previous"), 8, 181, 45, () -> stepTask(report, -1), report.tasks().size() > 1);
            key(tr("next"), 57, 181, 45, () -> stepTask(report, 1), report.tasks().size() > 1);
            if (!captain && row.isPresent()) {
                action(tr("assign"), 112, 181, 90, DroneConsoleAction.ASSIGN, selectedTask, report);
            }
        } else if (page == 2) {
            key(tr("previous"), 8, 181, 45, () -> { materialPage--; rebuildWidgets(); }, materialPage > 0);
            key(tr("next"), 57, 181, 45, () -> { materialPage++; rebuildWidgets(); },
                    (materialPage + 1) * 7 < stockLines(report).size());
        } else if (page == 4 && !captain) {
            var b = report.behavior();
            action(tr("auto", b.auto() ? "ON" : "OFF"), 8, 71, 85, DroneConsoleAction.AUTO, b.auto() ? 0 : 1, report);
            action(tr("policy", b.policy()), 97, 71, 130, DroneConsoleAction.POLICY,
                    (b.policy().ordinal() + 1) % 3, report);
            action(tr("weight", b.launchWeight()), 8, 92, 92, DroneConsoleAction.WEIGHT,
                    b.launchWeight() % 6 + 1, report);
            action(tr("backlog", b.backlog()), 104, 92, 93, DroneConsoleAction.BACKLOG,
                    b.backlog() % 128 + 1, report);
            action(tr("reserve", b.reservePercent()), 201, 92, 109, DroneConsoleAction.RESERVE,
                    b.reservePercent() == 90 ? 10 : Math.min(90, b.reservePercent() + 5), report);
            for (RepairPriorityTier tier : RepairPriorityTier.values()) {
                int i = tier.rank() - 1;
                action(tr("tier." + tier.rank()), 8 + i % 2 * 153, 124 + i / 2 * 18, 149,
                        DroneConsoleAction.PRIORITIES, b.tierMask() ^ tier.bit(), report).selected(b.serves(tier));
            }
        }
    }

    private HoloButton action(Component label, int x, int y, int width, DroneConsoleAction action, long argument,
            DroneConsoleReport report) {
        var key = ConsoleButton.command(label, b -> DroneConsoleClient.order(menu.containerId, report, action,
                action == DroneConsoleAction.FABRICATE ? buildGrade.wireCode() : selectedSlot, argument))
                .bounds(left + x, top + y, width, 15).build().accent(0xD19663);
        key.active = !report.locked() && seat.report.isPresent();
        return addRenderableWidget(key);
    }

    private HoloButton key(Component text, int x, int y, int width, Runnable press, boolean enabled) {
        HoloButton key = HoloButton.holo(text, b -> press.run()).bounds(left + x, top + y, width, 15).build()
                .accent(0xD19663);
        key.active = enabled;
        return addRenderableWidget(key);
    }

    private void stepUnit(DroneConsoleReport r, int step) {
        var bays = r.bays();
        var next = bays.get(Math.floorMod(bays.indexOf(bay(r).orElseThrow()) + step, bays.size()));
        selectedBay = next.id().value();
        buildGrade = next.largest();
        materialPage = 0;
        rebuildWidgets();
    }

    private void stepTask(DroneConsoleReport r, int step) {
        List<Task> tasks = r.tasks();
        int i = tasks.indexOf(task(r).orElseThrow());
        selectedTask = tasks.get(Math.floorMod(i + step, tasks.size())).id().value();
        rebuildWidgets();
    }

    private Optional<Unit> unit(DroneConsoleReport r) {
        return r.units().stream().filter(row -> row.drone().bay().value() == selectedBay).findFirst();
    }

    private Optional<DroneConsoleReport.Bay> bay(DroneConsoleReport r) {
        return r.bays().stream().filter(b -> b.id().value() == selectedBay).findFirst();
    }

    private Optional<Task> task(DroneConsoleReport r) {
        return r.tasks().stream().filter(row -> row.id().value() == selectedTask).findFirst();
    }

    @Override
    public void tick() {
        if (minecraft == null || minecraft.player == null || minecraft.player.containerMenu != menu) {
            if (minecraft != null) {
                minecraft.setScreen(null);
            }
            return;
        }
        detailTicks++;
        // Rebuild only when labels, actions, ordering or available pages change, preserving focus as telemetry moves.
        List<String> next = new ArrayList<>();
        next.add(Boolean.toString(seat.report.isPresent()));
        var r = displayReport();
        if (r != null) {
            next.add(r.behavior().toString());
            next.add(Boolean.toString(r.locked()));
            r.bays().forEach(b -> next.add(b.id() + "/" + b.largest() + "/" + b.fabrication()));
            r.units().forEach(u -> next.add(u.drone().id() + "/" + u.drone().state() + "/" + u.drone().paused()
                    + "/" + (u.maintenanceTotal() > 0)));
            r.tasks().forEach(t -> next.add(Long.toString(t.id().value())));
            if (page == 2) {
                next.add(Integer.toString(stockLines(r).size()));
            }
        }
        if (!next.equals(controls)) {
            controls = next;
            rebuildWidgets();
        }
        updateDetail(r);
    }

    private void updateDetail(DroneConsoleReport report) {
        if (report == null || minecraft == null || minecraft.getConnection() == null) {
            return;
        }
        int wanted = page == 3 && seat.report.isPresent()
                ? unit(report).map(row -> row.drone().id().slot()).orElse(-1) : -1;
        if (wanted == requestedDetailSlot && requestedDetailShip == report.ship().value()
                && (wanted < 0 || detailTicks < nextDetailTick)) {
            return;
        }
        if (wanted >= 0 || requestedDetailSlot >= 0) {
            DroneConsoleClient.detail(menu.containerId, report, wanted);
        }
        requestedDetailSlot = wanted;
        requestedDetailShip = report.ship().value();
        nextDetailTick = detailTicks + 20;
    }

    private void releaseDetail() {
        if (requestedDetailSlot >= 0 && lastReport != null && minecraft != null && minecraft.getConnection() != null) {
            DroneConsoleClient.detail(menu.containerId, lastReport, -1);
        }
        requestedDetailSlot = -1;
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float partial) {
        renderBackground(g);
        g.fill(left, top, left + WIDTH, top + HEIGHT, 0xF7111A21);
        g.fill(left + 1, top + 1, left + WIDTH - 1, top + 21, 0xFF322C29);
        g.renderOutline(left, top, WIDTH, HEIGHT, 0xFFB07C55);
        text(g, title, 9, 9, AMBER);
        var r = displayReport();
        if (r == null) {
            text(g, tr(seat.initialized ? "unavailable" : "connecting"), 9, 57, DIM);
        } else {
            unit(r).ifPresentOrElse(u -> {
                var d = u.drone();
                var line = d.designation() + "   /   " + d.grade() + "   /   BAY " + d.bay().value();
                g.drawString(font, font.plainSubstrByWidth(line, 212), left + 9, top + 51, INK, false);
            }, () -> bay(r).ifPresent(b -> text(g, tr("empty_bay", b.id().value(), b.largest()), 9, 51, AMBER)));
            if (page == 0) {
                fleet(g, r);
            } else if (page == 1) {
                work(g, r);
            } else if (page == 2) {
                text(g, tr("stores_header", r.locker().stream().mapToInt(RepairMaterial::count).sum(),
                        r.lockerCapacity()), 9, 73, AMBER);
                List<Component> lines = stockLines(r);
                materialPage = Math.min(materialPage, Math.max(0, (lines.size() - 1) / 7));
                for (int i = materialPage * 7; i < Math.min(lines.size(), (materialPage + 1) * 7); i++) {
                    text(g, lines.get(i), 9, 88 + (i % 7) * 12, INK);
                }
            } else if (page == 3) {
                unit(r).ifPresent(u -> navigation(g, u));
            } else {
                text(g, tr("priority"), 9, 114, AMBER);
            }
            g.fill(left + 6, top + 201, left + WIDTH - 6, top + 202, 0xFF665549);
            boolean offline = seat.report.isEmpty();
            Component message = offline ? tr("stale") : r.locked()
                    ? tr("fault.drone_fleet_battle_disabled") : feedback();
            var lines = font.split(message, WIDTH - 18);
            for (int i = 0; i < Math.min(2, lines.size()); i++) {
                g.drawString(font, lines.get(i), left + 9, top + 207 + i * 10,
                        r.locked() || offline ? AMBER : INK, false);
            }
        }
        super.render(g, mx, my, partial);
    }

    private DroneConsoleReport displayReport() {
        // The last received values belong only to this open seat. No fresh telemetry arrives while access is absent.
        seat.report.ifPresent(report -> lastReport = report);
        return lastReport;
    }

    private void fleet(GuiGraphics g, DroneConsoleReport r) {
        int ready = 0, away = 0, returning = 0, charging = 0, damaged = 0, disabled = 0, lost = 0;
        for (var unit : r.units()) {
            DroneView d = unit.drone();
            DroneState s = d.state();
            if (s == DroneState.DOCKED_IDLE && !d.paused()) ready++;
            if (s.flying() && !s.homebound()) away++;
            if (s.homebound()) returning++;
            if (s == DroneState.DOCKED_CHARGING) charging++;
            if (d.health() > 0 && d.health() < DroneClass.of(d.grade()).maxHealth()) damaged++;
            if (s == DroneState.DISABLED_ADRIFT) disabled++;
            if (s == DroneState.DESTROYED) lost++;
        }
        text(g, tr("summary", ready, away, returning, charging), 9, 69, INK);
        text(g, tr("casualties", damaged, disabled, lost, r.capacity()), 9, 81, DIM);
        bay(r).filter(b -> unit(r).isEmpty()).ifPresent(b -> {
            text(g, tr("build_info", b.fabrication().orElse(buildGrade),
                    DroneFabricationRecipe.of(b.fabrication().orElse(buildGrade)).ticks() / 20), 9, 100, INK);
            text(g, b.fault().map(f -> tr("fault." + f.name().toLowerCase(Locale.ROOT))).orElseGet(() ->
                    tr("bay_time", b.elapsedTicks() / 20, b.powered() ? tr("power_on") : tr("power_off"))),
                    9, 115, AMBER);
        });
        unit(r).ifPresent(u -> {
            var d = u.drone();
            var spec = DroneClass.of(d.grade());
            text(g, tr("activity", human(d.state()), d.task().map(t -> "#" + t.value()).orElse("—")), 9, 98, GREEN);
            text(g, tr("vitals", d.health(), spec.maxHealth(), d.batteryPercent(), d.held(), spec.holdCapacity()),
                    9, 112, INK);
            text(g, tr("energy", u.returnMarginSeconds(), r.behavior().policy().reservePercent(
                    r.behavior().reservePercent())), 9, 125, DIM);
            Component detail = u.fault().or(d::fault).map(f -> tr("fault." + f.name().toLowerCase(Locale.ROOT)))
                    .orElseGet(() -> navigationPending(u) ? tr("nav." + u.navigation().status().name()
                            .toLowerCase(Locale.ROOT)) : progress(d, u, spec));
            var lines = font.split(detail, WIDTH - 18);
            for (int i = 0; i < Math.min(2, lines.size()); i++) {
                g.drawString(font, lines.get(i), left + 9, top + 138 + i * 10, AMBER, false);
            }
        });
    }

    private static boolean navigationPending(Unit unit) {
        DroneNavigationStatus status = unit.navigation().status();
        return status != DroneNavigationStatus.IDLE && status != DroneNavigationStatus.FLYING
                && status != DroneNavigationStatus.RETURNING;
    }

    private void navigation(GuiGraphics g, Unit unit) {
        var nav = unit.navigation();
        text(g, tr("nav." + nav.status().name().toLowerCase(Locale.ROOT)), 9, 69, AMBER);
        text(g, tr("nav.detail", nav.waitingTicks() / 20, nav.replans(), nav.returnTicks() / 20), 9, 82, DIM);
        routeProjection(g, unit, 9, 106, 145, 64, false);
        routeProjection(g, unit, 165, 106, 145, 64, true);
        text(g, tr("nav.top"), 9, 95, INK);
        text(g, tr("nav.side"), 165, 95, INK);
        text(g, tr("nav.legend"), 9, 177, DIM);
        text(g, tr("nav.samples", nav.route().size(), nav.expandedNodes()), 9, 189, DIM);
    }

    /** Two orthographic projections expose vertical detours and the actual body clearance around the next path. */
    private void routeProjection(GuiGraphics g, Unit unit, int x, int y, int w, int h, boolean side) {
        var nav = unit.navigation();
        var body = DroneAirframeBounds.of(unit.drone().grade(), unit.drone().state() == DroneState.DAMAGED);
        List<ModelPoint> points = new ArrayList<>(nav.route());
        if (points.isEmpty()) {
            points.add(unit.drone().pose());
        }
        nav.obstruction().ifPresent(points::add);
        double minX = points.stream().mapToDouble(ModelPoint::x).min().orElse(0) - body.radius() - 1;
        double maxX = points.stream().mapToDouble(ModelPoint::x).max().orElse(0) + body.radius() + 1;
        double minV = points.stream().mapToDouble(p -> side ? p.y() : p.z()).min().orElse(0)
                - (side ? body.below() : body.radius()) - 1;
        double maxV = points.stream().mapToDouble(p -> side ? p.y() : p.z()).max().orElse(0)
                + (side ? body.above() : body.radius()) + 1;
        double scale = Math.min((w - 6) / (maxX - minX), (h - 6) / (maxV - minV));
        int ox = left + x + 3;
        int oy = top + y + h - 3;
        g.fill(left + x, top + y, left + x + w, top + y + h, 0xFF0A1219);
        for (int i = 1; i < nav.route().size(); i++) {
            ModelPoint a = nav.route().get(i - 1), b = nav.route().get(i);
            double av = side ? a.y() : a.z(), bv = side ? b.y() : b.z();
            int ax = ox + (int) Math.round((a.x() - minX) * scale);
            int bx = ox + (int) Math.round((b.x() - minX) * scale);
            int ay = oy - (int) Math.round((av - minV) * scale);
            int by = oy - (int) Math.round((bv - minV) * scale);
            int horizontal = Math.max(1, (int) Math.ceil(body.radius() * scale));
            int above = Math.max(1, (int) Math.ceil((side ? body.above() : body.radius()) * scale));
            int below = Math.max(1, (int) Math.ceil((side ? body.below() : body.radius()) * scale));
            g.fill(Math.min(ax, bx) - horizontal, Math.min(ay, by) - above,
                    Math.max(ax, bx) + horizontal + 1, Math.max(ay, by) + below + 1, 0x334B8E75);
            routeLine(g, ax, ay, bx, by, GREEN);
        }
        ModelPoint pose = unit.drone().pose();
        int px = ox + (int) Math.round((pose.x() - minX) * scale);
        int py = oy - (int) Math.round(((side ? pose.y() : pose.z()) - minV) * scale);
        g.fill(px - 2, py - 2, px + 3, py + 3, INK);
        if (nav.obstruction().isPresent()) {
            ModelPoint obstacle = nav.obstruction().orElseThrow();
            int bx = ox + (int) Math.round((obstacle.x() - minX) * scale);
            int by = oy - (int) Math.round(((side ? obstacle.y() : obstacle.z()) - minV) * scale);
            routeLine(g, bx - 3, by - 3, bx + 3, by + 3, 0xFFFF7676);
            routeLine(g, bx - 3, by + 3, bx + 3, by - 3, 0xFFFF7676);
        }
        g.renderOutline(left + x, top + y, w, h, 0xFF455B63);
    }

    private static void routeLine(GuiGraphics g, int x, int y, int endX, int endY, int color) {
        int steps = Math.max(Math.abs(endX - x), Math.abs(endY - y));
        for (int i = 0; i <= steps; i++) {
            double f = steps == 0 ? 0 : (double) i / steps;
            int px = x + (int) Math.round((endX - x) * f);
            int py = y + (int) Math.round((endY - y) * f);
            g.fill(px, py, px + 1, py + 1, color);
        }
    }

    private Component progress(DroneView d, Unit u, DroneClass spec) {
        if (u.maintenanceTotal() > 0) {
            return tr("maintenance", u.maintenanceTicks() / 20, u.maintenanceTotal() / 20,
                    u.powered() ? tr("power_on") : tr("power_off"));
        }
        if (d.state() == DroneState.DOCKED_CHARGING) {
            return tr("charging", spec.chargingWatts(), u.powered() ? tr("power_on") : tr("power_off"));
        }
        return tr("elapsed", d.progressTicks() / 20);
    }

    private void work(GuiGraphics g, DroneConsoleReport r) {
        var task = task(r).orElse(null);
        if (task == null) {
            text(g, tr("no_work"), 9, 79, DIM);
            return;
        }
        text(g, tr("order", task.id().value(), human(task.kind()), task.tier().rank()), 9, 72, AMBER);
        text(g, tr("grade", task.grade(), task.assigned() ? tr("assigned") : tr("open")), 9, 85, INK);
        var owner = r.units().stream().filter(u -> u.drone().task().filter(task.id()::equals).isPresent()).findFirst();
        int ticks = owner.filter(u -> u.drone().state() == DroneState.REPAIRING)
                .map(u -> Math.min(task.ticks(), u.drone().progressTicks())).orElse(0);
        text(g, tr("work_progress", ticks, task.ticks(), r.tasks().size(), r.totalTasks()), 9, 97, DIM);
        for (int i = 0; i < task.materials().size(); i++) {
            var m = task.materials().get(i);
            Unit u = owner.orElseGet(() -> unit(r).orElse(null));
            int reserved = owner.filter(o -> o.drone().state() == DroneState.REPAIRING)
                    .map(o -> amount(o.reserved(), m)).orElse(0);
            int available = amount(r.locker(), m) + (u == null ? 0 : amount(u.cargo(), m));
            int physical = amount(r.observedCargo(), m);
            text(g, tr("work_cost", material(m), available, reserved, physical,
                    Math.max(0, m.count() - available - reserved - physical)),
                    9, 117 + i * 13, INK);
        }
    }

    private List<Component> stockLines(DroneConsoleReport r) {
        List<Component> lines = new ArrayList<>();
        Unit u = unit(r).orElse(null);
        var selected = bay(r).orElse(null);
        List<RepairMaterial> bill = List.of();
        if (selected != null && (u == null || u.drone().state() == DroneState.DESTROYED)) {
            bill = DroneFabricationRecipe.of(selected.fabrication().orElse(buildGrade)).materials();
        } else if (u != null) {
            int missing = DroneClass.of(u.drone().grade()).maxHealth() - u.drone().health();
            if (missing > 0) {
                bill = DroneServicingCost.restoring(missing).materials();
            }
        }
        for (var m : bill) {
            int reserved = selected != null && selected.fabrication().isPresent() ? m.count()
                    : u != null && u.drone().state() == DroneState.SERVICING ? amount(u.reserved(), m) : 0;
            lines.add(tr("bill", material(m), m.count(), reserved, Math.max(0, m.count() - reserved
                    - amount(r.locker(), m) - amount(r.observedCargo(), m))));
        }
        if (u != null) {
            u.cargo().forEach(m -> lines.add(tr("cargo_row", material(m), m.count())));
            u.reserved().forEach(m -> lines.add(tr("reserved_row", material(m), m.count())));
        }
        r.locker().forEach(m -> lines.add(tr("locker_row", material(m), m.count())));
        r.observedCargo().forEach(m -> lines.add(tr("cargo_observed", material(m), m.count())));
        if (lines.isEmpty()) {
            lines.add(tr("empty"));
        }
        return lines;
    }

    private static int amount(List<RepairMaterial> stock, RepairMaterial wanted) {
        return stock.stream().filter(m -> m.type().equals(wanted.type())).mapToInt(RepairMaterial::count).sum();
    }

    private static String material(RepairMaterial m) {
        return m.type().path().replace('_', ' ');
    }

    private Component feedback() {
        String key = seat.feedback;
        if (key.isEmpty()) {
            return Component.empty();
        }
        if (key.startsWith("accepted.") || key.startsWith("queued.")) {
            String[] parts = key.split("\\.", 2);
            return tr(parts[0], parts[1].replace('_', ' '));
        }
        if (key.startsWith("station.") && !key.equals("station.no_seat") && !key.equals("station.no_result")) {
            return tr("refused", key.substring(8).replace('_', ' '));
        }
        return tr(key);
    }

    private static String human(Enum<?> value) {
        return value.name().replace('_', ' ');
    }

    private static Component tr(String key, Object... args) {
        return Component.translatable("voidcraft.drones." + key, args);
    }

    private void text(GuiGraphics g, Component value, int x, int y, int colour) {
        g.drawString(font, font.substrByWidth(value, WIDTH - x - 8).getString(), left + x, top + y, colour, false);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void onClose() {
        releaseDetail();
        if (minecraft != null) {
            minecraft.setScreen(parent);
        }
    }

    @Override
    public void removed() {
        releaseDetail();
        super.removed();
    }
}
