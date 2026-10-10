package dev.voidcraft.model.content;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.celestial.CelestialKind;
import dev.voidcraft.model.celestial.SkyAppearance;
import dev.voidcraft.model.space.BlockFacing;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class VesselLedgerTypesTest {

    private static final CelestialKey KEY = new CelestialKey("voidcraft", "skiff");

    private static VesselLedgerRecord record(CelestialKey key, int revision, VesselRecordState state) {
        return new VesselLedgerRecord(key, revision, state, 0xabcdL, 10L);
    }

    @Test
    @DisplayName("with adds a new record at the end, and replaces by key and revision in place")
    void with() {
        VesselLedgerSnapshot ledger = VesselLedgerSnapshot.empty()
                .with(record(KEY, 1, VesselRecordState.SPAWNING))
                .with(record(new CelestialKey("voidcraft", "other"), 1, VesselRecordState.STANDING))
                .with(record(KEY, 2, VesselRecordState.SPAWNING));
        assertEquals(3, ledger.records().size());
        VesselLedgerSnapshot moved = ledger.with(record(KEY, 1, VesselRecordState.STANDING));
        assertEquals(3, moved.records().size());
        assertEquals(VesselRecordState.STANDING, moved.records().get(0).state(), "replaced where it was");
        assertEquals(KEY, moved.records().get(0).key());
        assertEquals(2, moved.records().get(2).revision());
    }

    @Test
    @DisplayName("1,025 records are refused, and so is a duplicate of key and revision")
    void bounds() {
        List<VesselLedgerRecord> many = new ArrayList<>();
        for (int i = 0; i < VesselLedgerSnapshot.MAX_RECORDS; i++) {
            many.add(record(new CelestialKey("pack", "v" + i), 1, VesselRecordState.STANDING));
        }
        VesselLedgerSnapshot full = new VesselLedgerSnapshot(many);
        assertEquals(1_024, full.records().size());
        assertThrows(IllegalArgumentException.class,
                () -> full.with(record(new CelestialKey("pack", "one-more"), 1, VesselRecordState.STANDING)));
        assertThrows(IllegalArgumentException.class, () -> new VesselLedgerSnapshot(List.of(
                record(KEY, 1, VesselRecordState.SPAWNING), record(KEY, 1, VesselRecordState.STANDING))));
    }

    @Test
    @DisplayName("moved keeps everything but the state and the tick")
    void moved() {
        VesselLedgerRecord begun = record(KEY, 3, VesselRecordState.SPAWNING);
        VesselLedgerRecord standing = begun.moved(VesselRecordState.STANDING, 99L);
        assertEquals(new VesselLedgerRecord(KEY, 3, VesselRecordState.STANDING, 0xabcdL, 99L), standing);
        assertThrows(IllegalArgumentException.class, () -> record(KEY, 0, VesselRecordState.SPAWNING));
    }

    @Test
    @DisplayName("the states are written by ordinal, so their order is part of the file format")
    void stateOrder() {
        assertEquals(List.of("SPAWNING", "STANDING", "REMOVED"),
                java.util.Arrays.stream(VesselRecordState.values()).map(Enum::name).toList());
    }

    @Test
    @DisplayName("a declaration is a tracked reference unless it carries a spawn, and a spawn is bounded")
    void spawn() {
        SkyAppearance look = SkyAppearance.defaultFor(CelestialKind.PLANET);
        assertEquals(Optional.empty(), new VesselDeclaration(KEY, look).spawn());
        VesselSpawn spawn = new VesselSpawn(new CelestialKey("voidcraft", "survey_skiff"), 1, 150_000L, 128L, 400L,
                BlockFacing.WEST);
        assertEquals(Optional.of(spawn), new VesselDeclaration(KEY, look, Optional.of(spawn)).spawn());
        CelestialKey template = new CelestialKey("voidcraft", "survey_skiff");
        assertThrows(IllegalArgumentException.class, () -> new VesselSpawn(template, 0, 0, 0, 0, BlockFacing.NORTH));
        assertThrows(IllegalArgumentException.class,
                () -> new VesselSpawn(template, 10_000, 0, 0, 0, BlockFacing.NORTH));
        assertThrows(IllegalArgumentException.class, () -> new VesselSpawn(template, 1, 0, 0, 0, BlockFacing.UP));
    }

    @Test
    @DisplayName("what a spawn asked for changes its fingerprint when the place or the bow changes")
    void specFingerprint() {
        VesselTemplate template = new VesselTemplate(new CelestialKey("voidcraft", "survey_skiff"), "",
                List.of(new VesselTemplate.Block(new dev.voidcraft.model.space.BlockCell(0, 1, 0),
                        new dev.voidcraft.model.block.BlockTypeId("voidcraft", "hull_plating"), Optional.empty())),
                List.of());
        CelestialKey tk = template.key();
        VesselSpawn base = new VesselSpawn(tk, 1, 10L, 128L, 20L, BlockFacing.SOUTH);
        long fingerprint = VesselSpec.fingerprint(template, base);
        assertEquals(fingerprint, VesselSpec.fingerprint(template, base));
        assertEquals(fingerprint,
                VesselSpec.fingerprint(template, new VesselSpawn(tk, 9, 10L, 128L, 20L, BlockFacing.SOUTH)),
                "the revision is the ledger's key, not part of what was asked for");
        assertNotEquals(fingerprint,
                VesselSpec.fingerprint(template, new VesselSpawn(tk, 1, 11L, 128L, 20L, BlockFacing.SOUTH)));
        assertNotEquals(fingerprint,
                VesselSpec.fingerprint(template, new VesselSpawn(tk, 1, 10L, 128L, 20L, BlockFacing.WEST)));
    }
}
