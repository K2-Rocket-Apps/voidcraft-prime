package dev.voidcraft.domain.planet.terrain;

import dev.voidcraft.model.planet.CubeFace;
import java.util.Objects;

/**
 * ADR-0176 D2's mapping between a face chart and the body's latitude and longitude. It is the Java side of
 * {@code tools/planet-terrain/planet_terrain.py}'s {@code face_directions}, {@code lat_lon} and {@code address};
 * {@code FaceProjectionTest} checks both against the same golden values.
 *
 * <p>Body +Y is the spin axis and points north. Body longitude is {@code atan2(-z, x)}, east positive, so the
 * planet's spin about +Y carries the surface east. A profile's longitude offset is the east longitude at body +X.
 * Chart coordinates are normalised: {@code s = u / R} and {@code t = v / R}, each in [-1, 1].
 */
public final class FaceProjection {

    private FaceProjection() {
    }

    /** A point on the body: latitude and east longitude in degrees, longitude in [0, 360). */
    public record LatLon(double latitude, double longitude) { }

    /** A point on a chart: the face and its normalised coordinates. */
    public record Chart(CubeFace face, double s, double t) {
        public Chart {
            Objects.requireNonNull(face, "face");
        }
    }

    /** @return the unit body direction of a chart point, as {x, y, z} */
    public static double[] direction(CubeFace face, double s, double t) {
        double x = face.normal().x() + s * face.u().x() + t * face.v().x();
        double y = face.normal().y() + s * face.u().y() + t * face.v().y();
        double z = face.normal().z() + s * face.u().z() + t * face.v().z();
        double n = Math.sqrt(x * x + y * y + z * z);
        return new double[] {x / n, y / n, z / n};
    }

    /** @return the latitude and east longitude of a chart point */
    public static LatLon latLon(CubeFace face, double s, double t, double longitudeOffsetDegrees) {
        double[] d = direction(face, s, t);
        double latitude = Math.toDegrees(Math.asin(Math.max(-1, Math.min(1, d[1]))));
        double longitude = Math.toDegrees(Math.atan2(-d[2], d[0])) + longitudeOffsetDegrees;
        longitude = ((longitude % 360) + 360) % 360;
        return new LatLon(latitude, longitude);
    }

    /** @return the chart point of a latitude and east longitude; ties pick X, then Y, then Z (CubeFace.of) */
    public static Chart chart(double latitudeDegrees, double longitudeDegrees, double longitudeOffsetDegrees) {
        double lat = Math.toRadians(latitudeDegrees);
        double lon = Math.toRadians(longitudeDegrees - longitudeOffsetDegrees);
        double x = Math.cos(lat) * Math.cos(lon);
        double y = Math.sin(lat);
        double z = -Math.cos(lat) * Math.sin(lon);
        CubeFace face = CubeFace.of(new dev.voidcraft.model.space.WorldVector(x, y, z));
        double m = x * face.normal().x() + y * face.normal().y() + z * face.normal().z();
        double s = (x * face.u().x() + y * face.u().y() + z * face.u().z()) / m;
        double t = (x * face.v().x() + y * face.v().y() + z * face.v().z()) / m;
        return new Chart(face, s, t);
    }
}
