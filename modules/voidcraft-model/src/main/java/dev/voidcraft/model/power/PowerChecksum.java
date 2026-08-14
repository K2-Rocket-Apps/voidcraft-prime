package dev.voidcraft.model.power;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

/**
 * Canonical fingerprint of a connectivity partition.
 *
 * <p>Network ids are session-stable and may differ across algorithms and reloads. Correctness
 * compares this fingerprint: sorted groups of sorted conducting node ids. Isolated damaged nodes
 * are omitted because they do not conduct.
 *
 * @param fingerprint canonical encoding of the partition
 */
public record PowerChecksum(String fingerprint) {

    public PowerChecksum {
        Objects.requireNonNull(fingerprint, "fingerprint");
    }

    /**
     * Fingerprint a set of conducting components.
     *
     * @param groups each group is one connected component
     * @return a checksum independent of network ids and insertion order
     */
    public static PowerChecksum ofGroups(Collection<? extends Collection<PowerNodeId>> groups) {
        Objects.requireNonNull(groups, "groups");
        List<String> encoded = new ArrayList<>();
        for (Collection<PowerNodeId> group : groups) {
            if (group.isEmpty()) {
                continue;
            }
            TreeSet<Long> ids = new TreeSet<>();
            for (PowerNodeId node : group) {
                ids.add(node.value());
            }
            encoded.add(join(ids));
        }
        encoded.sort(Comparator.naturalOrder());
        return new PowerChecksum(String.join("|", encoded));
    }

    /**
     * Fingerprint already-sorted groups of node ids.
     *
     * @param groups conducting components
     * @return a checksum independent of network ids
     */
    public static PowerChecksum ofNodeSets(Collection<Set<PowerNodeId>> groups) {
        return ofGroups(groups);
    }

    private static String join(TreeSet<Long> ids) {
        StringBuilder builder = new StringBuilder();
        boolean first = true;
        for (Long id : ids) {
            if (!first) {
                builder.append(',');
            }
            builder.append(id);
            first = false;
        }
        return builder.toString();
    }
}
