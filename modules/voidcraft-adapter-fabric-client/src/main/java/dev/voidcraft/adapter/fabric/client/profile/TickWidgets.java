package dev.voidcraft.adapter.fabric.client.profile;

import dev.voidcraft.adapter.fabric.client.bridge.HoloChrome;
import java.util.function.BooleanSupplier;
import java.util.function.DoubleConsumer;
import java.util.function.DoubleFunction;
import java.util.function.Supplier;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.network.chat.Component;

/**
 * The controls of the overlay's editor and dashboard. Each one reads what it shows when it is drawn, so changing a
 * setting never means building the screen again. Keyboard focus, clicks and narration are vanilla's.
 */
final class TickWidgets {

    private TickWidgets() {
    }

    private static int edge(boolean lit) {
        return HoloChrome.argb(lit ? 0xE0 : 0x50, lit ? 0xCFEBFF : 0x9FB8CC);
    }

    /** A switch with its name beside it. */
    static final class Toggle extends AbstractButton {
        private final BooleanSupplier on;
        private final Runnable press;

        Toggle(int x, int y, int width, int height, Component name, BooleanSupplier on, Runnable press) {
            super(x, y, width, height, name);
            this.on = on;
            this.press = press;
        }

        @Override
        public void onPress() {
            press.run();
        }

        @Override
        protected void renderWidget(GuiGraphics g, int mouseX, int mouseY, float partial) {
            boolean lit = isHoveredOrFocused();
            boolean set = on.getAsBoolean();
            if (lit) {
                g.fill(getX() - 3, getY(), getX() + getWidth(), getY() + getHeight(), 0x16FFFFFF);
            }
            int top = getY() + (getHeight() - 9) / 2;
            int left = getX();
            g.fill(left + 1, top, left + 16, top + 9, HoloChrome.argb(set ? 0xFF : 0x30,
                    set ? 0x1F78AE : 0x9FB8CC));
            g.fill(left, top + 1, left + 17, top + 8, HoloChrome.argb(set ? 0xFF : 0x30, set ? 0x1F78AE : 0x9FB8CC));
            int knob = set ? left + 9 : left + 1;
            g.fill(knob, top + 1, knob + 7, top + 8, set ? 0xFFFFFFFF : 0xFF93A5B5);
            TickInk.text(g, getMessage(), left + 23, getY() + (getHeight() - 8) / 2, getWidth() - 24,
                    set ? TickInk.TEXT : TickInk.DIM, false);
        }

        @Override
        protected void updateWidgetNarration(NarrationElementOutput out) {
            defaultButtonNarrationText(out);
            out.add(net.minecraft.client.gui.narration.NarratedElementType.USAGE,
                    net.minecraft.network.chat.CommonComponents.optionStatus(on.getAsBoolean()));
        }
    }

    /** A plain key. It can be the chosen one of a row, and its name can change with what it would do. */
    static final class Key extends AbstractButton {
        private final Supplier<Component> name;
        private final BooleanSupplier chosen;
        private final Runnable press;

        Key(int x, int y, int width, int height, Supplier<Component> name, BooleanSupplier chosen, Runnable press) {
            super(x, y, width, height, name.get());
            this.name = name;
            this.chosen = chosen;
            this.press = press;
        }

        Key(int x, int y, int width, int height, Component name, Runnable press) {
            this(x, y, width, height, () -> name, () -> false, press);
        }

        @Override
        public void onPress() {
            press.run();
        }

        @Override
        protected void renderWidget(GuiGraphics g, int mouseX, int mouseY, float partial) {
            setMessage(name.get());
            boolean lit = active && isHoveredOrFocused();
            boolean set = chosen.getAsBoolean();
            int x = getX();
            int y = getY();
            int right = x + getWidth();
            int bottom = y + getHeight();
            TickShapes.down(g, x, y, right, bottom, set ? 0xFF2783BE : HoloChrome.argb(lit ? 0xFF : 0xC8, 0x1B3448),
                    set ? 0xFF175F92 : HoloChrome.argb(lit ? 0xFF : 0xC8, 0x12222F));
            TickShapes.box(g, x, y, right, y + 0.5, HoloChrome.argb(set || lit ? 0xFF : 0x60, TickInk.LIGHT));
            if (lit) {
                HoloChrome.outline(g, x, y, getWidth(), getHeight(), 0, edge(true));
            }
            Component fitted = TickInk.fit(getMessage(), getWidth() - 4);
            int ink = !active ? HoloChrome.argb(0x80, TickInk.DIM) : set || lit ? TickInk.TEXT : TickInk.SOFT;
            g.drawString(TickInk.font(), fitted, x + (getWidth() - TickInk.font().width(fitted) + 1) / 2,
                    y + (getHeight() - 8) / 2, ink, false);
        }

        @Override
        protected void updateWidgetNarration(NarrationElementOutput out) {
            defaultButtonNarrationText(out);
        }
    }

    /** A slider whose value takes effect while it is being dragged. */
    static final class Slide extends AbstractSliderButton {
        private final DoubleFunction<Component> label;
        private final DoubleConsumer change;

        Slide(int x, int y, int width, int height, double start, DoubleFunction<Component> label,
                DoubleConsumer change) {
            super(x, y, width, height, label.apply(start), Math.max(0.0, Math.min(1.0, start)));
            this.label = label;
            this.change = change;
        }

        /** Follows a value that was changed somewhere else, by the wheel or a corner. */
        void follow(double position) {
            value = Math.max(0.0, Math.min(1.0, position));
            updateMessage();
        }

        @Override
        protected void updateMessage() {
            setMessage(label.apply(value));
        }

        @Override
        protected void applyValue() {
            change.accept(value);
        }

        @Override
        public void renderWidget(GuiGraphics g, int mouseX, int mouseY, float partial) {
            boolean lit = isHoveredOrFocused();
            int x = getX();
            int y = getY();
            TickInk.text(g, getMessage(), x, y, getWidth(), lit ? TickInk.TEXT : TickInk.SOFT, false);
            int track = y + 12;
            int handle = x + (int) Math.round(value * (getWidth() - 4));
            g.fill(x, track, x + getWidth(), track + 2, 0x30CFE4F5);
            g.fill(x, track, handle + 2, track + 2, 0xFF2F9FE0);
            g.fill(handle, track - 3, handle + 4, track + 5, lit ? 0xFFFFFFFF : 0xFFD3E2EE);
        }
    }
}
