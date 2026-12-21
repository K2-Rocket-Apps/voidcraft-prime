package dev.voidcraft.model.collision;

import dev.voidcraft.model.damage.ContactSource;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** The unspent structural wave. The ledger alone owns the joules, never this checkpoint. */
public record CrushProgress(long allowance, Optional<Side> a, Optional<Side> b) {
    public CrushProgress {
        Objects.requireNonNull(a);
        Objects.requireNonNull(b);
        if (allowance < 0 || allowance > CollisionCaps.JOULES_CEILING) {
            throw new IllegalArgumentException("invalid deformation ceiling");
        }
    }

    /** Local cell with the faces through which a committed neighbour loads it. Zero for direct loads. */
    public record Candidate(BlockCell cell, int faces) {
        public Candidate {
            Objects.requireNonNull(cell);
            if (faces < 0 || faces >= 64) { throw new IllegalArgumentException("invalid face mask"); }
        }
    }

    /** Ordered, unprocessed neighbours. A restored driver samples them again, never replaying a plan. */
    public record Side(int ordinal, Rotation orientation, long frameVersion,
            ContactSource.Responsibility responsibility,
            ModelPoint centre, double area, double closing, double force, int layer,
            double pressure, boolean opening, List<Candidate> waiting) {
        public static final int MAX_WAITING = 32768;

        public Side {
            Objects.requireNonNull(orientation);
            Objects.requireNonNull(responsibility);
            waiting = List.copyOf(waiting);
            if (!(area > 0 && area <= 2 * CollisionCaps.CELLS_CEILING && force > 0 && Double.isFinite(force)
                    && closing > 0 && Double.isFinite(closing)) || ordinal < 0 || ordinal >= EpisodeRecord.MAX_PATCHES
                    || !Double.isFinite(pressure) || pressure < 0
                    || layer < 0 || layer > waiting.size() || waiting.size() > MAX_WAITING
                    || !Double.isFinite(centre.x()) || !Double.isFinite(centre.y()) || !Double.isFinite(centre.z())) {
                throw new IllegalArgumentException("invalid crush wave");
            }
        }
    }
}
