package dev.voidcraft.adapter.vs.profile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

/**
 * Loaded by Fabric's loader for {@link EngineTickMarksRegistrationTest}, so the classes it names are the woven ones.
 */
public final class WovenTickMarks {

    private static final String SERVER_CARRIER = "dev.voidcraft.adapter.vs.mixin.tick.MinecraftServerTickMarks";
    private static final String LEVEL_CARRIER = "dev.voidcraft.adapter.vs.mixin.tick.ServerLevelTickMarks";

    private WovenTickMarks() {
    }

    private static VsTickWeaving.Woven load(String gameClass, String carrier) throws ClassNotFoundException {
        Class.forName(gameClass, false, WovenTickMarks.class.getClassLoader());
        var woven = VsTickWeaver.woven().get(carrier);
        assertNotNull(woven, () -> carrier + " was applied to " + gameClass + ": " + VsTickWeaver.woven());
        assertEquals("", woven.problem());
        return woven;
    }

    public static void theServersTickIsMarked() throws ClassNotFoundException {
        var woven = load("net.minecraft.server.MinecraftServer", SERVER_CARRIER);
        assertEquals(3, woven.calls().size(), () -> "preTick, preConnectionTick, postTick: " + woven.calls());
        assertTrue(woven.calls().stream().anyMatch(c -> c.endsWith("$preTick")), woven.calls()::toString);
        assertTrue(woven.calls().stream().anyMatch(c -> c.endsWith("$preConnectionTick")), woven.calls()::toString);
        assertTrue(woven.calls().stream().anyMatch(c -> c.endsWith("$postTick")), woven.calls()::toString);
        assertTrue(woven.calls().stream().filter(c -> c.endsWith("$preConnectionTick"))
                .noneMatch(c -> c.startsWith(woven.edged() + ">")), "preConnectionTick is in tickChildren");
        List<String> order = woven.order();
        assertEquals("tickOpened", order.get(0), order::toString);
        assertEquals(List.of("engineEnter"), order.subList(1, 2), order::toString);
        assertTrue(order.get(2).endsWith("$preTick"), order::toString);
        assertEquals("engineLeave", order.get(3), order::toString);
        assertEquals(List.of("tickClosed", "return"), order.subList(order.size() - 2, order.size()), order::toString);
        long returns = order.stream().filter("return"::equals).count();
        assertEquals(returns, order.stream().filter("tickClosed"::equals).count(), "every return closes the tick");
        assertEquals(1, order.stream().filter("tickOpened"::equals).count());
        for (int i = 0; i < order.size(); i++) {
            if (order.get(i).equals("engineEnter")) {
                assertTrue(order.get(i + 1).startsWith("handler$") && order.get(i + 2).equals("engineLeave"),
                        order::toString);
            } else if (order.get(i).equals("return")) {
                assertEquals("tickClosed", order.get(i - 1), order::toString);
            }
        }
        assertEquals(2, order.stream().filter("engineEnter"::equals).count(), "preTick and postTick");
        assertTrue(order.indexOf("tickClosed") > order.lastIndexOf("engineLeave") || returns > 1,
                "the engine's postTick is inside the tick");
    }

    public static void theLevelsTickIsMarked() throws ClassNotFoundException {
        var woven = load("net.minecraft.server.level.ServerLevel", LEVEL_CARRIER);
        assertEquals(1, woven.calls().size(), woven.calls()::toString);
        assertTrue(woven.calls().get(0).endsWith("$postTick"), woven.calls()::toString);
        assertEquals("", woven.edged());
    }
}
