package dev.voidcraft.client.tactical.holo;

import java.util.List;

/** Camera fit for points supplied by the observer's own scan. */
public record TargetFrame(double yaw, double pitch, double zoom) {
    public record Point(double x, double y, double z) {
    }

    public static TargetFrame choose(List<Point> points, double yaw) {
        if (points.isEmpty()) {
            return new TargetFrame(yaw, 0.35, 1.0);
        }
        double score = Double.NEGATIVE_INFINITY;
        TargetFrame best = null;
        for (int i = 0; i < 16; i++) {
            double turn = i * Math.PI / 8;
            double sin = Math.sin(turn);
            double cos = Math.cos(turn);
            for (double pitch : new double[] {-0.38, 0.38}) {
                double front = 0;
                double max = 0;
                double low = 2;
                double high = -2;
                for (Point point : points) {
                    double x = point.x() * cos + point.z() * sin;
                    double depth = point.z() * cos - point.x() * sin;
                    double y = point.y() * Math.cos(pitch) + depth * Math.sin(pitch);
                    front += point.y() * Math.sin(pitch) - depth * Math.cos(pitch);
                    low = Math.min(low, x);
                    high = Math.max(high, x);
                    max = Math.max(max, Math.max(Math.abs(y), Math.abs(x) * 0.8));
                }
                double rating = front / points.size() + (high - low) * 0.25 + 0.08 * Math.cos(turn - yaw);
                if (rating > score) {
                    score = rating;
                    double zoom = Math.min(1.9, 1.90 - 0.41 * (high - low));
                    best = new TargetFrame(turn, pitch, Math.max(1.1, Math.min(zoom, 1.3 / Math.max(0.1, max))));
                }
            }
        }
        return best;
    }
}
