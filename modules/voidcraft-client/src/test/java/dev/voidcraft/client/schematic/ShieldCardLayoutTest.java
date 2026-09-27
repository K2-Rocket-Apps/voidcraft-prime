package dev.voidcraft.client.schematic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.contract.systems.ShipSystemsProjection;
import dev.voidcraft.contract.systems.SystemsShieldFace;
import dev.voidcraft.model.shield.ShieldRegion;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The Master Systems Display's Shields card lists all six faces — dorsal and ventral included —
 * and fits all six rows into the card however short it is, shrinking the plan first.
 */
class ShieldCardLayoutTest {

    @Test
    @DisplayName("the Shields card has a row for each of the six faces, dorsal and ventral included")
    void sixRows() {
        List<SystemsDisplayPresentation.Row> rows = SystemsDisplayPresentation.modeSections(
                SystemsDisplayMode.SHIELDS, withFaces(), new int[0], Optional.empty()).get(0).rows();
        assertEquals(ShieldRegion.values().length, rows.size());
        List<String> regions = new ArrayList<>();
        for (SystemsDisplayPresentation.Row row : rows) {
            SystemsDisplayPresentation.BarRow bar = (SystemsDisplayPresentation.BarRow) row;
            regions.add(((dev.voidcraft.client.bridge.ConsoleText) bar.label().args().get(0)).key());
        }
        assertTrue(regions.contains(SystemsDisplayPresentation.regionKey(ShieldRegion.DORSAL)), regions.toString());
        assertTrue(regions.contains(SystemsDisplayPresentation.regionKey(ShieldRegion.VENTRAL)), regions.toString());
    }

    @Test
    @DisplayName("a raised face at 0% reads DOWN in red, and one with no emitters says so")
    void emptyAndEmitterlessFacesAreCritical() {
        SystemsFixtures.Builder builder = SystemsFixtures.builder();
        builder.faces.set(ShieldRegion.STARBOARD.ordinal(), new SystemsShieldFace(ShieldRegion.STARBOARD, 0, 500, true,
                false, 1));
        builder.faces.set(ShieldRegion.PORT.ordinal(), new SystemsShieldFace(ShieldRegion.PORT, 0, 0, true, false, 0));
        ShipSystemsProjection projection = builder.build();
        List<SystemsDisplayPresentation.Row> rows = SystemsDisplayPresentation.modeSections(
                SystemsDisplayMode.SHIELDS, projection, new int[0], Optional.empty()).get(0).rows();
        SystemsDisplayPresentation.BarRow starboard =
                (SystemsDisplayPresentation.BarRow) rows.get(ShieldRegion.STARBOARD.ordinal());
        SystemsDisplayPresentation.BarRow port =
                (SystemsDisplayPresentation.BarRow) rows.get(ShieldRegion.PORT.ordinal());
        assertEquals("voidcraft.systems.face.empty", starboard.label().key());
        assertEquals(ConsoleState.CRITICAL, starboard.state());
        assertEquals("voidcraft.systems.face.no_emitters", port.label().key());
        assertEquals(ConsoleState.CRITICAL, port.state());
    }

    @Test
    @DisplayName("six rows always fit: the plan shrinks, then the rows go compact, before a row is lost")
    void sixRowsAlwaysFit() {
        for (int available = 70; available <= 300; available++) {
            ShieldCardLayout layout = ShieldCardLayout.plan(available, 120, 6);
            assertTrue(layout.planHeight() + layout.rowsHeight(6) <= Math.max(available, layout.rowsHeight(6)),
                    "available " + available + ": " + layout);
            if (available >= ShieldCardLayout.HEADING + 6 * ShieldCardLayout.COMPACT_ROW) {
                assertTrue(layout.rowsHeight(6) <= available, "available " + available + ": " + layout);
            }
        }
        // An ordinary card keeps a plan and full rows.
        ShieldCardLayout roomy = ShieldCardLayout.plan(200, 120, 6);
        assertEquals(ShieldCardLayout.FULL_ROW, roomy.rowHeight());
        assertTrue(roomy.rosetteRadius() >= ShieldCardLayout.MIN_RADIUS);
        // The card the user saw four rows on (about 150 px under the hints) now fits all six.
        ShieldCardLayout tight = ShieldCardLayout.plan(150, 120, 6);
        assertTrue(tight.planHeight() + tight.rowsHeight(6) <= 150, tight.toString());
    }

    private static ShipSystemsProjection withFaces() {
        return SystemsFixtures.healthy();
    }
}
