package dev.voidcraft.adapter.vs.serialization;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.valkyrienskies.core.api.ships.properties.IShipActiveChunksSet;
import org.valkyrienskies.core.impl.chunk_tracking.ShipActiveChunksSet;
import org.valkyrienskies.core.impl.shadow.Fq;
import org.valkyrienskies.core.impl.shadow.Fr;
import org.valkyrienskies.core.impl.shadow.Fs;
import org.valkyrienskies.core.impl.shadow.Ft;
import org.valkyrienskies.core.impl.util.serialization.VSJacksonUtil;

/** ADR-0127's pinned-engine qualification: the exact plate-to-Strake loss observed in Minecraft. */
class VsActiveChunksSerializationTest {

    static final class Holder {
        private IShipActiveChunksSet activeChunksSet = new ShipActiveChunksSet(new LongOpenHashSet());

        public Holder() {
        }
    }

    private record Column(int x, int z) {
    }

    private record Mappers(ObjectMapper delta, ObjectMapper packet, ObjectMapper initial) {
        static Mappers create(boolean canonical) {
            Mappers result = new Mappers(VSJacksonUtil.INSTANCE.getDeltaMapper().copy(),
                    VSJacksonUtil.INSTANCE.getPacketMapper().copy(), VSJacksonUtil.INSTANCE.getDefaultMapper().copy());
            if (canonical) {
                VsActiveChunksSerialization.register(result.delta());
                VsActiveChunksSerialization.register(result.packet());
                VsActiveChunksSerialization.register(result.initial());
            }
            return result;
        }
    }

    private static Holder plate() {
        Holder result = new Holder();
        // The supported assembler's real 7x7 seed, spanning four shipyard columns plus their neighbours.
        for (int x = -3; x <= 3; x++) {
            for (int z = -3; z <= 3; z++) {
                int cx = (-28_669_952 + x) >> 4;
                int cz = (12_290_047 + z) >> 4;
                result.activeChunksSet.add(cx, cz);
                result.activeChunksSet.add(cx - 1, cz);
                result.activeChunksSet.add(cx + 1, cz);
                result.activeChunksSet.add(cx, cz - 1);
                result.activeChunksSet.add(cx, cz + 1);
            }
        }
        assertEquals(12, result.activeChunksSet.getSize());
        return result;
    }

    private static List<Column> finishedHull() {
        List<Column> result = new ArrayList<>();
        // The authoritative 42-column footprint, measured independently in the real-client before run.
        for (int x = -1_791_875; x <= -1_791_870; x++) {
            boolean edge = x == -1_791_875 || x == -1_791_870;
            int first = edge ? 768_125 : 768_124;
            int last = edge ? 768_128 : (x == -1_791_872 || x == -1_791_873 ? 768_132 : 768_131);
            for (int z = first; z <= last; z++) {
                result.add(new Column(x, z));
            }
        }
        assertEquals(42, result.size());
        return result;
    }

    /** Reflection accommodates the pinned obfuscator's generic signatures differing from JVM descriptors. */
    private static final class Wire {
        private final Object sender;
        private final Object receiver;
        private final ObjectMapper mapper;

        Wire(Mappers mappers, Holder server, Holder client) throws ReflectiveOperationException {
            mapper = mappers.delta();
            Ft codec = new Ft(mapper);
            sender = Fs.class.getDeclaredConstructor(Fq.class, JsonNode.class)
                    .newInstance(codec, mapper.valueToTree(server));
            receiver = Fr.class.getDeclaredConstructor(Fq.class, Object.class)
                    .newInstance(codec, mappers.initial().valueToTree(client));
        }

        void send(Holder server, Holder client) throws Exception {
            ByteBuf bytes = Unpooled.buffer();
            try {
                sender.getClass().getMethod("a", JsonNode.class, ByteBuf.class)
                        .invoke(sender, mapper.valueToTree(server), bytes);
                JsonNode decoded = (JsonNode) receiver.getClass().getMethod("a", ByteBuf.class).invoke(receiver, bytes);
                mapper.readerForUpdating(client).readValue(decoded);
            } finally {
                bytes.release();
            }
        }
    }

    @Test
    void thePinnedUnpatchedProtocolLosesExactlyTheTwoPhotographedColumns() throws Exception {
        Mappers mappers = Mappers.create(false);
        Holder server = plate();
        Holder client = mappers.packet().readValue(mappers.packet().writeValueAsBytes(server), Holder.class);
        Wire wire = new Wire(mappers, server, client);
        finishedHull().forEach(column -> server.activeChunksSet.add(column.x(), column.z()));
        wire.send(server, client);
        assertEquals(42, server.activeChunksSet.getSize());
        assertEquals(40, client.activeChunksSet.getSize());
        assertFalse(client.activeChunksSet.contains(-1_791_871, 768_127));
        assertFalse(client.activeChunksSet.contains(-1_791_873, 768_127));
    }

    @Test
    void canonicalCreateAndClientBaselineAgreeDespiteHashSetReconstruction() throws Exception {
        Mappers mappers = Mappers.create(true);
        Holder server = plate();
        Holder client = mappers.packet().readValue(mappers.packet().writeValueAsBytes(server), Holder.class);
        assertEquals(mappers.delta().valueToTree(server), mappers.initial().valueToTree(client));
        assertEquals(12, client.activeChunksSet.getSize());
    }

    @Test
    void growthRepeatedUpdatesAndRemovalPreserveExactMembershipAtEveryUpdateSchedule() throws Exception {
        for (int batch : new int[] {1, 4, 8, 16, 32, 42}) {
            Mappers mappers = Mappers.create(true);
            Holder server = plate();
            Holder client = mappers.packet().readValue(mappers.packet().writeValueAsBytes(server), Holder.class);
            Wire wire = new Wire(mappers, server, client);
            List<Column> columns = finishedHull();
            for (int index = 0; index < columns.size(); index++) {
                Column column = columns.get(index);
                server.activeChunksSet.add(column.x(), column.z());
                if ((index + 1) % batch == 0 || index + 1 == columns.size()) {
                    wire.send(server, client);
                    assertEquals(mappers.delta().valueToTree(server), mappers.initial().valueToTree(client),
                            "same membership and ordering at batch " + batch + " update " + index);
                }
            }
            wire.send(server, client);
            assertEquals(42, client.activeChunksSet.getSize());
            for (Column column : columns) {
                assertTrue(client.activeChunksSet.contains(column.x(), column.z()));
            }
            server.activeChunksSet.remove(-1_791_871, 768_127);
            wire.send(server, client);
            assertEquals(41, client.activeChunksSet.getSize());
            assertFalse(client.activeChunksSet.contains(-1_791_871, 768_127));
        }
    }

    @Test
    void lateJoinAndAReplacementReceiverAfterUnloadStartFromTheCurrentCompleteSet() throws Exception {
        Mappers mappers = Mappers.create(true);
        Holder server = plate();
        finishedHull().forEach(column -> server.activeChunksSet.add(column.x(), column.z()));
        Holder late = mappers.packet().readValue(mappers.packet().writeValueAsBytes(server), Holder.class);
        Wire beforeUnload = new Wire(mappers, server, late);
        beforeUnload.send(server, late);
        assertEquals(42, late.activeChunksSet.getSize());
        assertEquals(mappers.delta().valueToTree(server), mappers.initial().valueToTree(late));

        // While unloaded there is no receiver and no delivery. Loading constructs a new create
        // snapshot and baseline, then subsequent changes must still apply to that baseline.
        server.activeChunksSet.remove(-1_791_871, 768_127);
        Holder reloaded = mappers.packet().readValue(mappers.packet().writeValueAsBytes(server), Holder.class);
        Wire afterReload = new Wire(mappers, server, reloaded);
        assertEquals(41, reloaded.activeChunksSet.getSize());
        server.activeChunksSet.add(-1_791_871, 768_127);
        // Distinct signs exercise VS's packing rather than vanilla ChunkPos's different layout.
        server.activeChunksSet.add(7, 12);
        server.activeChunksSet.add(-7, 12);
        server.activeChunksSet.add(-1, -12);
        afterReload.send(server, reloaded);
        assertEquals(45, reloaded.activeChunksSet.getSize());
        assertTrue(reloaded.activeChunksSet.contains(7, 12));
        assertTrue(reloaded.activeChunksSet.contains(-7, 12));
        assertTrue(reloaded.activeChunksSet.contains(-1, -12));
        assertEquals(mappers.delta().valueToTree(server), mappers.initial().valueToTree(reloaded));
        List<Column> all = new ArrayList<>();
        server.activeChunksSet.forEach((x, z) -> all.add(new Column(x, z)));
        all.forEach(column -> server.activeChunksSet.remove(column.x(), column.z()));
        afterReload.send(server, reloaded);
        assertEquals(0, reloaded.activeChunksSet.getSize(), "a removed hull leaves no stale active columns");
    }
}
