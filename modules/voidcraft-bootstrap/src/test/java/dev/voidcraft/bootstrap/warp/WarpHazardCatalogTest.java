package dev.voidcraft.bootstrap.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.voidcraft.domain.warp.WarpHazards;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Issue #43, ADR-0171 D7: the warp hazards the server reads, strictly, the operator's file laid over the jar's. */
class WarpHazardCatalogTest {

    @Test
    void theShippedFileGivesEveryShippedLaneOneHazard(@TempDir Path world) {
        List<WarpHazards.Spec> hazards = WarpHazardCatalog.load(world);
        assertEquals(5, hazards.size());
        assertEquals(5, hazards.stream().map(WarpHazards.Spec::lane).distinct().count());
    }

    @Test
    void aBadEntryIsRefusedByIdAndTheRestStand() {
        Map<String, WarpHazards.Spec> into = new LinkedHashMap<>();
        WarpHazardCatalog.read("""
                {"schema": 1, "hazards": [
                  {"id": "good", "lane": "voidcraft:lane/a-b", "kind": "drag", "magnitude": 20},
                  {"id": "too-much", "lane": "voidcraft:lane/a-b", "kind": "DRAG", "magnitude": 900},
                  {"id": "odd-key", "lane": "voidcraft:lane/a-b", "kind": "DISCLOSE", "colour": "red"},
                  {"id": "no-such-kind", "lane": "voidcraft:lane/a-b", "kind": "WORMHOLE"}
                ]}""", "test", into);
        assertEquals(List.of("good"), List.copyOf(into.keySet()));
    }

    @Test
    void theOverlayReplacesAndRemovesByIdOverTheJar(@TempDir Path world) throws IOException {
        Files.writeString(world.resolve(WarpHazardCatalog.OPERATOR_HAZARDS), """
                {"schema": 1, "hazards": [
                  {"id": "sol-barnard-shear-drag", "lane": "voidcraft:lane/sol-barnard", "kind": "DRAG",
                   "magnitude": 90},
                  {"id": "sol-vael-collapse-interdiction", "enabled": false}
                ]}""");
        List<WarpHazards.Spec> hazards = WarpHazardCatalog.load(world);
        assertEquals(4, hazards.size());
        assertEquals(90, hazards.stream().filter(h -> h.id().equals("sol-barnard-shear-drag")).findFirst()
                .orElseThrow().magnitude());
    }

    @Test
    void anotherSchemaIsNotRead() {
        assertThrows(IllegalArgumentException.class, () -> WarpHazardCatalog.read("{\"schema\": 2}", "test",
                new LinkedHashMap<>()));
    }
}
