package dev.voidcraft.adapter.vs.client.defense;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.valkyrienskies.core.api.event.SingleEvent;
import org.valkyrienskies.core.api.ships.ClientShip;

/**
 * ADR-0148's exception to ADR-0001's surface list, pinned against the Valkyrien Skies jar this build resolves: the two
 * render events {@link VsShipHide} listens on, what their events carry, and the Sodium render-list map it trims by
 * name. A pin change that renames or reshapes any of them fails here, by name, before a cloaked ship can quietly be
 * drawn.
 */
class VsShipHideContractTest {

    private static final String EVENTS = "org.valkyrienskies.mod.common.hooks.VSGameEvents";

    @Test
    @DisplayName("renderShip is a SingleEvent whose event carries the ship and the mutable list of her chunk sections")
    void vanillaRenderEvent() throws Exception {
        Class<?> events = Class.forName(EVENTS, false, getClass().getClassLoader());
        Method getter = events.getMethod("getRenderShip");
        assertTrue(SingleEvent.class.isAssignableFrom(getter.getReturnType()), getter.toString());
        Class<?> event = Class.forName(EVENTS + "$ShipRenderEvent", false, getClass().getClassLoader());
        assertEquals(ClientShip.class, event.getMethod("getShip").getReturnType());
        assertTrue(List.class.isAssignableFrom(event.getMethod("getChunks").getReturnType()),
                "the chunk list must be a List the listener can empty");
    }

    @Test
    @DisplayName("shipsStartRenderingSodium is a SingleEvent emitted before the ship map is walked")
    void sodiumStartEvent() throws Exception {
        Class<?> events = Class.forName(EVENTS, false, getClass().getClassLoader());
        Method getter = events.getMethod("getShipsStartRenderingSodium");
        assertTrue(SingleEvent.class.isAssignableFrom(getter.getReturnType()), getter.toString());
    }

    @Test
    @DisplayName("Valkyrien Skies' Sodium duck still names its per-ship render list map vs_getShipRenderLists")
    void sodiumDuck() throws Exception {
        Class<?> duck = Class.forName("org.valkyrienskies.mod.mixinducks.mod_compat.sodium.RenderSectionManagerDuck",
                false, getClass().getClassLoader());
        Method lists = duck.getMethod("vs_getShipRenderLists");
        assertTrue(Map.class.isAssignableFrom(lists.getReturnType()), lists.toString());
    }
}
