package dev.voidcraft.adapter.fabric.client.profile;

import dev.voidcraft.adapter.fabric.client.bridge.HoloChrome;
import dev.voidcraft.adapter.fabric.client.sensor.HudLayout;
import dev.voidcraft.client.profile.OverlayPart;
import dev.voidcraft.client.profile.OverlaySettings;
import dev.voidcraft.client.profile.OverlayUnits;
import dev.voidcraft.client.profile.SystemFamily;
import dev.voidcraft.client.profile.TickBoard;
import dev.voidcraft.contract.profile.TickSummary;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

/**
 * The performance overlay: one quiet panel of the parts its viewer picked, from the tick as a whole down to one ship.
 * The dial is one tick (see {@link TickDial}); under it every row has the picture of what it is about and a line of
 * light as long as its time. Nothing on it blinks or asks for attention; a figure changes colour only when the tick
 * runs out.
 *
 * <p>Like the rest of the HUD (ADR-0094) it is never drawn larger than it is at GUI scale 2, times the viewer's own
 * size. Places and sizes here are in that HUD's pixels, which {@link View#factor} turns into the screen's.
 */
final class OverlayPainter {

    private static final int PAD = 7;
    private static final int ROW = 12;
    private static final int GAP = 6;
    private static final int GRAPH = 18;
    private static final double DIAL = 23.0;
    /** Where the text beside the dial begins, from the panel's edge. */
    private static final int BESIDE = PAD + 62;
    /** The room for a row's picture. */
    private static final int INDENT = 17;

    private OverlayPainter() {
    }

    /** Where the panel is this frame. */
    record View(float factor, int screenWidth, int screenHeight, int panelWidth, int panelHeight,
            OverlaySettings.Box box) {

        /** Whether a point of the screen, in its own GUI pixels, is on the panel. */
        boolean holds(double x, double y) {
            double px = x / factor;
            double py = y / factor;
            return px >= box.x() && px < box.x() + box.width() && py >= box.y() && py < box.y() + box.height();
        }
    }

    /** Just wide enough for the longest system name beside the figures that were asked for. */
    private static int width(OverlaySettings settings) {
        for (OverlayPart part : OverlayPart.values()) {
            if (part != OverlayPart.RATE && settings.shows(part)) {
                return settings.units() == OverlayUnits.BOTH ? 188 : 160;
            }
        }
        return BESIDE + 62;
    }

    static View view(ProfileHud owner) {
        var window = Minecraft.getInstance().getWindow();
        float factor = HudLayout.scale(window.getGuiScale());
        int width = (int) Math.floor(window.getGuiScaledWidth() / factor);
        int height = (int) Math.floor(window.getGuiScaledHeight() / factor);
        int wide = width(owner.settings());
        int tall = new Sheet(null, owner).lay();
        return new View(factor, width, height, wide, tall, owner.settings().place(width, height, wide, tall));
    }

    static void draw(GuiGraphics g, ProfileHud owner) {
        View view = view(owner);
        OverlaySettings settings = owner.settings();
        g.pose().pushPose();
        g.pose().scale(view.factor(), view.factor(), 1.0f);
        g.pose().translate(view.box().x(), view.box().y(), 0.0);
        g.pose().scale((float) view.box().scale(), (float) view.box().scale(), 1.0f);
        HoloChrome.batch(g, () -> {
            int alpha = settings.opacity() * 255 / 100;
            TickShapes.glass(g, 0.0, 0.0, view.panelWidth(), view.panelHeight(), 6.0, alpha, alpha * 2 / 5);
            new Sheet(g, owner).lay();
        });
        g.pose().popPose();
    }

    /** One pass down the panel. Without graphics it only measures, so the two can never disagree. */
    private static final class Sheet {
        private final GuiGraphics g;
        private final TickBoard board;
        private final OverlaySettings settings;
        private final TickBoard.State state;
        private final boolean shadow;
        private final int dim;
        private final int soft;
        private final int inner;
        private int y = PAD;
        private boolean any;

        Sheet(GuiGraphics g, ProfileHud owner) {
            this.g = g;
            board = owner.board();
            settings = owner.settings();
            state = owner.state();
            // Bare text over the world needs its shadow; on the glass it would only blur.
            shadow = settings.opacity() < 45;
            // Grey is for the glass too: over a bright sky it would be lost.
            dim = shadow ? TickInk.TEXT : TickInk.DIM;
            soft = shadow ? TickInk.TEXT : TickInk.SOFT;
            inner = width(settings) - 2 * PAD;
        }

        int lay() {
            boolean known = board.summary().isPresent();
            if (state != TickBoard.State.LIVE || !known) {
                part();
                line(TickInk.tr(state.name().toLowerCase(java.util.Locale.ROOT)),
                        known ? TickInk.WARNING : soft);
            }
            if (known) {
                TickSummary summary = board.summary().orElseThrow();
                TickBoard.Budget spent = TickDial.spent(board, summary);
                List<TickDial.Part> parts = settings.shows(OverlayPart.BUDGET) ? TickDial.parts(spent) : List.of();
                if (settings.shows(OverlayPart.RATE)) {
                    dial(summary, spent, parts);
                } else if (!parts.isEmpty()) {
                    shares(spent, parts);
                }
                if (settings.shows(OverlayPart.GRAPH)) {
                    graph();
                }
                boolean systems = settings.shows(OverlayPart.SYSTEMS);
                boolean ships = settings.shows(OverlayPart.SHIPS);
                if (board.limited() && (systems || ships)) {
                    part();
                    for (var wrapped : TickInk.font().split(TickInk.tr("limited"), inner)) {
                        if (g != null) {
                            g.drawString(TickInk.font(), wrapped, PAD, y, dim, shadow);
                        }
                        y += 10;
                    }
                } else {
                    if (systems) {
                        systems();
                    }
                    if (ships) {
                        ships();
                    }
                }
                if (settings.shows(OverlayPart.STATS)) {
                    stats(summary);
                }
            }
            return y + PAD - 3;
        }

        private void part() {
            if (any) {
                y += GAP;
            }
            any = true;
        }

        private void line(Component text, int ink) {
            if (g != null) {
                TickInk.text(g, text, PAD, y, inner, ink, shadow);
            }
            y += ROW;
        }

        /** A list's heading, with the unit of each column over it. */
        private void columns(Component text) {
            if (g != null) {
                int right = PAD + inner;
                TickInk.text(g, text, PAD, y, inner - TickInk.valueWidth(settings.units()) - 4, dim, shadow);
                if (settings.units() != OverlayUnits.MS) {
                    TickInk.right(g, "%", right, y, dim, shadow);
                }
                if (settings.units() != OverlayUnits.SHARE) {
                    TickInk.right(g, "ms", right - TickInk.valueWidth(settings.units())
                            + TickInk.valueWidth(OverlayUnits.MS), y, dim, shadow);
                }
            }
            y += ROW;
        }

        /** The tick as a dial with the server's speed in it, and beside it whose time it was. */
        private void dial(TickSummary summary, TickBoard.Budget spent, List<TickDial.Part> parts) {
            part();
            if (g != null) {
                double x = PAD + DIAL + 4.0;
                double middle = y + DIAL + 4.0;
                TickDial.draw(g, spent, x, middle, DIAL, 17.5, shadow);
                TickDial.speed(g, summary.one(), x, middle, 2.0f, dim, shadow);
                String time = TickInk.whole(spent.totalMs());
                int ink = TickInk.timeInk(spent.totalMs());
                if (parts.isEmpty()) {
                    TickInk.sized(g, time, BESIDE, y + 13, 2.0f, ink, shadow);
                    TickInk.text(g, "ms", BESIDE + TickInk.font().width(time) * 2 + 1, y + 20, dim, shadow);
                    TickInk.text(g, TickInk.tr("of_tick"), BESIDE, y + 33, PAD + inner - BESIDE, dim, shadow);
                } else {
                    TickInk.text(g, time, BESIDE, y + 3, ink, shadow);
                    int after = BESIDE + TickInk.font().width(time) + 4;
                    TickInk.text(g, TickInk.tr("of_tick"), after, y + 3, PAD + inner - after, dim, shadow);
                    for (int i = 0; i < 3; i++) {
                        share(parts.get(i), BESIDE, y + 18 + i * ROW);
                    }
                }
            }
            y += 54;
        }

        /** The same without the dial: one bar of the tick, and a row for each part of it. */
        private void shares(TickBoard.Budget spent, List<TickDial.Part> parts) {
            part();
            if (g != null) {
                double whole = Math.max(TickInk.TICK_MS, spent.totalMs());
                TickShapes.box(g, PAD, y, PAD + inner, y + 4.0, shadow ? 0x90081420 : 0x20FFFFFF);
                double at = PAD;
                for (TickDial.Part part : parts) {
                    double wide = part.hue() < 0 ? 0.0 : inner * part.ms() / whole;
                    if (wide >= 0.5) {
                        TickShapes.box(g, at, y, at + Math.max(0.5, wide - 0.5), y + 4.0,
                                TickInk.argb(0xFF, part.hue()));
                    }
                    at += wide;
                }
            }
            y += 9;
            for (TickDial.Part part : parts) {
                if (g != null) {
                    share(part, PAD, y);
                }
                y += ROW;
            }
        }

        private void share(TickDial.Part part, int x, int at) {
            int right = PAD + inner;
            if (part.hue() >= 0) {
                TickInk.swatch(g, x, at, part.hue());
            }
            TickInk.text(g, part.name(), x + 6, at, right - TickInk.valueWidth(settings.units()) - x - 4, soft, shadow);
            int ink = shadow ? TickInk.TEXT : part.ink();
            if (settings.units() != OverlayUnits.MS) {
                TickInk.right(g, Math.round(part.ms() * 100.0 / TickInk.TICK_MS) + "%", right, at,
                        settings.units() == OverlayUnits.BOTH ? dim : ink, shadow);
            }
            if (settings.units() != OverlayUnits.SHARE) {
                TickInk.right(g, TickInk.whole(part.ms()), right - TickInk.valueWidth(settings.units())
                        + TickInk.valueWidth(OverlayUnits.MS), at, ink, shadow);
            }
        }

        /** The last seconds tick by tick, with what its height and its width stand for at its right. */
        private void graph() {
            part();
            if (g != null) {
                var ticks = board.ticks(settings.graphSeconds());
                if (shadow) {
                    TickShapes.box(g, PAD, y, PAD + inner - 38, y + GRAPH, 0x90081420);
                }
                TickGraph.draw(g, ticks, TickGraph.slots(board, settings.graphSeconds()), PAD, y, inner - 38, GRAPH,
                        Double.NaN);
                TickInk.right(g, TickGraph.top(ticks) + " ms", PAD + inner, y, dim, shadow);
                TickInk.right(g, TickInk.tr("editor.seconds", settings.graphSeconds()).getString(), PAD + inner,
                        y + GRAPH - 8, dim, shadow);
            }
            y += GRAPH + 1;
        }

        private void systems() {
            List<TickBoard.Line> lines = board.systems(settings);
            part();
            columns(TickInk.tr("part.systems"));
            double most = 0.0;
            for (TickBoard.Line line : lines) {
                most = Math.max(most, line.ms());
            }
            for (TickBoard.Line line : lines) {
                row(TickInk.name(line), line.family(), null, line.ms(), most, TickInk.TEXT, line.pinned());
            }
            // What is not listed, so that the list adds up to the Voidcraft line above it.
            double rest = board.systemsRestMs(settings) + board.budget().map(TickBoard.Budget::otherMs).orElse(0.0);
            if (rest >= 0.005) {
                row(TickInk.tr("rest"), null, null, rest, 0.0, soft, false);
            }
        }

        private void ships() {
            List<TickBoard.ShipLine> lines = board.ships(settings.shipRows());
            part();
            columns(TickInk.tr("part.ships"));
            if (lines.isEmpty()) {
                line(TickInk.tr("no_ships"), soft);
                return;
            }
            double most = 0.0;
            for (TickBoard.ShipLine line : lines) {
                most = Math.max(most, line.ms());
            }
            for (TickBoard.ShipLine line : lines) {
                row(TickInk.ship(line.id(), line.name()), null, line.name(), line.ms(), most, TickInk.TEXT, false);
                if (settings.shipDetail() && !line.top().isEmpty()) {
                    top(line.top());
                }
            }
            int more = board.shipsUnlisted(settings.shipRows());
            if (more > 0) {
                row(TickInk.moreShips(more), null, null, board.shipsRestMs(settings.shipRows()), 0.0, soft,
                        false);
            }
        }

        /** What a ship spends her time on, as many of her costliest systems as fit whole on one line. */
        private void top(List<TickBoard.Line> systems) {
            if (g != null) {
                int x = PAD + INDENT;
                for (TickBoard.Line system : systems) {
                    String name = TickInk.name(system).getString() + " ";
                    String time = TickInk.ms(system.ms());
                    int width = TickInk.font().width(name + time);
                    if (x + width > PAD + inner) {
                        break;
                    }
                    TickInk.text(g, name, x, y, dim, shadow);
                    TickInk.text(g, time, x + TickInk.font().width(name), y, soft, shadow);
                    x += width + 8;
                }
            }
            y += ROW;
        }

        /** A picture, a name, its figures, and a line under them as long as its time. */
        private void row(Component name, SystemFamily family, String ship, double milliseconds, double most, int ink,
                boolean pinned) {
            if (g != null) {
                if (most > 0.0) {
                    if (shadow) {
                        TickShapes.box(g, PAD, y + 8.5, PAD + inner, y + 10.5, 0x90081420);
                    }
                    TickShapes.meter(g, PAD, y + 9.0, inner, milliseconds / most, TickInk.VOIDCRAFT);
                }
                if (pinned) {
                    TickInk.pin(g, PAD + 1.5, y + 0.5, TickInk.TEXT);
                } else if (family != null) {
                    if (shadow) {
                        SystemIcon.draw(g, family, PAD + 1.0, y, 1.0, 0xC0101820);
                    }
                    SystemIcon.draw(g, family, PAD, y - 1.0, 1.0, shadow ? TickInk.TEXT
                            : TickInk.argb(0xFF, TickInk.LIGHT));
                } else if (ship != null) {
                    ShipPicture.draw(g, ship, PAD - 1, y - 1, 16);
                }
                // A figure seldom fills its column; a long name may have what it leaves.
                int room = inner - INDENT - TickInk.valueWidth(settings.units()) + 4;
                TickInk.text(g, name, PAD + INDENT, y, room, ink, shadow);
                TickInk.value(g, milliseconds, settings.units(), PAD + inner, y, ink, shadow);
            }
            y += ROW;
        }

        private void stats(TickSummary summary) {
            part();
            line(TickInk.tr("part.stats"), dim);
            figure(TickInk.tr("stat.typical"), TickInk.whole(summary.p50() / 1000.0) + " ms", summary.p50());
            figure(TickInk.tr("stat.slow"), TickInk.whole(summary.p95() / 1000.0) + " ms", summary.p95());
            figure(TickInk.tr("stat.worst"), TickInk.whole(summary.max() / 1000.0) + " ms", summary.max());
            figure(TickInk.tr("stat.late"), summary.late() + " / " + summary.samples(), 0);
            board.overview().ifPresent(overview -> {
                if (overview.cpuUs() >= 0) {
                    figure(TickInk.tr("stat.cpu"), TickInk.whole(overview.cpuUs() / 1000.0) + " ms", 0);
                }
                figure(TickInk.tr("stat.gc"), TickInk.whole(overview.gcUs() / 1000.0) + " ms", 0);
            });
        }

        private void figure(Component name, String value, int micros) {
            if (g != null) {
                TickInk.text(g, name, PAD, y, inner - TickInk.font().width(value) - 6, soft, shadow);
                TickInk.right(g, value, PAD + inner, y, TickInk.timeInk(micros / 1000.0), shadow);
            }
            y += ROW;
        }
    }
}
