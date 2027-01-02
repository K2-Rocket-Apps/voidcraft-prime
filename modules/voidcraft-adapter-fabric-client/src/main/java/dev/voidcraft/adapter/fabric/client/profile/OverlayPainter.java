package dev.voidcraft.adapter.fabric.client.profile;

import dev.voidcraft.adapter.fabric.client.bridge.HoloChrome;
import dev.voidcraft.adapter.fabric.client.sensor.HudLayout;
import dev.voidcraft.client.profile.OverlayPart;
import dev.voidcraft.client.profile.OverlaySettings;
import dev.voidcraft.client.profile.OverlayUnits;
import dev.voidcraft.client.profile.TickBoard;
import dev.voidcraft.contract.profile.TickSummary;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

/**
 * The performance overlay: one quiet panel of the parts its viewer picked, in the order they read, from the tick as a
 * whole down to one ship. Nothing on it moves, blinks or glows; a figure changes colour only when the tick runs out.
 *
 * <p>Like the rest of the HUD (ADR-0094) it is never drawn larger than it is at GUI scale 2, times the viewer's own
 * size. Places and sizes here are in that HUD's pixels, which {@link View#factor} turns into the screen's.
 */
final class OverlayPainter {

    private static final int PAD = 6;
    private static final int ROW = 11;
    private static final int GAP = 5;
    private static final int GRAPH = 20;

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
        return settings.units() == OverlayUnits.BOTH ? 190 : 160;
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
            TickInk.glass(g, 0, 0, view.panelWidth(), view.panelHeight(), alpha, alpha / 6);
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
                if (settings.shows(OverlayPart.RATE)) {
                    rate(summary);
                }
                if (settings.shows(OverlayPart.BUDGET)) {
                    budget();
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

        private void heading(Component text, String note) {
            if (g != null) {
                int room = note.isEmpty() ? 0 : TickInk.font().width(note) + 6;
                TickInk.text(g, text, PAD, y, inner - room, dim, shadow);
                TickInk.right(g, note, PAD + inner, y, dim, shadow);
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
            y += ROW + 1;
        }

        private void rate(TickSummary summary) {
            part();
            if (g != null) {
                // The budget's own smoothed total where there is one, so the two readings agree.
                double spent = board.budget().map(TickBoard.Budget::totalMs).orElse(summary.latest() / 1000.0);
                String ticks = TickInk.rate(summary.one());
                TickInk.sized(g, ticks, PAD, y, 1.5f, TickInk.rateInk(summary.one()), shadow);
                TickInk.text(g, TickInk.tr("tps"), PAD + 4 + TickInk.font().width(ticks) * 3 / 2, y + 4, 40,
                        dim, shadow);
                String time = TickInk.whole(spent);
                int right = PAD + inner - 14;
                TickInk.right(g, "ms", PAD + inner, y + 4, dim, shadow);
                TickInk.sized(g, time, right - TickInk.font().width(time) * 1.5, y, 1.5f, TickInk.timeInk(spent),
                        shadow);
            }
            y += 14;
        }

        private void budget() {
            var budget = board.budget();
            if (budget.isEmpty()) {
                return;
            }
            part();
            TickBoard.Budget spent = budget.get();
            double voidcraft = spent.voidcraftMs() + spent.otherMs();
            boolean named = spent.minecraftMs() + voidcraft > 0.0;
            if (g != null) {
                BudgetBar.draw(g, spent, PAD, y, inner, 5);
            }
            y += 10;
            if (named) {
                share(TickInk.tr("minecraft"), TickInk.MINECRAFT, spent.minecraftMs(), TickInk.TEXT);
                share(TickInk.tr("voidcraft"), TickInk.VOIDCRAFT, voidcraft, TickInk.TEXT);
            }
            boolean over = spent.totalMs() > TickInk.TICK_MS;
            share(TickInk.tr(over ? "over" : "free"), -1,
                    over ? spent.totalMs() - TickInk.TICK_MS : spent.freeMs(), over ? TickInk.CRITICAL : soft);
        }

        private void share(Component name, int rgb, double milliseconds, int ink) {
            if (g != null) {
                if (rgb >= 0) {
                    TickInk.swatch(g, PAD, y + 1, rgb);
                }
                int right = PAD + inner;
                int unit = right - 30;
                TickInk.text(g, name, PAD + 9, y, inner - 9 - 72, soft, shadow);
                TickInk.right(g, Math.round(milliseconds * 100.0 / TickInk.TICK_MS) + "%", right, y, dim,
                        shadow);
                TickInk.right(g, "ms", unit, y, dim, shadow);
                TickInk.right(g, TickInk.whole(milliseconds), unit - 14, y, ink, shadow);
            }
            y += ROW;
        }

        private void graph() {
            part();
            var ticks = board.ticks(settings.graphSeconds());
            heading(TickInk.tr("last", settings.graphSeconds()), TickGraph.top(ticks) + " ms");
            if (g != null) {
                TickGraph.draw(g, ticks, TickGraph.slots(board, settings.graphSeconds()), PAD, y, inner, GRAPH,
                        Double.NaN);
            }
            y += GRAPH + 2;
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
                row(TickInk.name(line), line.ms(), most, TickInk.TEXT, line.pinned());
            }
            // What is not listed, so that the list adds up to the Voidcraft line above it.
            double rest = board.systemsRestMs(settings) + board.budget().map(TickBoard.Budget::otherMs).orElse(0.0);
            if (rest >= 0.005) {
                row(TickInk.tr("rest"), rest, 0.0, soft, false);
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
                row(TickInk.ship(line.id(), line.name()), line.ms(), most, TickInk.TEXT, false);
                if (settings.shipDetail() && !line.top().isEmpty()) {
                    top(line.top());
                }
            }
            int more = board.shipCount() - lines.size();
            if (more > 0) {
                row(TickInk.tr("more_ships", more), board.shipsRestMs(settings.shipRows()), 0.0, soft, false);
            }
        }

        /** What a ship spends her time on, as many of her costliest systems as fit whole on one line. */
        private void top(List<TickBoard.Line> systems) {
            if (g != null) {
                int x = PAD + 5;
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

        private void row(Component name, double milliseconds, double most, int ink, boolean pinned) {
            if (g != null) {
                if (most > 0.0) {
                    TickInk.measure(g, PAD - 3, y - 1.5, inner + 6, ROW - 1, milliseconds / most);
                }
                int indent = pinned ? 8 : 0;
                if (pinned) {
                    TickInk.pin(g, PAD, y + 0.5, soft);
                }
                int room = inner - indent - TickInk.valueWidth(settings.units()) - 4;
                TickInk.text(g, name, PAD + indent, y, room, ink, shadow);
                TickInk.value(g, milliseconds, settings.units(), PAD + inner, y, ink, shadow);
            }
            y += ROW;
        }

        private void stats(TickSummary summary) {
            part();
            heading(TickInk.tr("part.stats"), "");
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
