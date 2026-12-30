package dev.voidcraft.adapter.fabric.client.bridge;

import static dev.voidcraft.adapter.fabric.bridge.BridgeStationBlockEntity.*;
import static dev.voidcraft.adapter.fabric.client.bridge.BridgeGlass.*;
import static dev.voidcraft.adapter.fabric.client.bridge.TargetDesk.*;

import dev.voidcraft.adapter.fabric.bridge.TacticalAimButtons;
import dev.voidcraft.adapter.fabric.bridge.TacticalBankButtons;
import dev.voidcraft.adapter.fabric.bridge.TacticalFireControlButtons;
import dev.voidcraft.adapter.fabric.client.transporter.TransporterStatusClient;
import dev.voidcraft.adapter.fabric.client.viewscreen.ViewscreenRenderer;
import dev.voidcraft.client.hud.OverlayContact;
import dev.voidcraft.client.hud.OverlayKeys;
import dev.voidcraft.client.tactical.ShieldPowerControl;
import dev.voidcraft.client.tactical.holo.HoloLayout.Box;
import dev.voidcraft.client.tactical.holo.HoloPage;
import dev.voidcraft.client.tactical.holo.WeaponFamily;
import dev.voidcraft.model.sensor.SensorMode;
import dev.voidcraft.model.shield.ShieldColour;
import dev.voidcraft.model.targeting.AimSpec;
import dev.voidcraft.model.targeting.HullArea;
import dev.voidcraft.model.targeting.TargetGroup;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

/** A Tactical instrument bound to one live menu. No station state is simulated here. */
final class BridgeTactical {
    private final TacticalHoloScreen screen;
    private final BridgeTable table = new BridgeTable();
    private BridgeGlass g;
    private TacticalHoloFrame f;
    private Box b;
    private List<Part> parts;
    private AimSpec.Salvo selection;
    private int face, overlay;
    private boolean full, detail = true, info = true, follow = true;
    private long changed;
    private HoloPage page;
    private int compact;
    private double bearing;
    private double magnification = 5;
    private double opticalX, opticalY;

    boolean firing() {
        return volley.active();
    }

    double unit() {
        return g == null ? 1 : g.k;
    }

    Box tableBounds() {
        return full ? new Box(2, g.table.y(), g.w - 4, g.table.h()) : g.table;
    }

    long buildMillis() {
        return table.buildMillis();
    }

    boolean dragCamera(double x, double y) {
        if (page != HoloPage.VIEW || !follow) {
            return false;
        }
        opticalX = Math.max(-.4, Math.min(.4, opticalX + x / (g.w * magnification)));
        opticalY = Math.max(-.4, Math.min(.4, opticalY + y / (g.h * magnification)));
        return true;
    }

    boolean zoomCamera(double delta) {
        if (page != HoloPage.VIEW || !follow) {
            return false;
        }
        magnification = Math.max(1, Math.min(12, magnification * Math.pow(1.15, delta)));
        return true;
    }
    private final TacticalVolley volley = new TacticalVolley();
    private final TacticalCues cues = new TacticalCues();

    BridgeTactical(TacticalHoloScreen host) {
        screen = host;
    }

    private static String t(String key) {
        return Component.translatable("voidcraft.tactical.bridge." + key).getString();
    }

    private static String upper(Component text) {
        return text.getString().toUpperCase(Locale.ROOT);
    }

    private Runnable send(int id) {
        return () -> screen.send(id);
    }

    private Runnable fire() {
        if (page == HoloPage.TARGET && (selection != null || volley.active())) {
            return volley.active() || volley.ready(f) ? () -> volley.toggle(screen, f, parts) : null;
        }
        return f.banks.fireAllBearing().enabled() ? send(TacticalBankButtons.FIRE_ALL_BEARING) : null;
    }

    private void show(HoloPage next) {
        overlay = 0;
        screen.show(next);
    }

    boolean shortcut(int key) {
        if (key == GLFW.GLFW_KEY_ESCAPE && (overlay != 0 || full)) {
            overlay = 0;
            full = false;
            return true;
        }
        if (key == GLFW.GLFW_KEY_SPACE && page == HoloPage.TARGET && f != null) {
            var action = fire();
            if (action != null && overlay == 0 && !(aim(f) instanceof AimSpec.Centre)) {
                action.run();
            }
            return true;
        }
        switch (key) {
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
        f = frame;
        g = new BridgeGlass(f);
        if (page != TacticalHoloScreen.page()) {
            page = TacticalHoloScreen.page();
            changed = f.nowMs;
            overlay = 0;
        }
        g.entering = f.config.motionReduced() ? 1 : (f.nowMs - changed) * .001;
        g.p.alpha = Math.min(1, f.boot * 3.2);
        g.pass(BridgePrograms.GLASS);
        b = g.rail.inset(g.u(4));
        parts = parts(contact(f));
        selection = aim(f) instanceof AimSpec.Salvo s ? s : null;
        if (page != HoloPage.TARGET || overlay != 0 || client.isPaused()) {
            volley.hold();
        } else {
            volley.update(screen, f, parts);
        }
        table.firing = volley.active();
        cues.tick(f, selection, parts);
        Box box = tableBounds();
        table.selectedFace = face;
        if (page == HoloPage.TARGET) {
            for (int i = 0; i < 6; i++) {
                table.charge[i] = facePercent(i) * .01;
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
                            screen.framedToken = token;
                            screen.framedAim = order;
                            screen.focusAt = f.nowMs;
                        }
                        table.ship(screen, false, false, parts);
                    }
                    case BATTLESPACE, FLEET -> plot(box);
                    case WEAPONS, DEFENSE -> table.ship(screen, true, page == HoloPage.DEFENSE, parts);
                    default -> { }
                }
                table.end();
            }
            if (page == HoloPage.TARGET) {
                targetCard(box);
                if (volley.active()) {
                    firingView(client, box);
                }
            } else if (page == HoloPage.WEAPONS || page == HoloPage.DEFENSE) {
                BridgeIcon.SHIP.draw(g, 12, box.y() + 13, g.u(11), GREEN, 1);
                g.text(t("your_ship"), 22, box.y() + 13, box.w() / 2, GREEN);
                shipsKey(box);
                if (page == HoloPage.DEFENSE) {
                    faceLabels(box);
                }
            }
            foot(box);
            if (!full) {
                g.fill(box.right(), 0, g.w - box.right(), g.h, 0x030a11, 1);
                g.panel(g.rail, CYAN);
                switch (page) {
                    case TARGET -> target();
                    case BATTLESPACE -> contacts();
                    case WEAPONS -> guns();
                    case DEFENSE -> shields();
                    case VIEW -> optics();
                    case FLEET -> fleet();
                }
            }
        }
        bars();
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
        g.p.flushText();
        g.p.program(f, null);
    }

    private void bars() {
        int h = g.table.y() - 2;
        int x = (int) (g.w * .434);
        g.fill(0, 0, g.w, h + 3, DARK, 1);
        g.fill(0, h + 1, g.w, .75, CYAN, .66);
        g.print(t("tactical"), 9, h * .55, g.w * .135, 1.47, INK, 0);
        int l = (int) (g.w * .154);
        Box extras = new Box(l, 3, x - l - 6, h - 4);
        g.key(cell(extras, 0, 2, 3, h - 4), t("j_tablet"), CYAN, overlay == 2, () -> shortcut(GLFW.GLFW_KEY_J));
        g.key(cell(extras, 1, 2, 3, h - 4), t("o_orders"), CYAN, overlay == 3, () -> shortcut(GLFW.GLFW_KEY_O));
        Box tabs = new Box(x, 3, g.w - x - 5, h - 4);
        for (HoloPage tab : HoloPage.values()) {
            Box at = cell(tabs, tab.ordinal(), 6, 3, h - 4);
            boolean selected = page == tab;
            g.plate(at, CYAN, selected ? .37 : f.over(at) ? .25 : .105, selected);
            int size = g.u(10);
            int x0 = at.x() + 3, y0 = at.y() + (at.h() - size) / 2;
            g.p.outline(new double[] {x0, y0, x0 + size, y0, x0 + size, y0 + size, x0, y0 + size},
                    4, CYAN, .78, 1);
            g.print(Integer.toString(tab.ordinal() + 1), x0 + size * .5, y0 + size * .5, size - 2, .89, INK, 1);
            int icon = g.u(10);
            BridgeIcon.PAGE[tab.ordinal()].draw(g, x0 + size + icon * .67, at.y() + at.h() * .5, icon,
                    selected ? WHITE : CYAN, selected ? 1 : .85);
            int start = x0 + size + icon + 4;
            g.print(upper(Component.translatable(tab.nameKey())), start + (at.right() - start) * .5,
                    at.y() + at.h() * .5, at.right() - start - 4, 1, selected ? WHITE : INK, 1);
            g.hit(at, () -> show(tab), null);
            if (tab == page) {
                g.fill(at.x() + 6, at.bottom() + 1, at.w() - 12, 1.6, CYAN, 1);
            }
        }
        int y = g.table.bottom() + 3;
        g.fill(0, y - 3, g.w, g.h - y + 3, DARK, 1);
        Box commands = new Box(5, y, g.w - 10, Math.min(g.u(24), g.h - y - 4));
        if (commands.bottom() + g.u(11) < g.h) {
            int baseline = commands.bottom() + g.u(8);
            String action = f.latest.map(result -> word("damage", result.absorbed(), result.componentsHit(),
                    result.blocksDestroyed()).getString()).orElse(upper(f.lockWord()));
            g.text(action, 10, baseline, g.w * .63, INK);
            var charges = HoloDefensePage.charges(f);
            if (charges != null && charges.length > 0) {
                int weakest = 0;
                for (int i = 1; i < charges.length; i++) {
                    if (charges[i] < charges[weakest]) {
                        weakest = i;
                    }
                }
                g.right(t("your_shield") + "  " + faceName(weakest) + "  " + Math.round(charges[weakest] * 100)
                        + "%", g.w - 10, baseline, g.w * .33, charges[weakest] < .25 ? GOLD : CYAN);
            }
        }
        g.panel(commands, CYAN);
        Box row = commands.inset(4);
        String[] labels = {t("t_next_ship"), t("r_let_go"), volley.active() ? t("spc_hold") : t("spc_fire"),
                t("g_torpedo"),
                t("e_fight_all"), t("c_cam"), t("h_help"), full ? t("f_back") : t("f_full_view")};
        Runnable[] actions = {send(BUTTON_TACTICAL_DESIGNATE_NEXT),
                f.seatDesignates() ? send(BUTTON_TACTICAL_RELEASE_TARGET) : null, fire(),
                f.banks.torpedoSalvo().enabled() ? send(TacticalBankButtons.TORPEDO_SALVO) : null,
                send(BUTTON_TACTICAL_ENGAGE_ALL), () -> cycleCamera(), () -> shortcut(GLFW.GLFW_KEY_H),
                () -> shortcut(GLFW.GLFW_KEY_F)};
        int[] colour = {VIOLET, CYAN, RED, GOLD, RED, CYAN, VIOLET, CYAN};
        for (int i = 0; i < labels.length; i++) {
            Box key = cell(row, i, 8, row.y(), row.h());
            g.plate(key, colour[i], g.f.over(key) ? .23 : .09, false);
            int split = labels[i].indexOf(' ');
            int keyWidth = g.u(i == 2 ? 20 : 11);
            if (split > 0) {
                int x0 = key.x() + 4, y0 = key.y() + key.h() / 2;
                g.p.outline(new double[] {x0, y0 - 6, x0 + keyWidth, y0 - 6, x0 + keyWidth, y0 + 6, x0, y0 + 6},
                        4, colour[i], .75, .8);
                g.print(labels[i].substring(0, split), x0 + keyWidth * .5, y0, keyWidth - 2, .93, colour[i], 1);
                g.print(labels[i].substring(split + 1), x0 + keyWidth + 3, y0,
                        key.w() - keyWidth - 10, 1, actions[i] == null ? DIM : INK, 0);
            }
            g.hit(key, actions[i], null);
        }
    }

    private void shipsKey(Box box) {
        Box link = new Box(box.right() - g.u(63), box.y() + 4, g.u(58), g.u(18));
        g.key(link, t("ships"), CYAN, false, () -> show(HoloPage.BATTLESPACE));
        BridgeIcon.MAP.draw(g, link.x() + g.u(9), link.y() + link.h() / 2, g.u(11), CYAN, 1);
    }

    private void foot(Box box) {
        int y = box.bottom() - g.u(22);
        int x = box.x() + (int) (box.w() * .42);
        Box buttons = new Box(x, y, box.right() - x - 5, g.u(18));
        g.key(cell(buttons, 0, 2, y, buttons.h()), t("i_cam"), CYAN, page == HoloPage.VIEW,
                () -> show(HoloPage.VIEW));
        g.key(cell(buttons, 1, 2, y, buttons.h()), t("y_hologram"), CYAN, false, () -> show(HoloPage.TARGET));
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
        } else {
            row(r, 0, t("scan_target"), TacticalFireControlButtons.SCAN_TARGET);
            row(r, 1, t("pursue"), BUTTON_TACTICAL_PURSUE);
            row(r, 2, t("fight_all"), BUTTON_TACTICAL_ENGAGE_ALL);
            row(r, 3, t("aim_at_centre"), TacticalAimButtons.CENTRE);
            row(r, 4, t("science_mark"), TacticalAimButtons.MARK);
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
        g.print(title, b.x(), b.y() + g.u(7), b.w(), 1.52, tint, 0);
        g.text(sub, b.x(), b.y() + g.u(20), b.w(), INK);
        return b.y() + g.u(28);
    }

    private void metric(Box r, int y, String name, String value, int rgb) {
        g.text(name, r.x(), y, r.w() * .48, DIM);
        g.right(value, r.right(), y, r.w() * .5, rgb);
        g.fill(r.x(), y + g.u(6), r.w(), .5, DIM, .3);
    }

    private int count(TargetGroup group, boolean active) {
        int count = 0;
        for (Part part : parts) {
            if (group.covers(part.type()) && (!active || part.hp() > 0)) {
                count++;
            }
        }
        return count;
    }

    private String range() {
        return f.designated == null ? "-" : upper(f.words(f.target.readings().range()));
    }

    private String hull() {
        var reading = f.target.readings().hull().reading();
        return reading instanceof dev.voidcraft.client.tactical.TacticalReading.Known
                ? upper(f.words(reading)) : t("unknown");
    }

    private String shield() {
        var reading = f.target.readings().shield().reading();
        return reading instanceof dev.voidcraft.client.tactical.TacticalReading.Known
                ? upper(f.words(reading)) : t("unknown");
    }

    private void diamond(int x, int y, int rgb) {
        int r = g.u(4);
        g.p.outline(new double[] {x - r, y, x, y - r, x + r, y, x, y + r}, 4, rgb, 1, 1.45);
    }

    private void targetCard(Box box) {
        int x = box.x() + 3, y = box.y() + 2, h = g.u(21);
        int r = box.right() - 3;
        g.key(new Box(x, y, h, h), "<", CYAN, false, () -> {
            var ships = f.contacts.contacts();
            for (int i = 0; i < ships.size(); i++) {
                if (ships.get(i).selected()) {
                    choose(ships.get((i + ships.size() - 1) % ships.size()));
                    return;
                }
            }
            screen.send(BUTTON_TACTICAL_DESIGNATE_NEXT);
        });
        g.key(new Box(r - h, y, h, h), ">", CYAN, false, send(BUTTON_TACTICAL_DESIGNATE_NEXT));
        Box name = new Box(x + h + 4, y, r - x - 2 * h - 8, h);
        g.plate(name, 0x859bb5, .16, false);
        if (f.designated != null) {
            diamond(name.x() + g.u(9), y + h / 2, f.relationRgb(f.designated.relation().orElse(null)));
        }
        g.text(f.designated == null ? t("pick_a_ship") : upper(f.designatedLabel()),
                name.x() + g.u(18), y + h * .5, name.w() * .68, WHITE);
        g.right(range(), name.right() - 5, y + h * .5, name.w() * .3, DIM);
        g.hit(name, () -> show(HoloPage.BATTLESPACE), null);
        if (f.designated == null) {
            return;
        }
        y += h + g.u(10);
        g.text(t("she_can"), x + 1, y, g.u(54), DIM);
        int i = 0;
        for (TargetGroup group : List.of(TargetGroup.PROPULSION, TargetGroup.WEAPONS,
                TargetGroup.SHIELDS, TargetGroup.SENSORS)) {
            boolean known = count(group, false) > 0;
            boolean works = count(group, true) > 0;
            int px = x + g.u(57 + i * 51);
            if (known && works) {
                BridgeIcon.OK.draw(g, px + g.u(4), y, g.u(9), GREEN, 1);
            } else {
                g.text(known ? "x" : "?", px, y, 8, known ? RED : DIM);
            }
            String[] names = {t("move"), t("shoot"), t("shield"), t("see")};
            g.text(names[i], px + g.u(10), y, g.u(37), known ? INK : DIM);
            i++;
        }
        y += g.u(10);
        int width = Math.min((int) (box.w() * .41), g.u(162));
        Box card = new Box(x, y, width - 9, info ? g.u(66) : g.u(15));
        g.panel(card, RED);
        g.text(upper(f.lockWord()), x + 5, y + g.u(8), width - 36,
                f.lock == dev.voidcraft.model.lock.LockState.LOCKED ? GREEN : f.lockRgb());
        g.right(info ? "-" : "+", card.right() - 6, y + g.u(8), 10, RED);
        g.hit(card, () -> info = !info, null);
        if (info) {
            Box inner = card.inset(6);
            metric(inner, y + g.u(22), t("hull"), hull(), GREEN);
            metric(inner, y + g.u(37), t("shield"), shield(), CYAN);
            g.fill(inner.x(), y + g.u(43), inner.w(), g.u(2), DIM, .28);
            g.fill(inner.x(), y + g.u(43), inner.w() * Math.min(1, f.lockProgress), g.u(2), CYAN, .96);
            metric(inner, y + g.u(52), t("scan_age"),
                    contact(f) == null ? "?" : contact(f).ageTicks() / 20 + " S", INK);
        }
        y = card.bottom() + g.u(6);
        Box facts = new Box(x, y, width, detail ? Math.min(g.u(138), box.bottom() - y - 4) : g.u(18));
        g.panel(facts, CYAN);
        g.text(t("tactical"), x + 5, y + g.u(9), width * .42, WHITE);
        g.right(contact(f) == null ? "?" : upper(word("depth." + lower(contact(f).tier()))),
                facts.right() - 15, y + g.u(9), width * .53, GREEN);
        g.right(detail ? "-" : "+", facts.right() - 4, y + g.u(9), 9, CYAN);
        g.hit(facts, () -> detail = !detail, null);
        if (detail) {
            int line = y + g.u(24);
            Box inner = facts.inset(6);
            g.text(t("her_weapons"), x + 6, line, width - 12, CYAN);
            for (TargetGroup group : List.of(TargetGroup.WEAPONS, TargetGroup.DEFENSE, TargetGroup.SHIELDS,
                    TargetGroup.POWER, TargetGroup.PROPULSION)) {
                line += g.u(13);
                if (line > facts.bottom() - 8) {
                    break;
                }
                metric(inner, line, upper(word("group." + lower(group))), count(group, false) == 0
                        ? t("unknown") : count(group, true) + " " + t("working"), SYSTEM[group.ordinal()]);
            }
            if (line + g.u(27) < facts.bottom()) {
                g.text(t("weak_spots"), x + 6, line + g.u(14), width - 12, CYAN);
                var weak = parts.stream().filter(part -> part.hp() >= 0)
                        .min(java.util.Comparator.comparingLong(Part::hp));
                g.text(weak.map(part -> upper(tooltip(part))).orElse(t("scan_her_first")),
                        x + 6, line + g.u(26), width - 12, GOLD);
            }
        }
        int cutX = r - g.u(10);
        g.text(t("cut"), cutX - 9, box.y() + 39, 20, WHITE);
        double top = box.y() + 52, bottom = box.bottom() - 52;
        g.fill(cutX - 1, top, 2, bottom - top, CYAN, .9);
        double cutY = bottom - screen.cut * (bottom - top);
        g.plate(new Box(cutX - 7, (int) cutY - 4, 14, 8), CYAN, .35, true);
        g.fill(cutX - 4, cutY, 8, 1.4, WHITE, 1);
        g.key(new Box(r - g.u(65), box.bottom() - g.u(44), g.u(50), g.u(16)), t("box"), CYAN, screen.boxMode,
                () -> screen.boxMode = !screen.boxMode);
    }

    private void target() {
        boolean live = f.seatDesignates();
        if (!live || f.designated.token().value() != screen.confirmToken) {
            screen.confirmUntil = 0;
        }
        boolean confirm = screen.confirmUntil > f.nowMs;
        String title = !live ? t("pick_a_ship") : parts.isEmpty() ? t("scanning_her")
                : confirm ? t("sure_tap_again") : selection == null ? t("pick_what_to_hit") : t("click_fire");
        String sub = !live ? t("t_next_ship") : parts.isEmpty() ? t("looking_inside_her_hull")
                : confirm ? t("this_wipes_out_the_whole_ship")
                : selection == null ? t("click_a_key_or_click_her") : upper(f.lockWord());
        if (volley.active()) {
            title = f.target.readings().shield().drawsShell() ? t("breaking_her_shield") : t("firing");
            sub = f.feedback == null ? upper(f.lockWord()) : upper(f.lockWord()) + "   " + range();
        }
        int y = heading(title, sub) - g.u(2);
        if (live && parts.isEmpty()) {
            int start = b.right() - g.u(50);
            g.fill(start, b.y() + g.u(5), g.u(50), g.u(4), CYAN, .17);
            g.fill(start, b.y() + g.u(5), g.u(50) * Math.min(1, f.lockProgress), g.u(4), CYAN, 1);
            g.hit(new Box(start, b.y(), g.u(50), g.u(13)), send(TacticalFireControlButtons.SCAN_TARGET), null);
        } else if (live && contact(f) != null && contact(f).tier() != dev.voidcraft.model.sensor.ScanTier.DEEP) {
            g.key(new Box(b.right() - g.u(50), b.y(), g.u(50), g.u(13)), t("scan"), CYAN, false,
                    send(TacticalFireControlButtons.SCAN_TARGET));
        }
        for (int i = 0; i < TABS.length; i++) {
            int index = i;
            g.key(cell(b, i, 5, y, g.u(21)), upper(word(TABS[i])), CYAN, screen.tab == i, () -> {
                screen.tab = index;
                screen.confirmUntil = 0;
                if (live && index == 4) {
                    screen.send(TacticalAimButtons.WHOLE);
                }
            });
        }
        y += g.u(25);
        if (screen.tab == 1) {
            var buses = networks(contact(f));
            for (int i = 0; i < buses.size(); i++) {
                var net = buses.get(i);
                boolean lit = selection != null && selection.networkIndex() == net.index()
                        && selection.networkVersion() == net.version();
                var next = AimSpec.Salvo.network(net.index(), net.version(),
                        selection != null && selection.destroy(), selection != null && selection.spread());
                int colour = BUS[net.index() - 1];
                String name = letter(net.index()) + "  " + Integer.bitCount(net.members()) + " " + t("parts");
                g.key(cell(b, i, buses.size() < 3 ? 1 : 4, y, g.u(22)), name, colour, lit,
                        () -> screen.submitSet(f.designated.token().value(), next.argument()));
            }
            if (buses.isEmpty()) {
                g.text(t("scan_her_first"), b.x(), y + g.u(11), b.w(), GOLD);
            }
            y += g.u(buses.size() > 4 || buses.size() == 2 ? 51 : 29);
        } else if (screen.tab == 2) {
            for (var part : parts) {
                Box pick = cell(b, part.index(), 4, y, g.u(12));
                g.key(pick, upper(shortName(part.type())) + " " + (part.index() + 1), part.colour(),
                        selection != null && selection.matches(part.index(), part.type()),
                        () -> TargetDesk.pick(screen, f, part.index()));
            }
            y += g.u(62);
        } else if (screen.tab == 3) {
            for (var area : HullArea.values()) {
                int slot = area.ordinal() / 2 + (1 - area.ordinal() % 2) * 3;
                var name = Component.translatable("voidcraft.tactical.aim.key.area." + lower(area));
                g.key(cell(b, slot, 3, y, g.u(26)), upper(name), CYAN,
                        aim(f) instanceof AimSpec.Area chosen && chosen.area() == area,
                        live ? send(TacticalAimButtons.area(area)) : null);
            }
            y += g.u(60);
        } else {
            for (var group : TargetGroup.values()) {
                int index = group.ordinal(), n = count(group, false);
                Box tile = cell(b, index, 4, y, g.u(25));
                boolean lit = selection != null && (selection.includes(group) || selection.whole()
                        && (index == 0 || index == 2 || index == 3));
                int colour = SYSTEM[index];
                g.plate(tile, colour, lit ? .35 : f.over(tile) ? .24 : .105, lit);
                int cx = tile.x() + g.u(9), cy = tile.y() + g.u(8);
                BridgeIcon.GROUP[index].draw(g, cx, cy, g.u(11), colour, n > 0 ? 1 : .4);
                if (n > 0) {
                    g.fill(cx + 8, cy - 2, tile.right() - cx - 13, 4, RED, .38);
                    g.fill(cx + 8, cy - 2, (tile.right() - cx - 13) * count(group, true) / (double) n,
                            4, GREEN, 1);
                }
                String label = group == TargetGroup.PROPULSION ? t("engines") : upper(word("group." + lower(group)));
                g.print(label, tile.x() + tile.w() * .5, tile.y() + tile.h() * .76,
                        tile.w() - 4, .96, n > 0 ? INK : DIM, 1);
                g.hit(tile, n > 0 ? send(TacticalAimButtons.GROUP + index) : null,
                        n == 0 ? word("unknown") : word("known", count(group, true), n));
            }
            y += g.u(57);
        }
        if (volley.active()) {
            progress(y);
            y += g.u(24);
            g.fire(new Box(b.x(), y, b.w(), g.u(31)), t("hold_fire"), fire(), true);
            enemy(b, y + g.u(39));
            return;
        }
        boolean order = live && selection != null;
        String[] caption = {t("disable"), t("destroy"), t("focus"), t("spread")};
        int[] actions = {TacticalAimButtons.DISABLE, TacticalAimButtons.DESTROY,
                TacticalAimButtons.FOCUS, TacticalAimButtons.SPREAD};
        for (int i = 0; i < 4; i++) {
            boolean lit = (i < 2 ? order && selection.destroy() : order && selection.spread()) == (i % 2 == 1);
            Runnable change = i == 1 ? () -> {
                if (selection.whole() && !confirm) {
                    screen.confirmToken = f.designated.token().value();
                    screen.confirmUntil = f.nowMs + 3000;
                } else {
                    screen.send(confirm ? TacticalAimButtons.CONFIRM_DESTROY : TacticalAimButtons.DESTROY);
                    screen.confirmUntil = 0;
                }
            } : send(actions[i]);
            Box policy = cell(b, i, 4, y, g.u(20));
            if (order) {
                g.key(policy, caption[i], lit ? GOLD : CYAN, lit, change);
            } else {
                g.plate(policy, lit ? GOLD : CYAN, lit ? .38 : .06, lit);
                g.print(caption[i], policy.x() + policy.w() * .5, policy.y() + policy.h() * .5,
                        policy.w() - 4, .92, lit ? WHITE : DIM, 1);
            }
        }
        y += g.u(24);
        g.fire(new Box(b.x(), y, b.w(), g.u(31)), t("fire"),
                selection == null && aim(f) instanceof AimSpec.Centre ? null : fire());
        y += g.u(39);
        enemy(b, y);
    }

    private void progress(int y) {
        boolean shielded = f.target.readings().shield().drawsShell();
        double value;
        String shown;
        if (shielded) {
            var face = f.latest.filter(result -> result.contact().filter(f.designated.token()::equals).isPresent())
                    .flatMap(result -> result.face());
            long percent = face.map(side -> facePercent(side.ordinal())).orElse(-1L);
            shown = percent < 0 ? shield() : percent + "%";
            value = percent < 0 ? 0 : percent / 100.0;
        } else {
            int total = 0, down = 0;
            for (var part : parts) {
                if (selection != null && selection.matches(part.index(), part.type())) {
                    total++;
                    if (part.hp() == 0) {
                        down++;
                    }
                }
            }
            shown = total == 0 ? "?" : down + " / " + total;
            value = total == 0 ? 0 : down / (double) total;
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

    private long facePercent(int side) {
        var held = contact(f);
        if (held == null) {
            return -1;
        }
        // ShieldTruthContributor emits only raised faces, sorted by region. A partial list carries
        // no face IDs, so only a complete bank can be labelled without guessing which side fell.
        var states = held.entriesOf(dev.voidcraft.model.sensor.KnowledgeField.SHIELD_REGION_CHARGE);
        if (states.size() == 6
                && states.get(side).value() instanceof dev.voidcraft.model.sensor.DisclosedValue.Exact q) {
            return Math.round(q.value() / 10.0);
        }
        return -1;
    }

    private void enemy(Box panel, int y) {
        if (y + g.u(44) > panel.bottom()) {
            return;
        }
        g.text(t("her_shield"), panel.x(), y + 4, panel.w() * .55, DIM);
        g.right(shield(), panel.right(), y + 4, panel.w() * .44, CYAN);
        int[] order = {0, 4, 2, 1, 5, 3};
        for (int i = 0; i < 6; i++) {
            int n = order[i];
            Box place = cell(panel, i, 3, y + g.u(12), g.u(13));
            long percent = facePercent(n);
            String face = percent < 0 ? "?" : Long.toString(percent);
            double fill = Math.max(0, percent / 100.0);
            int tint = percent == 0 ? RED : 0x45c8ff;
            g.plate(place, tint, .12, false);
            g.fill(place.x() + 2, place.y() + 1, Math.min(1, fill) * (place.w() - 4), place.h() - 2, tint, .30);
            g.print(faceName(n) + " " + face, place.x() + place.w() / 2.0, place.y() + place.h() / 2.0,
                    place.w() - 4, .93, INK, 1);
        }
        y += g.u(50);
        if (y + g.u(21) < panel.bottom()) {
            g.text(t("about_her"), panel.x(), y, panel.w(), DIM);
            metric(panel, y + g.u(13), t("hull2"), hull(), GREEN);
        }
        if (y + g.u(35) < panel.bottom()) {
            metric(panel, y + g.u(26), t("parts_found"), String.valueOf(parts.size()), INK);
        }
        if (y + g.u(48) < panel.bottom()) {
            metric(panel, y + g.u(39), t("power_networks"), String.valueOf(networks(contact(f)).size()), INK);
        }
    }

    private String name(OverlayContact ship) {
        return "#" + ship.token().value() + " " + upper(Component.translatable(
                OverlayKeys.relationKey(ship.relation().orElse(null))));
    }

    private void plot(Box box) {
        boolean fleet = page == HoloPage.FLEET;
        double cx = box.w() * .5, cy = box.y() + box.h() * .715;
        double radius = Math.min(box.w() * .40, box.h() * .48) * screen.tank.tankZoomGoal;
        double scale = radius / (fleet ? 500 : 220);
        table.deck(cx, cy, radius, .66);
        g.pass(BridgePrograms.PROJECTION);
        g.text(fleet ? t("fleet_view") : t("who_is_around_you"), 10, box.y() + 12, box.w() * .5, CYAN);
        if (fleet) {
            g.right(f.contacts.contacts().size() + " " + t("ships"), box.right() - 10, box.y() + 12, 100, INK);
            g.p.line(10, box.bottom() - 10, box.w() * .3, box.bottom() - 10, CYAN, .95, 1);
            g.text(Math.round(500 * box.w() * .3 / radius) + " M", box.w() * .31, box.bottom() - 10, 70, INK);
        } else {
            shipsKey(box);
        }
        g.print(t("you"), cx, cy, 40, 1, GREEN, 1);
        bearing = screen.tank.tankYaw;
        List<Box> placed = new java.util.ArrayList<>();
        for (var contact : f.contacts.contacts()) {
            if (!contact.positioned()) {
                continue;
            }
            double dx = (contact.positionX() - f.ownX) * scale, dz = (contact.positionZ() - f.ownZ) * scale;
            double size = Math.max(1, Math.hypot(dx, dz) / radius);
            double x = cx + (dx * Math.cos(bearing) + dz * Math.sin(bearing)) / size;
            double y = cy + (dx * Math.sin(bearing) - dz * Math.cos(bearing)) * .65 / size;
            int colour = f.relationRgb(contact.relation().orElse(null));
            double height = Math.min(box.h() / 3.0, Math.max(18, 38 + (contact.positionY() - f.ownY) * scale));
            g.p.ring(x, y, 4, colour, .8, 1);
            g.p.line(x, y, x, y - height, colour, .66, .9);
            g.p.line(cx, cy + 6, x, y, colour, .42, .6);
            int tag = g.u(68);
            int left = Math.max(box.x() + 3, Math.min(box.right() - tag - 3, (int) x - tag / 2));
            int top = Math.max(box.y() + 22, Math.min(box.bottom() - 58, (int) (y - height - 15)));
            int step = g.u(14);
            for (int attempt = 0; attempt < 16; attempt++) {
                boolean overlaps = false;
                for (Box other : placed) {
                    if (Math.abs(other.x() - left) < tag && Math.abs(other.y() - top) < step) {
                        overlaps = true;
                        break;
                    }
                }
                if (!overlaps) {
                    break;
                }
                top -= step;
                if (top < box.y() + 22) {
                    top = box.bottom() - 58;
                }
            }
            Box label = new Box(left, top, tag, g.u(12));
            placed.add(label);
            g.p.line(left + tag * .5, label.bottom(), x, y - height, colour, .68, 1);
            var hull = dev.voidcraft.adapter.fabric.client.sensor.HullSilhouetteClientState
                    .shown(contact.token(), f.science);
            if (hull.isPresent()) {
                var model = hull.get().silhouette();
                for (int ix = 0; ix < model.sizeX(); ix++) {
                    for (int iz = 0; iz < model.sizeZ(); iz++) {
                        for (int iy = model.sizeY() - 1; iy >= 0; iy--) {
                            if (model.occupied(ix, iy, iz)) {
                                g.fill(x + (iz - model.sizeZ() / 2.0) * .95,
                                        y - height + (ix - model.sizeX() / 2.0) * .68 - iy * .23,
                                        1, .85, colour, .66);
                                break;
                            }
                        }
                    }
                }
            }
            g.plate(label, colour, .18, contact.selected());
            g.print(name(contact), left + tag * .5, label.y() + label.h() * .5, tag - 4, .83, colour, 1);
            if (hull.isEmpty()) {
                g.p.ring(x, y - height, 4, colour, .94, 2);
            }
            g.hit(label, () -> choose(contact), null);
        }
    }

    private void choose(OverlayContact ship) {
        if (ship.selected()) {
            show(HoloPage.TARGET);
        } else if (ship.token().value() > 0) {
            screen.designate(ship.token().value());
        }
    }

    private void contacts() {
        var roster = f.contacts.contacts();
        int y = heading(t("pick_a_ship"), roster.size() + " " + t("ships_on_sensors"));
        int size = Math.min(6, roster.size());
        for (int i = 0; i < size; i++) {
            var ship = roster.get((compact + i) % roster.size());
            Box line = new Box(b.x(), y, b.w(), g.u(16));
            int colour = f.relationRgb(ship.relation().orElse(null));
            g.plate(line, colour, ship.selected() ? .38 : .12, ship.selected());
            diamond(line.x() + g.u(9), y + line.h() / 2, colour);
            g.text(name(ship), line.x() + g.u(18), y + line.h() / 2, b.w() * .57, INK);
            if (ship.positioned()) {
                double d = Math.hypot(ship.positionX() - f.ownX, ship.positionZ() - f.ownZ);
                g.right(Math.round(d) + " M", b.right() - 4, y + line.h() / 2, b.w() * .3, INK);
            }
            g.hit(line, () -> choose(ship), null);
            y += g.u(18);
        }
        g.key(cell(b, 0, 2, y, g.u(20)), t("aim_at_her"), CYAN, false, () -> show(HoloPage.TARGET));
        g.key(cell(b, 1, 2, y, g.u(20)), t("more_ships"), VIOLET, false,
                roster.size() > size ? () -> compact = (compact + size) % roster.size() : null);
        g.fire(new Box(b.x(), y + g.u(24), b.w(), g.u(30)), t("fight_all"), send(BUTTON_TACTICAL_ENGAGE_ALL));
        enemy(b, y + g.u(62));
    }

    private void guns() {
        int y = heading(t("click_a_gun_to_shoot"), f.designated == null ? t("pick_a_ship")
                : t("aimed_at") + " " + upper(f.designatedLabel()));
        int i = 0;
        for (var card : f.board.cards()) {
            var family = card.family();
            Box at = cell(b, i++, 3, y, g.u(29));
            boolean chosen = f.board.selected() == family;
            g.plate(at, BridgeIcon.tint(family), chosen ? .29 : .13, chosen);
            BridgeIcon.weapon(family).draw(g, at.x() + g.u(9), at.y() + g.u(10), g.u(11),
                    BridgeIcon.tint(family), 1);
            g.print(upper(Component.translatable(family.nameKey())), at.x() + at.w() * .57,
                    at.y() + g.u(8), at.w() - g.u(18), .98, INK, 1);
            g.print(card.ready() + " / " + card.total(), at.x() + at.w() * .5, at.y() + g.u(18),
                    at.w() - 5, .91, card.ready() > 0 ? GREEN : DIM, 1);
            g.fill(at.x() + 4, at.bottom() - 3, at.w() - 8, 1, BridgeIcon.tint(family), 1);
            g.hit(at, () -> {
                TacticalHoloScreen.family(family);
                overlay = 4;
            }, null);
        }
        y += Math.max(2, (i + 2) / 3) * (g.u(29) + 3);
        g.text(t("defense_guns"), b.x(), y + g.u(5), b.w(), DIM);
        y += g.u(11);
        int[] modes = {TacticalBankButtons.POINT_DEFENSE_OFF_ALL, TacticalBankButtons.POINT_DEFENSE_AUTO_ALL,
                BUTTON_TACTICAL_POINT_DEFENSE_MANUAL};
        String[] names = {t("off"), t("auto"), t("by_hand")};
        for (int j = 0; j < 3; j++) {
            g.key(cell(b, j, 3, y, g.u(16)), names[j], GOLD, false,
                    f.banks.pointDefense().enabled() ? send(modes[j]) : null);
        }
        y += g.u(20);
        g.key(cell(b, 0, 2, y, g.u(17)), t("chase_her"), CYAN, false,
                f.seatDesignates() ? send(BUTTON_TACTICAL_PURSUE) : null);
        g.key(cell(b, 1, 2, y, g.u(17)), screen.nullstarAuto() ? t("nullstar_auto") : t("nullstar_ask"),
                VIOLET, screen.nullstarAuto(), f.board.card(WeaponFamily.NULLSTAR).isPresent()
                        ? send(BUTTON_TACTICAL_NULLSTAR_AUTO) : null);
        y += g.u(21);
        g.fire(new Box(b.x(), y, b.w(), g.u(30)), t("fight_all"), send(BUTTON_TACTICAL_ENGAGE_ALL));
        y += g.u(39);
        g.text(t("your_shield"), b.x(), y, b.w(), DIM);
        faces(y + g.u(6), g.u(13), false);
        y += g.u(47);
        if (y + g.u(20) < b.bottom()) {
            g.text(t("fire_control"), b.x(), y, b.w(), DIM);
            int slot = 0;
            for (SensorMode mode : List.of(SensorMode.PASSIVE, SensorMode.ACTIVE, SensorMode.FOCUSED)) {
                g.key(cell(b, slot++, 3, y + g.u(7), g.u(15)), mode.name(), CYAN, false,
                        send(TacticalFireControlButtons.keyOf(mode)));
            }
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

    private void faces(int y, int h, boolean large) {
        int[] order = {0, 4, 2, 1, 5, 3};
        double[] charges = HoloDefensePage.charges(f);
        for (int i = 0; i < 6; i++) {
            int n = order[i];
            Box at = cell(b, i, 3, y, h);
            g.plate(at, CYAN, .14, large && face == n);
            String value = charges == null ? "?" : Math.round(100 * charges[n]) + "%";
            g.text(faceName(n), at.x() + 4, at.y() + (large ? 7 : h / 2), at.w() * .55, INK);
            g.right(value, at.right() - 3, at.bottom() - h * (large ? .3 : .5), at.w() * .43, WHITE);
            if (large && charges != null) {
                g.fill(at.x() + 4, at.bottom() - 9, (at.w() * .48) * Math.min(1, charges[n]), 3, GREEN, 1);
            }
            g.hit(at, () -> {
                face = n;
                show(HoloPage.DEFENSE);
            }, null);
        }
    }

    private void faceLabels(Box box) {
        double[] charges = HoloDefensePage.charges(f);
        if (charges == null) {
            return;
        }
        for (int i = 0; i < 6; i++) {
            int index = i;
            double angle = i * Math.PI / 3 - screen.defenseYaw;
            int x = (int) (box.w() * (.5 + .365 * Math.cos(angle)));
            int y = (int) (box.y() + box.h() * (.5 + .325 * Math.sin(angle)));
            g.key(new Box(x - 29, y - 7, 58, 14), (face == i ? faceName(i) + " " : "")
                    + Math.round(charges[i] * 100) + "%", face == i ? WHITE : CYAN, face == i, () -> face = index);
        }
    }

    private void shields() {
        int y = heading(t("click_a_side_of_your_ship"), t("then_make_it_stronger"));
        faces(y, g.u(22), true);
        y += g.u(50);
        var charges = HoloDefensePage.charges(f);
        boolean boost = charges != null && charges[face] > 1;
        g.key(cell(b, 0, 2, y, g.u(25)), boost ? t("normal_power") : t("make_stronger"), GOLD, boost,
                charges == null ? null : send(BUTTON_TACTICAL_OVERCHARGE_BASE + face * 2 + (boost ? 0 : 1)));
        g.key(cell(b, 1, 2, y, g.u(25)), t("open_a_window"), VIOLET, false,
                charges == null ? null : send(BUTTON_TACTICAL_WINDOW_BASE + face));
        y += g.u(32);
        g.text(t("when_friends_ask_to_beam_in"), b.x(), y, b.w(), DIM);
        y += g.u(7);
        var status = TransporterStatusClient.status();
        boolean auto = status.isPresent() && status.get().autoApprove();
        g.key(cell(b, 0, 2, y, g.u(17)), t("open_by_itself"), GOLD, auto,
                !auto && status.isPresent() ? send(BUTTON_TACTICAL_WINDOW_AUTO) : null);
        g.key(cell(b, 1, 2, y, g.u(17)), t("ask_me"), GOLD, !auto,
                auto ? send(BUTTON_TACTICAL_WINDOW_AUTO) : null);
        y += g.u(22);
        int[] colours = {0x418cf9, GREEN, GOLD, VIOLET};
        for (var colour : ShieldColour.values()) {
            Box at = new Box(b.x() + colour.wireId() * g.u(20), y, g.u(17), g.u(18));
            g.plate(at, colours[colour.wireId()], .66,
                    f.readout.flatMap(r -> r.tactical().colour()).orElse(null) == colour);
            g.hit(at, send(BUTTON_TACTICAL_SHIELD_COLOUR_BASE + colour.wireId()), null);
        }
        var power = ShieldPowerControl.of(f.readout);
        boolean raise = power.offered().orElse(false);
        g.key(new Box(b.x() + g.u(82), y, b.w() - g.u(82), g.u(18)), raise ? t("raise_shields") : t("lower_shields"),
                RED, false, power.offered().isPresent() ? send(raise ? BUTTON_TACTICAL_SHIELD_ON
                        : BUTTON_TACTICAL_SHIELD_OFF) : null);
        y += g.u(23);
        g.key(cell(b, 0, 2, y, g.u(14)), t("approve"), GREEN, false, send(BUTTON_TACTICAL_WINDOW_APPROVE));
        g.key(cell(b, 1, 2, y, g.u(14)), t("deny"), RED, false, send(BUTTON_TACTICAL_WINDOW_DENY));
        history(y + g.u(23));
    }

    private void history(int y) {
        g.text(t("what_happened"), b.x(), y, b.w(), DIM);
        g.text(f.latest.map(result -> word("damage", result.absorbed(), result.componentsHit(),
                result.blocksDestroyed()).getString()).orElse(upper(f.lockWord())),
                b.x(), y + g.u(13), b.w(), INK);
    }

    void cycleCamera() {
        if (page == HoloPage.VIEW) {
            follow = false;
            HoloExteriorView.next(screen.getMenu()::status);
        } else {
            show(HoloPage.VIEW);
        }
    }

    private void firingView(Minecraft client, Box box) {
        if (f.designated == null || !f.designated.positioned()) {
            return;
        }
        int w = g.u(140), h = g.u(78.4);
        double slide = f.config.motionReduced() ? 0 : Math.exp(-9 * (f.nowMs - volley.started()) * .001);
        int x = box.right() - g.u(25) - w + (int) Math.round(slide * (w + g.u(30)));
        int y = box.y() + g.u(26);
        Box viewport = new Box(x, y, w, h);
        var view = HoloExteriorView.prepareTrack(client, f, screen.getMenu()::status, viewport);
        if (view.picture().isEmpty()) {
            return;
        }
        g.p.flushText();
        g.p.clip(box.x(), box.y(), box.w(), box.h());
        ViewscreenRenderer.drawPicture(g.p.graphics, x, y, w, h, view.picture().orElseThrow());
        g.pass(BridgePrograms.GLASS);
        g.p.outline(new double[] {x, y, x + w, y, x + w, y + h, x, y + h}, 4, RED, .9, g.k);
        g.fill(x, y + h - g.u(10), w, g.u(10), 0x02070b, .65);
        if (f.config.flashReduced() || Math.sin(g.time * 7) > 0) {
            g.fill(x + g.u(4), y + h - g.u(7), g.u(4), g.u(4), RED, 1);
        }
        g.text(t("camera"), x + g.u(11), y + h - g.u(5), w - g.u(14), WHITE);
        g.p.unclip();
        g.hit(viewport, () -> show(HoloPage.VIEW), null);
    }

    private void camera(Minecraft client, Box box) {
        boolean tracking = follow && f.designated != null && f.designated.positioned();
        var shown = tracking ? HoloExteriorView.prepareTrack(client, f, screen.getMenu()::status, box)
                : HoloExteriorView.prepare(client, f, screen.getMenu()::status);
        g.p.flushText();
        if (shown.source() == HoloExteriorView.Source.EYES) {
            HoloExteriorView.followWithEyes(client, f, HoloExteriorView.followShare(f));
        } else if (shown.picture().isPresent()) {
            // Magnify the approved optical feed in place. No camera can move to the enemy ship.
            double power = tracking ? magnification : 1;
            int w = (int) Math.ceil(Math.max(box.w(), box.h() * 16.0 / 9) * power);
            int h = (int) Math.ceil(w * 9.0 / 16);
            int left = (int) ((box.w() - w) * (.5 - (tracking ? opticalX : 0)));
            int top = (int) ((box.h() - h) * (.5 - (tracking ? opticalY : 0)));
            g.p.clip(box.x(), box.y(), box.w(), box.h());
            ViewscreenRenderer.drawPicture(g.p.graphics, box.x() + left, box.y() + top, w, h, shown.picture().get());
            g.p.unclip();
        } else {
            g.pass(BridgePrograms.GLASS);
            g.fill(box.x(), box.y(), box.w(), box.h(), DARK, 1);
            g.text(t("acquiring"), box.x() + 10, box.y() + 25, box.w() - 20, DIM);
        }
        g.pass(BridgePrograms.GLASS);
        g.fill(box.x(), box.y(), box.w(), g.u(18), DARK, .83);
        g.text(tracking && shown.picture().isPresent() ? t("her") : shown.source().name(),
                10, box.y() + 10, box.w() / 3, INK);
        for (int corner = 0; corner < 4; corner++) {
            int x = (corner & 1) == 0 ? box.x() + 5 : box.right() - 5;
            int y = (corner & 2) == 0 ? box.y() + 20 : box.bottom() - 8;
            g.p.line(x, y, x + ((corner & 1) == 0 ? 18 : -18), y, CYAN, .85, 1);
            g.p.line(x, y, x, y + ((corner & 2) == 0 ? 18 : -18), CYAN, .85, 1);
        }
        if (f.designated != null) {
            g.right(upper(f.designatedLabel()) + " " + range(), box.right() - 6, box.y() + 10, box.w() * .67, RED);
        }
    }

    private void optics() {
        int y = heading(t("watching_her"), t("drag_to_look_around_scroll_to_zoom"));
        String[] labels = {t("her"), t("chase"), t("next_cam"), t("your_bridge")};
        Runnable[] ops = {() -> {
            follow = true;
            opticalX = opticalY = 0;
        }, () -> {
            follow = false;
            HoloExteriorView.reset();
        }, this::cycleCamera, () -> {
            follow = false;
            HoloExteriorView.requestEyes(screen.getMenu()::status);
        }};
        for (int i = 0; i < 4; i++) {
            Box lens = cell(b, i, 4, y, g.u(30));
            g.plate(lens, CYAN, i == 0 && follow ? .26 : .09, i == 0 && follow);
            int centre = lens.x() + lens.w() / 2;
            BridgeIcon.LENS[i].draw(g, centre, y + g.u(9), g.u(11), CYAN, 1);
            g.print(labels[i], centre, y + g.u(22), lens.w() - 6, .96, INK, 1);
            g.hit(lens, ops[i], null);
        }
        y += g.u(38);
        metric(cell(b, 0, 2, y, 12), y, t("her_shield"), shield(), CYAN);
        metric(cell(b, 1, 2, y, 12), y, t("her_hull"), hull(), GREEN);
        g.key(new Box(b.x(), y + g.u(13), b.w(), g.u(23)), t("pick_what_to_hit"), CYAN, false,
                () -> show(HoloPage.TARGET));
        enemy(b, y + g.u(45));
    }

    private void fleet() {
        int y = heading(t("no_fleet_yet"), t("friendly_contacts_on_your_sensors"));
        g.key(cell(b, 0, 2, y, g.u(20)), t("fleet_fire"), CYAN, true, () -> show(HoloPage.WEAPONS));
        g.key(cell(b, 1, 2, y, g.u(20)), t("link_ships"), GREEN, false, null);
        y += g.u(26);
        g.key(cell(b, 0, 2, y, g.u(17)), t("all_on_target"), RED, false, null);
        g.key(cell(b, 1, 2, y, g.u(17)), t("each_picks"), CYAN, false, null);
        y += g.u(25);
        g.text(t("who_fires_on_what"), b.x(), y, b.w(), DIM);
        metric(b, y + g.u(14), t("you"), f.designated == null ? "-" : upper(f.designatedLabel()), INK);
        y += g.u(32);
        g.text(t("fleet_orders"), b.x(), y, b.w(), DIM);
        String[] orders = {t("form_up"), t("focus_target"), t("jump_together"), t("hold"), t("break_off")};
        for (int i = 0; i < orders.length; i++) {
            g.key(cell(b, i, 3, y + g.u(8), g.u(18)), orders[i], CYAN, false, null);
        }
        history(y + g.u(60));
    }
}
