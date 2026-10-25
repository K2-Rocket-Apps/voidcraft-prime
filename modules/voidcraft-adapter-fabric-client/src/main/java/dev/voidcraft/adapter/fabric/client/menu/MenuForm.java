package dev.voidcraft.adapter.fabric.client.menu;

import dev.voidcraft.adapter.fabric.client.bridge.HoloButton;
import dev.voidcraft.adapter.fabric.client.bridge.HoloChrome;
import dev.voidcraft.client.menu.Box;
import dev.voidcraft.client.menu.VoidcraftMenuLayout;
import java.util.ArrayList;
import java.util.List;
import java.util.function.DoubleSupplier;
import java.util.function.Function;
import java.util.function.IntSupplier;
import java.util.function.Supplier;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;

/**
 * One page of the Voidcraft menu as it is built: a column of rows, top to bottom, in page pixels (0 is the top of the
 * scrolling column). A page asks for rows, a label and its control, a paragraph, a line that changes while it is
 * shown, a progress bar, a card around a group of rows, and the form decides where each goes from
 * {@link VoidcraftMenuLayout}. Text is wrapped here, once, rather than every frame.
 *
 * <p>The form only places things. {@link VoidcraftMenuScreen} draws them, scrolled, and clips them to the column.
 */
final class MenuForm {

    /** The colour of a row's label. */
    static final int LABEL = 0xFFD7E6F0;

    /** The colour of explanatory text. */
    static final int NOTE = 0xFF94A8B6;

    /** The colour of ordinary text. */
    static final int TEXT = 0xFFEAF6FF;

    /** A good outcome. */
    static final int GOOD = 0xFF7CE38B;

    /** Something to look at. */
    static final int WARN = 0xFFFFC266;

    /** Something that failed. */
    static final int BAD = 0xFFFF7A6B;

    /** The card padding. */
    private static final int CARD_INSET = 8;

    /** A drawn piece of the page. */
    sealed interface Element permits Line, Live, Cap, Bar, Card, Rule {
    }

    /** A key cap read every frame: a small framed label, such as the key a binding is bound to. */
    record Cap(int y, int x, int maxWidth, Supplier<Component> text, IntSupplier argb) implements Element {
    }

    /** A line of text, wrapped already. */
    record Line(int y, int x, int maxWidth, String text, int argb, boolean glow) implements Element {
    }

    /** A line that is read again every frame, fitted to its width; {@code lines} rows are kept for it. */
    record Live(int y, int x, int maxWidth, int lines, Supplier<Component> text, IntSupplier argb)
            implements Element {
    }

    /** A progress bar, read every frame. */
    record Bar(int y, int x, int width, DoubleSupplier fraction, IntSupplier argb) implements Element {
    }

    /** A card around rows, with its label in its tab. */
    record Card(int top, int bottom, int x, int width, Component label, int accent) implements Element {
    }

    /** A lit rule under a heading. */
    record Rule(int y, int x, int width, int accent) implements Element {
    }

    /** A control and its place on the page. */
    record Placed(AbstractWidget widget, int y) {
    }

    private final Font font;
    private final VoidcraftMenuLayout layout;
    private final List<Element> elements = new ArrayList<>();
    private final List<Placed> widgets = new ArrayList<>();
    private int y;
    private int inset;

    MenuForm(Font font, VoidcraftMenuLayout layout) {
        this.font = font;
        this.layout = layout;
        this.y = 2;
    }

    /** @return the font */
    Font font() {
        return font;
    }

    /** @return what the page drew, in order */
    List<Element> elements() {
        return List.copyOf(elements);
    }

    /** @return the page's controls, in order: the order the keyboard visits them */
    List<Placed> widgets() {
        return List.copyOf(widgets);
    }

    /** @return how tall the page is */
    int height() {
        return y + 4;
    }

    private int left() {
        return layout.content().x() + inset;
    }

    private int fullWidth() {
        return layout.content().width() - 2 * inset;
    }

    private int labelWidth() {
        return layout.stacked() ? fullWidth() : layout.labelWidth() - inset;
    }

    private int controlX() {
        return layout.stacked() ? left() : layout.controlX();
    }

    private int controlWidth() {
        return layout.stacked() ? fullWidth() : layout.controlWidth() - inset;
    }

    /**
     * The page's title, with a lit rule under it.
     *
     * @param title the title
     * @param subtitle a line saying what the page is for
     */
    void heading(Component title, Component subtitle) {
        elements.add(new Line(y, left(), fullWidth(), title.getString(), HoloChrome.argb(0xFF,
                HoloChrome.hot(HoloChrome.CYAN, 0.3)), true));
        elements.add(new Rule(y + 11, left(), fullWidth(), HoloChrome.CYAN));
        y += 16;
        paragraph(subtitle, NOTE);
        y += 2;
    }

    /**
     * Rows inside a card.
     *
     * @param label the card's label
     * @param body builds the rows
     */
    void card(Component label, Runnable body) {
        int top = y + 5;
        int x = left();
        int width = fullWidth();
        y = top + 10;
        inset += CARD_INSET;
        body.run();
        inset -= CARD_INSET;
        int bottom = y + 1;
        elements.add(new Card(top, bottom, x, width, label, HoloChrome.CYAN));
        y = bottom + 6;
    }

    /**
     * Wrapped text across the column.
     *
     * @param text the text
     * @param argb its colour
     */
    void paragraph(Component text, int argb) {
        paragraph(text.getString(), argb);
    }

    /**
     * Wrapped text across the column.
     *
     * @param text the text
     * @param argb its colour
     */
    void paragraph(String text, int argb) {
        for (String line : UiText.wrap(font, text, fullWidth())) {
            elements.add(new Line(y, left(), fullWidth(), line, argb, false));
            y += VoidcraftMenuLayout.LINE_HEIGHT;
        }
        y += 3;
    }

    /**
     * Wrapped text under the row before it, across the column: what a switch does.
     *
     * @param text the text
     */
    void help(Component text) {
        y -= VoidcraftMenuLayout.ROW_GAP - 2;
        for (String line : UiText.wrap(font, text.getString(), fullWidth())) {
            elements.add(new Line(y, left(), fullWidth(), line, NOTE, false));
            y += VoidcraftMenuLayout.LINE_HEIGHT;
        }
        y += VoidcraftMenuLayout.ROW_GAP + 1;
    }

    /**
     * A file a download would fetch: its name, then its size, source and licence under it.
     *
     * @param name the file's name
     * @param about its size, source and licence, in one line
     */
    void file(String name, String about) {
        entry(name, TEXT, List.of(about));
    }

    /**
     * A bulleted entry: a title, then lines under it, such as a graphics adapter and what was decided for it.
     *
     * @param title the title
     * @param titleArgb the title's colour
     * @param lines the lines under it, in {@link #NOTE}'s colour
     */
    void entry(String title, int titleArgb, List<String> lines) {
        int indent = 8;
        elements.add(new Line(y, left(), fullWidth(), "•", titleArgb, false));
        for (String line : UiText.wrap(font, title, fullWidth() - indent)) {
            elements.add(new Line(y, left() + indent, fullWidth() - indent, line, titleArgb, false));
            y += VoidcraftMenuLayout.LINE_HEIGHT;
        }
        for (String about : lines) {
            for (String line : UiText.wrap(font, about, fullWidth() - indent)) {
                elements.add(new Line(y, left() + indent, fullWidth() - indent, line, NOTE, false));
                y += VoidcraftMenuLayout.LINE_HEIGHT;
            }
        }
        y += 3;
    }

    /**
     * A small key that opens what lies behind a headline (everything a check or a failure said, one fact a line), and
     * those lines under it while it is open. Nothing is drawn when there is nothing to show.
     *
     * @param open whether it is open
     * @param toggle opens or closes it
     * @param lines what it shows
     */
    void details(boolean open, Runnable toggle, List<String> lines) {
        if (lines.isEmpty()) {
            return;
        }
        Component label = Component.translatable(open ? "screen.voidcraft.menu.details.hide"
                : "screen.voidcraft.menu.details.show");
        int width = Math.min(fullWidth(), Math.max(84, font.width(label) + 16));
        int top = y;
        widgets.add(new Placed(HoloButton.holo(label, button -> toggle.run()).bounds(left(), top, width, 14).build(),
                top));
        y += 14 + 3;
        if (open) {
            int indent = 6;
            for (String detail : lines) {
                for (String line : UiText.wrap(font, detail, fullWidth() - indent)) {
                    elements.add(new Line(y, left() + indent, fullWidth() - indent, line, NOTE, false));
                    y += VoidcraftMenuLayout.LINE_HEIGHT;
                }
            }
            y += 4;
        }
    }

    /**
     * A label and its control.
     *
     * @param label the label
     * @param make makes the control in the bounds it is given
     * @param <T> the control
     * @return the control
     */
    <T extends AbstractWidget> T row(Component label, Function<Box, T> make) {
        int top = labelled(label);
        T widget = make.apply(new Box(controlX(), top, controlWidth(), VoidcraftMenuLayout.CONTROL_HEIGHT));
        widgets.add(new Placed(widget, top));
        y = Math.max(y, top + VoidcraftMenuLayout.CONTROL_HEIGHT) + VoidcraftMenuLayout.ROW_GAP;
        return widget;
    }

    /**
     * A label and a row of keys sharing the control column.
     *
     * @param label the label, or null for none
     * @param makers makes each key in the bounds it is given
     * @return the keys, left to right
     */
    @SafeVarargs
    final List<AbstractWidget> keys(Component label, Function<Box, ? extends AbstractWidget>... makers) {
        int top = label == null ? y : labelled(label);
        int x = label == null ? left() : controlX();
        int width = label == null ? fullWidth() : controlWidth();
        int gap = 4;
        List<AbstractWidget> made = new ArrayList<>();
        for (Function<Box, ? extends AbstractWidget> maker : makers) {
            made.add(maker.apply(new Box(x, top, width, VoidcraftMenuLayout.CONTROL_HEIGHT)));
        }
        // As many to a row as keep every label whole: three across, then two, then one under another.
        int columns = made.size();
        while (columns > 1) {
            int each = (width - gap * (columns - 1)) / columns;
            if (made.stream().allMatch(widget -> font.width(widget.getMessage()) <= each - 6)) {
                break;
            }
            columns--;
        }
        int each = (width - gap * (columns - 1)) / columns;
        for (int index = 0; index < made.size(); index++) {
            AbstractWidget widget = made.get(index);
            int rowTop = top + index / columns * (VoidcraftMenuLayout.CONTROL_HEIGHT + gap);
            widget.setX(x + index % columns * (each + gap));
            widget.setWidth(each);
            widget.setY(rowTop);
            widgets.add(new Placed(widget, rowTop));
        }
        int rows = (made.size() + columns - 1) / columns;
        y = Math.max(y, top + rows * (VoidcraftMenuLayout.CONTROL_HEIGHT + gap) - gap) + VoidcraftMenuLayout.ROW_GAP;
        return made;
    }

    /**
     * A control as wide as the column.
     *
     * @param make makes the control in the bounds it is given
     * @param <T> the control
     * @return the control
     */
    <T extends AbstractWidget> T wide(Function<Box, T> make) {
        T widget = make.apply(new Box(left(), y, fullWidth(), VoidcraftMenuLayout.CONTROL_HEIGHT));
        widgets.add(new Placed(widget, y));
        y += VoidcraftMenuLayout.CONTROL_HEIGHT + VoidcraftMenuLayout.ROW_GAP;
        return widget;
    }

    /**
     * A label and a line read every frame, in the control column.
     *
     * @param label the label
     * @param text the line
     * @param argb its colour
     */
    void live(Component label, Supplier<Component> text, IntSupplier argb) {
        live(label, text, argb, 1);
    }

    /**
     * A label and text read every frame, in the control column, wrapped into at most a few lines.
     *
     * @param label the label
     * @param text the text
     * @param argb its colour
     * @param lines the rows kept for it
     */
    void live(Component label, Supplier<Component> text, IntSupplier argb, int lines) {
        int top = labelled(label);
        // Beside its label, the first line sits on the label's own line; stacked, it starts under the label.
        int lineTop = layout.stacked() ? top : top + (VoidcraftMenuLayout.CONTROL_HEIGHT - 8) / 2;
        elements.add(new Live(lineTop, controlX(), controlWidth(), lines, text, argb));
        int tall = layout.stacked() ? lines * VoidcraftMenuLayout.LINE_HEIGHT
                : Math.max(VoidcraftMenuLayout.CONTROL_HEIGHT, lineTop - top + lines * VoidcraftMenuLayout.LINE_HEIGHT);
        y = Math.max(y, top + tall) + VoidcraftMenuLayout.ROW_GAP;
    }

    /**
     * A compact row: a label, and a key cap read every frame, such as a key binding's key.
     *
     * @param label the label
     * @param text the key cap's text
     * @param argb its colour
     */
    void keyCap(Component label, Supplier<Component> text, IntSupplier argb) {
        int top = y;
        // Fitted as it is drawn, so a cut name keeps its whole text for the tooltip.
        elements.add(new Line(top + 2, left(), labelWidth(), label.getString(), LABEL, false));
        elements.add(new Cap(top, controlX(), controlWidth(), text, argb));
        y = top + 14;
    }

    /**
     * Text read every frame, across the column, wrapped into at most a few lines.
     *
     * @param lines the rows kept for it
     * @param text the text
     * @param argb its colour
     */
    void liveParagraph(int lines, Supplier<Component> text, IntSupplier argb) {
        elements.add(new Live(y, left(), fullWidth(), lines, text, argb));
        y += lines * VoidcraftMenuLayout.LINE_HEIGHT + 3;
    }

    /**
     * A progress bar across the column, read every frame.
     *
     * @param fraction how far, 0 to 1
     * @param argb its colour
     */
    void bar(DoubleSupplier fraction, IntSupplier argb) {
        elements.add(new Bar(y + 2, left() + 2, fullWidth() - 4, fraction, argb));
        y += 10;
    }

    /**
     * Some space.
     *
     * @param pixels how much
     */
    void gap(int pixels) {
        y += pixels;
    }

    /** Lays out a label, and answers where its control's top goes. */
    private int labelled(Component label) {
        List<String> lines = UiText.wrap(font, label.getString(), labelWidth());
        if (lines.size() > 2) {
            lines = List.of(lines.get(0), UiText.fit(font, String.join(" ", lines.subList(1, lines.size())),
                    labelWidth()));
        }
        int top = y;
        if (layout.stacked()) {
            for (String line : lines) {
                elements.add(new Line(y, left(), labelWidth(), line, LABEL, false));
                y += VoidcraftMenuLayout.LINE_HEIGHT;
            }
            y += 1;
            return y;
        }
        int textTop = lines.size() == 1 ? top + (VoidcraftMenuLayout.CONTROL_HEIGHT - 8) / 2 : top - 1;
        for (int index = 0; index < lines.size(); index++) {
            elements.add(new Line(textTop + index * VoidcraftMenuLayout.LINE_HEIGHT, left(), labelWidth(),
                    lines.get(index), LABEL, false));
        }
        y = top + Math.max(VoidcraftMenuLayout.CONTROL_HEIGHT, lines.size() * VoidcraftMenuLayout.LINE_HEIGHT);
        return top;
    }
}
