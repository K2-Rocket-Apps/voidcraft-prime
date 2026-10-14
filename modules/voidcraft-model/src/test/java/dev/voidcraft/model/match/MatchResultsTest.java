package dev.voidcraft.model.match;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class MatchResultsTest {
    @Test
    void snapshotOwnsRosterRolesAndWeapons() {
        var players = new ArrayList<UUID>();
        players.add(UUID.randomUUID());
        var roles = new EnumMap<MatchResults.Role, Long>(MatchResults.Role.class);
        roles.put(MatchResults.Role.HELM, 5L);
        var weapons = new ArrayList<MatchResults.WeaponCount>();
        weapons.add(new MatchResults.WeaponCount(MatchResults.Family.BEAM, 3, 2));
        var totals = new MatchResults.Totals(1, 2, 3, 4, 0, 0, 0, 0, 0, 5, weapons);
        var actor = new MatchResults.ActorRow(42, Optional.of(players.get(0)), "Pilot", false, 0, 0,
                totals, roles);
        var result = new MatchResults(UUID.randomUUID(), "fleet", "DRAW", "time", -1, players,
                List.of(new MatchResults.ShipRow(0, "Ship", 0, "OPERATIONAL", totals)), List.of(actor),
                List.of(new MatchResults.SideRow(0, totals)), List.of(),
                new MatchResults.Timings(1, 5, 0), new MatchResults.TickStats(0, 0, 0, 0, 0));
        players.clear();
        roles.clear();
        weapons.clear();
        assertEquals(1, result.participants().size());
        assertEquals(5L, result.actors().get(0).roleTicks().get(MatchResults.Role.HELM));
        assertEquals(1, result.actors().get(0).totals().weapons().size());
        assertThrows(UnsupportedOperationException.class, () -> result.actors().clear());
    }

    @Test
    void negativeDamageAndDuplicateFamiliesAreRefused() {
        assertThrows(IllegalArgumentException.class,
                () -> new MatchResults.Totals(-1, 0, 0, 0, 0, 0, 0, 0, 0, 0, List.of()));
        var weapon = new MatchResults.WeaponCount(MatchResults.Family.BEAM, 2, 1);
        assertThrows(IllegalArgumentException.class,
                () -> new MatchResults.Totals(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, List.of(weapon, weapon)));
    }
}
