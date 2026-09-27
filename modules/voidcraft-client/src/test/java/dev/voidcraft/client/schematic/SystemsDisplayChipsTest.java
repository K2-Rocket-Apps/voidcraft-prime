package dev.voidcraft.client.schematic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.client.bridge.ConsoleText;
import dev.voidcraft.contract.systems.ShipSystemsProjection;
import dev.voidcraft.contract.systems.SystemsPowerSummary;
import dev.voidcraft.contract.systems.SystemsShieldFace;
import dev.voidcraft.model.shield.ShieldRegion;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The status chips: the whole ship in six figures, each the projection's and none invented. */
class SystemsDisplayChipsTest {

    @Test
    @DisplayName("one chip per mode after the overview, in tab order")
    void oneChipPerMode() {
        List<SystemsDisplayChips.Chip> chips = SystemsDisplayChips.of(SystemsFixtures.healthy(), null,
                Optional.of(0));
        List<SystemsDisplayMode> modes = new ArrayList<>();
        for (SystemsDisplayChips.Chip chip : chips) {
            modes.add(chip.mode());
        }
        assertEquals(List.of(SystemsDisplayMode.values()).subList(1, SystemsDisplayMode.values().length), modes);
    }

    @Test
    @DisplayName("a healthy ship reads healthy: full shields, every weapon ready, every room breathable")
    void healthyShip() {
        List<SystemsDisplayChips.Chip> chips = SystemsDisplayChips.of(SystemsFixtures.healthy(), null,
                Optional.of(0));
        assertEquals(ConsoleText.of("voidcraft.systems.chip.percent", 90), chips.get(0).value());
        assertEquals(ConsoleState.NORMAL, chips.get(0).state());
        assertEquals(ConsoleText.of("voidcraft.systems.chip.percent", 100), chips.get(1).value(), "load all served");
        assertEquals(ConsoleText.of("voidcraft.systems.chip.ratio", 3, 3), chips.get(2).value(),
                "two beams and a launcher");
        assertEquals(ConsoleText.of("voidcraft.systems.chip.all_ready"), chips.get(2).detail());
        assertEquals(ConsoleState.NORMAL, chips.get(3).state());
        assertEquals(ConsoleText.of("voidcraft.systems.chip.ratio", 2, 2), chips.get(4).value());
        assertEquals(ConsoleText.of("voidcraft.systems.contacts.none"), chips.get(5).detail());
    }

    @Test
    @DisplayName("a hurt ship reads hurt: a face down, the scram, the lost mount, the breach")
    void hurtShip() {
        List<SystemsDisplayChips.Chip> chips = SystemsDisplayChips.of(SystemsFixtures.hurt(), null, Optional.of(3));
        assertEquals(ConsoleState.CRITICAL, chips.get(0).state());
        assertEquals(ConsoleText.of("voidcraft.systems.chip.faces_down", 1), chips.get(0).detail());
        assertEquals(ConsoleState.CRITICAL, chips.get(1).state());
        assertEquals(ConsoleText.of("voidcraft.systems.chip.scrammed", 1), chips.get(1).detail());
        assertEquals(ConsoleText.of("voidcraft.systems.chip.ratio", 2, 3), chips.get(2).value());
        assertEquals(ConsoleText.of("voidcraft.systems.chip.weapons_lost", 1), chips.get(2).detail());
        assertEquals(ConsoleState.CRITICAL, chips.get(3).state());
        assertEquals(ConsoleText.of("voidcraft.systems.chip.breaches", 1), chips.get(3).detail());
        assertEquals(ConsoleState.CRITICAL, chips.get(4).state());
        assertEquals(ConsoleText.of("voidcraft.systems.chip.count", 3), chips.get(5).value());
    }

    @Test
    @DisplayName("what the server did not describe is a dash, never a healthy figure")
    void unreportedIsADash() {
        List<SystemsDisplayChips.Chip> chips = SystemsDisplayChips.of(ShipSystemsProjection.empty(), null,
                Optional.empty());
        ConsoleText dash = ConsoleText.of("voidcraft.systems.chip.dash");
        for (SystemsDisplayChips.Chip chip : chips) {
            assertEquals(dash, chip.value(), chip.mode().name());
            assertEquals(ConsoleState.DISABLED, chip.state(), chip.mode().name());
            assertEquals(0, chip.permille(), chip.mode().name());
        }
    }

    @Test
    @DisplayName("the shield figure follows the eased charges, and a lowered bank reads off")
    void shieldsFollowTheEasedCharge() {
        int[] shown = {500, 500, 500, 500, 500, 500};
        assertEquals(ConsoleText.of("voidcraft.systems.chip.percent", 50),
                SystemsDisplayChips.of(SystemsFixtures.healthy(), shown, Optional.empty()).get(0).value());
        SystemsFixtures.Builder lowered = SystemsFixtures.builder();
        for (int index = 0; index < lowered.faces.size(); index++) {
            lowered.faces.set(index, new SystemsShieldFace(ShieldRegion.values()[index], 0, 1_000, false, false, 1));
        }
        SystemsDisplayChips.Chip chip = SystemsDisplayChips.of(lowered.build(), null, Optional.empty()).get(0);
        assertEquals(ConsoleText.of("voidcraft.systems.chip.off"), chip.value());
        assertEquals(ConsoleState.DISABLED, chip.state());
    }

    @Test
    @DisplayName("a network short by a rounding error does not turn the power chip amber")
    void powerTolerance() {
        SystemsFixtures.Builder builder = SystemsFixtures.builder();
        builder.power = new SystemsPowerSummary(true, 1, 0, 900_000, 450_000, 1_000_000, 999_000, 0, 0);
        assertEquals(ConsoleState.NORMAL, SystemsDisplayChips.of(builder.build(), null, Optional.empty()).get(1)
                .state());
        builder.power = new SystemsPowerSummary(true, 1, 0, 900_000, 450_000, 1_000_000, 700_000, 0, 0);
        assertEquals(ConsoleState.WARNING, SystemsDisplayChips.of(builder.build(), null, Optional.empty()).get(1)
                .state());
    }

    @Test
    @DisplayName("every chip word has a string")
    void everyChipWordHasAString() throws IOException {
        JsonObject lang = SystemsFixtures.lang();
        Set<String> missing = new TreeSet<>();
        for (ShipSystemsProjection projection : List.of(SystemsFixtures.healthy(), SystemsFixtures.hurt(),
                ShipSystemsProjection.empty())) {
            for (Optional<Integer> contacts : List.of(Optional.<Integer>empty(), Optional.of(0), Optional.of(4))) {
                for (SystemsDisplayChips.Chip chip : SystemsDisplayChips.of(projection, null, contacts)) {
                    SystemsFixtures.collectMissing(chip.value(), lang, missing);
                    SystemsFixtures.collectMissing(chip.detail(), lang, missing);
                    if (!lang.has(chip.labelKey())) {
                        missing.add(chip.labelKey());
                    }
                }
            }
        }
        assertTrue(missing.isEmpty(), "chip keys with no string: " + missing);
    }
}
