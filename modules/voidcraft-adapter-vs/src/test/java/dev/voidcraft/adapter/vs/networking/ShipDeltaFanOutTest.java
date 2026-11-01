package dev.voidcraft.adapter.vs.networking;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.voidcraft.adapter.vs.serialization.VsActiveChunksSerialization;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.valkyrienskies.core.api.ships.properties.IShipActiveChunksSet;
import org.valkyrienskies.core.impl.chunk_tracking.ShipActiveChunksSet;
import org.valkyrienskies.core.impl.shadow.Fq;
import org.valkyrienskies.core.impl.shadow.Fr;
import org.valkyrienskies.core.impl.shadow.Fs;
import org.valkyrienskies.core.impl.shadow.Ft;
import org.valkyrienskies.core.impl.util.serialization.VSJacksonUtil;

/**
 * ADR-0146 against the pinned Valkyrien Skies 2.4.11 delta codec, encoder and receiver, driven the way the server ship
 * world's network pass ({@code Et.i()}) drives them: one codec shared by every ship, one encoder per ship whose memory
 * the pass reads and writes itself, and for each player in turn a buffer holding, per ship, her id and
 * {@code codec.a(encoder.b, tree, buffer)} followed by {@code encoder.b = tree}, and after that loop, for each ship a
 * player newly tracks, a create. {@code VsShipDeltaFanOutMixin} routes that codec call through
 * {@link ShipDeltaFanOut#diff}, which {@link Server#pass} calls exactly there with the pinned codec, and resets a
 * ship's encoder to her current tree when she is sent whole, which {@link Server#create} does exactly where the pass
 * sends creates. The hulls grow from the real assembly plate into the Strake's measured 42 columns, as a live spawn
 * does.
 */
class ShipDeltaFanOutTest {

    static final class Holder {
        private IShipActiveChunksSet activeChunksSet = new ShipActiveChunksSet(new LongOpenHashSet());

        public Holder() {
        }
    }

    private static ObjectMapper canonical(ObjectMapper base) {
        ObjectMapper result = base.copy();
        VsActiveChunksSerialization.register(result);
        return result;
    }

    private static final ObjectMapper DELTA = canonical(VSJacksonUtil.INSTANCE.getDeltaMapper());
    private static final ObjectMapper INITIAL = canonical(VSJacksonUtil.INSTANCE.getDefaultMapper());
    private static final ObjectMapper PACKET = canonical(VSJacksonUtil.INSTANCE.getPacketMapper());

    /** The supported assembler's 7x7 seed plate at a shipyard origin: twelve columns. */
    private static Holder plate(int originX, int originZ) {
        Holder result = new Holder();
        for (int x = -3; x <= 3; x++) {
            for (int z = -3; z <= 3; z++) {
                int cx = (originX + x) >> 4;
                int cz = (originZ + z) >> 4;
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

    /** The Strake's measured 42-column footprint, offset by whole columns, in three ticks of a streamed build. */
    private static List<List<int[]>> strakeGrowth(int columnOffsetX) {
        List<int[]> all = new ArrayList<>();
        for (int x = -1_791_875; x <= -1_791_870; x++) {
            boolean edge = x == -1_791_875 || x == -1_791_870;
            int first = edge ? 768_125 : 768_124;
            int last = edge ? 768_128 : (x == -1_791_872 || x == -1_791_873 ? 768_132 : 768_131);
            for (int z = first; z <= last; z++) {
                all.add(new int[] {x + columnOffsetX, z});
            }
        }
        assertEquals(42, all.size());
        return List.of(all.subList(0, 14), all.subList(14, 30), all.subList(30, 42));
    }

    /** A copy of a ship as a create packet carries it, which is where a client's ship and receiver start. */
    private static Holder created(Holder ship) throws Exception {
        return PACKET.readValue(PACKET.writeValueAsBytes(ship), Holder.class);
    }

    /** One player's client: per ship, the engine's receiver and the ship it updates. */
    private static final class Client {
        final Map<Long, Object> receivers = new LinkedHashMap<>();
        final Map<Long, Holder> ships = new LinkedHashMap<>();
        final List<byte[]> received = new ArrayList<>();

        void create(long id, Holder ship, Fq<?> codec) throws Exception {
            Holder copy = created(ship);
            ships.put(id, copy);
            receivers.put(id, Fr.class.getDeclaredConstructor(Fq.class, Object.class)
                    .newInstance(codec, INITIAL.valueToTree(copy)));
        }

        /** The client's ship-delta handler: per entry, an id and that ship's patch, decoded and applied. */
        void receive(ByteBuf bytes) throws Exception {
            received.add(ByteBufUtil.getBytes(bytes));
            while (bytes.isReadable()) {
                long id = bytes.readLong();
                Object receiver = receivers.get(id);
                JsonNode decoded = (JsonNode) receiver.getClass().getMethod("a", ByteBuf.class)
                        .invoke(receiver, bytes);
                DELTA.readerForUpdating(ships.get(id)).readValue(decoded);
            }
        }

        int columns(long id) {
            return ships.get(id).activeChunksSet.getSize();
        }
    }

    /** The server: ships, each with its one encoder, all sharing one codec. */
    private static final class Server {
        /** The one codec, held as the pass holds it: the interface, called with the encoder's untyped memory. */
        @SuppressWarnings({"unchecked", "rawtypes"})
        final Fq<Object> codec = (Fq) new Ft(DELTA);
        final Map<Long, Holder> ships = new LinkedHashMap<>();
        final Map<Long, Object> encoders = new LinkedHashMap<>();

        long launch(long id, Holder ship) throws ReflectiveOperationException {
            ships.put(id, ship);
            encoders.put(id, Fs.class.getDeclaredConstructor(Fq.class, JsonNode.class)
                    .newInstance(codec, DELTA.valueToTree(ship)));
            return id;
        }

        /**
         * The pass's create of one ship for one client, sent after its delta loop. {@code reset} is the mixin's: her
         * encoder's memory becomes her current tree, as {@code Es.<init>} builds it.
         */
        void create(Client client, long id, boolean reset) throws Exception {
            client.create(id, ships.get(id), codec);
            if (reset) {
                Fs.class.getField("b").set(encoders.get(id), DELTA.valueToTree(ships.get(id)));
            }
        }

        /** One {@code Et.i()} pass over {@code clients}, in order; {@code fanOut} null is the engine as it ships. */
        void pass(List<Client> clients, ShipDeltaFanOut fanOut) throws Exception {
            if (fanOut != null) {
                fanOut.begin();
            }
            for (Client client : clients) {
                ByteBuf bytes = Unpooled.buffer();
                try {
                    for (Map.Entry<Long, Holder> ship : ships.entrySet()) {
                        if (!client.ships.containsKey(ship.getKey())) {
                            continue;
                        }
                        Object encoder = encoders.get(ship.getKey());
                        bytes.writeLong(ship.getKey());
                        JsonNode tree = DELTA.valueToTree(ship.getValue());
                        Object remembered = Fs.class.getField("b").get(encoder);
                        if (fanOut == null) {
                            codec.a(remembered, tree, bytes);
                        } else {
                            fanOut.diff(remembered, tree, bytes, codec::a);
                        }
                        Fs.class.getField("b").set(encoder, tree);
                    }
                    client.receive(bytes);
                } finally {
                    bytes.release();
                }
            }
            if (fanOut != null) {
                fanOut.end();
            }
        }

        void grow(long id, List<int[]> columns) {
            for (int[] column : columns) {
                ships.get(id).activeChunksSet.add(column[0], column[1]);
            }
        }

        void shrink(long id, List<int[]> columns) {
            for (int[] column : columns) {
                ships.get(id).activeChunksSet.remove(column[0], column[1]);
            }
        }

        int columns(long id) {
            return ships.get(id).activeChunksSet.getSize();
        }
    }

    private static final int STRAKE_X = -28_669_952;
    private static final int STRAKE_Z = 12_290_047;

    @Test
    void thePinnedPassLeavesTheSecondPlayerWithoutTheColumnsTheHullGrewInto() throws Exception {
        Server server = new Server();
        long strake = server.launch(5, plate(STRAKE_X, STRAKE_Z));
        Client first = new Client();
        Client second = new Client();
        first.create(strake, server.ships.get(strake), server.codec);
        second.create(strake, server.ships.get(strake), server.codec);
        for (List<int[]> tick : strakeGrowth(0)) {
            server.grow(strake, tick);
            server.pass(List.of(first, second), null);
        }
        server.pass(List.of(first, second), null);
        assertTrue(server.columns(strake) > 12, "the hull grew past her plate");
        assertEquals(server.columns(strake), first.columns(strake), "the first player is sent every change");
        assertNotEquals(server.columns(strake), second.columns(strake),
                "the second player is diffed from the first player's tree and never holds her whole");
    }

    @Test
    void withTheFanOutEveryPlayerIsSentTheSameDeltaAndHoldsEveryShipWhole() throws Exception {
        Server server = new Server();
        long endeavourLike = server.launch(4, plate(STRAKE_X, STRAKE_Z));
        long strake = server.launch(5, plate(STRAKE_X + 4_096, STRAKE_Z));
        List<Client> clients = List.of(new Client(), new Client(), new Client());
        for (Client client : clients) {
            client.create(endeavourLike, server.ships.get(endeavourLike), server.codec);
            client.create(strake, server.ships.get(strake), server.codec);
        }
        ShipDeltaFanOut fanOut = new ShipDeltaFanOut();
        List<List<int[]>> first = strakeGrowth(0);
        List<List<int[]>> second = strakeGrowth(256);
        for (int tick = 0; tick < 3; tick++) {
            server.grow(endeavourLike, first.get(tick));
            server.grow(strake, second.get(2 - tick));
            server.pass(clients, fanOut);
        }
        server.pass(clients, fanOut);
        for (Client client : clients) {
            for (long id : List.of(endeavourLike, strake)) {
                assertEquals(server.columns(id), client.columns(id));
                assertEquals(DELTA.valueToTree(server.ships.get(id)), DELTA.valueToTree(client.ships.get(id)));
            }
        }
        for (int i = 0; i < clients.get(0).received.size(); i++) {
            assertArrayEquals(clients.get(0).received.get(i), clients.get(1).received.get(i));
            assertArrayEquals(clients.get(0).received.get(i), clients.get(2).received.get(i));
        }
        assertEquals(0, fanOut.held(), "a finished pass holds no tree");
    }

    @Test
    void onePlayerIsSentExactlyTheBytesTheEngineSendsAlone() throws Exception {
        Server engine = new Server();
        Server fixed = new Server();
        long a = engine.launch(5, plate(STRAKE_X, STRAKE_Z));
        fixed.launch(5, plate(STRAKE_X, STRAKE_Z));
        Client alone = new Client();
        Client aloneFixed = new Client();
        alone.create(a, engine.ships.get(a), engine.codec);
        aloneFixed.create(a, fixed.ships.get(a), fixed.codec);
        ShipDeltaFanOut fanOut = new ShipDeltaFanOut();
        for (List<int[]> tick : strakeGrowth(0)) {
            engine.grow(a, tick);
            fixed.grow(a, tick);
            engine.pass(List.of(alone), null);
            fixed.pass(List.of(aloneFixed), fanOut);
        }
        assertEquals(alone.received.size(), aloneFixed.received.size());
        for (int i = 0; i < alone.received.size(); i++) {
            assertArrayEquals(alone.received.get(i), aloneFixed.received.get(i));
        }
    }

    @Test
    void aPlayerCreatedMidGrowthIsUpdatedFromItsCreateOn() throws Exception {
        Server server = new Server();
        long strake = server.launch(5, plate(STRAKE_X, STRAKE_Z));
        Client early = new Client();
        early.create(strake, server.ships.get(strake), server.codec);
        ShipDeltaFanOut fanOut = new ShipDeltaFanOut();
        List<List<int[]>> growth = strakeGrowth(0);
        server.grow(strake, growth.get(0));
        server.pass(List.of(early), fanOut);
        // The engine sends a create in the tick a player starts tracking a ship and leaves that ship out of the pass.
        server.grow(strake, growth.get(1));
        Client late = new Client();
        late.create(strake, server.ships.get(strake), server.codec);
        server.pass(List.of(early), fanOut);
        server.grow(strake, growth.get(2));
        server.pass(List.of(late, early), fanOut);
        server.pass(List.of(early, late), fanOut);
        assertEquals(server.columns(strake), early.columns(strake));
        assertEquals(server.columns(strake), late.columns(strake));
    }

    @Test
    void aShipThatGrewWhileNobodyTrackedHerIsSentWholeAndThenDiffedFromThatToEveryArrival() throws Exception {
        for (boolean fixed : List.of(false, true)) {
            Server server = new Server();
            long strake = server.launch(5, plate(STRAKE_X, STRAKE_Z));
            // Built in a force-loaded arena nobody tracks (a match's STAGING): no pass diffs her, so her encoder's
            // memory stays the plate.
            for (List<int[]> tick : strakeGrowth(0).subList(0, 2)) {
                server.grow(strake, tick);
                server.pass(List.of(), fixed ? new ShipDeltaFanOut() : null);
            }
            // Two participants boarded in one tick: both are sent her whole, the pass leaves them out that tick.
            Client first = new Client();
            Client second = new Client();
            server.create(first, strake, fixed);
            server.create(second, strake, fixed);
            // Then she grows on and loses columns she had when they were sent her (blocks broken, a hit). Growth alone
            // would hide a wrong baseline: the client's columns are a set, so duplicated adds collapse; a positional
            // remove (the codec omits the removed value) applied to the wrong list takes out the wrong column.
            server.grow(strake, strakeGrowth(0).get(2));
            server.shrink(strake, strakeGrowth(0).get(0).subList(0, 6));
            ShipDeltaFanOut fanOut = fixed ? new ShipDeltaFanOut() : null;
            boolean whole;
            try {
                server.pass(List.of(first, second), fanOut);
                server.pass(List.of(second, first), fanOut);
                whole = DELTA.valueToTree(server.ships.get(strake)).equals(DELTA.valueToTree(first.ships.get(strake)))
                        && DELTA.valueToTree(server.ships.get(strake))
                                .equals(DELTA.valueToTree(second.ships.get(strake)));
            } catch (Exception patchOntoTheWrongTree) {
                // A live client logs this as "Failed reading ship delta" and keeps its stale tree.
                whole = false;
            }
            if (fixed) {
                assertTrue(whole, "every arrival holds her whole, as the server does");
            } else {
                assertTrue(!whole, "the engine diffs its arrivals from the plate onto the hull they were sent whole");
            }
        }
    }

    @Test
    void aPassDiffsEachShipOnceFromWhereHerEncoderStoodAndWritesThoseBytesForEveryLaterPlayer() {
        ShipDeltaFanOut fanOut = new ShipDeltaFanOut();
        List<String> diffs = new ArrayList<>();
        ShipDeltaFanOut.Codec codec = (from, to, out) -> {
            diffs.add(from + ">" + to);
            out.writeBytes((from + ">" + to).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        };
        String aStart = "A0";
        String bStart = "B0";
        ByteBuf first = Unpooled.buffer();
        ByteBuf second = Unpooled.buffer();
        try {
            fanOut.begin();
            String a1 = new String("A1");
            String b1 = new String("B1");
            fanOut.diff(aStart, a1, first, codec);
            fanOut.diff(bStart, b1, first, codec);
            // The engine stored a1 and b1 in the encoders; the second player's encodes remember them.
            fanOut.diff(a1, new String("A1"), second, codec);
            fanOut.diff(b1, new String("B1"), second, codec);
            fanOut.end();
            assertEquals(List.of("A0>A1", "B0>B1"), diffs, "one diff per ship, from where her encoder stood");
            assertArrayEquals(ByteBufUtil.getBytes(first), ByteBufUtil.getBytes(second), "the same bytes for both");
            assertEquals(0, fanOut.held(), "a finished pass holds nothing");
            fanOut.begin();
            fanOut.diff(a1, new String("A2"), Unpooled.buffer(), codec);
            fanOut.end();
            assertEquals("A1>A2", diffs.get(2), "the next pass starts from the encoder's memory again");
        } finally {
            first.release();
            second.release();
        }
    }
}
