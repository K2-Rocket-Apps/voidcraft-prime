package dev.voidcraft.model.hull;

import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.space.ModelVector;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** A contact effect on the first ship, at a cell and with a normal in that ship's frame. Work is in joules. */
public record CrashPatch(ShipId shipA, Optional<ShipId> shipB, int sectionA, short cellA, long step,
        ModelVector normal, double slide, double crushed, double torn, double rubbed, Kind kind, byte cause,
        Rule rule, double shareA, double shareB, BlockTypeId materialA, BlockTypeId materialB, int cellsLost) {

    public static final int LIMIT = 24;

    public enum Kind {
        HULL, GROUND, SHIELD, POLARIZATION, GEAR, WATER
    }

    /** The decision made by the solver after applying the closing speed shares. */
    public record Rule(boolean holdsA, boolean holdsB, boolean noShieldContact) {
    }

    public CrashPatch {
        Objects.requireNonNull(shipA);
        Objects.requireNonNull(shipB);
        Objects.requireNonNull(kind);
        Objects.requireNonNull(rule);
        Objects.requireNonNull(materialA);
        Objects.requireNonNull(materialB);
        if (shipB.filter(shipA::equals).isPresent() || kind == Kind.HULL && shipB.isEmpty()
                || kind == Kind.GROUND && shipB.isPresent()) {
            throw new IllegalArgumentException("invalid crash participants");
        }
        if (sectionA < 0 || sectionA >= FrozenSection.SECTIONS || cellA < 0 || cellA >= FrozenSection.CELLS
                || step < 0 || Math.abs(normal.length() - 1) > 1e-6 || !nonnegative(slide)
                || !nonnegative(shareA) || shareA > 1 || !nonnegative(shareB) || shareB > 1) {
            throw new IllegalArgumentException("invalid crash address, normal or speeds");
        }
        checkWork(crushed, torn, rubbed, cellsLost);
    }

    private static boolean nonnegative(double value) {
        return Double.isFinite(value) && value >= 0;
    }

    private static void checkWork(double crushed, double torn, double rubbed, int cellsLost) {
        if (!nonnegative(crushed) || !nonnegative(torn) || !nonnegative(rubbed) || cellsLost < 0
                || !Double.isFinite(crushed + torn + rubbed)) {
            throw new IllegalArgumentException("invalid crash work or loss");
        }
    }

    public record LeftOut(int count, double crushed, double torn, double rubbed, int cellsLost) {
        public LeftOut {
            if (count < 0) {
                throw new IllegalArgumentException("negative patch count");
            }
            checkWork(crushed, torn, rubbed, cellsLost);
        }
    }

    /** A single contact group on one absolute simulation step. */
    public record Group(long step, List<CrashPatch> patches, LeftOut leftOut) {
        public Group {
            Objects.requireNonNull(leftOut);
            patches = List.copyOf(patches);
            if (step < 0 || patches.size() > LIMIT || patches.stream().anyMatch(patch -> patch.step() != step)) {
                throw new IllegalArgumentException("invalid group size or patch step");
            }
        }
    }
}
