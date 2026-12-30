package dev.voidcraft.adapter.fabric.client.profile;

import dev.voidcraft.client.profile.ProfileDisplay;
import dev.voidcraft.contract.profile.ProfilePage;
import dev.voidcraft.contract.profile.WorkDetail;
import dev.voidcraft.model.profile.TickWork;
import java.util.Locale;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;

/** Real-time x axis, independent TPS and work scales. Blank time slots stay blank. */
final class ProfileChart {
    private static final int CYAN = 0xff75e8f4, GOLD = 0xffffcc63, GRAY = 0xffa1b9c2, WHITE = 0xffeef7fc;
    private static final int GREEN = 0xff85edab;
    private static final TickWork[] WORK = TickWork.values();

    private ProfileChart() { }

    static String format(String pattern, Object... args) {
        return String.format(Locale.ROOT, pattern, args);
    }

    static String rate(ProfileHud owner) {
        var frame = owner.history.latest();
        if (frame == null || frame.summary().one() == 0) {
            return "";
        }
        var t = frame.summary();
        return format("TPS  %.1f / %.1f / %.1f", t.one(), t.five(), t.minute());
    }

    static void hud(GuiGraphics g, ProfileHud owner, ProfileDisplay settings) {
        var box = settings.layout(g.guiWidth(), g.guiHeight(), owner.availableRows());
        g.pose().pushPose();
        g.pose().translate(box.x(), box.y(), 0);
        g.pose().scale((float) box.scale(), (float) box.scale(), 1);
        int w = settings.panelWidth();
        g.fill(0, 0, w, settings.panelHeight(owner.availableRows()), (settings.alpha() * 255 / 100 << 24) | 0x081622);
        g.fill(0, 0, 2, settings.panelHeight(owner.availableRows()), CYAN);
        summary(g, owner, settings, w);
        var sample = owner.history.latest();
        if (!settings.compact() && sample != null) {
            sample.detail().ifPresent(d -> {
                int count = Math.min(d.rows().size(), settings.rows());
                for (int i = 0; i < count; i++) {
                    text(g, row(d, d.rows().get(i)), 6, 120 + i * 11, WHITE, w - 10);
                }
            });
        }
        g.pose().popPose();
    }

    static void text(GuiGraphics g, String line, int x, int y, int color, int available) {
        var font = Minecraft.getInstance().font;
        g.drawString(font, font.plainSubstrByWidth(line, available), x, y, color, false);
    }

    static void summary(GuiGraphics g, ProfileHud owner, ProfileDisplay settings, int width) {
        String status = owner.status();
        var frame = owner.history.latest();
        long age = owner.history.age(Util.getMillis());
        text(g, frame == null ? status : format("%s  %.1fs    1 / 5 / 60 s", status, age / 1000.),
                6, 4, GRAY, width - 10);
        if (frame == null || frame.summary().one() == 0) {
            text(g, "/vctps on   /vctps edit", 6, 17, CYAN, width - 10);
            return;
        }
        var t = frame.summary();
        text(g, rate(owner), 6, 15, CYAN, width - 10);
        text(g, format("MSPT %.2f    p95 %.2f", t.latest() / 1000., t.p95() / 1000.), 6, 26, GOLD, width - 10);
        if (settings.compact()) {
            return;
        }
        text(g, format("p50 %.1f  p99 %.1f  max %.1f  late %d/%d", t.p50() / 1000., t.p99() / 1000.,
                t.max() / 1000., t.late(), t.samples()), 6, 37, WHITE, width - 10);
        int w = width - 59;
        int left = 52;
        text(g, "20 TPS", 6, 49, CYAN, 44);
        text(g, "50 ms", 6, 68, GOLD, 44);
        text(g, settings.span() + " s", 6, 80, GRAY, 44);
        g.fill(left, 48, left + w, 88, 0xff102b37);
        g.fill(left, 52, left + w, 53, 0xff336577);
        g.fill(left, 77, left + w, 78, 0xff796347);
        for (var point : owner.history.samples()) {
            long dt = frame.millis() - point.millis();
            if (dt >= settings.span() * 1000L) {
                continue;
            }
            int x = left + w - 1 - (int) (dt * w / (settings.span() * 1000L));
            int x0 = Math.max(left, x - Math.max(1, w / settings.span()) + 1);
            int tps = (int) Math.min(19, Math.round(point.summary().one() * .75));
            int ms = (int) Math.min(19, Math.round(point.interval().meanUs() / 5000.));
            g.fill(x0, 67 - tps, x + 1, 67, CYAN);
            g.fill(x0, 87 - ms, x + 1, 87, GOLD);
            int spike = Math.min(18, point.interval().peakUs() / 5000);
            g.fill(x0, 86 - spike, x + 1, 87 - spike, 0xfffe8465);
            if (point.detail().isPresent()) {
                int y = 86 - Math.min(18, point.detail().orElseThrow().selectionUs() / 5000);
                g.fill(x0, y, x + 1, y + 1, GREEN);
            }
        }
        if (frame.detail().isEmpty()) {
            var window = frame.interval();
            text(g, format("Mean %.2f   peak %.2f ms   tick %d", window.meanUs() / 1000.,
                    window.peakUs() / 1000., window.peakTick()), 6, 94, GOLD, width - 10);
            text(g, format("%.2fs   %d ticks   late %d", frame.intervalMillis() / 1000.,
                    window.count(), window.late()), 6, 106, GRAY, width - 10);
            return;
        }
        var d = frame.detail().orElseThrow();
        text(g, format("%s  %.2fms   %d ships  %.2fms   sim %d/%d", label(d), d.selectionUs() / 1000.,
                d.shipCount(), d.shipsUs() / 1000., d.solves(), d.ticks()), 6, 90, GREEN, width - 10);
        text(g, format("Shared %.2f   outside %.2f   other %.2f ms",
                d.sharedUs() / 1000., d.outsideUs() / 1000., d.otherUs() / 1000.), 6, 100, GRAY, width - 10);
        text(g, format("CPU %s   GC %.2f   overflow %.2f    %.2fs",
                d.cpuUs() < 0 ? "-" : format("%.2f", d.cpuUs() / 1000.), d.gcUs() / 1000.,
                d.overflowUs() / 1000., frame.intervalMillis() / 1000.), 6, 110, GRAY, width - 10);
    }

    private static String label(WorkDetail d) {
        return switch (d.view()) {
            case SHIP -> "#" + d.selector();
            case SYSTEM -> WORK[d.selector()].name();
            default -> d.view().name();
        };
    }

    static String row(WorkDetail d, WorkDetail.Row row) {
        String name = switch (d.view()) {
            case SHIPS, SYSTEM -> "#" + row.id();
            case PHASES -> "P" + row.id();
            default -> WORK[row.id()].name();
        };
        return format("%.3f / %.3f   %.1f%%  %s", row.meanUs() / 1000., row.peakUs() / 1000.,
                row.meanUs() / 500., name);
    }

    static String explain(WorkDetail d, WorkDetail.Row row) {
        StringBuilder phases = new StringBuilder();
        for (int phase = 0; phase <= 10; phase++) {
            if ((row.phases() & 1 << phase) != 0) {
                phases.append(" P").append(phase);
            }
        }
        return format("%s\n%.2f calls/tick   active %d/%d   %.2f%% wall\n%s", row(d, row),
                (double) row.calls() / Math.max(1, d.ticks()), row.active(), d.ticks(),
                100. * row.meanUs() / Math.max(1, d.wallUs()), phases);
    }
}
