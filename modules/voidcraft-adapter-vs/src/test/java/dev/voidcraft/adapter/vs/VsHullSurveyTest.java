package dev.voidcraft.adapter.vs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.vs.contact.ContactMaterial;
import dev.voidcraft.adapter.vs.contact.ShipBuild;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.DimensionKey;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

class VsHullSurveyTest {
    private final DimensionKey dimension = new DimensionKey("voidcraft", "space");
    private final VsHullSurvey.Hull a = hull(1, 2, dimension);
    private final VsHullSurvey.Hull b = hull(2, 2, dimension);
    private VsHullSurvey.Hull live = b;
    private int reads;

    private static VsHullSurvey.Hull hull(int id, long generation, DimensionKey dimension) {
        var at = new BlockCell(32 * id, 37, -21);
        return new VsHullSurvey.Hull(new ShipHandle(new ShipKey(id), ShipEpoch.INITIAL),
                dimension, BlockRegion.between(at, at), generation);
    }

    private ShipBuild.Voxel read(int side, int x, int y, int z) {
        reads++;
        return new ShipBuild.Voxel(new ContactMaterial.Cell(side, x, y, z, "hull",
                new ContactMaterial.Resistance(100, .25)), side == 0 ? 150 : 200);
    }

    @Test
    void onlySameDimensionDistinctCurrentHullsCanPublish() {
        assertThrows(IllegalArgumentException.class, () -> new VsHullSurvey(() -> a, () -> a, this::read));
        assertThrows(IllegalArgumentException.class, () -> new VsHullSurvey(() -> a,
                () -> hull(2, 2, new DimensionKey("minecraft", "overworld")), this::read));
        var capture = new VsHullSurvey(() -> a, () -> live, this::read);
        assertNull(capture.advance(() -> reads < 1));
        assertEquals(1, reads);
        assertTrue(capture.advance(() -> true).matchesMass(150, 200));
        assertTrue(capture.current());
        live = hull(2, 3, dimension);
        assertFalse(capture.current());
        assertThrows(IllegalStateException.class, () -> capture.advance(() -> true));
        assertEquals(2, reads);
    }

    @Test
    void changedDuringLastReadCannotPublishEvenIfMassIsUnchanged() {
        var capture = new VsHullSurvey(() -> a, () -> live, (side, x, y, z) -> {
            if (side == 1) live = hull(3, 2, dimension);
            return read(side, x, y, z);
        });
        assertThrows(IllegalStateException.class, () -> capture.advance(() -> true));
        live = b;
        assertFalse(capture.current());
        assertThrows(IllegalStateException.class, () -> capture.advance(() -> true));
        assertEquals(2, reads);
    }

    @Test
    void blockChangeUsesFirstComponentOfBothResolvedStates() throws IOException {
        var target = org.valkyrienskies.mod.common.BlockStateInfo.class;
        var owner = target.getName().replace('.', '/');
        var mod = Collections.list(target.getClassLoader().getResources(owner + ".class")).stream()
                .filter(url -> url.toString().contains("valkyrienskies-120-fabric")).findFirst().orElseThrow();
        var reads = new ArrayList<String>();
        try (var input = mod.openStream()) {
            new ClassReader(input).accept(new ClassVisitor(Opcodes.ASM9) {
                @Override
                public MethodVisitor visitMethod(int flags, String name, String desc, String signature, String[] ex) {
                    if (!name.equals("onSetBlock") || !desc.contains(";III")) return null;
                    return new MethodVisitor(Opcodes.ASM9) {
                        @Override
                        public void visitMethodInsn(int op, String type, String method, String desc, boolean itf) {
                            if (type.equals(owner) && method.equals("get") && desc.endsWith(")Lkotlin/Pair;"))
                                reads.add("get");
                            if (type.equals("kotlin/Pair") && method.equals("component1")) reads.add("mass");
                        }
                    };
                }
            }, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        }
        assertEquals(List.of("get", "mass", "get", "mass"), reads);
    }
}
