package dev.voidcraft.client.profile;

import dev.voidcraft.model.profile.TickWork;
import java.util.Collections;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Set;
import java.util.StringJoiner;

/**
 * The tick overlay's layout and contents, as the player chose them. {@code x} and {@code y} are fractions of the
 * free space beside the panel, so a panel at the right edge stays at the right edge when it grows, and a layout
 * means the same on any resolution and GUI scale.
 */
public record OverlaySettings(boolean on, double x, double y, double scale, int opacity,
        Set<OverlayPart> parts, int systemRows, int shipRows, int graphSeconds, OverlayUnits units,
        boolean families, boolean shipDetail, Set<TickWork> pinned) {
    public static final double MIN_SCALE = .5, MAX_SCALE = 2;
    public static final int MAX_SYSTEM_ROWS = 20, MAX_SHIP_ROWS = 16;
    /** The graph spans a player can choose, in seconds. */
    public static final int[] GRAPH_SECONDS = {5, 10, 30, 60};
    /** How close, in screen pixels, a dragged panel must come to an edge or centre line to snap to it. */
    public static final int SNAP = 6;
    private static final String VERSION = "v2";

    /**
     * Off, top right, 80% opaque, six family rows and three ship rows without their systems, in milliseconds and
     * percent. A saved line states every field, so a change here changes only what was never saved.
     */
    public static final OverlaySettings DEFAULT = new OverlaySettings(false, 1, 0, 1, 80,
            EnumSet.of(OverlayPart.RATE, OverlayPart.BUDGET, OverlayPart.GRAPH, OverlayPart.SYSTEMS,
                    OverlayPart.SHIPS),
            6, 3, 10, OverlayUnits.BOTH, true, false, Set.of());

    public OverlaySettings {
        if (!(x >= 0 && x <= 1 && y >= 0 && y <= 1 && scale >= MIN_SCALE && scale <= MAX_SCALE)
                || opacity < 0 || opacity > 100 || parts == null || units == null || pinned == null
                || systemRows < 1 || systemRows > MAX_SYSTEM_ROWS || shipRows < 1 || shipRows > MAX_SHIP_ROWS
                || !graphSpan(graphSeconds) || hasNull(parts) || hasNull(pinned)) {
            throw new IllegalArgumentException("invalid overlay settings");
        }
        parts = Collections.unmodifiableSet(parts.isEmpty() ? EnumSet.noneOf(OverlayPart.class)
                : EnumSet.copyOf(parts));
        pinned = Collections.unmodifiableSet(pinned.isEmpty() ? EnumSet.noneOf(TickWork.class)
                : EnumSet.copyOf(pinned));
    }

    private static boolean hasNull(Set<?> values) {
        for (Object value : values) {
            if (value == null) {
                return true;
            }
        }
        return false;
    }

    private static boolean graphSpan(int seconds) {
        for (int allowed : GRAPH_SECONDS) {
            if (allowed == seconds) {
                return true;
            }
        }
        return false;
    }

    /** Where the panel is drawn, in screen pixels; {@code scale} is what its unscaled drawing is multiplied by. */
    public record Box(int x, int y, int width, int height, double scale) { }

    /**
     * Places the panel. It always fits: a panel too big for the screen is drawn smaller than {@link #scale()}.
     *
     * @param screenWidth the screen's width
     * @param screenHeight the screen's height
     * @param panelWidth the panel's unscaled width
     * @param panelHeight the panel's unscaled height
     * @return the panel's box on screen
     */
    public Box place(int screenWidth, int screenHeight, int panelWidth, int panelHeight) {
        int sw = Math.max(1, screenWidth), sh = Math.max(1, screenHeight);
        int pw = Math.max(1, panelWidth), ph = Math.max(1, panelHeight);
        double zoom = Math.min(scale, Math.min((double) sw / pw, (double) sh / ph));
        int w = Math.min(sw, (int) Math.ceil(pw * zoom - 1e-9));
        int h = Math.min(sh, (int) Math.ceil(ph * zoom - 1e-9));
        return new Box((int) Math.round(x * (sw - w)), (int) Math.round(y * (sh - h)), w, h, zoom);
    }

    /**
     * Moves the panel's top left corner to a point, snapping within {@link #SNAP} pixels to each screen edge and to
     * both centre lines.
     */
    public OverlaySettings moveTo(int left, int top, int screenWidth, int screenHeight, int panelWidth,
            int panelHeight) {
        var box = place(screenWidth, screenHeight, panelWidth, panelHeight);
        return at(fraction(left, Math.max(1, screenWidth) - box.width(), SNAP, x),
                fraction(top, Math.max(1, screenHeight) - box.height(), SNAP, y));
    }

    /** Moves the panel by a few pixels, without snapping. */
    public OverlaySettings nudge(int dx, int dy, int screenWidth, int screenHeight, int panelWidth,
            int panelHeight) {
        var box = place(screenWidth, screenHeight, panelWidth, panelHeight);
        return at(fraction(box.x() + dx, Math.max(1, screenWidth) - box.width(), 0, x),
                fraction(box.y() + dy, Math.max(1, screenHeight) - box.height(), 0, y));
    }

    private static double fraction(int desired, int room, int snap, double fallback) {
        if (room <= 0) {
            return fallback;
        }
        int at = Math.max(0, Math.min(room, desired));
        if (snap > 0) {
            if (at <= snap) {
                return 0;
            }
            if (at >= room - snap) {
                return 1;
            }
            if (Math.abs(at - room / 2.0) <= snap) {
                return .5;
            }
        }
        return (double) at / room;
    }

    public boolean shows(OverlayPart part) {
        return parts.contains(part);
    }

    public OverlaySettings toggle(OverlayPart part) {
        var next = EnumSet.noneOf(OverlayPart.class);
        next.addAll(parts);
        if (!next.remove(part)) {
            next.add(part);
        }
        return new OverlaySettings(on, x, y, scale, opacity, next, systemRows, shipRows, graphSeconds, units,
                families, shipDetail, pinned);
    }

    /** Shows or hides one part. */
    public OverlaySettings show(OverlayPart part, boolean shown) {
        return shows(part) == shown ? this : toggle(part);
    }

    public OverlaySettings togglePin(TickWork work) {
        var next = EnumSet.noneOf(TickWork.class);
        next.addAll(pinned);
        if (!next.remove(work)) {
            next.add(work);
        }
        return new OverlaySettings(on, x, y, scale, opacity, parts, systemRows, shipRows, graphSeconds, units,
                families, shipDetail, next);
    }

    public OverlaySettings on(boolean shown) {
        return new OverlaySettings(shown, x, y, scale, opacity, parts, systemRows, shipRows, graphSeconds, units,
                families, shipDetail, pinned);
    }

    public OverlaySettings at(double left, double top) {
        return new OverlaySettings(on, clamp(left, 0, 1, x), clamp(top, 0, 1, y), scale, opacity, parts,
                systemRows, shipRows, graphSeconds, units, families, shipDetail, pinned);
    }

    public OverlaySettings scale(double zoom) {
        return new OverlaySettings(on, x, y, clamp(zoom, MIN_SCALE, MAX_SCALE, scale), opacity, parts,
                systemRows, shipRows, graphSeconds, units, families, shipDetail, pinned);
    }

    public OverlaySettings opacity(int percent) {
        return new OverlaySettings(on, x, y, scale, clamp(percent, 0, 100), parts, systemRows, shipRows,
                graphSeconds, units, families, shipDetail, pinned);
    }

    public OverlaySettings systemRows(int rows) {
        return new OverlaySettings(on, x, y, scale, opacity, parts, clamp(rows, 1, MAX_SYSTEM_ROWS), shipRows,
                graphSeconds, units, families, shipDetail, pinned);
    }

    public OverlaySettings shipRows(int rows) {
        return new OverlaySettings(on, x, y, scale, opacity, parts, systemRows, clamp(rows, 1, MAX_SHIP_ROWS),
                graphSeconds, units, families, shipDetail, pinned);
    }

    /** Takes the nearest allowed span (the shorter of two equally near). */
    public OverlaySettings graphSeconds(int seconds) {
        int best = GRAPH_SECONDS[0];
        for (int allowed : GRAPH_SECONDS) {
            if (Math.abs((long) allowed - seconds) < Math.abs((long) best - seconds)) {
                best = allowed;
            }
        }
        return new OverlaySettings(on, x, y, scale, opacity, parts, systemRows, shipRows, best, units,
                families, shipDetail, pinned);
    }

    public OverlaySettings units(OverlayUnits written) {
        return new OverlaySettings(on, x, y, scale, opacity, parts, systemRows, shipRows, graphSeconds,
                written == null ? units : written, families, shipDetail, pinned);
    }

    public OverlaySettings families(boolean grouped) {
        return new OverlaySettings(on, x, y, scale, opacity, parts, systemRows, shipRows, graphSeconds, units,
                grouped, shipDetail, pinned);
    }

    public OverlaySettings shipDetail(boolean detailed) {
        return new OverlaySettings(on, x, y, scale, opacity, parts, systemRows, shipRows, graphSeconds, units,
                families, detailed, pinned);
    }

    private static double clamp(double value, double low, double high, double fallback) {
        return Double.isNaN(value) ? fallback : Math.max(low, Math.min(high, value));
    }

    private static int clamp(int value, int low, int high) {
        return Math.max(low, Math.min(high, value));
    }

    /** One line, {@code v2;key=value;...}. */
    public String save() {
        var out = new StringJoiner(";");
        out.add(VERSION).add("on=" + bit(on)).add("x=" + x).add("y=" + y).add("scale=" + scale)
                .add("opacity=" + opacity).add("parts=" + names(parts)).add("systems=" + systemRows)
                .add("ships=" + shipRows).add("graph=" + graphSeconds).add("units=" + units.name())
                .add("families=" + bit(families)).add("detail=" + bit(shipDetail)).add("pinned=" + names(pinned));
        return out.toString();
    }

    private static String bit(boolean value) {
        return value ? "1" : "0";
    }

    private static String names(Set<? extends Enum<?>> values) {
        var out = new StringJoiner(",");
        values.forEach(value -> out.add(value.name()));
        return out.toString();
    }

    /**
     * Reads a saved line. A {@code v2} line keeps every field it states validly and takes the default for the rest;
     * a version-one line keeps its place, size and opacity; anything else is the default.
     */
    public static OverlaySettings parse(String text) {
        if (text == null) {
            return DEFAULT;
        }
        // A file written by an editor that puts a byte order mark first (PowerShell 5's UTF8) reads the same.
        String line = (text.startsWith("\uFEFF") ? text.substring(1) : text).strip();
        if (line.startsWith("v1,")) {
            return legacy(line);
        }
        String[] fields = line.split(";", -1);
        if (!fields[0].equals(VERSION)) {
            return DEFAULT;
        }
        var result = DEFAULT;
        for (int i = 1; i < fields.length; i++) {
            int eq = fields[i].indexOf('=');
            if (eq <= 0) {
                continue;
            }
            try {
                result = field(result, fields[i].substring(0, eq), fields[i].substring(eq + 1));
            } catch (IllegalArgumentException ignored) {
                // One bad value costs only that field.
            }
        }
        return result;
    }

    private static OverlaySettings field(OverlaySettings s, String key, String value) {
        return switch (key) {
            case "on" -> s.on(flag(value));
            case "x" -> s.at(finite(value), s.y());
            case "y" -> s.at(s.x(), finite(value));
            case "scale" -> s.scale(finite(value));
            case "opacity" -> s.opacity(Integer.parseInt(value));
            case "parts" -> new OverlaySettings(s.on(), s.x(), s.y(), s.scale(), s.opacity(),
                    values(OverlayPart.class, value), s.systemRows(), s.shipRows(), s.graphSeconds(), s.units(),
                    s.families(), s.shipDetail(), s.pinned());
            case "systems" -> s.systemRows(Integer.parseInt(value));
            case "ships" -> s.shipRows(Integer.parseInt(value));
            case "graph" -> s.graphSeconds(Integer.parseInt(value));
            case "units" -> s.units(OverlayUnits.valueOf(value));
            case "families" -> s.families(flag(value));
            case "detail" -> s.shipDetail(flag(value));
            case "pinned" -> new OverlaySettings(s.on(), s.x(), s.y(), s.scale(), s.opacity(), s.parts(),
                    s.systemRows(), s.shipRows(), s.graphSeconds(), s.units(), s.families(), s.shipDetail(),
                    values(TickWork.class, value));
            default -> s;
        };
    }

    private static boolean flag(String value) {
        if (!value.equals("0") && !value.equals("1")) {
            throw new IllegalArgumentException("not a flag");
        }
        return value.equals("1");
    }

    private static double finite(String value) {
        double parsed = Double.parseDouble(value);
        if (!Double.isFinite(parsed)) {
            throw new IllegalArgumentException("not finite");
        }
        return parsed;
    }

    /** Names this build does not know (a system a newer build added) are skipped, not fatal. */
    private static <E extends Enum<E>> Set<E> values(Class<E> type, String list) {
        var out = EnumSet.noneOf(type);
        for (String name : list.split(",")) {
            String trimmed = name.strip().toUpperCase(Locale.ROOT);
            for (E value : type.getEnumConstants()) {
                if (value.name().equals(trimmed)) {
                    out.add(value);
                }
            }
        }
        return out;
    }

    /** {@code v1,x,y,scale,alpha,rows,span,compact}: the old panel's place, size and opacity carry over. */
    private static OverlaySettings legacy(String line) {
        String[] p = line.split(",", -1);
        if (p.length != 8) {
            return DEFAULT;
        }
        try {
            double left = finite(p[1]), top = finite(p[2]), zoom = finite(p[3]);
            int alpha = Integer.parseInt(p[4]);
            if (left < 0 || left > 1 || top < 0 || top > 1 || zoom < MIN_SCALE || zoom > MAX_SCALE
                    || alpha < 30 || alpha > 100) {
                return DEFAULT;
            }
            return DEFAULT.at(left, top).scale(zoom).opacity(alpha);
        } catch (IllegalArgumentException invalid) {
            return DEFAULT;
        }
    }
}
