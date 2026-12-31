package dev.voidcraft.client.profile;

/** Relative placement in available space, independent of GUI scale and display resolution. */
public record ProfileDisplay(double x, double y, double scale, int alpha, int rows, int span, boolean compact) {
    public static final ProfileDisplay DEFAULT = new ProfileDisplay(.99, .015, 1, 85, 5, 60, true);

    public ProfileDisplay {
        if (!(x >= 0 && x <= 1 && y >= 0 && y <= 1 && scale >= .5 && scale <= 2)
                || alpha < 30 || alpha > 100 || rows < 1 || rows > 12 || span != 10 && span != 60 && span != 300) {
            throw new IllegalArgumentException("invalid profile display settings");
        }
    }

    public String save() {
        return "v1," + x + "," + y + "," + scale + "," + alpha + "," + rows + "," + span + "," + (compact ? 1 : 0);
    }

    public static ProfileDisplay parse(String value) {
        String[] parts = value.trim().split(",", -1);
        if (parts.length != 8 || !parts[0].equals("v1") || !parts[7].matches("[01]")) {
            return DEFAULT;
        }
        try {
            return new ProfileDisplay(Double.parseDouble(parts[1]), Double.parseDouble(parts[2]),
                    Double.parseDouble(parts[3]), Integer.parseInt(parts[4]), Integer.parseInt(parts[5]),
                    Integer.parseInt(parts[6]), parts[7].equals("1"));
        } catch (IllegalArgumentException invalid) {
            return DEFAULT;
        }
    }

    public record Box(int x, int y, int width, int height, double scale) { }

    public int panelWidth() {
        return compact ? 208 : 294;
    }

    public int panelHeight(int availableRows) {
        return compact ? 38 : 122 + 11 * Math.min(rows, Math.max(0, availableRows));
    }

    public Box layout(int width, int height) {
        return layout(width, height, rows);
    }

    public Box layout(int width, int height, int availableRows) {
        double zoom = Math.min(scale, Math.min((double) width / panelWidth(),
                (double) height / panelHeight(availableRows)));
        int w = Math.min(width, (int) Math.ceil(panelWidth() * zoom));
        int h = Math.min(height, (int) Math.ceil(panelHeight(availableRows) * zoom));
        return new Box((int) Math.round(x * (width - w)), (int) Math.round(y * (height - h)), w, h, zoom);
    }

    private static double offset(int desired, int room, int snap, double fallback) {
        if (room <= 0) {
            return fallback;
        }
        return desired <= snap ? 0 : desired >= room - snap ? 1 : (double) desired / room;
    }

    private ProfileDisplay position(int left, int top, int width, int height, int snap, int availableRows) {
        var box = layout(width, height, availableRows);
        return new ProfileDisplay(offset(left, width - box.width(), snap, x),
                offset(top, height - box.height(), snap, y), scale, alpha, rows, span, compact);
    }

    public ProfileDisplay move(int left, int top, int width, int height) {
        return move(left, top, width, height, rows);
    }

    public ProfileDisplay move(int left, int top, int width, int height, int availableRows) {
        return position(left, top, width, height, 5, availableRows);
    }

    public ProfileDisplay nudge(int dx, int dy, int width, int height) {
        return nudge(dx, dy, width, height, rows);
    }

    public ProfileDisplay nudge(int dx, int dy, int width, int height, int availableRows) {
        var box = layout(width, height, availableRows);
        return position(box.x() + dx, box.y() + dy, width, height, 0, availableRows);
    }

    public ProfileDisplay anchor(int index) {
        return new ProfileDisplay(index % 2, index / 2, scale, alpha, rows, span, compact);
    }

    public ProfileDisplay nextScale() {
        return scale(scale > 1.75 ? .5 : scale + .25);
    }

    public ProfileDisplay nextAlpha() {
        return alpha(alpha < 45 ? 100 : alpha - 15);
    }

    public ProfileDisplay scale(double zoom) {
        return new ProfileDisplay(x, y, zoom, alpha, rows, span, compact);
    }

    public ProfileDisplay alpha(int opacity) {
        return new ProfileDisplay(x, y, scale, opacity, rows, span, compact);
    }

    public ProfileDisplay rows(int count) {
        return new ProfileDisplay(x, y, scale, alpha, count, span, compact);
    }

    public ProfileDisplay span(int seconds) {
        return new ProfileDisplay(x, y, scale, alpha, rows, seconds, compact);
    }

    public ProfileDisplay compact(boolean small) {
        return new ProfileDisplay(x, y, scale, alpha, rows, span, small);
    }
}
