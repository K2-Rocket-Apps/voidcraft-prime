package dev.voidcraft.engine.contact;

import dev.voidcraft.engine.rule.ContactAnswer;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.Objects;
import java.util.Optional;

/**
 * One place where a body touched something in one step. Sound, sparks and shaking are made from it.
 *
 * @param step         the step it happened in
 * @param contact      the contact it belongs to
 * @param kind         what was touched
 * @param place        the middle of the patch
 * @param direction    the way the first body was pushed, one metre long
 * @param slidingSpeed metres a second along the patch
 * @param crushing     joules spent on crushing here
 * @param tearing      joules spent on tearing here
 * @param rubbing      joules spent on rubbing here
 * @param first        the block of the first body
 * @param second       the block of the other body or of the ground
 * @param cellsLost    how many cells were lost here
 * @param impact       strongest push on the first body in its own grid, if a block witnessed that push
 * @param answer       whether blocks may break in this contact, and the share of the closing speed each side brought
 */
public record ContactPatch(long step, ContactId contact, PatchKind kind, WorldPoint place, WorldVector direction,
        double slidingSpeed, double crushing, double tearing, double rubbing, BlockTypeId first, BlockTypeId second,
        int cellsLost, Optional<Impact> impact, ContactAnswer answer) {

    /** Captured before integration, damage, splitting or a later turn can move the apparent point of impact. */
    public record Impact(BlockCell cell, ModelVector normal) {
        public Impact {
            Objects.requireNonNull(cell);
            if (Math.abs(normal.length() - 1) > 1e-6) {
                throw new IllegalArgumentException("non-unit impact normal");
            }
        }
    }

    public ContactPatch(long step, ContactId contact, PatchKind kind, WorldPoint place, WorldVector direction,
            double slidingSpeed, double crushing, double tearing, double rubbing, BlockTypeId first, BlockTypeId second,
            int cellsLost, ContactAnswer answer) {
        this(step, contact, kind, place, direction, slidingSpeed, crushing, tearing, rubbing, first, second,
                cellsLost, Optional.empty(), answer);
    }

    public ContactPatch {
        Objects.requireNonNull(contact, "contact");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(place, "place");
        Objects.requireNonNull(direction, "direction");
        Objects.requireNonNull(first, "first");
        Objects.requireNonNull(second, "second");
        Objects.requireNonNull(impact, "impact");
        Objects.requireNonNull(answer, "answer");
    }

    /** All the work spent here. The biggest patches by this number are reported one by one. */
    public double work() {
        return crushing + tearing + rubbing;
    }
}
