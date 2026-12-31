package dev.voidcraft.bootstrap.warp;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.warp.Warp;
import java.lang.reflect.Method;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * The crew is told again when her drive, its factor, its top factor or the drives she may choose change, even though
 * nothing of her coils or checklist did (WarpRuntime.sameReadiness, reached by reflection).
 */
class WarpRuntimeSameReadinessTest {

    private static Method same;

    @BeforeAll
    static void reach() throws ReflectiveOperationException {
        same = WarpRuntime.class.getDeclaredMethod("sameReadiness", Warp.Progress.class, Warp.Progress.class);
        same.setAccessible(true);
    }

    private static boolean same(Warp.Progress a, Warp.Progress b) throws ReflectiveOperationException {
        return (boolean) same.invoke(null, a, b);
    }

    private static Warp.Progress progress(Warp.Kind kind, int factor, int top, int drives) {
        return withDrive(base(), kind, factor, top, drives);
    }

    /** An idle progress taken from the record's own older constructor, so that this test names as little as it can. */
    private static Warp.Progress base() {
        return new Warp.Progress(0, Warp.State.values()[0], Warp.Refusal.values()[0], Warp.DropCause.values()[0],
                "", "", 0, 0, 0, 0, false, 0f, 0f, List.of(), false, 0, 0, firstNotOverridable(), List.of(), 0,
                Warp.Kind.NORMAL);
    }

    private static Warp.Refusal firstNotOverridable() {
        for (Warp.Refusal r : Warp.Refusal.values()) {
            if (!r.overridable()) {
                return r;
            }
        }
        throw new AssertionError("no refusal that cannot be overridden");
    }

    private static Warp.Progress withDrive(Warp.Progress p, Warp.Kind kind, int factor, int top, int drives) {
        return new Warp.Progress(p.request(), p.state(), p.refusal(), p.dropCause(), p.fromName(), p.toName(),
                p.chargePermille(), p.coilHeatPermille(), p.progressPermille(), p.etaTicks(), p.confirmed(),
                p.headingX(), p.headingZ(), p.checks(), p.emergency(), p.coils(), p.functionalCoils(),
                p.emergencyBlock(), p.overridden(), p.legMetres(), kind, factor, top, drives);
    }

    @Test
    void theSameIsTheSame() throws ReflectiveOperationException {
        assertTrue(same(progress(Warp.Kind.NORMAL, 3, 5, 1), progress(Warp.Kind.NORMAL, 3, 5, 1)));
    }

    @Test
    void aNewDriveIsNews() throws ReflectiveOperationException {
        assertFalse(same(progress(Warp.Kind.NORMAL, 3, 5, 3), progress(Warp.Kind.TRANSWARP, 3, 5, 3)));
    }

    @Test
    void aNewFactorIsNews() throws ReflectiveOperationException {
        assertFalse(same(progress(Warp.Kind.NORMAL, 3, 5, 1), progress(Warp.Kind.NORMAL, 4, 5, 1)));
    }

    @Test
    void aNewTopFactorIsNews() throws ReflectiveOperationException {
        assertFalse(same(progress(Warp.Kind.NORMAL, 3, 5, 1), progress(Warp.Kind.NORMAL, 3, 6, 1)));
    }

    @Test
    void newDrivesToChooseAreNews() throws ReflectiveOperationException {
        assertFalse(same(progress(Warp.Kind.NORMAL, 3, 5, 1), progress(Warp.Kind.NORMAL, 3, 5, 3)));
    }
}
