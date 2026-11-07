package dev.voidcraft.adapter.fabric.client.transporter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.transporter.AppearanceMaterial;
import dev.voidcraft.model.transporter.HullAppearanceShell;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** ADR-0154 D3: the client draws a shell only once all of it has arrived, and the newest revision. */
class HullAppearanceClientTest {

    private static HullAppearanceShell shell(long revision) {
        byte[] cells = new byte[120 * 40 * 60];
        Random random = new Random(revision);
        for (int i = 0; i < cells.length; i++) {
            cells[i] = (byte) (random.nextInt(6) == 0 ? 1 + random.nextInt(2) : 0);
        }
        return new HullAppearanceShell(5, revision, true, 0, 0, 0, 120, 40, 60, 1f, List.of(
                new HullAppearanceShell.Material(AppearanceMaterial.HULL, Optional.empty()),
                new HullAppearanceShell.Material(AppearanceMaterial.GLASS, Optional.of("minecraft:glass"))), cells);
    }

    @AfterEach
    void forget() {
        HullAppearanceClient.reset();
    }

    @Test
    @DisplayName("chunks in any order make the shell once the last arrives; a newer revision replaces it")
    void assembles() {
        HullAppearanceShell first = shell(1);
        List<HullAppearanceShell.Chunk> chunks = new ArrayList<>(first.chunks());
        assertTrue(chunks.size() > 2, "split into several chunks: " + chunks.size());
        Collections.shuffle(chunks, new Random(3));
        for (int i = 0; i < chunks.size() - 1; i++) {
            HullAppearanceClient.accept(chunks.get(i));
            assertEquals(Optional.empty(), HullAppearanceClient.shellOf(5), "not drawn half arrived");
        }
        HullAppearanceClient.accept(chunks.get(chunks.size() - 1));
        assertEquals(first.filled(), HullAppearanceClient.shellOf(5).orElseThrow().filled());
        HullAppearanceShell second = shell(2);
        second.chunks().forEach(HullAppearanceClient::accept);
        assertEquals(2, HullAppearanceClient.shellOf(5).orElseThrow().revision());
    }
}
