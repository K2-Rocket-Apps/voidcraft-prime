package dev.voidcraft.client.schematic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.client.schematic.SystemsDisplayChanges.Flash;
import dev.voidcraft.contract.systems.ShipSystemsProjection;
import dev.voidcraft.contract.systems.SystemsHullDamage;
import dev.voidcraft.contract.systems.SystemsShieldFace;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.space.BlockCell;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** What lights up on the hologram: only what the server says got worse, where it got worse. */
class SystemsDisplayChangesTest {

    @Test
    @DisplayName("an unchanged ship flashes nothing, however hurt it is")
    void unchangedIsQuiet() {
        assertTrue(SystemsDisplayChanges.between(SystemsFixtures.hurt(), SystemsFixtures.hurt()).isEmpty());
        assertTrue(SystemsDisplayChanges.between(SystemsFixtures.healthy(), SystemsFixtures.healthy()).isEmpty());
    }

    @Test
    @DisplayName("a fight's worth of news lights up each place it happened, the critical first")
    void newsLightsItsPlace() {
        List<Flash> flashes = SystemsDisplayChanges.between(SystemsFixtures.healthy(), SystemsFixtures.hurt());
        List<ConsoleState> states = flashes.stream().map(Flash::state).toList();
        int firstWarning = states.indexOf(ConsoleState.WARNING);
        assertTrue(firstWarning < 0 || !states.subList(firstWarning, states.size()).contains(ConsoleState.CRITICAL),
                "critical before warning: " + states);
        assertTrue(flashes.contains(new Flash(3.5, 2.5, 0.5, java.util.Optional.empty(), ConsoleState.CRITICAL)),
                "the new breach");
        assertTrue(flashes.stream().anyMatch(flash -> flash.face().equals(java.util.Optional.of(ShieldRegion.AFT))),
                "the face that fell");
        assertTrue(flashes.contains(new Flash(0.5, 1.5, -8.5, java.util.Optional.empty(), ConsoleState.CRITICAL)),
                "the scrammed core");
        assertTrue(flashes.contains(new Flash(2.5, 1.5, 9.5, java.util.Optional.empty(), ConsoleState.CRITICAL)),
                "the destroyed mount");
        assertTrue(flashes.contains(new Flash(3.5, 1.5, 0.5, java.util.Optional.empty(), ConsoleState.WARNING)),
                "the hull block that was hit");
    }

    @Test
    @DisplayName("a face that takes a hit flashes; one recharging does not")
    void faceHits() {
        SystemsFixtures.Builder hit = SystemsFixtures.builder();
        hit.faces.set(0, new SystemsShieldFace(ShieldRegion.FORWARD, 700, 1_000, true, false, 1));
        List<Flash> flashes = SystemsDisplayChanges.between(SystemsFixtures.healthy(), hit.build());
        assertEquals(1, flashes.size());
        assertEquals(ShieldRegion.FORWARD, flashes.get(0).face().orElseThrow());
        assertEquals(ConsoleState.WARNING, flashes.get(0).state());
        assertTrue(SystemsDisplayChanges.between(hit.build(), SystemsFixtures.healthy()).isEmpty(),
                "getting better is not news the display shouts");
    }

    @Test
    @DisplayName("a cell that only moved into a capped list is not news; one missing from a complete list is")
    void cappedListsDoNotFlashOnAGuess() {
        SystemsFixtures.Builder before = SystemsFixtures.builder();
        SystemsFixtures.Builder after = SystemsFixtures.builder();
        for (int i = 0; i < ShipSystemsProjection.MAXIMUM_BREACHES; i++) {
            before.breaches.add(new BlockCell(i, 0, 0));
            after.breaches.add(new BlockCell(i + 1, 0, 0));
        }
        before.omittedBreaches = 5;
        after.omittedBreaches = 4;
        // A repair sealed cell 0; cell 64 was already open, past the cut, and only now made the list.
        assertTrue(SystemsDisplayChanges.between(before.build(), after.build()).isEmpty(),
                "a breach that was already open is not a breach opening");

        SystemsFixtures.Builder hitBefore = SystemsFixtures.builder();
        hitBefore.damage.add(new SystemsHullDamage(new BlockCell(1, 1, 1), 100));
        hitBefore.damagedBlocks = 40;
        SystemsFixtures.Builder hitAfter = SystemsFixtures.builder();
        hitAfter.damage.add(new SystemsHullDamage(new BlockCell(2, 1, 1), 400));
        hitAfter.damagedBlocks = 40;
        assertTrue(SystemsDisplayChanges.between(hitBefore.build(), hitAfter.build()).isEmpty(),
                "a block that was already at 400 before it made the list is not a hit");
        hitBefore.damagedBlocks = -1;
        assertEquals(List.of(new Flash(2.5, 1.5, 1.5, java.util.Optional.empty(), ConsoleState.WARNING)),
                SystemsDisplayChanges.between(hitBefore.build(), hitAfter.build()),
                "against a complete list, a block that was not on it was whole");
    }

    @Test
    @DisplayName("a catastrophe raises at most its cap of flashes")
    void flashesAreCapped() {
        SystemsFixtures.Builder wrecked = SystemsFixtures.builder();
        for (int i = 0; i < 64; i++) {
            wrecked.breaches.add(new BlockCell(i, 0, 0));
        }
        ShipSystemsProjection after = wrecked.build();
        assertEquals(SystemsDisplayChanges.MAX_FLASHES,
                SystemsDisplayChanges.between(SystemsFixtures.healthy(), after).size());
    }
}
