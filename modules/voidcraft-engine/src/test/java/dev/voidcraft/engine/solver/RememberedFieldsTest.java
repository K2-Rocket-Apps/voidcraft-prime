package dev.voidcraft.engine.solver;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.engine.EngineRegion;
import dev.voidcraft.engine.body.EngineBody;
import dev.voidcraft.engine.memory.GroupMemory;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

/**
 * What the solver keeps from one step to the next. A crash that is saved in its middle goes on with the same bits only
 * when all of it is written out. So whoever adds a field here writes it out as well ({@link GroupMemory}) and adds it
 * to the table in docs/ship-engine-contact.md.
 */
class RememberedFieldsTest {

    private static void keeps(Class<?> type, String... names) {
        Set<String> fields = new TreeSet<>();
        for (Field field : type.getDeclaredFields()) {
            if (!Modifier.isStatic(field.getModifiers()) && !field.isSynthetic()) {
                fields.add(field.getName());
            }
        }
        assertEquals(new TreeSet<>(Arrays.asList(names)), fields, type.getSimpleName()
                + " remembers something else than the list says");
    }

    @Test
    void theSolverRemembersWhatTheListSays() {
        // Handed over at the start: materials, source, config and workers. Remembered: the rest, and memory writes it
        // down and reads it back.
        keeps(RegionSolver.class, "materials", "source", "config", "book", "marks", "ground", "stands",
                "shares", "workers", "memory", "joints", "shieldsDown");
        // The last three are only used within one tick.
        keeps(WorkShares.class, "config", "book", "accounts", "together", "leftBehind", "blocksLeft", "share", "used");
        keeps(WorkShares.Account.class, "owed", "toWrite", "changed", "calm");
        keeps(Stands.class, "under");
        keeps(ContactBook.class, "live", "counts");
        keeps(LiveContact.class, "id", "answer", "quiet", "firstGave", "secondGave", "hit", "hooks", "wrecks", "calm",
                "waiting", "crowded");
        // Seen is empty at the end of a step.
        keeps(Marks.class, "marks", "driven", "seen");
    }

    @Test
    void theRegionRemembersWhatTheListSays() {
        // Handed over at the start: config, table, ground and outside. Only for the next result: between and view.
        // Only counted for reports: goneTwice and givenBack. Remembered: the rest.
        keeps(EngineRegion.class, "config", "table", "ground", "outside", "solver", "bodies", "step", "lastId",
                "changed", "taken", "frames", "engines", "restsUnder", "woken", "waiting", "between", "view",
                "goneTwice", "givenBack");
    }

    @Test
    void aBodyRemembersWhatTheListSays() {
        // The grid holds material, wear and depth of each cell. Planes, cellCount, sums, hull and mass follow from it.
        // sharedFeet, like owner, tracks copy-on-write ownership only. No saved value depends on it.
        keeps(EngineBody.class, "id", "kind", "table", "owner", "grid", "gridX", "gridY", "gridZ", "sizeX", "sizeY",
                "sizeZ", "planes", "loads", "given", "motion", "activity", "coast", "calmSteps", "crept",
                "finishedSteps", "feet", "sharedFeet", "left", "cellCount", "sums", "mass", "hull",
                "whole", "overloads");
    }
}
