package dev.voidcraft.adapter.fabric.client.bridge;

/** One table projection per frame, shared by ships, beams and tracked projectiles. */
record TacticalPlot(boolean fleet, double centreX, double ownY, double centreZ, double range, double reveal) {
    record Point(double x, double y, double z) { }

    static double fleetRange(double width, double depth) {
        return Math.max(350, Math.max(width, depth) * .58);
    }

    static int step(double range) {
        return range > 2200 ? 1000 : range > 900 ? 500 : 250;
    }

    static double fleetSize(double metres, double range) {
        return Math.max(.15, Math.min(.30, .10 + metres / range * 1.8));
    }

    static double orderLight(int segment, double seconds) {
        double phase = segment / 18.0 - seconds * 1.2;
        double sweep = phase - Math.floor(phase);
        return .35 + .65 * sweep * sweep;
    }

    static double rangeRadius(double metres) {
        return Math.log1p(metres / 120) / Math.log1p(1300 / 120.0) * .92;
    }

    Point at(double x, double y, double z) {
        double dx = x - centreX, dz = z - centreZ, height = y - ownY;
        if (fleet) {
            double lift = Math.max(-.07, Math.min(.22, height / range * .7));
            return new Point(dx * .92 / range, -.48 + lift, dz * .92 / range);
        }
        double distance = Math.max(.000001, Math.hypot(dx, dz));
        double radius = rangeRadius(distance);
        double scale = radius * reveal / distance;
        return new Point(dx * scale, -.28 + height / Math.max(150, distance) * radius * .75, dz * scale);
    }
}
