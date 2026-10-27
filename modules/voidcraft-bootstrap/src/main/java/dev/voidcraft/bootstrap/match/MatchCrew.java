package dev.voidcraft.bootstrap.match;

import dev.voidcraft.application.match.MatchRole;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Who crews which ship at which seat (Issue #316, ADR-0143 D2): server state, decided once when a match starts and
 * changed only by a validated role request.
 *
 * <p>Ships are dealt as Issue #314 dealt them: in the order the match was started with, side A then side B, and
 * within a side to each of its ships in turn, so the sides differ by at most one participant and so do a side's
 * ships. Then each ship's participants, in that same order, are given the seat they asked for if nobody on her was
 * given it first, and everyone left over the first seat in {@link MatchRole}'s order nobody on her holds. No two
 * people of one ship ever hold one seat.
 */
public final class MatchCrew {

    /** One participant's post: the ship they crew, and the seat they hold on her. */
    public record Post(MatchRuntime.Slot slot, MatchRole role) {
        public Post {
            Objects.requireNonNull(slot, "slot");
            Objects.requireNonNull(role, "role");
        }
    }

    private MatchCrew() {
    }

    /**
     * @param people the participants, in the order the match was started with
     * @param preferred each participant's preferred seat, if they named one
     * @param definition the match
     * @param slots every ship of the match
     * @return each participant's post, in the order given
     * @throws IllegalArgumentException when a ship would be given more people than she has seats
     */
    public static Map<UUID, Post> assign(List<UUID> people, Map<UUID, MatchRole> preferred,
            MatchDefinition definition, List<MatchRuntime.Slot> slots) {
        Objects.requireNonNull(people, "people");
        Objects.requireNonNull(preferred, "preferred");
        Map<UUID, MatchRuntime.Slot> ships = deal(people, definition, slots);
        Map<MatchRuntime.Slot, List<UUID>> aboard = new LinkedHashMap<>();
        ships.forEach((person, slot) -> aboard.computeIfAbsent(slot, key -> new ArrayList<>()).add(person));
        Map<UUID, MatchRole> roles = new LinkedHashMap<>();
        for (Map.Entry<MatchRuntime.Slot, List<UUID>> ship : aboard.entrySet()) {
            MatchRuntime.Slot slot = ship.getKey();
            if (ship.getValue().size() > slot.hull().seats()) {
                throw new IllegalArgumentException(slot.name() + " has " + slot.hull().seats() + " seats, not "
                        + ship.getValue().size() + " (one human a seat, ADR-0120 D2)");
            }
            EnumSet<MatchRole> taken = EnumSet.noneOf(MatchRole.class);
            for (UUID person : ship.getValue()) {
                MatchRole wanted = preferred.get(person);
                if (wanted != null && taken.add(wanted)) {
                    roles.put(person, wanted);
                }
            }
            for (UUID person : ship.getValue()) {
                if (!roles.containsKey(person)) {
                    MatchRole free = firstFree(taken).orElseThrow();
                    taken.add(free);
                    roles.put(person, free);
                }
            }
        }
        Map<UUID, Post> posts = new LinkedHashMap<>();
        for (UUID person : people) {
            MatchRuntime.Slot slot = ships.get(person);
            if (slot != null) {
                posts.put(person, new Post(slot, roles.get(person)));
            }
        }
        return posts;
    }

    /**
     * @param taken the seats held
     * @return the first seat in the fair default order not held, if any
     */
    public static Optional<MatchRole> firstFree(java.util.Set<MatchRole> taken) {
        for (MatchRole role : MatchRole.values()) {
            if (!taken.contains(role)) {
                return Optional.of(role);
            }
        }
        return Optional.empty();
    }

    /** Issue #314's dealing of ships, unchanged. */
    static Map<UUID, MatchRuntime.Slot> deal(List<UUID> people, MatchDefinition definition,
            List<MatchRuntime.Slot> slots) {
        Map<UUID, MatchRuntime.Slot> crew = new LinkedHashMap<>();
        MatchSide[] sides = MatchSide.values();
        int perSide = definition.shipsPerSide();
        for (int i = 0; i < people.size(); i++) {
            MatchSide side = sides[i % sides.length];
            int index = (i / sides.length) % perSide + 1;
            UUID person = people.get(i);
            slots.stream().filter(slot -> slot.side() == side && slot.index() == index).findFirst()
                    .ifPresent(slot -> crew.put(person, slot));
        }
        return crew;
    }
}
