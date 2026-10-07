package dev.voidcraft.bootstrap.scenario.cosco;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.viewscreen.ViewscreenImage;
import dev.voidcraft.client.viewscreen.ViewscreenPanel;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * ADR-0083: each of the Cosco's bridges carries a massive main viewscreen across its front wall — one legal
 * panel, every tile emitted as a screen facing into the bridge, with the bridge's air in front of it.
 */
class CoscoViewscreenTest {

    /** What may stand in front of a screen: nothing, or a carpet a player stands on. */
    private static final Set<CoscoBlocks.Block> UNDERFOOT = Set.of(CoscoBlocks.Block.GRAY_CARPET,
            CoscoBlocks.Block.RED_CARPET);

    @Test
    void theGeneratorUsesThePanelBound() {
        assertEquals(ViewscreenPanel.MAX_WIDTH, BridgeDeck.MAX_SCREEN_WIDTH);
        assertEquals(ViewscreenPanel.MAX_HEIGHT, BridgeDeck.MAX_SCREEN_HEIGHT);
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(HullProfile.class)
    void bothBridgesCarryAMassivePanelAcrossTheirFrontWall(HullProfile profile) {
        HullExpectations expect = HullExpectations.of(profile);
        CoscoRaster raster = CoscoRaster.of(profile);
        Map<String, List<BlockCell>> screens = new TreeMap<>();
        for (CoscoLayout.Reservation r : raster.hull.layout().reservations(CoscoLayout.ReservationKind.VIEWSCREEN)) {
            screens.computeIfAbsent(r.group(), g -> new ArrayList<>()).add(r.cell());
            assertEquals(BlockFacing.NORTH, r.facing().orElseThrow(), r.label() + " faces aft into its bridge");
        }
        assertEquals(Set.of("Main Bridge", "Battle Bridge"), screens.keySet());
        ViewscreenPanel main = panelOf("Main Bridge", screens.get("Main Bridge"), raster);
        ViewscreenPanel battle = panelOf("Battle Bridge", screens.get("Battle Bridge"), raster);
        // The main bridge's wall is widest at the deck and narrows under the dome; the largest rectangle on it
        // is sixteen tiles by eight. Issue #215's panels were at most eight by five, and hers were eight by three.
        assertEquals(expect.mainScreenWidth(), main.width(), "the main bridge's screen width");
        assertEquals(expect.mainScreenHeight(), main.height(), "the main bridge's screen height");
        // The battle bridge is one deck under the secondary hull's skin: deck to deckhead, doorway to doorway.
        assertEquals(expect.battleScreenWidth(), battle.width(), "the battle bridge's screen width");
        assertEquals(expect.battleScreenHeight(), battle.height(), "the battle bridge's screen height");
        ViewscreenImage mainImage = ViewscreenImage.forPanel(main.width(), main.height());
        ViewscreenImage battleImage = ViewscreenImage.forPanel(battle.width(), battle.height());
        assertTrue(mainImage.width() > 0 && battleImage.width() > 0, "each screen has an image to draw into");
        if (profile == HullProfile.COSCO) {
            assertEquals(1024, mainImage.width(), "1024×576 for her main");
            assertEquals(768, battleImage.width(), "768×432 for her battle");
        }
    }

    private static ViewscreenPanel panelOf(String bridge, List<BlockCell> cells, CoscoRaster raster) {
        assertNotNull(cells, bridge + " has a screen");
        ViewscreenPanel.Shape shape = ViewscreenPanel.shape(cells, ViewscreenPanel.Facing.NORTH);
        assertTrue(shape.formed(), bridge + ": " + shape.describe());
        for (BlockCell cell : cells) {
            assertEquals(CoscoBlocks.Block.VIEWSCREEN, raster.at(cell), bridge + " emits a screen at " + cell);
            assertEquals(BlockFacing.NORTH, raster.facingAt(cell.x(), cell.y(), cell.z()), bridge + " " + cell);
            CoscoBlocks.Block front = raster.at(cell.x(), cell.y(), cell.z() - 1);
            assertTrue(front == null || UNDERFOOT.contains(front),
                    bridge + ": " + front + " stands in front of the screen at " + cell);
            if (bridge.equals("Main Bridge")) {
                // The main bridge's wall is solid forward to her skin; the battle bridge's is one panel thick,
                // with the deck open beyond it, as its doorways need.
                CoscoBlocks.Block behind = raster.at(cell.x(), cell.y(), cell.z() + 1);
                assertNotNull(behind, bridge + ": the screen at " + cell + " has its wall behind it");
            }
        }
        return shape.panel().orElseThrow();
    }
}
