package dev.voidcraft.client.space;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.space.SkyProjection;
import dev.voidcraft.model.celestial.CelestialKey;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** ADR-0194: the one pure call the sky and stars ask which galaxy the viewer stands in. */
class ViewerGalaxyTest {

    @Test
    void theServerNamesIt() {
        SkyProjection there = new SkyProjection(true, 3L, List.of(), 0, Optional.of(ViewerGalaxy.ANDROMEDA));
        assertEquals(ViewerGalaxy.ANDROMEDA, ViewerGalaxy.of(there));
        assertTrue(ViewerGalaxy.inAndromeda(there));
        SkyProjection home = new SkyProjection(true, 3L, List.of(), 0, Optional.of(ViewerGalaxy.MILKY_WAY));
        assertEquals(ViewerGalaxy.MILKY_WAY, ViewerGalaxy.of(home));
        assertFalse(ViewerGalaxy.inAndromeda(home));
    }

    @Test
    void anUnnamedOrMissingSkyIsTheMilkyWay() {
        assertEquals(ViewerGalaxy.MILKY_WAY, ViewerGalaxy.of(SkyProjection.omitted()));
        assertEquals(ViewerGalaxy.MILKY_WAY, ViewerGalaxy.of(new SkyProjection(true, 1L, List.of(), 0)));
        assertEquals(ViewerGalaxy.MILKY_WAY, ViewerGalaxy.of(null), "before the first sky arrives");
        CelestialKey operators = new CelestialKey("myserver", "triangulum");
        assertEquals(operators, ViewerGalaxy.of(new SkyProjection(true, 1L, List.of(), 0, Optional.of(operators))),
                "an operator's own galaxy is named as it is; the picture decides how to draw one it does not know");
    }
}
