package dev.voidcraft.client.schematic;

import dev.voidcraft.model.shield.ShieldBubbleShape;
import dev.voidcraft.model.shield.ShieldClassifier;
import dev.voidcraft.model.shield.ShieldFieldGeometry;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * The shield bubble as the schematic draws it: rings of latitude and longitude over the same
 * ellipsoid the server meets shots on (ADR-0063 D10), each short segment tagged with the face it
 * belongs to, so the display can colour the bubble face by face with each face's own charge.
 *
 * <p>A segment's face is the one the server's own classifier gives its midpoint, pulled halfway to
 * the centre so it sits inside the field box where that classifier is defined; the classifier reads
 * only the direction, so pulling it in changes nothing but whether it answers.
 */
public final class ShieldWireframe {

    private ShieldWireframe() {
    }

    /**
     * One segment of the wireframe.
     *
     * @param from one end, ship-local
     * @param to the other
     * @param region the face it belongs to
     */
    public record Segment(ModelPoint from, ModelPoint to, ShieldRegion region) {
    }

    /**
     * The wireframe of a bubble.
     *
     * @param shape the bubble
     * @param field the field box it was fitted to
     * @param rings how many rings of latitude between the poles
     * @param meridians how many meridians round the vertical
     * @param steps how many segments make up each ring and each meridian
     * @return the segments
     */
    public static List<Segment> build(ShieldBubbleShape shape, ShieldFieldGeometry field, int rings, int meridians,
            int steps) {
        Objects.requireNonNull(shape, "shape");
        Objects.requireNonNull(field, "field");
        if (rings < 1 || meridians < 1 || steps < 3) {
            throw new IllegalArgumentException("a wireframe needs rings, meridians and at least three steps");
        }
        List<Segment> segments = new ArrayList<>();
        for (int ring = 1; ring <= rings; ring++) {
            double latitude = Math.PI * ring / (rings + 1) - Math.PI / 2.0;
            for (int step = 0; step < steps; step++) {
                double a = 2.0 * Math.PI * step / steps;
                double b = 2.0 * Math.PI * (step + 1) / steps;
                segments.add(segment(shape, field, point(shape, latitude, a), point(shape, latitude, b)));
            }
        }
        for (int meridian = 0; meridian < meridians; meridian++) {
            double longitude = Math.PI * meridian / meridians;
            for (int step = 0; step < steps; step++) {
                double a = 2.0 * Math.PI * step / steps;
                double b = 2.0 * Math.PI * (step + 1) / steps;
                segments.add(segment(shape, field,
                        meridianPoint(shape, longitude, a), meridianPoint(shape, longitude, b)));
            }
        }
        return segments;
    }

    private static ModelPoint point(ShieldBubbleShape shape, double latitude, double longitude) {
        return shape.surface(Math.cos(latitude) * Math.sin(longitude), Math.sin(latitude),
                Math.cos(latitude) * Math.cos(longitude));
    }

    private static ModelPoint meridianPoint(ShieldBubbleShape shape, double longitude, double angle) {
        return shape.surface(Math.sin(longitude) * Math.cos(angle), Math.sin(angle),
                Math.cos(longitude) * Math.cos(angle));
    }

    private static Segment segment(ShieldBubbleShape shape, ShieldFieldGeometry field, ModelPoint from, ModelPoint to) {
        ModelPoint middle = new ModelPoint((from.x() + to.x()) / 2.0, (from.y() + to.y()) / 2.0,
                (from.z() + to.z()) / 2.0);
        ModelVector out = middle.minus(field.origin());
        ModelPoint inside = field.origin().plus(new ModelVector(out.x() / 2.0, out.y() / 2.0, out.z() / 2.0));
        ShieldRegion region = ShieldClassifier.classifyLocalPoint(field, inside).orElse(ShieldRegion.DORSAL);
        return new Segment(from, to, region);
    }
}
