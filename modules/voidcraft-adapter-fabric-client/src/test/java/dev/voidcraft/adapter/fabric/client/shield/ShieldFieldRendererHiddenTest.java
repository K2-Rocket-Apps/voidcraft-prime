package dev.voidcraft.adapter.fabric.client.shield;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.shield.ShieldBubbleShape;
import dev.voidcraft.model.shield.ShieldBubbleSpec;
import dev.voidcraft.model.shield.ShieldFieldGeometry;
import dev.voidcraft.model.shield.ShieldRegion;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** A ship kept out of this client's frame (ADR-0148) keeps no shield in it either, Plasma or Legacy. */
class ShieldFieldRendererHiddenTest {

    private static final long HIDDEN = 7L;
    private static final long SEEN = 8L;
    private static final ShieldBubbleShape SHAPE = ShieldBubbleShape.around(ShieldFieldGeometry.standard());

    private static ShieldBubbleSpec hit() {
        return new ShieldBubbleSpec(ShieldBubbleSpec.Kind.IMPACT, ShieldRegion.PORT, SHAPE.surface(1, 0, 0), 0.1, 0.27,
                0.8, 0, 0, 0xFFFF8040, 0xFF4080FF);
    }

    @Test
    @DisplayName("a hidden ship is not among the ships drawn, and the others still are")
    void hiddenShipIsNotDrawn() {
        PlasmaEvents events = new PlasmaEvents();
        Map<Long, List<ShieldBubbleSpec>> lit = new LinkedHashMap<>();
        lit.put(HIDDEN, List.of(hit()));
        lit.put(SEEN, List.of(hit()));

        ShieldFieldRenderer.dropHidden(lit, events, ship -> ship == HIDDEN);

        assertEquals(Set.of(SEEN), lit.keySet());
    }

    @Test
    @DisplayName("her Plasma events are forgotten, so nothing of them is left when she shows again")
    void hiddenShipsPlasmaIsForgotten() {
        PlasmaEvents events = new PlasmaEvents();
        events.observe(HIDDEN, SHAPE, List.of(hit()), 0.0);
        events.observe(SEEN, SHAPE, List.of(hit()), 0.0);
        Map<Long, List<ShieldBubbleSpec>> lit = new LinkedHashMap<>();
        events.ships().forEach(ship -> lit.put(ship, List.of()));

        ShieldFieldRenderer.dropHidden(lit, events, ship -> ship == HIDDEN);

        assertTrue(events.live(HIDDEN, 0.5).isEmpty(), "her hit is not still cooling under the cloak");
        assertFalse(events.ships().contains(HIDDEN));
        assertFalse(events.live(SEEN, 0.5).isEmpty(), "another ship's hit runs on");
        // Shown again a second later with nothing in the store: nothing to draw of her.
        events.observe(HIDDEN, SHAPE, List.of(), 1.0);
        assertTrue(events.live(HIDDEN, 1.0).isEmpty());
    }

    @Test
    @DisplayName("with no ship hidden nothing is dropped")
    void nothingHiddenDropsNothing() {
        PlasmaEvents events = new PlasmaEvents();
        events.observe(HIDDEN, SHAPE, List.of(hit()), 0.0);
        Map<Long, List<ShieldBubbleSpec>> lit = new LinkedHashMap<>();
        lit.put(HIDDEN, List.of(hit()));

        ShieldFieldRenderer.dropHidden(lit, events, ship -> false);

        assertEquals(Set.of(HIDDEN), lit.keySet());
        assertFalse(events.live(HIDDEN, 0.5).isEmpty());
    }
}
