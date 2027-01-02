package dev.voidcraft.adapter.fabric.client.profile;

import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.fabric.client.bridge.HoloChrome;
import dev.voidcraft.client.profile.SystemFamily;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.Util;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

/**
 * Voidcraft's part of the tick laid out across the page, one block for each group of systems, ship or step. A block is
 * as wide as its time, apart from the little that every block gets so that its picture can be seen and it can be
 * clicked. When it is first shown, the strip opens out of the place it stands for.
 */
final class SliceStrip {

    /**
     * One block. Blocks with the same key are the same thing from one frame to the next. At most one of {@code icon},
     * {@code ship} and {@code step} stands before the name; a block with none of them is time that has no owner.
     *
     * @param brief the name for a block that is too narrow for the whole of it
     */
    record Slice(Object key, Component name, Component brief, double ms, SystemFamily icon, String ship, String step,
            boolean chosen, Runnable press) {

        static Slice family(SystemFamily family, double ms, boolean chosen, Runnable press) {
            return new Slice(family, TickInk.name(family), TickInk.brief(family), ms, family, null, null, chosen,
                    press);
        }

        static Slice ship(int id, Component name, String named, double ms, boolean chosen, Runnable press) {
            return new Slice(id, name, name, ms, null, named, null, chosen, press);
        }

        static Slice step(int number, Component name, double ms) {
            return new Slice(number, name, name, ms, null, null, Integer.toString(number), false, null);
        }

        static Slice rest(Component name, Component brief, double ms) {
            return new Slice("rest " + name.getString(), name, brief, ms, null, null, null, false, null);
        }

        boolean plain() {
            return icon == null && ship == null && step == null;
        }
    }

    private static final class Place {
        /** Its width in a strip that is fully open. */
        private double share;
        private double x;
        private double width;

        Place(double share) {
            this.share = share;
        }
    }

    /** How long a change takes to get most of the way, in milliseconds. */
    private static final double EASE = 90.0;
    /** What every block gets before the rest of the strip is shared out by time. */
    private static final double LEAST = 24.0;
    private static final double PLAIN = 8.0;

    private final Map<Object, Place> places = new HashMap<>();
    private List<Slice> slices = List.of();
    private long drawn;
    /** How far open the strip is, from 0 to 1. */
    private double spread;
    private double top;
    private double height;

    /** Empties it, so that it opens again when it is next drawn. */
    void shut() {
        places.clear();
        slices = List.of();
    }

    /**
     * @param fromLeft where the strip opens from
     * @param fromRight the other side of that place
     */
    void lay(List<Slice> now, double x, double y, double width, double tall, double fromLeft, double fromRight) {
        long time = Util.getMillis();
        double step = AccessibilityHolder.get().motionReduced() ? 1.0
                : 1.0 - Math.exp(-Math.min(250, time - drawn) / EASE);
        drawn = time;
        slices = now;
        top = y;
        height = tall;
        boolean opening = places.isEmpty();
        spread = opening ? 0.0 : spread + (1.0 - spread) * step;
        double total = 0.0;
        double floor = 0.0;
        for (Slice slice : now) {
            total += slice.ms();
            floor += slice.plain() ? PLAIN : LEAST;
        }
        // However many there are, at least two fifths of the strip goes by time.
        double squeeze = Math.min(1.0, width * 0.6 / Math.max(1.0, floor));
        double free = width - floor * squeeze;
        double sum = 0.0;
        Set<Object> kept = new HashSet<>();
        for (Slice slice : now) {
            double wide = (slice.plain() ? PLAIN : LEAST) * squeeze
                    + (total > 0.0 ? free * slice.ms() / total : free / now.size());
            kept.add(slice.key());
            Place place = places.computeIfAbsent(slice.key(), key -> new Place(opening ? wide : 0.0));
            place.share += (wide - place.share) * step;
            sum += place.share;
        }
        places.keySet().retainAll(kept);
        // Side by side at every moment: the blocks change their widths, and the strip as a whole opens.
        double left = fromLeft + (x - fromLeft) * spread;
        double scale = (fromRight - fromLeft + (width - (fromRight - fromLeft)) * spread) / Math.max(1.0, sum);
        for (Slice slice : now) {
            Place place = places.get(slice.key());
            place.x = left;
            place.width = place.share * scale;
            left += place.width;
        }
    }

    Slice at(double mouseX, double mouseY) {
        if (mouseY >= top && mouseY < top + height) {
            for (Slice slice : slices) {
                Place place = places.get(slice.key());
                if (place != null && mouseX >= place.x && mouseX < place.x + place.width) {
                    return slice;
                }
            }
        }
        return null;
    }

    /** The block after the chosen one, or before it; the first when none is chosen. */
    Slice beside(int step) {
        int chosen = -1;
        for (int i = 0; i < slices.size(); i++) {
            if (slices.get(i).chosen()) {
                chosen = i;
            }
        }
        for (int i = chosen < 0 && step < 0 ? 0 : chosen + step; i >= 0 && i < slices.size(); i += step) {
            if (slices.get(i).press() != null) {
                return slices.get(i);
            }
        }
        return null;
    }

    /** The left and right side of the chosen block, or {@code null}. */
    double[] chosen() {
        for (Slice slice : slices) {
            Place place = places.get(slice.key());
            if (slice.chosen() && place != null) {
                return new double[] {place.x, place.x + Math.max(1.0, place.width - 1.0)};
            }
        }
        return null;
    }

    void draw(GuiGraphics g, double mouseX, double mouseY) {
        double most = 0.0;
        for (Slice slice : slices) {
            most = Math.max(most, slice.ms());
        }
        Slice hovered = at(mouseX, mouseY);
        for (Slice slice : slices) {
            Place place = places.get(slice.key());
            block(g, slice, place.x, Math.max(1.0, place.width - 1.0), most, slice == hovered);
        }
    }

    private void block(GuiGraphics g, Slice slice, double x, double width, double most, boolean lit) {
        boolean plain = slice.plain();
        // The costlier, the brighter: one hue, because all of it is Voidcraft's time.
        double heat = most > 0.0 ? Math.pow(slice.ms() / most, 0.6) : 0.0;
        int over = slice.chosen() ? 0xFF2A8BC9 : TickInk.argb((int) (0x70 + 0x8F * heat), plain ? 0x2B4355 : 0x1A5E8C);
        int under = slice.chosen() ? 0xFF155E92 : TickInk.argb((int) (0x70 + 0x8F * heat), plain ? 0x1B2E3D : 0x0E3853);
        TickShapes.down(g, x, top, x + width, top + height, over, under);
        if (lit && slice.press() != null && !slice.chosen()) {
            TickShapes.box(g, x, top, x + width, top + height, 0x28FFFFFF);
        }
        TickShapes.box(g, x, top, x + width, top + 1.0, TickInk.argb(slice.chosen() || lit ? 0xFF : 0xB0,
                slice.chosen() || lit ? HoloChrome.hot(TickInk.VOIDCRAFT, 0.7) : plain ? 0x5B7688 : TickInk.VOIDCRAFT));
        String figure = TickInk.ms(slice.ms());
        int figureWidth = TickInk.font().width(figure);
        boolean tall = height >= 30.0;
        double line = tall ? top + 6.0 : top + (height - 8.0) / 2.0 + 0.5;
        double pad = width < 20.0 ? Math.max(0.0, (width - SystemIcon.SIZE) / 2.0) : 4.0;
        double text = x + pad;
        int ink = slice.chosen() ? 0xFFFFFFFF : 0xFFB5E3FF;
        if (slice.icon() != null) {
            if (width >= SystemIcon.SIZE) {
                SystemIcon.draw(g, slice.icon(), x + pad, line - 0.5, 1.0, ink);
            }
            text += SystemIcon.SIZE + 3.0;
        } else if (slice.ship() != null && width >= 30.0) {
            if (ShipPicture.draw(g, slice.ship(), (int) Math.round(x + 2.0), (int) Math.round(line - 4.0), 26)) {
                text += 26.0;
            }
        } else if (slice.step() != null) {
            TickInk.text(g, slice.step(), (int) Math.round(x + pad), (int) line, ink, false);
            text += TickInk.font().width(slice.step()) + 3.0;
        }
        boolean beside = text + figureWidth + 1.0 <= x + width;
        if (beside) {
            TickInk.right(g, figure, (int) Math.floor(x + width - 1.0), (int) line, TickInk.TEXT, false);
        }
        if (!tall) {
            return;
        }
        // The time goes before the name: the picture says what it is, and nothing else says what it costs.
        int below = (int) (top + height - 12.0);
        if (!beside && figureWidth + 2.0 <= width) {
            TickInk.text(g, figure, (int) Math.round(x + Math.max(1.0, Math.min(5.0, (width - figureWidth) / 2.0))),
                    below, TickInk.TEXT, false);
            return;
        }
        Component name = TickInk.font().width(slice.name()) + 5.0 <= width ? slice.name() : slice.brief();
        if (TickInk.font().width(name) + 3.0 <= width) {
            g.drawString(TickInk.font(), name, (int) Math.round(x + 4.0), below,
                    slice.chosen() ? TickInk.TEXT : TickInk.SOFT, false);
        }
    }
}
