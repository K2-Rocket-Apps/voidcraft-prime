package dev.voidcraft.persistence.hull;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.voidcraft.model.block.BlockProperties;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.hull.FrozenSection;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.function.IntFunction;
import org.junit.jupiter.api.Test;

final class ShipBlocksTest {

    private static final ShipBlocks.State AIR = new ShipBlocks.State(BlockTypeId.AIR, BlockProperties.NONE);
    private static final BlockTypeId LAMP = new BlockTypeId("minecraft", "redstone_lamp");
    private static final ShipBlocks.State ON = new ShipBlocks.State(LAMP, BlockProperties.of(Map.of("lit", "true")));
    private static final ShipBlocks.State OFF = new ShipBlocks.State(LAMP, BlockProperties.of(Map.of("lit", "false")));

    private static FrozenSection lamp(int section, int air, int lamp, byte look) {
        int[] states = new int[FrozenSection.CELLS];
        java.util.Arrays.fill(states, air);
        states[4095] = lamp;
        byte[] light = new byte[states.length];
        light[4095] = 15;
        return new FrozenSection(section, 6, states, light, Map.of(4095, look));
    }

    @Test
    void twoWorldsWithDifferentStateNumbersWriteTheSameShip() throws IOException {
        var a = Map.of(0, AIR, 93, ON, 94, OFF);
        var b = Map.of(7971, AIR, 22, OFF, 2984, ON);
        var first = ShipBlocks.capture(List.of(lamp(8, 0, 93, (byte) 1), lamp(3, 0, 94, (byte) 0)), a::get);
        var second = List.of(lamp(3, 7971, 22, (byte) 0), lamp(8, 7971, 2984, (byte) 1));
        var other = ShipBlocks.capture(second, b::get);
        assertEquals(first, other);
        var ids = Map.of(AIR, 7971, ON, 2984, OFF, 22);
        assertEquals(second, ShipBlocks.restore(first, ids::get));
        assertThrows(IOException.class, () -> ShipBlocks.restore(first, state -> state.equals(ON)
                ? -1 : ids.get(state)));
        assertThrows(IOException.class, () -> ShipBlocks.restore(first, state -> 0));
    }

    @Test
    void aPackageWithPopulatedBlocksAndLooksValidatesWithoutTheWorldRegistry() throws IOException {
        var names = Map.of(0, AIR, 93, ON, 94, OFF);
        var sections = List.of(lamp(3, 0, 93, (byte) 1), lamp(8, 0, 94, (byte) 0));
        var captured = ShipBlocks.capture(sections, names::get);
        var parts = ShipPackageCodecTest.parts();
        parts.put("blocks", captured.blocks());
        parts.put("looks", captured.looks());
        var ship = new ShipPackage(ShipPackageCodecTest.header(1, 2, java.util.Optional.empty()), parts);
        var bytes = ShipPackageCodecTest.write(ship);
        var loaded = ShipPackageCodec.read(new java.io.ByteArrayInputStream(bytes));
        var restored = new ShipBlocks.Parts(loaded.parts().get("blocks"), loaded.parts().get("looks"));
        assertEquals(sections, ShipBlocks.restore(restored, Map.of(AIR, 0, ON, 93, OFF, 94)::get));
    }

    @Test
    void changingOneLampDoesNotChangeAnotherSectionOrItsDamage() throws IOException {
        var names = Map.of(0, AIR, 93, ON, 94, OFF);
        var steady = lamp(3, 0, 94, (byte) 0);
        var before = ShipBlocks.capture(List.of(lamp(8, 0, 93, (byte) 1), steady), names::get);
        var after = ShipBlocks.capture(List.of(lamp(8, 0, 94, (byte) 1), steady), names::get);
        assertEquals(before.looks(), after.looks());
        var old = ShipSections.hashes(before.blocks());
        var changed = ShipSections.hashes(after.blocks());
        assertEquals(old.get(3), changed.get(3));
        assertNotEquals(old.get(8), changed.get(8));
        var appearance = ShipBlocks.capture(List.of(lamp(8, 0, 94, (byte) 2), steady), names::get);
        assertEquals(after.blocks(), appearance.blocks());
        assertNotEquals(after.looks(), appearance.looks());
    }

    @Test
    void anEntireSectionCanUseDistinctStatesAndAnUnresolvedNameCannotBecomeAir() throws IOException {
        int[] ids = new int[FrozenSection.CELLS];
        for (int i = 0; i < ids.length; i++) {
            ids[i] = i;
        }
        var section = new FrozenSection(100, 12, ids, new byte[ids.length], Map.of());
        IntFunction<ShipBlocks.State> names = i -> new ShipBlocks.State(new BlockTypeId("test", "block_" + i),
                BlockProperties.NONE);
        var encoded = ShipBlocks.capture(List.of(section), names);
        assertEquals(List.of(section), ShipBlocks.restore(encoded,
                state -> Integer.parseInt(state.type().path().substring(6))));
        assertThrows(IOException.class, () -> ShipBlocks.capture(List.of(section), ignored -> null));
        assertThrows(IOException.class, () -> ShipBlocks.capture(List.of(section), ignored -> AIR));
        assertThrows(IOException.class, () -> ShipBlocks.capture(List.of(section, section), names));
    }
}
