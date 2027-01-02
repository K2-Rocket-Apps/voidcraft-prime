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

    static final int WIDTH = 176;
    private static final int PAD = 7;
    private static final int INNER = WIDTH - 2 * PAD;
    private static final int ROW = 11;
    private static final int GAP = 6;
    private static final int GRAPH = 26;

    private OverlayPainter() {
    }

    /** Where the panel is this frame. */
    record View(float factor, int screenWidth, int screenHeight, int panelHeight, OverlaySettings.Box box) {

        /** Whether a point of the screen, in its own GUI pixels, is on the panel. */
        boolean holds(double x, double y) {
            double px = x / factor;
            double py = y / factor;
            return px >= box.x() && px < box.x() + box.width() && py >= box.y() && py < box.y() + box.height();
        }
    }

    static View view(ProfileHud owner) {
        var window = Minecraft.getInstance().getWindow();
        float factor = HudLayout.scale(window.getGuiScale());
        int width = (int) Math.floor(window.getGuiScaledWidth() / factor);
        int height = (int) Math.floor(window.getGuiScaledHeight() / factor);
        int panel = new Sheet(null, owner).lay();
        return new View(factor, width, height, panel, owner.settings().place(width, height, WIDTH, panel));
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
            TickInk.glass(g, 0, 0, WIDTH, view.panelHeight(), alpha, alpha / 6);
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
        private int y = PAD;
        private boolean any;

        Sheet(GuiGraphics g, ProfileHud owner) {
            this.g = g;
            board = owner.board();
            settings = owner.settings();
            state = owner.state();
            // Bare text over the world needs its shadow; on the glass it would only blur.
            shadow = settings.opacity() < 45;
        }

        int lay() {
            boolean known = board.summary().isPresent();
            if (state != TickBoard.State.LIVE || !known) {
                part();
                line(TickInk.tr(state.name().toLowerCase(java.util.Locale.ROOT)),
                        known ? TickInk.WARNING : TickInk.SOFT);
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
                    for (var wrapped : TickInk.font().split(TickInk.tr("limited"), INNER)) {
                        if (g != null) {
                            g.drawString(TickInk.font(), wrapped, PAD, y, TickInk.DIM, shadow);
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
                TickInk.text(g, text, PAD, y, INNER, ink, shadow);
            }
            y += ROW;
        }

        private void heading(Component text, String note) {
            if (g != null) {
                int room = note.isEmpty() ? 0 : TickInk.font().width(note) + 6;
                TickInk.text(g, text, PAD, y, INNER - room, TickInk.DIM, shadow);
                TickInk.right(g, note, PAD + INNER, y, TickInk.DIM, shadow);
            }
            y += ROW;
        }

        private void rate(TickSummary summary) {
            part();
            if (g != null) {
                // The budget's own smoothed total where there is one, so the two readings agree.
                double spent = board.budget().map(TickBoard.Budget::totalMs).orElse(summary.latest() / 1000.0);
                String ticks = TickInk.rate(summary.one());
                TickInk.sized(g, ticks, PAD, y, 1.5f, TickInk.rateInk(summary.one()), shadow);
                TickInk.text(g, TickInk.tr("tps"), PAD + 4 + TickInk.font().width(ticks) * 3 / 2, y + 4, 40,
                        TickInk.DIM, shadow);
                String time = TickInk.ms(spent);
                int right = PAD + INNER - 14;
                TickInk.right(g, "ms", PAD + INNER, y + 4, TickInk.DIM, shadow);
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
                BudgetBar.thin(g, spent, PAD, y, INNER, 5);
            }
            y += 10;
            if (named) {
                share(TickInk.tr("minecraft"), TickInk.MINECRAFT, spent.minecraftMs(), TickInk.TEXT);
                share(TickInk.tr("voidcraft"), TickInk.VOIDCRAFT, voidcraft, TickInk.TEXT);
            }
            boolean over = spent.totalMs() > TickInk.TICK_MS;
            share(TickInk.tr(over ? "over" : "free"), -1,
                    over ? spent.totalMs() - TickInk.TICK_MS : spent.freeMs(), over ? TickInk.CRITICAL : TickInk.SOFT);
        }

        private void share(Component name, int rgb, double milliseconds, int ink) {
            if (g != null) {
                if (rgb >= 0) {
                    TickInk.swatch(g, PAD, y + 1, rgb);
                }
                int room = INNER - 10 - TickInk.valueWidth(OverlayUnits.BOTH);
                TickInk.text(g, name, PAD + 9, y, room, TickInk.SOFT, shadow);
                TickInk.value(g, milliseconds, OverlayUnits.BOTH, PAD + INNER, y, ink, shadow);
            }
            y += ROW;
        }

        private void graph() {
            part();
            var ticks = board.ticks(settings.graphSeconds());
            heading(TickInk.tr("last", settings.graphSeconds()), TickGraph.top(ticks) + " ms");
            if (g != null) {
                TickGraph.draw(g, ticks, settings.graphSeconds() * 20, PAD, y, INNER, GRAPH, Double.NaN);
            }
            y += GRAPH + 2;
        }

        private void systems() {
            List<TickBoard.Line> lines = board.systems(settings);
            part();
            heading(TickInk.tr("part.systems"), "");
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
                row(TickInk.tr("rest"), rest, 0.0, TickInk.SOFT, false);
            }
        }

        private void ships() {
            List<TickBoard.ShipLine> lines = board.ships(settings.shipRows());
            part();
            heading(TickInk.tr("part.ships"), board.shipCount() > 0 ? Integer.toString(board.shipCount()) : "");
            if (lines.isEmpty()) {
                line(TickInk.tr("no_ships"), TickInk.SOFT);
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
                row(TickInk.tr("more_ships", more), board.shipsRestMs(settings.shipRows()), 0.0, TickInk.SOFT, false);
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
                    if (x + width > PAD + INNER) {
                        break;
                    }
                    TickInk.text(g, name, x, y, TickInk.DIM, shadow);
                    TickInk.text(g, time, x + TickInk.font().width(name), y, TickInk.SOFT, shadow);
                    x += width + 8;
                }
            }
            y += ROW;
        }

        private void row(Component name, double milliseconds, double most, int ink, boolean pinned) {
            if (g != null) {
                int indent = pinned ? 8 : 0;
                if (pinned) {
                    TickInk.pin(g, PAD, y + 0.5, TickInk.DIM);
                }
                int room = INNER - indent - TickInk.valueWidth(settings.units()) - 4;
                TickInk.text(g, name, PAD + indent, y, room, ink == TickInk.TEXT ? TickInk.SOFT : TickInk.DIM, shadow);
                TickInk.value(g, milliseconds, settings.units(), PAD + INNER, y, ink, shadow);
                if (most > 0.0) {
                    TickInk.measure(g, PAD, y + 9, INNER, milliseconds / most, TickInk.VOIDCRAFT);
                }
            }
            y += most > 0.0 ? ROW + 1 : ROW;
        }

        private void stats(TickSummary summary) {
            part();
            heading(TickInk.tr("part.stats"), "");
            figure(TickInk.tr("stat.typical"), TickInk.ms(summary.p50() / 1000.0) + " ms", summary.p50());
            figure(TickInk.tr("stat.slow"), TickInk.ms(summary.p95() / 1000.0) + " ms", summary.p95());
            figure(TickInk.tr("stat.worst"), TickInk.ms(summary.max() / 1000.0) + " ms", summary.max());
            figure(TickInk.tr("stat.late"), summary.late() + " / " + summary.samples(), 0);
            board.overview().ifPresent(overview -> {
                if (overview.cpuUs() >= 0) {
                    figure(TickInk.tr("stat.cpu"), TickInk.ms(overview.cpuUs() / 1000.0) + " ms", 0);
                }
                figure(TickInk.tr("stat.gc"), TickInk.ms(overview.gcUs() / 1000.0) + " ms", 0);
            });
        }

        private void figure(Component name, String value, int micros) {
            if (g != null) {
                TickInk.text(g, name, PAD, y, INNER - TickInk.font().width(value) - 6, TickInk.SOFT, shadow);
                TickInk.right(g, value, PAD + INNER, y, TickInk.timeInk(micros / 1000.0), shadow);
            }
            y += ROW;
        }
    }
}
