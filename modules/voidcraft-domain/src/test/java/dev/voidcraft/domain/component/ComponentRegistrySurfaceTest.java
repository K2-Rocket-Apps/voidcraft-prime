package dev.voidcraft.domain.component;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import dev.voidcraft.model.thread.CalledIn;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.thread.TickPhase;
import java.lang.reflect.Method;
import java.util.EnumSet;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ComponentRegistrySurfaceTest {

    private static final Set<TickPhase> STRUCTURAL_PHASES = EnumSet.of(
            TickPhase.P2_APPLY_STRUCTURE_EVENTS, TickPhase.P8_COMMIT);
    private static final Set<TickPhase> REHYDRATE_PHASES = EnumSet.of(
            TickPhase.P0_RECONCILE_LIFECYCLE,
            TickPhase.P2_APPLY_STRUCTURE_EVENTS,
            TickPhase.P8_COMMIT);
    private static final Set<String> STRUCTURAL = Set.of("register", "relocate", "remove");
    private static final Set<String> COMMIT_ONLY = Set.of("update", "transferOwnership");
    private static final Set<String> REHYDRATE = Set.of("restoreShip", "dropLiveState");
    private static final Set<String> RETIRE = Set.of("retireShip");
    private static final Set<String> PERSIST = Set.of(
            "snapshotDirty",
            "acknowledge",
            "nextDirtyPersistenceTarget",
            "persistenceTarget",
            "snapshotRecordsAfter",
            "persistenceBatch");

    @Test
    @DisplayName("the registry is game-thread only")
    void registryDeclaresGameThread() {
        CalledOn calledOn = ComponentRegistry.class.getAnnotation(CalledOn.class);
        assertNotNull(calledOn);
        assertArrayEquals(new ThreadRole[] {ThreadRole.GAME}, calledOn.value());
    }

    @Test
    @DisplayName("mutators declare exact tick phases, including rehydrate and persist snapshots")
    void mutatorsDeclarePhases() {
        int structural = 0;
        int commit = 0;
        int rehydrate = 0;
        int retire = 0;
        int persist = 0;
        for (Method method : ComponentRegistry.class.getDeclaredMethods()) {
            if (STRUCTURAL.contains(method.getName())) {
                assertEquals(STRUCTURAL_PHASES, phases(method), method.getName());
                structural++;
            }
            if (COMMIT_ONLY.contains(method.getName())) {
                assertEquals(EnumSet.of(TickPhase.P8_COMMIT), phases(method), method.getName());
                commit++;
            }
            if (REHYDRATE.contains(method.getName())) {
                assertEquals(REHYDRATE_PHASES, phases(method), method.getName());
                rehydrate++;
            }
            if (RETIRE.contains(method.getName())) {
                assertEquals(
                        EnumSet.of(
                                TickPhase.P0_RECONCILE_LIFECYCLE,
                                TickPhase.P8_COMMIT),
                        phases(method),
                        method.getName());
                retire++;
            }
            if (PERSIST.contains(method.getName())) {
                assertEquals(EnumSet.of(TickPhase.P10_PERSIST_AND_PUBLISH), phases(method), method.getName());
                persist++;
            }
        }
        assertEquals(3, structural);
        assertEquals(3, commit);
        assertEquals(2, rehydrate);
        assertEquals(1, retire);
        assertEquals(6, persist);
    }

    private static Set<TickPhase> phases(Method method) {
        CalledIn calledIn = method.getAnnotation(CalledIn.class);
        assertNotNull(calledIn, method.getName());
        return EnumSet.copyOf(Set.of(calledIn.value()));
    }
}
