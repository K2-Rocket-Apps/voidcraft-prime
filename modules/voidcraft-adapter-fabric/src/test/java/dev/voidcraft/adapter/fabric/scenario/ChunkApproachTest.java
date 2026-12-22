package dev.voidcraft.adapter.fabric.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import net.minecraft.world.level.ChunkPos;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #473: a match arena's 40 forced chunks made the engine take on 1,472 in one tick, which cost a slow server 873
 * ms at the first match and 1,094 ms at the second. This holds the approach to a few rings of them a tick.
 */
class ChunkApproachTest {

    /** The chunks of the two spawns of an arena with one Endeavour a side, 160 m from bow to bow. */
    private static final ChunkPos[][] SPAWNS = {
            {new ChunkPos(2_498, 2_491), new ChunkPos(2_501, 2_495)},
            {new ChunkPos(2_498, 2_504), new ChunkPos(2_501, 2_508)}};

    private final Engine engine = new Engine();
    private final ChunkApproach<String> approach = new ChunkApproach<>(engine);

    @Test
    @DisplayName("no tick takes on more than 160 chunks, the ticks that force the spawns included")
    void aFewRingsATick() {
        int worst = 0;
        int ticks = 0;
        for (ChunkPos[] spawn : SPAWNS) {
            boolean ready = false;
            while (!ready) {
                ready = approach.advance("space", spawn[0], spawn[1], engine.tick);
                if (ready) {
                    engine.force(spawn[0], spawn[1]);
                }
                worst = Math.max(worst, engine.endTick());
                assertTrue(++ticks < 60, "it gets there");
            }
        }
        for (int tick = 0; tick < 2 * ChunkApproach.TICKET_TICKS; tick++) {
            worst = Math.max(worst, engine.endTick());
        }
        assertTrue(worst <= 160, "chunks taken on in one tick: " + worst);

        Engine forcedAtOnce = new Engine();
        for (ChunkPos[] spawn : SPAWNS) {
            forcedAtOnce.force(spawn[0], spawn[1]);
        }
        forcedAtOnce.endTick();
        assertEquals(forcedAtOnce.held, engine.held, "what is held in the end is what forcing them holds");
    }

    @Test
    @DisplayName("an approach that was given up starts from the outside again")
    void oneGivenUpStartsAgain() {
        ChunkPos[] spawn = SPAWNS[0];
        for (int tick = 0; tick < 6; tick++) {
            approach.advance("space", spawn[0], spawn[1], engine.tick);
            engine.endTick();
        }
        for (int tick = 0; tick < 100; tick++) {
            engine.endTick();
        }
        assertEquals(Set.of(), engine.held, "its tickets lapsed by themselves");

        approach.advance("space", spawn[0], spawn[1], engine.tick);
        int taken = engine.endTick();
        assertTrue(taken <= 160, "chunks taken on in the first tick of the next: " + taken);
    }

    @Test
    @DisplayName("a rectangle whose rings are dearer than that still gets one a tick")
    void aWideOneToo() {
        int ticks = 0;
        while (!approach.advance("space", new ChunkPos(0, 0), new ChunkPos(22, 21), engine.tick)) {
            engine.endTick();
            assertTrue(++ticks < 60, "it gets there");
        }
    }

    /** What the engine holds for its tickets: for a radius, the square of chunks a rim wider. */
    private static final class Engine implements ChunkApproach.Tickets<String> {
        private final Map<ChunkPos, Integer> forced = new HashMap<>();
        private final Map<Integer, Map<ChunkPos, Long>> tickets = new HashMap<>();
        private Set<Long> held = new TreeSet<>();
        private long tick;

        @Override
        public void hold(String level, ChunkPos centre, int radius) {
            tickets.computeIfAbsent(radius, unknown -> new HashMap<>()).put(centre, tick);
        }

        private void force(ChunkPos min, ChunkPos max) {
            for (int x = min.x; x <= max.x; x++) {
                for (int z = min.z; z <= max.z; z++) {
                    forced.put(new ChunkPos(x, z), ChunkApproach.FORCED_RADIUS);
                }
            }
        }

        /** @return how many chunks were taken on this tick */
        private int endTick() {
            Set<Long> now = new TreeSet<>();
            forced.forEach((centre, radius) -> square(now, centre, radius));
            tickets.forEach((radius, each) -> {
                each.values().removeIf(since -> tick - since > ChunkApproach.TICKET_TICKS);
                each.keySet().forEach(centre -> square(now, centre, radius));
            });
            int taken = (int) now.stream().filter(chunk -> !held.contains(chunk)).count();
            held = now;
            tick++;
            return taken;
        }

        private static void square(Set<Long> into, ChunkPos centre, int radius) {
            int reach = radius + ChunkApproach.RIM_CHUNKS;
            for (int x = -reach; x <= reach; x++) {
                for (int z = -reach; z <= reach; z++) {
                    into.add(ChunkPos.asLong(centre.x + x, centre.z + z));
                }
            }
        }
    }
}
