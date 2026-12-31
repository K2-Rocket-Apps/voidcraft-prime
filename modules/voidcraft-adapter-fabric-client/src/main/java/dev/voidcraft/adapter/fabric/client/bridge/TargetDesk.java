package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.adapter.fabric.bridge.BridgeStationBlockEntity;
import dev.voidcraft.adapter.fabric.bridge.TacticalAimButtons;
import dev.voidcraft.adapter.fabric.bridge.TacticalBankButtons;
import dev.voidcraft.adapter.fabric.bridge.TacticalFireControlButtons;
import dev.voidcraft.adapter.fabric.client.tactical.FireResultClientState;
import dev.voidcraft.client.tactical.holo.HoloCam;
import dev.voidcraft.client.tactical.holo.HoloLayout.Box;
import dev.voidcraft.client.tactical.holo.TargetFrame;
import dev.voidcraft.adapter.fabric.client.sensor.TacticalMapClient;
import dev.voidcraft.contract.sensor.ContactProjection;
import dev.voidcraft.contract.sensor.HullSilhouetteProjection;
import dev.voidcraft.model.firecontrol.SalvoCount;
import dev.voidcraft.model.sensor.DisclosedValue;
import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.sensor.PowerNetworkReading;
import dev.voidcraft.model.sensor.SubsystemClass;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.targeting.AimSpec;
import dev.voidcraft.model.targeting.HullArea;
import dev.voidcraft.model.targeting.TargetGroup;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

/** The targeting table only reads the seated observer's projection. Every action goes through the menu. */
final class TargetDesk {
    static final String[] TABS = {"system", "power", "block", "area", "ship"};
    private static final int[] COLOURS = {
        0xff7663, 0x5ddcff, 0xffb961, 0xffdf68, 0x85ffae, 0xbe95ff, 0xf58eb0, 0x84e7cf
    };

    private TargetDesk() {
    }

    static Component word(String key, Object... args) {
        return Component.translatable("voidcraft.tactical.desk." + key, args);
    }

    static String lower(Enum<?> value) {
        return value.name().toLowerCase(Locale.ROOT);
    }

    private static Box cell(Box box, int index, int columns, int y, int height) {
        int w = (box.w() + 3) / columns;
        return new Box(box.x() + index % columns * w, y + index / columns * (height + 3), w - 3, height);
    }

    static ContactProjection contact(TacticalHoloFrame f) {
        if (!f.seatDesignates() || f.science.isEmpty()) {
            return null;
        }
        for (ContactProjection contact : f.science.get().knowledge().contacts()) {
            if (contact.token().equals(f.designated.token())) {
                return contact;
            }
        }
        return null;
    }

    static AimSpec aim(TacticalHoloFrame f) {
        return f.science.flatMap(report -> report.solution()
                .map(solution -> TacticalMapClient.expand(report, solution.aim()))).orElse(AimSpec.centre());
    }

    static int version(TacticalHoloFrame f) {
        return !f.seatDesignates() || f.reportHeldTicks > 40 ? 0
                : f.science.map(s -> TacticalMapClient.version(s, f.designated.token().value())).orElse(0);
    }

    static int focused(TacticalHoloFrame f, List<Part> parts) {
        if (!f.seatDesignates() || f.reportHeldTicks > 40) {
            return -1;
        }
        var solution = f.science.flatMap(report -> report.solution())
                .filter(s -> s.contact().equals(f.designated.token())).orElse(null);
        return focused(solution, version(f), parts);
    }

    static int focused(dev.voidcraft.contract.sensor.TargetSolutionProjection solution, int version, List<Part> parts) {
        if (solution == null || solution.staleSubsystem()) {
            return -1;
        }
        int slot = solution.subsystemIndex().orElse(-1);
        if (slot < 0 || slot >= parts.size()
                || slot >= 16 && (version == 0 || solution.surveyVersion() != version)) {
            return -1;
        }
        var part = parts.get(slot);
        return part.index() == slot && solution.subsystemClass().orElse(null) == part.type() ? slot : -1;
    }

    static List<Part> tableParts(TacticalHoloFrame f) {
        var base = parts(contact(f));
        if (base.size() != 16 || version(f) == 0) {
            return base;
        }
        var result = new ArrayList<>(base);
        for (var row : TacticalMapClient.parts(f.science.orElseThrow(), f.designated.token().value())) {
            if (result.size() == 144) {
                break;
            }
            var m = row.marker();
            result.add(new Part(result.size(), row.type(), row.health(),
                    new DisclosedValue.Vector(m.cellX(), m.cellY(), m.cellZ(), 1), m, row.function(),
                    row.network(), row.networkVersion()));
        }
        return List.copyOf(result);
    }

    record Part(int index, SubsystemClass type, long hp, DisclosedValue.Vector cell,
            HullSilhouetteProjection.Marker detail, TargetGroup.Function function, int network, int revision) {
        Part(int index, SubsystemClass type, long hp, DisclosedValue.Vector cell,
                HullSilhouetteProjection.Marker detail, TargetGroup.Function function) {
            this(index, type, hp, cell, detail, function, 0, 0);
        }

        boolean on(PowerNetworkReading bus) {
            return index < 16 ? (bus.members() & 1 << index) != 0
                    : network == bus.index() && revision == bus.version();
        }

        Part(int index, SubsystemClass type, long hp, DisclosedValue.Vector cell) {
            this(index, type, hp, cell, null, TargetGroup.Function.STANDARD);
        }

        java.util.Optional<HullSilhouetteProjection.Marker> marker(HullSilhouetteProjection model) {
            return detail != null ? java.util.Optional.of(detail) : model.marker(cell.x(), cell.y(), cell.z());
        }

        boolean picked(AimSpec.Salvo selection) {
            return selection != null && selection.matches(index, type, function);
        }

        // The contact payload exposes points without a maximum. Only the extra survey
        // markers carry percentages. A missing maximum must never turn into a guessed 100.
        double fraction() {
            return hp < 0 || detail == null ? -1 : hp / 100.;
        }

        boolean damaged() {
            return hp == 0 || detail != null && hp > 0 && hp < 100;
        }

        Component name() {
            return switch (function) {
                case BREAKER -> word("breaker");
                case THRUST -> word("thruster");
                default -> displayName(type);
            };
        }

        int colour() {
            for (TargetGroup group : TargetGroup.values()) {
                if (group.onPanel(type, function)) {
                    return BridgeGlass.SYSTEM[group.ordinal()];
                }
            }
            return HoloPen.DIM;
        }
    }

    static List<Part> parts(ContactProjection contact) {
        if (contact == null) {
            return List.of();
        }
        List<SubsystemClass> types = new ArrayList<>();
        List<Long> health = new ArrayList<>();
        List<DisclosedValue.Vector> positions = new ArrayList<>();
        for (var field : contact.fields()) {
            if (field.field() == KnowledgeField.SUBSYSTEM_INVENTORY
                    && field.value() instanceof DisclosedValue.Exact type) {
                if (type.value() < 0 || type.value() >= SubsystemClass.values().length) {
                    return List.of();
                }
                types.add(SubsystemClass.values()[(int) type.value()]);
            } else if (field.field() == KnowledgeField.SUBSYSTEM_HEALTH
                    && field.value() instanceof DisclosedValue.Exact hp) {
                health.add(hp.value());
            } else if (field.field() == KnowledgeField.SUBSYSTEM_CELLS
                    && field.value() instanceof DisclosedValue.Vector vector) {
                positions.add(vector);
            }
        }
        List<Part> result = new ArrayList<>();
        for (int i = 0; i < Math.min(types.size(), 16); i++) {
            result.add(new Part(i, types.get(i), i < health.size() ? health.get(i) : -1,
                    i < positions.size() ? positions.get(i) : null));
        }
        return result;
    }

    static List<PowerNetworkReading> networks(ContactProjection contact) {
        if (contact == null) {
            return List.of();
        }
        return contact.fields().stream().filter(field -> field.field() == KnowledgeField.POWER_TOPOLOGY)
                .flatMap(field -> PowerNetworkReading.decode(field.value()).stream()).limit(8).toList();
    }

    static String letter(int index) {
        return Character.toString('A' - 1 + index);
    }

    static void focus(TacticalHoloScreen screen, TacticalHoloFrame f, List<Part> parts, AimSpec aim) {
        long token = f.seatDesignates() ? f.designated.token().value() : -1;
        if (screen.framedToken != token || !aim.equals(screen.framedAim)) {
            boolean changed = screen.framedToken != token;
            screen.framedToken = token;
            screen.framedAim = aim;
            screen.goal = null;
            screen.focusAt = f.nowMs;
            screen.fromYaw = screen.targetYaw;
            screen.fromPitch = screen.targetPitch;
            screen.fromZoom = screen.targetZoom;
            if (changed || aim instanceof AimSpec.Area || aim instanceof AimSpec.Centre
                    || aim instanceof AimSpec.Salvo salvo && salvo.whole()) {
                screen.panX = screen.panY = 0;
                screen.cut = 1;
                screen.targetZoom = 1;
            }
            if (!changed && !f.config.motionReduced() && aim instanceof AimSpec.Salvo salvo && !salvo.whole()
                    && f.seatDesignates() && !f.foreignTarget) {
                var shell = dev.voidcraft.adapter.fabric.client.sensor.HullSilhouetteClientState
                        .shown(f.designated.token(), f.science);
                List<TargetFrame.Point> points = new ArrayList<>();
                for (Part part : parts) {
                    var v = part.cell();
                    if (v != null && salvo.matches(part.index(), part.type())) {
                        shell.flatMap(model -> model.silhouette().marker(v.x(), v.y(), v.z()))
                                .ifPresent(p -> points.add(new TargetFrame.Point(p.x(), p.y(), p.z())));
                    }
                }
                if (!points.isEmpty()) {
                    screen.goal = TargetFrame.choose(points, screen.fromYaw);
                }
            }
        }
        if (screen.goal != null) {
            double t = Math.min(1, (f.nowMs - screen.focusAt) / 340.0);
            double share = t * t * (3 - 2 * t);
            screen.targetYaw = HoloCam.turnToward(screen.fromYaw, screen.goal.yaw(), share);
            screen.targetPitch = screen.fromPitch + (screen.goal.pitch() - screen.fromPitch) * share;
            screen.targetZoom = screen.fromZoom + (Math.min(screen.goal.zoom(), 1.25) - screen.fromZoom) * share;
            if (t == 1) {
                screen.goal = null;
            }
        }
    }

    static void render(TacticalHoloScreen screen, TacticalHoloFrame f, Minecraft minecraft) {
        Box table = f.layout.hero();
        Box side = f.layout.beside();
        HoloPen pen = f.pen;
        ContactProjection contact = contact(f);
        List<Part> parts = parts(contact);
        AimSpec aim = aim(f);
        AimSpec.Salvo salvo = aim instanceof AimSpec.Salvo order ? order : null;
        boolean live = f.seatDesignates();
        if (!live || f.designated.token().value() != screen.confirmToken) {
            screen.confirmUntil = 0;
        }
        pen.panel(table.x(), table.y(), table.w(), table.h(), null, HoloPen.CYAN);
        if (screen.trackView) {
            HoloTargetPage.trackCamera(screen, f, minecraft, table.inset(3));
        } else {
            focus(screen, f, parts, aim);
            HoloTargetPage.hologram(screen.tank, screen.targetYaw, f, table.inset(3), true, !f.foreignTarget, screen);
            tableControls(screen, f, table, contact);
        }
        pen.panel(side.x(), side.y(), side.w(), side.h(), null, HoloPen.CYAN);
        Box rail = side.inset(7);
        int y = rail.y();
        pen.label(word("pick"), rail.x(), y + 3, HoloPen.INK, HoloPen.LEFT);
        f.command(new Box(rail.right() - 78, y, 78, 16), word("scan"), HoloPen.GREEN,
                live, false, TacticalFireControlButtons.SCAN_TARGET, word("scan_tip"));
        y += 20;
        for (int i = 0; i < TABS.length; i++) {
            int tab = i;
            f.key(cell(rail, i, 5, y, 17), word(TABS[i]), HoloPen.CYAN, true, screen.tab == i, () -> {
                screen.tab = tab;
                screen.confirmUntil = 0;
                if (live && tab == 1) {
                    f.send.accept(TacticalAimButtons.GROUP + TargetGroup.POWER.ordinal());
                } else if (live && tab == 4) {
                    f.send.accept(TacticalAimButtons.WHOLE);
                }
            }, null);
        }
        y += 21;
        int lower = rail.bottom() - 141;
        int rows = Math.max(14, Math.min(26, (lower - y - 18) / 4 - 3));
        if (screen.tab == 3) {
            for (HullArea area : HullArea.values()) {
                String key = "voidcraft.tactical.aim.key.area." + lower(area);
                int column = area.ordinal() / 2;
                int row = 1 - area.ordinal() % 2;
                f.command(cell(rail, column + row * 3, 3, y, rows * 2), Component.translatable(key),
                        HoloPen.CYAN, live, aim instanceof AimSpec.Area a && a.area() == area,
                        TacticalAimButtons.area(area), Component.translatable(key + ".tooltip"));
            }
        } else if (screen.tab == 1 && !networks(contact).isEmpty()) {
            int slot = 0;
            var buses = networks(contact);
            for (var net : buses) {
                boolean selected = salvo != null && salvo.networkIndex() == net.index()
                        && salvo.networkVersion() == net.version();
                var next = AimSpec.Salvo.network(net.index(), net.version(),
                        salvo != null && salvo.destroy(), salvo != null && salvo.spread());
                f.key(cell(rail, slot++, 2, y, rows), word("network", letter(net.index()),
                        Integer.bitCount(net.members())), COLOURS[net.index() - 1], true, selected,
                        () -> screen.submitSet(contact.token().value(), next.argument()), word("network_tip"));
            }
            int line = y + ((slot + 1) / 2) * (rows + 3);
            int room = lower - line - 15;
            if (room >= 29) {
                pen.labelFitted(word("on_bus"), rail.x(), line + 1, rail.w(), HoloPen.INK, HoloPen.LEFT);
                int at = 0;
                for (var net : buses) {
                    if (salvo != null && salvo.networkIndex() != 0 && salvo.networkIndex() != net.index()) {
                        continue;
                    }
                    for (Part part : parts) {
                        if ((net.members() & (1 << part.index())) == 0 || (at / 3 + 1) * 18 + 10 > room) {
                            continue;
                        }
                        boolean chosen = salvo != null && (salvo.matches(part.index(), part.type())
                                || salvo.networkIndex() == net.index() && salvo.networkVersion() == net.version());
                        Box key = cell(rail, at++, 3, line + 13, 15);
                        f.key(key, word("member", letter(net.index()), shortName(part.type()), part.index() + 1),
                                COLOURS[net.index() - 1], live, chosen,
                                () -> pick(screen, f, part.index()), tooltip(part));
                    }
                }
            }
        } else if (screen.tab == 2 || screen.tab == 1) {
            int slot = 0;
            for (Part part : parts) {
                if (screen.tab == 1 && !TargetGroup.POWER.covers(part.type()) && part.type() != SubsystemClass.POWER) {
                    continue;
                }
                boolean selected = salvo != null && salvo.matches(part.index(), part.type());
                f.key(cell(rail, slot++, 4, y, rows), word("part", part.index() + 1, shortName(part.type())),
                        part.colour(), live, selected, () -> pick(screen, f, part.index()), tooltip(part));
            }
            if (slot == 0) {
                pen.fitted(word("need_scan"), rail.x(), y + 8, rail.w(), HoloPen.AMBER, HoloPen.LEFT);
            }
        } else {
            for (TargetGroup group : TargetGroup.values()) {
                Box key = cell(rail, group.ordinal(), 2, y, rows);
                int count = 0;
                int working = 0;
                for (Part part : parts) {
                    if (group.covers(part.type())) {
                        count++;
                        if (part.hp() > 0) {
                            working++;
                        }
                    }
                }
                int rgb = COLOURS[group.ordinal()];
                Component name = word("group." + lower(group));
                boolean picked = salvo != null && (salvo.includes(group) || salvo.whole()
                        && (group == TargetGroup.POWER || group == TargetGroup.PROPULSION
                        || group == TargetGroup.WEAPONS));
                f.command(key, word("count", name, count == 0 ? "?" : Integer.toString(count)), rgb,
                        live && count > 0, picked, TacticalAimButtons.GROUP + group.ordinal(),
                        count == 0 ? word("unknown") : word("known", working, count));
                if (count > 0) {
                    pen.bar(key.x() + 4, key.bottom() - 3, key.w() - 8, 2, working / (double) count, rgb, count);
                }
            }
        }
        Component hint = parts.isEmpty() ? word(live ? "need_scan" : "next")
                : salvo != null && salvo.whole() ? word("priority")
                : word("resolved", parts.size(), contact.ageTicks() / 20);
        pen.fitted(hint, rail.x(), lower - 12, rail.w(), HoloPen.INK, HoloPen.LEFT);
        actions(screen, f, rail, lower, salvo);
    }

    static void pick(TacticalHoloScreen screen, TacticalHoloFrame f, int index) {
        var current = aim(f) instanceof AimSpec.Salvo order
                && (order.mapVersion() == 0 || order.mapVersion() == version(f))
                ? order.selectedSet() : new java.util.BitSet();
        screen.lastPick = index;
        current.flip(index);
        selectBits(screen, f, current);
    }

    static void selectBits(TacticalHoloScreen screen, TacticalHoloFrame f, java.util.BitSet picks) {
        int page = picks.isEmpty() ? 0 : picks.nextSetBit(0) / 16;
        if (page < 4 && picks.length() <= (page + 1) * 16) {
            select(screen, f, page, picks.isEmpty() ? 0 : (int) (picks.toLongArray()[0] >>> (page * 16)));
        } else if (version(f) > 0) {
            var old = aim(f) instanceof AimSpec.Salvo order ? order : null;
            var mixed = AimSpec.Salvo.selection(version(f), picks, old);
            screen.submitSet(f.designated.token().value(), mixed.argument(), mixed);
        }
    }

    static void select(TacticalHoloScreen screen, TacticalHoloFrame f, int page, int mask) {
        var old = aim(f) instanceof AimSpec.Salvo order ? order : null;
        int policy = old == null ? 0 : old.argument() & (AimSpec.Salvo.DESTROY | AimSpec.Salvo.SPREAD);
        if (mask == 0 || page == 0) {
            screen.submitSet(f.designated.token().value(), mask == 0 ? 0 : mask | policy);
        } else if (version(f) != 0) {
            var mapped = AimSpec.Salvo.mapped(page, version(f), mask,
                    old != null && old.destroy(), old != null && old.spread());
            screen.submitSet(f.designated.token().value(), mapped.argument());
        }
    }

    static Component displayName(SubsystemClass type) {
        return switch (type) {
            case POWER_STORAGE -> word("battery");
            case POWER_PLANT -> word("reactor");
            case SHIELD_EMITTER -> word("emitter");
            case POINT_DEFENSE -> word("defense_gun");
            default -> shortName(type);
        };
    }

    static Component shortName(SubsystemClass type) {
        return word("type." + lower(type));
    }

    static Component tooltip(Part part) {
        if (part.fraction() >= 0) {
            return word("detail_percent", part.index() + 1, shortName(part.type()), part.hp() + "%");
        }
        return word("detail", part.index() + 1, shortName(part.type()), part.hp() < 0 ? "?" : part.hp());
    }

    private static void actions(TacticalHoloScreen screen, TacticalHoloFrame f, Box rail, int y, AimSpec.Salvo s) {
        boolean order = s != null && f.seatDesignates();
        boolean confirm = order && s.whole() && f.nowMs < screen.confirmUntil;
        f.command(cell(rail, 0, 4, y, 17), word("disable"), HoloPen.CYAN, order, order && !s.destroy(),
                TacticalAimButtons.DISABLE, null);
        f.key(cell(rail, 1, 4, y, 17), word(confirm ? "confirm" : "destroy"), HoloPen.RED,
                order, order && s.destroy(), () -> {
                    if (s.whole() && !confirm) {
                        screen.confirmToken = f.designated.token().value();
                        screen.confirmUntil = f.nowMs + 3200;
                    } else {
                        f.send.accept(confirm ? TacticalAimButtons.CONFIRM_DESTROY : TacticalAimButtons.DESTROY);
                        screen.confirmUntil = 0;
                    }
                }, word("destroy_tip"));
        f.command(cell(rail, 2, 4, y, 17), word("focus"), HoloPen.VIOLET, order, order && !s.spread(),
                TacticalAimButtons.FOCUS, null);
        f.command(cell(rail, 3, 4, y, 17), word("spread"), HoloPen.VIOLET, order, order && s.spread(),
                TacticalAimButtons.SPREAD, null);
        y += 21;
        f.command(new Box(rail.x(), y, rail.w(), 23), word("fire"), HoloPen.RED,
                f.banks.fireAllBearing().enabled(), false, TacticalBankButtons.FIRE_ALL_BEARING,
                TacticalConsolePanel.componentOf(f.banks.fireAllBearing().tooltip()));
        y += 29;
        f.pen.label(word("faces"), rail.x(), y, HoloPen.INK, HoloPen.LEFT);
        double[] charge = HoloDefensePage.charges(f);
        for (ShieldRegion face : ShieldRegion.values()) {
            int i = face.ordinal();
            int percent = charge == null ? 0 : (int) Math.round(charge[i] * 100);
            Component name = Component.translatable("voidcraft.tactical.holo.face." + lower(face));
            Box key = cell(rail, i, 3, y + 11, 16);
            int button = BridgeStationBlockEntity.BUTTON_TACTICAL_OVERCHARGE_BASE + i * 2;
            f.command(key, word("count", name, charge == null ? "?" : percent + "%"), HoloPen.CYAN,
                    charge != null, percent > 100, button + (percent > 100 ? 0 : 1), word("boost"));
        }
        y += 51;
        f.command(cell(rail, 0, 3, y, 16), word("centre"), HoloPen.CYAN, f.seatDesignates(),
                f.seatDesignates() && aim(f) instanceof AimSpec.Centre, TacticalAimButtons.CENTRE, null);
        f.command(cell(rail, 1, 3, y, 16), word("mark"), HoloPen.VIOLET, f.seatDesignates(),
                aim(f) instanceof AimSpec.ScienceMark, TacticalAimButtons.MARK, null);
        f.key(cell(rail, 2, 3, y, 16), word(screen.trackView ? "model" : "optic"), HoloPen.CYAN,
                true, screen.trackView, () -> screen.trackView = !screen.trackView, null);
        y += 20;
        f.pen.fitted(f.lockWord(), rail.x(), y, rail.w() / 2, f.lockRgb(), HoloPen.LEFT);
        if (f.designated != null) {
            f.pen.fitted(f.words(f.target.readings().range()), rail.right(), y, rail.w() / 2,
                    HoloPen.TEXT, HoloPen.RIGHT);
        }
    }

    static double cut(Box box, double y) {
        return Math.max(0.0, Math.min(1.0, (box.bottom() - 52 - y) / (box.h() - 104)));
    }

    private static void tableControls(TacticalHoloScreen screen, TacticalHoloFrame f, Box table,
            ContactProjection contact) {
        HoloPen pen = f.pen;
        int x = table.x() + 10;
        int y = table.y() + 10;
        int right = table.right() - 10;
        f.command(new Box(x, y, 68, 16), word("cycle"), HoloPen.CYAN, true, false,
                BridgeStationBlockEntity.BUTTON_TACTICAL_DESIGNATE_NEXT, null);
        pen.fitted(f.designated == null ? word("none") : f.designatedLabel(), x + 75, y + 4,
                table.w() - 174, HoloPen.TEXT, HoloPen.LEFT);
        f.key(new Box(right - 58, y, 58, 16), word("reset"), HoloPen.DIM, true, false, () -> {
            screen.goal = null;
            screen.targetYaw = 0.68;
            screen.targetPitch = 0.35;
            screen.targetZoom = screen.cut = 1;
            screen.panX = screen.panY = 0;
        }, null);
        if (contact != null) {
            pen.label(word("depth." + lower(contact.tier())), x, y + 24, HoloPen.GREEN, HoloPen.LEFT);
            pen.label(word("age", contact.ageTicks() / 20), x, y + 35, HoloPen.INK, HoloPen.LEFT);
            if (screen.picked == null || f.nowMs - screen.pickAt >= 1200) {
                pen.captionFitted(f.words(f.target.readings().closing()), x, y + 46, 90,
                        HoloPen.TEXT, HoloPen.LEFT);
            }
            f.command(new Box(x, table.bottom() - 68, 68, 15),
                    Component.translatable("voidcraft.tactical.holo.key.pursue"), HoloPen.RED, true, false,
                    BridgeStationBlockEntity.BUTTON_TACTICAL_PURSUE,
                    Component.translatable("voidcraft.tactical.holo.key.pursue.tooltip"));
        } else if (f.designated == null) {
            pen.fitted(word("next"), table.x() + table.w() / 2.0, table.y() + table.h() * 0.43,
                    table.w() - 60, HoloPen.INK, HoloPen.CENTRE);
        }
        if (f.seatDesignates()) {
            f.key(new Box(right - 58, y + 19, 58, 15), word("box"), HoloPen.VIOLET, true, screen.boxMode,
                    () -> screen.boxMode = !screen.boxMode, word("box_tip"));
        }
        if (screen.picked != null && contact != null && screen.pickToken == contact.token().value()
                && f.nowMs - screen.pickAt < 1200) {
            Component area = Component.translatable("voidcraft.tactical.aim.readout.area." + lower(screen.picked));
            pen.fitted(area, x, y + 49, table.w() / 2, HoloPen.AMBER, HoloPen.LEFT);
        }
        if (screen.boxMode && screen.dragging && !screen.slicing && table.holds(screen.dragStartX, screen.dragStartY)) {
            double x0 = Math.min(screen.dragStartX, f.mouseX);
            double x1 = Math.max(screen.dragStartX, f.mouseX);
            double y0 = Math.min(screen.dragStartY, f.mouseY);
            double y1 = Math.max(screen.dragStartY, f.mouseY);
            pen.rect(x0, y0, x1, y1, HoloPen.VIOLET, 0.15);
            pen.line(x0, y0, x1, y0, HoloPen.VIOLET, 1);
            pen.line(x0, y1, x1, y1, HoloPen.VIOLET, 1);
            pen.line(x0, y0, x0, y1, HoloPen.VIOLET, 1);
            pen.line(x1, y0, x1, y1, HoloPen.VIOLET, 1);
        }
        int start = table.y() + 52;
        int end = table.bottom() - 52;
        double handle = end - (end - start) * screen.cut;
        pen.label(word("cut"), right - 9, start - 3, HoloPen.CYAN, HoloPen.RIGHT);
        pen.line(right, start, right, end, HoloPen.CYAN, 0.5);
        for (int i = 0; i <= 10; i++) {
            double tick = start + i * (end - start) / 10.0;
            pen.line(right - 4, tick, right, tick, HoloPen.CYAN, 0.6);
        }
        pen.rect(right - 6, handle - 2, right + 3, handle + 2, HoloPen.INK, 1);
        int footer = table.bottom() - 32;
        int centre = table.x() + table.w() / 2;
        f.ship.flatMap(FireResultClientState::salvo).ifPresent(result ->
                pen.captionFitted(word("salvo", result.total(SalvoCount.FIRED), result.total(SalvoCount.HIT)),
                        centre, footer, table.w() / 3, HoloPen.AMBER, HoloPen.CENTRE));
        if (contact != null && f.latest.isPresent()) {
            var result = f.latest.get();
            if (result.contact().filter(contact.token()::equals).isPresent()) {
                pen.captionFitted(word("damage", result.absorbed(), result.componentsHit(), result.blocksDestroyed()),
                        x, footer - 14, table.w() - 32, HoloPen.AMBER, HoloPen.LEFT);
            }
        }
        if (contact != null) {
            var shield = f.target.readings().shield().reading();
            var hull = f.target.readings().hull().reading();
            pen.fitted(word("shield", f.words(shield)), x, footer, table.w() / 3, HoloPen.CYAN, HoloPen.LEFT);
            if (hull instanceof dev.voidcraft.client.tactical.TacticalReading.Known) {
                pen.fitted(word("hull", f.words(hull)), right, footer, table.w() / 3, HoloPen.GREEN, HoloPen.RIGHT);
            }
        }
        pen.fitted(word("gesture"), x, footer + 14, table.w() - 20, HoloPen.DIM, HoloPen.LEFT);
    }

    static void release(TacticalHoloScreen screen, TacticalHoloFrame f, double x, double y) {
        if (f.tableMesh == null || !f.layout.hero().holds(x, y)) {
            return;
        }
        if (screen.boxMode) {
            int mask = 0;
            for (int i = 0; i < f.partBoxes.length; i++) {
                Box hit = f.partBoxes[i];
                if (hit != null && hit.right() >= Math.min(x, screen.dragStartX)
                        && hit.x() <= Math.max(x, screen.dragStartX) && hit.bottom() >= Math.min(y, screen.dragStartY)
                        && hit.y() <= Math.max(y, screen.dragStartY)) {
                    mask |= 1 << i;
                }
            }
            if (mask != 0) {
                screen.submitSet(screen.dragToken, mask);
                screen.tab = 2;
            }
        } else if (Math.hypot(x - screen.dragStartX, y - screen.dragStartY) < 3) {
            dev.voidcraft.client.tactical.holo.HullPick.area(f.tableMesh, f.tableCamera, x, y, f.cutHeight)
                    .ifPresent(area -> {
                        screen.tab = 3;
                        if (area == screen.picked && screen.pickToken == screen.dragToken
                                && f.nowMs - screen.pickAt <= 450) {
                            f.send.accept(TacticalAimButtons.area(area));
                        }
                        screen.picked = area;
                        screen.pickAt = f.nowMs;
                        screen.pickToken = screen.dragToken;
                    });
        }
    }

    static void grid(HoloPen pen, HoloCam cam) {
        double[] a = new double[4];
        double[] b = new double[4];
        for (int i = -8; i <= 8; i++) {
            double v = i * 0.23;
            double span = Math.sqrt(3.5 - v * v);
            if (cam.project(v, -0.86, -span, a) && cam.project(v, -0.86, span, b)) {
                pen.hair(a[0], a[1], b[0], b[1], HoloPen.CYAN, 0.13);
            }
            if (cam.project(-span, -0.86, v, a) && cam.project(span, -0.86, v, b)) {
                pen.hair(a[0], a[1], b[0], b[1], HoloPen.CYAN, 0.13);
            }
        }
        HoloSolids.ring(pen, cam, 0, -0.86, 0, 1.88, HoloPen.CYAN, 0.5, 0.8);
    }

    static void markers(TacticalHoloScreen screen, TacticalHoloFrame f, HoloCam cam, Box box,
            dev.voidcraft.contract.sensor.HullSilhouetteProjection shell, double high, long age) {
        AimSpec aim = aim(f);
        double[] at = new double[4];
        HoloPen pen = f.pen;
        int tags = 0;
        var links = networks(contact(f));
        for (Part part : parts(contact(f))) {
            var v = part.cell();
            if (v == null || screen.tab == 1 && !TargetGroup.POWER.covers(part.type())
                    && part.type() != SubsystemClass.POWER) {
                continue;
            }
            var point = shell.marker(v.x(), v.y(), v.z()).orElse(null);
            if (point == null || point.y() > high || !cam.project(point.x(), point.y(), point.z(), at)) {
                continue;
            }
            int x = (int) Math.round(at[0]);
            int y = (int) Math.round(at[1]);
            if (!box.inset(20).holds(x, y) || y < box.y() + 32 || y > box.bottom() - 35) {
                continue;
            }
            boolean lit = aim instanceof AimSpec.Salvo order && order.matches(part.index(), part.type())
                    || aim instanceof AimSpec.Subsystem chosen && chosen.index() == part.index();
            int colour = part.hp() == 0 ? HoloPen.DIM : lit ? HoloPen.VIOLET : part.colour();
            if (screen.tab == 1) {
                for (PowerNetworkReading net : links) {
                    if ((net.members() & (1 << part.index())) != 0) {
                        colour = COLOURS[net.index() - 1];
                        lit |= aim instanceof AimSpec.Salvo salvo && salvo.networkIndex() == net.index()
                                && salvo.networkVersion() == net.version();
                        pen.caption(Component.literal(letter(net.index())), x + 5, y - 7, colour, HoloPen.LEFT);
                        break;
                    }
                }
            }
            if (lit) {
                colour = HoloPen.VIOLET;
            }
            double phase = f.config.motionReduced() ? 1 : Math.min(1, (age - 160 * (point.z() + 1)) / 280.0);
            if (phase <= 0) {
                continue;
            }
            double radius = (lit ? 3.1 : 2.0) * (1 + 1.8 * (1 - phase));
            pen.bloom(x, y, radius * 3, colour, lit ? 0.8 : 0.4);
            pen.rect(x - radius, y - radius, x + radius, y + radius, colour, lit ? 1.0 : 0.85);
            Box hit = new Box(x - 6, y - 6, 13, 13);
            if (lit || f.over(hit)) {
                double snap = f.config.motionReduced() ? 1 : Math.min(1, (f.nowMs - screen.focusAt) / 340.0);
                double distance = 6 + 13 * Math.pow(1 - snap, 3);
                for (int side = -1; side <= 1; side += 2) {
                    for (int up = -1; up <= 1; up += 2) {
                        double a = x + distance * side;
                        double b = y + distance * up;
                        pen.line(a, b, a - 4 * side, b, colour, 1.0);
                        pen.line(a, b, a, b - 4 * up, colour, 1.0);
                    }
                }
                if (tags < 6) {
                    boolean right = x > box.x() + box.w() / 2;
                    int end = right ? box.right() - 72 : box.x() + 66;
                    int labelY = box.y() + 68 + tags++ * 18;
                    double u = f.config.motionReduced() ? 1 : Math.min(1, (f.nowMs - screen.focusAt) / 350.0);
                    pen.line(x, y, x + u * (end - x), y + u * (labelY - y), colour, 0.7);
                    pen.captionFitted(word("part", part.index() + 1, shortName(part.type())), end,
                            labelY - 8, 52, colour, right ? HoloPen.LEFT : HoloPen.RIGHT);
                }
            }
            f.partBoxes[part.index()] = hit;
            if (screen.boxMode) {
                continue;
            }
            f.keys.add(new TacticalHoloFrame.Key(hit, () -> {
                screen.tab = 2;
                pick(screen, f, part.index());
            }, tooltip(part)));
        }
    }

    static void fleet(TacticalHoloScreen screen, TacticalHoloFrame f, Minecraft minecraft) {
        Box roster = f.layout.beside();
        HoloPen pen = f.pen;
        pen.panel(roster.x(), roster.y(), roster.w(), roster.h(), word("roster"), HoloPen.CYAN);
        int y = roster.y() + 26;
        int x = roster.x() + 9;
        for (var ship : f.contacts.contacts()) {
            if (y + 24 > roster.bottom()) {
                break;
            }
            Component relation = Component.translatable(
                    dev.voidcraft.client.hud.OverlayKeys.relationKey(ship.relation().orElse(null)));
            int rgb = f.relationRgb(ship.relation().orElse(null));
            pen.fitted(word("track", ship.token().value(), relation), x, y, roster.w() - 72, rgb, HoloPen.LEFT);
            pen.caption(word("age", ship.ageTicks() / 20), roster.right() - 10, y, HoloPen.INK, HoloPen.RIGHT);
            pen.hair(x, y + 14, roster.right() - 10, y + 14, rgb, ship.selected() ? 1 : 0.3);
            y += 20;
        }
        if (f.contacts.contacts().isEmpty()) {
            pen.text(word("none"), x, y, HoloPen.DIM, HoloPen.LEFT);
        }
        HoloTargetPage.trackCamera(screen, f, minecraft, f.layout.hero());
    }
}
