package dev.voidcraft.domain.transporter;

import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.transporter.ProjectorRatings;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Which holographic projector table draws which transporter console's hologram (plan section 5.7): each console takes
 * the nearest in-service table within {@value ProjectorRatings#BINDING_REACH} cells (the larger axis distance) that has
 * {@value ProjectorRatings#CLEAR_ABOVE} clear cells above it, nearest pairs first, and a table serves one console.
 * Ties go to the lower cell, then the lower key, so the answer is the same on every tick.
 */
public final class ProjectorBinding {

    private ProjectorBinding() {
    }

    /**
     * @param consoles the ship's transporter consoles, by cell
     * @param projectors her projector tables
     * @param clear whether a cell is clear (air, or nothing that blocks a hologram)
     * @return each bound console's table
     */
    public static Map<BlockCell, ComponentRecord> bind(List<BlockCell> consoles, List<ComponentRecord> projectors,
            Predicate<BlockCell> clear) {
        Objects.requireNonNull(consoles, "consoles");
        Objects.requireNonNull(projectors, "projectors");
        Objects.requireNonNull(clear, "clear");
        record Pair(BlockCell console, ComponentRecord projector, int distance) {
        }
        List<Pair> pairs = new ArrayList<>();
        for (ComponentRecord projector : projectors) {
            if (!TransporterInstallations.inService(projector) || !clearAbove(projector.placement().cell(), clear)) {
                continue;
            }
            for (BlockCell console : consoles) {
                int distance = distance(console, projector.placement().cell());
                if (distance <= ProjectorRatings.BINDING_REACH) {
                    pairs.add(new Pair(console, projector, distance));
                }
            }
        }
        pairs.sort(Comparator.comparingInt(Pair::distance)
                .thenComparing(Pair::console, ProjectorBinding::compare)
                .thenComparingLong(pair -> pair.projector().key().value()));
        Map<BlockCell, ComponentRecord> bound = new LinkedHashMap<>();
        Set<Long> used = new HashSet<>();
        for (Pair pair : pairs) {
            if (!bound.containsKey(pair.console()) && used.add(pair.projector().key().value())) {
                bound.put(pair.console(), pair.projector());
            }
        }
        return bound;
    }

    private static boolean clearAbove(BlockCell cell, Predicate<BlockCell> clear) {
        for (int up = 1; up <= ProjectorRatings.CLEAR_ABOVE; up++) {
            if (!clear.test(new BlockCell(cell.x(), cell.y() + up, cell.z()))) {
                return false;
            }
        }
        return true;
    }

    private static int distance(BlockCell a, BlockCell b) {
        return Math.max(Math.abs(a.x() - b.x()), Math.max(Math.abs(a.y() - b.y()), Math.abs(a.z() - b.z())));
    }

    private static int compare(BlockCell a, BlockCell b) {
        int x = Integer.compare(a.x(), b.x());
        if (x != 0) {
            return x;
        }
        int y = Integer.compare(a.y(), b.y());
        return y != 0 ? y : Integer.compare(a.z(), b.z());
    }
}
