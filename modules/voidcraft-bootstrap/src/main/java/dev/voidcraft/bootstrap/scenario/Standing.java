package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import java.util.Comparator;
import java.util.Map;
import java.util.Objects;

/**
 * Where a scenario puts a player aboard and what they face, in a hull's blueprint cells: their feet on the deck of
 * one cell, their eyes turned to the centre of another.
 *
 * @param feet the cell they stand in
 * @param look the cell whose centre they look at
 */
record Standing(BlockCell feet, BlockCell look) {
    /** A standing player's eyes above their feet, blocks (the game's own). */
    static final double EYE_HEIGHT = 1.62;
    /** How far a survival player reaches to use a block, blocks from the eyes (the game's own). */
    static final double REACH = 4.5;
    /** Feet are put this far above the deck, so that a hull's rounding never puts them in it. */
    static final double FEET_LIFT = 0.05;

    Standing {
        Objects.requireNonNull(feet, "feet");
        Objects.requireNonNull(look, "look");
    }

    /**
     * At a hull's Helm: in the cell its face looks into, feet on the deck there, eyes on the console itself, so that
     * one press of use opens it (a live test of 2026-12-30 put a player told "you are at the Helm" on the bridge's
     * centreline with the Helm out of the picture).
     *
     * @param blueprint the hull
     * @param near a cell of the bridge meant, for a hull with more than one Helm: the nearest is taken
     * @return the standing
     * @throws IllegalArgumentException when the hull has no Helm, or none with a free cell before its face
     */
    static Standing atHelm(Blueprint blueprint, BlockCell near) {
        Map<BlockCell, Blueprint.Placement> blocks = blueprint.blocks();
        Map.Entry<BlockCell, Blueprint.Placement> helm = blocks.entrySet().stream()
                .filter(each -> each.getValue().type().equals(ScenarioHulls.HELM_CONSOLE))
                .filter(each -> each.getValue().facing().isPresent())
                .min(Comparator.comparingLong(each -> squared(each.getKey(), near)))
                .orElseThrow(() -> new IllegalArgumentException("the hull has no Helm console"));
        BlockFacing face = helm.getValue().facing().orElseThrow();
        BlockCell before = face.neighbourOf(helm.getKey());
        if (blocks.containsKey(before) || blocks.containsKey(before.offset(0, 1, 0))) {
            throw new IllegalArgumentException("the Helm at " + helm.getKey() + " has no free cell before its face");
        }
        return new Standing(before, helm.getKey());
    }

    private static long squared(BlockCell a, BlockCell b) {
        long dx = a.x() - b.x();
        long dy = a.y() - b.y();
        long dz = a.z() - b.z();
        return dx * dx + dy * dy + dz * dz;
    }

    /** @return the feet, in the blueprint's model space */
    ModelPoint feetInModel() {
        return new ModelPoint(feet.x() + 0.5, feet.y() + FEET_LIFT, feet.z() + 0.5);
    }

    /** @return the eyes, in the blueprint's model space */
    ModelPoint eyeInModel() {
        return new ModelPoint(feet.x() + 0.5, feet.y() + FEET_LIFT + EYE_HEIGHT, feet.z() + 0.5);
    }
}
