package dev.voidcraft.adapter.fake;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.tractor.TractorCatchConsent;
import dev.voidcraft.domain.tractor.TractorCommandOrigin;
import dev.voidcraft.domain.tractor.TractorDesignations;
import dev.voidcraft.domain.tractor.TractorViews;
import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.tractor.TractorAutoLevel;
import dev.voidcraft.model.tractor.TractorCatchState;
import dev.voidcraft.model.tractor.TractorFaultCode;
import dev.voidcraft.model.tractor.TractorMode;
import dev.voidcraft.model.tractor.TractorShipSettings;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Tractor v2's auto catch (plan section 3.4 step 10): a listed ship of her own crew is caught when in reach. */
class TractorAutoCatchIntegrationTest {

    private static TractorWorld rig(TractorCatchConsent consent, TractorAutoLevel level) {
        TractorWorld rig = new TractorWorld();
        rig.tractors.useCatchConsent(consent);
        rig.tractors.setAutoLevel(TractorCommandOrigin.SERVER, rig.source, level);
        return rig;
    }

    private static Optional<TractorViews.Link> heldLink(TractorWorld rig) {
        return rig.tractors.emittersOf(rig.source).stream().flatMap(e -> e.link().stream())
                .filter(link -> link.target().equals(rig.target)).findFirst();
    }

    private static int untilHeld(TractorWorld rig, int limit) {
        for (int tick = 1; tick <= limit; tick++) {
            rig.tick();
            if (heldLink(rig).isPresent()) {
                return tick;
            }
        }
        return -1;
    }

    private static TractorViews.Catch only(TractorWorld rig) {
        List<TractorViews.Catch> catches = rig.tractors.catchesOf(rig.source);
        assertEquals(1, catches.size(), catches.toString());
        return catches.get(0);
    }

    @Test
    @DisplayName("at Auto catch a listed ship of her own is caught in its listed mode, nobody pressing a key")
    void aListedShipIsCaught() {
        TractorWorld rig = rig((a, b) -> true, TractorAutoLevel.AUTO_CATCH);
        assertTrue(rig.tractors.setCatch(TractorCommandOrigin.SERVER, rig.source, rig.target,
                Optional.of(TractorMode.PULL)).isApplied());
        assertEquals(Set.of(rig.source), rig.tractors.dirtySettings(), "the list is a kept setting");
        assertEquals(Map.of(rig.target, TractorMode.PULL), rig.tractors.settingsOf(rig.source).catches());
        int held = untilHeld(rig, TractorWorld.START_LIMIT_TICKS);
        assertTrue(held > 0, "caught: " + rig.tractors.catchesOf(rig.source));
        assertEquals(TractorMode.PULL, heldLink(rig).orElseThrow().mode());
        assertEquals(TractorCatchState.HELD, only(rig).state());
    }

    @Test
    @DisplayName("the console's catch key takes the hull the seat's own designation names, and only that")
    void theDesignatedHullIsWhatTheKeyLists() {
        TractorWorld rig = rig((a, b) -> true, TractorAutoLevel.AUTO_CATCH);
        ObserverId seat = new ObserverId(9L);
        assertEquals(Optional.empty(), rig.tractors.designatedHull(seat, rig.handle(rig.source), rig.world.tick()),
                "a seat that designated nothing names nobody");
        rig.useDesignations((observer, source, tick) -> observer.equals(seat)
                ? TractorDesignations.Resolution.of(rig.target, new WorldPoint(30.5, 101.0, 2.5))
                : TractorDesignations.Resolution.refused(TractorFaultCode.NO_DESIGNATION));
        assertEquals(Optional.of(rig.target), rig.tractors.designatedHull(seat, rig.handle(rig.source),
                rig.world.tick()));
        assertEquals(Optional.empty(), rig.tractors.designatedHull(new ObserverId(10L), rig.handle(rig.source),
                rig.world.tick()), "another seat's designation is its own");
    }

    @Test
    @DisplayName("nothing is caught at Auto group, nor a ship that is not on the list")
    void onlyAtAutoCatchAndOnlyListed() {
        TractorWorld group = rig((a, b) -> true, TractorAutoLevel.AUTO_GROUP);
        assertTrue(group.tractors.setCatch(TractorCommandOrigin.SERVER, group.source, group.target,
                Optional.of(TractorMode.HOLD)).isApplied());
        assertEquals(-1, untilHeld(group, TractorWorld.START_LIMIT_TICKS));
        assertEquals(TractorCatchState.WAITING, only(group).state());

        TractorWorld unlisted = rig((a, b) -> true, TractorAutoLevel.AUTO_CATCH);
        assertEquals(-1, untilHeld(unlisted, TractorWorld.START_LIMIT_TICKS));
        assertTrue(unlisted.tractors.catchesOf(unlisted.source).isEmpty());
    }

    @Test
    @DisplayName("a ship of another crew is listed but never caught: CATCH_CONSENT")
    void anotherCrewsShipIsRefused() {
        TractorWorld rig = rig(TractorCatchConsent.NONE, TractorAutoLevel.AUTO_CATCH);
        assertTrue(rig.tractors.setCatch(TractorCommandOrigin.SERVER, rig.source, rig.target,
                Optional.of(TractorMode.HOLD)).isApplied());
        assertEquals(-1, untilHeld(rig, TractorWorld.START_LIMIT_TICKS));
        TractorViews.Catch listed = only(rig);
        assertEquals(TractorCatchState.NO_CONSENT, listed.state());
        assertEquals(Optional.of(TractorFaultCode.CATCH_CONSENT), listed.lastRefusal());
    }

    @Test
    @DisplayName("the list holds eight ships, never herself or RELEASE, and a client cannot write it")
    void theListIsBounded() {
        TractorWorld rig = rig((a, b) -> true, TractorAutoLevel.AUTO_CATCH);
        for (int index = 0; index < TractorShipSettings.MAXIMUM_CATCHES; index++) {
            assertTrue(rig.tractors.setCatch(TractorCommandOrigin.SERVER, rig.source, new ShipKey(1000 + index),
                    Optional.of(TractorMode.DOCK)).isApplied());
        }
        assertEquals(Optional.of(TractorFaultCode.CATCH_LIST_FULL), rig.tractors.setCatch(TractorCommandOrigin.SERVER,
                rig.source, rig.target, Optional.of(TractorMode.HOLD)).refusal());
        assertTrue(rig.tractors.setCatch(TractorCommandOrigin.SERVER, rig.source, new ShipKey(1000), Optional.empty())
                .isApplied(), "taken off the list");
        assertTrue(rig.tractors.setCatch(TractorCommandOrigin.SERVER, rig.source, rig.target,
                Optional.of(TractorMode.HOLD)).isApplied(), "room again");
        assertEquals(Optional.of(TractorFaultCode.SELF_TARGET), rig.tractors.setCatch(TractorCommandOrigin.SERVER,
                rig.source, rig.source, Optional.of(TractorMode.HOLD)).refusal());
        assertTrue(rig.tractors.setCatch(TractorCommandOrigin.SERVER, rig.source, rig.target,
                Optional.of(TractorMode.RELEASE)).refusal().isPresent());
        assertEquals(Optional.of(TractorFaultCode.UNAUTHORIZED_ORIGIN), rig.tractors.setCatch(
                TractorCommandOrigin.CLIENT, rig.source, rig.target, Optional.of(TractorMode.HOLD)).refusal());
    }
}
