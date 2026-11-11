package dev.voidcraft.client.menu;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Where everything on the Voidcraft menu goes, decided from the GUI's size alone: one panel, a header with the title
 * and where the player is, the navigation down the left, the page in a scrolling column beside it, and a footer with
 * the Done key.
 *
 * <p>A page is a column of rows. A row is a label on the left and its control on the right, or, when the column is too
 * narrow for both side by side ({@link #stacked()}), the label above its control. Text that does not fit wraps; the
 * column scrolls when the page is taller than it. Every number here is in GUI pixels, so it holds at every GUI scale:
 * the smallest GUI Minecraft lays out is 320 by 240, and a 1920 by 1080 window at GUI scale 4 is 480 by 270.
 *
 * @param panel the whole menu
 * @param header the title row
 * @param nav the navigation column
 * @param content the page's scrolling column
 * @param scrollbar the page's scroll bar track, right of the column
 * @param footer the footer row
 * @param done the Done key, in the footer
 * @param labelWidth how wide a row's label is
 * @param controlX where a row's control starts
 * @param controlWidth how wide a row's control is
 * @param stacked whether labels sit above their controls rather than beside them
 */
public record VoidcraftMenuLayout(Box panel, Box header, Box nav, Box content, Box scrollbar, Box footer, Box done,
        int labelWidth, int controlX, int controlWidth, boolean stacked) {

    /** The smallest GUI Minecraft lays out. */
    public static final int MIN_WIDTH = 320;

    /** The smallest GUI Minecraft lays out. */
    public static final int MIN_HEIGHT = 240;

    /** A control's height. */
    public static final int CONTROL_HEIGHT = 18;

    /** The space between one row and the next. */
    public static final int ROW_GAP = 5;

    /** One line of text. */
    public static final int LINE_HEIGHT = 10;

    /** A navigation key's height. */
    public static final int NAV_KEY_HEIGHT = 16;

    /** The space between two navigation keys. */
    public static final int NAV_GAP = 2;

    /** A navigation group heading's height. */
    public static final int GROUP_HEIGHT = 12;

    /** How far a group's keys are indented under its heading. */
    public static final int GROUP_INDENT = 6;

    /** The widest a column side by side with its label may make the label. */
    private static final int MAX_LABEL = 170;

    /** The column narrower than this stacks each label over its control. */
    private static final int SIDE_BY_SIDE = 300;

    /**
     * @param screenWidth the GUI's width
     * @param screenHeight the GUI's height
     * @return the layout
     */
    public static VoidcraftMenuLayout of(int screenWidth, int screenHeight) {
        if (screenWidth < MIN_WIDTH || screenHeight < MIN_HEIGHT) {
            throw new IllegalArgumentException("the menu needs a GUI of at least 320x240, got " + screenWidth + "x"
                    + screenHeight);
        }
        int marginX = screenWidth >= 560 ? 12 : 6;
        // 320 by 240 has to hold one more navigation key than the taller layouts, so it gives the column the margin.
        int marginY = screenHeight >= 320 ? 12 : screenHeight >= 260 ? 6 : 0;
        int width = Math.min(screenWidth - 2 * marginX, 640);
        int height = Math.min(screenHeight - 2 * marginY, 420);
        Box panel = new Box((screenWidth - width) / 2, (screenHeight - height) / 2, width, height);
        Box header = new Box(panel.x() + 10, panel.y() + 6, panel.width() - 20, 22);
        Box footer = new Box(panel.x() + 10, panel.bottom() - 26, panel.width() - 20, 20);
        Box done = new Box(footer.right() - 72, footer.y() + 1, 72, CONTROL_HEIGHT);
        int bodyGap = screenHeight >= 260 ? 6 : 4;
        int bodyTop = header.bottom() + bodyGap;
        int bodyBottom = footer.y() - bodyGap;
        int navWidth = Math.max(96, Math.min(128, panel.width() / 4));
        Box nav = new Box(panel.x() + 10, bodyTop, navWidth, bodyBottom - bodyTop);
        int contentX = nav.right() + 12;
        int contentRight = panel.right() - 16;
        Box content = new Box(contentX, bodyTop, contentRight - contentX, bodyBottom - bodyTop);
        Box scrollbar = new Box(panel.right() - 13, bodyTop, 3, bodyBottom - bodyTop);
        boolean stacked = content.width() < SIDE_BY_SIDE;
        int labelWidth = stacked ? content.width() : Math.max(100, Math.min(MAX_LABEL, content.width() * 2 / 5));
        int controlX = stacked ? content.x() : content.x() + labelWidth + 8;
        return new VoidcraftMenuLayout(panel, header, nav, content, scrollbar, footer, done, labelWidth, controlX,
                content.right() - controlX, stacked);
    }

    /** @return one key for each section, in {@link MenuSection} order */
    public List<Box> navKeys() {
        int gap = navGap();
        List<Box> keys = new ArrayList<>();
        int y = nav.y();
        Optional<MenuSection.Group> last = Optional.empty();
        for (MenuSection section : MenuSection.values()) {
            Optional<MenuSection.Group> group = section.group();
            if (group.isPresent() && !group.equals(last)) {
                y += GROUP_HEIGHT;
            } else if (group.isEmpty() && last.isPresent()) {
                y += GROUP_INDENT;
            }
            int indent = group.isPresent() ? GROUP_INDENT : 0;
            keys.add(new Box(nav.x() + indent, y, nav.width() - indent, NAV_KEY_HEIGHT));
            y += NAV_KEY_HEIGHT + gap;
            last = group;
        }
        return List.copyOf(keys);
    }

    /**
     * The space between two navigation keys: {@link #NAV_GAP}, or less on a GUI too short for every key with it (the
     * smallest, 320 by 240), so each key keeps its full height and the column holds them all.
     */
    private int navGap() {
        MenuSection[] sections = MenuSection.values();
        int height = sections.length * NAV_KEY_HEIGHT;
        Optional<MenuSection.Group> last = Optional.empty();
        for (MenuSection section : sections) {
            Optional<MenuSection.Group> group = section.group();
            if (group.isPresent() && !group.equals(last)) {
                height += GROUP_HEIGHT;
            } else if (group.isEmpty() && last.isPresent()) {
                height += GROUP_INDENT;
            }
            last = group;
        }
        int spare = nav.height() - height;
        return sections.length < 2 ? NAV_GAP : Math.max(0, Math.min(NAV_GAP, spare / (sections.length - 1)));
    }

    /** @return the overflow of the navigation column, in GUI pixels */
    public int navMaxScroll() {
        List<Box> keys = navKeys();
        return Math.max(0, keys.get(keys.size() - 1).bottom() - nav.bottom());
    }

    /** @return where each group's heading is drawn, in {@link MenuSection.Group} order */
    public List<Box> navHeadings() {
        List<Box> headings = new ArrayList<>();
        List<Box> keys = navKeys();
        Optional<MenuSection.Group> last = Optional.empty();
        MenuSection[] sections = MenuSection.values();
        for (int index = 0; index < sections.length; index++) {
            Optional<MenuSection.Group> group = sections[index].group();
            if (group.isPresent() && !group.equals(last)) {
                headings.add(new Box(nav.x(), keys.get(index).y() - GROUP_HEIGHT, nav.width(), GROUP_HEIGHT - 2));
            }
            last = group;
        }
        return List.copyOf(headings);
    }

    /**
     * @param contentHeight how tall the page is
     * @return how far it can scroll
     */
    public int maxScroll(int contentHeight) {
        return Math.max(0, contentHeight - content.height());
    }

    /**
     * @param top a row's top, in page pixels from the column's top
     * @param lines how many lines its label takes
     * @return the row's label
     */
    public Box label(int top, int lines) {
        return new Box(content.x(), top, labelWidth, Math.max(1, lines) * LINE_HEIGHT);
    }

    /**
     * @param top a row's top, in page pixels from the column's top, already below a stacked label
     * @return the row's control
     */
    public Box control(int top) {
        return new Box(controlX, top, controlWidth, CONTROL_HEIGHT);
    }

    /**
     * The control column cut into keys side by side, for a row of two or three keys.
     *
     * @param top the row's top
     * @param parts how many keys
     * @return the keys, left to right
     */
    public List<Box> controls(int top, int parts) {
        if (parts < 1) {
            throw new IllegalArgumentException("a row has at least one key");
        }
        int gap = 4;
        int each = (controlWidth - gap * (parts - 1)) / parts;
        List<Box> keys = new ArrayList<>();
        for (int index = 0; index < parts; index++) {
            keys.add(new Box(controlX + index * (each + gap), top, each, CONTROL_HEIGHT));
        }
        return List.copyOf(keys);
    }

    /**
     * @param top a row's top
     * @return a control as wide as the whole column
     */
    public Box full(int top) {
        return new Box(content.x(), top, content.width(), CONTROL_HEIGHT);
    }
}
