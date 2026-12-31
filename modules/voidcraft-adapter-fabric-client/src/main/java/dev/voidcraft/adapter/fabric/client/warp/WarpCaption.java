package dev.voidcraft.adapter.fabric.client.warp;

import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

/**
 * The Movie's two lines of words over the picture: who is who, and what comes next. A large title and a smaller line
 * under it, low in the middle and clear of the hotbar; a warning's title is red and beats. They ease in and out, and a
 * "Contact in 17 s" goes on counting.
 */
public final class WarpCaption {

    private static final Pattern CONTACT = Pattern.compile("(Contact in )(\\d{1,9})( s)");
    private static final double IN = 0.35;
    private static final double OUT = 0.6;
    /** The last text line ends this far above the bottom: over the hotbar, the bars and the action bar. */
    private static final int FOOT = 74;
    /** Through one's own eyes the title is this far from the top: under the warp strip, clear of chat and crosshair. */
    static final int HEAD = 50;
    /** As many failing checks as the strip lists. */
    static final int MOST_CHECKS = 4;
    private static final int LEADING = 11;
    private static final int WHITE = 0xF4F8FF;
    private static final int SOFT = 0xC4D2E6;
    private static final int RED = 0xFF5548;

    private WarpCaption() {
    }

    /**
     * Where the words go.
     *
     * @param scale how many times the title is enlarged
     * @param titleTop the title's top
     * @param lineTop the first small line's top
     */
    record Layout(float scale, int titleTop, int lineTop) {

        /** @param head where the title starts, near the top of the screen; 0 for the screen's foot */
        static Layout of(int width, int height, int titleWidth, int lines, int head) {
            // Pushed down by a long strip, the title is small, so that the words still end over the crosshair.
            float scale = Math.min(head > HEAD ? 1f : 2f, 0.9f * width / Math.max(1, titleWidth));
            if (head > 0) {
                return new Layout(scale, head, head + 5 + Math.round(9 * scale));
            }
            int lineTop = height - FOOT - lines * LEADING;
            return new Layout(scale, lineTop - 5 - Math.round(9 * scale), lineTop);
        }
    }

    /**
     * Where the title starts through one's own eyes: under whatever the warp strip has up just now.
     *
     * @param strip whether the strip is drawn
     * @param sensors whether it has the line of her sensors
     * @param failing how many of the drive's checks fail
     * @return pixels from the top
     */
    static int head(boolean strip, boolean sensors, int failing) {
        return !strip ? HEAD : Math.max(HEAD, Math.max(sensors ? 54 : 0,
                failing > 0 ? 43 + 10 * Math.min(MOST_CHECKS, failing) : 0));
    }

    /**
     * How much of the words shows.
     *
     * @param age seconds since they came
     * @param left seconds until they go
     * @return 0 to 1
     */
    static double shown(double age, double left) {
        double in = Math.min(1, Math.max(0, age / IN));
        double out = Math.min(1, Math.max(0, left / OUT));
        return in * in * (3 - 2 * in) * out;
    }

    /**
     * The second line as it stands now.
     *
     * @param line what the server said
     * @param age seconds since it said so
     * @return the same, its seconds to contact counted down and never under one
     */
    static String counted(String line, double age) {
        Matcher m = CONTACT.matcher(line);
        if (!m.find()) {
            return line;
        }
        long left = Math.max(1, Long.parseLong(m.group(2)) - (long) Math.max(0, age));
        return line.substring(0, m.start()) + m.group(1) + left + m.group(3) + line.substring(m.end());
    }

    /**
     * The warning that stands while a ship closes on her, with nothing else saying it.
     *
     * @param alert what the crew are warned of, if anything
     * @param told whether a scenario's own words are up, which say the same
     * @return the one to draw; a breach has the ship's own alert
     */
    static Optional<WarpBreachAlert> closing(Optional<WarpBreachAlert> alert, boolean told) {
        return told ? Optional.empty() : alert.filter(a -> a.kind() == WarpBreachAlert.Kind.CLOSING);
    }

    /** @return seconds since the warning of a ship closing came up: it is told 17 s before her tear */
    static double age(WarpBreachAlert alert) {
        return Math.max(0, 17 - alert.contactTicks() / 20.0);
    }

    /** @return seconds it still has: until her tear, and no end in sight while that waits for its ground */
    static double left(WarpBreachAlert alert) {
        return alert.held() ? OUT : alert.contactTicks() / 20.0;
    }

    /**
     * Draws the words.
     *
     * @param graphics the HUD's graphics
     * @param font the game's font
     * @param title the first line
     * @param line the second, empty when there is none
     * @param warning whether it is a warning
     * @param age seconds since they came
     * @param left seconds until they go
     * @param head where the title starts through one's own eyes ({@link #head}); 0 for the foot of the Movie's picture
     * @param still whether motion is reduced
     */
    static void draw(GuiGraphics graphics, Font font, String title, String line, boolean warning, double age,
            double left, int head, boolean still) {
        double shown = shown(age, left);
        int alpha = (int) Math.round(255 * shown);
        // The font draws anything under 4 as opaque.
        if (alpha < 4) {
            return;
        }
        int width = graphics.guiWidth();
        int height = graphics.guiHeight();
        List<FormattedCharSequence> small = line.isEmpty() ? List.of()
                : font.split(Component.literal(counted(line, age)), Math.min(360, width * 7 / 10));
        Layout at = Layout.of(width, height, font.width(title), small.size(), head);
        int shade = (int) Math.round(120 * shown) << 24;
        int bottom = at.lineTop() + small.size() * LEADING;
        int middle = (at.titleTop() + bottom) / 2;
        graphics.fillGradient(0, at.titleTop() - 14, width, middle, 0, shade);
        graphics.fillGradient(0, middle, width, bottom + 12, shade, 0);
        double beat = warning && !still ? 0.78 + 0.22 * Math.cos(age * 6.5) : 1;
        int titleAlpha = Math.max(4, (int) Math.round(alpha * beat));
        float rise = still ? 0 : (float) (6 * (1 - Math.min(1, age / IN)));
        graphics.pose().pushPose();
        graphics.pose().translate(width / 2f, at.titleTop() + rise, 0);
        graphics.pose().scale(at.scale(), at.scale(), 1);
        graphics.drawString(font, title, -font.width(title) / 2, 0, titleAlpha << 24 | (warning ? RED : WHITE), true);
        graphics.pose().popPose();
        int y = at.lineTop();
        for (FormattedCharSequence each : small) {
            graphics.drawString(font, each, (width - font.width(each)) / 2, y, alpha << 24 | SOFT, true);
            y += LEADING;
        }
    }
}
