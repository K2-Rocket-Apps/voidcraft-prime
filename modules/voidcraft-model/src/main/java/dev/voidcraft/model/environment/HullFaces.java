package dev.voidcraft.model.environment;

import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.space.BlockCell;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalInt;

/**
 * What a ship's six faces present to the sky, from one bounded survey of her blocks (issue #1055).
 *
 * <p>Each face of her block extent is crossed by a grid of rays walking inward. A ray that meets a solid block is a
 * hit: the share of hits times the face's area is how much hull that face really shows, so a larger ship presents
 * more and a sparse one less than her box. Each hit records the first solid cell (where a strike lands, with its
 * armour class) and how much of the ionizing flux the layers it crossed stop, from their materials.
 *
 * @param faces one survey per face; a face the survey has not reached is absent
 * @param generation which survey this is, from 1
 */
public record HullFaces(Map<ShieldRegion, Face> faces, long generation) {

    /** Nothing surveyed yet. */
    public static final HullFaces NONE = new HullFaces(Map.of(), 0L);

    public HullFaces {
        Objects.requireNonNull(faces, "faces");
        faces = faces.isEmpty() ? Map.of() : Map.copyOf(new EnumMap<>(faces));
        if (generation < 0L) {
            throw new IllegalArgumentException("generation must not be negative");
        }
    }

    /**
     * One surveyed point of a face.
     *
     * @param cell the first solid cell its ray met: the plating a strike on this patch lands on
     * @param armorClass that cell's armour class when it was surveyed
     * @param stopPermille the ionizing fraction the layers along this ray stop, 0 to 1000
     */
    public record Patch(BlockCell cell, int armorClass, int stopPermille) {

        public Patch {
            Objects.requireNonNull(cell, "cell");
            if (armorClass < 0) {
                throw new IllegalArgumentException("armorClass must not be negative");
            }
            EnvironmentProtection.requirePermille(stopPermille, "stopPermille");
        }
    }

    /**
     * One face.
     *
     * @param faceCells the face's area, cells
     * @param rays rays cast at it
     * @param patches the rays that met hull, each a patch
     */
    public record Face(int faceCells, int rays, List<Patch> patches) {

        public Face {
            Objects.requireNonNull(patches, "patches");
            patches = List.copyOf(patches);
            if (faceCells < 0 || rays < 0 || patches.size() > rays) {
                throw new IllegalArgumentException("a face has " + patches.size() + " hits of " + rays + " rays");
            }
        }

        /** @return how many cells of hull this face shows the sky */
        public double exposedCells() {
            return rays == 0 ? 0.0 : (double) faceCells * patches.size() / rays;
        }

        /** @return cells each patch stands for */
        public double cellsPerPatch() {
            return rays == 0 ? 0.0 : (double) faceCells / rays;
        }

        /** @return the mean ionizing stop over the patches, empty when no ray met hull */
        public OptionalInt meanStopPermille() {
            if (patches.isEmpty()) {
                return OptionalInt.empty();
            }
            long total = 0;
            for (Patch patch : patches) {
                total += patch.stopPermille();
            }
            return OptionalInt.of((int) Math.round((double) total / patches.size()));
        }
    }

    /**
     * Whether any face has been surveyed.
     *
     * @return true once a survey finished a face
     */
    public boolean surveyed() {
        return !faces.isEmpty();
    }

    /**
     * The ionizing stop of the hull a star in this direction shines on: each face's mean weighted by how squarely it
     * faces the star and how much hull it shows.
     *
     * @param weights {@link FaceExposure#weights} for the star's direction
     * @return the stop, empty when nothing lit has been surveyed
     */
    public OptionalInt stopPermille(Map<ShieldRegion, Double> weights) {
        Objects.requireNonNull(weights, "weights");
        double sum = 0.0;
        double weight = 0.0;
        for (Map.Entry<ShieldRegion, Face> entry : faces.entrySet()) {
            double w = weights.getOrDefault(entry.getKey(), 0.0) * entry.getValue().exposedCells();
            OptionalInt stop = entry.getValue().meanStopPermille();
            if (w <= 0.0 || stop.isEmpty()) {
                continue;
            }
            sum += w * stop.getAsInt();
            weight += w;
        }
        return weight <= 0.0 ? OptionalInt.empty() : OptionalInt.of((int) Math.round(sum / weight));
    }
}
