package dev.voidcraft.bootstrap.match;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.voidcraft.application.match.MatchRole;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockRegion;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Issue #316's assignment: distinct seats on each ship, preferences honoured first come, a fair default after. */
class MatchCrewTest {

    private static final BlockRegion SPOT = BlockRegion.between(new BlockCell(0, 0, 0), new BlockCell(1, 1, 1));

    private static List<MatchRuntime.Slot> slots(int perSide) {
        List<MatchRuntime.Slot> slots = new ArrayList<>();
        for (MatchSide side : MatchSide.values()) {
            for (int i = 1; i <= perSide; i++) {
                slots.add(new MatchRuntime.Slot("Endeavour " + side + i, side, MatchHull.ENDEAVOUR, i, 0, 0,
                        BlockFacing.NORTH, SPOT));
            }
        }
        return slots;
    }

    private static List<UUID> people(int count) {
        List<UUID> people = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            people.add(new UUID(316, i));
        }
        return people;
    }

    @Test
    void fourPeopleOnTwoShipsHoldDistinctSeatsInTheFairOrder() {
        List<UUID> four = people(4);
        Map<UUID, MatchCrew.Post> posts = MatchCrew.assign(four, Map.of(), MatchDefinition.alphaFleetBattle(1),
                slots(1));
        assertEquals(MatchSide.A, posts.get(four.get(0)).slot().side());
        assertEquals(MatchSide.B, posts.get(four.get(1)).slot().side());
        assertEquals(MatchRole.HELM, posts.get(four.get(0)).role());
        assertEquals(MatchRole.HELM, posts.get(four.get(1)).role(), "each ship's first is her helmsman");
        assertEquals(MatchRole.TACTICAL, posts.get(four.get(2)).role());
        assertEquals(MatchRole.TACTICAL, posts.get(four.get(3)).role());
    }

    @Test
    void aPreferenceIsHonouredFirstComeAndTheRestFillAround() {
        List<UUID> three = people(5);
        // 0, 2 and 4 are dealt side A.
        Map<UUID, MatchRole> wants = Map.of(three.get(0), MatchRole.ENGINEERING, three.get(2),
                MatchRole.ENGINEERING, three.get(4), MatchRole.HELM);
        Map<UUID, MatchCrew.Post> posts = MatchCrew.assign(three, wants, MatchDefinition.alphaFleetBattle(1),
                slots(1));
        assertEquals(MatchRole.ENGINEERING, posts.get(three.get(0)).role(), "first to ask");
        assertEquals(MatchRole.HELM, posts.get(three.get(4)).role());
        assertEquals(MatchRole.TACTICAL, posts.get(three.get(2)).role(),
                "asked for a taken seat: the first free one in order");
    }

    @Test
    void aFullShipHoldsEveryRoleOnceAndOneMoreIsRefused() {
        List<UUID> sixteen = people(16);
        Map<UUID, MatchCrew.Post> posts = MatchCrew.assign(sixteen, Map.of(), MatchDefinition.alphaFleetBattle(1),
                slots(1));
        for (MatchSide side : MatchSide.values()) {
            Set<MatchRole> held = new HashSet<>();
            posts.values().stream().filter(post -> post.slot().side() == side)
                    .forEach(post -> assertEquals(true, held.add(post.role()), "no seat twice: " + post));
            assertEquals(8, held.size());
        }
        assertThrows(IllegalArgumentException.class, () -> MatchCrew.assign(people(17), Map.of(),
                MatchDefinition.alphaFleetBattle(1), slots(1)));
    }
}
