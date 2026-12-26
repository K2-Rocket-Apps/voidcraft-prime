package dev.voidcraft.adapter.vs;

import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;

/**
 * A planet crossing follows her hull through the changes the adapter reports to it. A change that raises her structure
 * version without being reported makes her hull unknown, so both must happen for every block write on a ship: also for
 * those of Voidcraft's own paint, such as a warp coil lighting up, which other listeners are never told of.
 */
class VsTransferChangeHookTest {
    @Test
    void everyBlockWriteOnAShipIsCountedAndReportedToTheCrossingProjectedOnesToo() throws IOException {
        ClassNode adapter = new ClassNode();
        new ClassReader(VsShipAdapter.class.getName()).accept(adapter, ClassReader.SKIP_DEBUG);
        List<String> does = new ArrayList<>();
        adapter.methods.stream().filter(method -> method.name.equals("queueAuthoredCell")).forEach(method ->
                method.instructions.forEach(at -> {
                    if (at instanceof MethodInsnNode call) { does.add(call.name); }
                    if (at instanceof FieldInsnNode field) { does.add(field.name); }
                }));
        int counted = does.indexOf("transferCellChanged");
        int reported = does.indexOf("cellChanged");
        assertNotEquals(-1, counted, "the version is raised");
        assertNotEquals(-1, reported, "and the crossing is told which cell it was");
        assertTrue(counted < reported, "the version told is the one with this change in it");
        assertTrue(reported < does.indexOf("PROJECTED_STATE_MUTATION_DEPTH"), "before projected writes are left out");
    }
}
