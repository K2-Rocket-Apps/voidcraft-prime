package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.adapter.fabric.bridge.BridgeStationBlockEntity;
import dev.voidcraft.adapter.fabric.bridge.WarpFollowWords;
import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.model.automation.EngagementPhase;
import dev.voidcraft.model.automation.WarpFollowMode;
import dev.voidcraft.model.automation.WarpFollowReport;
import dev.voidcraft.model.automation.WarpFollowStage;
import dev.voidcraft.model.automation.WarpFollowWhy;
import java.util.Locale;
import java.util.Optional;
import java.util.function.IntUnaryOperator;
import net.minecraft.network.chat.Component;

/**
 * Following a target through warp (ADR-0187 D18) on the Tactical consoles: on the classic one a line in ENGAGE ALL's
 * place at the head of the alert band, on the holographic one a card over the command bar with the four steps of it.
 * The band is short, so the line is; chat and the card say the server's whole sentence.
 */
final class WarpFollowLine {

    private static final String KEY = "voidcraft.tactical.follow.";
    /** The card's size and how far it stands off the command bar, the console's units. */
    static final int CARD_WIDTH = 330;
    static final int CARD_HEIGHT = 44;
    private static final int GAP = 6;

    /** What she does to follow, in order; the last is reached inside her bubble or at the end of her lane. */
    enum Step {
        CHARGE, CONFIRM, WARP, WITH_HER;

        String key() {
            return KEY + "step." + name().toLowerCase(Locale.ROOT);
        }
    }

    private WarpFollowLine() {
    }

    /** @return the report the console's status words carry */
    static WarpFollowReport read(IntUnaryOperator status) {
        return WarpFollowWords.read(status, BridgeStationBlockEntity.TAC_IDX_WARP_FOLLOW);
    }

    /**
     * Whether the follow is what the console should say of the automation now. While it follows, always; why it does
     * not, only once nothing is being fought, because the fight it went on with matters more.
     *
     * @param report the follow
     * @param phase ENGAGE ALL's own phase
     */
    static boolean leads(WarpFollowReport report, EngagementPhase phase) {
        return report.stage().holds() || report.stage() == WarpFollowStage.ENDED && phase != EngagementPhase.ENGAGING;
    }

    /** @return the short line, empty when there is nothing to say */
    static Optional<TacticalConsolePanel.EngageLine> line(WarpFollowReport report) {
        return report.stage() == WarpFollowStage.NONE ? Optional.empty()
                : Optional.of(new TacticalConsolePanel.EngageLine(text(report), state(report.stage())));
    }

    private static Component text(WarpFollowReport report) {
        if (report.stage() == WarpFollowStage.ENDED) {
            return Component.translatable(KEY + "ended", Component.translatable(whyKey(report.why())));
        }
        return Component.translatable(stageKey(report));
    }

    static String whyKey(WarpFollowWhy why) {
        return KEY + "why." + why.name().toLowerCase(Locale.ROOT);
    }

    static String stageKey(WarpFollowReport report) {
        boolean lane = report.mode() == WarpFollowMode.INTERCEPT || report.why() == WarpFollowWhy.NOT_FASTER
                || report.why() == WarpFollowWhy.CHASE_FAILED;
        return KEY + switch (report.stage()) {
            case ORDERED -> lane ? "ordered_lane" : "ordered";
            case CONFIRMING -> (report.flags() & WarpFollowReport.ENGINEERING) != 0 ? "engineering" : "confirming";
            case READY -> "ready";
            case IN_WARP -> lane ? "in_warp_lane" : "in_warp";
            case IN_HER_BUBBLE -> "in_her_bubble";
            case ARRIVED -> "arrived";
            case NONE, ENDED -> "ended";
        };
    }

    private static ConsoleState state(WarpFollowStage stage) {
        return switch (stage) {
            case ORDERED, CONFIRMING, READY, ARRIVED -> ConsoleState.WARNING;
            case IN_WARP -> ConsoleState.NORMAL;
            case IN_HER_BUBBLE -> ConsoleState.CRITICAL;
            case NONE, ENDED -> ConsoleState.DISABLED;
        };
    }

    /** @return how many of the steps are behind her; the one after them is in hand while the follow goes on */
    static int done(WarpFollowStage stage) {
        return switch (stage) {
            case NONE, ORDERED, ENDED -> 0;
            case CONFIRMING -> 1;
            case READY, IN_WARP -> 2;
            case ARRIVED -> 3;
            case IN_HER_BUBBLE -> 4;
        };
    }

    private static int hue(WarpFollowStage stage) {
        return switch (stage) {
            case ORDERED, CONFIRMING, READY, ARRIVED -> HoloPen.AMBER;
            case IN_WARP -> HoloPen.CYAN;
            case IN_HER_BUBBLE -> HoloPen.RED;
            case NONE, ENDED -> HoloPen.DIM;
        };
    }

    /**
     * The holographic console's card, over the middle of the command bar.
     *
     * @param f the console's frame
     * @param report what to show
     */
    static void card(TacticalHoloFrame f, WarpFollowReport report) {
        HoloPen pen = f.pen;
        int width = Math.min(CARD_WIDTH, f.layout.commands().w());
        double x = (f.layout.width() - width) / 2.0;
        double y = f.layout.commands().y() - GAP - CARD_HEIGHT;
        int hue = hue(report.stage());
        pen.panel(x, y, width, CARD_HEIGHT, null, hue);
        pen.fitted(text(report), x + width / 2.0, y + 6, width - 20, hue, HoloPen.CENTRE);
        if (report.stage() == WarpFollowStage.ENDED) {
            pen.captionFitted(Component.literal(report.why().text()), x + width / 2.0, y + 26, width - 20, HoloPen.TEXT,
                    HoloPen.CENTRE);
            return;
        }
        Step[] steps = Step.values();
        int done = done(report.stage());
        // The step in hand breathes; with reduced motion it stands half lit.
        double beat = f.config.motionReduced() ? 0.6 : 0.6 + 0.3 * Math.sin(f.nowMs / 1000.0 * 4.2);
        double cell = (width - 20.0 - 4 * (steps.length - 1)) / steps.length;
        for (int i = 0; i < steps.length; i++) {
            double at = x + 10 + i * (cell + 4);
            pen.additive();
            pen.rect(at, y + 22, at + cell, y + 25, hue, i < done ? 0.95 : i == done ? beat : 0.15);
            pen.captionFitted(Component.translatable(steps[i].key()), at + cell / 2, y + 30, (int) cell,
                    i <= done ? HoloPen.TEXT : HoloPen.DIM, HoloPen.CENTRE);
        }
    }
}
