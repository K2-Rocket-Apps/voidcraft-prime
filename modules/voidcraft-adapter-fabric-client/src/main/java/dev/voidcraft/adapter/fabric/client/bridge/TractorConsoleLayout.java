package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.adapter.fabric.client.bridge.TractorConsoleView.Key;
import dev.voidcraft.adapter.fabric.client.bridge.TractorConsoleView.Level;
import dev.voidcraft.client.tactical.holo.HoloLayout;
import dev.voidcraft.client.tactical.holo.HoloLayout.Box;
import java.util.EnumMap;
import java.util.Map;

/**
 * Where the Tractor console puts everything, in {@link HoloLayout}'s units: the map over the live picture on the left,
 * the groups, the picked one and the emitters on the right, the keys along the foot. Nothing in it moves.
 */
final class TractorConsoleLayout {

    /** The height of a panel's heading line. */
    static final int HEAD = 13;
    private static final int GAP = HoloLayout.GAP;
    private static final int ROW = 14;
    private static final int CARD = 72;
    private static final int KEY_HEIGHT = 17;

    private final Box map;
    private final Box live;
    private final Box screen;
    private final Box groups;
    private final Box card;
    private final Box tiles;
    private final int rows;
    private final int across;
    private final int down;
    private final Map<Key, Box> keys = new EnumMap<>(Key.class);
    private final Map<Level, Box> levels = new EnumMap<>(Level.class);
    private final Box strength;
    private final Box length;

    private TractorConsoleLayout(HoloLayout window) {
        Box body = window.body();
        int left = body.w() * 2 / 5;
        int high = Math.min((left - 8) * 9 / 16, body.h() / 2 - HEAD - 4);
        int wide = (int) Math.round(high * 16.0 / 9.0);
        live = new Box(body.x(), body.bottom() - high - HEAD - 4, left, high + HEAD + 4);
        screen = new Box(live.x() + (left - wide) / 2, live.y() + HEAD, wide, high);
        map = new Box(body.x(), body.y(), left, live.y() - GAP - body.y());

        int x = body.x() + left + GAP;
        int w = body.right() - x;
        rows = Math.max(3, Math.min(8, 3 + (body.h() - 276) / 40));
        groups = new Box(x, body.y(), w, HEAD + rows * ROW + 2);
        card = new Box(x, groups.bottom() + GAP, w, CARD);
        int top = card.bottom() + GAP;
        tiles = new Box(x, top, w, body.bottom() - top);
        across = Math.max(4, w / 110);
        down = Math.max(3, (tiles.h() - HEAD) / 48);

        Box foot = window.commands();
        int first = foot.y() + 4;
        int second = first + KEY_HEIGHT + 3;
        int at = row(foot.x() + 4, first, 53, Key.HOLD, Key.PULL, Key.PUSH, Key.TOW, Key.DOCK, Key.RELEASE);
        keys.put(Key.NEXT_TARGET, new Box(at + 8, first, 80, KEY_HEIGHT));
        at = row(foot.x() + 4, second, 44, Key.ARM, Key.DISARM);
        keys.put(Key.STAY_ARMED, new Box(at, second, 70, KEY_HEIGHT));
        keys.put(Key.AUTO_RELATCH, new Box(at + 73, second, 86, KEY_HEIGHT));
        keys.put(Key.RELEASE_ALL, new Box(at + 162, second, 71, KEY_HEIGHT));
        keys.put(Key.DROP_TARGET, new Box(keys.get(Key.NEXT_TARGET).x(), second, 80, KEY_HEIGHT));
        int end = foot.right() - 4;
        strength = stepper(end, first, Key.WEAKER, Key.STRONGER);
        length = stepper(end, second, Key.SHORTER, Key.LONGER);
        keys.put(Key.FULL_SCREEN, new Box(live.right() - 72, live.y() + 1, 68, HEAD - 2));
        keys.put(Key.REPLAY, new Box(live.right() - 118, live.y() + 1, 43, HEAD - 2));

        int right = window.width() - GAP;
        for (Level level : new Level[] {Level.CATCH, Level.GROUP, Level.MANUAL}) {
            int each = level == Level.MANUAL ? 50 : 70;
            right -= each;
            levels.put(level, new Box(right, 4, each, 14));
            right -= 3;
        }
    }

    private int row(int x, int y, int each, Key... of) {
        for (Key key : of) {
            keys.put(key, new Box(x, y, each, KEY_HEIGHT));
            x += each + 3;
        }
        return x;
    }

    /** A number between a key that lowers it and one that raises it; the number's own box is returned. */
    private Box stepper(int right, int y, Key less, Key more) {
        keys.put(more, new Box(right - 18, y, 18, KEY_HEIGHT));
        Box number = new Box(right - 18 - 92, y, 92, KEY_HEIGHT);
        keys.put(less, new Box(number.x() - 18, y, 18, KEY_HEIGHT));
        return number;
    }

    static TractorConsoleLayout of(HoloLayout window) {
        return new TractorConsoleLayout(window);
    }

    Box map() {
        return map;
    }

    Box live() {
        return live;
    }

    /** Where the live picture itself is, 16 to 9. */
    Box screen() {
        return screen;
    }

    Box groups() {
        return groups;
    }

    int rowsShown() {
        return rows;
    }

    Box row(int index) {
        return new Box(groups.x() + 4, groups.y() + HEAD + index * ROW, groups.w() - 8, ROW - 1);
    }

    Box card() {
        return card;
    }

    Box tiles() {
        return tiles;
    }

    int tilesShown() {
        return across * down;
    }

    Box tile(int index) {
        double wide = (tiles.w() - 6) / (double) across;
        double high = (tiles.h() - HEAD - 2) / (double) down;
        int x = tiles.x() + 3 + (int) Math.round(index % across * wide);
        int y = tiles.y() + HEAD + (int) Math.round(index / across * high);
        return new Box(x + 1, y, (int) wide - 2, (int) high - 2);
    }

    /** What turns to the next emitters, when there are more than one page of them. */
    Box pager() {
        return new Box(tiles.right() - 96, tiles.y() + 1, 90, HEAD - 2);
    }

    Box key(Key key) {
        return keys.get(key);
    }

    Box level(Level level) {
        return levels.get(level);
    }

    Box strength() {
        return strength;
    }

    Box length() {
        return length;
    }
}
