package dev.voidcraft.client.schematic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.client.bridge.ConsoleText;
import dev.voidcraft.client.schematic.SystemsDisplayPresentation.BarRow;
import dev.voidcraft.client.schematic.SystemsDisplayPresentation.Row;
import dev.voidcraft.client.schematic.SystemsDisplayPresentation.Section;
import dev.voidcraft.client.schematic.SystemsDisplayPresentation.TextRow;
import dev.voidcraft.contract.systems.ShipSystemsProjection;
import dev.voidcraft.contract.systems.SystemsHullDefense;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.hullfield.BreachFieldPhase;
import dev.voidcraft.model.hullfield.HullFieldFaultCode;
import dev.voidcraft.model.hullfield.SectionState;
import dev.voidcraft.model.hullfield.StealthMode;
import dev.voidcraft.model.hullfield.StealthPhase;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.TreeSet;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0158: the Master Systems Display's Defense mode — its card, its chip, the alerts it pins, what it flashes, and
 * the veil the stealth field draws over the hologram — all from the server's report.
 */
class HullDefensePresentationTest {

    private static final AccessibilityConfig STANDARD = AccessibilityConfig.defaults();
    private static final AccessibilityConfig CALM = new AccessibilityConfig(true, true, false, 1.0, false, false);
    private static final BlockCell DEVICE = new BlockCell(-1, 1, -7);

    private static List<SystemsHullDefense.Section> sections(SectionState state, int charge) {
        List<SystemsHullDefense.Section> sections = new ArrayList<>();
        for (ShieldRegion region : ShieldRegion.values()) {
            sections.add(new SystemsHullDefense.Section(region, state, charge, false, 1_000));
        }
        return sections;
    }

    private static SystemsHullDefense defense(boolean polarized, List<SystemsHullDefense.Section> sections,
            List<SystemsHullDefense.Emitter> emitters, List<SystemsHullDefense.Field> fields,
            SystemsHullDefense.Stealth stealth) {
        return new SystemsHullDefense(polarized, 3, sections, emitters, 0,
                List.of(new SystemsHullDefense.Device(DEVICE, ComponentGrade.STANDARD, true, false, 100)), 0, fields,
                0, stealth, 9_000, 9_000);
    }

    private static SystemsHullDefense.Emitter emitter(int x, boolean online, boolean tripped, int heat) {
        return new SystemsHullDefense.Emitter(new BlockCell(x, 0, 0), ComponentGrade.STANDARD, online, tripped, heat,
                16, 0);
    }

    private static SystemsHullDefense.Stealth stealth(StealthMode mode, StealthPhase phase, int progress,
            int stability) {
        return new SystemsHullDefense.Stealth(mode, phase, progress, 300, stability, 900, 840,
                mode == StealthMode.CLOAK && phase != StealthPhase.OFF, Optional.empty());
    }

    private static ShipSystemsProjection with(SystemsHullDefense defense) {
        SystemsFixtures.Builder builder = SystemsFixtures.builder();
        builder.defense = Optional.of(defense);
        return builder.build();
    }

    private static SystemsHullDefense polarized() {
        return defense(true, sections(SectionState.ACTIVE, 800), List.of(emitter(0, true, false, 200)), List.of(),
                SystemsHullDefense.Stealth.off());
    }

    @Test
    @DisplayName("the Defense mode is the last tab, has its own accent, and draws every defense overlay in full")
    void theMode() {
        SystemsDisplayMode[] modes = SystemsDisplayMode.values();
        assertEquals(SystemsDisplayMode.DEFENSE, modes[modes.length - 1]);
        for (SystemsDisplayMode other : modes) {
            if (other != SystemsDisplayMode.DEFENSE) {
                assertTrue(other.accentRgb() != SystemsDisplayMode.DEFENSE.accentRgb(), other.name());
            }
        }
        assertEquals(1.0, SystemsDisplayMode.DEFENSE.weight(SystemsDisplayMode.Overlay.POLARIZATION));
        assertEquals(1.0, SystemsDisplayMode.DEFENSE.weight(SystemsDisplayMode.Overlay.HULL_FIELDS));
        assertEquals(1.0, SystemsDisplayMode.DEFENSE.weight(SystemsDisplayMode.Overlay.STEALTH));
        assertEquals(0.0, SystemsDisplayMode.POWER.weight(SystemsDisplayMode.Overlay.POLARIZATION));
        assertTrue(SystemsDisplayMode.DAMAGE.weight(SystemsDisplayMode.Overlay.HULL_FIELDS) > 0.5,
                "the damage mode shows the fields holding her holes");
    }

    @Test
    @DisplayName("emitters and cloaking devices are defense equipment, glowing with the shields, and named")
    void theEquipment() throws IOException {
        assertTrue(SystemsDisplayPresentation.isDefense("voidcraft:defense/hull_field_emitter"));
        assertTrue(SystemsDisplayPresentation.isDefense("voidcraft:defense/cloaking_device"));
        assertFalse(SystemsDisplayPresentation.isDefense("voidcraft:shield/emitter"));
        assertEquals(SchematicPalette.Family.SHIELDS,
                SystemsDisplayPresentation.familyOfType("voidcraft:defense/cloaking_device"));
        assertEquals(SchematicPalette.Family.SHIELDS, SchematicPalette.familyOf("voidcraft", "hull_field_emitter"));
        assertEquals(SchematicPalette.Family.SHIELDS,
                SchematicPalette.familyOf("voidcraft", "cloaking_device_capital"));
        JsonObject lang = SystemsFixtures.lang();
        assertTrue(lang.has(SystemsDisplayPresentation.typeKey("voidcraft:defense/hull_field_emitter")));
        assertTrue(lang.has(SystemsDisplayPresentation.typeKey("voidcraft:defense/cloaking_device")));
    }

    @Test
    @DisplayName("the card lists the plating, the stealth field, then the emitters and breach fields")
    void theCard() {
        List<SystemsHullDefense.Section> plating = new ArrayList<>(sections(SectionState.ACTIVE, 800));
        plating.set(ShieldRegion.PORT.ordinal(),
                new SystemsHullDefense.Section(ShieldRegion.PORT, SectionState.DEPLETED, 0, false, 1_000));
        SystemsHullDefense defense = defense(true, plating,
                List.of(emitter(0, true, false, 200), emitter(1, false, true, 820)),
                List.of(new SystemsHullDefense.Field(3, BreachFieldPhase.STABLE, 6, 760, 0, Optional.empty()),
                        new SystemsHullDefense.Field(4, BreachFieldPhase.COLLAPSED, 2, 0, 9, Optional.empty())),
                new SystemsHullDefense.Stealth(StealthMode.CLOAK, StealthPhase.ENGAGING, 400, 1_200, 450, 600, 840,
                        true, Optional.of(HullFieldFaultCode.UNSTABLE)));
        List<Section> sections = SystemsDisplayPresentation.modeSections(SystemsDisplayMode.DEFENSE, with(defense),
                null, Optional.empty());
        assertEquals(3, sections.size());
        assertEquals("voidcraft.systems.section.polarization_on", sections.get(0).title().key());
        assertEquals(6, sections.get(0).rows().size(), "a bar for every section");
        BarRow port = (BarRow) sections.get(0).rows().get(ShieldRegion.PORT.ordinal());
        assertEquals(ConsoleState.CRITICAL, port.state());
        assertEquals("voidcraft.systems.section.stealth", sections.get(1).title().key());
        assertTrue(keys(sections.get(1)).contains("voidcraft.systems.defense.progress"));
        assertTrue(keys(sections.get(1)).contains("voidcraft.systems.defense.weapons_locked"));
        BarRow load = bar(sections.get(1), "screen.voidcraft.defense.stealth.load");
        assertEquals(ConsoleState.CRITICAL, load.state(), "past the devices' rating");
        BarRow stability = bar(sections.get(1), "screen.voidcraft.defense.stealth.stability");
        assertEquals(ConsoleState.CRITICAL, stability.state());
        assertTrue(keys(sections.get(2)).contains("voidcraft.systems.defense.field_recovering"));
        TextRow emitters = (TextRow) sections.get(2).rows().get(0);
        assertEquals(ConsoleState.WARNING, emitters.state(), "one of two emitters online");
        BarRow worstEmitter = (BarRow) sections.get(2).rows().get(1);
        assertEquals(ConsoleState.CRITICAL, worstEmitter.state(), "the tripped emitter is listed first");
    }

    @Test
    @DisplayName("a hull without defenses says so, and every word on the card is in the lang file")
    void wordsExist() throws IOException {
        List<Section> none = SystemsDisplayPresentation.modeSections(SystemsDisplayMode.DEFENSE,
                SystemsFixtures.healthy(), null, Optional.empty());
        assertEquals("voidcraft.systems.defense.none", ((TextRow) none.get(0).rows().get(0)).text().key());
        JsonObject lang = SystemsFixtures.lang();
        TreeSet<String> missing = new TreeSet<>();
        List<SystemsHullDefense> cases = new ArrayList<>();
        for (StealthPhase phase : StealthPhase.values()) {
            for (SectionState state : SectionState.values()) {
                List<SystemsHullDefense.Field> fields = new ArrayList<>();
                for (BreachFieldPhase field : BreachFieldPhase.values()) {
                    fields.add(new SystemsHullDefense.Field(fields.size(), field, 3, 500,
                            field == BreachFieldPhase.COLLAPSED ? 4 : 0, Optional.empty()));
                }
                cases.add(defense(state != SectionState.OFF, sections(state, 500),
                        List.of(emitter(0, true, false, 0), emitter(1, false, true, 900), emitter(2, false, false, 0)),
                        fields, new SystemsHullDefense.Stealth(StealthMode.CAMOUFLAGE, phase, 300, 500, 700, 400, 1,
                                true, Optional.of(HullFieldFaultCode.values()[state.ordinal()]))));
            }
        }
        for (HullFieldFaultCode code : HullFieldFaultCode.values()) {
            SystemsFixtures.collectMissing(ConsoleText.of(SystemsDisplayPresentation.keyOf(
                    "voidcraft.systems.defense.fault", code)), lang, missing);
        }
        for (SystemsHullDefense defense : cases) {
            ShipSystemsProjection projection = with(defense);
            for (SystemsDisplayMode mode : SystemsDisplayMode.values()) {
                for (Section section : SystemsDisplayPresentation.modeSections(mode, projection, null,
                        Optional.of(0))) {
                    SystemsFixtures.collectMissing(section.title(), lang, missing);
                    for (Row row : section.rows()) {
                        SystemsFixtures.collectMissing(row instanceof TextRow text ? text.text()
                                : ((BarRow) row).label(), lang, missing);
                    }
                }
                for (SystemsDisplayCallouts.Callout callout : SystemsDisplayCallouts.of(projection, mode, 20)) {
                    SystemsFixtures.collectMissing(callout.text(), lang, missing);
                }
            }
            for (SystemsDisplayChips.Chip chip : SystemsDisplayChips.of(projection, null, Optional.of(0))) {
                SystemsFixtures.collectMissing(chip.value(), lang, missing);
                SystemsFixtures.collectMissing(chip.detail(), lang, missing);
                SystemsFixtures.collectMissing(ConsoleText.of(chip.labelKey()), lang, missing);
            }
        }
        SystemsFixtures.collectMissing(ConsoleText.of(SystemsDisplayMode.DEFENSE.key()), lang, missing);
        SystemsFixtures.collectMissing(ConsoleText.of(SystemsDisplayMode.DEFENSE.hintKey()), lang, missing);
        assertTrue(missing.isEmpty(), "missing lang keys: " + missing);
    }

    @Test
    @DisplayName("the chip leads with the stealth field while it works, else the weakest section, else OFF")
    void theChip() {
        SystemsDisplayChips.Chip off = chip(with(defense(false, sections(SectionState.OFF, 0),
                List.of(emitter(0, true, false, 0)), List.of(), SystemsHullDefense.Stealth.off())));
        assertEquals("voidcraft.systems.chip.off", off.value().key());
        assertEquals(ConsoleState.DISABLED, off.state());

        List<SystemsHullDefense.Section> low = new ArrayList<>(sections(SectionState.ACTIVE, 900));
        low.set(2, new SystemsHullDefense.Section(ShieldRegion.values()[2], SectionState.ACTIVE, 160, true, 900));
        SystemsDisplayChips.Chip weak = chip(with(defense(true, low, List.of(emitter(0, true, false, 0)), List.of(),
                SystemsHullDefense.Stealth.off())));
        assertEquals(160, weak.permille());
        assertEquals(ConsoleState.CRITICAL, weak.state());

        SystemsDisplayChips.Chip cloak = chip(with(defense(true, sections(SectionState.OFF, 0), List.of(), List.of(),
                stealth(StealthMode.CLOAK, StealthPhase.ACTIVE, 1_000, 1_000))));
        assertEquals("voidcraft.systems.chip.cloak", cloak.value().key());
        assertEquals(900, cloak.permille(), "while it holds, the concealment it buys");
        assertEquals(ConsoleState.NORMAL, cloak.state());

        SystemsDisplayChips.Chip none = chip(SystemsFixtures.healthy());
        assertEquals(ConsoleState.DISABLED, none.state());
        assertEquals("voidcraft.systems.defense.none", none.detail().key());
    }

    private static SystemsDisplayChips.Chip chip(ShipSystemsProjection projection) {
        List<SystemsDisplayChips.Chip> chips = SystemsDisplayChips.of(projection, null, Optional.of(0));
        assertEquals(SystemsDisplayMode.values().length - 1, chips.size(), "one chip per mode after the overview");
        SystemsDisplayChips.Chip last = chips.get(chips.size() - 1);
        assertEquals(SystemsDisplayMode.DEFENSE, last.mode());
        return last;
    }

    @Test
    @DisplayName("Defense pins a depleted section, a tripped emitter, a downed field and an unstable cloak")
    void theCallouts() {
        List<SystemsHullDefense.Section> plating = new ArrayList<>(sections(SectionState.ACTIVE, 800));
        plating.set(ShieldRegion.AFT.ordinal(),
                new SystemsHullDefense.Section(ShieldRegion.AFT, SectionState.DEPLETED, 0, false, 900));
        BlockRegion hole = BlockRegion.between(new BlockCell(4, 2, -3), new BlockCell(5, 3, -3));
        ShipSystemsProjection projection = with(defense(true, plating, List.of(emitter(0, false, true, 900)),
                List.of(new SystemsHullDefense.Field(4, BreachFieldPhase.COLLAPSED, 2, 0, 7, Optional.of(hole))),
                stealth(StealthMode.CLOAK, StealthPhase.ACTIVE, 1_000, 300)));
        List<SystemsDisplayCallouts.Kind> kinds = new ArrayList<>();
        for (SystemsDisplayCallouts.Callout callout : SystemsDisplayCallouts.of(projection, SystemsDisplayMode.DEFENSE,
                10)) {
            kinds.add(callout.kind());
        }
        assertTrue(kinds.contains(SystemsDisplayCallouts.Kind.PLATING_DEPLETED));
        assertTrue(kinds.contains(SystemsDisplayCallouts.Kind.EMITTER_TRIPPED));
        assertTrue(kinds.contains(SystemsDisplayCallouts.Kind.FIELD_DOWN));
        assertTrue(kinds.contains(SystemsDisplayCallouts.Kind.STEALTH_UNSTABLE));
        assertEquals(SystemsDisplayCallouts.Kind.FIELD_DOWN, kinds.get(0), "an open hole is worst");
        SystemsDisplayCallouts.Callout plate = SystemsDisplayCallouts.of(projection, SystemsDisplayMode.DEFENSE, 10)
                .stream().filter(c -> c.kind() == SystemsDisplayCallouts.Kind.PLATING_DEPLETED).findFirst()
                .orElseThrow();
        assertEquals(Optional.of(ShieldRegion.AFT), plate.face());
        assertTrue(SystemsDisplayCallouts.isPlating(plate.kind()));
        // The weapons mode is not about any of it.
        assertTrue(SystemsDisplayCallouts.of(projection, SystemsDisplayMode.WEAPONS, 10).stream()
                .noneMatch(c -> c.kind() == SystemsDisplayCallouts.Kind.FIELD_DOWN));
        // The overview: what threatens her, and her hiding on the card.
        List<Section> overview = SystemsDisplayPresentation.modeSections(SystemsDisplayMode.OVERVIEW, projection,
                null, Optional.of(0));
        assertTrue(keys(overview.get(0)).contains("voidcraft.systems.priority.stealth_locked"));
    }

    @Test
    @DisplayName("a section emptied, a field shot down, an emitter tripping and the field breaking each flash")
    void theFlashes() {
        BlockRegion hole = BlockRegion.between(new BlockCell(4, 2, -3), new BlockCell(5, 3, -3));
        SystemsHullDefense before = defense(true, sections(SectionState.ACTIVE, 800),
                List.of(emitter(0, true, false, 400)),
                List.of(new SystemsHullDefense.Field(4, BreachFieldPhase.STABLE, 2, 900, 0, Optional.of(hole))),
                stealth(StealthMode.CLOAK, StealthPhase.ACTIVE, 1_000, 900));
        List<SystemsHullDefense.Section> after = new ArrayList<>(sections(SectionState.ACTIVE, 800));
        after.set(0, new SystemsHullDefense.Section(ShieldRegion.values()[0], SectionState.DEPLETED, 0, false, 900));
        SystemsHullDefense now = defense(true, after, List.of(emitter(0, false, true, 900)),
                List.of(new SystemsHullDefense.Field(4, BreachFieldPhase.COLLAPSED, 2, 0, 9, Optional.of(hole))),
                new SystemsHullDefense.Stealth(StealthMode.CLOAK, StealthPhase.RECOVERY, 0, 1_400, 200, 0, 840, true,
                        Optional.of(HullFieldFaultCode.UNSTABLE)));
        List<SystemsDisplayChanges.Flash> flashes = SystemsDisplayChanges.between(with(before), with(now));
        assertTrue(flashes.stream().anyMatch(f -> f.plating() && f.face().equals(Optional.of(ShieldRegion.values()[0]))
                && f.state() == ConsoleState.CRITICAL), "the emptied section lights its own side");
        assertTrue(flashes.stream().anyMatch(f -> !f.plating() && f.face().isEmpty() && f.x() == 5.0
                && f.state() == ConsoleState.CRITICAL), "the downed field, at its middle");
        assertTrue(flashes.stream().anyMatch(f -> f.x() == DEVICE.x() + 0.5 && f.state() == ConsoleState.CRITICAL),
                "the field broke at its device");
        assertTrue(flashes.stream().anyMatch(f -> f.x() == 0.5 && f.state() == ConsoleState.WARNING),
                "the emitter tripped");
        assertTrue(SystemsDisplayChanges.between(with(before), with(before)).isEmpty(), "nothing got worse");
    }

    @Test
    @DisplayName("the veil rises as the field engages, is whole while it holds, falls as it drops, and tears unstable")
    void theVeil() {
        assertEquals(HullDefensePresentation.Veil.NONE, HullDefensePresentation.veilOf(Optional.of(polarized()),
                STANDARD));
        assertEquals(HullDefensePresentation.Veil.NONE, HullDefensePresentation.veilOf(Optional.empty(), STANDARD));
        HullDefensePresentation.Veil engaging = HullDefensePresentation.veilOf(Optional.of(defense(true,
                sections(SectionState.OFF, 0), List.of(), List.of(),
                stealth(StealthMode.CLOAK, StealthPhase.ENGAGING, 400, 1_000))), STANDARD);
        assertEquals(StealthMode.CLOAK, engaging.mode());
        assertEquals(0.4, engaging.amount(), 1e-9);
        assertEquals(1.0, engaging.ripple(), 1e-9);
        assertEquals(0.0, engaging.glitch(), 1e-9);
        HullDefensePresentation.Veil holding = HullDefensePresentation.veilOf(Optional.of(defense(true,
                sections(SectionState.OFF, 0), List.of(), List.of(),
                stealth(StealthMode.CAMOUFLAGE, StealthPhase.ACTIVE, 1_000, 450))), STANDARD);
        assertEquals(1.0, holding.amount(), 1e-9);
        assertTrue(holding.glitch() > 0.4, "an unstable field tears the image");
        HullDefensePresentation.Veil calm = HullDefensePresentation.veilOf(Optional.of(defense(true,
                sections(SectionState.OFF, 0), List.of(), List.of(),
                stealth(StealthMode.CAMOUFLAGE, StealthPhase.ACTIVE, 1_000, 450))), CALM);
        assertEquals(0.0, calm.glitch(), 1e-9, "reduced flashing takes the tearing out");
        HullDefensePresentation.Veil dropping = HullDefensePresentation.veilOf(Optional.of(defense(true,
                sections(SectionState.OFF, 0), List.of(), List.of(),
                stealth(StealthMode.CLOAK, StealthPhase.DISENGAGING, 750, 1_000))), STANDARD);
        assertEquals(0.25, dropping.amount(), 1e-9);
        assertEquals(0.5, holding.scaled(0.5).amount(), 1e-9);
    }

    @Test
    @DisplayName("reduced motion holds the plating's shimmer and sweep, and reduced flashing the depleted flicker")
    void accessibility() {
        SystemsHullDefense.Section active = new SystemsHullDefense.Section(ShieldRegion.FORWARD, SectionState.ACTIVE,
                700, false, 1_000);
        assertEquals(HullDefensePresentation.platingArgb(active, 0.0, 0.0, CALM),
                HullDefensePresentation.platingArgb(active, 3.0, 17.3, CALM));
        SystemsHullDefense.Section depleted = new SystemsHullDefense.Section(ShieldRegion.FORWARD,
                SectionState.DEPLETED, 0, false, 1_000);
        assertEquals(HullDefensePresentation.platingArgb(depleted, 0.0, 0.0, CALM),
                HullDefensePresentation.platingArgb(depleted, 5.0, 2.1, CALM));
        SystemsHullDefense.Section off = new SystemsHullDefense.Section(ShieldRegion.FORWARD, SectionState.OFF, 0,
                false, 1_000);
        assertTrue((HullDefensePresentation.platingArgb(off, 0.0, 0.0, STANDARD) >>> 24) < 0x20,
                "a section switched off is a ghost");
    }

    private static List<String> keys(Section section) {
        List<String> keys = new ArrayList<>();
        for (Row row : section.rows()) {
            keys.add(row instanceof TextRow text ? text.text().key() : ((BarRow) row).label().key());
        }
        return keys;
    }

    private static BarRow bar(Section section, String key) {
        for (Row row : section.rows()) {
            if (row instanceof BarRow bar && bar.label().key().equals(key)) {
                return bar;
            }
        }
        throw new AssertionError("no " + key);
    }
}
